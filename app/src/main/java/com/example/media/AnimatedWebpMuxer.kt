package com.example.media

import android.graphics.Bitmap
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin Animated WebP container muxer following Google's WebP RIFF/VP8X/ANIM/ANMF spec.
 * Encodes each 512x512 frame with Android's built-in Bitmap WebP compressor and wraps the
 * resulting VP8 / VP8L (+ optional ALPH) chunks into a valid looping Animated WebP file.
 */
object AnimatedWebpMuxer {

    const val STICKER_SIZE = 512
    const val TRAY_ICON_SIZE = 96
    const val WHATSAPP_MAX_ANIMATED_BYTES = 500 * 1024 // 500 KB
    const val WHATSAPP_SAFE_ANIMATED_BYTES = 485 * 1024
    const val WHATSAPP_MAX_TRAY_BYTES = 50 * 1024 // 50 KB
    const val WHATSAPP_MAX_STATIC_BYTES = 100 * 1024 // 100 KB

    data class EncodedChunk(
        val fourCc: String,
        val payload: ByteArray,
    )

    private data class FrameData(
        val alphaChunk: ByteArray?,
        val imageChunk: ByteArray,
        val hasAlpha: Boolean,
    )

    fun encodeAnimatedWebp(
        frames: List<Bitmap>,
        frameDurationMs: Int,
        quality: Int,
        outFile: File,
    ): Long {
        require(frames.isNotEmpty()) { "Cannot encode animated WebP with 0 frames" }
        val clampedDuration = max(8, min(frameDurationMs, 10_000))
        val clampedQuality = max(10, min(quality, 95))

        val encodedFrames = ArrayList<FrameData>(frames.size)
        var anyAlpha = false

        for (bitmap in frames) {
            val scaled = if (bitmap.width == STICKER_SIZE && bitmap.height == STICKER_SIZE) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, STICKER_SIZE, STICKER_SIZE, true)
            }
            val singleWebp = compressSingleWebp(scaled, clampedQuality)
            if (scaled !== bitmap) scaled.recycle()

            val parsed = parseSingleFrameChunks(singleWebp)
            if (parsed.hasAlpha) anyAlpha = true
            encodedFrames.add(parsed)
        }

        val anmfChunks = ArrayList<ByteArray>(encodedFrames.size)
        for (frame in encodedFrames) {
            val frameDataSize = (frame.alphaChunk?.size ?: 0) + frame.imageChunk.size
            val anmfPayloadSize = 16 + frameDataSize
            val out = ByteArrayOutputStream(8 + anmfPayloadSize + 1)

            writeAscii(out, "ANMF")
            writeUInt32LE(out, anmfPayloadSize)

            // Frame X / 2 (3 bytes), Frame Y / 2 (3 bytes)
            writeUInt24LE(out, 0)
            writeUInt24LE(out, 0)
            // Frame Width - 1 (3 bytes), Frame Height - 1 (3 bytes)
            writeUInt24LE(out, STICKER_SIZE - 1)
            writeUInt24LE(out, STICKER_SIZE - 1)
            // Frame Duration in ms (3 bytes)
            writeUInt24LE(out, clampedDuration)
            // Flags: bit 1 = blending (1 = do not blend / overwrite for clean frames), bit 0 = disposal (1 = dispose to bg)
            val flags = if (frame.hasAlpha) 0x03 else 0x02
            out.write(flags)

            frame.alphaChunk?.let { out.write(it) }
            out.write(frame.imageChunk)
            if (anmfPayloadSize % 2 != 0) {
                out.write(0)
            }
            anmfChunks.add(out.toByteArray())
        }

        // VP8X header chunk (10 bytes payload)
        val vp8xOut = ByteArrayOutputStream(18)
        writeAscii(vp8xOut, "VP8X")
        writeUInt32LE(vp8xOut, 10)
        // Flags: bit 1 (0x02) = Animation, bit 4 (0x10) = Alpha
        val vp8xFlags = 0x02 or (if (anyAlpha) 0x10 else 0x00)
        vp8xOut.write(vp8xFlags)
        vp8xOut.write(byteArrayOf(0, 0, 0)) // Reserved
        writeUInt24LE(vp8xOut, STICKER_SIZE - 1)
        writeUInt24LE(vp8xOut, STICKER_SIZE - 1)
        val vp8xChunk = vp8xOut.toByteArray()

        // ANIM chunk (6 bytes payload)
        val animOut = ByteArrayOutputStream(14)
        writeAscii(animOut, "ANIM")
        writeUInt32LE(animOut, 6)
        writeUInt32LE(animOut, 0) // Background color transparent BGRA
        writeUInt16LE(animOut, 0) // Loop count 0 = infinite
        val animChunk = animOut.toByteArray()

        var webpBodySize = 4 + vp8xChunk.size + animChunk.size // "WEBP" + chunks
        for (chunk in anmfChunks) webpBodySize += chunk.size

        outFile.parentFile?.mkdirs()
        FileOutputStream(outFile).use { fos ->
            val header = ByteArrayOutputStream(12)
            writeAscii(header, "RIFF")
            writeUInt32LE(header, webpBodySize)
            writeAscii(header, "WEBP")
            fos.write(header.toByteArray())
            fos.write(vp8xChunk)
            fos.write(animChunk)
            for (chunk in anmfChunks) {
                fos.write(chunk)
            }
            fos.flush()
        }
        return outFile.length()
    }

    fun saveStaticPreviewWebp(bitmap: Bitmap, outFile: File): Long {
        val scaled = if (bitmap.width == STICKER_SIZE && bitmap.height == STICKER_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, STICKER_SIZE, STICKER_SIZE, true)
        }
        outFile.parentFile?.mkdirs()
        var quality = 80
        var bytes: ByteArray
        do {
            bytes = compressSingleWebp(scaled, quality)
            quality -= 12
        } while (bytes.size > WHATSAPP_MAX_STATIC_BYTES && quality >= 20)

        FileOutputStream(outFile).use { it.write(bytes) }
        if (scaled !== bitmap) scaled.recycle()
        return outFile.length()
    }

    fun saveTrayIconPng(bitmap: Bitmap, outFile: File): Long {
        outFile.parentFile?.mkdirs()
        var currentSize = TRAY_ICON_SIZE
        var bytes: ByteArray
        do {
            val scaled = Bitmap.createScaledBitmap(bitmap, currentSize, currentSize, true)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.PNG, 100, baos)
            bytes = baos.toByteArray()
            if (scaled !== bitmap) scaled.recycle()
            if (bytes.size <= WHATSAPP_MAX_TRAY_BYTES) break
            // Reduce dimensions slightly as fallback? Never: WhatsApp requires exact 96x96 PNG.
            // So apply lossless color quantization step instead!
            val quantized = quantizeBitmapColors(bitmap, TRAY_ICON_SIZE, 6)
            val qBaos = ByteArrayOutputStream()
            quantized.compress(Bitmap.CompressFormat.PNG, 100, qBaos)
            bytes = qBaos.toByteArray()
            quantized.recycle()
            break
        } while (true)

        FileOutputStream(outFile).use { it.write(bytes) }
        return outFile.length()
    }

    private fun quantizeBitmapColors(source: Bitmap, size: Int, step: Int): Bitmap {
        val scaled = Bitmap.createScaledBitmap(source, size, size, true)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        scaled.getPixels(pixels, 0, size, 0, 0, size, size)
        if (scaled !== source) scaled.recycle()
        val mask = (0xFF shl (step / 2)) and 0xFF
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            val r = ((p ushr 16) and 0xFF) and mask
            val g = ((p ushr 8) and 0xFF) and mask
            val b = (p and 0xFF) and mask
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        out.setPixels(pixels, 0, size, 0, 0, size, size)
        return out
    }

    /**
     * Verifies a generated WebP file conforms to WhatsApp's animated sticker container rules.
     * Returns null when valid, or a diagnostic message explaining the issue.
     */
    fun validateAnimatedWebp(file: File): String? {
        if (!file.exists()) return "Sticker file not found: ${file.name}"
        val size = file.length()
        if (size <= 24L) return "Sticker file is empty or corrupted (${file.name})"
        if (size > WHATSAPP_MAX_ANIMATED_BYTES) {
            return "Sticker size exceeds 500 KB (${size / 1024} KB)"
        }
        val bytes = file.readBytes()
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(bytes, 8, 4, Charsets.US_ASCII) != "WEBP"
        ) {
            return "Invalid WebP header (${file.name})"
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riffSize = buf.getInt(4)
        if (riffSize + 8 != bytes.size) {
            return "RIFF header does not match file size (${file.name})"
        }
        var offset = 12
        var hasVp8x = false
        var hasAnim = false
        var anmfCount = 0
        while (offset + 8 <= bytes.size) {
            val fourCc = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize < 0 || offset + 8 + chunkSize > bytes.size) {
                return "Corrupted WebP chunk ($fourCc)"
            }
            when (fourCc) {
                "VP8X" -> {
                    hasVp8x = true
                    if (chunkSize >= 10) {
                        val w = (bytes[offset + 12].toInt() and 0xFF) or
                            ((bytes[offset + 13].toInt() and 0xFF) shl 8) or
                            ((bytes[offset + 14].toInt() and 0xFF) shl 16)
                        val h = (bytes[offset + 15].toInt() and 0xFF) or
                            ((bytes[offset + 16].toInt() and 0xFF) shl 8) or
                            ((bytes[offset + 17].toInt() and 0xFF) shl 16)
                        if (w + 1 != STICKER_SIZE || h + 1 != STICKER_SIZE) {
                            return "Sticker dimensions are not 512x512 (${w + 1}x${h + 1})"
                        }
                    }
                }
                "ANIM" -> hasAnim = true
                "ANMF" -> anmfCount++
            }
            val padded = chunkSize + (chunkSize % 2)
            offset += 8 + padded
        }
        if (!hasVp8x || !hasAnim || anmfCount < 2) {
            return "Sticker is not animated (frames: $anmfCount)"
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun compressSingleWebp(bitmap: Bitmap, quality: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        bitmap.compress(format, quality, baos)
        return baos.toByteArray()
    }

    private fun parseSingleFrameChunks(webpBytes: ByteArray): FrameData {
        require(webpBytes.size >= 12) { "Invalid WebP frame bytes" }
        val buf = ByteBuffer.wrap(webpBytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12 // Skip RIFF <size> WEBP

        var alphaChunk: ByteArray? = null
        var imageChunk: ByteArray? = null
        var hasAlpha = false

        while (offset + 8 <= webpBytes.size) {
            val fourCc = String(webpBytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4)
            if (chunkSize < 0 || offset + 8 + chunkSize > webpBytes.size) break
            val paddedSize = chunkSize + (chunkSize % 2)
            val fullChunk = webpBytes.copyOfRange(offset, min(webpBytes.size, offset + 8 + paddedSize))

            when (fourCc) {
                "ALPH" -> {
                    alphaChunk = fullChunk
                    hasAlpha = true
                }
                "VP8 " -> {
                    imageChunk = fullChunk
                }
                "VP8L" -> {
                    imageChunk = fullChunk
                    // Bit 4 of byte 4 inside VP8L bitstream header indicates alpha presence
                    if (chunkSize >= 5 && (webpBytes[offset + 8 + 4].toInt() and 0x10) != 0) {
                        hasAlpha = true
                    }
                }
            }
            offset += 8 + paddedSize
        }

        val finalImage = imageChunk ?: error("No VP8/VP8L chunk found in encoded frame")
        return FrameData(alphaChunk = alphaChunk, imageChunk = finalImage, hasAlpha = hasAlpha)
    }

    private fun writeAscii(out: ByteArrayOutputStream, text: String) {
        out.write(text.toByteArray(Charsets.US_ASCII))
    }

    private fun writeUInt32LE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeUInt24LE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
    }

    private fun writeUInt16LE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }
}
