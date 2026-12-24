package com.hui.searchassistant.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hui.searchassistant.appContainer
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
                activePartition = id
            )
        }
    }

    fun removePartition(id: String) {
        edit { s ->
            if (s.partitions.size <= 1) s
            else {
                val parts = s.partitions.filter { it.id != id }
                s.copy(partitions = parts, activePartition = if (s.activePartition == id) parts.first().id else s.activePartition)
            }
        }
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
