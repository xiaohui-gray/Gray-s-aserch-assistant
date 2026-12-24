package com.hui.searchassistant.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hui.searchassistant.search.BuiltinSources
import com.hui.searchassistant.ui.common.BarButton
import com.hui.searchassistant.ui.common.TopBar
import com.hui.searchassistant.ui.theme.Bg
import java.io.ByteArrayInputStream

/** 人机验证页：可见 WebView 让用户完成验证，Cookie 共享给隐藏抓取 WebView */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ChallengeScreen(vm: MainViewModel, onDone: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val appSettings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val url = BuiltinSources.buildEntryUrl(BuiltinSources.BILIBILI, ui.query, appSettings.activePartitionConfig?.tids, appSettings.order)
    val webView = remember {
        WebView(context).apply {
            val cfg = settings
            cfg.javaScriptEnabled = true
            cfg.domStorageEnabled = true
            cfg.userAgentString = BuiltinSources.DESKTOP_UA
            cfg.useWideViewPort = true
            cfg.loadWithOverviewMode = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    return !request.url.toString().startsWith("http")
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    if (BuiltinSources.isBlockedRequest(request.url.toString())) {
                        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    } else null
            }
            loadUrl(url)
        }
    }
    DisposableEffect(Unit) {
        onDispose { webView.destroy() }
    }
    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        TopBar(title = "完成人机验证", onBack = onDone, trailing = {
            BarButton("我已完成，重试", onDone, primary = true)
        })
        Text(
            "在下方完成 B站 的验证，然后点右上角「我已完成，重试」。",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall
        )
        AndroidView(factory = { webView }, modifier = Modifier.fillMaxWidth().weight(1f))
    }
}
