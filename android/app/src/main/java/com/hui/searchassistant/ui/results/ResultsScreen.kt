package com.hui.searchassistant.ui.results

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.hui.searchassistant.model.SearchItem
import com.hui.searchassistant.model.SourceStatus
import com.hui.searchassistant.ui.MainViewModel
import com.hui.searchassistant.ui.common.BarButton
import com.hui.searchassistant.ui.common.Chip
import com.hui.searchassistant.ui.common.ScoreBadge
import com.hui.searchassistant.ui.common.TopBar
import com.hui.searchassistant.ui.theme.Accent
import com.hui.searchassistant.ui.theme.Bg
import com.hui.searchassistant.ui.theme.Border
import com.hui.searchassistant.ui.theme.Danger
import com.hui.searchassistant.ui.theme.Muted
import com.hui.searchassistant.ui.theme.Panel
import com.hui.searchassistant.ui.theme.Panel2

private val ORDERS = listOf("totalrank" to "综合排序", "pubdate" to "最新发布", "click" to "最多播放")

private fun orderLabel(order: String): String = ORDERS.find { it.first == order }?.second ?: "综合排序"

private fun statusText(s: SourceStatus): String = when (s.status) {
    "loading", "start" -> "搜索中…"
    "done" -> "${s.count} 条"
    "empty" -> "0 条"
    "challenge" -> "需要验证"
    "error" -> "失败：${s.message ?: ""}"
    else -> s.status
}

@Composable
fun ResultsScreen(
    vm: MainViewModel,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onOpen: (String) -> Unit,
    onChallenge: () -> Unit
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }

    val visible = ui.items.filter { !it.hidden }
    val hidden = ui.items.filter { it.hidden }
    val shown = if (ui.hiddenExpanded) visible + hidden else visible.take(ui.shown)

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        TopBar(title = ui.query, onBack = onBack, trailing = {
            Box {
                BarButton("排序：${orderLabel(settings.order)}", { sortMenu = true })
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    for ((k, label) in ORDERS) {
                        DropdownMenuItem(
                            text = { Text(label, color = if (k == settings.order) Accent else MaterialTheme.colorScheme.onSurface) },
                            onClick = {
                                sortMenu = false
                                vm.setOrder(k)
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            BarButton("LLM 评估：${if (settings.llm.filterEnabled) "开" else "关"}", onClick = vm::toggleLlm)
            Spacer(Modifier.width(6.dp))
            BarButton(if (settings.filterMode == "strict") "严格模式" else "宽松模式", onClick = vm::toggleFilterMode)
            Spacer(Modifier.width(6.dp))
            BarButton("⚙", onSettings)
        })

        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (p in ui.progress) Chip("${p.name}：${statusText(p)}")
            when (ui.llmStatus) {
                "running" -> Chip("LLM：评估相关性…")
                "done" -> Chip("已按 LLM 相关性排序", selected = true)
                "error" -> Chip("LLM 评估失败，已按关键词排序")
                "off" -> Chip("LLM 评估：关")
                else -> Unit
            }
        }
        if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))

        ui.error?.let { err ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("✗ $err", color = Danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                BarButton("重试", { vm.clearError(); vm.runSearch() })
            }
        }
        if (ui.challenge) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("B站弹出了人机验证，完成一次即可。", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                BarButton("去完成验证", onChallenge, primary = true)
            }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(shown, key = { it.id }) { it ->
                ResultCard(it, onClick = { onOpen(it.url) }, onHide = { vm.hideItem(it) })
            }
            if (hidden.isNotEmpty() && !ui.hiddenExpanded) {
                item { FoldBar("已隐藏 ${hidden.size} 条（点击展开）", vm::toggleHidden) }
            }
            if (!ui.hiddenExpanded && visible.size > ui.shown) {
                item { FoldBar("显示更多", vm::showMore) }
            }
            if (!ui.loading && ui.searched && shown.isEmpty()) {
                item {
                    Text(
                        if (ui.items.isEmpty()) "没有搜到结果。" else "全部结果都被过滤掉了。可在上方展开查看被隐藏的条目。",
                        color = Muted,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun FoldBar(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Panel)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun ResultCard(it: SearchItem, onClick: () -> Unit, onHide: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Panel)
            .let { m -> if (!it.hidden) m.clickable(onClick = onClick) else m }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(width = 118.dp, height = 66.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Panel2)
        ) {
            if (!it.cover.isNullOrBlank()) {
                AsyncImage(
                    model = it.cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (it.duration.isNotBlank()) {
                Text(
                    it.duration,
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                it.title.ifBlank { "(无标题)" },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (it.hidden) Muted else MaterialTheme.colorScheme.onSurface
            )
            Text(
                listOf(it.sourceName, it.author, it.plays?.let { p -> "▶ $p" }, it.date)
                    .filter { !it.isNullOrBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (it.hidden) {
                Text(it.hideReason ?: "", style = MaterialTheme.typography.bodySmall, color = Danger, maxLines = 2)
            } else {
                if (it.keywordHits?.isNotEmpty() == true) {
                    Text("关键词降权：${it.keywordHits.joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = Danger, maxLines = 1)
                }
                if (it.reason != null) {
                    Text("AI 相关度：${it.reason}", style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2)
                } else if (it.desc != null) {
                    Text(it.desc, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (it.score != null) ScoreBadge(it.score)
            Spacer(Modifier.height(6.dp))
            if (!it.hidden) BarButton("不相关", onHide)
        }
    }
}
