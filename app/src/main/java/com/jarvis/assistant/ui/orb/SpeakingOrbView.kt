package com.jarvis.assistant.ui.orb

import android.annotation.SuppressLint
import android.graphics.Color
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import org.json.JSONArray
import org.json.JSONObject

enum class OrbState(val wireValue: String) {
    LISTENING("listening"),
    THINKING("thinking"),
    SEARCHING("searching"),
    SPEAKING("speaking"),
    DONE("done")
}

enum class CaptionWho(val wireValue: String) {
    USER("user"),
    AI("ai")
}

data class WordTiming(
    val word: String,
    val startSec: Double,
    val endSec: Double
)

@Stable
class SpeakingOrbBridge {
    private var webView: WebView? = null
    private var pageReady by mutableStateOf(false)
    private var pendingState: OrbState = OrbState.LISTENING
    private var pendingDarkTheme: Boolean = true
    private var pendingLevel: Float = 0f

    internal fun attach(view: WebView) {
        webView = view
    }

    internal fun markReady() {
        pageReady = true
        setDarkTheme(pendingDarkTheme)
        setState(pendingState)
        setAudioLevel(pendingLevel)
    }

    internal fun detach() {
        webView = null
        pageReady = false
    }

    fun setDarkTheme(isDark: Boolean) {
        pendingDarkTheme = isDark
        val view = webView ?: return
        if (!pageReady) return
        view.post {
            view.setBackgroundColor(if (isDark) Color.BLACK else Color.WHITE)
            view.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setTheme($isDark);", null)
        }
    }

    fun setState(state: OrbState) {
        pendingState = state
        val view = webView ?: return
        if (!pageReady) return
        val quoted = JSONObject.quote(state.wireValue)
        view.post {
            view.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setState($quoted);", null)
        }
    }

    fun setAudioLevel(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        pendingLevel = clamped
        val view = webView ?: return
        if (!pageReady) return
        view.post {
            view.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.setAudioLevel($clamped);", null)
        }
    }

    fun renderCaption(
        text: String,
        who: CaptionWho,
        wordTimings: List<WordTiming>? = null
    ) {
        val view = webView ?: return
        if (!pageReady) return
        val quotedText = JSONObject.quote(text)
        val quotedWho = JSONObject.quote(who.wireValue)
        val timingsJs = if (wordTimings.isNullOrEmpty()) {
            "null"
        } else {
            JSONArray().apply {
                wordTimings.forEach { timing ->
                    put(
                        JSONObject().apply {
                            put("w", timing.word)
                            put("start", timing.startSec)
                            put("end", timing.endSec)
                        }
                    )
                }
            }.toString()
        }
        view.post {
            view.evaluateJavascript(
                "window.JarvisOrb && window.JarvisOrb.renderCaption($quotedText, $quotedWho, $timingsJs);",
                null
            )
        }
    }

    fun clearCaption() {
        val view = webView ?: return
        if (!pageReady) return
        view.post {
            view.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.clearCaption();", null)
        }
    }

    fun sayWithBrowserTts(text: String) {
        val view = webView ?: return
        if (!pageReady) return
        val quoted = JSONObject.quote(text)
        view.post {
            view.evaluateJavascript("window.JarvisOrb && window.JarvisOrb.say($quoted);", null)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SpeakingOrbView(
    bridge: SpeakingOrbBridge,
    state: OrbState,
    isDarkTheme: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val webView = remember(context) {
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()

        WebView(context).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor(if (isDarkTheme) Color.BLACK else Color.WHITE)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_NO_CACHE
                mediaPlaybackRequiresUserGesture = true
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    return if (uri.host == "appassets.androidplatform.net") {
                        assetLoader.shouldInterceptRequest(uri)
                    } else {
                        // Block all remote/external requests from the orb WebView.
                        WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), null)
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true

                override fun onPageFinished(view: WebView?, url: String?) {
                    bridge.markReady()
                }
            }

            bridge.attach(this)
            loadUrl("https://appassets.androidplatform.net/assets/speaking-orb/index.html")
        }
    }

    LaunchedEffect(state) {
        bridge.setState(state)
    }

    LaunchedEffect(isDarkTheme) {
        bridge.setDarkTheme(isDarkTheme)
    }

    DisposableEffect(webView) {
        onDispose {
            bridge.detach()
            webView.stopLoading()
            webView.destroy()
        }
    }

    AndroidView(
        factory = { webView },
        modifier = modifier
    )
}
