package com.hui.searchassistant.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hui.searchassistant.appContainer
import com.hui.searchassistant.BuildConfig
import com.hui.searchassistant.model.Defaults
import com.hui.searchassistant.model.LlmSettings
import com.hui.searchassistant.model.PartitionConfig
import com.hui.searchassistant.model.QuickAction
import com.hui.searchassistant.model.Settings
import com.hui.searchassistant.search.BuiltinSources
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** 设置页：编辑一份草稿，保存时整体写回 */
class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val c = app.appContainer

    private val _draft = MutableStateFlow<Settings?>(null)
    val draft: StateFlow<Settings?> = _draft.asStateFlow()
    private val _keyInput = MutableStateFlow("")
    val keyInput: StateFlow<String> = _keyInput.asStateFlow()
    private val _keyStatus = MutableStateFlow("")
    val keyStatus: StateFlow<String> = _keyStatus.asStateFlow()
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _loggedIn = MutableStateFlow<Boolean?>(null)
    val loggedIn: StateFlow<Boolean?> = _loggedIn.asStateFlow()
    private val _updatePrompt = MutableStateFlow<Pair<String, String>?>(null)
    /** 发现新版本时：(版本号, 下载地址) */
    val updatePrompt: StateFlow<Pair<String, String>?> = _updatePrompt.asStateFlow()
    private val http = OkHttpClient()

    init {
        viewModelScope.launch {
            _draft.value = c.settings.current()
            refreshKeyStatus()
            checkLogin()
        }
    }

    private fun refreshKeyStatus() {
        val k = c.settings.apiKey.value
        _keyStatus.value = if (k.isBlank()) "未配置" else "已保存 ${k.take(3)}…${k.takeLast(4)}"
    }

    fun edit(transform: (Settings) -> Settings) {
        _draft.update { it?.let(transform) }
    }

    fun setKeyInput(s: String) {
        _keyInput.value = s
    }

    fun saveKey() {
        viewModelScope.launch {
            c.settings.setApiKey(_keyInput.value)
            _keyInput.value = ""
            refreshKeyStatus()
            _status.value = "Key 已保存"
        }
    }

    fun saveBudget() {
        _draft.value?.let { c.session.resize(it.budgetMinutes) }
    }

    /** 保存全部设置；返回后调用 onDone */
    fun save(onDone: () -> Unit) {
        val d = _draft.value ?: return
        viewModelScope.launch {
            c.settings.update { d }
            c.session.resize(d.budgetMinutes)
            onDone()
        }
    }

    fun testConnection(kind: String) {
        val d = _draft.value ?: return
        val key = c.settings.apiKey.value
        if (key.isBlank()) {
            _status.value = "请先填写并保存 API Key"
            return
        }
        _busy.value = true
        _status.value = if (kind == "vision") "正在测试视觉模型…" else "正在测试连接…"
        viewModelScope.launch {
            try {
                val msgs = if (kind == "vision") {
                    // 1x1 红色像素 PNG
                    listOf(
                        LlmClientMsg.image(
                            "user",
                            "这张图片是什么颜色？只回答颜色。",
                            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="
                        )
                    )
                } else listOf(LlmClientMsg.text("user", "只回复两个字：收到"))
                val out = c.llm.complete(
                    d.llm, key, msgs,
                    if (kind == "vision") c.llm.modelFor(d.llm, "vision") else d.llm.model,
                    0.0, 30_000
                )
                _status.value = "✓ ${out.trim().take(60)}"
            } catch (e: Exception) {
                _status.value = "✗ ${e.message ?: "失败"}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun checkLogin() {
        viewModelScope.launch {
            _loggedIn.value = c.videoApi.isLoggedIn(BuiltinSources.MOBILE_UA)
        }
    }

    fun clearUpdatePrompt() {
        _updatePrompt.value = null
    }

    /** 检查更新：默认 GitHub Releases API，可在“更新源”里换成任意可访问的 JSON {version,url,notes} */
    fun checkUpdate() {
        val feed = _draft.value?.updateFeed?.trim().orEmpty()
        _busy.value = true
        _status.value = "正在检查更新…"
        viewModelScope.launch {
            try {
                val ua = BuiltinSources.DESKTOP_UA
                var latest: String
                var dl: String
                if (feed.isNotEmpty()) {
                    val body = fetchBody(feed, ua, false)
                    val j = Json.parseToJsonElement(body).jsonObject
                    latest = j["version"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    dl = j["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                } else {
                    // 默认走 GitHub 镜像站（国内可访问），都失败再回退直连
                    val apiPath = "https://api.github.com/repos/xiaohui-gray/Gray-s-aserch-assistant/releases/latest"
                    val bases = listOf("https://gh-proxy.com/", "https://gh-proxy.org/", "")
                    var body = ""
                    var mirror = ""
                    var lastErr: Exception? = null
                    for (base in bases) {
                        try {
                            body = fetchBody(base + apiPath, ua, true)
                            if (body.isNotBlank()) {
                                mirror = base
                                break
                            }
                        } catch (e: Exception) {
                            lastErr = e
                        }
                    }
                    if (body.isBlank()) throw lastErr ?: IllegalStateException("网络错误")
                    val j = Json.parseToJsonElement(body).jsonObject
                    latest = j["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty().removePrefix("v")
                    val apk = runCatching {
                        j["assets"]?.jsonArray?.firstOrNull { e ->
                            e.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true
                        }?.jsonObject?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    val direct = apk ?: j["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    dl = if (mirror.isNotEmpty() && direct.startsWith("https://github.com/")) mirror + direct else direct
                }
                latest = latest.removePrefix("v").trim()
                val cur = BuildConfig.VERSION_NAME
                if (latest.isNotEmpty() && newer(latest, cur)) {
                    _status.value = "发现新版本 $latest（当前 $cur）"
                    _updatePrompt.value = latest to dl
                } else {
                    _status.value = if (latest.isEmpty()) "更新源返回内容无法解析" else "已是最新版（$cur）"
                }
            } catch (e: Exception) {
                _status.value = "检查失败：${e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName}（可在“更新源”填国内地址）"
            } finally {
                _busy.value = false
            }
        }
    }

    private fun fetchBody(url: String, ua: String, githubAccept: Boolean): String {
        val req = Request.Builder().url(url)
            .header("Accept", if (githubAccept) "application/vnd.github+json" else "application/json")
            .header("User-Agent", ua)
            .build()
        return http.newCall(req).execute().use { it.body?.string().orEmpty() }
    }

    private fun newer(latest: String, current: String): Boolean {
        val a = latest.split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until 3) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun logout() {
        viewModelScope.launch {
            runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
            checkLogin()
        }
    }

    // ---------- 分区编辑 ----------

    fun addPartition() {
        edit { s ->
            val id = "p-${System.currentTimeMillis().toString(36)}"
            s.copy(
                partitions = s.partitions + PartitionConfig(id, "新分区", null, Defaults.BLACKLIST.take(3)),
                activePartitions = s.activePartitions + id
            )
        }
    }

    fun removePartition(id: String) {
        edit { s ->
            if (s.partitions.size <= 1) s
            else {
                val parts = s.partitions.filter { it.id != id }
                val act = s.activePartitions.filter { it != id }.ifEmpty { listOf(parts.first().id) }
                s.copy(partitions = parts, activePartitions = act)
            }
        }
    }

    /** 勾选 / 取消参与搜索的分区（至少保留一个） */
    fun togglePartition(id: String) {
        edit { s ->
            val cur = s.activePartitions
            if (id in cur) {
                val next = cur.filter { it != id }
                if (next.isEmpty()) s else s.copy(activePartitions = next)
            } else {
                s.copy(activePartitions = cur + id)
            }
        }
    }

    fun setFilterMode(mode: String) {
        edit { s -> s.copy(filterMode = if (mode == "strict") "strict" else "loose") }
    }

    fun updatePartition(id: String, transform: (PartitionConfig) -> PartitionConfig) {
        edit { s -> s.copy(partitions = s.partitions.map { if (it.id == id) transform(it) else it }) }
    }

    // ---------- 快捷按钮编辑 ----------

    fun addQuickAction() {
        edit { s -> s.copy(quickActions = s.quickActions + QuickAction("新按钮", "", "send")) }
    }

    fun updateQuickAction(index: Int, transform: (QuickAction) -> QuickAction) {
        edit { s -> s.copy(quickActions = s.quickActions.mapIndexed { i, a -> if (i == index) transform(a) else a }) }
    }

    fun removeQuickAction(index: Int) {
        edit { s -> s.copy(quickActions = s.quickActions.filterIndexed { i, _ -> i != index }) }
    }
}

/** 避免在 UI 层直接依赖 LlmClient 的内部类型 */
object LlmClientMsg {
    fun text(role: String, text: String) = com.hui.searchassistant.llm.LlmClient.Msg.text(role, text)
    fun image(role: String, text: String, dataUrl: String) = com.hui.searchassistant.llm.LlmClient.Msg.withImage(role, text, dataUrl)
}
