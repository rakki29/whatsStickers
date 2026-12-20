package com.example.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class AudioAnalysisResult(
    val waveformBars: List<Float>,
    val hasAudio: Boolean,
    val bestStartMs: Long,
    val bestEndMs: Long,
)

/**
 * Analyzes a video's audio track using MediaExtractor + MediaCodec PCM decoding
 * to build a real normalized amplitude waveform and automatically isolate the
 * most expressive / energetic segment for WhatsApp stickers.
 */
object AudioPeakDetector {

    private const val BAR_COUNT = 56
    private const val DECODE_TIMEOUT_US = 8_000L

    fun analyze(
        context: Context,
        uri: Uri,
        durationMs: Long,
        targetWindowMs: Long,
    ): AudioAnalysisResult {
        val safeDuration = max(500L, durationMs)
        val clampedWindow = min(safeDuration, max(1_000L, targetWindowMs))

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val audioTrackIndex = findAudioTrack(extractor)
            if (audioTrackIndex < 0) {
                return AudioAnalysisResult(
                    waveformBars = List(BAR_COUNT) { 0.14f },
                    hasAudio = false,
                    bestStartMs = 0L,
                    bestEndMs = clampedWindow,
                )
            }

            extractor.selectTrack(audioTrackIndex)
            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: return fallbackNoAudio(clampedWindow)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bins = DoubleArray(BAR_COUNT)
            val counts = IntArray(BAR_COUNT)
            val info = MediaCodec.BufferInfo()

            // For long videos, sample evenly across BAR_COUNT seek positions to finish quickly
            val stepMs = safeDuration.toDouble() / BAR_COUNT.toDouble()
            val sampleAll = safeDuration <= 25_000L

            if (sampleAll) {
                var sawInputEos = false
                var sawOutputEos = false
                var guard = 0
                while (!sawOutputEos && guard < 1800) {
                    guard++
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(DECODE_TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                sawInputEos = true
                            } else {
                                val ptsUs = extractor.sampleTime
                                codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, DECODE_TIMEOUT_US)
                    if (outIdx >= 0) {
                        if (info.size > 0) {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null) {
                                val rms = computePcmRms(outBuf, info.offset, info.size)
                                val bin = ((info.presentationTimeUs / 1000.0) / stepMs)
                                    .toInt()
                                    .coerceIn(0, BAR_COUNT - 1)
                                bins[bin] += rms
                                counts[bin]++
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                }
            } else {
                for (bin in 0 until BAR_COUNT) {
                    val seekUs = (bin * stepMs * 1000.0).toLong()
                    extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec.flush()
                    var energySum = 0.0
                    var frames = 0
                    var reads = 0
                    while (reads < 6 && frames < 3) {
                        reads++
                        val inIdx = codec.dequeueInputBuffer(DECODE_TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: break
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) break
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        val outIdx = codec.dequeueOutputBuffer(info, DECODE_TIMEOUT_US)
                        if (outIdx >= 0) {
                            if (info.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    energySum += computePcmRms(outBuf, info.offset, info.size)
                                    frames++
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                        }
                    }
                    bins[bin] = energySum
                    counts[bin] = frames
                }
            }

            val rawBars = DoubleArray(BAR_COUNT) { i ->
                if (counts[i] > 0) bins[i] / counts[i] else 0.0
            }
            val maxVal = rawBars.maxOrNull()?.takeIf { it > 0.0001 } ?: 1.0
            val normalized = rawBars.map { value ->
                (value / maxVal).toFloat().coerceIn(0.08f, 1.0f)
            }
            val (bestStart, bestEnd) = findBestWindow(normalized, safeDuration, clampedWindow)
            return AudioAnalysisResult(
                waveformBars = normalized,
                hasAudio = rawBars.any { it > 0.001 },
                bestStartMs = bestStart,
                bestEndMs = bestEnd,
            )
        } catch (_: Exception) {
            return fallbackNoAudio(clampedWindow)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Sliding-window energy scorer that isolates the highest-impact audio segment.
     */
    fun findBestWindow(
        waveformBars: List<Float>,
        durationMs: Long,
        targetWindowMs: Long,
    ): Pair<Long, Long> {
        if (waveformBars.isEmpty() || durationMs <= targetWindowMs) {
            return 0L to min(durationMs, targetWindowMs)
        }
        val barDurationMs = durationMs.toDouble() / waveformBars.size.toDouble()
        val windowBars = max(1, (targetWindowMs / barDurationMs).toInt()).coerceAtMost(waveformBars.size)

        var bestScore = -1.0
        var bestStartIdx = 0
        for (start in 0..(waveformBars.size - windowBars)) {
            var energy = 0.0
            var peak = 0.0
            for (i in start until start + windowBars) {
                val v = waveformBars[i].toDouble()
                energy += v * v
                if (v > peak) peak = v
            }
            val avgEnergy = energy / windowBars
            val score = avgEnergy * 0.72 + peak * 0.28
            if (score > bestScore) {
                bestScore = score
                bestStartIdx = start
            }
        }
        val startMs = (bestStartIdx * barDurationMs).toLong().coerceIn(0L, max(0L, durationMs - targetWindowMs))
        val endMs = min(durationMs, startMs + targetWindowMs)
        return startMs to endMs
    }

    private fun computePcmRms(buffer: java.nio.ByteBuffer, offset: Int, size: Int): Double {
        buffer.position(offset)
        buffer.limit(offset + size)
        var sumSquares = 0.0
        var sampleCount = 0
        while (buffer.remaining() >= 2) {
            val low = buffer.get().toInt() and 0xFF
            val high = buffer.get().toInt()
            val sample = ((high shl 8) or low).toShort().toDouble() / 32768.0
            sumSquares += sample * sample
            sampleCount++
            // Stride slightly for ultra-fast sampling on high sample-rate tracks
            if (buffer.remaining() >= 6) {
                buffer.position(buffer.position() + 4)
            }
        }
        return if (sampleCount > 0) sqrt(sumSquares / sampleCount) else 0.0
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }

    private fun fallbackNoAudio(windowMs: Long): AudioAnalysisResult = AudioAnalysisResult(
        waveformBars = List(BAR_COUNT) { 0.16f },
        hasAudio = false,
        bestStartMs = 0L,
        bestEndMs = windowMs,
    )
}
