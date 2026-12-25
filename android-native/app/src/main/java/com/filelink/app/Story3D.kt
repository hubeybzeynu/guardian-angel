package com.filelink.app

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

private const val HOST = "story.filelink.local"

/** An emulator draws 3D with the processor. Only our own test pictures are taken there. */
private val emulator get() = Build.FINGERPRINT.contains("generic") || Build.PRODUCT.contains("sdk")

private class Tell(val said: (String) -> Unit) {
    @JavascriptInterface fun tell(m: String) = said(m)
}

/** The page and its pictures come from the app itself (assets/story3d). Nothing is asked from the internet. */
private fun fromApp(ctx: Context, path: String): WebResourceResponse {
    val name = path.trimStart('/').ifBlank { "index.html" }
    val type = when (name.substringAfterLast('.')) { "html" -> "text/html"; "webp" -> "image/webp"; "png" -> "image/png"; "woff2" -> "font/woff2"; else -> "application/octet-stream" }
    return runCatching { WebResourceResponse(type, if (type == "text/html") "utf-8" else null, ctx.assets.open("story3d/$name")) }
        .getOrElse { WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream()) }
}

/**
 * The introduction in 3D, the same as on the website (src/story3d): a desk that plays by itself and can be turned with one finger,
 * zoomed and moved with two. [onFail] when this phone cannot show it; then it is told with pictures.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Story3D(onDone: () -> Unit, onFail: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }
    val ground = MaterialTheme.colorScheme.background
    val dark = ground == Color.Black
    val density = LocalDensity.current
    val top = with(density) { WindowInsets.statusBars.getTop(density).toDp().value.toInt() }
    // An old system part may stop without a word.
    LaunchedEffect(Unit) { delay(if (emulator) 60_000 else 7_000); if (!ready) onFail() }
    // The status bar may be measured after the page was asked for.
    LaunchedEffect(top, ready) { if (ready) web?.evaluateJavascript("document.querySelector('.s3').style.setProperty('--top','${top}px')", null) }
    BackHandler(enabled = step > 0) { web?.evaluateJavascript("document.querySelector('.s3-back').click()", null) }
    Box(Modifier.fillMaxSize().background(ground).navigationBarsPadding(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    web = this
                    // Without this the page is told that its window has no height.
                    layoutParams = android.view.ViewGroup.LayoutParams(-1, -1)
                    setBackgroundColor(ground.toArgb())
                    isVerticalScrollBarEnabled = false; isHorizontalScrollBarEnabled = false
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false; settings.allowContentAccess = false
                    addJavascriptInterface(Tell { m -> post {
                        when {
                            m == "ready" -> ready = true
                            m == "done" -> onDone()
                            m == "fail" -> onFail()
                            m.startsWith("step:") -> step = m.removePrefix("step:").toIntOrNull() ?: 0
                        }
                    } }, "FileLinkStory")
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse =
                            if (r.url.host == HOST) fromApp(ctx, r.url.path ?: "") else WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.host != HOST
                        @android.annotation.TargetApi(26)
                        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { v.post { onFail() }; return true }
                    }
                    loadUrl("https://$HOST/index.html#" + (if (dark) "dark" else "light") + "&top=$top" + if (emulator) "&soft" else "")
                }
            },
            onRelease = { web = null; it.destroy() },
        )
        if (!ready) ClaudeSpinner()
    }
}
