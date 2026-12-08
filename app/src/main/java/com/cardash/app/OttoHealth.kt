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
