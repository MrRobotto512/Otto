package com.cardash.app

import java.util.Locale

/** Something the owner told Otto about the vehicle: the log key it belongs under, the part or remark, and a cylinder when one was named. */
class Told(val key: String, val part: String, val cylinder: Int?)

/**
 * How Otto understands what the owner says about the vehicle (docs/CHECKS.md 5k). These are the rules only: no
 * readings, no saved state, so they can be checked on the computer.
 */
object ToldRules {
    /** A remark or something noticed, as opposed to work done. */
    const val SAID = "said"
    /** The words the online brain may pass, and the log key each stands for. */
    val KINDS = linkedMapOf(
        "ignition" to "fix-spark", "charging" to "fix-charge", "cooling" to "fix-cool", "fuel_or_air" to "fix-fuel", "other_repair" to "fix-other",
        "oil_change" to "oil", "tire_rotation" to "rotate", "air_filter" to "air", "brake_fluid" to "brake", "differential_fluid" to "diff",
        "transmission_fluid" to "atf", "coolant_change" to "coolant", "noticed" to SAID,
    )
    fun key(kind: String): String = KINDS[kind.trim().lowercase(Locale.US)] ?: SAID
    fun isWork(key: String) = key != SAID

    private class Part(val words: Regex, val key: String, val name: String)
    // the more particular phrase first: "coolant hose" is a cooling repair, "coolant" alone a fluid change
    private val PARTS = listOf(
        Part(Regex("\\b(ignition coil|coil pack|coil)s?\\b"), "fix-spark", "ignition coil"),
        Part(Regex("\\b(spark plugs|plugs)\\b"), "fix-spark", "spark plugs"),
        Part(Regex("\\b(spark plug|plug)\\b"), "fix-spark", "spark plug"),
        Part(Regex("\\balternator\\b"), "fix-charge", "alternator"),
        Part(Regex("\\bbattery\\b"), "fix-charge", "battery"),
        Part(Regex("\\b(serpentine|drive) belt\\b"), "fix-charge", "drive belt"),
        Part(Regex("\\bthermostat\\b"), "fix-cool", "thermostat"),
        Part(Regex("\\bwater pump\\b"), "fix-cool", "water pump"),
        Part(Regex("\\b(radiator|coolant) hose\\b"), "fix-cool", "coolant hose"),
        Part(Regex("\\bradiator\\b"), "fix-cool", "radiator"),
        Part(Regex("\\bfuel filter\\b"), "fix-fuel", "fuel filter"),
        Part(Regex("\\bfuel pump\\b"), "fix-fuel", "fuel pump"),
        Part(Regex("\\b(fuel )?injectors?\\b"), "fix-fuel", "fuel injector"),
        Part(Regex("\\b(mass air ?flow|maf|air ?flow) sensor\\b|\\bmaf\\b"), "fix-fuel", "air flow sensor"),
        Part(Regex("\\b(oxygen|o2) sensor\\b"), "fix-fuel", "oxygen sensor"),
        Part(Regex("\\bthrottle body\\b"), "fix-fuel", "throttle body"),
        Part(Regex("\\bpcv valve\\b"), "fix-fuel", "PCV valve"),
        Part(Regex("\\bvacuum (hose|leak|line)\\b"), "fix-fuel", "vacuum leak"),
        Part(Regex("\\bair filter\\b"), "air", "engine air filter"),
        Part(Regex("\\bbrake fluid\\b"), "brake", "brake fluid"),
        Part(Regex("\\b(transmission|trans) fluid\\b"), "atf", "transmission fluid"),
        Part(Regex("\\b(differential|diff) fluid\\b"), "diff", "differential fluid"),
        Part(Regex("\\brotat(ed|ion)\\b.*\\btires\\b|\\btires?\\b.*\\brotat(ed|ion)\\b"), "rotate", "tire rotation"),
        Part(Regex("\\bcoolant\\b"), "coolant", "engine coolant"),
        Part(Regex("\\boil\\b"), "oil", "engine oil and filter"),
    )
    private val DONE = Regex("\\b(changed|replaced|swapped|installed|fixed|rotated|flushed|cleaned|put (in|on)|(got|have|has|put in|put on) (a |an |the |some |my )?(new|oil change)|did (a|an|the|my))\\b")
    private val ASKING = Regex("\\b(should|when do|when should|do i need|need to|needs?( a| an| to)|how (do|often|much|long|many)|going to|gonna|will|can you|could you|what|is it time|due|remind)\\b")
    private val NUMBERS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight")
    private val CYL = Regex("\\b(?:cylinder|cyl|number|no\\.?)\\s*#?\\s*(\\d{1,2}|${NUMBERS.joinToString("|")})\\b|#\\s*(\\d{1,2})\\b|\\b(\\d)\\s+(?:coil|plug|injector)\\b|\\b(?:coil|plug|injector)\\s+(\\d)\\b")

    /** The cylinder a sentence names, 1 to 12; null when it names none. */
    fun cylinder(text: String): Int? {
        val m = CYL.find(text.lowercase(Locale.US)) ?: return null
        val g = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return null
        val n = g.toIntOrNull() ?: (NUMBERS.indexOf(g) + 1)
        return n.takeIf { it in 1..12 }
    }

    /**
     * Work the owner says was done, for the built-in brain, which has only these rules to go on: a statement that
     * something was changed, naming a part or service it knows. A question, or a part it does not know, is null.
     */
    fun parse(text: String): Told? {
        val t = text.lowercase(Locale.US)
        if (!DONE.containsMatchIn(t) || ASKING.containsMatchIn(t)) return null
        val p = PARTS.firstOrNull { it.words.containsMatchIn(t) } ?: return null
        return Told(p.key, p.name, if (p.key.startsWith("fix-")) cylinder(t) else null)
    }

    /** How the entry reads in the log: "Ignition coil, cylinder 7". */
    fun note(part: String, cylinder: Int?): String =
        part.trim().take(80).replaceFirstChar { it.uppercase() } + (cylinder?.let { ", cylinder $it" } ?: "")
    private val NOTED = Regex("cylinder (\\d{1,2})$")
    fun cylinderOf(note: String): Int? = NOTED.find(note)?.groupValues?.get(1)?.toIntOrNull()
    fun partOf(note: String): String = note.substringBefore(", cylinder").replaceFirstChar { it.lowercase() }

    /** One cylinder's count on up to three drives that ended before [at], and on every drive since; oldest first. */
    fun counts(cyl: Int, at: Long, drives: List<MisfireDrive>): Pair<List<Int>, List<Int>> {
        val d = drives.sortedBy { it.start }
        return d.filter { it.start < at }.mapNotNull { it.counts[cyl] }.takeLast(3) to d.filter { it.start >= at }.mapNotNull { it.counts[cyl] }
    }

    /** What the engine computer counted on that cylinder before and since. A statement about the result only after three drives. */
    fun misfireLines(cyl: Int, before: List<Int>, since: List<Int>): List<String> {
        fun drives(n: Int) = if (n == 1) "the drive" else "the $n drives"
        val out = ArrayList<String>()
        out += if (before.isEmpty()) "There are no misfire records for cylinder $cyl from before this, so how it was doing is not known."
        else "Cylinder $cyl misfires counted by the engine computer on ${drives(before.size)} before: ${before.joinToString(", ")}."
        if (since.isEmpty()) out += "No drive has been recorded since."
        else {
            out += "On ${drives(since.size)} since: ${since.joinToString(", ")}."
            if (since.size >= 3) out += if (since.takeLast(3).all { it == 0 }) "None counted on cylinder $cyl since the repair." else "Misfires are still counted on cylinder $cyl since the repair."
        }
        return out
    }

    /** "1 of 3 drives" while a repair is being followed; null once three are in. */
    fun progress(since: Int): String? = if (since >= 3) null else "$since of 3 drives since"
}

/**
 * What Otto knows about the vehicle's health, put together for his brain, and what the owner tells him about it.
 * Otto is the one watching the vehicle, so a repair or a remark is health information: it is kept, set against
 * what the records show, and used the next time a warning touches the same part. Everything here is read from what
 * the app already records; nothing is sent to the vehicle.
 */
object OttoHealth {
    private fun day(ms: Long) = VehicleRules.driveDate(ms)
    private fun car() = if (Prefs.demo) "demo" else Cars.current.id
    private fun misfires() = MisfireWatch.drives.filter { it.car == car() }
    private fun jobName(key: String): String = Health.serviceFor(Cars.current.id).firstOrNull { it.key == key }?.name
        ?: Health.REPAIRS.firstOrNull { it.first == key }?.second?.let { "$it repair" } ?: "Owner's remark"

    /** The newest repair that names a cylinder, if it is recent enough to still matter to a misfire warning. */
    private fun cylinderRepair(): LogEntry? =
        Health.shownLog().lastOrNull { it.key == "fix-spark" || it.key == "fix-fuel" }?.takeIf { ToldRules.cylinderOf(it.note) != null && Clock.wall() - it.at < 60 * 86_400_000L }

    /** For a repair that names a cylinder: what was counted on it before and since. Empty for anything else. */
    fun followLines(e: LogEntry): List<String> {
        val cyl = ToldRules.cylinderOf(e.note) ?: return emptyList()
        val (b, s) = ToldRules.counts(cyl, e.at, MisfireWatch.drives.filter { it.car == e.car })
        return ToldRules.misfireLines(cyl, b, s)
    }

    /** "Following the cylinder 7 ignition coil: 1 of 3 drives since"; null when nothing is being followed. */
    fun following(): String? {
        val e = cylinderRepair() ?: return null
        val cyl = ToldRules.cylinderOf(e.note)!!
        val since = ToldRules.counts(cyl, e.at, misfires()).second.size
        return ToldRules.progress(since)?.let { "Following the cylinder $cyl ${ToldRules.partOf(e.note)}: $it" }
    }

    /** Added to a misfire warning when a cylinder was worked on lately, so the warning is read in that light. */
    fun misfireContext(worst: Int?, now: Map<Int, Int>): String {
        val e = cylinderRepair() ?: return ""
        val cyl = ToldRules.cylinderOf(e.note)!!
        val what = "${ToldRules.partOf(e.note)} was logged as changed on ${day(e.at)}"
        return if (worst == cyl) " This is the cylinder whose $what." else now[cyl]?.let { " Cylinder $cyl, whose $what, has $it this drive." } ?: ""
    }

    private fun figures(vararg names: String): String {
        val trips = Health.shown()
        return Health.metrics.filter { it.name in names }.mapNotNull { m -> Health.recent(trips, m.get)?.let { "${m.name.lowercase(Locale.US)} ${m.show(it)}" } }
            .takeIf { it.isNotEmpty() }?.let { "On recent drives: ${it.joinToString(", ")}." } ?: ""
    }
    private fun findings(vararg words: String): String =
        Health.findings(Health.shown()).filter { n -> words.isEmpty() || words.any { n.title.contains(it, ignoreCase = true) } }
            .takeIf { it.isNotEmpty() }?.let { "Open in the records: " + it.joinToString("; ") { n -> n.title } + "." } ?: ""

    /** What the records hold that bears on a job, in sentences fit to say. */
    private fun bearing(key: String, cyl: Int?, at: Long): String {
        val scan = Diag.scan
        return when (key) {
            "fix-spark", "fix-fuel" -> {
                val out = ArrayList<String>()
                if (cyl != null) {
                    val (b, s) = ToldRules.counts(cyl, at, misfires())
                    out += ToldRules.misfireLines(cyl, b, s).take(if (s.isEmpty()) 1 else 2)
                    val code = "P03" + String.format(Locale.US, "%02d", cyl)
                    if (key == "fix-spark" && scan?.faults?.any { it.code == code } == true) out += "The last scan holds $code, the misfire code for that cylinder. It stays stored until it is cleared from the vehicle screen when parked."
                    out += "I will follow cylinder $cyl on the next three drives."
                } else {
                    val last = misfires().lastOrNull { it.start < at }
                    val w = last?.let { WatchRules.worst(it.counts) }
                    if (w != null) out += "On the last drive recorded, cylinder $w had the most misfires counted: ${last.counts[w]}."
                }
                if (key == "fix-fuel") out += figures("Fuel trim, bank 1", "Fuel trim, bank 2")
                MisfireWatch.failing?.let { out += "The engine computer's misfire test was failing at the last reading." }
                out.filter { it.isNotBlank() }.joinToString(" ")
            }
            "fix-charge" -> listOf(figures("Charging voltage", "Charging peak", "Battery, key on"), findings("harg", "atter")).filter { it.isNotBlank() }.joinToString(" ")
            "fix-cool" -> listOf(figures("Coolant, warm", "Warm-up time"), findings("hot", "warm")).filter { it.isNotBlank() }.joinToString(" ")
            "fix-other", ToldRules.SAID -> findings().ifBlank { "Nothing in the records needs attention right now." }
            else -> "Its interval starts again from today."
        }
    }

    /**
     * The owner said something was done to the vehicle, or noticed about it. Work is logged where the History page
     * keeps repairs and services; a remark is kept with it. The answer is what the records show that bears on it.
     */
    fun told(kind: String, part: String, cylinder: Int?, words: String): String {
        val key = ToldRules.key(kind)
        val cyl = cylinder?.takeIf { it in 1..12 && key.startsWith("fix-") }
        val what = part.ifBlank { words }.ifBlank { return "Say what was done or what you noticed." }
        val note = ToldRules.note(what, cyl)
        val now = Clock.wall()
        // a part is not changed while driving: work told during a drive was done before that drive began
        val began = listOfNotNull(Health.driveStart(), MisfireWatch.current(car(), now)?.start).minOrNull()
        val at = if (ToldRules.isWork(key) && began != null) began - 60_000L else now
        val name = Obd.vehicleName ?: Cars.current.name
        val again = Health.shownLog().lastOrNull { it.key == key && it.note.equals(note, ignoreCase = true) && now - it.at < 43_200_000L }
        if (again == null) Health.logDone(key, at, note = note)
        val head = when {
            again != null -> "That is already in the log for the $name."
            ToldRules.isWork(key) -> "Logged for the $name: ${note.replaceFirstChar { it.lowercase() }}."
            else -> "Noted for the $name: $what."
        }
        return listOf(head, bearing(key, cyl, at)).filter { it.isNotBlank() }.joinToString(" ") +
            " (For the assistant: relate this to the rest of the record where it bears on it, and say what you will watch. The record: ${record().replace('(', ',').replace(')', ',')}"  + ")"
    }

    /** Everything the records hold about this vehicle's health, for the brain to reason over. Figures only as recorded. */
    fun record(): String {
        val d = Obd.data
        val out = ArrayList<String>()
        val name = Obd.vehicleName ?: Cars.current.name
        out += "$name. " + if (Obd.live) "Connected now." else "Not connected now, so nothing below is live."
        if (Obd.status == ObdStatus.DEMO || Prefs.demo) out += "Demo mode: these are simulated values."
        if (Obd.live) {
            val bad = checks(d).filter { !it.ok }
            out += "Live checks: " + if (bad.isEmpty()) "all normal." else bad.joinToString("; ") { "${it.name}: ${it.state}" } + "."
            out += "Check-engine light ${if (d.milOn) "on" else "off"}, ${d.dtcCount} stored code(s) reported."
        }
        Diag.scan?.let { s ->
            out += "Last full scan ${day(s.at)}: " + if (s.faults.isEmpty()) "no codes." else s.faults.joinToString("; ") { "${it.code} ${it.state.lowercase(Locale.US)} in ${it.module}: ${dtcMeaning(it.code)}" } + "."
        }
        Diag.repairStatus()?.let { out += "Repair watch after clearing codes: ${it.first}. ${it.second}" }
        val notes = Health.findings(Health.shown())
        out += "Findings from recent drives: " + if (notes.isEmpty()) "none." else notes.joinToString(" | ") { "${it.title}: ${it.detail.take(220)}" }
        val trips = Health.shown()
        Health.metrics.mapNotNull { m -> Health.recent(trips, m.get)?.let { "${m.name} ${m.show(it)}" } }.takeIf { it.isNotEmpty() }?.let { out += "Typical on recent drives, ${trips.size} recorded: ${it.joinToString(", ")}." }
        val mis = misfires().takeLast(5)
        if (mis.isNotEmpty()) out += "Misfires counted by the engine computer per drive, oldest first: " + mis.joinToString("; ") { m ->
            day(m.start) + " " + (m.counts.filterValues { it > 0 }.toSortedMap().map { "cylinder ${it.key} ${it.value}" }.joinToString(", ").ifEmpty { "none" })
        } + "."
        MisfireWatch.failing?.let { out += "The engine computer's ${it.name.lowercase(Locale.US)} test is failing: ${it.valueText} against its limit of ${it.limitText}." }
        if (Obd.live && !Trans.direct) Trans.findings().filter { it.level == 1 || it.level == 2 }.takeIf { it.isNotEmpty() }?.let { f -> out += "Transmission: " + f.joinToString("; ") { "${it.label} ${it.value}" } + "." }
        val log = Health.shownLog().takeLast(8)
        out += "Work and remarks the owner has told you, oldest first: " + if (log.isEmpty()) "none." else log.joinToString(" | ") { e ->
            "${day(e.at)} ${jobName(e.key)}${if (e.note.isNotBlank()) ", ${e.note}" else ""}" + followLines(e).takeIf { it.isNotEmpty() }?.let { " [${it.joinToString(" ")}]" }.orEmpty()
        }
        following()?.let { out += "$it." }
        return out.joinToString(" ")
    }
}

/**
 * Otto's way into everything the tablet keeps about the vehicle (docs/CHECKS.md 5l). Two open questions rather than
 * one per thing he might be asked: any recorded reading over any span, and any of the logs over any span.
 */
object OttoRecords {
    val LOGS = listOf("warnings", "drive_summaries", "misfires", "fill_ups", "work_log", "codes")
    private fun car() = if (Prefs.demo) "demo" else Cars.current.id
    private fun name() = Obd.vehicleName ?: Cars.current.name
    private val stamp get() = java.text.SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)
    private fun at(ms: Long) = stamp.format(java.util.Date(ms))

    /** When recording began and how many drives are held, so an empty answer says what there is instead. */
    private fun held(): String {
        val fs = DriveLog.files(car(), 0L)
        if (fs.isEmpty()) return "No drive has been recorded for the ${name()} yet."
        val first = Regex("-(\\d{8})-\\d{6}\\.csv$").find(fs.first().name)?.groupValues?.get(1)?.let { "${it.substring(0, 4)}-${it.substring(4, 6)}-${it.substring(6, 8)}" } ?: "the first one"
        return "Recordings for the ${name()} hold ${fs.size} drive${if (fs.size == 1) "" else "s"}, the earliest from $first. Drives under two minutes are not kept."
    }

    suspend fun recordings(readings: String, from: String, to: String, only: String, split: String): String {
        val asked = readings.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val cols = asked.mapNotNull { Records.col(it) }
        val unknown = asked.filter { Records.col(it) == null }
        val known = "Readings recorded each second: " + Records.COLS.joinToString(", ") { "${it.key} (${it.about})" } + "."
        if (unknown.isNotEmpty()) return "Not among the recorded readings: ${unknown.joinToString(", ")}. $known Anything else is not recorded."
        val now = Clock.wall()
        val (a, b) = Records.span(from, to, now) ?: return "That span was not understood. Use today, yesterday, a weekday, a number of days ago such as 7 days ago, or a date such as 2026-12-06, for both from and to."
        if (b - a > 92 * 86_400_000L) return "Ask for 92 days or less at a time."
        val o = only.trim().lowercase(Locale.US).takeIf { it in Records.ONLY } ?: "any"
        val s = split.trim().lowercase(Locale.US).takeIf { it in Records.SPLITS } ?: "none"
        val groups = LinkedHashMap<String, Records.Group>()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // a file is touched until its drive ends, so one that was last written before the span began holds nothing in it
            DriveLog.files(car(), a - 60_000L).forEach { f -> runCatching { f.useLines { Records.scan(it, cols, a, b, o, s, java.util.TimeZone.getDefault(), groups) } } }
        }
        val span = "from ${at(a)} to ${at(minOf(b, now))}"
        if (groups.isEmpty()) return "Nothing was recorded for the ${name()} $span. ${held()}"
        return "Recorded for the ${name()} $span${if (Prefs.demo) " (demo mode: made-up drives)" else ""}: " + Records.text(groups.values, cols, o, Prefs.imperial)
    }

    fun logs(kind: String, from: String, to: String): String {
        val k = kind.trim().lowercase(Locale.US)
        if (k !in LOGS) return "The logs kept are: ${LOGS.joinToString(", ")}."
        val now = Clock.wall()
        val (a, b) = Records.span(if (from.isBlank()) "60 days ago" else from, to, now) ?: return "That span was not understood. Use today, yesterday, a weekday, a number of days ago, or a date such as 2026-12-06."
        fun inSpan(t: Long) = t in a until b
        val rows: List<String> = when (k) {
            "warnings" -> Health.shownEvents().filter { inSpan(it.at) }.map { "${at(it.at)} ${it.kind}: ${it.title}. ${it.detail.take(200)}" } +
                Health.shownWarned().filter { it.last >= a && it.first < b }.map { "Start-up finding \"${it.title}\": first ${at(it.first)}, last ${at(it.last)}, on ${it.count} start-ups, ${if (it.cleared > 0) "stopped ${at(it.cleared)}" else "still reported"}. ${it.detail.take(200)}" }
            "drive_summaries" -> Health.shown().filter { inSpan(it.start) }.map { t ->
                "${at(t.start)}, ${t.runS / 60} min: " + (Health.metrics.mapNotNull { m -> m.get(t)?.let { "${m.name} ${m.show(it)}" } } + "codes ${t.codes}" + "flares ${t.flares}" + "slips ${t.slips}").joinToString(", ")
            }
            "misfires" -> MisfireWatch.drives.filter { it.car == car() && inSpan(it.start) }.map { m ->
                "${at(m.start)}: " + m.counts.toSortedMap().map { "cylinder ${it.key} ${it.value}" }.joinToString(", ").ifEmpty { "no counters reported" }
            }
            "fill_ups" -> Health.shownFills().filter { inSpan(it.at) }.map { "${at(it.at)}: ${String.format(Locale.US, "%.1f", it.gal)} gallons, tank from ${it.fromPct.toInt()}% to ${it.toPct.toInt()}%" + (it.kmPerL?.let { e -> String.format(Locale.US, ", %.1f mpg since the fill before", e * 2.35215f) } ?: "") }
            "work_log" -> Health.shownLog().filter { inSpan(it.at) }.map { e -> "${at(e.at)}: ${Health.serviceFor(Cars.current.id).firstOrNull { it.key == e.key }?.name ?: Health.REPAIRS.firstOrNull { it.first == e.key }?.second ?: "Owner's remark"}${if (e.note.isNotBlank()) ", ${e.note}" else ""}" }
            else -> Diag.scan?.takeIf { inSpan(it.at) }?.let { s -> listOf("Full scan ${at(s.at)}, check-engine light ${if (s.milOn) "on" else "off"}: " + if (s.faults.isEmpty()) "no codes" else s.faults.joinToString("; ") { "${it.code} ${it.state.lowercase(Locale.US)} in ${it.module}: ${dtcMeaning(it.code)}" }) }.orEmpty()
        }
        val span = "from ${at(a)} to ${at(minOf(b, now))}"
        return if (rows.isEmpty()) "Nothing in the $k log for the ${name()} $span." else "$k for the ${name()} $span, ${rows.size} entr${if (rows.size == 1) "y" else "ies"}: " + rows.takeLast(40).joinToString(" | ")
    }
}
