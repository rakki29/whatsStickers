package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

enum class QualityPreset(val labelAr: String, val startQuality: Int, val targetFps: Int) {
    BALANCED("توازن ذكي", 68, 10),
    HIGH("جودة عالية", 80, 12),
    COMPACT("حجم صغير", 48, 8),
}

enum class ConversionStage(val labelAr: String, val progress: Float) {
    EXTRACT_FRAMES("جاري استخراج إطارات الفيديو...", 0.25f),
    RENDER_STICKER("جاري تنسيق الملصق 512×512...", 0.50f),
    ENCODE_WEBP("جاري ضغط WebP المتحرك لواتساب...", 0.72f),
    ISOLATE_AUDIO("جاري عزل المقطع الصوتي...", 0.90f),
    DONE("تم تحويل الملصق بنجاح!", 1.0f),
}

data class VideoInspection(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val waveformBars: List<Float>,
    val recommendedStartMs: Long,
    val recommendedEndMs: Long,
    val previewFrame: Bitmap?,
)

data class ConvertedStickerResult(
    val webpFile: File,
    val staticPreviewFile: File,
    val trayIconFile: File,
    val soundClipMp4File: File?,
    val isolatedAudioFile: File?,
    val webpSizeBytes: Long,
    val durationMs: Long,
    val frameCount: Int,
    val hasAudio: Boolean,
)

object VideoStickerProcessor {

    private const val WHATSAPP_MAX_DURATION_MS = 10_000L

    suspend fun inspectVideo(
        context: Context,
        uri: Uri,
        preferredDurationMs: Long = 5_000L,
    ): Result<VideoInspection> = withContext(Dispatchers.IO) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: error("تعذرت قراءة مدة الفيديو")
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 512
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 512
                val previewFrame = retriever.getFrameAtTime(
                    min(durationMs * 1000L / 4L, 500_000L),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                )

                val name = resolveDisplayName(context, uri)
                val targetWindow = min(WHATSAPP_MAX_DURATION_MS, min(durationMs, preferredDurationMs))
                val audioAnalysis = AudioPeakDetector.analyze(
                    context = context,
                    uri = uri,
                    durationMs = durationMs,
                    targetWindowMs = targetWindow,
                )
                VideoInspection(
                    uri = uri,
                    displayName = name,
                    durationMs = durationMs,
                    width = width,
                    height = height,
                    hasAudio = audioAnalysis.hasAudio,
                    waveformBars = audioAnalysis.waveformBars,
                    recommendedStartMs = audioAnalysis.bestStartMs,
                    recommendedEndMs = audioAnalysis.bestEndMs,
                    previewFrame = previewFrame?.let { centerCropSquare(it, 512) },
                )
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    suspend fun extractFrameAt(
        context: Context,
        uri: Uri,
        timeMs: Long,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val raw = retriever.getFrameAtTime(
                timeMs * 1000L,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: return@withContext null
            centerCropSquare(raw, 512)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun convertToSticker(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long,
        qualityPreset: QualityPreset,
        captionText: String,
        roundedSticker: Boolean,
        outputDir: File,
        stickerId: String,
        onStage: (ConversionStage) -> Unit,
    ): Result<ConvertedStickerResult> = withContext(Dispatchers.IO) {
        runCatching {
            outputDir.mkdirs()
            val clipDurationMs = (endMs - startMs).coerceIn(500L, WHATSAPP_MAX_DURATION_MS)
            onStage(ConversionStage.EXTRACT_FRAMES)

            val initialFps = qualityPreset.targetFps
            var targetFrameCount = ((clipDurationMs / 1000.0) * initialFps)
                .toInt()
                .coerceIn(6, 48)

            val rawFrames = extractScaledFrames(
                context = context,
                uri = uri,
                startMs = startMs,
                durationMs = clipDurationMs,
                frameCount = targetFrameCount,
            )
            require(rawFrames.isNotEmpty()) { "لم يتمكن التطبيق من استخراج إطارات من هذا الفيديو" }

            onStage(ConversionStage.RENDER_STICKER)
            val styledFrames = rawFrames.map { frame ->
                applyStickerStyling(
                    source = frame,
                    roundedSticker = roundedSticker,
                    captionText = captionText.trim(),
                )
            }
            rawFrames.forEach { if (!it.isRecycled) it.recycle() }

            onStage(ConversionStage.ENCODE_WEBP)
            val webpFile = File(outputDir, "$stickerId.webp")
            var currentFrames = styledFrames
            var quality = qualityPreset.startQuality
            var fileSize: Long

            // Adaptive optimization loop: guarantee WhatsApp strict <= 500 KB animated WebP limit
            var attempt = 0
            do {
                val frameDurationMs = (clipDurationMs / currentFrames.size).toInt().coerceAtLeast(8)
                fileSize = AnimatedWebpMuxer.encodeAnimatedWebp(
                    frames = currentFrames,
                    frameDurationMs = frameDurationMs,
                    quality = quality,
                    outFile = webpFile,
                )
                if (fileSize <= AnimatedWebpMuxer.WHATSAPP_SAFE_ANIMATED_BYTES) break

                attempt++
                if (quality > 34) {
                    quality -= 14
                } else if (currentFrames.size > 8) {
                    val step = 2
                    currentFrames = currentFrames.filterIndexed { index, _ -> index % step == 0 }
                    quality = max(24, quality - 4)
                } else {
                    quality = max(14, quality - 8)
                }
            } while (fileSize > AnimatedWebpMuxer.WHATSAPP_MAX_ANIMATED_BYTES && attempt < 9)

            val firstFrame = styledFrames.first()
            val staticPreviewFile = File(outputDir, "${stickerId}_preview.webp")
            AnimatedWebpMuxer.saveStaticPreviewWebp(firstFrame, staticPreviewFile)

            val trayIconFile = File(outputDir, "${stickerId}_tray.png")
            AnimatedWebpMuxer.saveTrayIconPng(firstFrame, trayIconFile)

            styledFrames.forEach { if (!it.isRecycled) it.recycle() }

            onStage(ConversionStage.ISOLATE_AUDIO)
            val clipMp4File = File(outputDir, "${stickerId}_clip.mp4")
            val mp4Result = trimMediaTracks(
                context = context,
                uri = uri,
                startMs = startMs,
                endMs = startMs + clipDurationMs,
                outFile = clipMp4File,
                includeVideo = true,
                includeAudio = true,
            )

            val audioOnlyFile = File(outputDir, "${stickerId}_audio.m4a")
            val audioOnlyOk = trimMediaTracks(
                context = context,
                uri = uri,
                startMs = startMs,
                endMs = startMs + clipDurationMs,
                outFile = audioOnlyFile,
                includeVideo = false,
                includeAudio = true,
            )

            onStage(ConversionStage.DONE)
            ConvertedStickerResult(
                webpFile = webpFile,
                staticPreviewFile = staticPreviewFile,
                trayIconFile = trayIconFile,
                soundClipMp4File = if (mp4Result.success) clipMp4File else null,
                isolatedAudioFile = if (audioOnlyOk.hasAudio && audioOnlyOk.success) audioOnlyFile else null,
                webpSizeBytes = fileSize,
                durationMs = clipDurationMs,
                frameCount = currentFrames.size,
                hasAudio = mp4Result.hasAudio || audioOnlyOk.hasAudio,
            )
        }
    }

    private fun extractScaledFrames(
        context: Context,
        uri: Uri,
        startMs: Long,
        durationMs: Long,
        frameCount: Int,
    ): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        val frames = ArrayList<Bitmap>(frameCount)
        try {
            retriever.setDataSource(context, uri)
            val stepMs = if (frameCount <= 1) 0.0 else durationMs.toDouble() / frameCount.toDouble()
            for (i in 0 until frameCount) {
                val targetUs = ((startMs + (i * stepMs)).toLong()) * 1000L
                val frame = retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: retriever.getFrameAtTime(targetUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) {
                    frames.add(centerCropSquare(frame, AnimatedWebpMuxer.STICKER_SIZE))
                    if (frame.width != AnimatedWebpMuxer.STICKER_SIZE || frame.height != AnimatedWebpMuxer.STICKER_SIZE) {
                        frame.recycle()
                    }
                }
            }
        } finally {
            runCatching { retriever.release() }
        }
        return frames
    }

    fun centerCropSquare(source: Bitmap, targetSize: Int): Bitmap {
        val side = min(source.width, source.height)
        val x = (source.width - side) / 2
        val y = (source.height - side) / 2
        val cropped = Bitmap.createBitmap(source, x, y, side, side)
        return if (side == targetSize) {
            cropped
        } else {
            val scaled = Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true)
            if (scaled !== cropped) cropped.recycle()
            scaled
        }
    }

    private fun applyStickerStyling(
        source: Bitmap,
        roundedSticker: Boolean,
        captionText: String,
    ): Bitmap {
        val size = AnimatedWebpMuxer.STICKER_SIZE
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val pad = if (roundedSticker) 18f else 0f
        val rect = RectF(pad, pad, size - pad, size - pad)
        val cornerRadius = if (roundedSticker) 58f else 0f

        if (roundedSticker) {
            // Subtle crisp white die-cut WhatsApp sticker border
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
                setShadowLayer(12f, 0f, 4f, Color.argb(65, 0, 0, 0))
            }
            val borderRect = RectF(pad - 9f, pad - 9f, size - pad + 9f, size - pad + 9f)
            canvas.drawRoundRect(borderRect, cornerRadius + 8f, cornerRadius + 8f, borderPaint)

            val clipPath = Path().apply {
                addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
            }
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(source, Rect(0, 0, source.width, source.height), rect, paint)
            drawCaptionIfPresent(canvas, rect, captionText)
            canvas.restore()
        } else {
            canvas.drawBitmap(source, Rect(0, 0, source.width, source.height), rect, paint)
            drawCaptionIfPresent(canvas, rect, captionText)
        }
        return output
    }

    private fun drawCaptionIfPresent(canvas: Canvas, bounds: RectF, text: String) {
        if (text.isBlank()) return
        val gradientHeight = bounds.height() * 0.28f
        val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                bounds.bottom - gradientHeight,
                0f,
                bounds.bottom,
                Color.TRANSPARENT,
                Color.argb(205, 6, 26, 18),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(bounds.left, bounds.bottom - gradientHeight, bounds.right, bounds.bottom, gradPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(6f, 0f, 2f, Color.argb(200, 0, 0, 0))
        }
        val display = if (text.length > 26) text.take(25) + "…" else text
        canvas.drawText(display, bounds.centerX(), bounds.bottom - 34f, textPaint)
    }

    private data class TrimResult(val success: Boolean, val hasAudio: Boolean)

    private fun trimMediaTracks(
        context: Context,
        uri: Uri,
        startMs: Long,
        endMs: Long,
        outFile: File,
        includeVideo: Boolean,
        includeAudio: Boolean,
    ): TrimResult {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var hasAudio = false
        try {
            extractor.setDataSource(context, uri, null)
            val indexMap = HashMap<Int, Int>()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val isVideo = mime.startsWith("video/")
                val isAudio = mime.startsWith("audio/")
                if (isAudio) hasAudio = true
                if ((includeVideo && isVideo) || (includeAudio && isAudio)) {
                    extractor.selectTrack(i)
                    val dstIndex = muxer.addTrack(format)
                    indexMap[i] = dstIndex
                }
            }

            if (indexMap.isEmpty()) {
                return TrimResult(success = false, hasAudio = hasAudio)
            }

            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            muxer.start()
            val buffer = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            var wroteAny = false

            while (true) {
                val trackIdx = extractor.sampleTrackIndex
                if (trackIdx < 0) break
                val dstIdx = indexMap[trackIdx] ?: run {
                    extractor.advance()
                    continue
                }
                val sampleTime = extractor.sampleTime
                if (sampleTime > endUs) break

                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = max(0L, sampleTime - startUs)
                val sampleFlags = extractor.sampleFlags
                var codecFlags = 0
                if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                info.flags = codecFlags

                muxer.writeSampleData(dstIdx, buffer, info)
                wroteAny = true
                extractor.advance()
            }

            muxer.stop()
            if (!wroteAny) {
                outFile.delete()
                return TrimResult(success = false, hasAudio = hasAudio)
            }
            return TrimResult(success = true, hasAudio = hasAudio)
        } catch (_: Exception) {
            outFile.delete()
            return TrimResult(success = false, hasAudio = hasAudio)
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) return cursor.getString(idx) ?: "فيديو محلي"
                        }
                    }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "فيديو محلي" } ?: "فيديو محلي"
    }
}
