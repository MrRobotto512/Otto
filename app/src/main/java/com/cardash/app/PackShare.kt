package com.cardash.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/*
 * Passing on what the recorder found, and picking up what other owners passed on.
 *
 * Sending is always the owner's own act: Otto builds a link to a ready-filled report on its public page and the owner
 * reads it and presses Submit there, on this tablet or on a phone that scanned the code. Otto itself sends nothing.
 * Looking for a pack downloads the library's list; nothing about this tablet or vehicle goes with the request.
 */
object PackShare {
    /**
     * What the owner found on the vehicle selected and marked as right, that Otto's own pack for it does not already
     * have. Null when there is nothing new or the vehicle's year, make and model are not known. Climate settings are
     * left out: the recorder finds one bit of them, and a setting is a number.
     */
    fun mine(): Pack? {
        val heard = Can.used.filter { it in Can.ACTIONS }.mapNotNull { label -> Can.findings[label]?.firstOrNull()?.let { Heard(label, it.id, it.byte, it.bit, it.active) } }
        if (heard.isEmpty()) return null
        return PackRules.fromFindings(Cars.current.packName, heard, Packs.forCar(Cars.current))
    }

    fun folder(ctx: Context): File? = ctx.getExternalFilesDir("packs")

    private fun heard() = Can.used.filter { it in Can.ACTIONS }.mapNotNull { label -> Can.findings[label]?.firstOrNull()?.let { Heard(label, it.id, it.byte, it.bit, it.active) } }

    /**
     * Keeps the owner's own marked signals as a pack of their own on this tablet, so they show on the dashboard
     * without waiting for anyone. Only for a vehicle that has no other pack: one that came with Otto or from the
     * library is never overwritten. The file goes when nothing is marked any more. Takes effect at the next connection.
     */
    fun keep(ctx: Context) {
        val dir = folder(ctx) ?: return
        val car = Cars.current
        val mine = PackRules.fromFindings(car.packName, heard(), null)
        val now = Packs.forCar(car)
        val file = mine?.let { File(dir, own(it.id)) }
        when {
            // some other pack serves this vehicle
            now != null && !(file != null && file.isFile && now.id == mine.id) -> return
            mine == null -> { val gone = dir.listFiles { f -> f.name.startsWith("own-") && runCatching { PackRules.matches(PackRules.parse(f.readText()), car.packName) }.getOrDefault(false) }; if (gone.isNullOrEmpty()) return; gone.forEach { it.delete() } }
            else -> { val text = PackRules.write(mine); if (file!!.isFile && runCatching { file.readText() }.getOrNull() == text) return; runCatching { dir.mkdirs(); file.writeText(text) } }
        }
        Packs.loadFolder(dir)
    }

    fun own(id: String) = "own-$id.json"

    /** Whether a name says exactly which vehicle it is, the way a VIN decodes. Without that no pack can be matched to it. */
    fun exact(name: String): Boolean = name.trim().split(' ').filter { it.isNotEmpty() }.let { it.size >= 3 && it[0].toIntOrNull() in 1996..2100 }
}

@Composable
private fun Sheet(onClose: () -> Unit, width: Int, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(width.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF151A22)).padding(26.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** Shows what would be sent and the two ways of sending it. */
@Composable
fun ShareFoundDialog(pack: Pack, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val url = remember(pack) { PackLibrary.issueUrl(pack) }
    val bits = remember(url) { runCatching { QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2)) }.getOrNull() }
    val n = PackLibrary.count(pack)
    Sheet(onClose, 820) {
        Text("Share what you found", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("$n signal${if (n == 1) "" else "s"} you marked as right on the ${pack.name}. Once they are in Otto's library, other owners of the same vehicle get them without recording anything.", fontSize = 16.sp, lineHeight = 22.sp)
                Text((pack.modules.flatMap { m -> m.pages.flatMap { it.signals } } + pack.frames.flatMap { it.signals }).joinToString(" · ") { it.label }, fontSize = 15.sp, lineHeight = 21.sp, color = Good, maxLines = 3)
                Text("What is sent: the year, make and model, and where each signal sits. No VIN, no location, no times, no recordings.", fontSize = 15.sp, lineHeight = 21.sp, color = Dim)
                Text("It opens a ready-filled report on Otto's public GitHub page. Nothing is sent until you press Submit there, and that needs a free GitHub account. The report is public.", fontSize = 15.sp, lineHeight = 21.sp, color = Dim)
            }
            if (bits != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Canvas(Modifier.size(230.dp).clip(RoundedCornerShape(12.dp)).background(Color.White)) {
                    val cell = size.width / bits.width
                    for (y in 0 until bits.height) for (x in 0 until bits.width) if (bits[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                }
                Text("Scan to send from a phone", fontSize = 14.sp, color = Dim)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            OutlinedButton(onClose, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Close", fontSize = 17.sp) }
            Button({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Open on this tablet", fontSize = 17.sp) }
        }
    }
}

/** Looks in the shared library for a pack for the vehicle selected, and uses one only on the owner's say-so. */
@Composable
fun FindPackDialog(onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val car = Cars.current
    /** null while looking; then either a pack that passed every check, or the plain reason there is none. */
    var found by remember { mutableStateOf<Pair<PackLibrary.Entry, Pack>?>(null) }
    var text by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(car.id) {
        val have = (Packs.builtIn + Packs.added).map { it.id }.toSet()
        val r = withContext(Dispatchers.IO) {
            try {
                val e = PackLibrary.find(PackLibrary.entries(Nav.httpGet(PackLibrary.BASE + "index.json")), car.packName, have)
                    ?: return@withContext Triple(null, null, "Nobody has shared a pack for the ${car.packName} yet. Otto keeps using standard OBD readings. If you find signals with the Bus recorder, you can be the first to share them.")
                val t = Nav.httpGet(e.url)
                Triple(e to PackLibrary.check(t, e, car.packName), t, null)
            } catch (e: PackException) { Triple(null, null, "The pack in the library was not used: it ${e.message}.") }
            catch (e: Exception) { Triple(null, null, "The library could not be reached. Check the internet connection and try again.") }
        }
        found = r.first; text = r.second; note = r.third
    }
    Sheet(onClose, 700) {
        Text("Vehicle pack library", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        val f = found
        when {
            done -> Text("Saved. Otto now uses the ${f?.second?.name} pack on this vehicle.", fontSize = 17.sp, lineHeight = 23.sp, color = Good)
            f != null -> {
                val (e, p) = f
                Text("Found: ${p.name}", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text("${PackLibrary.count(p)} signals. It only reads from the vehicle; it cannot change anything in it.", fontSize = 16.sp, lineHeight = 22.sp)
                if (e.confirmedBy >= PackLibrary.SEVERAL) Text("Checked on their own vehicle by ${e.confirmedBy} owners.", fontSize = 16.sp, color = Good)
                else Text("Only one owner has checked this so far. A door or lamp reading could be wrong on your vehicle. If one is, remove the pack on this page.", fontSize = 16.sp, lineHeight = 22.sp, color = Warn)
            }
            note != null -> Text(note!!, fontSize = 17.sp, lineHeight = 23.sp)
            else -> Text("Looking for the ${car.packName}…", fontSize = 17.sp, color = Dim)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            OutlinedButton(onClose, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text(if (f != null && !done) "Not now" else "Close", fontSize = 17.sp) }
            if (f != null && !done) Button({
                val dir = PackShare.folder(ctx)
                val ok = dir != null && runCatching { dir.mkdirs(); File(dir, f.first.id + ".json").writeText(text!!) }.isSuccess
                if (ok) { Packs.loadFolder(dir); done = true } else { found = null; note = "The pack could not be saved on this tablet." }
            }, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Use this pack", fontSize = 17.sp) }
        }
    }
}

/** Asks before taking a pack off the tablet. Only packs in the tablet's own folder can go; the ones that come with Otto stay. */
@Composable
fun RemovePackDialog(pack: Pack, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Sheet(onClose, 620) {
        Text("Remove this pack?", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("${pack.name} is taken off this tablet and Otto goes back to standard OBD readings on this vehicle. It can be fetched again from the library.", fontSize = 16.sp, lineHeight = 22.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
            OutlinedButton(onClose, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Keep it", fontSize = 17.sp) }
            Button({
                val dir = PackShare.folder(ctx)
                // the file is found by what is in it, not by its name: one put there by hand can be called anything
                dir?.listFiles { x -> x.isFile && x.name.endsWith(".json") }?.forEach { x -> if (runCatching { PackRules.parse(x.readText()).id }.getOrNull() == pack.id) x.delete() }
                Packs.loadFolder(dir); onClose()
            }, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Remove", fontSize = 17.sp) }
        }
    }
}
