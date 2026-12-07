package com.cardash.app

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Row0: Color get() = tc(0x12FFFFFF)
private fun clock(t: Long) = SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(t))
private fun levelColor(l: Int) = when (l) { 0 -> Good; 1 -> Warn; 2 -> Bad; else -> tc(0xFFD5DAE1) }
private fun stateColor(s: String) = when (s) { "Stored", "Current", "Permanent" -> Warn; "Pending" -> Look.Soft; else -> Dim }
private fun pct(v: Float?) = v?.let { String.format(Locale.US, "%+.1f%%", it) } ?: "—"
private fun volts(v: Float?) = v?.let { String.format(Locale.US, "%.2f V", it) } ?: "—"

/**
 * Fault finder: every code from every module that answers, the evidence behind each one
 * (freeze frame, live fuel control, readiness), a guided live-data test where one exists,
 * ranked causes, and a watch that confirms the repair after the codes are cleared.
 */
@Composable
fun FaultFinder(onClose: (() -> Unit)? = null) {
    val scan = Diag.scan
    var fault by remember { mutableStateOf<Fault?>(null) }
    var snap by remember { mutableStateOf<Snapshot?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var m06 by remember { mutableStateOf(false) }
    var tests by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (Diag.scan == null && Obd.live) Diag.startScan() }
    DisposableEffect(Unit) { onDispose { Diag.stopTest() } }
    // keep the selection valid when a new scan arrives
    LaunchedEffect(scan) { if (fault != null && scan?.faults?.contains(fault) != true) fault = null }

    Surface(Modifier.fillMaxSize(), color = tc(0xFF0B0D10), contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onClose != null) RoundIcon(Icons.Filled.ArrowBack, "Back", 48, onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Faults", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            Diag.scanning -> "Scanning: ${Diag.scanStep}"
                            !Obd.live -> "${VehicleRules.OFFLINE}  ·  demo mode in Settings lets you try a scan"
                            scan == null -> "Not scanned yet"
                            else -> "${Obd.vehicleName ?: Cars.current.name}  ·  scanned ${clock(scan.at)}  ·  check-engine light ${if (scan.milOn) "on" else "off"}"
                        },
                        fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (Diag.scanning) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                if (!Theme.alt) Button({ Diag.startScan() }, enabled = Obd.live && !Diag.scanning, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 11.dp)) { Text("Scan all modules", fontSize = 16.sp) }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // ---- what was found
                // in the themes the list stands on the page itself: a switch, three code cards, then the pager and the scan button
                Column(Modifier.weight(if (Theme.alt) 0.33f else 0.37f).fillMaxHeight().then(if (Theme.alt) Modifier else Modifier.vpanel().padding(10.dp))) {
                    val faults = scan?.faults.orEmpty()
                    val home = fault == null && snap == null && !m06 && !tests
                    Row(if (Theme.alt) Modifier.clip(Look.Shape).background(Look.Panel).padding(4.dp) else Modifier, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        MiniTab("Overview", "Live data", home, Modifier.weight(1f)) { fault = null; snap = null; m06 = false; tests = false }
                        val bad = Diag.mode06.count { !it.pass }
                        MiniTab("Monitors", when { Diag.mode06.isEmpty() -> "Self-tests"; bad > 0 -> "$bad failed"; else -> "${Diag.mode06.size} pass" }, m06, Modifier.weight(1f)) { fault = null; snap = null; tests = false; m06 = true }
                        MiniTab("Tests", "Any time", tests, Modifier.weight(1f)) { fault = null; snap = null; m06 = false; tests = true }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Label("Codes (${faults.size})") }
                        if (Diag.snapshots.isNotEmpty()) Text(
                            "Captured events (${Diag.snapshots.size})", fontSize = 13.sp, color = Look.Soft, maxLines = 1,
                            modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(10.dp)).background(if (snap != null) Look.Chosen else Row0)
                                .clickable { snap = Diag.snapshots.first(); fault = null; m06 = false; tests = false }.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    // three codes to a page, each with room for its whole description; nothing here scrolls
                    val per = 3
                    val pages = (faults.size + per - 1) / per
                    val pg = page.coerceIn(0, (pages - 1).coerceAtLeast(0))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (Theme.alt) 8.dp else 5.dp)) {
                        if (faults.isEmpty()) Text(if (scan == null) "Run a scan to list codes from the engine and the other modules." else "No codes in any module that answered.", fontSize = 14.sp, color = Dim, lineHeight = 19.sp)
                        val shown = faults.drop(pg * per).take(per)
                        shown.forEach { f ->
                            Column(
                                Modifier.weight(1f).fillMaxWidth().clip(if (Theme.alt) Look.Shape else RoundedCornerShape(12.dp)).background(if (f == fault) Look.Chosen else if (Theme.alt) Look.Panel else Row0)
                                    .clickable { fault = f; snap = null; m06 = false; tests = false; if (Diag.testFor != f.code) Diag.stopTest() }.padding(horizontal = if (Theme.alt) 14.dp else 10.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(f.code, fontSize = if (Theme.alt) 24.sp else 18.sp, fontWeight = FontWeight.Bold, fontFamily = if (Theme.alt) null else FontFamily.Monospace)
                                    Spacer(Modifier.width(8.dp))
                                    Text(f.state, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = stateColor(f.state), maxLines = 1)
                                    Spacer(Modifier.weight(1f))
                                    Text(f.module, fontSize = 12.sp, color = Dim, maxLines = 1)
                                }
                                Text(faultMeaning(f), fontSize = 13.sp, lineHeight = 17.sp, color = tc(0xFFD5DAE1), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (shown.isNotEmpty()) repeat(per - shown.size) { Spacer(Modifier.weight(1f)) }
                    }
                    if (Theme.alt) Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (pages > 1) PagerBar(pg, pages) { page = it }
                        Spacer(Modifier.weight(1f))
                        OutlinedButton({ Diag.startScan() }, enabled = Obd.live && !Diag.scanning, modifier = Modifier.padding(top = 6.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)) { Text(if (scan == null) "Scan all modules" else "Scan again", fontSize = 13.sp, maxLines = 1, softWrap = false) }
                    } else if (pages > 1) PagerBar(pg, pages) { page = it }
                }
                // ---- evidence
                Box(Modifier.weight(0.63f).fillMaxHeight()) {
                    val f = fault; val s = snap
                    when {
                        f != null -> FaultDetail(f, scan) { confirmClear = true }
                        s != null -> Column {
                            Box(Modifier.weight(1f)) { SnapshotView(s) }
                            val all = Diag.snapshots; val at = all.indexOf(s)
                            if (all.size > 1 && at >= 0) PagerBar(at, all.size) { snap = all[it] }
                        }
                        tests -> TestsView()
                        m06 -> Mode06View(scan != null)
                        else -> Overview(scan)
                    }
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear engine codes?") },
        text = { Text("Do this after the repair. It turns off the check-engine light, erases the freeze frame and resets the readiness monitors. Otto then watches for the code to return and tells you when the monitors have re-run.") },
        confirmButton = {
            TextButton({
                confirmClear = false
                Diag.markCleared(scan?.faults.orEmpty().filter { it.engine }.map { it.code }.distinct())
                Diag.stopTest(); Obd.clearDtcs()
            }) { Text("Clear") }
        },
        dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } },
    )
}

/** Tests that need no fault code, with what each one looks at. */
private val STANDALONE = listOf(
    TestKind.BATTERY to "Rest and cranking voltage", TestKind.ALTERNATOR to "Charging under load",
    TestKind.IDLE to "Idle steadiness, and under A/C load", TestKind.THROTTLE to "Pedal to throttle, engine off", TestKind.MAF to "Air flow against engine size",
    TestKind.FUEL_TRIM to "Mixture at idle and 2,500 rpm", TestKind.WARMUP to "Thermostat", TestKind.READINESS to "Ready for an inspection?", TestKind.NETWORK to "Modules and voltage",
)

/** The tests that can be run at any time: pick one, follow the instruction on screen, read the verdict. */
@Composable
private fun TestsView() {
    var kind by remember { mutableStateOf(TestKind.BATTERY) }
    val key = "TEST:" + kind.name
    val result = Diag.testResult.takeIf { Diag.testFor == key }
    val busy = Diag.testPhase.isNotEmpty()
    val running = busy && Diag.testFor == key
    val d = Obd.data
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(0.4f).fillMaxHeight().vpanel().padding(10.dp)) {
            Text("Tests", fontSize = 12.sp, color = Dim, modifier = Modifier.padding(start = 2.dp, bottom = 6.dp))
            // nine tests on one fixed page: one line each, with what it looks at shown beside the title on the right
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                STANDALONE.forEach { (k, _) ->
                    val icon = when (k) {
                        TestKind.BATTERY -> Icons.Filled.BatteryChargingFull; TestKind.ALTERNATOR -> Icons.Filled.Bolt; TestKind.IDLE -> Icons.Filled.Speed
                        TestKind.THROTTLE -> Icons.Filled.Tune; TestKind.MAF -> Icons.Filled.Air; TestKind.FUEL_TRIM -> Icons.Filled.LocalGasStation
                        TestKind.WARMUP -> Icons.Filled.Thermostat; TestKind.READINESS -> Icons.Filled.FactCheck; else -> Icons.Filled.Hub
                    }
                    Row(
                        Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (k == kind) Look.Chosen else Row0).clickable { if (!busy) kind = k }.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, Modifier.size(19.dp), tint = tc(0xFFD5DAE1))
                        Spacer(Modifier.width(10.dp))
                        Text(if (k == TestKind.READINESS) "Readiness" else k.title.removeSuffix(" test"), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (Diag.testResult != null && Diag.testFor == "TEST:" + k.name) Icon(Icons.Filled.Check, "Run", Modifier.size(16.dp), tint = Dim)
                    }
                }
            }
        }
        Column(Modifier.weight(0.6f).fillMaxHeight().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(kind.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(STANDALONE.first { it.first == kind }.second, fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (running) OutlinedButton({ Diag.stopTest() }, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) { Text("Stop", fontSize = 15.sp) }
                else Button({ Diag.runTest(key, kind) }, enabled = Obd.live && !busy, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) { Text(if (result != null) "Run again" else "Run test", fontSize = 15.sp) }
            }
            when {
                running -> {
                    Text(Diag.testPhase, fontSize = 22.sp, fontWeight = FontWeight.Medium, lineHeight = 27.sp, modifier = Modifier.padding(top = 10.dp, bottom = 10.dp))
                    LinearProgressIndicator(progress = { Diag.testProgress }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                    Text("Readings are only taken while the truck is doing what is asked.", fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
                    KV("Battery now", d.voltage?.let { String.format(Locale.US, "%.1f V", it) } ?: "—")
                    KV("Engine speed", d.rpm?.let { "${it.toInt()} rpm" } ?: "—")
                    if (kind == TestKind.THROTTLE) KV("Throttle", d.throttlePct?.let { "${it.toInt()}%" } ?: "—")
                    if (kind == TestKind.MAF) KV("Air flow", d.mafGs?.let { String.format(Locale.US, "%.1f g/s", it) } ?: "—")
                }
                result != null -> {
                    Spacer(Modifier.height(6.dp))
                    result.findings.forEach { KV(it.label, it.value, levelColor(it.level), it.spec) }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        result.conclusion, fontSize = 14.sp, lineHeight = 19.sp, color = Look.Soft,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Look.Chosen).padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                else -> {
                    Text(kind.blurb, fontSize = 15.sp, color = tc(0xFFD5DAE1), lineHeight = 21.sp, modifier = Modifier.padding(top = 8.dp, bottom = 10.dp))
                    if (!Obd.live) Text("Tests run once connected.", fontSize = 14.sp, color = Dim)
                    else if (Obd.status == ObdStatus.DEMO) Text("Demo mode: the readings will be made up.", fontSize = 14.sp, color = Warn)
                    if (kind == TestKind.BATTERY || kind == TestKind.ALTERNATOR) PartArt(R.drawable.part_charging_lines, R.drawable.part_charging_fill, 1500f / 660f, Modifier.weight(1f).fillMaxWidth().padding(vertical = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, fontSize = 12.sp, color = Dim, modifier = Modifier.padding(start = 2.dp, top = 8.dp, bottom = 5.dp))

/** One of the three views of the page, small enough for all three to share a row. */
@Composable
private fun MiniTab(title: String, sub: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(if (Theme.alt) Look.Shape else RoundedCornerShape(12.dp)).background(if (selected) Look.Chosen else if (Theme.alt) Color.Transparent else Row0).clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 6.dp)) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, fontSize = 11.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** label / value line used in the data tables */
@Composable
private fun KV(label: String, value: String, color: Color = Color.White, spec: String? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = Dim, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = color, maxLines = 1)
        if (spec != null) Text(spec, fontSize = 12.sp, color = Dim, modifier = Modifier.padding(start = 10.dp).width(104.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Fuel trims as a small table: a row for each bank, with short-term, long-term and (live only) their sum. */
@Composable
internal fun TrimTable(s1: Float?, l1: Float?, s2: Float?, l2: Float?, total: Boolean) {
    fun c(v: Float?) = when { v == null -> Dim; kotlin.math.abs(v) > 15f -> Bad; kotlin.math.abs(v) > 8f -> Warn; else -> Good }
    @Composable fun Cell(t: String, color: Color, head: Boolean = false) = Text(
        t, fontSize = if (head) 11.sp else 14.sp, color = color, fontWeight = if (head) FontWeight.Normal else FontWeight.Medium,
        fontFamily = if (head) FontFamily.Default else FontFamily.Monospace, textAlign = TextAlign.End, maxLines = 1, softWrap = false, modifier = Modifier.width(58.dp),
    )
    Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
        Text("Fuel trim", fontSize = 11.sp, color = Dim, modifier = Modifier.weight(1f), maxLines = 1)
        Cell("short", Dim, true); Cell("long", Dim, true); if (total) Cell("total", Dim, true)
    }
    listOf(Triple(1, s1, l1), Triple(2, s2, l2)).forEach { (bank, st, lt) ->
        val sum = Diag.total(st, lt)
        Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Bank $bank", fontSize = 14.sp, color = Dim, modifier = Modifier.weight(1f), maxLines = 1)
            Cell(pct(st), if (total) Color.White else c(st)); Cell(pct(lt), if (total) Color.White else c(lt)); if (total) Cell(pct(sum), c(sum))
        }
    }
}

/** Live fuel control. [full] adds engine speed, air flow and load, for the Overview where there is room. */
@Composable
private fun LiveFuel(d: VehicleData, full: Boolean = false) {
    TrimTable(d.stft1, d.ltft1, d.stft2, d.ltft2, total = true)
    KV("Rear O2 sensors", "${d.o2b1s2?.let { String.format(Locale.US, "%.2f", it) } ?: "—"}  ${volts(d.o2b2s2)}")
    if (full) {
        KV("Engine speed", d.rpm?.let { "${it.toInt()} rpm" } ?: "—")
        KV("Air flow", d.mafGs?.let { String.format(Locale.US, "%.1f g/s", it) } ?: "—")
        KV("Load", d.loadPct?.toInt()?.let { "$it%" } ?: "—")
    }
    Text("Bank 1 is the ${bankSide(1)}", fontSize = 12.sp, color = Dim, maxLines = 1)
}

@Composable
private fun FaultDetail(f: Fault, scan: ScanResult?, onClear: () -> Unit) {
    val ctx = LocalContext.current
    val guide = remember(f.code) { guideFor(f.code) }
    val result = Diag.testResult.takeIf { Diag.testFor == f.code }
    val running = Diag.testFor == f.code && Diag.testPhase.isNotEmpty()
    val d = Obd.data
    val kind = guide.test?.takeIf { f.engine || it.anyModule }
    val ff = scan?.freeze?.takeIf { f.engine }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().then(if (Theme.alt) Modifier.padding(horizontal = 4.dp) else Modifier.vpanel().padding(horizontal = 14.dp, vertical = 5.dp)), verticalAlignment = Alignment.CenterVertically) {
            if (Theme.alt) {
                // the code stands large on the page, with what it means and where it came from beside it
                Text(f.code, fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(faultMeaning(f), fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(f.module, f.state.lowercase(Locale.US), scan?.let { "scanned ${clock(it.at)}" }).joinToString("  ·  "), fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Column {
                    Text(f.code, fontSize = 26.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Text("${f.module}  ·  ${f.state}", fontSize = 12.sp, color = Dim, maxLines = 1)
                }
                Spacer(Modifier.width(14.dp))
                Text(faultMeaning(f), fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.width(8.dp))
            Cars.current.manualUrl(f.code)?.let { url ->
                OutlinedButton({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { Text("Manual", fontSize = 14.sp) }
                Spacer(Modifier.width(8.dp))
            }
            OutlinedButton({ Otto.handle(ottoPrompt(f, scan, result)) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { Text("Ask Otto", fontSize = 14.sp) }
            if (f.engine) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClear, enabled = Obd.live && !Obd.dtcBusy && !Diag.scanning, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { Text("Clear", fontSize = 14.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // ---- the evidence: test readings once there are some, live values while a test runs, otherwise what was kept
            Column(Modifier.weight(0.5f).fillMaxHeight().vpanel().padding(horizontal = 12.dp, vertical = 6.dp)) {
                when {
                    running -> { Text(if (f.engine) "Live" else "From the scan", fontSize = 12.sp, color = Dim); if (f.engine) LiveFuel(d) else ModuleInfo(f, scan) }
                    result != null -> {
                        Text("Test readings", fontSize = 12.sp, color = Dim)
                        // the limit sits under its label so neither is cut; with many readings the lines close up
                        val tight = result.findings.size > 4
                        result.findings.forEach {
                            Row(Modifier.fillMaxWidth().padding(vertical = if (tight) 0.dp else 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(it.label, fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    it.spec?.let { sp -> Text("limit $sp", fontSize = 11.sp, lineHeight = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                }
                                Text(it.value, fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = levelColor(it.level), maxLines = 1, modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                    ff != null -> {
                        // the computer keeps one freeze frame; when it belongs to another code, say which, without alarm
                        Text("Freeze frame" + (if (ff.code != null && ff.code != f.code) "  ·  saved for ${ff.code}" else ""), fontSize = 12.sp, color = Dim, maxLines = 1)
                        KV("At", "${ff.rpm?.let { "${it.toInt()} rpm" } ?: "—"}  ${ff.speedKmh?.let { "${Fmt.speed(it)} ${Fmt.speedUnit}" } ?: "—"}")
                        KV("Load / coolant", "${ff.loadPct?.toInt()?.let { "$it%" } ?: "—"}  ${ff.coolantC?.let { Fmt.temp(it) + Fmt.tempUnit } ?: "—"}")
                        ff.fuelStatus?.takeIf { !it.startsWith("Closed") }?.let { KV("Fuel control", it) }
                        TrimTable(ff.stft1, ff.ltft1, ff.stft2, ff.ltft2, total = false)
                    }
                    f.engine -> { Text("Live", fontSize = 12.sp, color = Dim); LiveFuel(d, full = true) }
                    else -> { Text("From the scan", fontSize = 12.sp, color = Dim); ModuleInfo(f, scan) }
                }
            }
            // ---- the test for this code
            Column(Modifier.weight(0.5f).fillMaxHeight().vpanel().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((kind?.title ?: "No guided test"), fontSize = 12.sp, color = Dim, maxLines = 1, modifier = Modifier.weight(1f))
                    if (kind != null) {
                        if (running) OutlinedButton({ Diag.stopTest() }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text("Stop", fontSize = 14.sp) }
                        else Button({ Diag.runTest(f.code, kind) }, enabled = Obd.live, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) { Text(if (result != null) "Run again" else "Run test", fontSize = 14.sp) }
                    }
                }
                when {
                    running -> {
                        Text(Diag.testPhase, fontSize = 17.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))
                        LinearProgressIndicator(progress = { Diag.testProgress }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                        Text("Samples are only taken while the engine is in the requested range.", fontSize = 13.sp, lineHeight = 17.sp, color = Dim, modifier = Modifier.padding(top = 6.dp))
                    }
                    result != null -> Text(result.conclusion, fontSize = 13.sp, lineHeight = 17.sp, color = Look.Soft, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    else -> Text(
                        kind?.blurb ?: if (f.engine) "The freeze frame, the live values on the Overview and the factory procedure are the evidence to work from." else "What the scan found around this code is alongside; the factory procedure has the circuit checks.",
                        fontSize = 13.sp, color = tc(0xFFD5DAE1), lineHeight = 17.sp, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        // ---- likely causes, two at a time across the full width so each check reads in full
        Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 12.dp, vertical = 6.dp)) {
            val order = result?.ranked?.takeIf { it.isNotEmpty() } ?: guide.causes.indices.toList()
            val ranked = result != null && result.ranked.isNotEmpty()
            var from by remember(f.code, ranked) { mutableIntStateOf(0) }
            val at = if (from < order.size) from else 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (ranked) "Likely causes  ·  ranked by the test" else "Likely causes", fontSize = 12.sp, color = Dim, modifier = Modifier.weight(1f))
                if (order.size > 2) Text(
                    "${at + 1}–${minOf(at + 2, order.size)} of ${order.size}   Next ›", fontSize = 13.sp, color = Look.Soft, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Row0).clickable { from = if (at + 2 >= order.size) 0 else at + 2 }.padding(horizontal = 12.dp, vertical = 3.dp),
                )
            }
            if (guide.causes.isEmpty()) Text(
                "No cause list for this code yet. Open the factory procedure if there is one, or ask Otto with the data shown here.",
                fontSize = 14.sp, color = Dim, lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp),
            )
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val pair = order.drop(at).take(2)
                pair.forEachIndexed { k, i ->
                    val c = guide.causes.getOrNull(i)
                    Row(Modifier.weight(1f)) {
                        if (c != null) {
                            Text("${at + k + 1}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (at + k == 0 && ranked) Warn else Dim, modifier = Modifier.width(20.dp))
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.Medium)) { append(c.what.trimEnd('.') + ". ") }
                                    append(c.check)
                                },
                                fontSize = 13.5.sp, color = Dim, lineHeight = 18.sp, maxLines = 4, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** The engine computer's own monitor measurements against its own limits: what is failing, and what is close. */
@Composable
private fun Mode06View(scanned: Boolean) {
    val all = remember(Diag.mode06At) { Diag.mode06.sortedWith(compareBy({ it.pass }, { !nearLimit(it) }, { it.mid }, { it.tid })) }
    var page by remember(Diag.mode06At) { mutableIntStateOf(0) }
    val per = 6
    Column(Modifier.fillMaxSize().vpanel().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Monitor test results  ·  OBD mode 06", fontSize = 12.sp, color = Dim)
                Text("What the engine computer measured the last time each monitor ran, against its own limits.", fontSize = 13.sp, lineHeight = 17.sp, color = tc(0xFFD5DAE1), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (Diag.mode06Busy) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
            OutlinedButton({ Diag.requestMode06() }, enabled = Obd.live && !Diag.mode06Busy && !Diag.scanning, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text("Read again", fontSize = 14.sp) }
        }
        Spacer(Modifier.height(8.dp))
        if (all.isEmpty()) {
            Text(
                if (!scanned) "Scan to read them." else "This engine computer did not report monitor test results. They are read on CAN vehicles only, and only after a monitor has run since the last clear.",
                fontSize = 14.sp, color = Dim, lineHeight = 19.sp,
            )
            return@Column
        }
        @Composable fun Line(a: String, b: String, c: String, d: String, e: String, color: Color, head: Boolean = false) {
            val size = if (head) 11.sp else 14.sp
            val tint = if (head) Dim else Color.White
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(8.dp)).background(if (head) Color.Transparent else Row0).padding(horizontal = 8.dp, vertical = if (head) 2.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
                // the monitor's name is never cut; the test beside it gives way first
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(a, fontSize = size, color = tint, fontWeight = FontWeight.Medium, maxLines = 1)
                    if (b.isNotEmpty()) Text("  ·  $b", fontSize = 13.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(c, fontSize = size, color = if (head) Dim else color, fontWeight = FontWeight.Medium, fontFamily = if (head) FontFamily.Default else FontFamily.Monospace, modifier = Modifier.width(76.dp), maxLines = 1)
                Text(d, fontSize = if (head) size else 13.sp, color = Dim, fontFamily = if (head) FontFamily.Default else FontFamily.Monospace, modifier = Modifier.width(86.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(e, fontSize = if (head) size else 13.sp, color = if (head) Dim else color, fontWeight = FontWeight.Medium, modifier = Modifier.width(46.dp), maxLines = 1)
            }
        }
        Line("Monitor and test", "", "Measured", "Limit", "Result", Dim, head = true)
        val pages = (all.size + per - 1) / per
        val pg = page.coerceIn(0, pages - 1)
        all.drop(pg * per).take(per).forEach { r ->
            val misses = r.cylinder != null && r.raw > 0
            val (word, color) = when { !r.pass -> "Fail" to Bad; misses -> "Count" to Warn; nearLimit(r) -> "Near" to Warn; else -> "Pass" to Good }
            Line(r.name, r.test, r.valueText, r.limitText, word, color)
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val bad = all.count { !it.pass }; val near = all.count { it.pass && nearLimit(it) }
            Text("${all.size} results  ·  $bad failed  ·  $near within 20% of a limit  ·  B1 is bank 1, the ${bankSide(1)}", fontSize = 12.sp, color = Dim, modifier = Modifier.weight(1f))
        }
        if (pages > 1) PagerBar(pg, pages) { page = it }
    }
}

/** Passing, but within a fifth of the limit: the monitor most likely to fail next. */
private fun nearLimit(r: M06): Boolean {
    if (!r.pass || r.uas >= 0x80) return false
    if (r.rawMax != 0xFFFF && r.rawMax > 0 && r.raw > r.rawMax * 0.8f) return true
    return r.rawMin > 0 && r.raw < r.rawMin * 1.25f
}

/** Evidence for a code that did not come from the engine computer. */
@Composable
private fun ModuleInfo(f: Fault, scan: ScanResult?) {
    val d = Obd.data
    val mods = scan?.modules.orEmpty().filter { it.first != "Engine" && !(it.second == "No answer" && it.first.startsWith("Module ")) }
    KV("Codes in this module", scan?.faults.orEmpty().filter { it.module == f.module }.joinToString("  ") { it.code }.ifEmpty { "—" })
    KV("Same code elsewhere", scan?.faults.orEmpty().filter { it.code == f.code && it.module != f.module }.joinToString(", ") { it.module }.ifEmpty { "no" })
    KV("Modules answering", if (mods.isEmpty()) "—" else "${mods.count { it.second != "No answer" }} of ${mods.size}")
    KV("Battery", d.voltage?.let { String.format(Locale.US, "%.1f V", it) } ?: "—", when { d.voltage == null -> Dim; d.voltage < 12.2f -> Warn; else -> Good })
    if (f.module == "Body control") Body.data?.takeIf { it.frontDoorsKnown && it.fan != null && it.ac != null }?.let { b -> KV("Driver door / fan / A/C", "${if (b.driverDoorOpen) "open" else "shut"}  ${if (b.fanOn) "on" else "off"}  ${if (b.acOn) "on" else "off"}") }
}

@Composable
private fun Overview(scan: ScanResult?) {
    val d = Obd.data
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(0.5f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(if (Obd.live) "Fuel control  ·  live" else "Fuel control", fontSize = 12.sp, color = Dim)
                if (Obd.live) LiveFuel(d, full = true) else Text("—", fontSize = 14.sp, color = Dim)
                Text("A total within ±8% is normal; past ±15% a lean or rich code is close.", fontSize = 12.sp, lineHeight = 16.sp, color = Dim, modifier = Modifier.padding(top = 2.dp))
            }
            val r = Diag.repairStatus()
            // a short note while nothing is watched; the rest of the column once a repair is
            Column((if (r == null) Modifier else Modifier.weight(1f)).fillMaxWidth().vpanel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("Repair watch", fontSize = 12.sp, color = Dim)
                if (r == null) Text(
                    "Nothing is being watched. Clear a code after a repair and Otto tracks whether the fix held.",
                    fontSize = 13.sp, color = Dim, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp),
                ) else {
                    val color = when (r.third) { 1 -> Good; 2 -> Bad; else -> Look.Soft }
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (r.third) { 1 -> Icons.Filled.CheckCircle; 2 -> Icons.Filled.Warning; else -> Icons.Filled.Visibility }, null, Modifier.size(22.dp), tint = color)
                        Spacer(Modifier.width(8.dp))
                        Text(r.first, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(r.second, fontSize = 14.sp, color = tc(0xFFD5DAE1), lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp))
                    Text("Cleared ${clock(Diag.repair!!.at)}", fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.weight(1f))
                    Text("Stop watching", fontSize = 14.sp, color = Look.Soft, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { Diag.dismissRepair() }.padding(6.dp))
                }
            }
        }
        Column(Modifier.weight(0.5f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.fillMaxWidth().vpanel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                val mons = scan?.monitors.orEmpty()
                Text("Readiness" + if (mons.isNotEmpty()) "  ·  ${mons.count { it.complete }} of ${mons.size} complete" else "", fontSize = 12.sp, color = Dim, maxLines = 1)
                if (mons.isEmpty()) Text(if (scan == null) "Scan to read them." else "Not reported.", fontSize = 14.sp, lineHeight = 19.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                mons.chunked(2).take(5).forEach { pair ->
                    Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { m ->
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (m.complete) Icons.Filled.CheckCircle else Icons.Filled.HourglassEmpty, null, Modifier.size(15.dp), tint = if (m.complete) Good else Warn)
                                Spacer(Modifier.width(6.dp))
                                Text(m.name, fontSize = 13.sp, lineHeight = 16.sp, color = if (m.complete) tc(0xFFD5DAE1) else Warn, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().vpanel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("Modules asked", fontSize = 12.sp, color = Dim)
                val mods = scan?.modules.orEmpty()
                if (mods.isEmpty()) Text("Scan to see which control modules answer.", fontSize = 14.sp, lineHeight = 19.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                mods.take(10).forEach { (name, state) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, fontSize = 14.sp, color = Dim, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(state, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = when { state == "No codes" -> Good; state == "No answer" -> Dim; else -> Warn }, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapshotView(s: Snapshot) {
    Column(Modifier.fillMaxSize().vpanel().padding(14.dp)) {
        Text(s.reason, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text("${clock(s.at)}  ·  at the moment it tripped: ${s.summary}", fontSize = 13.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        val keys = listOf("rpm" to "Engine speed", "speed" to "Speed", "load" to "Load %", "throttle" to "Throttle %", "coolant" to "Coolant °C", "volt" to "Battery V", "maf" to "Air flow g/s", "intake" to "Intake air °C")
            .filter { (s.series[it.first]?.size ?: 0) > 1 }
        if (keys.isEmpty()) Text("No history was available when this was captured.", fontSize = 14.sp, color = Dim)
        keys.chunked(4).take(2).forEach { line ->
            Row(Modifier.weight(1f).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { (k, name) ->
                    val v = s.series[k]!!
                    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Row0).padding(8.dp)) {
                        Text(name, fontSize = 13.sp, color = Dim, maxLines = 1)
                        Text(String.format(Locale.US, if (v.max() >= 100f) "%.0f – %.0f" else "%.1f – %.1f", v.min(), v.max()), fontSize = 15.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                        Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp)) {
                            val lo = v.min(); val span = (v.max() - lo).takeIf { it > 1e-3f } ?: 1f
                            val p = Path()
                            v.forEachIndexed { i, y -> val px = size.width * i / (v.size - 1); val py = size.height * (0.95f - 0.9f * (y - lo) / span); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
                            drawPath(p, Look.Soft, style = Stroke(2.dp.toPx()))
                        }
                    }
                }
                repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Text("The last minute before the event, oldest on the left.", fontSize = 12.sp, color = Dim)
    }
}

/** A question for Otto that carries the evidence, so the answer is about this truck and not the code in general. */
private fun ottoPrompt(f: Fault, scan: ScanResult?, result: TestResult?): String {
    val ff = scan?.freeze?.takeIf { f.engine }
    val d = Obd.data
    return buildString {
        append("Act as a master technician. ${Obd.vehicleName ?: Cars.current.name} has ${f.code} (${faultMeaning(f)}) ${f.state.lowercase()} in the ${f.module.lowercase()} module.")
        scan?.faults?.filter { it != f }?.takeIf { it.isNotEmpty() }?.let { o -> append(" Other codes: ${o.joinToString(", ") { it.code + " in " + it.module }}.") }
        if (ff != null) append(" Freeze frame: ${ff.rpm?.toInt()} rpm, load ${ff.loadPct?.toInt()} percent, coolant ${ff.coolantC?.toInt()} C, bank 1 trims ${pct(ff.stft1)} short and ${pct(ff.ltft1)} long, bank 2 ${pct(ff.stft2)} and ${pct(ff.ltft2)}, ${ff.fuelStatus ?: "fuel status unknown"}.")
        if (Obd.live) append(" Live now: ${Diag.summary(d)}.")
        if (f.engine) Diag.mode06.filter { !it.pass }.takeIf { it.isNotEmpty() }?.let { bad -> append(" Failed on-board monitor tests: ${bad.take(4).joinToString("; ") { it.name + " " + it.valueText + " (limit " + it.limitText + ")" }}.") }
        if (result != null) append(" Test results: ${result.findings.joinToString("; ") { it.label + " " + it.value }}. Test conclusion: ${result.conclusion}")
        append(" Bank 1 is the ${bankSide(1)}. In under 80 words, say the most likely cause and the next two checks to confirm it.")
    }
}
