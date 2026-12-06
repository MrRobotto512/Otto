package com.cardash.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Fuel estimates: what a trip will use and cost, and what to do when the tank is low. The rules are written out in
 * docs/CHECKS.md section 1a. Everything here is an estimate and is worded as one. Station prices are not known, so
 * stations are only ever ranked by distance.
 */
object Fuel {
    const val LOW_PCT = 12f
    const val HOLD_S = 20
    const val LOW = "Low fuel"
    const val SHORT = "Not enough fuel for this route"

    /** The economy used for estimates, in mpg, and whether it is this trip's own average rather than the usual figure. */
    fun mpg(tripKm: Double, tripFuelL: Double, usual: Float): Pair<Double, Boolean> {
        val trip = if (tripKm > 8 && tripFuelL > 0.3) (tripKm * 0.621371) / (tripFuelL / 3.78541) else null
        return (trip ?: usual.toDouble()).coerceIn(5.0, 40.0) to (trip != null)
    }

    fun gallons(distM: Double, mpg: Double) = distM / 1609.344 / mpg

    /** Null when no price has been set: no price, no cost. */
    fun cost(distM: Double, mpg: Double, price: Float): Double? = if (price > 0f) gallons(distM, mpg) * price else null

    fun money(v: Double): String = if (v < 20) String.format(Locale.US, "$%.2f", v) else "$" + v.roundToInt()

    /** Which warning the readings call for, or null. A low gauge comes before the route. */
    fun low(fuelPct: Float?, rangeKm: Double?, remainingKm: Double): String? = when {
        fuelPct != null && fuelPct < LOW_PCT -> LOW
        rangeKm != null && remainingKm > 1.0 && rangeKm < remainingKm * 1.1 -> SHORT
        else -> null
    }

    /** A gas price out of what was said: "gas is 2.89", "set the gas price to $3", "gas is 289". Null when there is none or it is not believable. */
    fun saidPrice(text: String): Float? {
        val m = Regex("""(?:gas|fuel|premium|regular|unleaded)(?: price)?(?: is(?: at)?| costs| to)\s*\$?\s*(\d+(?:\.\d{1,3})?)""").find(text.lowercase()) ?: return null
        var v = m.groupValues[1].toFloatOrNull() ?: return null
        if (v >= 100f && !m.groupValues[1].contains('.')) v /= 100f // "289" for 2.89
        return v.takeIf { it in 0.5f..15f }
    }

    /** Whether what was said is about premium. */
    fun saidPremium(text: String) = text.lowercase().contains("premium")

    // ---- with the live readings ----

    /** The price of the grade the selected vehicle takes; 0 when that one has not been set. */
    fun price(): Float = if (premiumNow()) Prefs.gasPremium else Prefs.gasPrice
    fun grade() = if (premiumNow()) "premium" else "regular"

    /** The grade in the selected vehicle's tank: its profile's, unless the driver has said it is running the other one. */
    fun premiumNow() = premiumFor(Cars.current.premium, Cars.current.id in Prefs.otherGrade)
    fun premiumFor(takesPremium: Boolean, other: Boolean) = takesPremium != other

    fun setGrade(premium: Boolean) {
        val id = Cars.current.id
        Prefs.otherGrade = if (premium == Cars.current.premium) Prefs.otherGrade - id else Prefs.otherGrade + id
        Prefs.save()
    }

    fun mpgNow() = mpg(Obd.tripKm, Obd.tripFuelL, Cars.current.mpg)

    /** Cost of the rest of the route under way, or null with no route or no price. */
    fun routeCost(): Double? = if (Nav.route == null || (!Cars.current.confirmed && !Prefs.demo)) null else cost(Nav.remainingM, mpgNow().first, price())

    private fun basis(): String {
        val (m, own) = mpgNow()
        return if (own) String.format(Locale.US, "this trip's average of %.1f mpg", m) else "the ${Cars.current.name}'s usual ${m.roundToInt()} mpg"
    }

    /** Fuel and cost for a distance, written out with what it rests on. */
    fun costText(distM: Double, tollM: Double?): String {
        val m = mpgNow().first
        val gal = String.format(Locale.US, "%.1f gallons", gallons(distM, m))
        val toll = if ((tollM ?: 0.0) > 50) " The route uses a toll road; what the toll costs is not known and is not included." else ""
        val c = cost(distM, m, price())
            ?: return "FUEL NEEDED (estimate) = about $gal, using ${basis()}. No price is set for ${grade()} gas, which this vehicle is set to be running, so there is no cost figure; the driver can say \"${grade()} gas is 2.89\" or set it in Settings, Map.$toll"
        return "FUEL COST (estimate) = about ${money(c)}: $gal of ${grade()} at ${money(price().toDouble())} a gallon, using ${basis()}.$toll"
    }

    /** The nearest gas stations with their straight-line distance in metres, closest first. Empty with no fix or no connection. */
    suspend fun stations(): List<Pair<Place, Double>> {
        val l = Gps.loc ?: return emptyList()
        return withContext(Dispatchers.IO) {
            val all = runCatching { Nav.searchNear("gas station", l) }.getOrDefault(emptyList())
                .map { it to haversine(l.latitude, l.longitude, it.lat, it.lon) }.filter { it.second < 50_000 }.sortedBy { it.second }
            val kept = ArrayList<Pair<Place, Double>>()
            for (x in all) if (kept.none { haversine(it.first.lat, it.first.lon, x.first.lat, x.first.lon) < 120 }) kept += x
            kept.take(3)
        }
    }

    /** Watches the gauge and the route; gives each warning once per key-on, with the nearest stations when they can be found. */
    suspend fun watch() {
        var secs = 0
        var was: String? = null
        while (true) {
            delay(1000)
            val why = if (Obd.live) low(Obd.data.fuelPct, Cars.rangeKm(), Nav.remainingM / 1000) else null
            if (why == null || why != was) { secs = 0; was = why; continue }
            if (++secs < HOLD_S || Health.wasTold(why)) continue
            val range = Cars.rangeKm()
            val near = stations()
            val rangeTxt = range?.let { "About ${Fmt.dist(it * 1000)} of range (estimate). " } ?: ""
            val head = if (why == SHORT) "${rangeTxt}That is less than the ${Fmt.dist(Nav.remainingM)} left on this route. " else rangeTxt
            val list = if (near.isEmpty()) "No stations could be looked up just now."
            else "Nearest: " + near.joinToString(" · ") { "${it.first.name} ${Fmt.dist(it.second)}" } + ". Say \"take me to gas\". Prices are not known."
            val spoken = (if (why == SHORT) "The fuel may not cover this route." else "Fuel is low.") +
                (range?.let { " About ${Fmt.spokenDist(it * 1000)} of range." } ?: "") +
                (near.firstOrNull()?.let { " The nearest station is ${it.first.name}, ${Fmt.spokenDist(it.second)} away. Say take me to gas to go there." } ?: "")
            Health.raise(HealthNote(1, why, head + list), spoken)
        }
    }
}
