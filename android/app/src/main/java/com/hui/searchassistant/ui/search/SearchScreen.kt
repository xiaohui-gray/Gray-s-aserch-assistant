package com.hui.searchassistant.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hui.searchassistant.ui.MainViewModel
import com.hui.searchassistant.ui.common.BarButton
import com.hui.searchassistant.ui.common.Chip
import com.hui.searchassistant.ui.common.TopBar
import com.hui.searchassistant.ui.common.fmtClock
import com.hui.searchassistant.ui.theme.Bg
import com.hui.searchassistant.ui.theme.Muted
import com.hui.searchassistant.ui.theme.Warn

/** 搜索页：只有一个搜索框，没有首页流 */
@Composable
fun SearchScreen(
    vm: MainViewModel,
    remainingMs: Long,
    guardActive: Boolean,
    onResults: () -> Unit,
    onSettings: () -> Unit
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()

    val doSearch: () -> Unit = {
        if (ui.query.isNotBlank()) {
            vm.runSearch()
            onResults()
        }
    }

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        TopBar(title = "灰の搜索助手", trailing = {
            if (guardActive) Chip("⏳ ${fmtClock(remainingMs)}")
            Spacer(Modifier.padding(start = 6.dp))
            BarButton("⚙ 设置", onSettings)
        })
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("搜你想学的，看完就走。", style = MaterialTheme.typography.titleLarge)
            Text("没有首页，没有推荐流。", style = MaterialTheme.typography.bodySmall, color = Muted)
            Spacer(Modifier.height(28.dp))
            OutlinedTextField(
                value = ui.query,
                onValueChange = vm::setQuery,
                label = { Text("想学什么？") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                trailingIcon = { BarButton("搜索", doSearch, primary = true) }
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = ui.goal,
                onValueChange = vm::setGoal,
                label = { Text("学习目标（可选，例如：弄懂极限的定义）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                "分区：${settings.activePartitionConfigs.joinToString("/") { it.name.ifBlank { it.id } }} · ${if (settings.filterMode == "strict") "严格模式" else "宽松模式"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted
                )
                Spacer(Modifier.padding(start = 12.dp))
                Text(
                    "LLM 评估：${if (settings.llm.filterEnabled) "开" else "关"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (settings.llm.filterEnabled) Muted else Warn
                )
            }
            if (recent.isNotEmpty()) {
                Spacer(Modifier.height(28.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("最近：", style = MaterialTheme.typography.bodySmall, color = Muted)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (q in recent) {
                            Chip(q) {
                                vm.setQuery(q)
                                vm.runSearch(q)
                                onResults()
                            }
                        }
                    }
                }
            }
        }
    }
}
