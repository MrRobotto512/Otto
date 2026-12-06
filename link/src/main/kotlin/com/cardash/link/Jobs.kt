package com.cardash.link

import org.json.JSONArray
import org.json.JSONObject

/** A routine job the owner added for one vehicle: what it is called and how often it comes round. 0 = that measure is not used. */
data class CustomJob(val car: String, val key: String, val name: String, val miles: Int, val months: Int)

/**
 * Jobs of the owner's own beside Otto's built-in list: cabin filter, wiper blades, a timing belt. Each belongs to one
 * vehicle and is counted like the built-in ones, by distance, by time, or by whichever comes first.
 */
object JobRules {
    const val MAX = 8
    const val PREFIX = "x-"
    fun isCustom(key: String) = key.startsWith(PREFIX)

    fun name(raw: String): String? = raw.filter { it >= ' ' }.trim().replace(Regex("\\s+"), " ").take(40).takeIf { it.length >= 2 }
    fun okMiles(v: Int) = v == 0 || v in 500..300_000
    fun okMonths(v: Int) = v == 0 || v in 1..240
    /** What the owner typed for an interval: empty is "not used", otherwise a whole number, commas allowed. Null when it is neither. */
    fun number(typed: String): Int? {
        val t = typed.trim().replace(",", "")
        return if (t.isEmpty()) 0 else if (Regex("\\d{1,6}").matches(t)) t.toInt() else null
    }
    /** Why this cannot be added, or null when it can. */
    fun problem(name: String?, miles: Int?, months: Int?, held: Int): String? = when {
        held >= MAX -> "This vehicle already has $MAX jobs of its own."
        name == null -> "Give the job a name."
        miles == null || !okMiles(miles) -> "Miles: leave empty, or a number from 500 to 300,000."
        months == null || !okMonths(months) -> "Months: leave empty, or a number from 1 to 240."
        miles == 0 && months == 0 -> "Say how often: miles, months, or both."
        else -> null
    }

    /** A key for a new job, made from its name and not one already in use. */
    fun key(name: String, taken: Set<String>): String {
        val slug = name.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-').take(24).ifEmpty { "job" }
        var k = PREFIX + slug; var n = 2
        while (k in taken) k = PREFIX + slug + "-" + n++
        return k
    }

    /** "Every 15,000 mi or 12 months" */
    fun every(miles: Int, months: Int): String {
        val a = if (miles > 0) String.format(java.util.Locale.US, "%,d mi", miles) else null
        val b = if (months > 0) "$months month${if (months == 1) "" else "s"}" else null
        return "Every " + listOfNotNull(a, b).joinToString(" or ")
    }

    /** The jobs after one is added for [car], or null when it cannot be: full, a bad interval, or a name already there. */
    fun add(held: List<CustomJob>, car: String, rawName: String, miles: Int, months: Int): List<CustomJob>? {
        val n = name(rawName)
        val mine = held.filter { it.car == car }
        if (problem(n, miles, months, mine.size) != null || mine.any { it.name.equals(n, ignoreCase = true) }) return null
        return held + CustomJob(car, key(n!!, mine.map { it.key }.toSet()), n, miles, months)
    }

    private fun okId(s: String) = s.length in 1..40 && s.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }

    fun pack(list: List<CustomJob>): JSONArray = JSONArray().apply { list.forEach { put(JSONObject().put("car", it.car).put("key", it.key).put("name", it.name).put("miles", it.miles).put("months", it.months)) } }
    fun unpack(a: JSONArray?): List<CustomJob> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val car = o.optString("car"); val key = o.optString("key"); val n = name(o.optString("name")); val mi = o.optInt("miles"); val mo = o.optInt("months")
        if (!okId(car) || !okId(key) || !isCustom(key) || n == null || !okMiles(mi) || !okMonths(mo) || (mi == 0 && mo == 0)) null else CustomJob(car, key, n, mi, mo)
    }.distinctBy { it.car to it.key }

    /** Phone to tablet: add this job for this vehicle. */
    fun addMsg(id: String, car: String, name: String, miles: Int, months: Int): String =
        JSONObject().put("t", "job").put("id", id).put("car", car).put("name", name).put("miles", miles).put("months", months).toString()
    class Add(val id: String, val car: String, val name: String, val miles: Int, val months: Int)
    fun readAdd(o: JSONObject): Add? {
        if (o.optString("t") != "job") return null
        val id = o.optString("id"); val car = o.optString("car"); val n = name(o.optString("name")); val mi = o.optInt("miles", -1); val mo = o.optInt("months", -1)
        return if (!LinkRules.validId(id) || !okId(car) || problem(n, mi, mo, 0) != null) null else Add(id, car, n!!, mi, mo)
    }
    /** Phone to tablet: take this job of the owner's off this vehicle's list. */
    fun delMsg(id: String, car: String, key: String): String = JSONObject().put("t", "jobdel").put("id", id).put("car", car).put("key", key).toString()
    class Del(val id: String, val car: String, val key: String)
    fun readDel(o: JSONObject): Del? {
        if (o.optString("t") != "jobdel") return null
        val id = o.optString("id"); val car = o.optString("car"); val key = o.optString("key")
        return if (!LinkRules.validId(id) || !okId(car) || !okId(key) || !isCustom(key)) null else Del(id, car, key)
    }
}
