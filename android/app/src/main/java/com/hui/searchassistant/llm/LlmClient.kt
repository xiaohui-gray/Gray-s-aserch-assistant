package com.hui.searchassistant.llm

import com.hui.searchassistant.domain.LlmScore
import com.hui.searchassistant.domain.Prompts
import com.hui.searchassistant.model.LlmSettings
import com.hui.searchassistant.model.SearchItem
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * OpenAI 兼容网关：一个 base_url + key，三个模型槽（问答 / 视觉 / 打分）可分别覆盖。
 * 流式回答用 OkHttp 回调 + callbackFlow，取消收集时自动断开请求。
 */
class LlmClient {

    class LlmException(message: String, val status: Int? = null) : Exception(message)

    data class Msg(val role: String, val content: JsonElement) {
        companion object {
            fun text(role: String, text: String) = Msg(role, JsonPrimitive(text))

            fun withImage(role: String, text: String, dataUrl: String): Msg {
                val parts = buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", text) })
                    add(
                        buildJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put("url", dataUrl)
                                put("detail", "original")
                            }
                        }
                    )
                }
                return Msg(role, parts)
            }
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun modelFor(cfg: LlmSettings, kind: String): String = when (kind) {
        "vision" -> cfg.modelVision.ifBlank { cfg.model }
        "filter" -> cfg.modelFilter.ifBlank { cfg.model }
        else -> cfg.model
    }

    fun endpoint(baseUrl: String): String {
        val b = baseUrl.trim().trimEnd('/')
        return if (Regex("/v\\d+$").containsMatchIn(b)) "$b/chat/completions" else "$b/v1/chat/completions"
    }

    private fun request(cfg: LlmSettings, key: String, body: JsonObject): Request =
        Request.Builder()
            .url(endpoint(cfg.baseUrl))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $key")
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody("application/json".toMediaType()))
            .build()

    private fun newCall(cfg: LlmSettings, key: String, body: JsonObject, timeoutMs: Long): Call =
        http.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
            .newCall(request(cfg, key, body))

    private fun body(messages: List<Msg>, model: String, temperature: Double, stream: Boolean): JsonObject =
        buildJsonObject {
            put("model", model)
            put("stream", stream)
            put("temperature", temperature)
            put(
                "messages",
                JsonArray(messages.map { m -> buildJsonObject { put("role", m.role); put("content", m.content) } })
            )
        }

    /** 非流式补全 */
    suspend fun complete(
        cfg: LlmSettings,
        key: String,
        messages: List<Msg>,
        model: String,
        temperature: Double = 0.3,
        timeoutMs: Long = 60_000
    ): String = suspendCancellableCoroutine { cont ->
        val call = newCall(cfg, key, body(messages, model, temperature, false), timeoutMs)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(LlmException("网络错误：${e.message}"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val text = runCatching { res.body?.string() ?: "" }.getOrDefault("")
                    if (!res.isSuccessful) {
                        if (cont.isActive) cont.resumeWithException(LlmException("API ${res.code}：${text.take(300)}", res.code))
                        return
                    }
                    val content = runCatching {
                        json.parseToJsonElement(text).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull ?: ""
                    }.getOrDefault("")
                    if (cont.isActive) cont.resume(content)
                }
            }
        })
    }

    /** 流式补全：逐段 emit delta，结束即完成；出错抛 LlmException */
    fun stream(
        cfg: LlmSettings,
        key: String,
        messages: List<Msg>,
        model: String,
        temperature: Double = 0.3
    ): Flow<String> = callbackFlow {
        val call = newCall(cfg, key, body(messages, model, temperature, true), 180_000)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(LlmException("网络错误：${e.message}"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { res ->
                    val text = if (!res.isSuccessful) runCatching { res.body?.string() ?: "" }.getOrDefault("") else ""
                    if (!res.isSuccessful) {
                        close(LlmException("API ${res.code}：${text.take(300)}", res.code))
                        return
                    }
                    val src = res.body?.source() ?: run { close(LlmException("响应没有 body")); return }
                    try {
                        while (true) {
                            val line = src.readUtf8Line() ?: break
                            val t = line.trim()
                            if (!t.startsWith("data:")) continue
                            val data = t.removePrefix("data:").trim()
                            if (data == "[DONE]") break
                            val delta = runCatching {
                                json.parseToJsonElement(data).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                                    ?.get("delta")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                            }.getOrNull()
                            if (!delta.isNullOrEmpty()) trySend(delta)
                        }
                        close()
                    } catch (e: Exception) {
                        close(LlmException(e.message ?: "流式读取失败"))
                    }
                }
            }
        })
        awaitClose { call.cancel() }
    }

    /** L3：整页结果一次调用打分；解析失败抛错，调用方降级为不打分 */
    suspend fun score(
        cfg: LlmSettings,
        key: String,
        query: String,
        goal: String?,
        items: List<SearchItem>
    ): Map<String, LlmScore> {
        val list = JsonArray(
            items.mapIndexed { i, it ->
                buildJsonObject {
                    put("i", i)
                    put("t", it.title.take(80))
                    put("a", it.author.take(30))
                    put("d", (it.desc ?: "").take(60))
                }
            }
        )
        val out = complete(
            cfg, key, listOf(Msg.text("user", Prompts.scorePrompt(query, goal, list.toString()))),
            modelFor(cfg, "filter"), 0.0, 45_000
        )
        val a = out.indexOf('{')
        val b = out.lastIndexOf('}')
        if (a < 0 || b <= a) throw LlmException("打分结果不是 JSON")
        val obj = json.parseToJsonElement(out.substring(a, b + 1)).jsonObject
        val arr = obj["items"]?.jsonArray ?: throw LlmException("打分结果缺少 items")
        val map = HashMap<String, LlmScore>()
        for (el in arr) {
            val o = el.jsonObject
            val idx = o["i"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: continue
            val target = items.getOrNull(idx) ?: continue
            val score = (o["score"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0).toInt().coerceIn(0, 100)
            map[target.url] = LlmScore(score, o["reason"]?.jsonPrimitive?.contentOrNull ?: "")
        }
        return map
    }
}
