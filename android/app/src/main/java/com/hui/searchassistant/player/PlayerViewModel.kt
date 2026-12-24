package com.hui.searchassistant.player

import android.app.Application
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hui.searchassistant.appContainer
import com.hui.searchassistant.data.Session
import com.hui.searchassistant.domain.Prompts
import com.hui.searchassistant.llm.LlmClient
import com.hui.searchassistant.model.ChatMessage
import com.hui.searchassistant.model.Defaults
import com.hui.searchassistant.model.EpItem
import com.hui.searchassistant.model.EplistPayload
import com.hui.searchassistant.model.PlayerState
import com.hui.searchassistant.model.QuickAction
import com.hui.searchassistant.model.Settings
import com.hui.searchassistant.model.VideoMeta
import com.hui.searchassistant.model.VideoProbe
import com.hui.searchassistant.search.BuiltinSources
import com.hui.searchassistant.search.VideoApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive

class PlayerViewModel(app: Application, private val initialUrl: String) : AndroidViewModel(app) {

    private val c = app.appContainer
    private val session: Session = c.session

    val settings: StateFlow<Settings> =
        c.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Defaults.SETTINGS)
    val apiKey: StateFlow<String> = c.settings.apiKey
    val overrides: StateFlow<List<String>> =
        c.settings.overrides.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _url = MutableStateFlow(initialUrl)
    val url: StateFlow<String> = _url.asStateFlow()
    private val _meta = MutableStateFlow(VideoMeta(url = initialUrl))
    val meta: StateFlow<VideoMeta> = _meta.asStateFlow()
    private val _state = MutableStateFlow(PlayerState())
    val playerState: StateFlow<PlayerState> = _state.asStateFlow()
    private val _eplist = MutableStateFlow(EplistPayload())
    val eplist: StateFlow<EplistPayload> = _eplist.asStateFlow()
    private val _fullscreen = MutableStateFlow(false)
    val fullscreen: StateFlow<Boolean> = _fullscreen.asStateFlow()
    private val _pageFullscreen = MutableStateFlow(false)
    val pageFullscreen: StateFlow<Boolean> = _pageFullscreen.asStateFlow()
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()
    private val _picking = MutableStateFlow(false)
    val picking: StateFlow<Boolean> = _picking.asStateFlow()
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _input = MutableStateFlow("")
    val input: StateFlow<String> = _input.asStateFlow()
    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** 由播放页设置：截取播放器区域并返回 JPEG data URL */
    var screenshotProvider: (suspend () -> String?)? = null

    private var streamJob: Job? = null

    /** 播放页 WebView 由 ViewModel 持有：切到设置页再回来不重新加载；切换页面模式时重建 */
    private val _webView = MutableStateFlow<WebView?>(null)
    val webView: StateFlow<WebView?> = _webView.asStateFlow()
    private var webViewBuilder: (() -> WebView)? = null

    /** 播放页模式：mobile | desktop（打开时以已保存的设置为准） */
    private val _mode = MutableStateFlow(Defaults.SETTINGS.playerMode)
    val mode: StateFlow<String> = _mode.asStateFlow()

    private val _probe = MutableStateFlow<VideoProbe?>(null)
    val probe: StateFlow<VideoProbe?> = _probe.asStateFlow()

    /** 是否登录 B站（用于提示清晰度上限） */
    private val _loggedIn = MutableStateFlow(false)
    val loggedIn: StateFlow<Boolean> = _loggedIn.asStateFlow()

    private val pickerJs: String by lazy {
        getApplication<Application>().assets.open("inject/picker.js").bufferedReader().readText()
    }

    private val _customView = MutableStateFlow<View?>(null)
    val customView: StateFlow<View?> = _customView.asStateFlow()
    var customCallback: WebChromeClient.CustomViewCallback? = null
        private set

    fun setBuilder(b: () -> WebView) {
        webViewBuilder = b
        ensureWebView()
    }

    fun ensureWebView() {
        if (_webView.value != null) return
        val builder = webViewBuilder ?: return
        val w = builder()
        _webView.value = w
        _probe.value = null
        w.loadUrl(targetUrl(_url.value))
    }

    fun recreateWebView() {
        val old = _webView.value
        _webView.value = null
        _customView.value = null
        _pageFullscreen.value = false
        _fullscreen.value = false
        runCatching { old?.destroy() }
        ensureWebView()
    }

    fun targetUrl(u: String): String =
        if (_mode.value == "desktop") (BuiltinSources.normalizeVideoUrl(u) ?: u) else (BuiltinSources.toMobileUrl(u) ?: u)

    fun switchMode(mode: String) {
        if (mode == _mode.value) return
        _mode.value = mode
        viewModelScope.launch { c.settings.update { it.copy(playerMode = mode) } }
        recreateWebView()
    }

    fun pauseVideo() {
        _webView.value?.evaluateJavascript(
            "document.querySelectorAll('video').forEach(function(v){try{v.pause()}catch(e){}})",
            null
        )
    }

    fun webViewPause() {
        _webView.value?.onPause()
    }

    fun webViewResume() {
        _webView.value?.onResume()
    }

    /** 自己的播放控制条：播放 / 暂停 */
    fun togglePlay() {
        val w = _webView.value ?: return
        w.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(!v)return;" +
                "if(v.paused){v.play().catch(function(){})}else{v.pause()}})()",
            null
        )
    }

    fun seekTo(sec: Double) {
        val w = _webView.value ?: return
        w.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){try{v.currentTime=$sec}catch(e){}}})()", null)
    }

    fun setCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
        _customView.value = view
        customCallback = callback
    }

    override fun onCleared() {
        streamJob?.cancel()
        _webView.value?.destroy()
        _webView.value = null
        super.onCleared()
    }

    private val convKey: String
        get() = BuiltinSources.bvidOf(_url.value) ?: _url.value

    init {
        viewModelScope.launch {
            val saved = c.settings.current().playerMode
            if (saved != _mode.value) {
                _mode.value = saved
                if (webViewBuilder != null) recreateWebView()
            }
            refreshFromApi()
            _loggedIn.value = c.videoApi.isLoggedIn(BuiltinSources.MOBILE_UA)
        }
    }

    // ---------- 页面事件 ----------

    fun onNavigated(url: String) {
        if (url != _url.value) {
            _url.value = url
            _messages.value = emptyList()
            viewModelScope.launch { refreshFromApi() }
        }
    }

    fun onPageFinished() {
        _loading.value = false
        viewModelScope.launch {
            delay(2000)
            probeNow()
            delay(3000)
            probeNow()
        }
    }

    /** 探测页面里有没有 video、是否报错（诊断条用） */
    fun probeNow() {
        val w = _webView.value ?: return
        w.evaluateJavascript(PROBE_JS) { raw ->
            val json = if (raw.isNullOrBlank() || raw == "null") null
            else runCatching { Json.parseToJsonElement(raw).jsonPrimitive.content }.getOrNull()
            _probe.value = json?.let {
                runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(VideoProbe.serializer(), it) }.getOrNull()
            }
        }
    }

    fun setLoading(v: Boolean) {
        _loading.value = v
    }

    fun onError(msg: String) {
        _error.value = msg
        _loading.value = false
    }

    fun clearError() {
        _error.value = null
    }

    fun onState(s: PlayerState) {
        _state.value = s
    }

    fun onMeta(m: VideoMeta) {
        if (m.title.isNotBlank()) _meta.value = m.copy(url = _url.value)
    }

    fun onEplist(e: EplistPayload) {
        if (e.items.size > 1) _eplist.value = e
    }

    fun onPageFullscreen(on: Boolean) {
        _pageFullscreen.value = on
    }

    fun setFullscreen(on: Boolean) {
        _fullscreen.value = on
    }

    fun exitFullscreen() {
        _fullscreen.value = false
        _pageFullscreen.value = false
    }

    fun clearNotice() {
        _notice.value = null
    }

    fun setInput(s: String) {
        _input.value = s
    }

    // ---------- 选集 ----------

    fun loadEpisode(item: EpItem) {
        if (item.current) return
        _url.value = item.url
        _messages.value = emptyList()
        _eplist.update { e -> e.copy(items = e.items.map { it.copy(current = it.url == item.url) }) }
        _customView.value = null
        _fullscreen.value = false
        _pageFullscreen.value = false
        _probe.value = null
        _webView.value?.loadUrl(targetUrl(item.url))
        viewModelScope.launch { refreshFromApi() }
    }

    fun reload() {
        _probe.value = null
        _webView.value?.loadUrl(targetUrl(_url.value))
    }

    // ---------- 隐藏元素 ----------

    fun startPicker() {
        if (_picking.value) return
        val w = _webView.value ?: return
        _picking.value = true
        w.evaluateJavascript("($pickerJs)()") { raw ->
            _picking.value = false
            val sel = if (raw.isNullOrBlank() || raw == "null") null
            else runCatching { Json.parseToJsonElement(raw).jsonPrimitive.content }.getOrNull()
            if (!sel.isNullOrBlank()) addOverride(sel)
        }
    }

    fun addOverride(sel: String) {
        viewModelScope.launch { c.settings.pushOverride(sel) }
    }

    fun undoHide() {
        viewModelScope.launch { c.settings.popOverride() }
    }

    fun onHideElementFromPage(sel: String) {
        addOverride(sel)
    }

    // ---------- 问答 ----------

    fun quickAction(a: QuickAction) {
        when (a.mode) {
            "image" -> ask(a.prompt, true)
            "insert" -> _input.value = a.prompt
            else -> ask(a.prompt, false)
        }
    }

    fun send() {
        val t = _input.value
        _input.value = ""
        ask(t, false)
    }

    fun stop() {
        streamJob?.cancel()
    }

    fun ask(text: String, withImage: Boolean) {
        if (_streaming.value) return
        val s = settings.value
        val key = apiKey.value
        if (key.isBlank() || s.llm.model.isBlank()) {
            _notice.value = "尚未配置大模型 API Key，请到设置里填写"
            return
        }
        val question = text.trim().ifEmpty {
            if (withImage) "请读出画面中的文字（板书、PPT、字幕），并用两三句话解释这段内容在讲什么。" else return
        }
        streamJob = viewModelScope.launch {
            val image = if (withImage) screenshotProvider?.invoke() else null
            if (withImage && image == null) {
                _notice.value = "截图失败，无法提问画面"
                return@launch
            }
            val now = System.currentTimeMillis()
            val atSec = _state.value.currentTime.toInt()
            val user = ChatMessage(session.newId(), "user", question, if (withImage) "vision" else "text", atSec, now)
            val asst = ChatMessage(session.newId(), "assistant", "", if (withImage) "vision" else "text", atSec, now, streaming = true)
            session.push(convKey, user)
            _messages.update { it + user + asst }
            _streaming.value = true
            _notice.value = null
            val msgs = Prompts.buildChat(
                session.history(convKey).filter { it.id != asst.id },
                question, image, session.intent, _meta.value, _state.value
            )
            val model = if (withImage) c.llm.modelFor(s.llm, "vision") else s.llm.model
            val full = StringBuilder()
            try {
                c.llm.stream(s.llm, key, msgs, model, 0.3).collect { d ->
                    full.append(d)
                    _messages.update { list -> list.map { if (it.id == asst.id) it.copy(content = full.toString()) else it } }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "请求失败"
                full.append(if (full.isEmpty()) "✗ $msg" else "\n\n✗ $msg")
            } finally {
                _streaming.value = false
                val content = full.toString()
                _messages.update { list -> list.map { if (it.id == asst.id) it.copy(content = content, streaming = false) else it } }
                if (content.isNotBlank() && !content.startsWith("✗")) {
                    session.push(convKey, asst.copy(content = content, streaming = false))
                } else {
                    _messages.update { list -> list.filter { it.id != asst.id } }
                }
            }
        }
    }

    private suspend fun refreshFromApi() {
        val bv = BuiltinSources.bvidOf(_url.value) ?: return
        val ua = if (_mode.value == "desktop") BuiltinSources.DESKTOP_UA else BuiltinSources.MOBILE_UA
        val data = c.videoApi.view(bv, ua) ?: return
        if (BuiltinSources.bvidOf(_url.value) != bv) return
        _meta.value = VideoApi.metaFromView(bv, data)
        _eplist.value = VideoApi.eplistFromView(bv, data, BuiltinSources.pOf(_url.value) ?: 1)
    }

    companion object {
        /** 页面诊断：video 数量 / readyState / 错误 / 是否暂停 / 源地址 */
        private const val PROBE_JS =
            "(function(){var vs=document.querySelectorAll('video');var v=vs[0];" +
                "return JSON.stringify({count:vs.length,ready:v?Math.round(v.readyState):-1," +
                "err:(v&&v.error)?(v.error.message||('code '+v.error.code)):''," +
                "paused:v?!!v.paused:null,src:v?String(v.currentSrc||v.src).slice(0,60):''," +
                "url:location.href.slice(0,160)})})()"
    }
}
