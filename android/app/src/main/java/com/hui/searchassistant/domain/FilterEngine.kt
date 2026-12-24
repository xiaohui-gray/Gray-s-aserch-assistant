package com.hui.searchassistant.domain

import com.hui.searchassistant.model.SearchItem

/**
 * 过滤流水线（纯函数，与桌面版 ipc.ts 的 L2/L3 逐行对应）：
 *  1. 关键词命中 → 每命中一个权重 -45，排到后面，不删除
 *  2. LLM 开启 → score < 40 直接隐藏；LLM 关闭 → weight <= 10（命中 ≥ 2 个）直接隐藏
 *  3. 排序：隐藏项排最后；有效分 = (score ?: 100) - 45 × 命中数
 */
object FilterEngine {
    const val KEYWORD_PENALTY = 45
    const val LLM_HIDE_BELOW = 40
    const val KEYWORD_HIDE_AT_OR_BELOW = 10

    fun applyKeywords(items: List<SearchItem>, keywords: List<String>): List<SearchItem> {
        val kws = keywords.map { it.trim() }.filter { it.isNotEmpty() }
        return items.map { it ->
            val hay = "${it.title} ${it.author}"
            val hits = kws.filter { hay.contains(it, ignoreCase = true) }
            it.copy(
                weight = maxOf(0, 100 - KEYWORD_PENALTY * hits.size),
                keywordHits = if (hits.isEmpty()) null else hits
            )
        }
    }

    fun applyScores(items: List<SearchItem>, scores: Map<String, LlmScore>): List<SearchItem> =
        items.map { it ->
            val s = scores[it.url]
            if (s == null) it else it.copy(score = s.score, reason = s.reason)
        }

    fun finalize(items: List<SearchItem>, llmUsed: Boolean): List<SearchItem> {
        val marked = items.map { it ->
            when {
                llmUsed && it.score != null && it.score < LLM_HIDE_BELOW ->
                    it.copy(hidden = true, hideReason = "LLM 判定无关（${it.score} 分）：${it.reason ?: ""}")
                !llmUsed && (it.weight ?: 100) <= KEYWORD_HIDE_AT_OR_BELOW ->
                    it.copy(hidden = true, hideReason = "关键词命中：${it.keywordHits?.joinToString("、") ?: ""}")
                else -> it
            }
        }
        return marked.sortedWith(compareBy<SearchItem> { it.hidden }.thenByDescending { eff(it) })
    }

    fun eff(it: SearchItem): Int = (it.score ?: 100) - KEYWORD_PENALTY * (it.keywordHits?.size ?: 0)
}

data class LlmScore(val score: Int, val reason: String)
