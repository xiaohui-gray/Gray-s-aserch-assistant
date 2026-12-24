package com.hui.searchassistant.search

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.hui.searchassistant.model.RawItem
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 隐藏抓取：一个 1×1、alpha=0 的 WebView（必须 attach 且不可 GONE，否则 JS 被节流），
 * 以桌面 UA 加载搜索页，轮询卡片出现后注入 search-extract.js 抽取。
 */
class SearchScraper(private val app: Context) {

    class ChallengeException(val url: String) : Exception("需要完成人机验证")
    class ScrapeException(message: String) : Exception(message)

    companion object {
        private const val POLL_INTERVAL_MS = 300L
        private const val POLL_MAX = 40
        private const val TIMEOUT_MS = 20_000L
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val main = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var pending: kotlinx.coroutines.CancellableContinuation<List<RawItem>>? = null
    private var current: SourceConfig? = null
    private var onStatus: ((String) -> Unit)? = null
    private var pollCount = 0

    private val extractJs: String by lazy {
        app.assets.open("inject/search-extract.js").bufferedReader().readText()
    }

    private val timeoutRunnable = Runnable { fail(ScrapeException("搜索超时，请重试")) }

    private val pollRunnable = object : Runnable {
        override fun run() {
            val w = webView ?: return
            val sel = current?.selectors ?: return
            if (pending == null) return
            w.evaluateJavascript("document.querySelectorAll(${JsonPrimitive(sel.card)}).length") { v ->
                if (pending == null) return@evaluateJavascript
                val n = v?.toIntOrNull() ?: 0
                if (n > 0) extract(w) else nextPoll()
            }
        }
    }

    private fun nextPoll() {
        if (++pollCount < POLL_MAX) main.postDelayed(pollRunnable, POLL_INTERVAL_MS)
        else extract(webView ?: return)
    }

    suspend fun search(
        src: SourceConfig,
        query: String,
        tids: Int?,
        order: String?,
        status: (String) -> Unit = {}
    ): List<RawItem> = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { main.post { cancel() } }
        main.post {
            try {
                begin(src, BuiltinSources.buildEntryUrl(src, query, tids, order), cont, status)
            } catch (e: Exception) {
                cont.resumeWithException(ScrapeException(e.message ?: "搜索失败"))
            }
        }
    }

    private fun begin(
        src: SourceConfig,
        url: String,
        cont: kotlinx.coroutines.CancellableContinuation<List<RawItem>>,
        status: (String) -> Unit
    ) {
        cancel()
        pending = cont
        current = src
        onStatus = status
        pollCount = 0
        val w = webView ?: createWebView().also { webView = it }
        status("loading")
        w.loadUrl(url)
        main.postDelayed(timeoutRunnable, TIMEOUT_MS)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(app).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.userAgentString = BuiltinSources.DESKTOP_UA
        settings.blockNetworkImage = true
        settings.loadsImagesAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.setGeolocationEnabled(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = client
    }

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val url = request.url.toString()
            if (BuiltinSources.isChallenge(url)) {
                fail(ChallengeException(url))
                return true
            }
            if (!url.startsWith("http")) return true
            val host = request.url.host ?: ""
            val allowed = host == "search.bilibili.com" || url.startsWith("https://www.bilibili.com/blackboard/")
            return !allowed
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (pending == null) return
            if (BuiltinSources.isChallenge(url)) {
                fail(ChallengeException(url))
                return
            }
            pollCount = 0
            main.removeCallbacks(pollRunnable)
            main.postDelayed(pollRunnable, 200)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame && pending != null) {
                fail(ScrapeException("网络错误：${error.description}"))
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse
        ) {
            if (request.isForMainFrame && pending != null && errorResponse.statusCode >= 400) {
                fail(ScrapeException("B站返回 ${errorResponse.statusCode}，可能触发了风控"))
            }
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            return if (BuiltinSources.isBlockedRequest(url)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else null
        }
    }

    private fun extract(w: WebView) {
        val sel = current?.selectors?.toJson() ?: return
        w.evaluateJavascript("($extractJs)($sel)") { value ->
            if (pending == null) return@evaluateJavascript
            val items = parseItems(value)
            if (items.isEmpty()) nextPoll()
            else done(items)
        }
    }

    private fun parseItems(value: String?): List<RawItem> =
        if (value.isNullOrBlank() || value == "null") emptyList()
        else runCatching { json.decodeFromString<List<RawItem>>(value) }.getOrDefault(emptyList())

    private fun done(items: List<RawItem>) {
        val cont = pending ?: return
        pending = null
        main.removeCallbacks(timeoutRunnable)
        main.removeCallbacks(pollRunnable)
        cont.resume(items)
        webView?.loadUrl("about:blank")
    }

    private fun fail(e: Throwable) {
        val cont = pending ?: return
        pending = null
        main.removeCallbacks(timeoutRunnable)
        main.removeCallbacks(pollRunnable)
        cont.resumeWithException(e)
        webView?.loadUrl("about:blank")
    }

    private fun cancel() {
        pending?.cancel()
        pending = null
        main.removeCallbacks(timeoutRunnable)
        main.removeCallbacks(pollRunnable)
    }
}
