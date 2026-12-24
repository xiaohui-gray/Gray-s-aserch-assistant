package com.hui.searchassistant.ui.player

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.app.Activity
import android.view.ViewGroup
import android.webkit.WebChromeClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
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
import com.hui.searchassistant.ui.theme.Warn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay

private const val PAUSE_JS = "document.querySelectorAll('video').forEach(function(v){try{v.pause()}catch(e){}})"

class PlayerViewModelFactory(private val app: App, private val url: String) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = PlayerViewModel(app, url) as T
}

@Composable
fun PlayerScreen(url: String, onBack: () -> Unit, onSettings: () -> Unit = {}) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val vm: PlayerViewModel = viewModel(factory = PlayerViewModelFactory(app, url))
    val settings by vm.settings.collectAsStateWithLifecycle()
    val overrides by vm.overrides.collectAsStateWithLifecycle()
    val meta by vm.meta.collectAsStateWithLifecycle()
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
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val mode by vm.mode.collectAsStateWithLifecycle()
    val desktop = mode == "desktop"
    val probe by vm.probe.collectAsStateWithLifecycle()
    val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
    val factory = remember { PlayerWebFactory(context) }
    val webView by vm.webView.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        vm.setBuilder {
            factory.create(vm, vm.mode.value == "desktop") { v, cb -> vm.setCustomView(v, cb) }
        }
        vm.screenshotProvider = {
            val act = findActivity(context)
            val w = vm.webView.value
            if (act == null || w == null) null else app.container.screenshot.capture(act, w)
        }
    }
    LaunchedEffect(overrides) {
        webView?.let { if (overrides.isNotEmpty()) factory.applyOverrides(it, desktop, overrides) }
    }

    // 切后台暂停；离开页面由 ViewModel.onCleared 销毁
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webView) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> {
                    vm.pauseVideo()
                    vm.webViewPause()
                }
                Lifecycle.Event.ON_RESUME -> vm.webViewResume()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // 全屏：沉浸式 + 横屏；退出恢复
    val activity = remember { findActivity(context) }
    val originalBrightness = remember { activity?.window?.attributes?.screenBrightness ?: -1f }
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
                // 离开播放页时恢复进入前的亮度
                val lp = w.attributes
                lp.screenBrightness = originalBrightness
                w.attributes = lp
            }
        }
    }

    BackHandler {
        if (customView != null) {
            vm.customCallback?.onCustomViewHidden()
            vm.setCustomView(null, null)
            vm.onPageFullscreen(false)
        } else if (isFullscreen) {
            vm.setFullscreen(false)
            vm.onPageFullscreen(false)
        } else {
            vm.pauseVideo()
            onBack()
        }
    }

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        if (!isFullscreen) {
            TopBar(title = meta.title.ifBlank { "播放" }, onBack = {
                vm.pauseVideo()
                onBack()
            }, trailing = {
                BarButton("⛶ 全屏", { vm.setFullscreen(true) })
                Spacer(Modifier.width(6.dp))
                BarButton(if (desktop) "切到手机版" else "切到桌面版", { vm.switchMode(if (desktop) "mobile" else "desktop") })
                Spacer(Modifier.width(6.dp))
                BarButton("🙈 隐藏", { vm.startPicker() }, enabled = !picking)
                Spacer(Modifier.width(6.dp))
                BarButton("撤销", { vm.undoHide() })
            })
        }

        // 播放器区域
        val playerModifier =
            if (isFullscreen || landscape) Modifier.fillMaxWidth().weight(1f)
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
                webView?.let { w ->
                    key(w) {
                        AndroidView(
                            factory = {
                                (w.parent as? ViewGroup)?.removeView(w)
                                w
                            },
                            // 不要在重组时反复 onResume（之前每秒调一次会触发 WebView 反复刷新）
                            update = {},
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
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
            ControlsLayer(
                vm = vm,
                picking = picking,
                pageCustomView = customView != null,
                title = meta.title,
                isFullscreen = isFullscreen,
                onBack = onBack
            )
        }

        if (!isFullscreen) {
            if (!loggedIn) {
                Row(
                    Modifier.fillMaxWidth().background(Panel).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "未登录 B站：清晰度受限（当前 360P）",
                        color = Warn,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    BarButton("去登录", onSettings, primary = true)
                }
            }
            // 页面诊断：没有 video 或视频报错时给提示 + 一键切换页面模式
            val p = probe
            if (!loading && p != null && (p.count == 0 || p.err.isNotBlank())) {
                Row(
                    Modifier.fillMaxWidth().background(Panel).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (p.count == 0) "页面里没有检测到视频元素（${if (desktop) "桌面版" else "手机版"}）"
                        else "视频加载出错：${p.err}",
                        color = Warn,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    BarButton(
                        if (desktop) "换手机版" else "换桌面版",
                        { vm.switchMode(if (desktop) "mobile" else "desktop") },
                        primary = true
                    )
                }
            }
            Column(
                if (landscape) Modifier.fillMaxWidth().height(210.dp)
                else Modifier.weight(1f).fillMaxWidth()
            ) {
                EplistModule(vm, eplist)
                QnaPanel(vm, settings.quickActions, apiKey.isNotBlank(), notice)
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

private fun formatRate(r: Double): String = if (r % 1.0 == 0.0) "${r.toInt()}.0" else r.toString()

// 亮度 / 音量（B站 App 同款手势）：左半屏上下滑 = 亮度，右半屏上下滑 = 音量
private fun readBrightness(activity: Activity?): Float {
    val v = activity?.window?.attributes?.screenBrightness ?: -1f
    return if (v < 0f) 0.5f else v.coerceIn(0f, 1f)
}

private fun setBrightness(activity: Activity?, value: Float) {
    val a = activity ?: return
    val lp = a.window.attributes
    lp.screenBrightness = value.coerceIn(0.02f, 1f)
    a.window.attributes = lp
}

private fun readVolume(audio: android.media.AudioManager): Float {
    val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    return audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max
}

private fun setVolume(audio: android.media.AudioManager, ratio: Float) {
    val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    audio.setStreamVolume(
        android.media.AudioManager.STREAM_MUSIC,
        (ratio * max).toInt().coerceIn(0, max),
        0
    )
}

/**
 * 覆盖在视频上的控制层，按 B站 App 的习惯：
 *  - 单击显示 / 隐藏控制；双击播放 / 暂停；左右拖动快进快退
 *  - 播放中 3.5 秒无操作自动隐藏；暂停时一直显示
 *  - 底部：进度条 + 播放/暂停、时间 …… 清晰度、倍速、全屏
 *  - 全屏时顶部显示返回 + 标题
 * 自己收集播放状态，避免整页每秒重组（重组会让 WebView 反复刷新）。
 */
@Composable
private fun BoxScope.ControlsLayer(
    vm: PlayerViewModel,
    picking: Boolean,
    pageCustomView: Boolean,
    title: String,
    isFullscreen: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val state by vm.playerState.collectAsStateWithLifecycle()
    val loggedIn by vm.loggedIn.collectAsStateWithLifecycle()
    val qualities by vm.qualities.collectAsStateWithLifecycle()
    val activity = remember { findActivity(context) }
    val audio = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
    var on by remember { mutableStateOf(false) }
    var touchedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    var seekPreview by remember { mutableStateOf<Float?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    var qualityMenu by remember { mutableStateOf(false) }
    var brightness by remember { mutableFloatStateOf(0.5f) }
    var volume by remember { mutableFloatStateOf(0.5f) }
    var hud by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var hudAt by remember { mutableLongStateOf(0L) }
    var lastTapAt by remember { mutableLongStateOf(0L) }
    var lastTapX by remember { mutableFloatStateOf(0f) }
    var lastTapY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(300)
        }
    }
    // 暂停时一直显示控制
    LaunchedEffect(state.paused) {
        if (state.paused) {
            on = true
            touchedAt = System.currentTimeMillis()
        }
    }
    // 播放中 3.5 秒无操作自动隐藏
    LaunchedEffect(on, now, state.paused, speedMenu, dragging, seekPreview) {
        if (on && !state.paused && !speedMenu && dragging == null && seekPreview == null &&
            now - touchedAt > 3500
        ) on = false
    }
    val show = on || state.paused || dragging != null || seekPreview != null || speedMenu || qualityMenu

    if (!picking && !pageCustomView) {
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val slop = viewConfiguration.touchSlop
                        // 0 未定, 1 横滑快进, 2 左半屏亮度, 3 右半屏音量
                        var mode = 0
                        var dragged = false
                        var startSeek = 0f
                        var acc = 0f
                        var lastX = down.position.x
                        var lastY = down.position.y
                        while (true) {
                            val event = awaitPointerEvent()
                            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                            val st = vm.playerState.value
                            if (!ch.pressed) {
                                if (dragged) {
                                    if (mode == 1) {
                                        vm.seekTo((startSeek + acc).coerceAtLeast(0f).toDouble())
                                    }
                                    seekPreview = null
                                } else {
                                    val nowMs = System.currentTimeMillis()
                                    val isDouble = nowMs - lastTapAt < 320 &&
                                        kotlin.math.abs(ch.position.x - lastTapX) < 120 &&
                                        kotlin.math.abs(ch.position.y - lastTapY) < 120
                                    if (isDouble) {
                                        vm.togglePlay()
                                        on = true
                                        lastTapAt = 0L
                                    } else {
                                        lastTapAt = nowMs
                                        lastTapX = ch.position.x
                                        lastTapY = ch.position.y
                                        on = if (st.paused) true else !on
                                    }
                                    touchedAt = nowMs
                                }
                                break
                            }
                            val dx = ch.position.x - down.position.x
                            val dy = ch.position.y - down.position.y
                            if (!dragged && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                                dragged = true
                                mode = when {
                                    kotlin.math.abs(dx) > kotlin.math.abs(dy) -> 1
                                    down.position.x < size.width / 2f -> 2
                                    else -> 3
                                }
                                when (mode) {
                                    1 -> {
                                        startSeek = st.currentTime.toFloat()
                                        acc = 0f
                                        seekPreview = startSeek
                                    }
                                    2 -> brightness = readBrightness(activity)
                                    3 -> volume = readVolume(audio)
                                }
                            }
                            if (dragged) {
                                ch.consume()
                                when (mode) {
                                    1 -> {
                                        val dur = st.duration.toFloat()
                                        if (dur > 0) {
                                            acc += (ch.position.x - lastX) / size.width * dur
                                            seekPreview = (startSeek + acc).coerceIn(0f, dur)
                                        }
                                    }
                                    2 -> {
                                        brightness = (brightness - (ch.position.y - lastY) / size.height).coerceIn(0f, 1f)
                                        setBrightness(activity, brightness)
                                        hud = "亮度" to (brightness * 100).toInt()
                                        hudAt = System.currentTimeMillis()
                                    }
                                    3 -> {
                                        volume = (volume - (ch.position.y - lastY) / size.height).coerceIn(0f, 1f)
                                        setVolume(audio, volume)
                                        hud = "音量" to (volume * 100).toInt()
                                        hudAt = System.currentTimeMillis()
                                    }
                                }
                                touchedAt = System.currentTimeMillis()
                            }
                            lastX = ch.position.x
                            lastY = ch.position.y
                        }
                    }
                }
        )
    }

    // 亮度 / 音量调节的居中提示
    hud?.let { (label, pct) ->
        if (now - hudAt < 1200) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(12.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(if (label == "亮度") "☀" else "🔊", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.titleMedium)
                Text("$label $pct%", color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (show && !picking) {
        if (isFullscreen) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BarButton("←", { vm.pauseVideo(); onBack() })
                Spacer(Modifier.width(8.dp))
                Text(
                    title.ifBlank { "播放" },
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        // 拖动进度时的预览时间（B站 App 风格）
        seekPreview?.let { sec ->
            Text(
                "${Prompts.formatSec(sec.toDouble())} / ${Prompts.formatSec(state.duration)}",
                color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(6.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
        // 底部：进度条 + 一排按钮（布局参照 B站 App：播放 | 时间 …… | 清晰度 | 倍速 | 全屏）
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 10.dp, vertical = 2.dp)
        ) {
            val dur = state.duration
            val maxSec = maxOf(1f, dur.toFloat())
            val cur = seekPreview ?: dragging ?: state.currentTime.toFloat()
            Slider(
                value = cur.coerceIn(0f, maxSec),
                onValueChange = {
                    dragging = it
                    touchedAt = System.currentTimeMillis()
                },
                onValueChangeFinished = {
                    dragging?.let { vm.seekTo(it.toDouble()) }
                    dragging = null
                    touchedAt = System.currentTimeMillis()
                },
                valueRange = 0f..maxSec,
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BarButton(if (state.paused) "▶" else "❚❚", {
                    touchedAt = System.currentTimeMillis()
                    vm.togglePlay()
                })
                Spacer(Modifier.width(8.dp))
                Text(
                    "${Prompts.formatSec(cur.toDouble())} / ${Prompts.formatSec(dur)}",
                    color = androidx.compose.ui.graphics.Color.White,
                    style = MaterialTheme.typography.labelSmall
                )
                Spacer(Modifier.weight(1f))
                Box {
                    BarButton("清晰度 ${state.quality.ifBlank { "360P" }}", {
                        touchedAt = System.currentTimeMillis()
                        qualityMenu = true
                        vm.requestQualities()
                    })
                    DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                        val opts = qualities.ifEmpty { listOf("q-current" to (state.quality.ifBlank { "360P" })) }
                        for ((q, label) in opts) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        label.ifBlank { "清晰度 $q" },
                                        color = if (q == "q-current" || label.startsWith(state.quality.ifBlank { "360P" })) Accent
                                        else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                onClick = {
                                    qualityMenu = false
                                    if (q != "q-current") {
                                        if (!loggedIn) {
                                            android.widget.Toast.makeText(
                                                context, "未登录：清晰度可能受限，登录后可切换更高清晰度",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        vm.selectQuality(q)
                                    }
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                Box {
                    BarButton("${formatRate(state.rate)}x", {
                        touchedAt = System.currentTimeMillis()
                        speedMenu = true
                    })
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        for (r in listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (r == 1.0) "1.0x 正常" else "${formatRate(r)}x",
                                        color = if (kotlin.math.abs(state.rate - r) < 0.01) Accent else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                onClick = {
                                    speedMenu = false
                                    vm.setSpeed(r)
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                BarButton(if (isFullscreen) "退出全屏" else "全屏", {
                    touchedAt = System.currentTimeMillis()
                    if (isFullscreen) vm.exitFullscreenAll() else vm.setFullscreen(true)
                })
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
    notice: String?
) {
    val messages by vm.messages.collectAsStateWithLifecycle()
    val input by vm.input.collectAsStateWithLifecycle()
    val streaming by vm.streaming.collectAsStateWithLifecycle()
    val state by vm.playerState.collectAsStateWithLifecycle()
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
