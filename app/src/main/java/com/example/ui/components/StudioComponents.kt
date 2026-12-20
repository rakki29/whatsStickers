package com.example.ui.components

import android.media.MediaPlayer
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.ui.theme.ChatBubbleSelfDark
import com.example.ui.theme.ChatBubbleSelfLight
import com.example.ui.theme.ChatWallpaperDark
import com.example.ui.theme.ChatWallpaperLight
import kotlinx.coroutines.delay
import java.util.Locale

fun formatDurationMs(ms: Long): String {
    val totalSeconds = ms / 1000.0
    val mins = (ms / 60_000L).toInt()
    val secs = totalSeconds - (mins * 60)
    return if (mins > 0) {
        String.format(Locale.US, "%d:%04.1f", mins, secs)
    } else {
        String.format(Locale.US, "%.1f ث", secs)
    }
}

fun formatBytesKb(bytes: Long): String {
    val kb = bytes / 1024.0
    return if (kb >= 1024) {
        String.format(Locale.US, "%.1f MB", kb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f KB", kb)
    }
}

@Composable
fun SpecBadgePill(
    icon: ImageVector,
    label: String,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = containerColor,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

/**
 * Interactive looping VideoView segment preview wrapped in a WhatsApp chat bubble aesthetic.
 * Plays the selected [startMs..endMs] range natively with real audio control.
 */
@Composable
fun WhatsAppVideoPreview(
    videoUri: Uri,
    startMs: Long,
    endMs: Long,
    roundedMask: Boolean,
    caption: String,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val wallpaper = if (isDark) ChatWallpaperDark else ChatWallpaperLight
    val bubbleColor = if (isDark) ChatBubbleSelfDark else ChatBubbleSelfLight

    var isMuted by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    LaunchedEffect(videoViewRef, startMs, endMs, isPlaying) {
        val vv = videoViewRef ?: return@LaunchedEffect
        while (true) {
            if (isPlaying) {
                runCatching {
                    val pos = vv.currentPosition.toLong()
                    if (pos < startMs - 200L || pos >= endMs) {
                        vv.seekTo(startMs.toInt())
                    }
                    if (!vv.isPlaying) {
                        vv.start()
                    }
                }
            } else {
                runCatching {
                    if (vv.isPlaying) vv.pause()
                }
            }
            delay(120L)
        }
    }

    LaunchedEffect(isMuted, mediaPlayerRef) {
        runCatching {
            val vol = if (isMuted) 0f else 1f
            mediaPlayerRef?.setVolume(vol, vol)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(wallpaper)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(204.dp)
                    .clip(RoundedCornerShape(if (roundedMask) 28.dp else 10.dp))
                    .then(
                        if (roundedMask) {
                            Modifier.border(
                                width = 4.dp,
                                color = Color.White,
                                shape = RoundedCornerShape(28.dp),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .background(Color.Black),
            ) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            tag = videoUri.toString()
                            setVideoURI(videoUri)
                            setOnPreparedListener { mp ->
                                mp.isLooping = true
                                val vol = if (isMuted) 0f else 1f
                                mp.setVolume(vol, vol)
                                mediaPlayerRef = mp
                                seekTo(startMs.toInt())
                                if (isPlaying) start()
                            }
                            videoViewRef = this
                        }
                    },
                    update = { vv ->
                        if (vv.tag != videoUri.toString()) {
                            vv.tag = videoUri.toString()
                            vv.setVideoURI(videoUri)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .aspectRatio(1f),
                )

                if (caption.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(Color.Black.copy(alpha = 0.56f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // WhatsApp bubble timestamp + controls pill
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = bubbleColor,
                shadowElevation = 1.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = { isPlaying = !isPlaying }) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "إيقاف المعاينة" else "تشغيل المعاينة",
                            tint = if (isDark) Color.White else Color(0xFF0A4A36),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    IconButton(onClick = { isMuted = !isMuted }) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "كتم أو تشغيل الصوت",
                            tint = if (isMuted) MaterialTheme.colorScheme.error else if (isDark) Color.White else Color(0xFF0A4A36),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = formatDurationMs((endMs - startMs).coerceAtLeast(0L)),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isDark) Color(0xFFD7EAE4) else Color(0xFF1D4438),
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Rounded.DoneAll,
                        contentDescription = null,
                        tint = Color(0xFF2FA8E8),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

/**
 * Real PCM RMS audio waveform paired with a dual-handle RangeSlider for trimming [startMs..endMs].
 */
@Composable
fun AudioWaveformRangeSelector(
    waveformBars: List<Float>,
    durationMs: Long,
    startMs: Long,
    endMs: Long,
    onRangeChange: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDuration = durationMs.coerceAtLeast(500L).toFloat()
    val startFraction = (startMs / safeDuration).coerceIn(0f, 1f)
    val endFraction = (endMs / safeDuration).coerceIn(startFraction, 1f)

    val activeColor = MaterialTheme.colorScheme.primary
    val peakColor = MaterialTheme.colorScheme.secondary
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val highlightBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "البداية: ${formatDurationMs(startMs)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = "المدة: ${formatDurationMs(endMs - startMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Text(
                text = "النهاية: ${formatDurationMs(endMs)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(82.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val barCount = waveformBars.size.coerceAtLeast(1)
                val gap = 4f
                val totalGap = gap * (barCount - 1)
                val barWidth = ((size.width - totalGap) / barCount).coerceAtLeast(2f)

                val selLeft = startFraction * size.width
                val selRight = endFraction * size.width
                drawRoundRect(
                    color = highlightBg,
                    topLeft = Offset(selLeft, 0f),
                    size = Size((selRight - selLeft).coerceAtLeast(4f), size.height),
                    cornerRadius = CornerRadius(10f, 10f),
                )

                waveformBars.forEachIndexed { index, amp ->
                    val x = index * (barWidth + gap)
                    val barFraction = index.toFloat() / barCount.toFloat()
                    val isSelected = barFraction in startFraction..endFraction
                    val barH = (amp.coerceIn(0.08f, 1f) * size.height * 0.88f)
                    val top = (size.height - barH) / 2f
                    val color = when {
                        isSelected && amp >= 0.78f -> peakColor
                        isSelected -> activeColor
                        else -> inactiveColor
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, top),
                        size = Size(barWidth, barH),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                    )
                }
            }
        }

        RangeSlider(
            value = startFraction..endFraction,
            onValueChange = { range ->
                val newStart = (range.start * safeDuration).toLong()
                val newEnd = (range.endInclusive * safeDuration).toLong()
                onRangeChange(newStart, newEnd)
            },
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
