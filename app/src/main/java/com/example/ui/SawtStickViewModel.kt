package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.AppPreferences
import com.example.data.StickerEntity
import com.example.data.StickerPackEntity
import com.example.data.StickerPackWithStickers
import com.example.data.StickerRepository
import com.example.data.UserSettings
import com.example.media.AudioPeakDetector
import com.example.media.ConversionStage
import com.example.media.QualityPreset
import com.example.media.ResolvedVideoLink
import com.example.media.VideoInspection
import com.example.media.VideoLinkResolver
import com.example.media.VideoStickerProcessor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.min

sealed interface EditorStatus {
    data object Idle : EditorStatus
    data object Inspecting : EditorStatus
    data object Ready : EditorStatus
    data class Converting(val stage: ConversionStage) : EditorStatus
    data class Success(val sticker: StickerEntity) : EditorStatus
    data class Error(val messageAr: String) : EditorStatus
}

data class EditorUiState(
    val status: EditorStatus = EditorStatus.Idle,
    val inspection: VideoInspection? = null,
    val startMs: Long = 0L,
    val endMs: Long = 5_000L,
    val targetDurationSec: Int = 5,
    val previewFrame: Bitmap? = null,
    val selectedPackId: String? = null,
    val caption: String = "",
    val emojis: String = "🔊,😂",
    val roundedSticker: Boolean = true,
    val qualityPreset: QualityPreset = QualityPreset.BALANCED,
)

sealed interface LinkSheetState {
    data object Idle : LinkSheetState
    data object Inspecting : LinkSheetState
    data class Resolved(val result: ResolvedVideoLink) : LinkSheetState
    data class Downloading(val progress: Float) : LinkSheetState
}

class SawtStickViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    val repository = StickerRepository(application, db.stickerDao())
    private val preferences = AppPreferences(application)

    val packs: StateFlow<List<StickerPackWithStickers>> = repository.packsWithStickers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentStickers: StateFlow<List<StickerEntity>> = repository.recentStickers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    private val _editorState = MutableStateFlow(EditorUiState())
    val editorState: StateFlow<EditorUiState> = _editorState.asStateFlow()

    private val _linkSheetState = MutableStateFlow<LinkSheetState>(LinkSheetState.Idle)
    val linkSheetState: StateFlow<LinkSheetState> = _linkSheetState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private var frameJob: Job? = null

    fun observePack(packId: String) = repository.observePack(packId)

    fun resolveStickerFile(packId: String, fileName: String): File =
        repository.resolveStickerFile(packId, fileName)

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun loadVideo(uri: Uri) {
        val currentSettings = settings.value
        _editorState.update {
            EditorUiState(
                status = EditorStatus.Inspecting,
                targetDurationSec = currentSettings.defaultDurationSec,
                roundedSticker = currentSettings.roundedStickerBorder,
                qualityPreset = currentSettings.defaultQuality,
                selectedPackId = packs.value.firstOrNull()?.pack?.identifier,
            )
        }
        viewModelScope.launch {
            val preferredMs = currentSettings.defaultDurationSec * 1000L
            val res = VideoStickerProcessor.inspectVideo(
                context = getApplication(),
                uri = uri,
                preferredDurationMs = preferredMs,
            )
            res.onSuccess { inspection ->
                val initialStart = if (currentSettings.smartAutoSelect) {
                    inspection.recommendedStartMs
                } else {
                    0L
                }
                val initialEnd = if (currentSettings.smartAutoSelect) {
                    inspection.recommendedEndMs
                } else {
                    min(inspection.durationMs, preferredMs)
                }
                val defaultPack = repository.ensureDefaultPack()
                _editorState.update { state ->
                    state.copy(
                        status = EditorStatus.Ready,
                        inspection = inspection,
                        startMs = initialStart,
                        endMs = initialEnd.coerceAtLeast(min(inspection.durationMs, 1_000L)),
                        previewFrame = inspection.previewFrame,
                        selectedPackId = state.selectedPackId ?: defaultPack.identifier,
                    )
                }
            }.onFailure { err ->
                _editorState.update {
                    it.copy(
                        status = EditorStatus.Error(
                            err.message ?: "Could not read video file. Please try another clip.",
                        ),
                    )
                }
            }
        }
    }

    fun updateTrimRange(newStartMs: Long, newEndMs: Long) {
        val inspection = _editorState.value.inspection ?: return
        val maxDur = inspection.durationMs
        val clampedStart = newStartMs.coerceIn(0L, (maxDur - 500L).coerceAtLeast(0L))
        var clampedEnd = newEndMs.coerceIn(clampedStart + 500L, maxDur)
        if (clampedEnd - clampedStart > 10_000L) {
            clampedEnd = (clampedStart + 10_000L).coerceAtMost(maxDur)
        }
        _editorState.update { it.copy(startMs = clampedStart, endMs = clampedEnd) }

        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            delay(140)
            val bitmap = VideoStickerProcessor.extractFrameAt(
                context = getApplication(),
                uri = inspection.uri,
                timeMs = clampedStart,
            )
            if (bitmap != null) {
                _editorState.update { it.copy(previewFrame = bitmap) }
            }
        }
    }

    fun applySmartAutoSelect(targetSeconds: Int = _editorState.value.targetDurationSec) {
        val inspection = _editorState.value.inspection ?: return
        val windowMs = (targetSeconds.coerceIn(3, 10) * 1000L).coerceAtMost(inspection.durationMs)
        val (bestStart, bestEnd) = AudioPeakDetector.findBestWindow(
            waveformBars = inspection.waveformBars,
            durationMs = inspection.durationMs,
            targetWindowMs = windowMs,
        )
        _editorState.update {
            it.copy(
                targetDurationSec = targetSeconds,
                startMs = bestStart,
                endMs = bestEnd,
            )
        }
        showMessage("Isolated best audio moment (${targetSeconds}s) automatically")
        updateTrimRange(bestStart, bestEnd)
    }

    fun updateCaption(text: String) {
        _editorState.update { it.copy(caption = text) }
    }

    fun toggleEmoji(emoji: String) {
        _editorState.update { state ->
            val list = state.emojis.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            if (list.contains(emoji)) {
                if (list.size > 1) list.remove(emoji)
            } else {
                if (list.size >= 3) list.removeAt(0)
                list.add(emoji)
            }
            state.copy(emojis = list.joinToString(","))
        }
    }

    fun setRoundedSticker(rounded: Boolean) {
        _editorState.update { it.copy(roundedSticker = rounded) }
    }

    fun setQualityPreset(preset: QualityPreset) {
        _editorState.update { it.copy(qualityPreset = preset) }
    }

    fun selectTargetPack(packId: String) {
        _editorState.update { it.copy(selectedPackId = packId) }
    }

    fun convertCurrentSticker(onSaved: (StickerEntity) -> Unit) {
        val state = _editorState.value
        val inspection = state.inspection ?: return
        if (state.status is EditorStatus.Converting) return

        _editorState.update { it.copy(status = EditorStatus.Converting(ConversionStage.EXTRACT_FRAMES)) }
        viewModelScope.launch {
            val res = repository.convertAndSaveSticker(
                videoUri = inspection.uri,
                packId = state.selectedPackId,
                startMs = state.startMs,
                endMs = state.endMs,
                qualityPreset = state.qualityPreset,
                caption = state.caption,
                emojis = state.emojis,
                roundedSticker = state.roundedSticker,
                onStage = { stage ->
                    _editorState.update { it.copy(status = EditorStatus.Converting(stage)) }
                },
            )
            res.onSuccess { sticker ->
                _editorState.update { it.copy(status = EditorStatus.Success(sticker)) }
                showMessage("Sticker saved (${sticker.fileSizeBytes / 1024} KB)!")
                onSaved(sticker)
            }.onFailure { err ->
                _editorState.update {
                    it.copy(
                        status = EditorStatus.Error(
                            err.message ?: "Conversion failed. Try shortening the duration.",
                        ),
                    )
                }
            }
        }
    }

    fun resetEditor() {
        _editorState.value = EditorUiState()
    }

    // Link Import Sheet actions
    fun resetLinkSheet() {
        _linkSheetState.value = LinkSheetState.Idle
    }

    fun inspectLink(rawUrl: String) {
        _linkSheetState.value = LinkSheetState.Inspecting
        viewModelScope.launch {
            val result = VideoLinkResolver.inspectLink(rawUrl)
            _linkSheetState.value = LinkSheetState.Resolved(result)
        }
    }

    fun downloadDirectVideoLink(url: String, onDownloaded: (Uri) -> Unit) {
        _linkSheetState.value = LinkSheetState.Downloading(0f)
        viewModelScope.launch {
            val res = VideoLinkResolver.downloadDirectVideo(
                context = getApplication(),
                url = url,
                onProgress = { progress ->
                    _linkSheetState.value = LinkSheetState.Downloading(progress)
                },
            )
            res.onSuccess { file ->
                _linkSheetState.value = LinkSheetState.Idle
                onDownloaded(Uri.fromFile(file))
            }.onFailure { err ->
                _linkSheetState.value = LinkSheetState.Resolved(
                    ResolvedVideoLink.Invalid(err.message ?: "Failed to download video from link"),
                )
            }
        }
    }

    // Pack management
    fun createPack(name: String, publisher: String = "SoundStick", onCreated: ((StickerPackEntity) -> Unit)? = null) {
        viewModelScope.launch {
            val pack = repository.createPack(name, publisher)
            _editorState.update { it.copy(selectedPackId = pack.identifier) }
            showMessage("Created pack \"${pack.name}\"")
            onCreated?.invoke(pack)
        }
    }

    fun renamePack(packId: String, newName: String) {
        viewModelScope.launch {
            repository.renamePack(packId, newName)
            showMessage("Pack name updated")
        }
    }

    fun deletePack(packId: String, onDeleted: (() -> Unit)? = null) {
        viewModelScope.launch {
            repository.deletePack(packId)
            showMessage("Pack deleted")
            onDeleted?.invoke()
        }
    }

    fun deleteSticker(stickerId: String) {
        viewModelScope.launch {
            repository.deleteSticker(stickerId)
            showMessage("Sticker deleted")
        }
    }

    // Settings
    fun setDefaultDurationSec(sec: Int) {
        viewModelScope.launch { preferences.setDefaultDurationSec(sec) }
    }

    fun setSmartAutoSelect(enabled: Boolean) {
        viewModelScope.launch { preferences.setSmartAutoSelect(enabled) }
    }

    fun setRoundedBorderPref(enabled: Boolean) {
        viewModelScope.launch { preferences.setRoundedStickerBorder(enabled) }
    }

    fun setDefaultQualityPref(preset: QualityPreset) {
        viewModelScope.launch { preferences.setDefaultQuality(preset) }
    }
}
