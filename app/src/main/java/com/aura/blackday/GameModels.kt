package com.aura.blackday

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

enum class PerfMode { ECO, BALANCE, RISE }

data class GameItem(
    val pkg: String,
    val name: String,
    val tag: String,
    val hours: Int,
    val lastPlayed: String,
    /** Реальное время в приложении (UsageStats), мс; -1 = нет данных / нет доступа */
    val usageMs: Long = -1L,
    /** Время последнего запуска (UsageStats), мс; 0 = не запускалась */
    val lastUsed: Long = 0L
)

data class GameProfile(
    var dnd: Boolean = false,
    var bright: Int = 80,
    var sound: Int = 70,
    var mode: PerfMode = PerfMode.BALANCE,
    var atmos: Boolean = false,
    var hdr: Int = 0,
    var noCalls: Boolean = false,
    var noMsg: Boolean = false
)

/** Одно сообщение для бегущей строки в игровом оверлее. kind: w/t/d/s/m/o (как в HTML: WhatsApp, Telegram, Discord, Steam, Почта, прочее). */
data class MarqueeMsg(
    val kind: Char,
    val app: String,
    val text: String,
    val time: Long = System.currentTimeMillis()
)

/** Очередь сообщений бегущей строки. Наполняется AuraNotificationListener, читается OverlayService. */
object MarqueeQueue {
    const val MAX = 20

    private val q = java.util.ArrayDeque<MarqueeMsg>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun kindOf(pkg: String): Char = when {
        pkg.contains("whatsapp", true) -> 'w'
        pkg.contains("telegram", true) -> 't'
        pkg.contains("discord", true) -> 'd'
        pkg.contains("steam", true) -> 's'
        pkg.contains("gm", true) || pkg.contains("mail", true) || pkg.contains("outlook", true) -> 'm'
        else -> 'o'
    }

    fun push(m: MarqueeMsg) {
        synchronized(q) {
            q.addLast(m)
            while (q.size > MAX) q.pollFirst()
        }
        listeners.forEach { runCatching { it() } }
    }

    /** Забрать самое старое сообщение (или null). */
    fun poll(): MarqueeMsg? = synchronized(q) { q.pollFirst() }

    /** Копия очереди без извлечения. */
    fun snapshot(): List<MarqueeMsg> = synchronized(q) { q.toList() }

    fun size(): Int = synchronized(q) { q.size }

    fun clear() { synchronized(q) { q.clear() } }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
}

object PrefsStore {
    private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        if (sp == null) sp = ctx.applicationContext.getSharedPreferences("aura_prefs", Context.MODE_PRIVATE)
    }

    private fun p(): SharedPreferences = sp ?: error("PrefsStore.init(context) не вызван")

    // ---------- игры ----------
    fun getGames(): List<String> {
        val a = runCatching { JSONArray(p().getString("games", "[]")) }.getOrDefault(JSONArray())
        return List(a.length()) { a.getString(it) }
    }

    private fun saveGames(l: Collection<String>) {
        p().edit().putString("games", JSONArray(l.toList()).toString()).apply()
    }

    fun addGame(pkg: String) = saveGames(LinkedHashSet(getGames()).apply { add(pkg) })

    fun removeGame(pkg: String) {
        saveGames(getGames().filter { it != pkg })
        val o = profiles()
        if (o.remove(pkg) != null) p().edit().putString("profiles", o.toString()).apply()
    }

    // ---------- профили ----------
    private fun profiles(): JSONObject =
        runCatching { JSONObject(p().getString("profiles", "{}")) }.getOrDefault(JSONObject())

    fun getProfile(pkg: String): GameProfile {
        val o = profiles().optJSONObject(pkg) ?: return GameProfile()
        val d = GameProfile()
        return GameProfile(
            dnd = o.optBoolean("dnd", d.dnd),
            bright = o.optInt("bright", d.bright),
            sound = o.optInt("sound", d.sound),
            mode = runCatching { PerfMode.valueOf(o.optString("mode")) }.getOrDefault(d.mode),
            atmos = o.optBoolean("atmos", d.atmos),
            hdr = o.optInt("hdr", d.hdr),
            noCalls = o.optBoolean("noCalls", d.noCalls),
            noMsg = o.optBoolean("noMsg", d.noMsg)
        )
    }

    fun saveProfile(pkg: String, g: GameProfile) {
        val all = profiles()
        all.put(pkg, JSONObject().apply {
            put("dnd", g.dnd); put("bright", g.bright); put("sound", g.sound)
            put("mode", g.mode.name); put("atmos", g.atmos); put("hdr", g.hdr)
            put("noCalls", g.noCalls); put("noMsg", g.noMsg)
        })
        p().edit().putString("profiles", all.toString()).apply()
    }

    // ---------- прицел ----------
    var crossShape: String
        get() = p().getString("cross_shape", "cross") ?: "cross"
        set(v) = p().edit().putString("cross_shape", v).apply()

    var crossColor: String
        get() = p().getString("cross_color", "#FF0000") ?: "#FF0000"
        set(v) = p().edit().putString("cross_color", v).apply()

    var crossSize: Int
        get() = p().getInt("cross_size", 40)
        set(v) = p().edit().putInt("cross_size", v).apply()

    // ---------- позиция gtab ----------
    var gtabRight: Boolean
        get() = p().getBoolean("gtab_right", true)
        set(v) = p().edit().putBoolean("gtab_right", v).apply()

    /** -1 = не задана, использовать позицию по умолчанию */
    var gtabY: Int
        get() = p().getInt("gtab_y", -1)
        set(v) = p().edit().putInt("gtab_y", v).apply()

    // ---------- состояние игрового оверлея (кокпит) ----------
    /** 0 = выкл, 1 = Night Vision, 2 = Shadow Lift */
    var night: Int
        get() = p().getInt("ov_night", 0)
        set(v) = p().edit().putInt("ov_night", v.coerceIn(0, 2)).apply()

    var therm: Boolean
        get() = p().getBoolean("ov_therm", false)
        set(v) = p().edit().putBoolean("ov_therm", v).apply()

    var counter: Boolean
        get() = p().getBoolean("ov_counter", false)
        set(v) = p().edit().putBoolean("ov_counter", v).apply()

    var amoled: Boolean
        get() = p().getBoolean("ov_amoled", false)
        set(v) = p().edit().putBoolean("ov_amoled", v).apply()

    var keepAwake: Boolean
        get() = p().getBoolean("ov_keep_awake", false)
        set(v) = p().edit().putBoolean("ov_keep_awake", v).apply()

    var steps: Boolean
        get() = p().getBoolean("ov_steps", false)
        set(v) = p().edit().putBoolean("ov_steps", v).apply()

    /** 0 = выкл, 1 = Низкий, 2 = Высокий, 3 = Робот */
    var voice: Int
        get() = p().getInt("ov_voice", 0)
        set(v) = p().edit().putInt("ov_voice", v.coerceIn(0, 3)).apply()

    var mic3: Boolean
        get() = p().getBoolean("ov_mic3", false)
        set(v) = p().edit().putBoolean("ov_mic3", v).apply()

    /** Бегущая строка уведомлений (плитка «Бегущая строка», по умолчанию включена, как в HTML) */
    var marqueeOn: Boolean
        get() = p().getBoolean("ov_marquee", true)
        set(v) = p().edit().putBoolean("ov_marquee", v).apply()

    /**
     * Глобальный флаг «сбрасывать входящие звонки». Включает только оверлей на время игры
     * и обязан выключать при выходе — по умолчанию false, чтобы звонки не блокировались вне игры.
     */
    var callBlockActive: Boolean
        get() = p().getBoolean("call_block_active", false)
        set(v) = p().edit().putBoolean("call_block_active", v).apply()

    /** Сбросить временное состояние кокпита (вызывается при выходе из игры). */
    fun resetOverlayState() {
        p().edit()
            .putInt("ov_night", 0)
            .putBoolean("ov_therm", false)
            .putBoolean("ov_counter", false)
            .putBoolean("ov_steps", false)
            .putInt("ov_voice", 0)
            .putBoolean("ov_mic3", false)
            .putBoolean("call_block_active", false)
            .apply()
    }
}
