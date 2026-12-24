package com.hui.searchassistant.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hui.searchassistant.model.Defaults
import com.hui.searchassistant.model.GuardState
import com.hui.searchassistant.model.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "hui_settings")

/**
 * 本地配置：一个 DataStore 文件，JSON 字符串分键存放，字段名与桌面版 config.json 对齐，便于互导。
 * 旧版 blacklist / tids 在读取时自动迁移为 partitions。
 */
class SettingsRepository(
    private val context: Context,
    private val crypto: KeystoreCrypto,
    scope: CoroutineScope
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    private object K {
        val SETTINGS = stringPreferencesKey("settings_json")
        val RECENT = stringPreferencesKey("recent_json")
        val API_KEY = stringPreferencesKey("api_key_enc")
        val OVERRIDES = stringPreferencesKey("overrides_json")
        val GUARD = stringPreferencesKey("guard_json")
    }

    private val _apiKey = MutableStateFlow("")
    /** 已解密的 API Key（内存里） */
    val apiKey: StateFlow<String> = _apiKey.asStateFlow()

    val settings: Flow<Settings> = context.dataStore.data.map { it[K.SETTINGS]?.let(::parseSettings) ?: Defaults.SETTINGS }

    val recent: Flow<List<String>> =
        context.dataStore.data.map { decodeList(it[K.RECENT]).take(12) }

    /** 「隐藏此元素」产生的选择器（bilibili） */
    val overrides: Flow<List<String>> =
        context.dataStore.data.map { decodeList(it[K.OVERRIDES]) }

    init {
        scope.launch {
            context.dataStore.data.collect { prefs ->
                val enc = prefs[K.API_KEY]
                _apiKey.value = if (enc.isNullOrBlank()) "" else (crypto.decrypt(enc) ?: "")
            }
        }
    }

    // ---------- settings ----------

    suspend fun current(): Settings = settings.first()

    suspend fun update(transform: (Settings) -> Settings): Settings {
        var result: Settings = Defaults.SETTINGS
        context.dataStore.edit { prefs ->
            val cur = prefs[K.SETTINGS]?.let(::parseSettings) ?: Defaults.SETTINGS
            result = transform(cur)
            prefs[K.SETTINGS] = json.encodeToString(Settings.serializer(), result)
        }
        return result
    }

    private fun parseSettings(raw: String): Settings = try {
        val obj = json.parseToJsonElement(raw).jsonObject
        var s = json.decodeFromJsonElement(Settings.serializer(), obj)
        if (!obj.containsKey("partitions")) {
            val legacy = (obj["blacklist"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?.filter { it.isNotBlank() }
            val kw = if (legacy.isNullOrEmpty()) Defaults.BLACKLIST else legacy
            val oldTids = (obj["tids"] as? JsonObject)?.get("bilibili")?.jsonPrimitive?.intOrNull
            val active = when {
                !obj.containsKey("tids") -> Defaults.ACTIVE_PARTITION
                oldTids == 188 -> "tech"
                oldTids == null -> "all"
                else -> "knowledge"
            }
            val legacyActive = (obj["activePartition"] as? JsonPrimitive)?.contentOrNull
            s = s.copy(
                partitions = Defaults.PARTITIONS.map { it.copy(keywords = kw) },
                activePartitions = listOfNotNull(legacyActive?.takeIf { it.isNotBlank() } ?: active)
            )
        }
        // 旧版单选 activePartition → activePartitions
        if (s.activePartitions.isEmpty()) {
            val legacy = (obj["activePartition"] as? JsonPrimitive)?.contentOrNull
            s = s.copy(activePartitions = listOfNotNull(legacy?.takeIf { it.isNotBlank() } ?: s.partitions.firstOrNull()?.id ?: "all"))
        }
        val valid = s.partitions.map { it.id }.toSet()
        val kept = s.activePartitions.filter { it in valid }
        if (kept.size != s.activePartitions.size) {
            s = s.copy(activePartitions = kept.ifEmpty { listOf(s.partitions.firstOrNull()?.id ?: "all") })
        }
        // v3：手机版页面强制展开播放器容器 + 自动播放后可用，默认切回手机版（用户仍可手动切桌面版）
        if (s.playerModeVersion < 3) {
            s = s.copy(playerMode = "mobile", playerModeVersion = 3)
        }
        s
    } catch (e: Exception) {
        Defaults.SETTINGS
    }

    // ---------- api key ----------

    suspend fun setApiKey(key: String) {
        val k = key.trim()
        context.dataStore.edit { prefs ->
            prefs[K.API_KEY] = if (k.isBlank()) "" else (crypto.encrypt(k) ?: "")
        }
        _apiKey.value = k
    }

    // ---------- recent ----------

    suspend fun addRecent(q: String) {
        if (q.isBlank()) return
        context.dataStore.edit { prefs ->
            val cur = decodeList(prefs[K.RECENT])
            prefs[K.RECENT] = json.encodeToString((listOf(q) + cur.filter { it != q }).distinct().take(12))
        }
    }

    suspend fun clearRecent() {
        context.dataStore.edit { it[K.RECENT] = "[]" }
    }

    // ---------- overrides ----------

    suspend fun pushOverride(sel: String) {
        context.dataStore.edit { prefs ->
            val cur = decodeList(prefs[K.OVERRIDES]).filter { it != sel }
            prefs[K.OVERRIDES] = json.encodeToString(cur + sel)
        }
    }

    suspend fun popOverride(): String? {
        var popped: String? = null
        context.dataStore.edit { prefs ->
            val cur = decodeList(prefs[K.OVERRIDES])
            popped = cur.lastOrNull()
            prefs[K.OVERRIDES] = json.encodeToString(cur.dropLast(1))
        }
        return popped
    }

    // ---------- guard ----------

    suspend fun saveGuard(state: GuardState) {
        context.dataStore.edit { it[K.GUARD] = json.encodeToString(state) }
    }

    suspend fun loadGuard(): GuardState? = runCatching {
        context.dataStore.data.first()[K.GUARD]?.let { json.decodeFromString<GuardState>(it) }
    }.getOrNull()

    private fun decodeList(raw: String?): List<String> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
}
