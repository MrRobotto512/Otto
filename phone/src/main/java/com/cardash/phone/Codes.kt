package com.cardash.phone

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.SnapRules
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Trouble codes, explained: the codes the tablet's last full scan found, what each means, and the likely causes with
 * the check for each. Everything here was read and worded on the tablet; the phone only shows it, as of the scan.
 * Read-only: nothing here can clear a code or send anything to the vehicle.
 */
@Composable
internal fun CodesScreen() {
    val s = Store.snap
    if (s == null) { Nav.codes = false; return }
    val now = remember { System.currentTimeMillis() }

    Row(Modifier.clip(RoundedCornerShape(50)).clickable { Nav.codes = false }.padding(end = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("‹", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 26.sp, color = Accent)
        Text("  TODAY", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 14.sp, letterSpacing = 2.sp, color = Accent)
    }
    VehicleSwitch()
    Label("Trouble codes · ${s.car}")

    val scanned = s.faultsAt > 0
    val tint = when { !scanned -> Dim; s.faults.isEmpty() -> Good; else -> Warn }
    Panel(glow = tint, pad = 20.dp) {
        Tag(if (scanned) "Full scan · " + SnapRules.age(s.faultsAt, now) else "Not scanned yet", tint)
        Text(SnapRules.codesLine(s), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 32.sp, color = Ink)
        if (scanned) {
            Body("Scanned " + SimpleDateFormat("EEE d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(s.faultsAt)) + ". Check-engine light was " + (if (s.milOn) "commanded on" else "off") + " then.", Dim, 16)
            SnapRules.codesChanged(s)?.let { Body(it, Warn, 16) }
        } else Body(
            when (s.codes) {
                null -> "Once Otto has driven with this vehicle, the engine computer's count shows here. A full scan in the tablet's Fault finder gives the list."
                0 -> "That is the engine computer's own count. A full scan in the tablet's Fault finder also asks the other modules, and its result then shows here."
                else -> "Otto knows how many codes the engine computer held on the last drive, but not which. Open the Fault finder on the tablet and run a scan; the list then shows here."
            }, Dim, 16)
    }

    s.faults.forEach { c ->
        Panel(pad = 18.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.code, fontFamily = Orbitron, fontSize = 22.sp, letterSpacing = 1.sp, color = Ink)
                Spacer(Modifier.width(12.dp))
                if (c.state.isNotEmpty()) Tag(c.state, if (c.state.equals("Current", true)) Warn else Dim)
                Spacer(Modifier.weight(1f))
                Body(c.module, Dim, 14, lines = 1)
            }
            if (c.meaning.isNotEmpty()) Text(c.meaning, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 23.sp, color = Ink)
            if (c.causes.isEmpty()) Body("Otto has no checklist for this code. The service manual for this vehicle has the test procedure.", Dim, 15)
            else {
                Rule()
                Text("LIKELY CAUSES, COMMONEST FIRST", fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 2.sp, color = Dim)
                c.causes.forEachIndexed { i, x ->
                    Row {
                        Text("${i + 1}", Modifier.width(22.dp), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent)
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(x.what, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 21.sp, color = Ink)
                            if (x.check.isNotEmpty()) Body(x.check, Dim, 15)
                        }
                    }
                }
            }
        }
    }

    Body(
        "This is the list as of that scan, not a live reading. The causes are the usual ones for each code, not a diagnosis of this vehicle; the tablet's Fault finder has tests that narrow them down. Nothing here can clear a code.",
        Faint, 14, Modifier.padding(horizontal = 4.dp),
    )
}
