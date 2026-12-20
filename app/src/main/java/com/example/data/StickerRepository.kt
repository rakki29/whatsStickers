package com.example.data

import android.content.Context
import android.net.Uri
import com.example.media.ConversionStage
import com.example.media.QualityPreset
import com.example.media.VideoStickerProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class StickerRepository(
    private val context: Context,
    private val dao: StickerDao,
) {
    val packsWithStickers: Flow<List<StickerPackWithStickers>> = dao.observePacksWithStickers()
    val recentStickers: Flow<List<StickerEntity>> = dao.observeRecentStickers()

    fun observePack(packId: String): Flow<StickerPackWithStickers?> = dao.observePack(packId)

    fun getPackDirectory(packId: String): File {
        val dir = File(File(context.filesDir, "sticker_packs"), sanitizeId(packId))
        dir.mkdirs()
        return dir
    }

    fun resolveStickerFile(packId: String, fileName: String): File {
        return File(getPackDirectory(packId), fileName)
    }

    suspend fun createPack(name: String, publisher: String = "SoundStick"): StickerPackEntity {
        val cleanName = name.trim().ifBlank { "New Pack" }
        val cleanPublisher = publisher.trim().ifBlank { "SoundStick" }
        val id = "pack_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val pack = StickerPackEntity(
            identifier = id,
            name = cleanName,
            publisher = cleanPublisher,
            trayIconFileName = "tray.png",
            imageDataVersion = 1,
            isAnimated = true,
        )
        getPackDirectory(id)
        dao.insertPack(pack)
        return pack
    }

    suspend fun ensureDefaultPack(): StickerPackEntity {
        return dao.getFirstPack() ?: createPack("My Sound Stickers", "SoundStick")
    }

    suspend fun convertAndSaveSticker(
        videoUri: Uri,
        packId: String?,
        startMs: Long,
        endMs: Long,
        qualityPreset: QualityPreset,
        caption: String,
        emojis: String,
        roundedSticker: Boolean,
        onStage: (ConversionStage) -> Unit,
    ): Result<StickerEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val pack = if (!packId.isNullOrBlank()) {
                dao.getPackSync(packId) ?: ensureDefaultPack()
            } else {
                ensureDefaultPack()
            }

            val currentCount = dao.countStickersInPack(pack.identifier)
            require(currentCount < 30) { "This pack reached WhatsApp's limit of 30 stickers. Create a new pack." }

            val stickerId = "stk_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val packDir = getPackDirectory(pack.identifier)

            val result = VideoStickerProcessor.convertToSticker(
                context = context,
                uri = videoUri,
                startMs = startMs,
                endMs = endMs,
                qualityPreset = qualityPreset,
                captionText = caption,
                roundedSticker = roundedSticker,
                outputDir = packDir,
                stickerId = stickerId,
                onStage = onStage,
            ).getOrThrow()

            // Ensure pack always has a valid 96x96 PNG tray icon strictly <= 50 KB
            val packTrayFile = File(packDir, "tray.png")
            if (!packTrayFile.exists() || currentCount == 0) {
                result.trayIconFile.copyTo(packTrayFile, overwrite = true)
            }

            val entity = StickerEntity(
                id = stickerId,
                packIdentifier = pack.identifier,
                webpFileName = result.webpFile.name,
                previewFileName = result.staticPreviewFile.name,
                clipMp4FileName = result.soundClipMp4File?.name,
                audioFileName = result.isolatedAudioFile?.name,
                emojisCsv = emojis.trim().ifBlank { "🔊,😂" },
                caption = caption.trim(),
                durationMs = result.durationMs,
                fileSizeBytes = result.webpSizeBytes,
                frameCount = result.frameCount,
                hasAudio = result.hasAudio,
            )
            dao.insertSticker(entity)
            dao.updatePack(
                pack.copy(
                    trayIconFileName = "tray.png",
                    imageDataVersion = pack.imageDataVersion + 1,
                ),
            )
            entity
        }
    }

    suspend fun deleteSticker(stickerId: String) = withContext(Dispatchers.IO) {
        val sticker = dao.getStickerById(stickerId) ?: return@withContext
        val packDir = getPackDirectory(sticker.packIdentifier)
        listOfNotNull(
            sticker.webpFileName,
            sticker.previewFileName,
            sticker.clipMp4FileName,
            sticker.audioFileName,
            "${sticker.id}_tray.png",
        ).forEach { fileName ->
            runCatching { File(packDir, fileName).delete() }
        }
        dao.deleteSticker(stickerId)
        dao.getPackSync(sticker.packIdentifier)?.let { pack ->
            dao.updatePack(pack.copy(imageDataVersion = pack.imageDataVersion + 1))
        }
    }

    suspend fun deletePack(packId: String) = withContext(Dispatchers.IO) {
        val packDir = getPackDirectory(packId)
        runCatching { packDir.deleteRecursively() }
        dao.deletePack(packId)
    }

    suspend fun renamePack(packId: String, newName: String) = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        if (clean.isEmpty()) return@withContext
        val pack = dao.getPackSync(packId) ?: return@withContext
        dao.updatePack(pack.copy(name = clean, imageDataVersion = pack.imageDataVersion + 1))
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")
}
