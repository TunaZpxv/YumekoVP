package io.yumeko.vp

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import android.webkit.ValueCallback
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.yumeko.vp.crypto.PinSecurityManager
import io.yumeko.vp.data.VaultRepository
import io.yumeko.vp.data.VaultVideoItem
import io.yumeko.vp.server.EncryptedVaultStreamServer
import io.yumeko.vp.ui.PinLockScreen
import io.yumeko.vp.ui.VaultHomeScreen
import io.yumeko.vp.ui.YumekoWebPlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.crypto.SecretKey

class MainActivity : ComponentActivity() {
    private lateinit var pinManager: PinSecurityManager
    private lateinit var vaultRepo: VaultRepository
    private lateinit var streamServer: EncryptedVaultStreamServer

    private var vaultKeyState by mutableStateOf<SecretKey?>(null)
    private var videosState by mutableStateOf<List<VaultVideoItem>>(emptyList())
    private var activeVideoState by mutableStateOf<VaultVideoItem?>(null)
    private var isImportingState by mutableStateOf(false)
    private var isInPipState by mutableStateOf(false)
    private var pinErrorState by mutableStateOf<String?>(null)
    private var lockoutSecondsState by mutableStateOf(0L)
    private var isUnlockingState by mutableStateOf(false)

    private var pendingWebFileCallback: ValueCallback<Array<Uri>>? = null

    private val webFileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val cb = pendingWebFileCallback
        pendingWebFileCallback = null
        if (cb != null) {
            cb.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
        }
    }

    private val galleryPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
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

        pinManager = PinSecurityManager(applicationContext)
        vaultRepo = VaultRepository(applicationContext)
        streamServer = EncryptedVaultStreamServer(applicationContext, vaultRepo)

        setContent {
            val scope = rememberCoroutineScope()
            var hasPin by remember { mutableStateOf(pinManager.hasPin()) }
            var autoLock by remember { mutableStateOf(pinManager.isAutoLockEnabled()) }

            LaunchedEffect(lockoutSecondsState) {
                while (lockoutSecondsState > 0) {
                    delay(1000)
                    lockoutSecondsState = pinManager.remainingLockoutSeconds()
                }
            }

            BackHandler(enabled = activeVideoState != null) {
                activeVideoState = null
                applyFullscreenSystemUi(false)
            }

            val currentKey = vaultKeyState
            val currentVideo = activeVideoState

            when {
                currentKey == null -> {
                    PinLockScreen(
                        isSetupMode = !hasPin,
                        lockoutSeconds = lockoutSecondsState,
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
                                                    "Locked for ${lock}s"
                                                } else {
                                                    "Incorrect PIN"
                                                }
                                                isUnlockingState = false
                                            }
                                        }
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        pinErrorState = e.message ?: "Security error"
                                        isUnlockingState = false
                                    }
                                }
                            }
                        }
                    )
                }

                currentVideo != null -> {
                    YumekoWebPlayerView(
                        serverPort = streamServer.port,
                        authToken = streamServer.authToken,
                        videoId = currentVideo.id,
                        videoTitle = currentVideo.title,
                        isInPipMode = isInPipState,
                        onOpenFileChooser = { callback, _ ->
                            pendingWebFileCallback?.onReceiveValue(null)
                            pendingWebFileCallback = callback
                            try {
                                webFileChooserLauncher.launch(arrayOf("*/*"))
                                true
                            } catch (_: Exception) {
                                pendingWebFileCallback = null
                                false
                            }
                        },
                        onFullscreenChanged = { fs ->
                            runOnUiThread { applyFullscreenSystemUi(fs) }
                        },
                        onEnterPip = {
                            runOnUiThread { enterAndroidPip() }
                        },
                        onClosePlayer = {
                            runOnUiThread {
                                activeVideoState = null
                                applyFullscreenSystemUi(false)
                            }
                        }
                    )
                }

                else -> {
                    VaultHomeScreen(
                        videos = videosState,
                        isImporting = isImportingState,
                        autoLockEnabled = autoLock,
                        loadThumbnail = { id -> vaultRepo.loadDecryptedThumbnail(id, currentKey) },
                        onImportFromGallery = {
                            galleryPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        onPlayVideo = { item -> activeVideoState = item },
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
                        onChangePin = { oldP, newP -> pinManager.changePin(oldP, newP) }
                    )
                }
            }
        }
    }

    private fun lockVault() {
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
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ctrl.show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun enterAndroidPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activeVideoState != null) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (activeVideoState != null) {
            enterAndroidPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipState = isInPictureInPictureMode
    }

    override fun onStop() {
        super.onStop()
        if (pinManager.isAutoLockEnabled() && !isInPictureInPictureMode && !isChangingConfigurations) {
            lockVault()
        }
    }

    override fun onDestroy() {
        streamServer.stop()
        super.onDestroy()
    }
}
