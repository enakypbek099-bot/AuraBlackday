package com.aura.blackday

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

enum class PerfMode { ECO, BALANCE, RISE }

data class GameItem(
    val pkg: String,
    val name: String,
    val tag: String,
    val hours: Int,
    val lastPlayed: String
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
}
