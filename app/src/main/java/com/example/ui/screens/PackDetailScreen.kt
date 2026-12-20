package com.example.ui.screens

import android.net.Uri
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.R
import com.example.data.StickerEntity
import com.example.data.StickerPackEntity
import com.example.data.StickerPackWithStickers
import com.example.ui.components.formatBytesKb
import com.example.ui.components.formatDurationMs
import com.example.whatsapp.WhatsAppIntegration
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PackDetailScreen(
    packWithStickers: StickerPackWithStickers?,
    whatsAppInstalled: Boolean,
    whatsAppBusinessInstalled: Boolean,
    resolveStickerFile: (String, String) -> File,
    onBack: () -> Unit,
    onPickVideo: () -> Unit,
    onRenamePack: (String) -> Unit,
    onDeletePack: () -> Unit,
    onDeleteSticker: (String) -> Unit,
    onPushToWhatsApp: (StickerPackEntity, String) -> Unit,
    onShareSoundClip: (File, String, String?) -> Unit,
) {
    BackHandler(onBack = onBack)
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeletePackDialog by remember { mutableStateOf(false) }
    var selectedSticker by remember { mutableStateOf<StickerEntity?>(null) }

    val pack = packWithStickers?.pack
    val stickers = packWithStickers?.stickers.orEmpty()
    val canPush = stickers.size >= 3

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = pack?.name ?: "Pack",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            text = "${stickers.size} / 30 animated stickers",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    if (pack != null) {
                        IconButton(onClick = { showRenameDialog = true }) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Rename pack")
                        }
                        IconButton(onClick = { showDeletePackDialog = true }) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete pack",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            if (pack != null) {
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
                        if (!canPush) {
                            Text(
                                text = "Add ${3 - stickers.size} more sticker(s) before pushing this pack to WhatsApp",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = onPickVideo,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.height(50.dp),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add video")
                            }
                            Button(
                                onClick = {
                                    val pkg = when {
                                        whatsAppInstalled -> WhatsAppIntegration.PACKAGE_WHATSAPP
                                        whatsAppBusinessInstalled -> WhatsAppIntegration.PACKAGE_WHATSAPP_BUSINESS
                                        else -> WhatsAppIntegration.PACKAGE_WHATSAPP
                                    }
                                    onPushToWhatsApp(pack, pkg)
                                },
                                enabled = canPush,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("pack_detail_add_whatsapp_button"),
                            ) {
                                Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.btn_add_to_whatsapp), fontWeight = FontWeight.Bold)
                            }
                        }
                        if (canPush && whatsAppInstalled && whatsAppBusinessInstalled) {
                            TextButton(
                                onClick = {
                                    onPushToWhatsApp(pack, WhatsAppIntegration.PACKAGE_WHATSAPP_BUSINESS)
                                },
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            ) {
                                Text(stringResource(R.string.btn_add_to_whatsapp_business))
                            }
                        }
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        if (stickers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "This pack is empty",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Tap \"Add video\" to convert your first sound sticker here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 112.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(stickers, key = { it.id }) { sticker ->
                    val previewFile = resolveStickerFile(sticker.packIdentifier, sticker.previewFileName)
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { selectedSticker = sticker },
                    ) {
                        Column(modifier = Modifier.padding(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                AsyncImage(
                                    model = previewFile,
                                    contentDescription = sticker.caption.ifBlank { "Sticker" },
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (sticker.hasAudio) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(5.dp)
                                            .size(22.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(13.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = formatDurationMs(sticker.durationMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = formatBytesKb(sticker.fileSizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRenameDialog && pack != null) {
        CreatePackDialog(
            initialName = pack.name,
            title = "Rename pack",
            confirmLabel = "Save",
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                onRenamePack(newName)
                showRenameDialog = false
            },
        )
    }

    if (showDeletePackDialog) {
        AlertDialog(
            onDismissRequest = { showDeletePackDialog = false },
            title = { Text("Delete pack?", fontWeight = FontWeight.Bold) },
            text = { Text("This will delete the pack and all stickers inside it from your device.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeletePackDialog = false
                        onDeletePack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeletePackDialog = false }) { Text("Cancel") }
            },
        )
    }

    selectedSticker?.let { sticker ->
        StickerPreviewSheet(
            sticker = sticker,
            resolveStickerFile = resolveStickerFile,
            whatsAppInstalled = whatsAppInstalled,
            onDismiss = { selectedSticker = null },
            onShareClip = { file, mime, targetPkg -> onShareSoundClip(file, mime, targetPkg) },
            onDelete = {
                onDeleteSticker(sticker.id)
                selectedSticker = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StickerPreviewSheet(
    sticker: StickerEntity,
    resolveStickerFile: (String, String) -> File,
    whatsAppInstalled: Boolean,
    onDismiss: () -> Unit,
    onShareClip: (File, String, String?) -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipFile = sticker.clipMp4FileName?.let { resolveStickerFile(sticker.packIdentifier, it) }
    val audioFile = sticker.audioFileName?.let { resolveStickerFile(sticker.packIdentifier, it) }
    val previewFile = resolveStickerFile(sticker.packIdentifier, sticker.previewFileName)
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    DisposableEffect(Unit) {
        onDispose { runCatching { videoViewRef?.stopPlayback() } }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(220.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color.Black),
            ) {
                if (clipFile != null && clipFile.exists()) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setVideoURI(Uri.fromFile(clipFile))
                                setOnPreparedListener { mp ->
                                    mp.isLooping = true
                                    start()
                                }
                                videoViewRef = this
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    AsyncImage(
                        model = previewFile,
                        contentDescription = sticker.caption.ifBlank { "Sticker preview" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "WebP: ${formatBytesKb(sticker.fileSizeBytes)} / 500 KB",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "${formatDurationMs(sticker.durationMs)} • ${sticker.frameCount} frames",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            if (clipFile != null && clipFile.exists()) {
                Button(
                    onClick = {
                        onShareClip(
                            clipFile,
                            "video/mp4",
                            if (whatsAppInstalled) WhatsAppIntegration.PACKAGE_WHATSAPP else null,
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("share_sound_clip_button"),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_share_sound_clip), fontWeight = FontWeight.Bold)
                }
            }

            if (audioFile != null && audioFile.exists() && sticker.hasAudio) {
                OutlinedButton(
                    onClick = {
                        onShareClip(
                            audioFile,
                            "audio/mp4",
                            if (whatsAppInstalled) WhatsAppIntegration.PACKAGE_WHATSAPP else null,
                        )
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("share_audio_only_button"),
                ) {
                    Icon(Icons.Rounded.Audiotrack, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.btn_share_audio_only))
                }
            }

            TextButton(
                onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.height(48.dp),
            ) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.cd_delete_sticker))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Delete sticker")
            }
        }
    }
}
