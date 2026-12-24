package com.hui.searchassistant.ui.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.ViewGroup
import android.webkit.WebChromeClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.hui.searchassistant.App
import com.hui.searchassistant.domain.Prompts
import com.hui.searchassistant.model.ChatMessage
import com.hui.searchassistant.model.EpItem
import com.hui.searchassistant.model.QuickAction
import com.hui.searchassistant.player.PlayerViewModel
import com.hui.searchassistant.player.PlayerWebFactory
import com.hui.searchassistant.search.BuiltinSources
import com.hui.searchassistant.ui.common.BarButton
import com.hui.searchassistant.ui.common.Chip
import com.hui.searchassistant.ui.common.TopBar
import com.hui.searchassistant.ui.common.findActivity
import com.hui.searchassistant.ui.theme.Accent
import com.hui.searchassistant.ui.theme.Bg
import com.hui.searchassistant.ui.theme.Border
import com.hui.searchassistant.ui.theme.Danger
import com.hui.searchassistant.ui.theme.Muted
import com.hui.searchassistant.ui.theme.Panel
import com.hui.searchassistant.ui.theme.Panel2
import kotlinx.coroutines.suspendCancellableCoroutine

private const val PAUSE_JS = "document.querySelectorAll('video').forEach(function(v){try{v.pause()}catch(e){}})"

class PlayerViewModelFactory(private val app: App, private val url: String) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = PlayerViewModel(app, url) as T
}

@Composable
fun PlayerScreen(url: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val vm: PlayerViewModel = viewModel(factory = PlayerViewModelFactory(app, url))
    val settings by vm.settings.collectAsStateWithLifecycle()
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
    val state by vm.playerState.collectAsStateWithLifecycle()
    val eplist by vm.eplist.collectAsStateWithLifecycle()
    val fullscreen by vm.fullscreen.collectAsStateWithLifecycle()
    val pageFs by vm.pageFullscreen.collectAsStateWithLifecycle()
    val customView by vm.customView.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val picking by vm.picking.collectAsStateWithLifecycle()
    val notice by vm.notice.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val apiKey by vm.apiKey.collectAsStateWithLifecycle()
    val isFullscreen = fullscreen || pageFs
    val portrait = LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
    val desktop = settings.playerMode == "desktop"

    val factory = remember { PlayerWebFactory(context) }
    val webView = remember {
        vm.webView ?: factory.create(vm) { v, cb -> vm.setCustomView(v, cb) }.also { vm.attachWebView(it) }
    }

    fun targetUrl(u: String): String =
        if (desktop) (BuiltinSources.normalizeVideoUrl(u) ?: u) else (BuiltinSources.toMobileUrl(u) ?: u)

    LaunchedEffect(Unit) {
        vm.reloadRequest = { u -> webView.loadUrl(targetUrl(u)) }
        vm.pickerStarter = { onResult ->
            webView.post { factory.runPicker(webView) { sel -> onResult(sel) } }
        }
        vm.screenshotProvider = {
            val act = findActivity(context)
            if (act == null) null else app.container.screenshot.capture(act, webView)
        }
        if (webView.url.isNullOrBlank() || webView.url == "about:blank") webView.loadUrl(targetUrl(vm.url.value))
    }
    LaunchedEffect(overrides) {
        if (overrides.isNotEmpty()) factory.applyOverrides(webView, desktop, overrides)
    }

    // 切后台暂停；离开页面由 ViewModel.onCleared 销毁
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webView) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> {
                    webView.evaluateJavascript(PAUSE_JS, null)
                    webView.onPause()
                }
                Lifecycle.Event.ON_RESUME -> webView.onResume()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // 全屏：沉浸式 + 横屏；退出恢复
    val activity = remember { findActivity(context) }
    LaunchedEffect(isFullscreen, activity) {
        activity?.let { a ->
            val w = a.window
            val ctl = WindowCompat.getInsetsController(w, w.decorView)
            if (isFullscreen) {
                ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctl.hide(WindowInsetsCompat.Type.systemBars())
                a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ctl.show(WindowInsetsCompat.Type.systemBars())
                a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    DisposableEffect(activity) {
        onDispose {
            activity?.let { a ->
                val w = a.window
                WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())
                a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    BackHandler {
        if (customView != null) {
            vm.customCallback?.onCustomViewHidden()
            vm.setCustomView(null, null)
        } else if (fullscreen) {
            vm.setFullscreen(false)
        } else {
            webView.evaluateJavascript(PAUSE_JS, null)
            onBack()
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        if (!isFullscreen) {
            TopBar(title = meta.title.ifBlank { "播放" }, onBack = {
                webView.evaluateJavascript(PAUSE_JS, null)
                onBack()
            }, trailing = {
                BarButton("⛶ 全屏", { vm.setFullscreen(true) })
                Spacer(Modifier.width(6.dp))
                BarButton("🙈 隐藏此元素", { vm.startPicker() }, enabled = !picking)
                Spacer(Modifier.width(6.dp))
                BarButton("撤销", { vm.undoHide() })
            })
        }

        // 播放器区域
        val playerModifier = if (isFullscreen || !portrait) Modifier.fillMaxWidth().weight(1f)
        else Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        Box(playerModifier.background(androidx.compose.ui.graphics.Color.Black)) {
            if (customView != null) {
                AndroidView(
                    factory = { c -> android.widget.FrameLayout(c) },
                    update = { frame ->
                        (customView?.parent as? ViewGroup)?.removeView(customView)
                        frame.removeAllViews()
                        customView?.let { frame.addView(it) }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                AndroidView(
                    factory = {
                        (webView.parent as? ViewGroup)?.removeView(webView)
                        webView
                    },
                    update = { it.onResume() },
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (loading && customView == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center), color = Accent)
            }
            if (picking) {
                Text(
                    "点击视频区域里要隐藏的元素",
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }

        if (!isFullscreen) {
            Column(Modifier.weight(1f).fillMaxWidth()) {
                EplistModule(vm, eplist)
                QnaPanel(vm, settings.quickActions, apiKey.isNotBlank(), state, notice)
            }
        }
    }

    if (error != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = vm::clearError,
            title = { Text("加载失败") },
            text = { Text(error ?: "") },
            confirmButton = {
                BarButton("重试", { vm.clearError(); vm.reload() })
            },
            dismissButton = { BarButton("返回", { vm.clearError(); onBack() }) }
        )
    }
}

/** 选集模块：来自 view 接口 / 页面状态，默认收起 */
@Composable
private fun EplistModule(vm: PlayerViewModel, eplist: com.hui.searchassistant.model.EplistPayload) {
    var expanded by remember { mutableStateOf(false) }
    if (eplist.items.size < 2) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(eplist.title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(6.dp))
            Text("${eplist.items.size} 集", style = MaterialTheme.typography.bodySmall, color = Muted)
            Spacer(Modifier.weight(1f))
            BarButton(if (expanded) "收起" else "展开", { expanded = !expanded })
        }
        if (expanded) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                items(eplist.items) { ep ->
                    Text(
                        "${eplist.items.indexOf(ep) + 1}. ${ep.title.ifBlank { "(未命名)" }}",
                        color = if (ep.current) Accent else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (ep.current) Accent.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { vm.loadEpisode(ep) }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

/** 边看边问：快捷按钮 + 消息流 + 输入 */
@Composable
private fun QnaPanel(
    vm: PlayerViewModel,
    actions: List<QuickAction>,
    hasKey: Boolean,
    state: com.hui.searchassistant.model.PlayerState,
    notice: String?
) {
    val messages by vm.messages.collectAsStateWithLifecycle()
    val input by vm.input.collectAsStateWithLifecycle()
    val streaming by vm.streaming.collectAsStateWithLifecycle()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("边看边问", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(8.dp))
            Text("进度 ${Prompts.formatSec(state.currentTime)}", style = MaterialTheme.typography.bodySmall, color = Muted)
            Spacer(Modifier.weight(1f))
            Text("AI 内容仅供参考", style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        if (!hasKey) {
            Text(
                "尚未配置大模型 API Key：搜索 / 过滤 / 播放 / 选集全部可用，只有问答需要到设置里填写 Key。",
                color = Danger,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            )
        }
        if (notice != null) {
            Text(
                notice,
                color = Danger,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { vm.clearNotice() }
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val acts = if (actions.any { it.mode == "image" }) actions else actions + QuickAction("📷 问画面", "", "image")
            for (a in acts) Chip(a.label, onClick = { vm.quickAction(a) })
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
            items(messages, key = { it.id }) { m -> MessageBubble(m) }
        }
        OutlinedTextField(
            value = input,
            onValueChange = vm::setInput,
            placeholder = { Text("问点什么…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { vm.send() }),
            trailingIcon = {
                if (streaming) BarButton("停止", vm::stop) else BarButton("发送", vm::send, primary = true)
            }
        )
    }
}

@Composable
private fun MessageBubble(m: ChatMessage) {
    val mine = m.role == "user"
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        val bg = if (mine) Accent.copy(alpha = 0.15f) else Panel
        Column(
            Modifier
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bg)
                .border(1.dp, Border, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            if (m.mode == "vision") {
                Text("📷 截图提问", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
            if (m.atSec != null && m.atSec > 0) {
                Text("@ ${Prompts.formatSec(m.atSec.toDouble())}", color = Muted, style = MaterialTheme.typography.labelSmall)
            }
            Text(
                m.content.ifEmpty { if (m.streaming) "…" else "" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
