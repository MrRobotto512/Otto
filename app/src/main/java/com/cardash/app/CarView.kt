package com.cardash.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** The sections of the Vehicle page, in the order they sit on the rail. Each thing the page shows lives in one of them. */
enum class VehicleTab(val title: String) {
    OVERVIEW("Overview"), ENGINE("Engine"), DRIVETRAIN("Drivetrain"), PERFORMANCE("Performance"), FAULTS("Faults"), HISTORY("History")
}

/** Something that wants looking at: how serious (1 worth a look, 2 act on it), what it is, and the section that explains it. */
/** [watch]: the lowest kind of start-up finding, "keep an eye on it", drawn in blue rather than amber. */
class Attention(val level: Int, val text: String, val tab: VehicleTab, val watch: Boolean = false)

object VehicleRules {
    /** Where a line of the health check is explained. */
    fun checkTab(name: String) = when (name) {
        "Engine computer" -> VehicleTab.FAULTS
        "Cooling", "Oil", "Intake" -> VehicleTab.ENGINE
        else -> VehicleTab.OVERVIEW
    }

    /** The section a module's readings belong to, by the name the pack gives the module. Anything not engine or driveline is body and chassis, on the Overview. */
    fun readingsTab(module: String): VehicleTab = module.lowercase(Locale.US).let { m ->
        when {
            "engine" in m -> VehicleTab.ENGINE
            listOf("transmission", "transfer", "differential", "4wd", "awd").any { it in m } -> VehicleTab.DRIVETRAIN
            else -> VehicleTab.OVERVIEW
        }
    }

    fun readingsTitle(tab: VehicleTab?) = when (tab) {
        VehicleTab.ENGINE -> "Engine readings"; VehicleTab.DRIVETRAIN -> "Drivetrain readings"; VehicleTab.OVERVIEW -> "Body and chassis readings"; else -> "All readings"
    }

    /** Most serious first, each thing once, in the order found otherwise. Anything below "worth a look" is left out. */
    fun order(items: List<Attention>): List<Attention> =
        items.filter { it.level >= 1 }.distinctBy { it.text }.sortedByDescending { if (it.watch) 0 else it.level.coerceAtMost(2) }

    /** How many things each section has waiting, for the rail. The Overview carries no count: it is where they are listed. */
    fun counts(items: List<Attention>): Map<VehicleTab, Int> =
        order(items).filter { it.tab != VehicleTab.OVERVIEW }.groupingBy { it.tab }.eachCount()

    /** The worst level waiting in each section, for the colour of its count: 2 serious, 1 have it checked, 0 when all are "keep an eye on it". */
    fun worst(items: List<Attention>): Map<VehicleTab, Int> =
        order(items).groupBy { it.tab }.mapValues { e -> e.value.maxOf { if (it.watch) 0 else it.level.coerceAtMost(2) } }

    /** The header's one word about what the vehicle is doing; nothing when neither the vehicle nor GPS says (docs/CHECKS.md 5j). */
    fun state(kmh: Float?, live: Boolean, rpm: Float?): String? = when {
        (kmh ?: 0f) > 2f -> "Driving"
        live && rpm != null -> if (rpm > 400f) "Engine running" else "Engine off"
        kmh != null -> "Stopped"
        else -> null
    }

    /** Trip time and average mean something only once the trip has moved. */
    fun tripMoved(km: Double) = km >= 0.05

    /** The warning limit printed on an Engine tile: only limits a live check in CHECKS.md section 1 really uses. */
    fun tileLimit(key: String): String? = when (key) {
        "coolant" -> "warns at ${Fmt.temp(110f)}${Fmt.tempUnit}"
        "volt" -> "warns under 12.5 V"
        else -> null
    }

    /** The one way every section says there is no link to the vehicle. */
    const val OFFLINE = "Not connected to the vehicle"

    /** One figure the last recorded drive kept, shown while nothing is connected. A null value is drawn as a dash. */
    class Kept(val label: String, val value: String?, val unit: String)

    private fun volts(x: Float?) = x?.let { String.format(Locale.US, "%.1f", it) }
    private fun keptBattery(t: TripRec) = Kept("Battery, key on", volts(t.restV), "V")
    private fun keptCharging(t: TripRec) = Kept("Charging", volts(t.chargeV), "V")
    private fun keptCoolant(t: TripRec) = Kept("Coolant, warm", t.warmC?.let { Fmt.temp(it) }, Fmt.tempUnit)
    private fun keptIdle(t: TripRec) = Kept("Warm idle", t.idleRpm?.let { "${it.roundToInt()}" }, "rpm")
    private fun keptTrim(t: TripRec, bank: Int) = Kept("Long trim, bank $bank", (if (bank == 1) t.ltft1 else t.ltft2)?.let { String.format(Locale.US, "%+.0f", it) }, "%")

    /** Key off, Overview: the four figures of that one drive, exactly as recorded (not an average of several). */
    fun keptOverview(t: TripRec) = listOf(keptBattery(t), keptCharging(t), keptCoolant(t), keptIdle(t))
    /** Key off, Engine: the six figures a drive record holds. Speed, load, throttle and air flow are not kept, so not shown. */
    fun keptEngine(t: TripRec) = listOf(keptTrim(t, 1), keptTrim(t, 2), keptIdle(t), keptCoolant(t), keptCharging(t), keptBattery(t))
    fun keptCodes(t: TripRec) = if (t.codes > 0) "Last drive: ${t.codes} code${if (t.codes == 1) "" else "s"} held" else "Last drive: no codes held"
    fun driveDate(ms: Long, time: Boolean = false): String = java.text.SimpleDateFormat(if (time) "MMM d, h:mm a" else "MMM d", Locale.US).format(java.util.Date(ms))

    /** The Engine section's nine tiles, in reading order (docs/CHECKS.md 5j, Look). */
    fun engineTiles(turbo: Boolean) = listOf("rpm", "load", "throttle", "trim1", "trim2", "maf", "coolant", if (turbo) "boost" else "intake", "volt")
}

/** Everything that wants looking at right now, from the checks the app already runs. Nothing here is a new check. */
private fun attention(d: VehicleData, body: BodyData?): List<Attention> {
    val out = ArrayList<Attention>()
    if (Obd.live) checks(d).filter { !it.ok }.forEach {
        out += Attention(if (it.color == Bad) 2 else 1, if (it.name == "Engine computer") it.state.replaceFirstChar { c -> c.uppercase() } else "${it.name}: ${it.state.replaceFirstChar { c -> c.lowercase() }}", VehicleRules.checkTab(it.name))
    }
    MisfireWatch.failing?.let { out += Attention(2, "Misfire test failing", VehicleTab.ENGINE) }
    if (Obd.live && !Trans.direct) Trans.findings().filter { it.level == 1 || it.level == 2 }.forEach { out += Attention(it.level, "${it.label}: ${it.value}", VehicleTab.DRIVETRAIN) }
    Health.findings(Health.shown()).forEach { out += Attention(it.level.coerceAtLeast(1), it.title, VehicleTab.HISTORY, watch = it.level <= 0) }
    if (body?.open?.isNotEmpty() == true) out += Attention(1, body.open.joinToString(", ") + " open", VehicleTab.OVERVIEW)
    return VehicleRules.order(out)
}

/**
 * Vehicle screen: a rail of named sections down the left, and the chosen section beside it. The Overview comes first
 * and leads with whatever needs attention; every other reading has one home, at most two taps away.
 */
@Composable
fun VehicleOverlay(onClose: () -> Unit) {
    val tab = Ui.vehicleTab
    // the parts of the app that ask "is that page open?" are told from the section showing
    androidx.compose.runtime.DisposableEffect(tab) {
        Diag.open = tab == VehicleTab.FAULTS; Health.open = tab == VehicleTab.HISTORY; Trans.open = tab == VehicleTab.DRIVETRAIN
        onDispose { Diag.open = false; Health.open = false; Trans.open = false }
    }
    if (Readings.open) { ReadingsPage(onClose = { Readings.open = false }); return }
    val items = attention(Obd.data, Body.data)
    // buttons and switches inside every section are neutral: colour on this page is kept for warnings (docs/CHECKS.md 5j, Look)
    val scheme = androidx.compose.material3.MaterialTheme.colorScheme.copy(primary = Look.Soft, onPrimary = tc(0xFF0E1114), outline = tc(0xFF3A414B))
    androidx.compose.material3.MaterialTheme(colorScheme = scheme) { androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = tc(0xFF0B0D10), contentColor = Color.White) {
        val pick: (VehicleTab?) -> Unit = { if (it == null) { Ui.vehicleTab = VehicleTab.OVERVIEW; onClose() } else Ui.vehicleTab = it }
        val body: @Composable (Modifier) -> Unit = { bm ->
            val page: @Composable (VehicleTab) -> Unit = { shown ->
                when (shown) {
                    VehicleTab.OVERVIEW -> if (Theme.alt) ThemedOverview(items) else Overview(items)
                    VehicleTab.ENGINE -> if (Theme.alt) ThemedEngine() else EngineSection()
                    VehicleTab.DRIVETRAIN -> TransPage()
                    VehicleTab.PERFORMANCE -> PerformanceSection()
                    VehicleTab.FAULTS -> FaultFinder()
                    VehicleTab.HISTORY -> HealthPage()
                }
            }
            // Animation overload slides the next section in from the side it sits on the rail; otherwise it just changes
            if (Prefs.overload) androidx.compose.animation.AnimatedContent(tab, bm, transitionSpec = {
                val down = targetState.ordinal > initialState.ordinal
                (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(300)) { if (down) it / 4 else -it / 4 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)))
                    .togetherWith(androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(240)) { if (down) -it / 4 else it / 4 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)))
            }, label = "section") { page(it) }
            else Box(bm) { page(tab) }
        }
        // the Green theme names the sections in a row of pills along the top; the others keep the rail down the side
        if (Theme.blocks) Column(Modifier.fillMaxSize()) { PillTabs(tab, items, pick); body(Modifier.weight(1f).fillMaxWidth()) }
        else Row(Modifier.fillMaxSize()) { Rail(tab, items, pick); body(Modifier.weight(1f).fillMaxHeight()) }
    } }
}

/** The sections as a row of pills: the chosen one filled, a count beside a name when something there is waiting, close at the end. */
@Composable
private fun PillTabs(tab: VehicleTab, items: List<Attention>, pick: (VehicleTab?) -> Unit) {
    val counts = VehicleRules.counts(items)
    val worst = VehicleRules.worst(items)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        VehicleTab.values().forEach { t ->
            val on = t == tab
            val n = counts[t] ?: 0
            val shape = RoundedCornerShape(50)
            Row(
                Modifier.height(44.dp).clip(shape).then(if (on) Modifier.background(Theme.Green) else Modifier.vborder(shape)).clickable { pick(t) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(t.title, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = Theme.Text, maxLines = 1)
                if (n > 0) Box(Modifier.padding(start = 8.dp).size(22.dp).clip(CircleShape).background(when (worst[t]) { 2 -> Bad; 0 -> Dim; else -> Warn }), contentAlignment = Alignment.Center) {
                    Text("$n", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        RoundIcon(Icons.Filled.Close, "Close", 48) { pick(null) }
    }
}

/** The section rail: close at the top, then the six sections by name, each with a count when something there is waiting. */
@Composable
private fun Rail(tab: VehicleTab, items: List<Attention>, pick: (VehicleTab?) -> Unit) {
    val counts = VehicleRules.counts(items)
    val worst = VehicleRules.worst(items)
    Column(
        Modifier.width(112.dp).fillMaxHeight().background(tc(0xFF12161A)).padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RoundIcon(Icons.Filled.Close, "Close", 48) { pick(null) }
        VehicleTab.values().forEach { t ->
            val on = t == tab
            val n = counts[t] ?: 0
            Box(
                Modifier.weight(1f).fillMaxWidth().clip(Look.Shape).background(if (on) Look.Chosen else Color.Transparent).clickable { pick(t) },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        when (t) {
                            VehicleTab.OVERVIEW -> Icons.Filled.Dashboard; VehicleTab.ENGINE -> EngineIcon; VehicleTab.DRIVETRAIN -> Icons.Filled.SwapVert
                            VehicleTab.PERFORMANCE -> Icons.Filled.Speed; VehicleTab.FAULTS -> Icons.Filled.Warning; VehicleTab.HISTORY -> Icons.Filled.History
                        },
                        null, Modifier.size(26.dp), tint = if (on) Color.White else tc(0xFFAEB6C2),
                    )
                    Text(t.title, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) Color.White else tc(0xFFAEB6C2), maxLines = 1)
                }
                if (n > 0) Box(
                    Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 10.dp).size(22.dp).clip(CircleShape).background(when (worst[t]) { 2 -> Bad; 0 -> Dim; else -> Warn }),
                    contentAlignment = Alignment.Center,
                ) { Text("$n", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Black) }
            }
        }
    }
}

/** The heading a section made here carries, matching the pages that were built before the rail. */
@Composable
private fun SectionHead(title: String, sub: String) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(sub, fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** What needs attention, most serious first. A line that has a section of its own goes there when tapped. */
@Composable
private fun AttentionBar(items: List<Attention>) {
    val live = Obd.live
    Row(Modifier.fillMaxWidth().height(62.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (items.isEmpty()) Row(
            Modifier.weight(1f).fillMaxHeight().vpanel().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (live) Icons.Filled.CheckCircle else Icons.Filled.LinkOff, null, Modifier.size(24.dp), tint = if (live) Good else tc(0xFF4A515C))
            Spacer(Modifier.width(12.dp))
            Text(
                if (live) "Nothing needs attention" else "Not connected to the vehicle, so nothing is being checked right now",
                fontSize = 17.sp, fontWeight = FontWeight.Medium, color = if (live) Color.White else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        items.take(2).forEach { a ->
            val c = if (a.watch) Dim else if (a.level >= 2) Bad else Warn
            val goes = a.tab != VehicleTab.OVERVIEW
            Row(
                Modifier.weight(1f).fillMaxHeight().vpanel(if (a.watch) Look.Edge else c.copy(alpha = 0.6f)).clickable(enabled = goes) { Ui.vehicleTab = a.tab }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (a.watch) Icons.Filled.Visibility else Icons.Filled.Warning, null, Modifier.size(22.dp), tint = c)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (goes || a.watch) Text(listOfNotNull(if (a.watch) "Keep an eye on it" else null, if (goes) a.tab.title else null).joinToString("  ·  "), fontSize = 12.sp, color = Dim, maxLines = 1)
                }
                if (goes) Icon(Icons.Filled.ChevronRight, null, tint = Dim)
            }
        }
        if (items.size > 2) Text("+${items.size - 2} more", fontSize = 14.sp, color = Dim, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

@Composable
private fun Overview(items: List<Attention>) {
    val d = Obd.data
    val car = Cars.current
    val live = Obd.live
    val (kmh, _) = currentSpeed()
    val state = VehicleRules.state(kmh, live, d.rpm)
    val range = Cars.rangeKm()
    val fault = d.milOn || d.dtcCount > 0
    val body = Body.data
    // key off: the last recorded drive stands in for the live tiles
    val last = if (live) null else Health.shown().lastOrNull()

    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(car.name.substringAfter(' '), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val line = state ?: last?.let { "Not connected  ·  last drive ${VehicleRules.driveDate(it.start, time = true)}" }
                    if (line != null) Text(line, fontSize = 15.sp, color = Dim, modifier = Modifier.padding(start = 12.dp, bottom = 3.dp), maxLines = 1)
                }
            }
            ObdChip()
        }
        AttentionBar(items)
        Row(Modifier.weight(1f).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // ---- the vehicle in its frame, with what its body and engine computer report as captions
            Column(Modifier.weight(0.45f).fillMaxHeight().vpanel().padding(horizontal = 12.dp, vertical = 10.dp)) {
                TruckDrawing(car, body, Modifier.weight(1f).fillMaxWidth())
                Text(
                    if (body != null) listOfNotNull(
                        when { body.open.isNotEmpty() -> body.open.joinToString(", ") + " open"; !body.frontDoorsKnown -> null; body.learned.keys.any { it in Can.OPENABLE } -> "Doors closed"; else -> "Front doors closed" },
                        if (body.lit.isNotEmpty()) body.lit.joinToString(", ") + " on" else null,
                        when { body.leftTurn && body.rightTurn -> "Hazards on"; body.leftTurn -> "Left signal"; body.rightTurn -> "Right signal"; body.signalsKnown -> "Signals off"; else -> null },
                    ).joinToString("  ·  ").ifEmpty { "Nothing open or lit that this vehicle's pack reads" }
                    else if (Body.readable(car)) "Doors and lights: not read yet" else "Doors and lights: not mapped for this vehicle yet",
                    fontSize = 15.sp, color = if (body?.open?.isNotEmpty() == true) Warn else if (body != null) Look.Soft else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // the engine computer's own code count, and only while it is being read
                Text(
                    if (!live) last?.let { VehicleRules.keptCodes(it) } ?: "Codes: not read yet" else if (fault) "${d.dtcCount.coerceAtLeast(1)} code${if (d.dtcCount > 1) "s" else ""} stored" else "No codes stored",
                    fontSize = 12.sp, color = if (live && fault) Warn else Dim, maxLines = 1,
                )
            }
            // ---- readings: every tile is a value from the vehicle right now, or a dash
            Column(Modifier.weight(0.55f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val toEngine = { Ui.vehicleTab = VehicleTab.ENGINE }
                val half = Modifier.weight(1f).fillMaxHeight()
                if (last != null) KeptGrid(VehicleRules.keptOverview(last), 2, last.start, Modifier.weight(1f).fillMaxWidth())
                else Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val fuel = d.fuelPct.takeIf { live }
                    VTile(
                        "Fuel", fuel?.let { "${it.roundToInt()}" },
                        "%" + (range?.takeIf { fuel != null }?.let { "  ·  " + Fmt.tripDist(it).substringBefore('.') + " " + Fmt.tripDist(it).substringAfter(' ') } ?: ""),
                        half, tone = checkTone(d, "Fuel"), share = fuel?.div(100f),
                    )
                    VTile("Battery", d.battV.takeIf { live }?.let { String.format(Locale.US, "%.1f", it) }, "V", half, tone = checkTone(d, "Charging", "Battery"), series = Obd.hist["volt"], onClick = toEngine)
                }
                if (last == null) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VTile("Coolant", d.coolantC.takeIf { live }?.let { Fmt.temp(it) }, Fmt.tempUnit, half, tone = checkTone(d, "Cooling"), series = Obd.hist["coolant"], onClick = toEngine)
                    VTile("Engine speed", d.rpm.takeIf { live }?.let { String.format(Locale.US, "%,d", it.roundToInt()) }, "rpm", half, series = Obd.hist["rpm"], onClick = toEngine)
                }
                TripPanel(Modifier.fillMaxWidth().height(104.dp))
                SectionReadings(car, VehicleTab.OVERVIEW)
            }
        }
    }
}

/** The way to the values this section's modules can report, beyond the ones it already shows. */
@Composable
private fun ColumnScope.SectionReadings(car: Car, tab: VehicleTab) {
    val (n, mods) = Readings.count(Readings.jobs(Packs.forCar(car), tab))
    if (n > 0) VLink(
        VehicleRules.readingsTitle(tab), "$n value${if (n == 1) "" else "s"}" + (if (mods > 1) " from $mods modules" else ""),
        Modifier.fillMaxWidth().height(52.dp),
    ) { Readings.only = tab; Readings.open = true }
}

/** Engine: the engine itself with its cylinders on the left; beside it its readings over the last minute, or its misfire history. */
@Composable
private fun EngineSection() {
    val car = Cars.current
    val art = EngineRules.art(car)
    var misfires by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val last = if (Obd.live) null else Health.shown().lastOrNull()
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SectionHead("Engine", if (Obd.live) "${car.name}  ·  misfire counts are the engine computer's own, read every half minute" else "${car.name}  ·  ${VehicleRules.OFFLINE.replaceFirstChar { it.lowercase() }}")
            }
            VSwitch(listOf("Now", "Misfires"), if (misfires) 1 else 0) { misfires = it == 1 }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (art != null) Box(Modifier.weight(0.45f).fillMaxHeight().vpanel().padding(10.dp)) { EngineView(car, art, Modifier.fillMaxSize()) }
            Column(Modifier.weight(0.55f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (misfires) Box(Modifier.weight(1f).fillMaxWidth()) { MisfireWatchView() }
                else {
                    if (last != null) KeptGrid(VehicleRules.keptEngine(last), 3, last.start, Modifier.weight(1f).fillMaxWidth(), note = "Speed, load, throttle and air flow appear once connected")
                    else LiveGrid(Modifier.weight(1f).fillMaxWidth())
                    SectionReadings(car, VehicleTab.ENGINE)
                }
            }
        }
    }
}

/** Performance: the figures and timed runs on the left, the torque and power curve on the right. */
@Composable
private fun PerformanceSection() {
    val car = Cars.current
    val has = PerfRules.torqueJob(Packs.forCar(car)) != null
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
        SectionHead("Performance", if (has) "${car.name}  ·  torque as the transmission computer reports it, read only while this is open" else car.name)
        if (has) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            PerfView(Modifier.weight(1f).fillMaxHeight())
            DynoView(Modifier.weight(1f).fillMaxHeight())
        } else Text(
            "This vehicle's pack has no confirmed torque reading yet, so there is nothing exact to show here.",
            fontSize = 16.sp, color = Dim, modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun Glance(icon: ImageVector, label: String, color: Color?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, Modifier.size(30.dp), tint = color ?: tc(0xFF4A515C))
        Text(label, fontSize = 12.sp, color = if (color == null) tc(0xFF4A515C) else Dim)
    }
}

@Composable
private fun ColumnScope.StatusRow(icon: ImageVector, title: String, sub: String, muted: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tc(0xFF14181E))
            .clickable(enabled = onClick != null) { onClick?.invoke() }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(28.dp), tint = if (muted) tc(0xFF4A515C) else tc(0xFFD5DAE1))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 19.sp, fontWeight = FontWeight.Medium, color = if (muted) Dim else Color.White)
            }
            Text(sub, fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onClick != null) Icon(Icons.Filled.ChevronRight, null, tint = Dim)
    }
}

/** Rendered views of the truck. Tap, or swipe sideways, to walk around it. */
@Composable
private fun CarViews(car: Car, modifier: Modifier) {
    var index by androidx.compose.runtime.saveable.rememberSaveable(car.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    val n = car.views.size
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        var drag = 0f
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(car.views[index % n]), car.name,
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                .clickable(interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { index = (index + 1) % n }
                .pointerInput(n) {
                    detectHorizontalDragGestures(onDragStart = { drag = 0f }, onDragEnd = {
                        if (drag < -60f) index = (index + 1) % n else if (drag > 60f) index = (index - 1 + n) % n
                    }) { _, dx -> drag += dx }
                },
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
        Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(n) { i -> Box(Modifier.size(if (i == index % n) 9.dp else 7.dp).clip(CircleShape).background(if (i == index % n) Color.White else tc(0xFF3A4150))) }
        }
    }
}

// ---------------------------------------------------------------- the Green and Olive themes' own Overview and Engine

/**
 * Overview as the themes' mockups lay it out: what needs attention and each system's check on the left, the vehicle
 * and six readings on the right. Every line is one of the checks the app already runs; nothing here is a new check.
 */
@Composable
private fun ThemedOverview(items: List<Attention>) {
    val d = Obd.data
    val car = Cars.current
    val live = Obd.live
    val (kmh, _) = currentSpeed()
    val state = VehicleRules.state(kmh, live, d.rpm)
    val range = Cars.rangeKm()
    val fault = d.milOn || d.dtcCount > 0
    val body = Body.data
    val last = if (live) null else Health.shown().lastOrNull()
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Text(car.name.substringAfter(' '), fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = state ?: last?.let { "Not connected  ·  last drive ${VehicleRules.driveDate(it.start, time = true)}" }
                if (line != null) Text(line, fontSize = 15.sp, color = Dim, modifier = Modifier.padding(start = 12.dp, bottom = 3.dp), maxLines = 1)
            }
            ObdChip()
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // ---- what needs attention first, then each system
            Column(Modifier.weight(0.5f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val top = items.firstOrNull()
                val c = when { top == null -> if (live) Good else Dim; top.watch -> Dim; top.level >= 2 -> Bad; else -> Warn }
                val goes = top != null && top.tab != VehicleTab.OVERVIEW
                Row(
                    Modifier.fillMaxWidth().height(86.dp).vpanel(if (top != null && !top.watch) c.copy(alpha = 0.6f) else Look.Edge).clickable(enabled = goes) { top?.let { Ui.vehicleTab = it.tab } }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(when { top == null -> if (live) Icons.Filled.CheckCircle else Icons.Filled.LinkOff; top.watch -> Icons.Filled.Visibility; else -> Icons.Filled.Warning }, null, Modifier.size(28.dp), tint = c)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when { top == null -> if (live) "Checked just now" else "Not connected to the vehicle"; top.watch -> "Keep an eye on it"; top.level >= 2 -> "Needs attention now"; else -> "Needs attention" } + if (goes) "  ·  ${top!!.tab.title}" else "",
                            fontSize = 13.sp, color = Dim, maxLines = 1,
                        )
                        Text(top?.text ?: if (live) "Nothing needs attention" else "Nothing is being checked right now", fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (goes) Icon(Icons.Filled.ChevronRight, null, tint = Dim)
                }
                if (live) {
                    checks(d).chunked(2).forEach { pair ->
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { k ->
                                val tab = VehicleRules.checkTab(k.name)
                                Column(
                                    Modifier.weight(1f).fillMaxHeight().vpanel(if (k.ok) Look.Edge else k.color.copy(alpha = 0.6f)).clickable(enabled = tab != VehicleTab.OVERVIEW) { Ui.vehicleTab = tab }.padding(horizontal = 14.dp),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(k.name, fontSize = 13.sp, color = Dim, maxLines = 1)
                                    Text(k.state, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (k.ok) Color.White else k.color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text("An early warning from the checks list, not a diagnosis.", fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    // key off: the other things waiting, then what the last recorded drive kept
                    items.drop(1).take(2).forEach { a ->
                        val ac = if (a.watch) Dim else if (a.level >= 2) Bad else Warn
                        val to = a.tab != VehicleTab.OVERVIEW
                        Row(Modifier.fillMaxWidth().height(56.dp).vpanel(if (a.watch) Look.Edge else ac.copy(alpha = 0.6f)).clickable(enabled = to) { Ui.vehicleTab = a.tab }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (a.watch) Icons.Filled.Visibility else Icons.Filled.Warning, null, Modifier.size(22.dp), tint = ac)
                            Spacer(Modifier.width(12.dp))
                            Text(a.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (a.watch) Text("Keep an eye on it", fontSize = 12.sp, color = Dim, maxLines = 1)
                            if (to) Icon(Icons.Filled.ChevronRight, null, tint = Dim)
                        }
                    }
                    if (last != null) KeptGrid(VehicleRules.keptOverview(last), 4, last.start, Modifier.weight(1f).fillMaxWidth()) else Spacer(Modifier.weight(1f))
                }
                TripPanel(Modifier.fillMaxWidth().height(150.dp), compact = true)
            }
            // ---- the vehicle, then six readings
            Column(Modifier.weight(0.5f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).fillMaxWidth().vpanel().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    TruckDrawing(car, body, Modifier.weight(1f).fillMaxWidth())
                    Text(
                        if (body != null) listOfNotNull(
                            when { body.open.isNotEmpty() -> body.open.joinToString(", ") + " open"; !body.frontDoorsKnown -> null; body.learned.keys.any { it in Can.OPENABLE } -> "Doors closed"; else -> "Front doors closed" },
                            if (body.lit.isNotEmpty()) body.lit.joinToString(", ") + " on" else null,
                            when { body.leftTurn && body.rightTurn -> "Hazards on"; body.leftTurn -> "Left signal"; body.rightTurn -> "Right signal"; body.signalsKnown -> "Signals off"; else -> null },
                        ).joinToString("  ·  ").ifEmpty { "Nothing open or lit that this vehicle's pack reads" }
                        else if (Body.readable(car)) "Doors and lights: not read yet" else "Doors and lights: not mapped for this vehicle yet",
                        fontSize = 15.sp, color = if (body?.open?.isNotEmpty() == true) Warn else if (body != null) Look.Soft else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (!live) last?.let { VehicleRules.keptCodes(it) } ?: "Codes: not read yet" else if (fault) "${d.dtcCount.coerceAtLeast(1)} code${if (d.dtcCount > 1) "s" else ""} stored" else "No codes stored",
                        fontSize = 12.sp, color = if (live && fault) Warn else Dim, maxLines = 1,
                    )
                }
                if (live) {
                    val toEngine = { Ui.vehicleTab = VehicleTab.ENGINE }
                    val cell = Modifier.weight(1f).fillMaxHeight()
                    Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VBig("Speed", kmh?.let { Fmt.speed(it).toString() }, Fmt.speedUnit, cell)
                        VBig("Engine speed", d.rpm?.let { String.format(Locale.US, "%,d", it.roundToInt()) }, "rpm", cell, onClick = toEngine)
                        VBig("Load", d.loadPct?.let { "${it.roundToInt()}" }, "%", cell, onClick = toEngine)
                    }
                    Row(Modifier.fillMaxWidth().height(84.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VBig("Coolant", d.coolantC?.let { Fmt.temp(it) }, Fmt.tempUnit, cell, tone = checkTone(d, "Cooling"), note = VehicleRules.tileLimit("coolant"), onClick = toEngine)
                        VBig("Battery", d.battV?.let { String.format(Locale.US, "%.1f", it) }, "V", cell, tone = checkTone(d, "Charging", "Battery"), note = VehicleRules.tileLimit("volt"), onClick = toEngine)
                        VBig("Fuel", d.fuelPct?.let { "${it.roundToInt()}" }, "%", cell, tone = checkTone(d, "Fuel"), note = range?.takeIf { d.fuelPct != null }?.let { "about " + Fmt.tripDist(it).substringBefore('.') + " " + Fmt.tripDist(it).substringAfter(' ') })
                    }
                }
                SectionReadings(car, VehicleTab.OVERVIEW)
            }
        }
    }
}

/** Engine as the themes' mockups lay it out: the engine and its misfire counts on the left; six readings and the fuel trims on the right. */
@Composable
private fun ThemedEngine() {
    val car = Cars.current
    val art = EngineRules.art(car)
    val d = Obd.data
    var misfires by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val last = if (Obd.live) null else Health.shown().lastOrNull()
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                SectionHead("Engine", if (Obd.live) "${car.name}  ·  misfire counts are the engine computer's own, read every half minute" else "${car.name}  ·  ${VehicleRules.OFFLINE.replaceFirstChar { it.lowercase() }}")
            }
            VSwitch(listOf("Now", "Misfires"), if (misfires) 1 else 0) { misfires = it == 1 }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (art != null) Column(Modifier.weight(0.45f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth().vpanel().padding(10.dp)) { EngineView(car, art, Modifier.fillMaxSize(), trims = false) }
                MisfireCounts(car, art)
            }
            Column(Modifier.weight(0.55f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (misfires) Box(Modifier.weight(1f).fillMaxWidth()) { MisfireWatchView() }
                else if (last != null) {
                    KeptGrid(VehicleRules.keptEngine(last), 3, last.start, Modifier.weight(1f).fillMaxWidth(), note = "Speed, load, throttle and air flow appear once connected")
                    SectionReadings(car, VehicleTab.ENGINE)
                } else {
                    val live = Obd.live
                    val cell = Modifier.weight(1f).fillMaxHeight()
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VBig("Engine speed", d.rpm.takeIf { live }?.let { String.format(Locale.US, "%,d", it.roundToInt()) }, "rpm", cell)
                        VBig("Load", d.loadPct.takeIf { live }?.let { "${it.roundToInt()}" }, "%", cell)
                        VBig("Throttle", d.throttlePct.takeIf { live }?.let { "${it.roundToInt()}" }, "%", cell)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VBig("Air flow", d.mafGs.takeIf { live }?.let { String.format(Locale.US, "%.1f", it) }, "g/s", cell, note = " ") // an empty note line keeps it level with the two tiles beside it
                        VBig("Coolant", d.coolantC.takeIf { live }?.let { Fmt.temp(it) }, Fmt.tempUnit, cell, tone = checkTone(d, "Cooling"), note = VehicleRules.tileLimit("coolant"))
                        VBig("Battery", d.battV.takeIf { live }?.let { String.format(Locale.US, "%.1f", it) }, "V", cell, tone = checkTone(d, "Charging", "Battery"), note = VehicleRules.tileLimit("volt"))
                    }
                    Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        TrimTable(d.stft1.takeIf { live }, d.ltft1.takeIf { live }, d.stft2.takeIf { live }, d.ltft2.takeIf { live }, total = true)
                        Text("A total within 8% either way is normal. Past 15% a lean or rich code is close.  ·  Bank 1 is the ${car.bank1Side}.", fontSize = 12.sp, lineHeight = 16.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                    SectionReadings(car, VehicleTab.ENGINE)
                }
            }
        }
    }
}
