package com.cardash.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cardash.link.TripRules

/*
 * Planning a trip of several stops on the phone. Stops are added from the box above with the + button, put in order
 * here and sent to Otto in one go. On the tablet each stop is put to the driver in turn; nothing is routed without a tap there.
 */
@Composable
internal fun TripPlan() {
    val stops = Store.plan.toList()
    if (stops.isEmpty()) return
    Label("Trip plan")
    Panel(pad = 14.dp) {
        stops.forEachIndexed { i, d ->
            if (i > 0) Rule()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", Modifier.width(26.dp), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Accent)
                Text(d.label, Modifier.weight(1f), fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                StepKey("\u2191", i > 0) { Store.planMove(i, -1) }
                Spacer(Modifier.width(6.dp))
                StepKey("\u2193", i < stops.size - 1) { Store.planMove(i, 1) }
                Spacer(Modifier.width(6.dp))
                StepKey("\u00d7", true) { Store.planRemove(i) }
            }
        }
        if (stops.size < TripRules.MIN) Body("Add at least one more stop to make a trip.", Dim, 15)
        PrimaryButton(if (stops.size < TripRules.MIN) "Send trip to Otto" else "Send trip to Otto · ${stops.size} stops", Icons.Filled.NearMe, enabled = stops.size >= TripRules.MIN) {
            if (Store.planSend()) {
                if (LinkClient.state == LinkClient.State.CONNECTED) LinkClient.say("Sending the trip…") else LinkClient.say("The trip is saved. It goes to Otto as soon as the two are in reach.")
                LinkClient.flush()
            }
        }
    }
}

@Composable
internal fun StepKey(mark: String, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.size(38.dp).clip(shape).background(PanelBot).border(1.dp, Line, shape).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(mark, fontFamily = Raj, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = if (enabled) Ink else Faint)
    }
}
