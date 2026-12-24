package com.hui.searchassistant.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hui.searchassistant.model.PartitionConfig
import com.hui.searchassistant.model.QuickAction
import com.hui.searchassistant.ui.SettingsViewModel
import com.hui.searchassistant.ui.common.BarButton
import com.hui.searchassistant.ui.common.SectionCard
import com.hui.searchassistant.ui.common.TopBar
import com.hui.searchassistant.ui.theme.Accent
import com.hui.searchassistant.ui.theme.Bg
import com.hui.searchassistant.ui.theme.Border
import com.hui.searchassistant.ui.theme.Muted
import com.hui.searchassistant.ui.theme.Panel
import com.hui.searchassistant.ui.theme.Panel2

private val PLAYER_MODES = listOf("mobile" to "手机版页面（推荐）", "desktop" to "桌面版页面")
private val QUICK_MODES = listOf("send" to "直接发送", "insert" to "填入输入框", "image" to "截图提问")

@Composable
fun SettingsScreen(onBack: () -> Unit, onLogin: () -> Unit) {
    val vm: SettingsViewModel = viewModel()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val keyInput by vm.keyInput.collectAsStateWithLifecycle()
    val keyStatus by vm.keyStatus.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
    val updatePrompt by vm.updatePrompt.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val d = draft

    updatePrompt?.let { (ver, url) ->
        AlertDialog(
            onDismissRequest = { vm.clearUpdatePrompt() },
            title = { Text("发现新版本 $ver") },
            text = { Text("当前 ${com.hui.searchassistant.BuildConfig.VERSION_NAME}，点击“打开下载页”用浏览器下载 APK 后安装。") },
            confirmButton = {
                BarButton("打开下载页", {
                    if (url.isNotBlank()) {
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                            )
                        }
                    }
                    vm.clearUpdatePrompt()
                }, primary = true)
            },
            dismissButton = { BarButton("稍后", { vm.clearUpdatePrompt() }) }
        )
    }

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        TopBar(title = "设置", onBack = onBack, trailing = {
            BarButton("保存", { vm.save(onBack) }, primary = true, enabled = d != null)
        })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (d == null) return@LazyColumn

            // ---------- 大模型 ----------
            item {
                SectionCard("大模型", "OpenAI 兼容接口，默认 DeepSeek") {
                    Field("API 地址", d.llm.baseUrl) { v -> vm.edit { it.copy(llm = it.llm.copy(baseUrl = v)) } }
                    Field("模型", d.llm.model) { v -> vm.edit { it.copy(llm = it.llm.copy(model = v)) } }
                    Field("视觉模型（可选，缺省用上面的模型）", d.llm.modelVision) { v -> vm.edit { it.copy(llm = it.llm.copy(modelVision = v)) } }
                    Field("打分模型（可选，缺省用上面的模型）", d.llm.modelFilter) { v -> vm.edit { it.copy(llm = it.llm.copy(modelFilter = v)) } }
                    SwitchRow("LLM 相关性评估（开启会拖慢搜索，可在结果页随时切换）", d.llm.filterEnabled) { v ->
                        vm.edit { it.copy(llm = it.llm.copy(filterEnabled = v)) }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = vm::setKeyInput,
                            label = { Text("API Key") },
                            placeholder = { Text(keyStatus) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        BarButton("保存 Key", vm::saveKey, enabled = keyInput.isNotBlank())
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        BarButton("测试连接", { vm.testConnection("text") }, enabled = !busy)
                        Spacer(Modifier.width(8.dp))
                        BarButton("测试视觉", { vm.testConnection("vision") }, enabled = !busy)
                        Spacer(Modifier.width(8.dp))
                        Text(status, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2)
                    }
                }
            }

            // ---------- 过滤与守卫 ----------
            item {
                SectionCard(
                    "过滤与守卫",
                    "宽松模式：不限 B站 分区，只用所选分区的关键词降权；严格模式：只保留所选 B站 分区（按投稿分区，API 核对）"
                ) {
                    Field("时间预算（分钟）", d.budgetMinutes.toString(), number = true) { v ->
                        v.toIntOrNull()?.let { m -> vm.edit { it.copy(budgetMinutes = m.coerceIn(5, 240)) } }
                    }
                    Dropdown(
                        label = "过滤模式",
                        value = d.filterMode,
                        options = listOf("loose" to "宽松模式（不限分区）", "strict" to "严格模式（只搜所选分区）"),
                        onSelect = { m -> vm.setFilterMode(m) }
                    )
                    Text(
                        "勾选下方参与搜索的分区（可多选）",
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Spacer(Modifier.padding(top = 6.dp))
                    for (p in d.partitions) {
                        PartitionEditor(
                            p = p,
                            selected = d.activePartitions.contains(p.id),
                            onChange = { np -> vm.updatePartition(p.id) { np } },
                            onSelect = { vm.togglePartition(p.id) },
                            onDelete = { vm.removePartition(p.id) }
                        )
                        Spacer(Modifier.padding(top = 8.dp))
                    }
                    BarButton("＋ 新建分区", vm::addPartition)
                }
            }

            // ---------- 快捷按钮 ----------
            item {
                SectionCard(
                    "更新",
                    "默认走 GitHub 镜像站（gh-proxy.com，失败自动换 gh-proxy.org / 直连）；仍可用“更新源”填任意可访问的 JSON 地址（格式：{version, url, notes}）"
                ) {
                    Field("更新源（可选）", d.updateFeed) { v -> vm.edit { it.copy(updateFeed = v) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BarButton("检查更新", vm::checkUpdate, enabled = !busy)
                        Spacer(Modifier.width(8.dp))
                        Text(status, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2)
                    }
                }
            }

            // ---------- 快捷按钮 ----------
            item {
                SectionCard("问答快捷按钮", "「边看边问」面板里的按钮：文字 / 提示词 / 模式") {
                    for ((i, a) in d.quickActions.withIndex()) {
                        QuickRow(
                            a = a,
                            onChange = { na -> vm.updateQuickAction(i) { na } },
                            onDelete = { vm.removeQuickAction(i) }
                        )
                        Spacer(Modifier.padding(top = 6.dp))
                    }
                    BarButton("＋ 添加快捷按钮", vm::addQuickAction)
                }
            }

            // ---------- 播放 ----------
            item {
                SectionCard("播放页", "手机版页面更顺手；若播放异常可切到桌面版页面") {
                    Dropdown(
                        label = "页面模式",
                        value = d.playerMode,
                        options = PLAYER_MODES,
                        onSelect = { m -> vm.edit { it.copy(playerMode = m) } }
                    )
                }
            }

            // ---------- 账号 ----------
            item {
                SectionCard("B站 账号（可选）", "登录后可解锁更高清晰度；Cookie 只保存在本机") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when (loggedIn) {
                                true -> "● 已登录"
                                false -> "○ 未登录"
                                null -> "… 检查中"
                            },
                            color = if (loggedIn == true) Accent else Muted,
                            modifier = Modifier.weight(1f)
                        )
                        if (loggedIn == true) {
                            BarButton("退出登录", vm::logout)
                            Spacer(Modifier.width(8.dp))
                        }
                        BarButton("登录 / 扫码", onLogin, primary = true)
                    }
                }
            }
            item { Spacer(Modifier.padding(bottom = 24.dp)) }
        }
    }
}

// ---------- 小组件 ----------

@Composable
private fun Field(label: String, value: String, number: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Dropdown(label: String, value: String, options: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        OutlinedTextField(
            value = options.find { it.first == value }?.second ?: value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().clickable { open = true }
        )
        Box(Modifier.matchParentSize().clickable { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((k, name) in options) {
                DropdownMenuItem(
                    text = { Text(name, color = if (k == value) Accent else MaterialTheme.colorScheme.onSurface) },
                    onClick = {
                        open = false
                        onSelect(k)
                    }
                )
            }
        }
    }
}

@Composable
private fun TagChip(text: String, onRemove: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Panel2)
            .border(1.dp, Border, RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(4.dp))
        Text(
            "×",
            color = Muted,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.clickable(onClick = onRemove).padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun PartitionEditor(
    p: PartitionConfig,
    selected: Boolean,
    onChange: (PartitionConfig) -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    var addText by remember(p.id) { mutableStateOf("") }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Panel)
            .border(1.dp, if (selected) Accent else Border, RoundedCornerShape(10.dp))
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (selected) "● " else "○ ", color = Accent)
            OutlinedTextField(
                value = p.name,
                onValueChange = { onChange(p.copy(name = it)) },
                label = { Text("分区名称") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            OutlinedTextField(
                value = p.tids?.toString() ?: "",
                onValueChange = { s -> onChange(p.copy(tids = s.trim().toIntOrNull())) },
                label = { Text("tids") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(96.dp)
            )
            Spacer(Modifier.width(6.dp))
            BarButton("删除", onDelete)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = selected, onCheckedChange = { onSelect() })
            Text(
                "参与搜索（可多选）",
                color = if (selected) Accent else Muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (k in p.keywords) {
                TagChip(k) { onChange(p.copy(keywords = p.keywords - k)) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = addText,
                onValueChange = { addText = it },
                label = { Text("添加关键词") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            BarButton("添加", {
                val k = addText.trim()
                if (k.isNotEmpty()) {
                    onChange(p.copy(keywords = (p.keywords + k).distinct()))
                    addText = ""
                }
            })
        }
    }
}

@Composable
private fun QuickRow(a: QuickAction, onChange: (QuickAction) -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel).border(1.dp, Border, RoundedCornerShape(10.dp)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = a.label,
                onValueChange = { onChange(a.copy(label = it)) },
                label = { Text("按钮文字") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            BarButton("删除", onDelete)
        }
        OutlinedTextField(
            value = a.prompt,
            onValueChange = { onChange(a.copy(prompt = it)) },
            label = { Text("提示词 / 问题") },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
        Dropdown(
            label = "模式",
            value = a.mode,
            options = QUICK_MODES,
            onSelect = { m -> onChange(a.copy(mode = m)) }
        )
    }
}
