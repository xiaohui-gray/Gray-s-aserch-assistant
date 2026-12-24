package com.hui.searchassistant.search

import android.webkit.CookieManager
import com.hui.searchassistant.model.EpItem
import com.hui.searchassistant.model.EplistPayload
import com.hui.searchassistant.model.VideoMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * 兜底数据源：页面 __INITIAL_STATE__ 拿不到时，用带 WebView Cookie 的 view 接口补视频信息与选集。
 */
class VideoApi {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun cookies(): String = runCatching {
        CookieManager.getInstance().getCookie("https://www.bilibili.com") ?: ""
    }.getOrDefault("")

    private suspend fun get(url: String, ua: String): JsonObject? = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { cont ->
            val call = http.newCall(
                Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                    .header("Referer", "https://www.bilibili.com/")
                    .header("Cookie", cookies())
                    .header("Accept", "application/json")
                    .build()
            )
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resume(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val obj = runCatching {
                            val text = res.body?.string() ?: return@use null
                            val root = json.parseToJsonElement(text).jsonObject
                            if ((root["code"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: -1) != 0) null
                            else root["data"] as? JsonObject
                        }.getOrNull()
                        if (cont.isActive) cont.resume(obj)
                    }
                }
            })
        }
    }

    suspend fun view(bvid: String, ua: String): JsonObject? =
        get("https://api.bilibili.com/x/web-interface/view?bvid=$bvid", ua)

    suspend fun isLoggedIn(ua: String): Boolean {
        val data = get(BuiltinSources.BILIBILI.navUrl, ua) ?: return false
        return data["isLogin"]?.jsonPrimitive?.contentOrNull == "true"
    }

    /**
     * 按 B站 投稿分区（tids）过滤出候选 bvid 集合。
     * 网页搜索的 tids 已被 B站 下线（“分区筛选维护升级中”），改用搜索 API 逐分区取并集。
     */
    suspend fun partitionBvids(keyword: String, tids: Int, ua: String, pages: Int = 2): Set<String> {
        val out = HashSet<String>()
        for (p in 1..pages) {
            val u = "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=" +
                java.net.URLEncoder.encode(keyword, "UTF-8") + "&tids=$tids&page=$p"
            val data = get(u, ua) ?: continue
            val arr = data["result"]?.jsonArray ?: continue
            for (e in arr) {
                val bv = runCatching { e.jsonObject["bvid"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                if (!bv.isNullOrBlank()) out.add(bv)
            }
        }
        return out
    }

    companion object {
        fun metaFromView(bvid: String, data: JsonObject): VideoMeta = VideoMeta(
            id = bvid,
            url = "https://www.bilibili.com/video/$bvid/",
            title = data["title"]?.jsonPrimitive?.contentOrNull ?: "",
            author = data["owner"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: "",
            desc = (data["desc"]?.jsonPrimitive?.contentOrNull ?: "").take(300)
        )

        /** 分P：pages；合集：ugc_season.sections[].episodes[]（含 bvid） */
        fun eplistFromView(bvid: String, data: JsonObject, currentP: Int): EplistPayload {
            val season = data["ugc_season"] as? JsonObject
            if (season != null) {
                val title = season["title"]?.jsonPrimitive?.contentOrNull ?: "选集"
                val items = mutableListOf<EpItem>()
                val sections = season["sections"]?.jsonArray ?: return EplistPayload(title, emptyList())
                for (s in sections) {
                    val sectionTitle = s.jsonObject["title"]?.jsonPrimitive?.contentOrNull ?: ""
                    val episodes = s.jsonObject["episodes"]?.jsonArray ?: continue
                    for (e in episodes) {
                        val eo = e.jsonObject
                        val ebv = eo["bvid"]?.jsonPrimitive?.contentOrNull ?: continue
                        val et = eo["title"]?.jsonPrimitive?.contentOrNull ?: ""
                        val name = if (sectionTitle.isNotBlank() && sectionTitle != title) "$sectionTitle · $et" else et
                        items += EpItem(
                            title = name,
                            url = "https://www.bilibili.com/video/$ebv/",
                            current = ebv == bvid
                        )
                    }
                }
                if (items.size > 1) return EplistPayload(title, items)
            }
            val pages = data["pages"]?.jsonArray ?: return EplistPayload()
            if (pages.size <= 1) return EplistPayload()
            val title = data["title"]?.jsonPrimitive?.contentOrNull ?: "分P"
            val items = pages.map { p ->
                val po = p.jsonObject
                val n = po["page"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 1
                EpItem(
                    title = "P$n ${po["part"]?.jsonPrimitive?.contentOrNull ?: ""}".trim(),
                    url = "https://www.bilibili.com/video/$bvid/?p=$n",
                    current = n == currentP
                )
            }
            return EplistPayload(title, items)
        }
    }
}
