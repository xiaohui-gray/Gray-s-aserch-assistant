package com.hui.searchassistant.bridge

import android.webkit.JavascriptInterface
import com.hui.searchassistant.model.EplistPayload
import com.hui.searchassistant.model.PlayerState
import com.hui.searchassistant.model.VideoMeta
import com.hui.searchassistant.player.PlayerViewModel
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * 页面 → 壳 的桥（window.__lsAndroid）。方法在 WebView 的 JavaBridge 线程被调用，
 * 这里只做 JSON 解析并转交 ViewModel（StateFlow 线程安全）。
 */
class LsBridge(private val vm: PlayerViewModel) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private inline fun <reified T> parse(s: String?, ser: KSerializer<T>): T? =
        if (s.isNullOrBlank()) null else runCatching { json.decodeFromString(ser, s) }.getOrNull()

    @JavascriptInterface
    fun reportState(s: String) {
        parse(s, PlayerState.serializer())?.let(vm::onState)
    }

    @JavascriptInterface
    fun reportMeta(s: String) {
        parse(s, VideoMeta.serializer())?.let(vm::onMeta)
    }

    @JavascriptInterface
    fun reportEplist(s: String) {
        parse(s, EplistPayload.serializer())?.let(vm::onEplist)
    }

    @JavascriptInterface
    fun reportQualities(s: String) {
        vm.onQualities(s)
    }

    @JavascriptInterface
    fun hideElement(s: String) {
        if (!s.isNullOrBlank()) vm.onHideElementFromPage(s)
    }

    @JavascriptInterface
    fun exitFullscreen() {
        vm.exitFullscreen()
    }
}
