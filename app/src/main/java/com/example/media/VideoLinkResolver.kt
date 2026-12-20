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
            return@withContext ResolvedVideoLink.Invalid("يرجى لصق رابط فيديو أولاً.")
        }
        val uri = runCatching { Uri.parse(cleaned) }.getOrNull()
            ?: return@withContext ResolvedVideoLink.Invalid("الرابط غير صالح.")
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            return@withContext ResolvedVideoLink.Invalid("يُقبل فقط الروابط التي تبدأ بـ https:// أو http://")
        }
        val host = uri.host?.lowercase()
            ?: return@withContext ResolvedVideoLink.Invalid("لم يتم العثور على نطاق صالح في الرابط.")

        if (isPrivateOrLocalHost(host)) {
            return@withContext ResolvedVideoLink.Invalid("لا يمكن الوصول إلى روابط الشبكة المحلية.")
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
                explanationAr = "بسبب سياسات يوتيوب وحماية المحتوى، لا يُسمح بتحميل ملفات الفيديو مباشرة داخل التطبيق. يمكنك فتح الرابط لحفظ المقطع أو تسجيله ثم اختياره مباشرة من جهازك ليحوّله التطبيق فوراً.",
            )
        }
        if (host.contains("facebook.com") || host.contains("fb.watch") || host.contains("fb.com")) {
            return@withContext ResolvedVideoLink.SocialPlatformPreview(
                platformNameAr = "Facebook",
                originalUrl = cleaned,
                title = null,
                authorName = null,
                thumbnailUrl = null,
                explanationAr = "بسبب قيود الخصوصية والوصول في فيسبوك، لا يمكن سحب الفيديو تلقائياً. افتح الرابط أو احفظ الفيديو على هاتفك ثم اضغط «اختر فيديو من الجهاز» لتحويله بالصوت إلى ملصق.",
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
                explanationAr = "هذا الرابط يتبع منصة $platform ولا يوفر ملف فيديو مباشر للتحميل. احفظ الفيديو في جهازك أولاً ثم استورده مباشرة إلى المحرر الذكي.",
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

        ResolvedVideoLink.Invalid("هذا الرابط لا يشير إلى ملف فيديو مباشر (.mp4 / .webm). جرّب رابطاً مباشراً أو اختر الفيديو من الجهاز.")
    }

    suspend fun downloadDirectVideo(
        context: Context,
        url: String,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(url)
            val scheme = uri.scheme?.lowercase()
            require(scheme == "https" || scheme == "http") { "رابط غير مدعوم" }
            val host = uri.host?.lowercase() ?: error("رابط غير صالح")
            require(!isPrivateOrLocalHost(host)) { "رابط محلي غير مسموح" }

            val cacheDir = File(context.cacheDir, "video_cache").apply { mkdirs() }
            val outFile = File(cacheDir, "link_${System.currentTimeMillis()}.mp4")

            val request = Request.Builder().url(url).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("تعذر تحميل الفيديو (HTTP ${response.code})")
                }
                val body = response.body ?: error("استجابة فارغة من الخادم")
                val contentLength = body.contentLength()
                if (contentLength > MAX_DOWNLOAD_BYTES) {
                    error("حجم الفيديو أكبر من الحد المسموح (50 ميجابايت)")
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
                                error("تجاوز الفيديو الحد الأقصى المسموح (50 ميجابايت)")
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
