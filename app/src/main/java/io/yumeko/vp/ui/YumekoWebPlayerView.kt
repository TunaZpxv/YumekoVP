package io.yumeko.vp.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private const val TAG = "YumekoWebPlayer"

class YumekoAndroidBridge(
    private val onFullscreen: (Boolean) -> Unit,
    private val onEnterPip: () -> Unit
) {
    @JavascriptInterface
    fun setFullscreen(fullscreen: Boolean) {
        onFullscreen(fullscreen)
    }

    @JavascriptInterface
    fun enterPip() {
        onEnterPip()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YumekoWebPlayerView(
    serverPort: Int,
    authToken: String,
    videoId: String,
    videoTitle: String,
    isInPipMode: Boolean,
    onOpenFileChooser: (ValueCallback<Array<Uri>>, Array<String>) -> Boolean,
    onFullscreenChanged: (Boolean) -> Unit,
    onEnterPip: () -> Unit,
    onClosePlayer: () -> Unit
) {
    val streamUrl = "http://127.0.0.1:$serverPort/stream/$videoId?token=$authToken"
    val playerUrl = "http://127.0.0.1:$serverPort/index.html" +
        "?vaultStream=${Uri.encode(streamUrl)}" +
        "&vaultTitle=${Uri.encode(videoTitle)}"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        key(videoId, serverPort) {
            val webViewRef = remember { mutableStateOf<WebView?>(null) }

            DisposableEffect(Unit) {
                onDispose {
                    webViewRef.value?.apply {
                        stopLoading()
                        loadUrl("about:blank")
                        destroy()
                    }
                    webViewRef.value = null
                }
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef.value = this
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor(android.graphics.Color.BLACK)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                if (consoleMessage != null) {
                                    Log.d(
                                        TAG,
                                        "[${consoleMessage.messageLevel()}] ${consoleMessage.message()} " +
                                            "(${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})"
                                    )
                                }
                                return true
                            }

                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>?,
                                fileChooserParams: FileChooserParams?
                            ): Boolean {
                                if (filePathCallback == null) return false
                                val acceptTypes = fileChooserParams?.acceptTypes ?: arrayOf("*/*")
                                return onOpenFileChooser(filePathCallback, acceptTypes)
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                Log.e(
                                    TAG,
                                    "WebView error for ${request?.url}: ${error?.errorCode} ${error?.description}"
                                )
                            }
                        }
                        addJavascriptInterface(
                            YumekoAndroidBridge(onFullscreenChanged, onEnterPip),
                            "YumekoAndroid"
                        )
                        loadUrl(playerUrl)
                    }
                }
            )
        }

        if (!isInPipMode) {
            IconButton(
                onClick = onClosePlayer,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 12.dp, start = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to Vault",
                    tint = Color.White
                )
            }
        }
    }
}
