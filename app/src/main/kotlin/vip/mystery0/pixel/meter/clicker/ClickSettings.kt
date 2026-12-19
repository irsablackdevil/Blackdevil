package vip.mystery0.pixel.meter.clicker

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** Maximum number of click points on screen. */
const val MAX_POINTS = 12

/** Maximum number of stored scan reports and spike reports (oldest are deleted automatically). */
const val MAX_REPORTS = 10

val Context.clickDataStore: DataStore<Preferences> by preferencesDataStore(name = "blackdevil_click")

/** Snapshot of every Click Scan setting. */
data class ClickSettings(
    val windowMs: Int = 300,
    /** 0 = point K, 1 = Android back, 2 = off. */
    val backMode: Int = 0,
    /** 0 = in order, 1..100 = shuffled pattern number. */
    val pattern: Int = 100,
    val testPauseMs: Int = 100,
    val backPauseMs: Int = 200,
    val rounds: Int = 1,
    val lagMs: Int = 150,
    val dataKb: Int = 50,
    val tapToleranceMs: Int = 150,
    /** 0 = download only, 1 = upload only. */
    val spikeDirection: Int = 0,
    val recordSpontaneous: Boolean = false,
    val wifiOnly: Boolean = true,
    val points: String = "",
    val backPoint: String = "",
    val configName: String = "",
    val configs: String = "{}",
    val scanHistory: String = "[]",
    val spikeReports: String = "[]",
    val prevStats: String = "",
    val reload: Long = 0L,
)

internal object ClickKeys {
    val WINDOW = intPreferencesKey("window")
    val BACK_MODE = intPreferencesKey("back_mode")
    val PATTERN = intPreferencesKey("pattern")
    val TEST_PAUSE = intPreferencesKey("odd")
    val BACK_PAUSE = intPreferencesKey("even")
    val ROUNDS = intPreferencesKey("rounds")
    val LAG = intPreferencesKey("lag")
    val DATA = intPreferencesKey("data")
    val TOLERANCE = intPreferencesKey("tol")
    val DIRECTION = intPreferencesKey("dir")
    val SPONTANEOUS = booleanPreferencesKey("spont")
    val WIFI_ONLY = booleanPreferencesKey("wifi")
    val POINTS = stringPreferencesKey("points")
    val BACK = stringPreferencesKey("back")
    val NAME = stringPreferencesKey("name")
    val CONFIGS = stringPreferencesKey("configs")
    val SCANS = stringPreferencesKey("scan_history")
    val SPIKES = stringPreferencesKey("spike_reports")
    val PREV = stringPreferencesKey("prev")
    val RELOAD = longPreferencesKey("reload")
}

/** Persistent settings, saved configurations and reports of Click Scan. */
class ClickSettingsRepository(private val store: DataStore<Preferences>) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _settings = MutableStateFlow(ClickSettings())
    val settings: StateFlow<ClickSettings> = _settings.asStateFlow()

    init {
        _settings.value = runBlocking { store.data.first().toSettings() }
        scope.launch { store.data.collect { _settings.value = it.toSettings() } }
    }

    private fun Preferences.toSettings(): ClickSettings {
        val d = ClickSettings()
        return ClickSettings(
            windowMs = this[ClickKeys.WINDOW] ?: d.windowMs,
            backMode = this[ClickKeys.BACK_MODE] ?: d.backMode,
            pattern = this[ClickKeys.PATTERN] ?: d.pattern,
            testPauseMs = this[ClickKeys.TEST_PAUSE] ?: d.testPauseMs,
            backPauseMs = this[ClickKeys.BACK_PAUSE] ?: d.backPauseMs,
            rounds = this[ClickKeys.ROUNDS] ?: d.rounds,
            lagMs = this[ClickKeys.LAG] ?: d.lagMs,
            dataKb = this[ClickKeys.DATA] ?: d.dataKb,
            tapToleranceMs = this[ClickKeys.TOLERANCE] ?: d.tapToleranceMs,
            spikeDirection = this[ClickKeys.DIRECTION] ?: d.spikeDirection,
            recordSpontaneous = this[ClickKeys.SPONTANEOUS] ?: d.recordSpontaneous,
            wifiOnly = this[ClickKeys.WIFI_ONLY] ?: d.wifiOnly,
            points = this[ClickKeys.POINTS] ?: d.points,
            backPoint = this[ClickKeys.BACK] ?: d.backPoint,
            configName = this[ClickKeys.NAME] ?: d.configName,
            configs = this[ClickKeys.CONFIGS] ?: d.configs,
            scanHistory = this[ClickKeys.SCANS] ?: d.scanHistory,
            spikeReports = this[ClickKeys.SPIKES] ?: d.spikeReports,
            prevStats = this[ClickKeys.PREV] ?: d.prevStats,
            reload = this[ClickKeys.RELOAD] ?: d.reload,
        )
    }

    /** Writes and updates the in-memory snapshot before returning. */
    suspend fun updateNow(block: (MutablePreferences) -> Unit) {
        val result = store.edit { block(it) }
        _settings.value = result.toSettings()
    }

    fun update(block: (MutablePreferences) -> Unit) {
        scope.launch { updateNow(block) }
    }

    fun <T> put(key: Preferences.Key<T>, value: T) = update { it[key] = value }

    /** Makes the accessibility service rebuild its points and back point. */
    fun bumpReload(p: MutablePreferences) {
        p[ClickKeys.RELOAD] = System.currentTimeMillis()
    }

    fun setBackMode(mode: Int) = update {
        it[ClickKeys.BACK_MODE] = mode
        bumpReload(it)
    }

    // ---- Reports ----

    private fun prepend(old: String?, item: JSONObject): String {
        val out = JSONArray().put(item)
        val previous = runCatching { JSONArray(old ?: "[]") }.getOrDefault(JSONArray())
        for (i in 0 until minOf(previous.length(), MAX_REPORTS - 1)) out.put(previous.get(i))
        return out.toString()
    }

    suspend fun pushScanNow(record: JSONObject, prevStats: String) = updateNow {
        it[ClickKeys.SCANS] = prepend(it[ClickKeys.SCANS], record)
        it[ClickKeys.PREV] = prevStats
    }

    fun pushSpikeReport(record: JSONObject) = update {
        it[ClickKeys.SPIKES] = prepend(it[ClickKeys.SPIKES], record)
    }

    private fun removeAt(old: String?, index: Int): String {
        val previous = runCatching { JSONArray(old ?: "[]") }.getOrDefault(JSONArray())
        val out = JSONArray()
        for (i in 0 until previous.length()) if (i != index) out.put(previous.get(i))
        return out.toString()
    }

    fun deleteScan(index: Int) = update { it[ClickKeys.SCANS] = removeAt(it[ClickKeys.SCANS], index) }

    fun deleteSpikeReport(index: Int) = update { it[ClickKeys.SPIKES] = removeAt(it[ClickKeys.SPIKES], index) }

    // ---- Saved configurations ----

    fun configNames(s: ClickSettings = settings.value): List<String> =
        runCatching { JSONObject(s.configs).keys().asSequence().toList() }.getOrDefault(emptyList())

    fun configJson(s: ClickSettings = settings.value): JSONObject = JSONObject()
        .put("points", s.points).put("back", s.backPoint)
        .put("window", s.windowMs).put("back_mode", s.backMode).put("pattern", s.pattern)
        .put("odd", s.testPauseMs).put("even", s.backPauseMs).put("rounds", s.rounds)
        .put("lag", s.lagMs).put("data", s.dataKb).put("tol", s.tapToleranceMs)
        .put("dir", s.spikeDirection).put("spont", s.recordSpontaneous).put("wifi", s.wifiOnly)

    fun exportJson(name: String): String? {
        val c = runCatching { JSONObject(settings.value.configs).getJSONObject(name) }.getOrNull() ?: return null
        return JSONObject().put("name", name).put("config", c).toString(2)
    }

    fun saveConfig(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        update {
            val all = runCatching { JSONObject(it[ClickKeys.CONFIGS] ?: "{}") }.getOrDefault(JSONObject())
            val cur = _settings.value
            all.put(n, configJson(cur))
            it[ClickKeys.CONFIGS] = all.toString()
            it[ClickKeys.NAME] = n
        }
    }

    fun loadConfig(name: String): Boolean {
        val c = runCatching { JSONObject(settings.value.configs).getJSONObject(name) }.getOrNull() ?: return false
        if (!validConfig(c)) return false
        update { applyConfig(it, c, name) }
        return true
    }

    fun deleteConfig(name: String) = update {
        val all = runCatching { JSONObject(it[ClickKeys.CONFIGS] ?: "{}") }.getOrDefault(JSONObject())
        all.remove(name)
        it[ClickKeys.CONFIGS] = all.toString()
    }

    /** Returns an error message, or null on success. Also accepts files exported by ZR Click Monitor. */
    fun importConfig(text: String): String? {
        return try {
            val obj = JSONObject(text)
            val cfg = obj.getJSONObject("config")
            val name = obj.getString("name").trim()
            if (name.isEmpty() || !validConfig(cfg)) return "Format file konfigurasi tidak valid"
            update {
                val all = runCatching { JSONObject(it[ClickKeys.CONFIGS] ?: "{}") }.getOrDefault(JSONObject())
                all.put(name, cfg)
                it[ClickKeys.CONFIGS] = all.toString()
            }
            null
        } catch (e: Exception) {
            e.message ?: "Gagal membaca file"
        }
    }

    fun resetDefaults() = update {
        val d = ClickSettings()
        it[ClickKeys.WINDOW] = d.windowMs
        it[ClickKeys.BACK_MODE] = d.backMode
        it[ClickKeys.PATTERN] = d.pattern
        it[ClickKeys.TEST_PAUSE] = d.testPauseMs
        it[ClickKeys.BACK_PAUSE] = d.backPauseMs
        it[ClickKeys.ROUNDS] = d.rounds
        it[ClickKeys.LAG] = d.lagMs
        it[ClickKeys.DATA] = d.dataKb
        it[ClickKeys.TOLERANCE] = d.tapToleranceMs
        it[ClickKeys.DIRECTION] = d.spikeDirection
        it[ClickKeys.SPONTANEOUS] = d.recordSpontaneous
        it[ClickKeys.WIFI_ONLY] = d.wifiOnly
        bumpReload(it)
    }

    private fun applyConfig(p: MutablePreferences, c: JSONObject, name: String) {
        val d = ClickSettings()
        p[ClickKeys.POINTS] = c.optString("points", "")
        p[ClickKeys.BACK] = c.optString("back", "")
        p[ClickKeys.NAME] = name
        p[ClickKeys.WINDOW] = c.optInt("window", d.windowMs)
        p[ClickKeys.BACK_MODE] = c.optInt("back_mode", d.backMode)
        p[ClickKeys.PATTERN] = c.optInt("pattern", d.pattern)
        p[ClickKeys.TEST_PAUSE] = c.optInt("odd", d.testPauseMs)
        p[ClickKeys.BACK_PAUSE] = c.optInt("even", d.backPauseMs)
        p[ClickKeys.ROUNDS] = c.optInt("rounds", d.rounds)
        p[ClickKeys.LAG] = c.optInt("lag", d.lagMs)
        p[ClickKeys.DATA] = c.optInt("data", d.dataKb)
        p[ClickKeys.TOLERANCE] = c.optInt("tol", d.tapToleranceMs)
        p[ClickKeys.DIRECTION] = c.optInt("dir", d.spikeDirection)
        p[ClickKeys.SPONTANEOUS] = c.optBoolean("spont", d.recordSpontaneous)
        p[ClickKeys.WIFI_ONLY] = c.optBoolean("wifi", d.wifiOnly)
        bumpReload(p)
    }

    private fun validPoints(s: String) =
        s.isEmpty() || Regex("""-?\d+,-?\d+(;-?\d+,-?\d+)*""").matches(s)

    private fun validBack(s: String) = s.isEmpty() || Regex("""-?\d+,-?\d+""").matches(s)

    private fun validConfig(c: JSONObject) =
        validPoints(c.optString("points", "?")) && validBack(c.optString("back", ""))
}
