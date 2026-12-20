package com.example.whatsapp

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.StickerPackEntity
import java.io.File

object WhatsAppIntegration {
    const val PACKAGE_WHATSAPP = "com.whatsapp"
    const val PACKAGE_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    private const val ACTION_ENABLE_STICKER_PACK = "com.whatsapp.intent.action.ENABLE_STICKER_PACK"

    const val EXTRA_STICKER_PACK_ID = "sticker_pack_id"
    const val EXTRA_STICKER_PACK_AUTHORITY = "sticker_pack_authority"
    const val EXTRA_STICKER_PACK_NAME = "sticker_pack_name"

    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun validatePackForWhatsApp(
        context: Context,
        pack: StickerPackEntity,
        stickerFiles: List<File>,
        trayIconFile: File,
    ): String? {
        if (stickerFiles.size < 3) {
            return "WhatsApp requires at least 3 stickers per pack (currently ${stickerFiles.size})."
        }
        if (stickerFiles.size > 30) {
            return "WhatsApp allows a maximum of 30 stickers per pack."
        }
        if (!trayIconFile.exists()) {
            return "Pack tray icon (tray.png) is missing."
        }
        if (trayIconFile.length() > com.example.media.AnimatedWebpMuxer.WHATSAPP_MAX_TRAY_BYTES) {
            return "Pack tray icon (${trayIconFile.length() / 1024} KB) exceeds WhatsApp's 50 KB limit."
        }
        for (file in stickerFiles) {
            val error = com.example.media.AnimatedWebpMuxer.validateAnimatedWebp(file)
            if (error != null) return error
        }
        return null
    }

    fun buildAddStickerPackIntent(
        pack: StickerPackEntity,
        targetPackage: String? = null,
    ): Intent {
        // IMPORTANT: Do NOT set FLAG_ACTIVITY_NEW_TASK — WhatsApp requires startActivityForResult
        // to identify the calling app and return validation_error results properly.
        return Intent(ACTION_ENABLE_STICKER_PACK).apply {
            putExtra(EXTRA_STICKER_PACK_ID, pack.identifier)
            putExtra(EXTRA_STICKER_PACK_AUTHORITY, BuildConfig.CONTENT_PROVIDER_AUTHORITY)
            putExtra(EXTRA_STICKER_PACK_NAME, pack.name)
            if (!targetPackage.isNullOrBlank()) {
                `package` = targetPackage
            }
        }
    }

    fun resolveWhatsAppIntentTarget(context: Context, preferredPackage: String): String? {
        return when {
            isPackageInstalled(context, preferredPackage) -> preferredPackage
            isPackageInstalled(context, PACKAGE_WHATSAPP) -> PACKAGE_WHATSAPP
            isPackageInstalled(context, PACKAGE_WHATSAPP_BUSINESS) -> PACKAGE_WHATSAPP_BUSINESS
            else -> null
        }
    }

    fun shareMediaFile(
        context: Context,
        file: File,
        mimeType: String,
        targetPackage: String? = null,
        chooserTitle: String = "Share sound sticker",
    ): Result<Unit> {
        return runCatching {
            require(file.exists()) { "File not found on device" }
            val authority = "${context.packageName}.fileprovider"
            val uri: Uri = FileProvider.getUriForFile(context, authority, file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (!targetPackage.isNullOrBlank() && isPackageInstalled(context, targetPackage)) {
                    `package` = targetPackage
                }
            }
            val launchIntent = if (sendIntent.`package` != null) {
                sendIntent
            } else {
                Intent.createChooser(sendIntent, chooserTitle)
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        }
    }

    fun openExternalUrl(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
