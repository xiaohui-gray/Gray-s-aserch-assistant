package com.hui.searchassistant.search

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLDecoder
import java.net.URLEncoder

data class Selectors(
    val card: String,
    val title: String? = null,
    val author: String? = null,
    val duration: String? = null,
    val link: String? = null,
    val desc: String? = null,
    val date: String? = null
) {
    /** 序列化成注入脚本的 sel 参数 */
    fun toJson(): String = buildJsonObject {
        put("card", card)
        title?.let { put("title", it) }
        author?.let { put("author", it) }
        duration?.let { put("duration", it) }
        link?.let { put("link", it) }
        desc?.let { put("desc", it) }
        date?.let { put("date", it) }
    }.toString()
}

/** 平台适配配置（与桌面版 shared/sources.ts 的 BILIBILI 对齐） */
data class SourceConfig(
    val id: String,
    val name: String,
    val entry: String,
    val selectors: Selectors,
    val videoUrlPattern: Regex,
    val blockedRequests: List<Regex>,
    val challengePatterns: List<Regex>,
    val playerCss: String,
    val playerHide: List<String>,
    val playerRemove: List<String>,
    val loginCookie: String,
    val loginUrl: String,
    val navUrl: String
)

object BuiltinSources {

    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private const val VIDEO_RE = "^https?://(www|m)\\.bilibili\\.com/video/BV[0-9A-Za-z]{10}"

    val BILIBILI = SourceConfig(
        id = "bilibili",
        name = "B站",
        entry = "https://search.bilibili.com/all?keyword={q}{tids}{order}",
        selectors = Selectors(
            card = ".bili-video-card",
            title = ".bili-video-card__info--tit",
            author = ".bili-video-card__info--author",
            duration = ".bili-video-card__stats__duration, .bili-video-card__stats--duration",
            link = "a[href*='/video/BV']",
            desc = ".bili-video-card__info--desc",
            date = ".bili-video-card__info--date"
        ),
        videoUrlPattern = Regex(VIDEO_RE),
        blockedRequests = listOf(
            "api\\.bilibili\\.com/x/web-interface/popular",
            "api\\.bilibili\\.com/x/web-interface/ranking",
            "api\\.bilibili\\.com/x/web-interface/dynamic",
            "api\\.bilibili\\.com/x/web-interface/wbi/index/top/feed",
            "api\\.bilibili\\.com/x/web-interface/archive/related",
            "api\\.bilibili\\.com/x/web-interface/search/square",
            "api\\.bilibili\\.com/x/v2/dm",
            "comment\\.bilibili\\.com/",
            "api\\.bilibili\\.com/x/ad/",
            "api\\.live\\.bilibili\\.com/"
        ).map { Regex(it) },
        challengePatterns = listOf(
            "^https://passport\\.bilibili\\.com/h5-app",
            "^https://www\\.bilibili\\.com/blackboard/"
        ).map { Regex(it) },
        playerCss = """
            html,body{overflow:hidden!important;background:#000!important;min-width:0!important}
            body{visibility:hidden!important}
            #bilibili-player,#bilibili-player *{visibility:visible!important}
            #bilibili-player{position:fixed!important;left:0!important;top:max(0px, calc((100vh - 56.25vw) / 2))!important;width:100vw!important;height:min(100vh, 56.25vw)!important;max-width:none!important;z-index:2147483000!important;background:#000!important}
            #bilibili-player .bpx-player-control-wrap,#bilibili-player .bpx-player-control-bottom{opacity:1!important}
            #bilibili-player .bpx-player-control-bottom-center,#bilibili-player .bpx-player-control-bottom-center *{visibility:hidden!important;pointer-events:none!important}
            #bilibili-player .bpx-player-pbp{visibility:hidden!important;pointer-events:none!important}
            #bilibili-player .bpx-player-ending-wrap,#bilibili-player .bpx-player-ending-wrap *{pointer-events:none!important}
            #bilibili-player .bpx-player-ctrl-eplist-menu-wrap,#bilibili-player .bpx-player-ctrl-eplist-episodes-content{background:rgba(15,17,21,.97)!important;border-radius:10px!important;box-shadow:0 10px 30px rgba(0,0,0,.5)!important}
            .player-wrap,.player-wrapper{position:static!important;width:100%!important;height:100%!important;max-width:none!important;margin:0!important}
            .bpx-docker.bpx-docker-major{position:static!important;width:100%!important;height:100%!important}
            .bpx-player-container,.bpx-player-primary-area{width:100%!important;height:100%!important;max-width:none!important}
            .left-container,.video-container,.video-container-v1,#app{width:100%!important;max-width:none!important;margin:0!important;padding:0!important}
        """.trimIndent(),
        playerHide = listOf(
            "#biliMainHeader", "#internationalHeader", ".bili-header__bar", ".right-container",
            "#reco_list", "#comment", ".video-desc-container", "#v_desc", ".up-info-container", "#v_upname",
            ".membersinfo-wrapper", ".video-tag-container", ".tag-panel", ".video-action-area",
            ".video-page-special-card", ".video-page-game-card", ".video-page-operator-card",
            ".video-pod", ".video-pod__list", "#slide_ad", ".video-ad", ".ad-report",
            ".pop-live-small-mode", ".bili-dyn-my-info", ".bili-dyn-mask", ".fixed-sidenav-storage",
            ".bili-video-page-anchor", ".bpx-player-ending", ".bpx-player-ending-related", ".bpx-player-ending-panel",
            ".bpx-player-dm-wrap", ".bpx-player-sendbar", ".bpx-player-sending-area", ".bpx-player-video-info",
            ".bpx-player-toast-wrap", ".bpx-player-new-dialogue-area", ".bpx-player-render-dm-wrap",
            ".bpx-player-summary-wrap", ".bpx-player-miniscreen", ".next-button", ".bpx-player-ctrl-eplist",
            ".resizable-component.note-pc", ".video-note-sidebar-panel", ".video-note", ".note-container", "footer"
        ),
        playerRemove = listOf(".bili-mini-mask", ".login-scan-modal", ".bili-mini-login-wrapper", ".bili-mini-close-icon"),
        loginCookie = "SESSDATA",
        loginUrl = "https://passport.bilibili.com/login",
        navUrl = "https://api.bilibili.com/x/web-interface/nav"
    )

    fun buildEntryUrl(src: SourceConfig, q: String, tids: Int?, order: String?): String {
        val tidsSeg = if (tids == null) "" else "&tids=$tids"
        val orderSeg = if (order.isNullOrBlank() || order == "totalrank") "" else "&order=${URLEncoder.encode(order, "UTF-8")}"
        return src.entry
            .replace("{q}", URLEncoder.encode(q, "UTF-8").replace("+", "%20"))
            .replace("{tids}", tidsSeg)
            .replace("{order}", orderSeg)
    }

    private val BV_RE = Regex("BV[0-9A-Za-z]{10}")

    fun bvidOf(url: String): String? = BV_RE.find(url)?.value

    fun pOf(url: String): Int? = Regex("[?&]p=(\\d+)").find(url)?.groupValues?.get(1)?.toIntOrNull()

    fun isVideoUrl(url: String): Boolean = BILIBILI.videoUrlPattern.containsMatchIn(url)

    fun isChallenge(url: String): Boolean = BILIBILI.challengePatterns.any { it.containsMatchIn(url) }

    /** 统一成桌面版视频页地址（选集 / 分P 用） */
    fun normalizeVideoUrl(url: String): String? {
        val bv = bvidOf(url) ?: return null
        val p = pOf(url)
        return if (p != null && p > 1) "https://www.bilibili.com/video/$bv/?p=$p" else "https://www.bilibili.com/video/$bv/"
    }

    /** 手机版视频页地址（播放页模式 = mobile 时加载） */
    fun toMobileUrl(url: String): String? {
        val bv = bvidOf(url) ?: return null
        val p = pOf(url)
        return if (p != null && p > 1) "https://m.bilibili.com/video/$bv?p=$p" else "https://m.bilibili.com/video/$bv"
    }

    fun isBlockedRequest(url: String): Boolean = BILIBILI.blockedRequests.any { it.containsMatchIn(url) }

    fun decode(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
}
