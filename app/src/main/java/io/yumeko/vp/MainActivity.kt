package io.yumeko.vp

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.yumeko.vp.crypto.PinSecurityManager
import io.yumeko.vp.data.VaultRepository
import io.yumeko.vp.data.VaultVideoItem
import io.yumeko.vp.server.EncryptedVaultStreamServer
import io.yumeko.vp.ui.PinLockScreen
import io.yumeko.vp.ui.VaultHomeScreen
import io.yumeko.vp.ui.VideoDetailScreen
import io.yumeko.vp.update.AppUpdater
import io.yumeko.vp.update.UpdateRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.crypto.SecretKey

class MainActivity : ComponentActivity() {
    private lateinit var pinManager: PinSecurityManager
    private lateinit var vaultRepo: VaultRepository
    private lateinit var streamServer: EncryptedVaultStreamServer

    private var vaultKeyState by mutableStateOf<SecretKey?>(null)
    private var videosState by mutableStateOf<List<VaultVideoItem>>(emptyList())
    private var activeVideoState by mutableStateOf<VaultVideoItem?>(null)
    private var isPlayerFullscreenState by mutableStateOf(false)
    private var isImportingState by mutableStateOf(false)
    private var pinErrorState by mutableStateOf<String?>(null)
    private var lockoutSecondsState by mutableStateOf(0L)
    private var isUnlockingState by mutableStateOf(false)

    private var activeWebViewRef: WebView? = null
    private var suppressAutoLockOnce = false
    private var pendingWebFileCallback: ValueCallback<Array<Uri>>? = null

    private val webFileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        suppressAutoLockOnce = false
        val cb = pendingWebFileCallback
        pendingWebFileCallback = null
        if (cb != null) {
            cb.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
        }
    }

    private val galleryPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        suppressAutoLockOnce = false
        val key = vaultKeyState ?: return@registerForActivityResult
        if (uri != null) {
            isImportingState = true
            Thread {
                try {
                    vaultRepo.importFromGallery(uri, key)
                    val refreshed = vaultRepo.loadIndex(key)
                    runOnUiThread {
                        videosState = refreshed
                        isImportingState = false
                    }
                } catch (_: Exception) {
                    runOnUiThread { isImportingState = false }
                }
            }.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        window.statusBarColor = android.graphics.Color.parseColor("#07070B")
        window.navigationBarColor = android.graphics.Color.parseColor("#07070B")
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        pinManager = PinSecurityManager(applicationContext)
        vaultRepo = VaultRepository(applicationContext)
        streamServer = EncryptedVaultStreamServer(applicationContext, vaultRepo)

        setContent {
            val scope = rememberCoroutineScope()
            var hasPin by remember { mutableStateOf(pinManager.hasPin()) }
            var autoLock by remember { mutableStateOf(pinManager.isAutoLockEnabled()) }
            var startMuted by remember { mutableStateOf(pinManager.isStartMutedEnabled()) }

            // GitHub Auto-Update state
            var availableUpdate by remember { mutableStateOf<UpdateRelease?>(null) }
            var isDownloadingUpdate by remember { mutableStateOf(false) }
            var downloadProgress by remember { mutableStateOf(0) }
            var updateError by remember { mutableStateOf<String?>(null) }
            var downloadedApkFile by remember { mutableStateOf<File?>(null) }

            LaunchedEffect(Unit) {
                val found = withContext(Dispatchers.IO) {
                    AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
                }
                if (found != null) {
                    availableUpdate = found
                }
            }

            LaunchedEffect(lockoutSecondsState) {
                while (lockoutSecondsState > 0) {
                    delay(1000)
                    lockoutSecondsState = pinManager.remainingLockoutSeconds()
                }
            }

            BackHandler(enabled = activeVideoState != null) {
                if (isPlayerFullscreenState) {
                    isPlayerFullscreenState = false
                    applyFullscreenSystemUi(false)
                    activeWebViewRef?.evaluateJavascript(
                        "window.__yumekoSetFullscreen && window.__yumekoSetFullscreen(false)",
                        null
                    )
                } else {
                    activeVideoState = null
                    isPlayerFullscreenState = false
                    applyFullscreenSystemUi(false)
                }
            }

            val currentKey = vaultKeyState
            val currentVideo = activeVideoState

            LaunchedEffect(currentVideo != null, isPlayerFullscreenState) {
                applyFullscreenSystemUi(currentVideo != null && isPlayerFullscreenState)
            }

            when {
                currentKey == null -> {
                    PinLockScreen(
                        isSetupMode = !hasPin,
                        lockoutSeconds = lockoutSecondsState,
                        isUnlocking = isUnlockingState,
                        errorMessage = pinErrorState,
                        onPinComplete = { pin ->
                            if (isUnlockingState) return@PinLockScreen
                            isUnlockingState = true
                            pinErrorState = null
                            scope.launch(Dispatchers.IO) {
                                try {
                                    if (!hasPin) {
                                        val key = pinManager.createPin(pin)
                                        streamServer.start(key)
                                        val items = vaultRepo.loadIndex(key)
                                        withContext(Dispatchers.Main) {
                                            hasPin = true
                                            vaultKeyState = key
                                            videosState = items
                                            isUnlockingState = false
                                        }
                                    } else {
                                        val key = pinManager.verifyPin(pin)
                                        if (key != null) {
                                            streamServer.start(key)
                                            val items = vaultRepo.loadIndex(key)
                                            withContext(Dispatchers.Main) {
                                                vaultKeyState = key
                                                videosState = items
                                                isUnlockingState = false
                                            }
                                        } else {
                                            val lock = pinManager.remainingLockoutSeconds()
                                            withContext(Dispatchers.Main) {
                                                lockoutSecondsState = lock
                                                pinErrorState = if (lock > 0) {
                                                    "${lock}s kilitlendi"
                                                } else {
                                                    "Hatalı PIN"
                                                }
                                                isUnlockingState = false
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        pinErrorState = e.message ?: "Güvenlik hatası"
                                        isUnlockingState = false
                                    }
                                }
                            }
                        }
                    )
                }

                currentVideo != null -> {
                    VideoDetailScreen(
                        serverPort = streamServer.port,
                        authToken = streamServer.authToken,
                        video = currentVideo,
                        allVideos = videosState,
                        isFullscreen = isPlayerFullscreenState,
                        startMuted = startMuted,
                        loadThumbnail = { id -> vaultRepo.loadDecryptedThumbnail(id, currentKey) },
                        onSelectVideo = { nextItem ->
                            activeVideoState = nextItem
                        },
                        onEditMetadata = { item, newTitle, newDesc ->
                            scope.launch(Dispatchers.IO) {
                                vaultRepo.updateVideoMetadata(item.id, newTitle, newDesc, currentKey)
                                val updated = vaultRepo.loadIndex(currentKey)
                                withContext(Dispatchers.Main) {
                                    videosState = updated
                                    activeVideoState = updated.firstOrNull { it.id == item.id }
                                }
                            }
                        },
                        onWebViewReady = { wv -> activeWebViewRef = wv },
                        onOpenFileChooser = { callback, _ ->
                            pendingWebFileCallback?.onReceiveValue(null)
                            pendingWebFileCallback = callback
                            suppressAutoLockOnce = true
                            try {
                                webFileChooserLauncher.launch(arrayOf("*/*"))
                                true
                            } catch (_: Exception) {
                                suppressAutoLockOnce = false
                                pendingWebFileCallback = null
                                false
                            }
                        },
                        onFullscreenChanged = { fs ->
                            runOnUiThread {
                                isPlayerFullscreenState = fs
                                applyFullscreenSystemUi(fs)
                            }
                        },
                        onToggleOrientation = {
                            runOnUiThread {
                                val isPortrait =
                                    resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                                requestedOrientation = if (isPortrait) {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                }
                            }
                        },
                        onBackToFeed = {
                            isPlayerFullscreenState = false
                            activeVideoState = null
                            applyFullscreenSystemUi(false)
                        }
                    )
                }

                else -> {
                    VaultHomeScreen(
                        videos = videosState,
                        isImporting = isImportingState,
                        autoLockEnabled = autoLock,
                        startMutedEnabled = startMuted,
                        loadThumbnail = { id -> vaultRepo.loadDecryptedThumbnail(id, currentKey) },
                        onImportFromGallery = {
                            suppressAutoLockOnce = true
                            galleryPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        onPlayVideo = { item ->
                            isPlayerFullscreenState = false
                            applyFullscreenSystemUi(false)
                            activeVideoState = item
                        },
                        onEditMetadata = { item, newTitle, newDesc ->
                            scope.launch(Dispatchers.IO) {
                                vaultRepo.updateVideoMetadata(item.id, newTitle, newDesc, currentKey)
                                val updated = vaultRepo.loadIndex(currentKey)
                                withContext(Dispatchers.Main) { videosState = updated }
                            }
                        },
                        onDeleteVideo = { item ->
                            scope.launch(Dispatchers.IO) {
                                vaultRepo.deleteVideo(item.id, currentKey)
                                val updated = vaultRepo.loadIndex(currentKey)
                                withContext(Dispatchers.Main) { videosState = updated }
                            }
                        },
                        onLockVault = { lockVault() },
                        onToggleAutoLock = { enabled ->
                            autoLock = enabled
                            pinManager.setAutoLockEnabled(enabled)
                        },
                        onToggleStartMuted = { enabled ->
                            startMuted = enabled
                            pinManager.setStartMutedEnabled(enabled)
                        },
                        onChangePin = { oldP, newP -> pinManager.changePin(oldP, newP) }
                    )
                }
            }

            // GitHub Auto-Update Prompt ("Güncelle" / "Sonra")
            availableUpdate?.let { rel ->
                AlertDialog(
                    onDismissRequest = {
                        if (!isDownloadingUpdate) availableUpdate = null
                    },
                    containerColor = Color(0xFF1F1F1F),
                    title = {
                        Text(
                            "Yeni Güncelleme Mevcut (${rel.tagName})",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                if (rel.notes.isNotBlank()) rel.notes.take(280)
                                else "YumekoVP için yeni sürüm (${rel.versionName}) GitHub'da yayınlandı.",
                                color = Color(0xFFD4D4D8),
                                fontSize = 13.sp
                            )
                            if (isDownloadingUpdate) {
                                Spacer(Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = { downloadProgress / 100f },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = Color(0xFFE50914),
                                    trackColor = Color.White.copy(alpha = 0.15f)
                                )
                                Text(
                                    "İndiriliyor: %$downloadProgress",
                                    color = Color.White.copy(alpha = 0.8f),
                                    fontSize = 12.sp
                                )
                            }
                            updateError?.let { err ->
                                Text(err, color = Color(0xFFFF4D58), fontSize = 12.sp)
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = !isDownloadingUpdate,
                            onClick = {
                                val readyApk = downloadedApkFile
                                if (readyApk != null && readyApk.exists()) {
                                    suppressAutoLockOnce = true
                                    val started = AppUpdater.installApk(this@MainActivity, readyApk)
                                    if (started) availableUpdate = null
                                    return@TextButton
                                }

                                isDownloadingUpdate = true
                                downloadProgress = 0
                                updateError = null
                                scope.launch(Dispatchers.IO) {
                                    try {
                                        val apk = AppUpdater.downloadApk(
                                            applicationContext,
                                            rel.apkUrl
                                        ) { pct ->
                                            runOnUiThread { downloadProgress = pct }
                                        }
                                        withContext(Dispatchers.Main) {
                                            downloadedApkFile = apk
                                            isDownloadingUpdate = false
                                            suppressAutoLockOnce = true
                                            val started = AppUpdater.installApk(this@MainActivity, apk)
                                            if (started) {
                                                availableUpdate = null
                                            } else {
                                                updateError = "Bilinmeyen kaynak izni verip tekrar 'Güncelle'ye dokunun."
                                            }
                                        }
                                    } catch (e: Exception) {
                                        withContext(Dispatchers.Main) {
                                            isDownloadingUpdate = false
                                            updateError = e.message ?: "İndirme başarısız"
                                        }
                                    }
                                }
                            }
                        ) {
                            Text(
                                if (downloadedApkFile != null) "Kur" else "Güncelle",
                                color = Color(0xFFE50914),
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    dismissButton = {
                        if (!isDownloadingUpdate) {
                            TextButton(onClick = { availableUpdate = null }) {
                                Text("Sonra", color = Color.White.copy(alpha = 0.8f))
                            }
                        }
                    }
                )
            }
        }
    }

    private fun lockVault() {
        isPlayerFullscreenState = false
        activeVideoState = null
        vaultKeyState = null
        videosState = emptyList()
        streamServer.updateKey(null)
        applyFullscreenSystemUi(false)
    }

    private fun applyFullscreenSystemUi(fullscreen: Boolean) {
        val ctrl = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            ctrl.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
            // Allow BOTH Portrait and Landscape fullscreen freely
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        } else {
            ctrl.show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && activeVideoState != null && isPlayerFullscreenState) {
            val ctrl = WindowCompat.getInsetsController(window, window.decorView)
            ctrl.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStop() {
        super.onStop()
        activeWebViewRef?.evaluateJavascript(
            "window.__yumekoPause && window.__yumekoPause()",
            null
        )
        if (pinManager.isAutoLockEnabled() &&
            !suppressAutoLockOnce &&
            !isChangingConfigurations
        ) {
            lockVault()
        }
    }

    override fun onDestroy() {
        streamServer.stop()
        super.onDestroy()
    }
}
