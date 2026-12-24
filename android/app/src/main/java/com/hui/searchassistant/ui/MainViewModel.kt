package com.hui.searchassistant.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hui.searchassistant.appContainer
import com.hui.searchassistant.domain.FilterEngine
import com.hui.searchassistant.model.GuardState
import com.hui.searchassistant.model.IntentCard
import com.hui.searchassistant.model.SearchItem
import com.hui.searchassistant.model.Settings
import com.hui.searchassistant.model.SourceStatus
import com.hui.searchassistant.search.BuiltinSources
import com.hui.searchassistant.search.SearchScraper
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val goal: String = "",
    val loading: Boolean = false,
    val searched: Boolean = false,
    val items: List<SearchItem> = emptyList(),
    val llmUsed: Boolean = false,
    val progress: List<SourceStatus> = emptyList(),
    /** idle | off | running | done | error */
    val llmStatus: String = "idle",
    val llmError: String? = null,
    val shown: Int = 10,
    val hiddenExpanded: Boolean = false,
    val error: String? = null,
    val challenge: Boolean = false
)

/** 搜索 / 结果 / 守卫 共享的 ViewModel（Activity 级） */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val c = app.appContainer

    val settings: StateFlow<Settings> =
        c.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.hui.searchassistant.model.Defaults.SETTINGS)
    val recent: StateFlow<List<String>> =
        c.settings.recent.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val apiKey: StateFlow<String> = c.settings.apiKey
    val guard: StateFlow<GuardState> = c.session.guard

    private val _ui = MutableStateFlow(SearchUiState())
    val ui: StateFlow<SearchUiState> = _ui.asStateFlow()

    private var searchJob: Job? = null

    fun setQuery(q: String) = _ui.update { it.copy(query = q) }

    fun setGoal(g: String) = _ui.update { it.copy(goal = g) }

    fun runSearch(query: String? = null, goal: String? = null) {
        val q = (query ?: _ui.value.query).trim()
        if (q.isEmpty()) return
        val g = (goal ?: _ui.value.goal).trim()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val s = c.settings.current()
            val key = apiKey.value
            _ui.value = SearchUiState(
                query = q, goal = g, loading = true, searched = true,
                llmStatus = if (s.llm.filterEnabled && key.isNotBlank()) "idle" else "off"
            )
            c.session.intent = IntentCard(q, g.ifBlank { null }, System.currentTimeMillis())
            c.session.ensureStarted(s.budgetMinutes)
            c.settings.addRecent(q)
            val parts = s.activePartitionConfigs
            val keywords = parts.flatMap { it.keywords }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val raw = try {
                // 网页搜索的 tids 已被 B站 下线（分区筛选维护升级中），这里不再传 tids
                c.scraper.search(BuiltinSources.BILIBILI, q, null, s.order) { st ->
                    _ui.update { u -> u.copy(progress = listOf(SourceStatus("bilibili", "B站", st))) }
                }
            } catch (e: SearchScraper.ChallengeException) {
                _ui.update { it.copy(loading = false, challenge = true) }
                return@launch
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.message ?: "搜索失败") }
                return@launch
            }
            var items = raw.mapIndexed { i, r -> toSearchItem(r, i) }.distinctBy { it.url }
            // 严格模式：只保留投稿分区属于所选分区的视频（API 按 tids 取 bvid 集合并求交集）
            if (s.filterMode == "strict") {
                val tidsList = parts.mapNotNull { it.tids }.distinct()
                val unlimited = parts.any { it.tids == null }
                if (tidsList.isNotEmpty() && !unlimited) {
                    val sets = coroutineScope {
                        tidsList.map { t -> async { c.videoApi.partitionBvids(q, t, BuiltinSources.DESKTOP_UA) } }.awaitAll()
                    }
                    val allowed = sets.flatten().toSet()
                    items = items.filter { it.source != "bilibili" || (BuiltinSources.bvidOf(it.url)?.let { b -> b in allowed } == true) }
                }
            }
            items = FilterEngine.applyKeywords(items, keywords)
            var llmUsed = false
            if (s.llm.filterEnabled && key.isNotBlank() && items.isNotEmpty()) {
                _ui.update { it.copy(llmStatus = "running") }
                try {
                    val scores = c.llm.score(s.llm, key, q, g.ifBlank { null }, items)
                    items = FilterEngine.applyScores(items, scores)
                    llmUsed = true
                    _ui.update { it.copy(llmStatus = "done") }
                } catch (e: Exception) {
                    _ui.update { it.copy(llmStatus = "error", llmError = e.message ?: "LLM 评估失败") }
                }
            }
            items = FilterEngine.finalize(items, llmUsed)
            _ui.update {
                it.copy(
                    items = items, loading = false, llmUsed = llmUsed,
                    progress = listOf(SourceStatus("bilibili", "B站", "done", items.size))
                )
            }
        }
    }

    private fun toSearchItem(r: com.hui.searchassistant.model.RawItem, i: Int): SearchItem = SearchItem(
        source = "bilibili",
        sourceName = "B站",
        id = "bilibili:$i:${r.url}",
        url = r.url,
        title = r.title,
        author = r.author,
        duration = r.duration,
        desc = r.desc.ifBlank { null },
        cover = r.cover.ifBlank { null },
        plays = r.plays.ifBlank { null },
        date = r.date.ifBlank { null }
    )

    /** 结果页开关：切换 LLM 评估并立即重搜 */
    fun toggleLlm() {
        viewModelScope.launch {
            c.settings.update { it.copy(llm = it.llm.copy(filterEnabled = !it.llm.filterEnabled)) }
            if (_ui.value.searched) runSearch()
        }
    }

    /** 结果页开关：宽松 / 严格模式切换 */
    fun toggleFilterMode() {
        viewModelScope.launch {
            c.settings.update { it.copy(filterMode = if (it.filterMode == "strict") "loose" else "strict") }
            if (_ui.value.searched) runSearch()
        }
    }

    fun setOrder(order: String) {
        viewModelScope.launch { c.settings.update { it.copy(order = order) } }
        if (_ui.value.searched) runSearch()
    }

    fun showMore() = _ui.update { it.copy(shown = it.shown + 10) }

    fun toggleHidden() = _ui.update { it.copy(hiddenExpanded = !it.hiddenExpanded) }

    fun hideItem(item: SearchItem) {
        _ui.update { st ->
            st.copy(
                items = st.items.map {
                    if (it.url == item.url) it.copy(hidden = true, hideReason = "你标记为不相关") else it
                }
            )
        }
    }

    fun clearError() = _ui.update { it.copy(error = null) }

    fun clearChallenge() = _ui.update { it.copy(challenge = false) }

    // ---------- 时间守卫 ----------

    fun extendGuard() {
        c.session.extend()
    }

    fun endGuard() {
        c.session.end()
    }

    fun saveBudget(minutes: Int) {
        viewModelScope.launch {
            c.settings.update { it.copy(budgetMinutes = minutes) }
            c.session.resize(minutes)
        }
    }
}
