package com.hui.searchassistant.domain

import com.hui.searchassistant.llm.LlmClient.Msg
import com.hui.searchassistant.model.ChatMessage
import com.hui.searchassistant.model.IntentCard
import com.hui.searchassistant.model.PlayerState
import com.hui.searchassistant.model.VideoMeta

/** 提示词与桌面版 llm.ts 一致 */
object Prompts {

    fun formatSec(s: Double?): String {
        if (s == null || s.isNaN() || s.isInfinite() || s <= 0) return "--:--"
        val total = s.toInt()
        val m = total / 60
        val r = total % 60
        return "$m:${r.toString().padStart(2, '0')}"
    }

    fun systemPrompt(intent: IntentCard?, meta: VideoMeta?, state: PlayerState?, hasImage: Boolean): String {
        val lines = mutableListOf<String>()
        lines += "你是「灰の搜索助手」里的学习助手，用户正在通过视频学习。以下是背景信息："
        if (intent != null) {
            lines += "[本次学习意图] ${intent.query}${if (!intent.goal.isNullOrBlank()) " —— ${intent.goal}" else ""}"
        }
        if (meta != null && meta.title.isNotBlank()) {
            lines += "[正在观看] 《${meta.title}》${if (meta.author.isNotBlank()) " / ${meta.author}" else ""}"
            if (meta.desc.isNotBlank()) lines += "[视频简介] ${meta.desc}"
        }
        if (state != null && state.currentTime > 0) {
            lines += "[播放进度] ${formatSec(state.currentTime)} / ${formatSec(state.duration)}"
        }
        lines += if (hasImage) {
            "[附加内容] 本条消息附有一张当前画面截图。先读出画面中的文字（板书、PPT、硬字幕），再据此回答。"
        } else {
            "注意：你看不到视频画面，除非用户附上截图。"
        }
        lines += listOf(
            "原则：",
            "1. 优先依据用户提供的截图和文字；没有依据时按通用知识回答，并明确说明\"视频里没讲，以下是一般解释\"。",
            "2. 先给直觉解释，再给精确定义；需要时给一个具体例子。",
            "3. 中文、简洁、不堆砌；用户追问时再逐步深入。",
            "4. 不编造视频内容。"
        )
        return lines.joinToString("\n")
    }

    /** 历史轮次只保留文本，图片只在最新一轮 */
    fun buildChat(
        history: List<ChatMessage>,
        question: String,
        imageDataUrl: String?,
        intent: IntentCard?,
        meta: VideoMeta?,
        state: PlayerState?
    ): List<Msg> {
        val hist = history.takeLast(12).filter { it.content.isNotBlank() }.map { Msg.text(it.role, it.content) }
        val user = if (imageDataUrl != null) Msg.withImage("user", question, imageDataUrl) else Msg.text("user", question)
        return listOf(Msg.text("system", systemPrompt(intent, meta, state, imageDataUrl != null))) + hist + user
    }

    fun scorePrompt(query: String, goal: String?, listJson: String): String = listOf(
        "用户正在学习：「$query」${if (!goal.isNullOrBlank()) "，目标：$goal" else ""}。",
        "下面是视频搜索结果。请为每条打相关性分：0-100；≥60 表示与学习意图相关，<40 表示无关或纯娱乐。",
        "并用不超过 15 个字给出理由。",
        "只输出 JSON，格式：{\"items\":[{\"i\":0,\"score\":85,\"reason\":\"...\"}]}",
        listJson
    ).joinToString("\n")
}
