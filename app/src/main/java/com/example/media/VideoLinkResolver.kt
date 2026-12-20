package com.example.media

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

sealed interface ResolvedVideoLink {
    data class DirectDownloadReady(val url: String, val label: String) : ResolvedVideoLink
    data class SocialPlatformPreview(
        val platformNameAr: String,
        val originalUrl: String,
        val title: String?,
        val authorName: String?,
        val thumbnailUrl: String?,
        val explanationAr: String,
    ) : ResolvedVideoLink
    data class Invalid(val messageAr: String) : ResolvedVideoLink
}

object VideoLinkResolver {

    private const val MAX_DOWNLOAD_BYTES = 50L * 1024L * 1024L // 50 MB safety cap

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun inspectLink(rawUrl: String): ResolvedVideoLink = withContext(Dispatchers.IO) {
        val cleaned = rawUrl.trim()
        if (cleaned.isEmpty()) {
            return@withContext ResolvedVideoLink.Invalid("Please paste a video link first.")
        }
        val uri = runCatching { Uri.parse(cleaned) }.getOrNull()
            ?: return@withContext ResolvedVideoLink.Invalid("Invalid URL.")
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return@withContext ResolvedVideoLink.Invalid("Only https:// or http:// links are supported.")
        }
        val host = uri.host?.lowercase()
            ?: return@withContext ResolvedVideoLink.Invalid("No valid domain found in this link.")

        if (isPrivateOrLocalHost(host)) {
            return@withContext ResolvedVideoLink.Invalid("Local network links are not allowed.")
        }

        // Detect social platforms transparently
        if (host.contains("youtube.com") || host.contains("youtu.be")) {
            val oembed = fetchYouTubeOEmbed(cleaned)
            return@withContext ResolvedVideoLink.SocialPlatformPreview(
                platformNameAr = "YouTube",
                originalUrl = cleaned,
                title = oembed?.title,
                authorName = oembed?.author,
                thumbnailUrl = oembed?.thumbnailUrl,
                explanationAr = "Due to YouTube policies and content protection, direct video downloading inside the app is not allowed. Open the link to save or record the clip, then pick it from your device to convert it right away.",
            )
        }
        if (host.contains("facebook.com") || host.contains("fb.watch") || host.contains("fb.com")) {
            return@withContext ResolvedVideoLink.SocialPlatformPreview(
                platformNameAr = "Facebook",
                originalUrl = cleaned,
                title = null,
                authorName = null,
                thumbnailUrl = null,
                explanationAr = "Due to Facebook privacy and access restrictions, videos cannot be fetched automatically. Open or save the video on your device, then tap Pick from device to convert it.",
            )
        }
        if (host.contains("instagram.com") || host.contains("tiktok.com") || host.contains("x.com") || host.contains("twitter.com")) {
            val platform = when {
                host.contains("instagram.com") -> "Instagram"
                host.contains("tiktok.com") -> "TikTok"
                else -> "X"
            }
            return@withContext ResolvedVideoLink.SocialPlatformPreview(
                platformNameAr = platform,
                originalUrl = cleaned,
                title = null,
                authorName = null,
                thumbnailUrl = null,
                explanationAr = "This link belongs to $platform and does not expose a direct downloadable video file. Save the video on your device first, then import it into the Smart Editor.",
            )
        }

        val lowerPath = uri.path?.lowercase().orEmpty()
        val hasVideoExt = listOf(".mp4", ".webm", ".mov", ".m4v", ".mkv").any { lowerPath.endsWith(it) }
        if (hasVideoExt) {
            return@withContext ResolvedVideoLink.DirectDownloadReady(
                url = cleaned,
                label = uri.lastPathSegment ?: "video.mp4",
            )
        }

        // Probe HEAD content-type for direct video streams without extension
        runCatching {
            val req = Request.Builder().url(cleaned).head().build()
            client.newCall(req).execute().use { res ->
                val contentType = res.header("Content-Type")?.lowercase().orEmpty()
                if (res.isSuccessful && contentType.startsWith("video/")) {
                    return@withContext ResolvedVideoLink.DirectDownloadReady(
                        url = cleaned,
                        label = uri.lastPathSegment?.ifBlank { "video.mp4" } ?: "video.mp4",
                    )
                }
            }
        }

        ResolvedVideoLink.Invalid("This link does not point to a direct video file (.mp4 / .webm). Try a direct link or pick a video from your device.")
    }

    suspend fun downloadDirectVideo(
        context: Context,
        url: String,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(url)
            val scheme = uri.scheme?.lowercase()
            require(scheme == "https" || scheme == "http") { "Unsupported URL scheme" }
            val host = uri.host?.lowercase() ?: error("Invalid link")
            require(!isPrivateOrLocalHost(host)) { "Local link is not allowed" }

            val cacheDir = File(context.cacheDir, "video_cache").apply { mkdirs() }
            val outFile = File(cacheDir, "link_${System.currentTimeMillis()}.mp4")

            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Failed to download video (HTTP ${response.code})")
                }
                val body = response.body ?: error("Empty response from server")
                val contentLength = body.contentLength()
                if (contentLength > MAX_DOWNLOAD_BYTES) {
                    error("Video exceeds the maximum allowed size (50 MB)")
                }

                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            total += read
                            if (total > MAX_DOWNLOAD_BYTES) {
                                outFile.delete()
                                error("Video exceeded the maximum allowed size (50 MB)")
                            }
                            output.write(buffer, 0, read)
                            if (contentLength > 0) {
                                onProgress((total.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                        output.flush()
                    }
                }
            }
            outFile
        }
    }

    private data class OEmbedInfo(val title: String?, val author: String?, val thumbnailUrl: String?)

    private fun fetchYouTubeOEmbed(videoUrl: String): OEmbedInfo? {
        return runCatching {
            val encoded = URLEncoder.encode(videoUrl, "UTF-8")
            val endpoint = "https://www.youtube.com/oembed?url=$encoded&format=json"
            val req = Request.Builder().url(endpoint).get().build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val json = JSONObject(res.body?.string() ?: return null)
                OEmbedInfo(
                    title = json.optString("title").takeIf { it.isNotBlank() },
                    author = json.optString("author_name").takeIf { it.isNotBlank() },
                    thumbnailUrl = json.optString("thumbnail_url").takeIf { it.isNotBlank() },
                )
            }
        }.getOrNull()
    }

    private fun isPrivateOrLocalHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return true
        return runCatching {
            val addr = InetAddress.getByName(host)
            addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress
        }.getOrDefault(false)
    }
}
