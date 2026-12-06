package com.cardash.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/*
 * The maintainer's report: everything the tablet has kept about one vehicle, as a single page that opens in any
 * browser and prints. It only lays out what is already stored; it decides nothing. No positions, no vehicle number.
 * Nothing here uses Android, so the page can be built and checked on a computer.
 */
object Report {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun day(t: Long) = SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(t))
    private fun stamp(t: Long) = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(t))
    private val LEVEL = listOf("Keep an eye on it", "Have it checked this week", "Deal with it before driving far")
    private val TONE = listOf("note", "warn", "bad")

    fun fileName(now: Long = Clock.wall()) = "${Cars.current.id}-report-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now))}.html"

    /** The line a figure draws across the drives, oldest on the left. */
    private fun spark(vals: List<Float?>): String {
        val pts = vals.withIndex().filter { it.value != null }
        if (pts.size < 2) return ""
        val lo = pts.minOf { it.value!! }; val hi = pts.maxOf { it.value!! }
        val span = (hi - lo).takeIf { it > 0f } ?: 1f
        val w = 220f; val h = 36f
        val path = pts.joinToString(" ") { String.format(Locale.US, "%.1f,%.1f", it.index * w / (vals.size - 1).coerceAtLeast(1), h - 3 - (it.value!! - lo) / span * (h - 6)) }
        return "<svg viewBox=\"0 0 $w $h\" width=\"220\" height=\"36\" role=\"img\"><polyline points=\"$path\" fill=\"none\" stroke=\"#1d4ed8\" stroke-width=\"1.6\"/></svg>"
    }

    fun html(now: Long = Clock.wall()): String {
        val car = Cars.current
        val trips = Health.shown()
        val finds = Health.findings(trips)
        val warned = Health.shownWarned().sortedByDescending { it.last }
        val events = Health.shownEvents().sortedByDescending { it.at }
        val fills = Health.shownFills().sortedByDescending { it.at }
        val log = Health.shownLog().sortedByDescending { it.at }
        val (recN, recBytes) = DriveLog.stored(car.id)
        val km = Health.km()
        val dist = if (Prefs.imperial) String.format(Locale.US, "%,.0f mi", km * 0.621371) else String.format(Locale.US, "%,.0f km", km)
        val b = StringBuilder()
        fun h2(t: String, sub: String = "") { b.append("<h2>${esc(t)}</h2>"); if (sub.isNotEmpty()) b.append("<p class=\"sub\">${esc(sub)}</p>") }
        fun table(head: List<String>, rows: List<List<String>>, empty: String) {
            if (rows.isEmpty()) { b.append("<p class=\"none\">${esc(empty)}</p>"); return }
            b.append("<table><thead><tr>"); head.forEach { b.append("<th>${esc(it)}</th>") }; b.append("</tr></thead><tbody>")
            rows.forEach { r -> b.append("<tr>"); r.forEach { b.append("<td>$it</td>") }; b.append("</tr>") }
            b.append("</tbody></table>")
        }

        b.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        b.append("<title>${esc(car.name)} report, ${day(now)}</title><style>")
        b.append("""
            body{font:15px/1.45 system-ui,Segoe UI,Roboto,sans-serif;color:#111827;max-width:1080px;margin:24px auto;padding:0 18px}
            h1{font-size:26px;margin:0}h2{font-size:18px;margin:30px 0 4px;border-bottom:2px solid #e5e7eb;padding-bottom:4px}
            .sub,.none{color:#6b7280;margin:2px 0 8px}.none{font-style:italic}
            .facts{display:flex;flex-wrap:wrap;gap:8px 28px;margin:10px 0 0}.facts div{white-space:nowrap}.facts b{font-size:19px}
            .wrap{overflow-x:auto}table{border-collapse:collapse;width:100%;font-size:14px}
            th,td{text-align:left;padding:5px 10px 5px 0;border-bottom:1px solid #e5e7eb;vertical-align:top}th{color:#6b7280;font-weight:600;white-space:nowrap}
            td.n{white-space:nowrap;font-variant-numeric:tabular-nums}
            .tag{display:inline-block;padding:1px 8px;border-radius:10px;font-size:12px;font-weight:600;white-space:nowrap}
            .note{background:#dbeafe;color:#1e40af}.warn{background:#fef3c7;color:#92400e}.bad{background:#fee2e2;color:#991b1b}.ok{background:#dcfce7;color:#166534}.off{background:#e5e7eb;color:#374151}
            .card{border-left:4px solid #93c5fd;padding:6px 12px;margin:8px 0;background:#f9fafb}.card.warn{border-color:#f59e0b;background:#fffbeb;color:inherit}.card.bad{border-color:#ef4444;background:#fef2f2;color:inherit}
            .trend{display:flex;align-items:center;gap:14px;border-bottom:1px solid #e5e7eb;padding:4px 0}.trend .name{flex:1;min-width:180px}.trend .val{width:150px;text-align:right;font-variant-numeric:tabular-nums}
            footer{color:#6b7280;font-size:13px;margin:34px 0}
            @media print{body{margin:0;max-width:none}h2{break-after:avoid}tr,.card{break-inside:avoid}}
        """.trimIndent())
        b.append("</style></head><body>")
        b.append("<h1>${esc(car.name)}</h1><p class=\"sub\">Maintainer's report from the tablet, made ${stamp(now)}${if (Prefs.demo) " &middot; DEMO MODE: every figure below is made up" else ""}</p>")
        b.append("<div class=\"facts\"><div><b>${trips.size}</b> drives summarised</div><div><b>$dist</b> counted by the tablet</div><div><b>${Health.hours().roundToInt()}</b> engine hours")
        Health.idleShare()?.let { b.append(" (${(it * 100).roundToInt()}% stopped)") }
        b.append("</div><div><b>$recN</b> drives recorded in full${if (recN > 0) String.format(Locale.US, " (%.1f MB)", recBytes / 1048576.0) else ""}</div></div>")

        h2("What the health check says now", "From the last three drives. Notes marked \"keep an eye on it\" never interrupt the driver.")
        if (finds.isEmpty()) b.append("<p class=\"none\">Nothing to report${if (trips.isEmpty()) ": no drive of five minutes or more has been recorded yet" else ""}.</p>")
        finds.forEach { f -> b.append("<div class=\"card ${if (f.level == 0) "" else TONE[f.level]}\"><span class=\"tag ${TONE[f.level]}\">${LEVEL[f.level]}</span> <b>${esc(f.title)}</b><br>${esc(f.detail)}</div>") }

        h2("Warning history", "Each thing the health check has reported at start-up, kept after it stops. Newest activity first.")
        b.append("<div class=\"wrap\">")
        table(listOf("Warning", "Level", "First", "Last", "Start-ups", "State", "At first", "Latest"), warned.map { w ->
            listOf("<b>${esc(w.title)}</b>", "<span class=\"tag ${TONE[w.level.coerceIn(0, 2)]}\">${LEVEL[w.level.coerceIn(0, 2)]}</span>", day(w.first), day(w.last), w.count.toString(),
                if (w.cleared == 0L) "<span class=\"tag warn\">Still reported</span>" else "<span class=\"tag off\">Stopped ${day(w.cleared)}</span>", esc(w.firstDetail), if (w.detail == w.firstDetail) "same" else esc(w.detail))
        }, "Nothing has been reported yet. Entries appear at the first start-up with the vehicle connected.")
        b.append("</div>")

        h2("Events", "One-off moments, saved with the readings at that moment.")
        b.append("<div class=\"wrap\">")
        table(listOf("When", "Kind", "What", "Readings"), events.map { e ->
            val kind = when (e.kind) { "warn" -> "Warning"; "flare" -> "Shift flare"; "slip" -> "Slip"; "link" -> "Link to a module"; else -> e.kind }
            listOf("<span class=\"n\">${stamp(e.at)}</span>", kind, "<b>${esc(e.title)}</b>", esc(e.detail))
        }, "None.")
        b.append("</div>")

        h2("Trends", "One point per drive, oldest on the left. \"Normal\" is the middle of the earlier drives once there are ${Health.LEARN + 3}.")
        if (trips.isEmpty()) b.append("<p class=\"none\">No drives yet.</p>")
        else Health.metrics.forEach { m ->
            val vals = trips.map(m.get)
            val recent = Health.recent(trips, m.get); val normal = Health.normal(trips, m.get)
            b.append("<div class=\"trend\"><div class=\"name\"><b>${esc(m.name)}</b><br><span class=\"sub\">${esc(m.about)}</span></div>${spark(vals)}")
            b.append("<div class=\"val\"><b>${recent?.let { esc(m.show(it)) } ?: "not seen yet"}</b><br><span class=\"sub\">${normal?.let { "normal " + esc(m.show(it)) } ?: "still learning"}</span></div></div>")
        }

        h2("Drives", "One line per drive of five minutes or more. Typical = the middle value over the drive.")
        b.append("<div class=\"wrap\">")
        fun v(x: Float?, f: String = "%.1f") = x?.let { String.format(Locale.US, f, it) } ?: ""
        table(listOf("Start", "Min", "Volts typical", "Volts highest", "Volts at rest", "Warm ${Fmt.tempUnit}", "Trim B1 %", "Trim B2 %", "Idle rpm", "Warm-up min", "Codes", "Flares", "Slips"),
            trips.sortedByDescending { it.start }.map { t ->
                listOf(stamp(t.start), (t.runS / 60).toString(), v(t.chargeV), v(t.peakV), v(t.restV), t.warmC?.let { Fmt.temp(it) } ?: "", v(t.ltft1, "%+.0f"), v(t.ltft2, "%+.0f"),
                    v(t.idleRpm, "%.0f"), t.warmUpS?.let { v(it / 60f, "%.0f") } ?: "", t.codes.toString(), t.flares.toString(), t.slips.toString()).map { "<span class=\"n\">$it</span>" }
            }, "No drives yet.")
        b.append("</div>")

        h2("Service", "Counted from what was logged on the tablet. The intervals are general ones, not this vehicle's maintenance schedule.")
        table(listOf("Job", "State", "Detail"), Health.serviceFor(Cars.current.id).map { item ->
            val st = Health.serviceState(item)
            val tag = when { st.used == null -> "<span class=\"tag off\">Not logged</span>"; st.used >= 1.1f -> "<span class=\"tag bad\">Overdue</span>"; st.used >= 0.9f -> "<span class=\"tag warn\">Due soon</span>"; else -> "<span class=\"tag ok\">${(st.used * 100).roundToInt()}% used</span>" }
            listOf("<b>${esc(item.name)}</b>", tag, esc(st.text))
        }, "")

        h2("Service and repair log")
        table(listOf("Date", "Job"), log.map { e ->
            val name = Health.serviceFor(e.car).firstOrNull { it.key == e.key }?.name ?: Health.REPAIRS.firstOrNull { it.first == e.key }?.second?.let { "Repair: $it" } ?: e.key
            listOf("<span class=\"n\">${day(e.at)}</span>", esc(name) + if (e.partial) " <span class=\"sub\">(entered later; distance counted only since)</span>" else "")
        }, "Nothing logged yet.")
        log.filter { it.key.startsWith("fix-") }.forEach { e ->
            b.append("<div class=\"card\"><b>${esc(Health.REPAIRS.firstOrNull { it.first == e.key }?.second ?: "Repair")}, ${day(e.at)}</b>: before and after<br>${Health.verdict(e, trips).joinToString("<br>") { esc(it) }}</div>")
        }

        h2("Fuel", "A fill-up is noticed when the gauge reads clearly higher at the next start.")
        table(listOf("Date", "Gauge", "Added", "Economy since the fill before"), fills.map { f ->
            val eco = f.kmPerL?.let { if (Prefs.imperial) String.format(Locale.US, "%.1f mpg", it * 2.352f) else String.format(Locale.US, "%.1f L/100 km", 100f / it) } ?: ""
            listOf(day(f.at), "${f.fromPct.roundToInt()}% &rarr; ${f.toPct.roundToInt()}%", String.format(Locale.US, "about %.0f gal", f.gal), eco).map { "<span class=\"n\">$it</span>" }
        }, "No fill-ups noticed yet.")

        b.append("<footer>An early warning from what the vehicle's computers report, not a diagnosis. Most limits are general workshop figures not yet proven for this vehicle; the check list (docs/CHECKS.md) says which. A warning light or gauge in the vehicle always comes first.</footer>")
        b.append("</body></html>")
        return b.toString()
    }
}
