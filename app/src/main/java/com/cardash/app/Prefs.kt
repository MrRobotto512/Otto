package com.cardash.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/** [food]: the search that found it says it is a place to eat. False when that is not known. */
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double, val food: Boolean = false)

/** Persistent user settings, observable from Compose. Call [save] after changing anything. */
object Prefs {
    private lateinit var sp: SharedPreferences

    var obdMac by mutableStateOf<String?>(null)
    var obdName by mutableStateOf<String?>(null)
    /** The chosen adapter is Bluetooth Low Energy (connects differently from classic Bluetooth). */
    var obdBle by mutableStateOf(false)
    var imperial by mutableStateOf(true)
    var darkMap by mutableStateOf(true)
    var voice by mutableStateOf(true)
    var demo by mutableStateOf(false)
    var traffic by mutableStateOf(true)
    /** Which of the owner's vehicles the tablet is in (see Cars). */
    var car by mutableStateOf("generic")
    /** Show boost / manifold pressure readouts. Off for naturally aspirated engines. */
    var turbo by mutableStateOf(false)
    /** Tilted chase camera with 3D buildings while a route is active. */
    var nav3d by mutableStateOf(true)
    /** Map layout: 0 = Classic (the original), 1 = Navigator (a dedicated-GPS style screen). */
    var mapLayout by mutableIntStateOf(0)
    /** Navigator map colours: 0 = automatic by sunrise and sunset, 1 = day, 2 = night. */
    var mapMode by mutableIntStateOf(0)
    /** Speak the start-up health check and non-urgent health notes. Urgent warnings are spoken regardless. */
    var healthVoice by mutableStateOf(true)
    /** Ask for routes that stay off toll roads. */
    var avoidTolls by mutableStateOf(false)
    /** What a gallon of gas costs, in dollars, as the driver set it. 0 = not set: no cost figures are given. */
    var gasPrice by mutableStateOf(0f)
    /** The same for premium, used for vehicles that take it. */
    var gasPremium by mutableStateOf(0f)
    /** Otto asks whether to look up deals when he starts a route to a place to eat. */
    var dealsAsk by mutableStateOf(true)
    /** Soft tones for warnings, arrival and Otto waking. */
    var chimes by mutableStateOf(true)
    /** Vehicles (by id) the driver says are running the other grade from their profile just now. */
    var otherGrade by mutableStateOf(setOf<String>())
    /** Live video channels opened by name. Starts as the built-in list. */
    var channels by mutableStateOf(VideoRules.CHANNELS)
    /** People Otto may call on Messenger, picked on the Calls page of Settings. */
    var callPeople by mutableStateOf(listOf<CallRules.Person>())
    fun saveCallPeople(list: List<CallRules.Person>) { callPeople = list; sp.edit().putString("call_people", CallRules.pack(list)).apply() }
    fun saveChannels(list: List<VideoRules.Channel>) { channels = list; sp.edit().putString("channels", VideoRules.pack(list)).apply() }
    /** Things to play saved on the audio page. */
    var favorites by mutableStateOf(listOf<Favorites.Item>())
    fun saveFavorites(list: List<Favorites.Item>) { favorites = list; sp.edit().putString("favorites", Favorites.pack(list)).apply() }
    /** What has been played lately, newest first, for the audio page. Kept on the tablet only. */
    /** The last radio channel Otto started in an app, so "play SiriusXM" goes back to it. */
    fun channelList(pkg: String): String = sp.getString("channels_$pkg", "") ?: ""
    fun saveChannelList(pkg: String, text: String) { sp.edit().putString("channels_$pkg", text).apply() }
    fun lastChannel(pkg: String): String? = sp.getString("last_channel_$pkg", null)
    fun saveLastChannel(pkg: String, name: String) { sp.edit().putString("last_channel_$pkg", name).apply() }
    var recentPlays by mutableStateOf(listOf<Favorites.Item>())
    fun saveRecentPlays(list: List<Favorites.Item>) { recentPlays = list; sp.edit().putString("recentPlays", Favorites.pack(list)).apply() }
    /** The voice Otto speaks with (the speech engine's own name for it; null = Otto's default) and how fast. */
    var voiceName by mutableStateOf<String?>(null)
    var voiceRate by mutableStateOf(1f)
    /** Otto's replies in the natural online voice when there is a connection, and which of those voices. */
    var cloudVoice by mutableStateOf(false)
    var cloudVoiceName by mutableStateOf("Sulafat")
    /** "Hey Otto" hands-free trigger. */
    var wake by mutableStateOf(false)
    /** How easily "Hey Otto" wakes him: 0 (lowest) to 4 (highest), see WakeRules. */
    var wakeLevel by mutableIntStateOf(WakeRules.NORMAL)
    /** Live readings drawn with more movement (docs/CHECKS.md 5i). Off unless switched on. */
    var overload by mutableStateOf(false)
    fun saveOverload(v: Boolean) { overload = v; sp.edit().putBoolean("overload", v).apply() }
    fun saveWakeLevel(v: Int) { wakeLevel = v; sp.edit().putInt("wakeLevel", v).apply() }
    /** 0 = Default, 1 = Modern, 2 = Fancy */
    var theme by mutableIntStateOf(0)
    /** Colours of the whole app: 0 = Classic, 1 = Green. Separate from the dashboard style, which is the layout. */
    var look by mutableIntStateOf(0)
    var pinned by mutableStateOf(listOf<String>())
    var pinsInitialised = false
    var recents by mutableStateOf(listOf<Place>())

    /** A trip that was under way when the app last stopped, offered for resuming. Null once answered. */
    var pendingTrip by mutableStateOf<Place?>(null)

    /** Remembers the destination while a trip is under way ([p] null once it ends), so a restart can offer it again. Kept on the tablet only. */
    fun setTrip(p: Place?) {
        if (!::sp.isInitialized) return
        if (p == null) { pendingTrip = null; sp.edit().remove("trip").apply() }
        else sp.edit().putString("trip", JSONObject().put("n", p.name).put("d", p.detail).put("la", p.lat).put("lo", p.lon).put("at", System.currentTimeMillis()).toString()).apply()
    }

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("cardash", Context.MODE_PRIVATE)
        Keys.init(ctx)
        Cars.init(ctx)
        PhoneLink.init(ctx)
        load()
    }

    /** What goes in the copy a paired phone keeps: the settings [com.cardash.link.BackupRules] names, as they are stored. */
    fun backupValues(): Map<String, Any?> = if (!::sp.isInitialized) emptyMap() else sp.all.filterKeys { it in com.cardash.link.BackupRules.KEYS } + ("cars" to CarRules.pack(Cars.custom))

    /** Puts a copy back over the settings held now, and takes them up at once. Only what the copy names is touched. */
    fun applyBackup(b: com.cardash.link.Backup) {
        val e = sp.edit()
        b.items.forEach { (k, v) ->
            if (k == "cars") return@forEach
            when (com.cardash.link.BackupRules.KEYS[k]) {
                com.cardash.link.BackupRules.Kind.BOOL -> (v as? Boolean)?.let { e.putBoolean(k, it) }
                com.cardash.link.BackupRules.Kind.INT -> (v as? Int)?.let { e.putInt(k, it) }
                com.cardash.link.BackupRules.Kind.NUM -> (v as? Number)?.let { e.putFloat(k, it.toFloat()) }
                com.cardash.link.BackupRules.Kind.TEXT -> (v as? String)?.let { e.putString(k, it) }
                null -> {}
            }
        }
        e.commit()
        (b.items["cars"] as? String)?.let { Cars.restore(it) }
        load()
        if (car != Cars.GENERIC.id && Cars.list.none { it.id == car }) { car = Cars.GENERIC.id; save() }
    }

    private fun load() {
        obdMac = sp.getString("obdMac", null)
        obdName = sp.getString("obdName", null)
        obdBle = sp.getBoolean("obdBle", false)
        imperial = sp.getBoolean("imperial", Locale.getDefault().country in setOf("US", "GB", "LR", "MM"))
        darkMap = sp.getBoolean("darkMap", true)
        voice = sp.getBoolean("voice", true)
        demo = sp.getBoolean("demo", false)
        traffic = sp.getBoolean("traffic", true)
        car = sp.getString("car", "generic") ?: "generic"
        turbo = sp.getBoolean("turbo", false)
        nav3d = sp.getBoolean("nav3d", true)
        wake = sp.getBoolean("wake", false)
        wakeLevel = sp.getInt("wakeLevel", WakeRules.NORMAL)
        overload = sp.getBoolean("overload", false)
        healthVoice = sp.getBoolean("healthVoice", true)
        avoidTolls = sp.getBoolean("avoidTolls", false)
        gasPrice = sp.getFloat("gasPrice", 0f); gasPremium = sp.getFloat("gasPremium", 0f); dealsAsk = sp.getBoolean("dealsAsk", true); chimes = sp.getBoolean("chimes", true)
        sp.getString("channels", null)?.let { channels = VideoRules.unpack(it) }
        sp.getString("call_people", null)?.let { callPeople = CallRules.unpack(it) }
        favorites = Favorites.unpack(sp.getString("favorites", "") ?: "")
        recentPlays = Favorites.unpack(sp.getString("recentPlays", "") ?: "", Favorites.RECENTS)
        otherGrade = (sp.getString("otherGrade", "") ?: "").split(",").filter { it.isNotBlank() }.toSet()
        voiceName = sp.getString("voiceName", null); voiceRate = sp.getFloat("voiceRate", 1f)
        cloudVoice = sp.getBoolean("onlineVoice", false); cloudVoiceName = sp.getString("cloudVoiceName", null) ?: "Sulafat"
        mapLayout = sp.getInt("mapLayout", 0).coerceIn(0, 1)
        mapMode = sp.getInt("mapMode", 0).coerceIn(0, 2)
        theme = sp.getInt("theme", 0).let { if (it in THEMES) it else 0 }
        look = sp.getInt("look", 0).coerceIn(0, Theme.NAMES.size - 1)
        pinsInitialised = sp.contains("pinned")
        pinned = (sp.getString("pinned", "") ?: "").split(',').filter { it.isNotBlank() }
        runCatching {
            val o = JSONObject(sp.getString("trip", null) ?: return@runCatching)
            // an unfinished trip is only worth offering the same day
            if (System.currentTimeMillis() - o.getLong("at") < 8 * 3_600_000L) pendingTrip = Place(o.getString("n"), o.getString("d"), o.getDouble("la"), o.getDouble("lo"))
            else sp.edit().remove("trip").apply()
        }
        recents = try {
            val a = JSONArray(sp.getString("recents", "[]"))
            List(a.length()) {
                val o = a.getJSONObject(it)
                Place(o.getString("n"), o.getString("d"), o.getDouble("la"), o.getDouble("lo"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save() {
        val a = JSONArray()
        recents.forEach { a.put(JSONObject().put("n", it.name).put("d", it.detail).put("la", it.lat).put("lo", it.lon)) }
        sp.edit()
            .putString("obdMac", obdMac).putString("obdName", obdName).putBoolean("obdBle", obdBle)
            .putBoolean("imperial", imperial).putBoolean("darkMap", darkMap)
            .putBoolean("voice", voice).putBoolean("demo", demo).putBoolean("traffic", traffic).putString("car", car).putBoolean("turbo", turbo).putBoolean("nav3d", nav3d).putBoolean("wake", wake).putBoolean("healthVoice", healthVoice).putBoolean("avoidTolls", avoidTolls).putFloat("gasPrice", gasPrice).putFloat("gasPremium", gasPremium).putBoolean("dealsAsk", dealsAsk).putBoolean("chimes", chimes).putString("otherGrade", otherGrade.joinToString(",")).putString("voiceName", voiceName).putFloat("voiceRate", voiceRate).putBoolean("onlineVoice", cloudVoice).putString("cloudVoiceName", cloudVoiceName).putInt("theme", theme).putInt("look", look).putInt("mapLayout", mapLayout).putInt("mapMode", mapMode)
            .putString("pinned", pinned.joinToString(","))
            .putString("recents", a.toString())
            .apply()
        pinsInitialised = true
    }

    fun addRecent(p: Place) {
        recents = (listOf(p) + recents.filter { it.name != p.name || it.detail != p.detail }).take(8)
        save()
    }

    fun togglePin(pkg: String) {
        pinned = if (pkg in pinned) pinned - pkg else (pinned + pkg).takeLast(7)
        save()
    }
}

/** Unit-aware formatting. */
object Fmt {
    val speedUnit get() = if (Prefs.imperial) "mph" else "km/h"
    fun speed(kmh: Float) = (if (Prefs.imperial) kmh * 0.621371f else kmh).roundToInt()

    fun temp(c: Float) = if (Prefs.imperial) "${(c * 9 / 5 + 32).roundToInt()}" else "${c.roundToInt()}"
    val tempUnit get() = if (Prefs.imperial) "°F" else "°C"

    fun dist(m: Double): String = if (Prefs.imperial) {
        val ft = m * 3.28084
        if (ft < 500) "${((ft / 50).roundToInt() * 50).coerceAtLeast(50)} ft"
        else String.format(Locale.US, if (m / 1609.34 < 10) "%.1f mi" else "%.0f mi", m / 1609.34)
    } else {
        if (m < 1000) "${((m / 10).roundToInt() * 10).coerceAtLeast(10)} m"
        else String.format(Locale.US, if (m < 10000) "%.1f km" else "%.0f km", m / 1000)
    }

    fun spokenDist(m: Double): String = if (Prefs.imperial) {
        val ft = m * 3.28084
        when {
            ft < 800 -> "${((ft / 100).roundToInt() * 100).coerceAtLeast(100)} feet"
            m < 600 -> "a quarter mile"
            m < 1000 -> "half a mile"
            else -> String.format(Locale.US, "%.1f miles", m / 1609.34)
        }
    } else {
        if (m < 1000) "${((m / 50).roundToInt() * 50).coerceAtLeast(50)} meters"
        else String.format(Locale.US, "%.1f kilometers", m / 1000)
    }

    fun tripDist(km: Double): String =
        if (Prefs.imperial) String.format(Locale.US, "%.1f mi", km * 0.621371) else String.format(Locale.US, "%.1f km", km)

    fun duration(sec: Double): String {
        val min = (sec / 60).roundToInt()
        return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    }

    /** Fuel economy from distance (km) and fuel (L): mpg or L/100km. */
    fun economy(km: Double, litres: Double): String? {
        if (km < 0.001 || litres < 0.00001) return null
        val v = if (Prefs.imperial) (km * 0.621371) / (litres / 3.78541) else litres / km * 100
        return String.format(Locale.US, "%.1f", v.coerceAtMost(99.9))
    }

    val economyUnit get() = if (Prefs.imperial) "mpg" else "L/100"
}
