package com.hui.searchassistant.ui.settings

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hui.searchassistant.search.BuiltinSources
import com.hui.searchassistant.ui.common.BarButton
import com.hui.searchassistant.ui.common.TopBar
import com.hui.searchassistant.ui.theme.Accent
import com.hui.searchassistant.ui.theme.Bg
import kotlinx.coroutines.delay

/** B站 登录：可见 WebView 打开登录页，CookieManager 共享给抓取 / 播放 WebView */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    var loggedIn by remember { mutableStateOf<Boolean?>(null) }
    val webView = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = BuiltinSources.MOBILE_UA
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val url = request.url.toString()
                    if (!url.startsWith("http")) return true
                    val host = request.url.host ?: ""
                    return !(host.endsWith("bilibili.com") || host.endsWith("bilibili.tv") || host.endsWith("bilivideo.com") || host.endsWith("hdslb.com"))
                }
            }
            loadUrl(BuiltinSources.BILIBILI.loginUrl + "?gourl=" + android.net.Uri.encode("https://m.bilibili.com/"))
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val ck = CookieManager.getInstance().getCookie("https://www.bilibili.com") ?: ""
            loggedIn = ck.contains(BuiltinSources.BILIBILI.loginCookie)
            delay(1500)
        }
    }
    DisposableEffect(Unit) { onDispose { webView.destroy() } }

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        TopBar(title = "登录 B站", onBack = onClose, trailing = {
            BarButton(if (loggedIn == true) "完成" else "返回", onClose, primary = loggedIn == true)
        })
        Text(
            when (loggedIn) {
                true -> "● 已登录，可以点「完成」返回"
                false -> "在下方扫码或输入账号登录。登录只用于解锁清晰度，信息只保存在本机。"
                null -> "检查登录状态…"
            },
            color = if (loggedIn == true) Accent else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
        AndroidView(factory = { webView }, modifier = Modifier.fillMaxWidth().weight(1f))
    }
}
