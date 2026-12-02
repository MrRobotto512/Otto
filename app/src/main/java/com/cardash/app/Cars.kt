package com.cardash.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One of the owner's vehicles: how it is drawn and the numbers the gauges need. */
class Car(
    val id: String,
    val name: String,
    val colorName: String,
    val body: Color,
    val shade: Color,
    /** Fuel tank, US gallons. */
    val tankGal: Float,
    /** Typical combined mpg, used for range until the trip computer has real data. */
    val mpg: Float,
    val redline: Int,
    val rpmMax: Int,
    /** Cut-out rendered views of the vehicle, in walk-around order, when there are any. */
    val views: List<Int> = emptyList(),
)

object Cars {
    val list = listOf(
        Car("qx56", "2012 Infiniti QX56", "White", Color(0xFFF4F5F7), Color(0xFFBFC3CA), tankGal = 26f, mpg = 16f, redline = 6400, rpmMax = 7000),
        Car("armada", "2015 Nissan Armada", "Dark blue", Color(0xFF34416F), Color(0xFF1B2342), tankGal = 28f, mpg = 15f, redline = 6000, rpmMax = 7000),
    )

    val current: Car get() = list.firstOrNull { it.id == Prefs.car } ?: list[0]

    /** Picks the profile from a decoded VIN name such as "2015 Nissan Armada". */
    fun matchFromName(name: String) {
        val hit = list.firstOrNull { c -> name.contains(c.name.substringAfterLast(' '), ignoreCase = true) } ?: return
        if (Prefs.car != hit.id) { Prefs.car = hit.id; Prefs.save() }
    }

    /** Estimated range in km from fuel level, tank size and economy (trip average once there is enough of it). */
    fun rangeKm(): Double? {
        val pct = Obd.data.fuelPct ?: return null
        val c = current
        val tripMpg = if (Obd.tripKm > 8 && Obd.tripFuelL > 0.3) (Obd.tripKm * 0.621371) / (Obd.tripFuelL / 3.78541) else null
        val mpg = (tripMpg ?: c.mpg.toDouble()).coerceIn(5.0, 40.0)
        return pct / 100.0 * c.tankGal * mpg * 1.609344
    }
}

/** "‹ 2 / 4 ›" paging control. Lists are split into pages with this rather than scrolled. */
@Composable
fun PagerBar(page: Int, count: Int, hint: String = "", modifier: Modifier = Modifier, onPage: (Int) -> Unit) {
    Row(modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        PagerArrow(Icons.Filled.ChevronLeft, page > 0) { onPage(page - 1) }
        Text("${page + 1} / ${count.coerceAtLeast(1)}", fontSize = 16.sp, color = Color.White, modifier = Modifier.padding(horizontal = 12.dp))
        PagerArrow(Icons.Filled.ChevronRight, page < count - 1) { onPage(page + 1) }
        if (hint.isNotEmpty()) {
            Spacer(Modifier.width(14.dp))
            Text(hint, fontSize = 13.sp, color = Color(0xFF8B94A1), maxLines = 1)
        }
    }
}

@Composable
private fun PagerArrow(icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 64.dp, height = 44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (enabled) Color(0x26FFFFFF) else Color(0x0DFFFFFF)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(30.dp), tint = if (enabled) Color.White else Color(0xFF4A515C)) }
}
