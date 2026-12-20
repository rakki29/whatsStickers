package com.example.whatsapp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.example.BuildConfig
import com.example.data.AppDatabase
import com.example.data.StickerPackEntity
import java.io.File
import java.io.FileNotFoundException

/**
 * Official WhatsApp Sticker ContentProvider implementation.
 * Exposes Room-persisted sticker packs and generated WebP/PNG assets securely to WhatsApp
 * using the com.whatsapp.sticker.READ permission declared in AndroidManifest.xml.
 */
class StickerContentProvider : ContentProvider() {

    private val matcher = UriMatcher(UriMatcher.NO_MATCH)

    override fun onCreate(): Boolean {
        val authority = BuildConfig.CONTENT_PROVIDER_AUTHORITY
        matcher.addURI(authority, METADATA, CODE_METADATA)
        matcher.addURI(authority, "$METADATA/*", CODE_METADATA_SINGLE)
        matcher.addURI(authority, "$STICKERS/*", CODE_STICKERS)
        matcher.addURI(authority, "$STICKERS_ASSET/*/*", CODE_ASSET)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val ctx = context ?: throw IllegalStateException("Context unavailable")
        val dao = AppDatabase.getInstance(ctx).stickerDao()

        return when (matcher.match(uri)) {
            CODE_METADATA -> buildPackCursor(uri, dao.getAllPacksSync())
            CODE_METADATA_SINGLE -> {
                val packId = uri.lastPathSegment ?: return buildPackCursor(uri, emptyList())
                val pack = dao.getPackSync(packId)
                buildPackCursor(uri, listOfNotNull(pack))
            }
            CODE_STICKERS -> {
                val packId = uri.lastPathSegment ?: return emptyStickersCursor(uri)
                val stickers = dao.getStickersForPackSync(packId)
                val cursor = MatrixCursor(
                    arrayOf(
                        STICKER_FILE_NAME_IN_QUERY,
                        STICKER_FILE_EMOJI_IN_QUERY,
                        STICKER_ACCESSIBILITY_TEXT_IN_QUERY,
                    ),
                )
                for (sticker in stickers) {
                    val accessText = sticker.caption.ifBlank { "Animated sticker" }
                    cursor.addRow(arrayOf(sticker.webpFileName, sticker.emojisCsv, accessText))
                }
                cursor.setNotificationUri(ctx.contentResolver, uri)
                cursor
            }
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        if (matcher.match(uri) != CODE_ASSET) {
            throw FileNotFoundException("Unsupported asset URI: $uri")
        }
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        val segments = uri.pathSegments
        if (segments.size < 3) {
            throw FileNotFoundException("Invalid sticker asset path: $uri")
        }
        val packId = segments[segments.size - 2]
        val fileName = segments[segments.size - 1]

        // Strict path canonicalization to prevent traversal attacks
        val packsRoot = File(ctx.filesDir, "sticker_packs").canonicalFile
        val packDir = File(packsRoot, packId).canonicalFile
        if (!packDir.path.startsWith(packsRoot.path)) {
            throw FileNotFoundException("Invalid pack directory")
        }
        val targetFile = File(packDir, fileName).canonicalFile
        if (!targetFile.path.startsWith(packDir.path) || !targetFile.exists()) {
            throw FileNotFoundException("Sticker file not found: $fileName")
        }

        val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0L, targetFile.length())
    }

    override fun getType(uri: Uri): String {
        val authority = BuildConfig.CONTENT_PROVIDER_AUTHORITY
        return when (matcher.match(uri)) {
            CODE_METADATA -> "vnd.android.cursor.dir/vnd.$authority.$METADATA"
            CODE_METADATA_SINGLE -> "vnd.android.cursor.item/vnd.$authority.$METADATA"
            CODE_STICKERS -> "vnd.android.cursor.dir/vnd.$authority.$STICKERS"
            CODE_ASSET -> if (uri.lastPathSegment?.endsWith(".png", true) == true) {
                "image/png"
            } else {
                "image/webp"
            }
            else -> throw IllegalArgumentException("Unknown URI: $uri")
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    private fun buildPackCursor(uri: Uri, packs: List<StickerPackEntity>): Cursor {
        val cursor = MatrixCursor(
            arrayOf(
                STICKER_PACK_IDENTIFIER_IN_QUERY,
                STICKER_PACK_NAME_IN_QUERY,
                STICKER_PACK_PUBLISHER_IN_QUERY,
                STICKER_PACK_ICON_IN_QUERY,
                ANDROID_APP_DOWNLOAD_LINK_IN_QUERY,
                IOS_APP_DOWNLOAD_LINK_IN_QUERY,
                PUBLISHER_EMAIL,
                PUBLISHER_WEBSITE,
                PRIVACY_POLICY_WEBSITE,
                LICENSE_AGREEMENT_WEBSITE,
                IMAGE_DATA_VERSION,
                AVOID_CACHE,
                ANIMATED_STICKER_PACK,
            ),
        )
        for (pack in packs) {
            cursor.addRow(
                arrayOf<Any>(
                    pack.identifier,
                    pack.name,
                    pack.publisher,
                    pack.trayIconFileName,
                    "",
                    "",
                    "",
                    "",
                    "",
                    "",
                    pack.imageDataVersion.toString(),
                    0,
                    if (pack.isAnimated) 1 else 0,
                ),
            )
        }
        context?.contentResolver?.let { cursor.setNotificationUri(it, uri) }
        return cursor
    }

    private fun emptyStickersCursor(uri: Uri): Cursor {
        val cursor = MatrixCursor(
            arrayOf(
                STICKER_FILE_NAME_IN_QUERY,
                STICKER_FILE_EMOJI_IN_QUERY,
                STICKER_ACCESSIBILITY_TEXT_IN_QUERY,
            ),
        )
        context?.contentResolver?.let { cursor.setNotificationUri(it, uri) }
        return cursor
    }

    companion object {
        const val METADATA = "metadata"
        const val STICKERS = "stickers"
        const val STICKERS_ASSET = "stickers_asset"

        const val STICKER_PACK_IDENTIFIER_IN_QUERY = "sticker_pack_identifier"
        const val STICKER_PACK_NAME_IN_QUERY = "sticker_pack_name"
        const val STICKER_PACK_PUBLISHER_IN_QUERY = "sticker_pack_publisher"
        const val STICKER_PACK_ICON_IN_QUERY = "sticker_pack_icon"
        const val ANDROID_APP_DOWNLOAD_LINK_IN_QUERY = "android_play_store_link"
        const val IOS_APP_DOWNLOAD_LINK_IN_QUERY = "ios_app_download_link"
        const val PUBLISHER_EMAIL = "sticker_pack_publisher_email"
        const val PUBLISHER_WEBSITE = "sticker_pack_publisher_website"
        const val PRIVACY_POLICY_WEBSITE = "sticker_pack_privacy_policy_website"
        const val LICENSE_AGREEMENT_WEBSITE = "sticker_pack_license_agreement_website"
        const val IMAGE_DATA_VERSION = "image_data_version"
        const val AVOID_CACHE = "whatsapp_will_not_cache_stickers"
        const val ANIMATED_STICKER_PACK = "animated_sticker_pack"

        const val STICKER_FILE_NAME_IN_QUERY = "sticker_file_name"
        const val STICKER_FILE_EMOJI_IN_QUERY = "sticker_emoji"
        const val STICKER_ACCESSIBILITY_TEXT_IN_QUERY = "sticker_accessibility_text"

        private const val CODE_METADATA = 1
        private const val CODE_METADATA_SINGLE = 2
        private const val CODE_STICKERS = 3
        private const val CODE_ASSET = 4
    }
}
