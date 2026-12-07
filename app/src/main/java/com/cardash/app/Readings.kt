package com.cardash.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** One measured value a module reported: what the pack calls it, the number, its unit and the size of one step. */
class Reading(val module: String, val label: String, val value: Float, val unit: String, val step: Float)

/**
 * Everything measured that a vehicle's pack knows how to read, beyond what the dashboard already uses: sensor
 * voltages, solenoid currents, temperatures. The modules are only asked while the list is on screen, and only with
 * the pack's read requests. A value is shown only where the pack marks it confirmed on the real vehicle.
 */
object Readings {
    var open by mutableStateOf(false)
    /** The Vehicle page section whose modules are listed and asked; null for all of them. */
    var only by mutableStateOf<VehicleTab?>(null)
    fun wants(module: String) = only.let { it == null || VehicleRules.readingsTab(module) == it }
    /** The jobs of one section, or all of them. */
    fun jobs(pack: Pack?, tab: VehicleTab?): List<Job> = jobs(pack).filter { tab == null || VehicleRules.readingsTab(it.module.name) == tab }
    /** True while the list is on screen: the adapter loop reads the pack's pages in turn. */
    @Volatile var watching = false
    /** The newest value of each signal, by module then label, in the pack's order. */
    var values by mutableStateOf<Map<String, Reading>>(emptyMap())
    /** Why nothing is being read, when that is so. */
    var note by mutableStateOf<String?>(null)

    class Job(val module: PackModule, val page: PackPage)

    /** The pages worth asking for: those holding at least one confirmed number. */
    fun jobs(pack: Pack?): List<Job> = pack?.modules?.flatMap { m -> m.pages.filter { p -> p.signals.any { it.confirmed && !it.isBit } }.map { Job(m, it) } } ?: emptyList()

    /** How many confirmed numbers [jobs] would read, and from how many modules. */
    fun count(jobs: List<Job>) = jobs.sumOf { j -> j.page.signals.count { it.confirmed && !it.isBit } } to jobs.map { it.module.name }.distinct().size

    /** The confirmed numbers in one whole answer. An answer shorter than the page says it should be gives nothing. */
    fun decode(job: Job, b: IntArray): List<Reading> {
        if (b.size < job.page.minBytes) return emptyList()
        return job.page.signals.filter { it.confirmed && !it.isBit }.mapNotNull { s -> s.number(b)?.let { Reading(job.module.name, s.label, it, s.unit, kotlin.math.abs(s.scale!!)) } }
    }

    fun key(r: Reading) = r.module + "\n" + r.label

    /** Called from the adapter thread with one answer's readings. */
    fun took(list: List<Reading>) { if (list.isNotEmpty()) { values = values + list.associateBy(::key); note = null } }
    fun reset() { values = emptyMap(); note = null }

    /** A value as shown: as many decimals as its step is fine, temperatures in the driver's unit. */
    fun text(r: Reading, temp: (Float) -> String, tempUnit: String): String {
        if (r.unit == "C") return temp(r.value) + tempUnit
        val d = when { r.step >= 1f -> 0; r.step >= 0.1f -> 1; r.step >= 0.01f -> 2; else -> 3 }
        val n = String.format(Locale.US, "%.${d}f", r.value).let { if (it.startsWith("-") && it.trim('-', '0', '.').isEmpty()) it.drop(1) else it }
        return if (r.unit.isEmpty()) n else "$n ${r.unit.replace("m2", "m²")}"
    }
}

@Composable
fun ReadingsPage(onClose: () -> Unit) {
    val car = Cars.current
    val jobs = Readings.jobs(Packs.forCar(car), Readings.only)
    val (n, mods) = Readings.count(jobs)
    DisposableEffect(Unit) { Readings.watching = true; onDispose { Readings.watching = false; Readings.reset() } }
    val got = Readings.values
    val demo = Obd.status == ObdStatus.DEMO
    Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0D10), contentColor = Color.White) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(Icons.Filled.ArrowBack, "Back", 48, onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(VehicleRules.readingsTitle(Readings.only), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            demo -> "Demo mode: these are only read from a real vehicle"
                            !Obd.live -> "Connect the adapter to read these"
                            Readings.note != null -> Readings.note!!
                            got.isEmpty() -> "Reading $n values from $mods module${if (mods == 1) "" else "s"}…"
                            else -> "${got.size} of $n read · asked only while this list is open · nothing is written to the vehicle"
                        },
                        fontSize = 14.sp, color = Dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in jobs.map { it.module }.distinct()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Text(m.name, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Color(0xFFD5DAE1), modifier = Modifier.padding(top = 8.dp)) }
                    val sigs = jobs.filter { it.module === m }.flatMap { j -> j.page.signals.filter { it.confirmed && !it.isBit } }
                    for (s in sigs) item {
                        val r = got[m.name + "\n" + s.label]
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF14181E)).padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(s.label, Modifier.weight(1f), fontSize = 14.sp, color = Dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(8.dp))
                            Text(r?.let { Readings.text(it, { c -> Fmt.temp(c) }, Fmt.tempUnit) } ?: "—", fontSize = 18.sp, fontWeight = FontWeight.Medium, color = if (r == null) Color(0xFF4A515C) else Color.White, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
