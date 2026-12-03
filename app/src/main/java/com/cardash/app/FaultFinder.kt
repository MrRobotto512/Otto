package com.cardash.app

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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Row0 = Color(0x12FFFFFF)
private fun clock(t: Long) = SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(t))
private fun levelColor(l: Int) = when (l) { 0 -> Good; 1 -> Warn; 2 -> Bad; else -> Color(0xFFD5DAE1) }
private fun stateColor(s: String) = when (s) { "Stored", "Current", "Permanent" -> Warn; "Pending" -> Accent; else -> Dim }
private fun pct(v: Float?) = v?.let { String.format(Locale.US, "%+.1f%%", it) } ?: "—"
private fun volts(v: Float?) = v?.let { String.format(Locale.US, "%.2f V", it) } ?: "—"

/**
 * Fault finder: every code from every module that answers, the evidence behind each one
 * (freeze frame, live fuel control, readiness), a guided live-data test where one exists,
 * ranked causes, and a watch that confirms the repair after the codes are cleared.
 */
@Composable
fun FaultFinder(onClose: () -> Unit) {
    val scan = Diag.scan
    var fault by remember { mutableStateOf<Fault?>(null) }
    var snap by remember { mutableStateOf<Snapshot?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (Diag.scan == null && Obd.live) Diag.startScan() }
    DisposableEffect(Unit) { onDispose { Diag.stopTest() } }
    // keep the selection valid when a new scan arrives
    LaunchedEffect(scan) { if (fault != null && scan?.faults?.contains(fault) != true) fault = null }

    Surface(Modifier.fillMaxSize(), color = Color(0xFC090B0F), contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Filled.ArrowBack, "Back", 48, onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("Fault finder", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            Diag.scanning -> "Scanning: ${Diag.scanStep}"
                            !Obd.live -> "Connect the adapter (or turn on demo mode) to scan"
                            scan == null -> "Not scanned yet"
                            else -> "${Obd.vehicleName ?: Cars.current.name}  ·  scanned ${clock(scan.at)}  ·  MIL ${if (scan.milOn) "on" else "off"}"
                        },
                        fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (Diag.scanning) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Button({ Diag.startScan() }, enabled = Obd.live && !Diag.scanning, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 11.dp)) { Text("Scan all modules", fontSize = 16.sp) }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // ---- what was found
                Column(Modifier.weight(0.31f).fillMaxHeight().panel().padding(10.dp)) {
                    val faults = scan?.faults.orEmpty()
                    Tab("Overview", "Fuel control · monitors · modules", Icons.Filled.Dashboard, fault == null && snap == null) { fault = null; snap = null }
                    Label("CODES (${faults.size})")
                    val per = if (Diag.snapshots.isEmpty()) 3 else 2
                    val pages = (faults.size + per - 1) / per
                    val pg = page.coerceIn(0, (pages - 1).coerceAtLeast(0))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (faults.isEmpty()) Text(if (scan == null) "Run a scan to list codes from the engine and the other modules." else "No codes in any module that answered.", fontSize = 14.sp, color = Dim, lineHeight = 19.sp)
                        faults.drop(pg * per).take(per).forEach { f ->
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (f == fault) Accent.copy(alpha = 0.28f) else Row0)
                                    .clickable { fault = f; snap = null; if (Diag.testFor != f.code) Diag.stopTest() }.padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(f.code, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    Spacer(Modifier.width(8.dp))
                                    Text(f.state.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = stateColor(f.state))
                                    Spacer(Modifier.weight(1f))
                                    Text(f.module, fontSize = 12.sp, color = Dim, maxLines = 1)
                                }
                                Text(faultMeaning(f), fontSize = 13.sp, color = Color(0xFFD5DAE1), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (pages > 1) PagerBar(pg, pages) { page = it }
                    if (Diag.snapshots.isNotEmpty()) {
                        Label("CAPTURED EVENTS (${Diag.snapshots.size})")
                        Diag.snapshots.take(2).forEach { s ->
                            Tab(s.reason, clock(s.at), Icons.Filled.ShowChart, snap === s) { snap = s; fault = null }
                        }
                    }
                }
                // ---- evidence
                Box(Modifier.weight(0.69f).fillMaxHeight()) {
                    val f = fault; val s = snap
                    when {
                        f != null -> FaultDetail(f, scan) { confirmClear = true }
                        s != null -> SnapshotView(s)
                        else -> Overview(scan)
                    }
                }
            }
        }
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear engine codes?") },
        text = { Text("Do this after the repair. It turns off the check-engine light, erases the freeze frame and resets the readiness monitors. CarDash then watches for the code to return and tells you when the monitors have re-run.") },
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

@Composable
private fun Label(text: String) = Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim, modifier = Modifier.padding(start = 2.dp, top = 8.dp, bottom = 5.dp))

@Composable
private fun Tab(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) Accent.copy(alpha = 0.28f) else Row0).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = Color(0xFFD5DAE1))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, fontSize = 12.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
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

@Composable
private fun LiveFuel(d: VehicleData) {
    fun c(v: Float?) = when { v == null -> Dim; kotlin.math.abs(v) > 15f -> Bad; kotlin.math.abs(v) > 8f -> Warn; else -> Good }
    val t1 = Diag.total(d.stft1, d.ltft1); val t2 = Diag.total(d.stft2, d.ltft2)
    KV("B1 ST / LT / total", "${pct(d.stft1)}  ${pct(d.ltft1)}  ${pct(t1)}", c(t1))
    KV("B2 ST / LT / total", "${pct(d.stft2)}  ${pct(d.ltft2)}  ${pct(t2)}", c(t2))
    KV("Rear O2 B1 / B2", "${volts(d.o2b1s2)}  ${volts(d.o2b2s2)}")
    KV("RPM / MAF / load", "${d.rpm?.toInt() ?: "—"}  ${d.mafGs?.let { String.format(Locale.US, "%.1f g/s", it) } ?: "—"}  ${d.loadPct?.toInt()?.let { "$it%" } ?: "—"}")
}

@Composable
private fun FaultDetail(f: Fault, scan: ScanResult?, onClear: () -> Unit) {
    val ctx = LocalContext.current
    val guide = remember(f.code) { guideFor(f.code) }
    val result = Diag.testResult.takeIf { Diag.testFor == f.code }
    val running = Diag.testFor == f.code && Diag.testPhase.isNotEmpty()
    val d = Obd.data
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().panel().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(f.code, fontSize = 30.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(faultMeaning(f), fontSize = 16.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${f.module}  ·  ${f.state}", fontSize = 13.sp, color = Dim, maxLines = 1)
            }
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
        Spacer(Modifier.height(10.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(0.47f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val ff = scan?.freeze?.takeIf { f.engine }
                if (ff != null) Column(Modifier.fillMaxWidth().panel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("FREEZE FRAME" + (if (ff.code != null && ff.code != f.code) "  ·  captured for ${ff.code}" else ""), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (ff.code == f.code) Dim else Warn)
                    KV("At", "${ff.rpm?.let { "${it.toInt()} rpm" } ?: "—"}  ${ff.speedKmh?.let { "${Fmt.speed(it)} ${Fmt.speedUnit}" } ?: "—"}  load ${ff.loadPct?.toInt()?.let { "$it%" } ?: "—"}")
                    if (false) KV("", "${ff.rpm?.toInt() ?: "—"}  ${ff.speedKmh?.let { "${Fmt.speed(it)} ${Fmt.speedUnit}" } ?: "—"}  ${ff.loadPct?.toInt()?.let { "$it%" } ?: "—"}")
                    KV("Coolant / loop", "${ff.coolantC?.let { Fmt.temp(it) + Fmt.tempUnit } ?: "—"}  ${ff.fuelStatus ?: "—"}")
                    KV("B1 ST / LT", "${pct(ff.stft1)}  ${pct(ff.ltft1)}")
                    KV("B2 ST / LT", "${pct(ff.stft2)}  ${pct(ff.ltft2)}")
                }
                Column(Modifier.weight(1f).fillMaxWidth().panel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text(if (result != null && result.ranked.isNotEmpty()) "LIKELY CAUSES  ·  ranked by the test" else "LIKELY CAUSES", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
                    val order = result?.ranked?.takeIf { it.isNotEmpty() } ?: guide.causes.indices.toList()
                    val room = if (ff != null) 2 else 4
                    if (guide.causes.isEmpty()) Text(
                        "No cause list for this code yet. Open the factory procedure if there is one, or ask Otto with the data shown here.",
                        fontSize = 14.sp, color = Dim, lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                    order.take(room).forEachIndexed { n, i ->
                        val c = guide.causes.getOrNull(i) ?: return@forEachIndexed
                        Row(Modifier.padding(top = 6.dp)) {
                            Text("${n + 1}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (n == 0 && result != null) Warn else Dim, modifier = Modifier.width(20.dp))
                            Column {
                                Text(c.what, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(c.check, fontSize = 13.sp, color = Dim, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(0.53f).fillMaxHeight().panel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                val kind = guide.test
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((kind?.title ?: "Live data").uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim, modifier = Modifier.weight(1f))
                    if (kind != null && f.engine) {
                        if (running) OutlinedButton({ Diag.stopTest() }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text("Stop", fontSize = 14.sp) }
                        else Button({ Diag.runTest(f.code, kind) }, enabled = Obd.live, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) { Text(if (result != null) "Run again" else "Run test", fontSize = 14.sp) }
                    }
                }
                when {
                    running -> {
                        Text(Diag.testPhase, fontSize = 18.sp, fontWeight = FontWeight.Medium, lineHeight = 23.sp, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))
                        LinearProgressIndicator(progress = { Diag.testProgress }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                        Text("Samples are only taken while the engine is in the requested range.", fontSize = 13.sp, color = Dim, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
                        LiveFuel(d)
                    }
                    result != null -> {
                        Spacer(Modifier.height(4.dp))
                        result.findings.forEach { KV(it.label, it.value, levelColor(it.level), it.spec) }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            result.conclusion, fontSize = 13.5.sp, lineHeight = 18.sp, color = Color(0xFFFFE2B0),
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF3A2A12)).padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    else -> {
                        Text(
                            kind?.blurb?.takeIf { f.engine } ?: "There is no guided test for this code. The live values below, the freeze frame and the factory procedure are the evidence to work from.",
                            fontSize = 14.sp, color = Color(0xFFD5DAE1), lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                        )
                        Text("LIVE", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
                        LiveFuel(d)
                    }
                }
            }
        }
    }
}

@Composable
private fun Overview(scan: ScanResult?) {
    val d = Obd.data
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(0.54f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.fillMaxWidth().panel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("FUEL CONTROL  ·  live", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
                if (Obd.live) LiveFuel(d) else Text("No vehicle data.", fontSize = 14.sp, color = Dim)
                Text("Total trim within ±8% is normal; beyond ±15% a lean or rich code is close.", fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
            }
            Column(Modifier.weight(1f).fillMaxWidth().panel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("REPAIR WATCH", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
                val r = Diag.repairStatus()
                if (r == null) Text(
                    "Nothing being watched. After a repair, select the code and use Clear: CarDash then tracks the readiness monitors and tells you whether the fix held.",
                    fontSize = 14.sp, color = Dim, lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp),
                ) else {
                    val color = when (r.third) { 1 -> Good; 2 -> Bad; else -> Accent }
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (r.third) { 1 -> Icons.Filled.CheckCircle; 2 -> Icons.Filled.Warning; else -> Icons.Filled.Visibility }, null, Modifier.size(22.dp), tint = color)
                        Spacer(Modifier.width(8.dp))
                        Text(r.first, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(r.second, fontSize = 14.sp, color = Color(0xFFD5DAE1), lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp))
                    Text("Cleared ${clock(Diag.repair!!.at)}", fontSize = 12.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                    Spacer(Modifier.weight(1f))
                    Text("Stop watching", fontSize = 14.sp, color = Accent, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { Diag.dismissRepair() }.padding(6.dp))
                }
            }
        }
        Column(Modifier.weight(0.46f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.fillMaxWidth().panel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                val mons = scan?.monitors.orEmpty()
                Text("READINESS MONITORS" + if (mons.isNotEmpty()) "  ·  ${mons.count { it.complete }} of ${mons.size} complete" else "", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
                if (mons.isEmpty()) Text(if (scan == null) "Scan to read them." else "Not reported.", fontSize = 14.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                mons.chunked(2).take(5).forEach { pair ->
                    Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                        pair.forEach { m ->
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (m.complete) Icons.Filled.CheckCircle else Icons.Filled.HourglassEmpty, null, Modifier.size(16.dp), tint = if (m.complete) Good else Warn)
                                Text("  ${m.name}", fontSize = 14.sp, color = if (m.complete) Color(0xFFD5DAE1) else Warn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().panel().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text("MODULES ASKED", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dim)
                val mods = scan?.modules.orEmpty()
                if (mods.isEmpty()) Text("Scan to see which control modules answer.", fontSize = 14.sp, color = Dim, modifier = Modifier.padding(top = 4.dp))
                mods.take(10).forEach { (name, state) ->
                    KV(name, state, when { state == "No codes" -> Good; state == "No answer" -> Dim; else -> Warn })
                }
            }
        }
    }
}

@Composable
private fun SnapshotView(s: Snapshot) {
    Column(Modifier.fillMaxSize().panel().padding(14.dp)) {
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
                        Text(String.format(Locale.US, "%.1f – %.1f", v.min(), v.max()), fontSize = 15.sp, fontFamily = FontFamily.Monospace)
                        Canvas(Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp)) {
                            val lo = v.min(); val span = (v.max() - lo).takeIf { it > 1e-3f } ?: 1f
                            val p = Path()
                            v.forEachIndexed { i, y -> val px = size.width * i / (v.size - 1); val py = size.height * (0.95f - 0.9f * (y - lo) / span); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
                            drawPath(p, Accent, style = Stroke(2.dp.toPx()))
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
        if (result != null) append(" Test results: ${result.findings.joinToString("; ") { it.label + " " + it.value }}. Test conclusion: ${result.conclusion}")
        append(" In under 80 words, say the most likely cause and the next two checks to confirm it.")
    }
}
