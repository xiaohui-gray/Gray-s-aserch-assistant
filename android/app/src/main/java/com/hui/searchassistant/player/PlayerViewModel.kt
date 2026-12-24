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
import com.hui.searchassistant.search.BuiltinSources
import com.hui.searchassistant.search.VideoApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    /** 由播放页设置：在 WebView 里运行元素选择器，结果回调给壳 */
    var pickerStarter: ((onResult: (String?) -> Unit) -> Unit)? = null
    /** 由播放页设置：让 WebView 加载新的视频地址（选集切换） */
    var reloadRequest: ((String) -> Unit)? = null

    private var streamJob: Job? = null

    /** 播放页 WebView 由 ViewModel 持有：去设置页再回来不重新加载；onCleared 时销毁 */
    var webView: WebView? = null
        private set
    private val _customView = MutableStateFlow<View?>(null)
    val customView: StateFlow<View?> = _customView.asStateFlow()
    var customCallback: WebChromeClient.CustomViewCallback? = null
        private set

    fun attachWebView(w: WebView) {
        webView = w
    }

    fun setCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
        _customView.value = view
        customCallback = callback
    }

    override fun onCleared() {
        streamJob?.cancel()
        webView?.destroy()
        webView = null
        super.onCleared()
    }

    private val convKey: String
        get() = BuiltinSources.bvidOf(_url.value) ?: _url.value

    init {
        viewModelScope.launch { refreshFromApi() }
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
        reloadRequest?.invoke(item.url)
        viewModelScope.launch { refreshFromApi() }
    }

    fun reload() {
        reloadRequest?.invoke(_url.value)
    }

    // ---------- 隐藏元素 ----------

    fun startPicker() {
        if (_picking.value) return
        val starter = pickerStarter ?: return
        _picking.value = true
        starter { sel ->
            _picking.value = false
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
        val ua = if (settings.value.playerMode == "desktop") BuiltinSources.DESKTOP_UA else BuiltinSources.MOBILE_UA
        val data = c.videoApi.view(bv, ua) ?: return
        if (BuiltinSources.bvidOf(_url.value) != bv) return
        _meta.value = VideoApi.metaFromView(bv, data)
        _eplist.value = VideoApi.eplistFromView(bv, data, BuiltinSources.pOf(_url.value) ?: 1)
    }
}
