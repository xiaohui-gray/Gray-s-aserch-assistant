package com.hui.searchassistant.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.util.Log
import android.webkit.ConsoleMessage
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.hui.searchassistant.bridge.LsBridge
import com.hui.searchassistant.search.BuiltinSources
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream

/**
 * 创建播放页 WebView。
 *  - mobile 模式：手机 UA 加载 m.bilibili.com，拦截 bilibili:// / intent:// 防止唤起 App
 *  - desktop 模式：桌面 UA 加载 www.bilibili.com，复用桌面版 playerCss / player.js
 * 支持 DOCUMENT_START 时在页面脚本之前注入适配层与样式（无闪烁）；否则 onPageFinished 兜底。
 */
class PlayerWebFactory(private val context: Context) {

    companion object {
        /** 手机版页面净化（按类名关键字启发式，真机验证后可调整） */
        val MOBILE_CSS: String = """
            html,body{background:#000!important;margin:0!important;padding:0!important;overflow-x:hidden!important}
            [class*="open-app"],[class*="openApp"],[class*="OpenApp"],[class*="launch-app"],[class*="launchApp"],
            [class*="download"],[class*="Download"],[class*="m-nav"],[class*="navbar"],[class*="header"],[class*="Header"],
            [class*="footer"],[class*="Footer"],[class*="recommend"],[class*="Recommend"],[class*="related"],[class*="Related"],
            [class*="rec-list"],[class*="up-list"],[class*="comment"],[class*="Comment"],[class*="danmaku"],[class*="Danmaku"],
            [class*="share"],[class*="Share"],[class*="bottom-bar"],[class*="BottomBar"],[class*="action-bar"],[class*="ActionBar"],
            [class*="toast"],[class*="Toast"],[class*="login"],[class*="Login"],[class*="popup"],[class*="Popup"],
            [class*="banner"],[class*="Banner"]{display:none!important}
            /* 手机版视频页默认是"打开 App"态：真实播放器容器 .video-share 被内联 display:none 收起，强制展开 */
            .gsl-poster{display:none!important}
            .awake-play-bar,[class*="awake-play"]{display:none!important}
            .m-video .m-video-normal{height:auto!important}
            .m-video .video-share{display:block!important;width:100%!important;height:var(--ls-player-h,56.25vw)!important}
            .m-video .m-video-player,.m-video .player-container,.m-video .player,
            .m-video .gsl-wrap,.m-video .gsl-area,.m-video .gsl-lazy-loaded{display:block!important;width:100%!important;height:100%!important}
        """.trimIndent()

        private val ORIGINS = setOf("https://www.bilibili.com", "https://m.bilibili.com")
    }

    private val adapterJs: String by lazy { context.assets.open("inject/adapter.js").bufferedReader().readText() }
    private val mobileJs: String by lazy { context.assets.open("inject/mobile-player.js").bufferedReader().readText() }
    private val playerJs: String by lazy { context.assets.open("inject/player.js").bufferedReader().readText() }
    private val pickerJs: String by lazy { context.assets.open("inject/picker.js").bufferedReader().readText() }
    private val json = Json

    private var documentStart = false

    fun cssFor(desktop: Boolean, overrides: List<String>): String {
        val base = if (desktop) BuiltinSources.BILIBILI.playerCss else MOBILE_CSS
        val hide = (if (desktop) BuiltinSources.BILIBILI.playerHide else emptyList()) + overrides
        return base + "\n" + hide.filter { it.isNotBlank() }.joinToString("\n") { "$it{display:none!important}" }
    }

    /** document-start 脚本：先把样式挂上（无 DOCUMENT_START_STYLE 支持，统一走 JS），再装适配层 / 净化脚本 */
    private fun startScript(desktop: Boolean, overrides: List<String>): String {
        val css = cssFor(desktop, overrides)
        val cssJs = (
            "(function(){var s=document.createElement('style');s.id='ls-start-style';s.textContent=" +
                JsonPrimitive(css) +
                ";var r=document.documentElement;" +
                "if(r)r.appendChild(s);else document.addEventListener('readystatechange',function(){if(document.documentElement)document.documentElement.appendChild(s)});})()"
            )
        val body = if (desktop) adapterJs else "window.__lsMobileCss=${JsonPrimitive(MOBILE_CSS)};\n" + adapterJs + ";\n" + mobileJs
        // 每段用分号隔开：多个 IIFE 用换行连接会被解析成 (...)(...)，直接在页面脚本前抛错
        return cssJs + ";\n" + body
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun create(
        vm: PlayerViewModel,
        desktop: Boolean,
        onCustomView: (View?, WebChromeClient.CustomViewCallback?) -> Unit
    ): WebView {
        val w = WebView(context)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = if (desktop) BuiltinSources.DESKTOP_UA else BuiltinSources.MOBILE_UA
            useWideViewPort = desktop
            loadWithOverviewMode = desktop
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
        }
        w.setBackgroundColor(Color.BLACK)
        w.isHorizontalScrollBarEnabled = false
        w.isVerticalScrollBarEnabled = false
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.addJavascriptInterface(LsBridge(vm), "__lsAndroid")

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val url = request.url.toString()
                if (!url.startsWith("http")) return true // bilibili:// intent:// 等唤起 App 的 scheme
                if (BuiltinSources.isVideoUrl(url)) {
                    vm.onNavigated(url)
                    return false
                }
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (BuiltinSources.isBlockedRequest(request.url.toString())) {
                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                } else null

            override fun onPageFinished(view: WebView, url: String) {
                if (!documentStart) {
                    view.evaluateJavascript(startScript(desktop, vm.overrides.value), null)
                    injectCss(view, cssFor(desktop, vm.overrides.value))
                }
                if (desktop) injectDesktopPlayer(view)
                vm.onPageFinished()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) vm.onError("加载失败：${error.description}")
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                Log.i("lsweb", "[${message.messageLevel()}] ${message.message()} @${message.sourceId()}:${message.lineNumber()}")
                return true
            }

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                vm.setLoading(newProgress < 100)
            }

            override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
                onCustomView(view, callback)
                vm.onPageFullscreen(true)
            }

            override fun onHideCustomView() {
                onCustomView(null, null)
                vm.onPageFullscreen(false)
            }
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(w, startScript(desktop, vm.overrides.value), ORIGINS)
                documentStart = true
            } catch (e: Exception) {
                documentStart = false
            }
        }
        return w
    }

    private fun injectCss(w: WebView, css: String) {
        w.evaluateJavascript(
            "(function(){var s=document.getElementById('ls-fallback-css');if(!s){s=document.createElement('style');s.id='ls-fallback-css';(document.head||document.documentElement).appendChild(s)}s.textContent=${JsonPrimitive(css)}})()",
            null
        )
    }

    private fun injectDesktopPlayer(w: WebView) {
        val cfg = buildJsonObject {
            put("css", BuiltinSources.BILIBILI.playerCss)
            put("hide", JsonArray(BuiltinSources.BILIBILI.playerHide.map(::JsonPrimitive)))
            put("remove", JsonArray(BuiltinSources.BILIBILI.playerRemove.map(::JsonPrimitive)))
        }
        w.evaluateJavascript("($playerJs)($cfg)", null)
    }

    /** overrides 变化后重新套用隐藏规则（两个模式都支持） */
    fun applyOverrides(w: WebView, desktop: Boolean, overrides: List<String>) {
        if (desktop) {
            w.evaluateJavascript(
                "window.__lsApply && window.__lsApply(${JsonArray(overrides.map(::JsonPrimitive))})",
                null
            )
        } else {
            w.evaluateJavascript(
                "window.__lsApply && window.__lsApply(${JsonArray(overrides.map(::JsonPrimitive))})",
                null
            )
        }
    }

    /** 运行「隐藏此元素」选择器，返回选择器或 null */
    fun runPicker(w: WebView, onResult: (String?) -> Unit) {
        w.evaluateJavascript("($pickerJs)()") { value ->
            val sel = if (value.isNullOrBlank() || value == "null") null
            else runCatching { json.parseToJsonElement(value).jsonPrimitive.content }.getOrNull()
            onResult(sel)
        }
    }
}
