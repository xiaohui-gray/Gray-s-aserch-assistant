package com.hui.searchassistant.model

import kotlinx.serialization.Serializable

/** 默认值与桌面版 store.ts / blacklist.ts 保持一致 */
object Defaults {
    val BLACKLIST = listOf(
        "游戏", "鬼畜", "搞笑", "盘点", "八卦", "吃播", "综艺",
        "影视剪辑", "开箱", "吐槽", "小姐姐", "跳舞", "直播回放"
    )

    val PARTITIONS = listOf(
        PartitionConfig("all", "不限", null, BLACKLIST),
        PartitionConfig("knowledge", "知识区", 36, BLACKLIST),
        PartitionConfig("tech", "科技区", 188, BLACKLIST)
    )

    val QUICK_ACTIONS = listOf(
        QuickAction("问画面", "请读出画面中的文字（板书、PPT、字幕），并用两三句话解释这段内容在讲什么。", "image"),
        QuickAction("解释这个概念", "解释一下这个概念：", "insert"),
        QuickAction("举个例子", "请用一个具体例子说明你上一条回答里的内容。", "send")
    )

    const val ACTIVE_PARTITION = "knowledge"

    val SETTINGS = Settings()
}

@Serializable
data class LlmSettings(
    val baseUrl: String = "https://api.deepseek.com",
    val model: String = "deepseek-flash",
    val modelVision: String = "",
    val modelFilter: String = "",
    val filterEnabled: Boolean = true
)

/** 分区 = 名称 + B站 tids（null = 不限）+ 该分区的关键词标签 */
@Serializable
data class PartitionConfig(
    val id: String,
    val name: String,
    val tids: Int? = null,
    val keywords: List<String> = emptyList()
)

/** 问答面板快捷按钮；mode: send | insert | image */
@Serializable
data class QuickAction(
    val label: String,
    val prompt: String,
    val mode: String = "send"
)

@Serializable
data class Settings(
    val llm: LlmSettings = LlmSettings(),
    val budgetMinutes: Int = 30,
    val partitions: List<PartitionConfig> = Defaults.PARTITIONS,
    /** 参与搜索的分区（可多选） */
    val activePartitions: List<String> = listOf(Defaults.ACTIVE_PARTITION),
    /** 过滤模式：strict = 只保留所选 B站 分区；loose = 不限分区，只用关键词 */
    val filterMode: String = "loose",
    /** 更新源：JSON 地址 {version, url, notes}，留空则用 GitHub Releases API */
    val updateFeed: String = "",
    /** totalrank | pubdate | click */
    val order: String = "totalrank",
    val quickActions: List<QuickAction> = Defaults.QUICK_ACTIONS,
    /** mobile | desktop：播放页用手机版还是桌面版网页（默认手机版：强制展开播放器容器后可自动播放） */
    val playerMode: String = "mobile",
    /** 播放页模式迁移版本号；<3 的旧配置会在读取时切到手机版 */
    val playerModeVersion: Int = 0
) {
    val activePartitionConfigs: List<PartitionConfig>
        get() = partitions.filter { activePartitions.contains(it.id) }.ifEmpty { partitions.take(1) }
}

/** 注入脚本从搜索页抽出的原始条目 */
@Serializable
data class RawItem(
    val url: String = "",
    val title: String = "",
    val author: String = "",
    val duration: String = "",
    val desc: String = "",
    val cover: String = "",
    val plays: String = "",
    val date: String = ""
)

data class SearchItem(
    val source: String,
    val sourceName: String,
    val id: String,
    val url: String,
    val title: String,
    val author: String,
    val duration: String,
    val desc: String? = null,
    val cover: String? = null,
    val plays: String? = null,
    val date: String? = null,
    val score: Int? = null,
    val reason: String? = null,
    val weight: Int? = null,
    val keywordHits: List<String>? = null,
    val hidden: Boolean = false,
    val hideReason: String? = null
)

@Serializable
data class EpItem(
    val title: String = "",
    val url: String = "",
    val current: Boolean = false
)

@Serializable
data class EplistPayload(
    val title: String = "选集",
    val items: List<EpItem> = emptyList()
)

@Serializable
data class VideoMeta(
    val id: String = "",
    val url: String = "",
    val title: String = "",
    val author: String = "",
    val desc: String = ""
)

@Serializable
data class PlayerState(
    val currentTime: Double = 0.0,
    val duration: Double = 0.0,
    val paused: Boolean = true,
    /** 页面显示 / 实际生效的清晰度文案，如 360P */
    val quality: String = "",
    /** 播放倍速 */
    val rate: Double = 1.0
)

data class ChatMessage(
    val id: String,
    val role: String,
    val content: String,
    val mode: String,
    val atSec: Int?,
    val createdAt: Long,
    val streaming: Boolean = false
)

data class IntentCard(val query: String, val goal: String?, val createdAt: Long)

/** 时间守卫状态；deadline 为绝对时间戳，持久化后进程重启也能恢复 */
@Serializable
data class GuardState(
    val active: Boolean = false,
    val startedAt: Long = 0,
    val deadline: Long = 0,
    val extends: Int = 0
) {
    val hardStop: Boolean get() = extends >= MAX_EXTENDS
    val remainingMs: Long get() = if (!active) 0L else (deadline - System.currentTimeMillis()).coerceAtLeast(0L)

    companion object {
        const val MAX_EXTENDS = 2
        const val REMIND_BEFORE_MS = 5 * 60_000L
        const val EXTEND_MS = 10 * 60_000L
        val INACTIVE = GuardState()
    }
}

data class SourceStatus(
    val id: String,
    val name: String,
    val status: String,
    val count: Int = 0,
    val message: String? = null
)

/** 页面诊断：有没有 video、readyState、错误、源地址 */
@Serializable
data class VideoProbe(
    val count: Int = 0,
    val ready: Int = -1,
    val err: String = "",
    val paused: Boolean? = null,
    val src: String = "",
    val url: String = ""
)
