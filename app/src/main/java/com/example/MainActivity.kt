package com.example

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesomeMosaic
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.StickerEntity
import com.example.ui.SawtStickViewModel
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.GuideScreen
import com.example.ui.screens.LinkImportSheet
import com.example.ui.screens.PackDetailScreen
import com.example.ui.screens.PacksScreen
import com.example.ui.screens.StickerPreviewSheet
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.SawtStickTheme
import com.example.whatsapp.WhatsAppIntegration

private enum class BottomNavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    STUDIO("studio", R.string.nav_studio, Icons.Rounded.AutoAwesomeMosaic, Icons.Outlined.AutoAwesomeMosaic),
    PACKS("packs", R.string.nav_packs, Icons.Rounded.Collections, Icons.Outlined.Collections),
    GUIDE("guide", R.string.nav_guide, Icons.Rounded.MenuBook, Icons.Outlined.MenuBook),
}

class MainActivity : ComponentActivity() {
    private val viewModel: SawtStickViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val incomingVideoUri = extractSharedVideoUri(intent)
        val incomingTextUrl = extractSharedUrl(intent)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                SawtStickTheme {
                    SawtStickApp(
                        viewModel = viewModel,
                        initialSharedVideoUri = incomingVideoUri,
                        initialSharedUrl = incomingTextUrl,
                    )
                }
            }
        }
    }

    private fun extractSharedVideoUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        if (intent.type?.startsWith("video/") != true) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND) return null
        if (intent.type != "text/plain") return null
        return intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf {
            it.startsWith("http://") || it.startsWith("https://")
        }
    }
}

@Composable
fun SawtStickApp(
    viewModel: SawtStickViewModel,
    initialSharedVideoUri: Uri? = null,
    initialSharedUrl: String? = null,
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val packs by viewModel.packs.collectAsStateWithLifecycle()
    val recentStickers by viewModel.recentStickers.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val linkSheetState by viewModel.linkSheetState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    var showLinkSheet by remember { mutableStateOf(false) }
    var sharedUrlForSheet by remember { mutableStateOf("") }
    var previewStickerFromHome by remember { mutableStateOf<StickerEntity?>(null) }
    var whatsAppResultDialog by remember { mutableStateOf<Pair<String, String>?>(null) }

    val whatsAppInstalled = remember(context) {
        WhatsAppIntegration.isPackageInstalled(context, WhatsAppIntegration.PACKAGE_WHATSAPP)
    }
    val whatsAppBusinessInstalled = remember(context) {
        WhatsAppIntegration.isPackageInstalled(context, WhatsAppIntegration.PACKAGE_WHATSAPP_BUSINESS)
    }

    // Launch WhatsApp ENABLE_STICKER_PACK via StartActivityForResult (NO FLAG_ACTIVITY_NEW_TASK!)
    val addStickerPackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val validationError = result.data?.getStringExtra("validation_error")
        when {
            result.resultCode == Activity.RESULT_OK -> {
                whatsAppResultDialog = "Added to WhatsApp!" to
                    "Your sticker pack was sent to WhatsApp.\n\nTo find it: open any WhatsApp chat, tap the emoji icon, switch to the Stickers tab, and look for your pack icon along the top bar."
            }
            !validationError.isNullOrBlank() -> {
                whatsAppResultDialog = "WhatsApp rejected the pack" to
                    "Validation message from WhatsApp:\n$validationError"
            }
            else -> {
                viewModel.showMessage("Adding was canceled inside WhatsApp")
            }
        }
    }

    val pushPackToWhatsApp: (com.example.data.StickerPackEntity, String) -> Unit = { pack, preferredPkg ->
        val targetPkg = WhatsAppIntegration.resolveWhatsAppIntentTarget(context, preferredPkg)
        if (targetPkg == null) {
            whatsAppResultDialog = "WhatsApp not installed" to "Please install WhatsApp or WhatsApp Business on this device."
        } else {
            val packWithStickers = packs.find { it.pack.identifier == pack.identifier }
            val stickerFiles = packWithStickers?.stickers?.map {
                viewModel.resolveStickerFile(pack.identifier, it.webpFileName)
            }.orEmpty()
            val trayFile = viewModel.resolveStickerFile(pack.identifier, pack.trayIconFileName)
            val preCheckError = WhatsAppIntegration.validatePackForWhatsApp(
                context = context,
                pack = pack,
                stickerFiles = stickerFiles,
                trayIconFile = trayFile,
            )
            if (preCheckError != null) {
                whatsAppResultDialog = "Pack is not ready for WhatsApp" to preCheckError
            } else {
                try {
                    val intent = WhatsAppIntegration.buildAddStickerPackIntent(pack, targetPkg)
                    addStickerPackLauncher.launch(intent)
                } catch (_: ActivityNotFoundException) {
                    whatsAppResultDialog = "WhatsApp unavailable" to "Could not open WhatsApp's sticker import screen. Make sure WhatsApp is up to date."
                } catch (e: Exception) {
                    whatsAppResultDialog = "Failed to send pack" to (e.message ?: "Unexpected error")
                }
            }
        }
    }

    // Zero-permission Photo Picker (Android 11+ / backported) + SAF fallback for Android 5–10
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.loadVideo(uri)
            navController.navigate("editor")
        }
    }
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.loadVideo(uri)
            navController.navigate("editor")
        }
    }

    val launchVideoPicker = {
        val hasPhotoPicker = ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)
        if (hasPhotoPicker) {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
            )
        } else {
            openDocumentLauncher.launch(arrayOf("video/*"))
        }
    }

    // Handle incoming share intents
    LaunchedEffect(initialSharedVideoUri) {
        if (initialSharedVideoUri != null) {
            viewModel.loadVideo(initialSharedVideoUri)
            navController.navigate("editor")
        }
    }
    LaunchedEffect(initialSharedUrl) {
        if (!initialSharedUrl.isNullOrBlank()) {
            sharedUrlForSheet = initialSharedUrl
            showLinkSheet = true
            viewModel.inspectLink(initialSharedUrl)
        }
    }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in BottomNavDestination.entries.map { it.route }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(
                    windowInsets = WindowInsets.navigationBars,
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    BottomNavDestination.entries.forEach { dest ->
                        val selected = currentRoute == dest.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    navController.navigate(dest.route) {
                                        popUpTo("studio") { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = stringResource(dest.labelRes),
                                )
                            },
                            label = { Text(stringResource(dest.labelRes)) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            NavHost(
                navController = navController,
                startDestination = BottomNavDestination.STUDIO.route,
            ) {
                composable(BottomNavDestination.STUDIO.route) {
                    StudioScreen(
                        recentStickers = recentStickers,
                        totalPacks = packs.size,
                        whatsAppInstalled = whatsAppInstalled || whatsAppBusinessInstalled,
                        resolveStickerFile = viewModel::resolveStickerFile,
                        onPickVideo = launchVideoPicker,
                        onOpenLinkSheet = {
                            sharedUrlForSheet = ""
                            viewModel.resetLinkSheet()
                            showLinkSheet = true
                        },
                        onOpenPacksTab = {
                            navController.navigate(BottomNavDestination.PACKS.route) {
                                popUpTo("studio") { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onStickerClick = { sticker -> previewStickerFromHome = sticker },
                    )
                }

                composable(BottomNavDestination.PACKS.route) {
                    PacksScreen(
                        packs = packs,
                        resolveStickerFile = viewModel::resolveStickerFile,
                        onCreatePack = { name -> viewModel.createPack(name) },
                        onOpenPack = { packId -> navController.navigate("pack_detail/$packId") },
                        onAddPackToWhatsApp = { pack ->
                            val pkg = if (whatsAppInstalled) {
                                WhatsAppIntegration.PACKAGE_WHATSAPP
                            } else {
                                WhatsAppIntegration.PACKAGE_WHATSAPP_BUSINESS
                            }
                            pushPackToWhatsApp(pack, pkg)
                        },
                        onPickVideo = launchVideoPicker,
                    )
                }

                composable(BottomNavDestination.GUIDE.route) {
                    GuideScreen(
                        settings = settings,
                        whatsAppInstalled = whatsAppInstalled,
                        whatsAppBusinessInstalled = whatsAppBusinessInstalled,
                        onDurationChange = viewModel::setDefaultDurationSec,
                        onSmartAutoChange = viewModel::setSmartAutoSelect,
                        onRoundedBorderChange = viewModel::setRoundedBorderPref,
                        onQualityChange = viewModel::setDefaultQualityPref,
                    )
                }

                composable("editor") {
                    EditorScreen(
                        state = editorState,
                        packs = packs,
                        onBack = {
                            viewModel.resetEditor()
                            navController.popBackStack()
                        },
                        onRangeChange = viewModel::updateTrimRange,
                        onSmartAutoSelect = viewModel::applySmartAutoSelect,
                        onCaptionChange = viewModel::updateCaption,
                        onToggleEmoji = viewModel::toggleEmoji,
                        onRoundedChange = viewModel::setRoundedSticker,
                        onQualityChange = viewModel::setQualityPreset,
                        onSelectPack = viewModel::selectTargetPack,
                        onCreatePack = { name -> viewModel.createPack(name) },
                        onConvert = viewModel::convertCurrentSticker,
                        onSavedNavigate = { savedSticker ->
                            viewModel.resetEditor()
                            navController.navigate("pack_detail/${savedSticker.packIdentifier}") {
                                popUpTo("editor") { inclusive = true }
                            }
                        },
                    )
                }

                composable(
                    route = "pack_detail/{packId}",
                    arguments = listOf(navArgument("packId") { type = NavType.StringType }),
                ) { entry ->
                    val packId = entry.arguments?.getString("packId").orEmpty()
                    val packFlow = remember(packId) { viewModel.observePack(packId) }
                    val packWithStickers by packFlow.collectAsStateWithLifecycle(initialValue = null)

                    PackDetailScreen(
                        packWithStickers = packWithStickers,
                        whatsAppInstalled = whatsAppInstalled,
                        whatsAppBusinessInstalled = whatsAppBusinessInstalled,
                        resolveStickerFile = viewModel::resolveStickerFile,
                        onBack = { navController.popBackStack() },
                        onPickVideo = launchVideoPicker,
                        onRenamePack = { newName -> viewModel.renamePack(packId, newName) },
                        onDeletePack = {
                            viewModel.deletePack(packId) { navController.popBackStack() }
                        },
                        onDeleteSticker = viewModel::deleteSticker,
                        onPushToWhatsApp = { pack, pkg ->
                            pushPackToWhatsApp(pack, pkg)
                        },
                        onShareSoundClip = { file, mime, pkg ->
                            WhatsAppIntegration.shareMediaFile(context, file, mime, pkg)
                                .onFailure { viewModel.showMessage(it.message ?: "Could not share clip") }
                        },
                    )
                }
            }
        }
    }

    if (showLinkSheet) {
        LinkImportSheet(
            initialUrl = sharedUrlForSheet,
            state = linkSheetState,
            onDismiss = {
                showLinkSheet = false
                viewModel.resetLinkSheet()
            },
            onInspect = viewModel::inspectLink,
            onDownloadDirect = viewModel::downloadDirectVideoLink,
            onDownloadedToEditor = { localUri ->
                showLinkSheet = false
                viewModel.loadVideo(localUri)
                navController.navigate("editor")
            },
            onPickFromStorage = launchVideoPicker,
        )
    }

    previewStickerFromHome?.let { sticker ->
        StickerPreviewSheet(
            sticker = sticker,
            resolveStickerFile = viewModel::resolveStickerFile,
            whatsAppInstalled = whatsAppInstalled,
            onDismiss = { previewStickerFromHome = null },
            onShareClip = { file, mime, pkg ->
                WhatsAppIntegration.shareMediaFile(context, file, mime, pkg)
                    .onFailure { viewModel.showMessage(it.message ?: "Could not share clip") }
            },
            onDelete = {
                viewModel.deleteSticker(sticker.id)
                previewStickerFromHome = null
            },
        )
    }

    whatsAppResultDialog?.let { (title, message) ->
        AlertDialog(
            onDismissRequest = { whatsAppResultDialog = null },
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { whatsAppResultDialog = null }) {
                    Text("OK")
                }
            },
        )
    }
}
