package io.yumeko.vp.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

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
    val playerUrl = "http://127.0.0.1:$serverPort/player/index.html" +
        "?vaultStream=${Uri.encode(streamUrl)}" +
        "&vaultTitle=${Uri.encode(videoTitle)}"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    webChromeClient = object : WebChromeClient() {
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
                    webViewClient = WebViewClient()
                    addJavascriptInterface(
                        YumekoAndroidBridge(onFullscreenChanged, onEnterPip),
                        "YumekoAndroid"
                    )
                    loadUrl(playerUrl)
                }
            }
        )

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
