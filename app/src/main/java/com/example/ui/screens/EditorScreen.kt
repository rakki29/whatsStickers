package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.StickerEntity
import com.example.data.StickerPackWithStickers
import com.example.media.QualityPreset
import com.example.ui.EditorStatus
import com.example.ui.EditorUiState
import com.example.ui.components.AudioWaveformRangeSelector
import com.example.ui.components.WhatsAppVideoPreview

private val QUICK_EMOJIS = listOf("🔊", "😂", "🔥", "🤣", "😭", "👏", "❤️", "😎", "😮", "🙏")
private val DURATION_PRESETS = listOf(3, 5, 6, 8, 10)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    state: EditorUiState,
    packs: List<StickerPackWithStickers>,
    onBack: () -> Unit,
    onRangeChange: (Long, Long) -> Unit,
    onSmartAutoSelect: (Int) -> Unit,
    onCaptionChange: (String) -> Unit,
    onToggleEmoji: (String) -> Unit,
    onRoundedChange: (Boolean) -> Unit,
    onQualityChange: (QualityPreset) -> Unit,
    onSelectPack: (String) -> Unit,
    onCreatePack: (String) -> Unit,
    onConvert: ((StickerEntity) -> Unit) -> Unit,
    onSavedNavigate: (StickerEntity) -> Unit,
) {
    BackHandler(onBack = onBack)
    var showCreatePackDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "المحرر الذكي",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        state.inspection?.let {
                            Text(
                                text = it.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("editor_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            if (state.inspection != null) {
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val status = state.status
                        if (status is EditorStatus.Converting) {
                            Text(
                                text = status.stage.labelAr,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            LinearProgressIndicator(
                                progress = { status.stage.progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                            )
                        } else {
                            Button(
                                onClick = { onConvert(onSavedNavigate) },
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("convert_sticker_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.btn_convert_save),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        when (val status = state.status) {
            is EditorStatus.Inspecting -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(44.dp))
                        Text(
                            text = "جاري تحليل الصوت واختيار أنسب لحظة...",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }

            is EditorStatus.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(56.dp),
                        )
                        Text(
                            text = status.messageAr,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Button(onClick = onBack, shape = RoundedCornerShape(14.dp)) {
                            Text("العودة")
                        }
                    }
                }
            }

            else -> {
                val inspection = state.inspection ?: return@Scaffold
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Live WhatsApp chat bubble preview with audio playback
                    item {
                        WhatsAppVideoPreview(
                            videoUri = inspection.uri,
                            startMs = state.startMs,
                            endMs = state.endMs,
                            roundedMask = state.roundedSticker,
                            caption = state.caption,
                        )
                    }

                    // Audio Waveform & Smart Duration Isolation
                    item {
                        Card(
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.GraphicEq,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = if (inspection.hasAudio) "موجة الصوت الفعلية" else "فيديو بدون مسار صوتي",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { onSmartAutoSelect(state.targetDurationSec) },
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("smart_auto_select_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("اختيار ذكي")
                                    }
                                }

                                AudioWaveformRangeSelector(
                                    waveformBars = inspection.waveformBars,
                                    durationMs = inspection.durationMs,
                                    startMs = state.startMs,
                                    endMs = state.endMs,
                                    onRangeChange = onRangeChange,
                                )

                                // Quick target durations
                                Text(
                                    text = "مدة الملصق المفضلة (حد واتساب: 10 ثوانٍ)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(DURATION_PRESETS) { sec ->
                                        val selected = state.targetDurationSec == sec
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSmartAutoSelect(sec) },
                                            label = { Text("$sec ثوانٍ") },
                                            leadingIcon = if (selected) {
                                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                            } else null,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Styling & Caption Card
                    item {
                        Card(
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = "تنسيق الملصق والنص",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedTextField(
                                    value = state.caption,
                                    onValueChange = onCaptionChange,
                                    label = { Text("نص قصير على الملصق (اختياري)") },
                                    placeholder = { Text("مثال: هههه مستحيل!") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("sticker_caption_input"),
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column {
                                        Text(
                                            text = "إطار أبيض بحواف دائرية",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "يمنح الملصق مظهراً بارزاً في محادثات واتساب",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = state.roundedSticker,
                                        onCheckedChange = onRoundedChange,
                                    )
                                }

                                Text(
                                    text = "جودة الضغط (تُضبط تلقائياً تحت 500 KB)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    QualityPreset.entries.forEach { preset ->
                                        val selected = state.qualityPreset == preset
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onQualityChange(preset) },
                                            label = { Text(preset.labelAr) },
                                        )
                                    }
                                }

                                Text(
                                    text = "رموز تعبيرية مرتبطة بالملصق",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(QUICK_EMOJIS) { emoji ->
                                        val selected = state.emojis.split(",").map { it.trim() }.contains(emoji)
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onToggleEmoji(emoji) },
                                            label = { Text(emoji) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Target Pack Selector
                    item {
                        Card(
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "اختر حزمة الحفظ",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    OutlinedButton(
                                        onClick = { showCreatePackDialog = true },
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("حزمة جديدة")
                                    }
                                }

                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(packs, key = { it.pack.identifier }) { item ->
                                        val selected = state.selectedPackId == item.pack.identifier
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSelectPack(item.pack.identifier) },
                                            label = { Text("${item.pack.name} (${item.stickers.size})") },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Transparent Audio Note
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "ينتج التطبيق ملف WebP متحرك متوافق مع حزم واتساب الرسمية، بالإضافة إلى مقطع MP4 مربع معزول بالصوت للمشاركة المباشرة بالصوت داخل المحادثات.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                    }

                    item { Spacer(modifier = Modifier.height(8.dp)) }
                }
            }
        }
    }

    if (showCreatePackDialog) {
        CreatePackDialog(
            onDismiss = { showCreatePackDialog = false },
            onConfirm = { name ->
                onCreatePack(name)
                showCreatePackDialog = false
            },
        )
    }
}
