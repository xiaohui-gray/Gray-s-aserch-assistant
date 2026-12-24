package com.hui.searchassistant.data

import com.hui.searchassistant.model.ChatMessage
import com.hui.searchassistant.model.GuardState
import com.hui.searchassistant.model.IntentCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 本次学习会话：学习意图 + 时间守卫 + 问答历史（内存）。
 * 守卫只在 App 前台计时；deadline 是绝对时间，回前台 / 重启后按真实时间核对。
 */
class Session(private val settings: SettingsRepository, private val scope: CoroutineScope) {

    @Volatile var intent: IntentCard? = null

    private val _guard = MutableStateFlow(GuardState.INACTIVE)
    val guard: StateFlow<GuardState> = _guard.asStateFlow()

    private val convs = HashMap<String, MutableList<ChatMessage>>()

    init {
        scope.launch {
            val saved = settings.loadGuard()
            if (saved != null && saved.active) _guard.value = saved
        }
    }

    private fun set(g: GuardState) {
        _guard.value = g
        scope.launch { settings.saveGuard(g) }
    }

    fun ensureStarted(minutes: Int): GuardState {
        if (!_guard.value.active) start(minutes)
        return _guard.value
    }

    fun start(minutes: Int): GuardState {
        val now = System.currentTimeMillis()
        val g = GuardState(active = true, startedAt = now, deadline = now + maxOf(5, minutes) * 60_000L, extends = 0)
        set(g)
        return g
    }

    /** 修改预算：按已流逝时间重算截止时间（会话未开始则忽略） */
    fun resize(minutes: Int) {
        val s = _guard.value
        if (!s.active) return
        set(s.copy(deadline = s.startedAt + maxOf(5, minutes) * 60_000L))
    }

    fun extend(): GuardState {
        val s = _guard.value
        if (s.extends >= GuardState.MAX_EXTENDS) return s
        val n = s.copy(deadline = s.deadline + GuardState.EXTEND_MS, extends = s.extends + 1)
        set(n)
        return n
    }

    fun end() = set(GuardState.INACTIVE)

    // ---------- 问答历史（按视频保存，最多 40 条） ----------

    fun history(key: String): List<ChatMessage> = convs[key] ?: emptyList()

    fun push(key: String, vararg msgs: ChatMessage) {
        val list = convs.getOrPut(key) { mutableListOf() }
        list.addAll(msgs)
        if (list.size > 40) {
            while (list.size > 40) list.removeAt(0)
        }
    }

    fun clear(key: String) {
        convs.remove(key)
    }

    fun newId(): String = System.nanoTime().toString(36) + (Math.random() * 1e6).toInt().toString(36)
}
