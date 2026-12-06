package com.cardash.link

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/*
 * The health report: what Otto knows about one vehicle, laid out to print or hand to someone. It is built only from
 * the summary the tablet sent and the phone's own record of drives. A reading Otto does not have is printed as
 * "not read", never left out silently and never filled in, and every reading carries the date it was taken.
 * What goes on the page is decided here, so it is tested on the computer; the phone only draws it.
 */

/** One piece of the page. kind: 0 title, 1 section heading, 2 label and value, 3 plain text, 4 strong text, 5 small print. */
class ReportBlock(val kind: Int, val text: String, val value: String = "")

object Report {
    const val TITLE = 0; const val HEAD = 1; const val PAIR = 2; const val TEXT = 3; const val STRONG = 4; const val SMALL = 5
    private const val DAY = 86_400_000L

    fun fileName(s: Snap, now: Long, zone: TimeZone): String =
        "otto-health-" + s.car.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-').take(40) + "-" + fmt("yyyy-MM-dd", zone).format(Date(now)) + ".pdf"

    private fun fmt(p: String, zone: TimeZone) = SimpleDateFormat(p, Locale.US).apply { timeZone = zone }

    /** [asOf] is when the phone received the summary; [now] is when the report is made. */
    fun build(s: Snap, h: History, asOf: Long, now: Long, zone: TimeZone): List<ReportBlock> {
        val day = fmt("d MMM yyyy", zone); val dayTime = fmt("d MMM yyyy, h:mm a", zone)
        fun on(at: Long) = if (at > 0) " (read ${day.format(Date(at))})" else ""
        val out = ArrayList<ReportBlock>()
        fun head(t: String) { out += ReportBlock(HEAD, t) }
        fun pair(l: String, v: String) { out += ReportBlock(PAIR, l, v) }
        fun text(t: String) { out += ReportBlock(TEXT, t) }

        out += ReportBlock(TITLE, "Vehicle health report", s.car)
        out += ReportBlock(SMALL, "Made ${dayTime.format(Date(now))} from what Otto, the in-vehicle display, last told this phone on ${dayTime.format(Date(asOf))}. Readings come from the vehicle's own computers through the diagnostic port.")

        head("At a glance")
        out += ReportBlock(STRONG, SnapRules.headline(s))
        pair("Fuel level", s.fuelPct?.let { "${it.toInt()}%" + on(s.fuelAt) } ?: "not read")
        pair("Battery, engine off", s.restV?.let { String.format(Locale.US, "%.1f V", it) + on(s.restAt) } ?: "not read")
        pair("Codes on the last drive", s.codes?.let { (if (it == 0) "none" else "$it stored") + on(s.codesAt) } ?: "not read")
        pair("Distance Otto has counted", SnapRules.dist(s.km, s.imperial))
        pair("Engine hours Otto has counted", String.format(Locale.US, "%.1f", s.engineH))
        out += ReportBlock(SMALL, "The distance and hours are what Otto has counted since it was fitted, not the odometer.")

        head("What Otto's health check noticed")
        if (s.notes.isEmpty()) text(if (s.codes == null && s.drives.isEmpty()) "Otto has not yet driven with this vehicle, so there is nothing to go on." else "Nothing flagged on the recent drives. This covers what Otto watches (charging, fuel mixture, warm-up, misfires, transmission behaviour); it is not an inspection.")
        s.notes.sortedByDescending { it.level }.forEach { n ->
            out += ReportBlock(STRONG, listOf("Keep an eye on: ", "Have it checked: ", "Deal with it: ")[n.level.coerceIn(0, 2)] + n.title)
            if (n.detail.isNotEmpty()) text(n.detail)
        }

        head("Trouble codes")
        out += ReportBlock(STRONG, SnapRules.codesLine(s))
        if (s.faultsAt > 0) {
            text("Full scan on ${dayTime.format(Date(s.faultsAt))}. Check-engine light was ${if (s.milOn) "commanded on" else "off"} at the time.")
            SnapRules.codesChanged(s)?.let { text(it) }
            s.faults.forEach { c ->
                pair(c.code, listOf(c.meaning, listOf(c.module, c.state.lowercase()).filter { it.isNotEmpty() }.joinToString(", ")).filter { it.isNotEmpty() }.joinToString(" · "))
                if (c.causes.isNotEmpty()) out += ReportBlock(SMALL, "Usual causes: " + c.causes.joinToString("; ") { it.what } + ".")
            }
        } else text("No full scan has been run, so codes held by modules other than the engine computer are not known.")

        head("Routine service")
        val tracked = SnapRules.tracked(s)
        if (s.service.isEmpty()) text("No service list was sent.")
        tracked.forEach { pair(it.name, it.text + if ((it.used ?: 0f) >= 1f) "  (due)" else "") }
        val untracked = s.service.filter { it.used == null }
        if (untracked.isNotEmpty()) out += ReportBlock(SMALL, "Never logged with Otto, so not tracked: " + untracked.joinToString(", ") { it.name } + ".")
        if (s.log.isNotEmpty()) {
            head("Work logged as done")
            s.log.sortedByDescending { it.at }.take(20).forEach { pair(day.format(Date(it.at)), it.name) }
            out += ReportBlock(SMALL, "Entered by the owner. Otto does not verify that work was carried out.")
        }

        head("Driving, last 30 days")
        val m = SnapRules.total(h.drives, now - 30 * DAY, now + 1)
        if (m.drives == 0) text("No drives recorded in the last 30 days.")
        else {
            pair("Drives", "${m.drives}")
            pair("Distance", SnapRules.dist(m.km, s.imperial))
            pair("Engine on", SnapRules.duration(m.runS) + ", " + SnapRules.duration(m.idleS) + " of it standing still")
            pair("Fuel economy (estimate)", SnapRules.economy(m.km, m.fuelL, s.imperial) ?: "too little driving to say")
            SnapRules.cost(m.fuelL, s.price)?.let { c -> pair("Fuel cost (estimate)", SnapRules.money(c) + (SnapRules.perDist(m.km, m.fuelL, s.price, s.imperial)?.let { ", $it" } ?: "") + " at ${SnapRules.money(s.price!!.toDouble())} a gallon") }
        }
        h.drives.firstOrNull()?.let { out += ReportBlock(SMALL, "This phone's record of drives starts ${day.format(Date(it.start))}: ${h.drives.size} drives, ${SnapRules.dist(h.drives.sumOf { d -> d.km }, s.imperial)} in all.") }
        if (h.fills.isNotEmpty()) {
            head("Recent fill-ups")
            h.fills.takeLast(6).reversed().forEach { f ->
                pair(day.format(Date(f.at)), String.format(Locale.US, "about %.0f gal, tank to %.0f%%", f.gal, f.toPct) + (f.kmPerL?.let { k -> if (s.imperial) String.format(Locale.US, ", %.1f mpg since the fill before", k * 2.35215f) else String.format(Locale.US, ", %.1f L/100 km since the fill before", 100f / k) } ?: ""))
            }
        }

        out += ReportBlock(SMALL, "About this report. Fuel use is estimated from air flow and fill-ups are read from the gauge, so both are approximate. Costs use the gas price set in Otto now. Anything marked \"not read\" was not available to Otto; it does not mean it is fine. This is a record of what the vehicle's computers reported, not a mechanical inspection.")
        return out
    }
}
