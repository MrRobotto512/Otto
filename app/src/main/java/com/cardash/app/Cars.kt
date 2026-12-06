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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
    /** Engine displacement, litres: sets what a normal air-flow reading is. */
    val litres: Float = 5.6f,
    /** Where bank 1 (the cylinder 1 side) and bank 2 sit in the engine bay, in words. */
    val bank1Side: String = "passenger side",
    val bank2Side: String = "driver side",
    /** Which of the stored drawings stands for this vehicle: "armada", "qx56", or a generic "sedan", "pickup", "hatch" or "van". */
    val shape: String = id,
    /** Has a rear climate zone of its own. */
    val rearClimate: Boolean = true,
    /** Online service manual for this engine family: the folder holding one page per trouble code, and the codes it has. */
    val manualDtc: String? = null,
    val manualCodes: Set<String> = emptySet(),
    /** Takes premium gas: trip costs use the premium price unless the driver says regular is in the tank. */
    val premium: Boolean = true,
    /** Added on this tablet by its owner, not one of the built-in profiles. */
    val custom: Boolean = false,
    /** False for a vehicle Otto recognised but whose tank, economy and engine size nobody has confirmed: nothing is worked out from them until then. */
    val confirmed: Boolean = true,
    /** What the VIN said this vehicle is ("2016 Ford F-150"), kept apart from the name so renaming a vehicle does not lose its pack. Empty until a VIN has been read. */
    val vinName: String = "",
) {
    /** The name used to find this vehicle's pack: the VIN's, else the profile's own. */
    val packName: String get() = vinName.ifEmpty { name }
    /** The manual's diagnosis page for [code], or null when it has none. */
    fun manualUrl(code: String): String? {
        val base = manualDtc ?: return null
        if (code !in manualCodes) return null
        return base + code[0] + "%20Code%20Charts/" + code + "/"
    }
}

private const val ARMADA_MANUAL_CODES = "B1017 B1018 B1019 B1020 B1021 B1022 B1023 B1033 B1034 B1035 B1049 B1050 B1051 B1052 B1054 B1055 B1056 B1057 B1065 B1066 B1067 B1068 B1070 B1071 B1072 B1073 B1081 B1082 B1083 B1084 B1086 B1087 B1088 B1089 B1113 B1114 B1115 B1118 B1119 B1120 B1129 B1130 B1131 B1132 B1134 B1135 B1136 B1137 B1145 B1146 B1147 B1148 B1150 B1151 B1152 B1153 B1177 B1178 B1179 B1180 B1182 B1183 B1184 B1185 B1193 B1194 B1195 B1196 B1198 B1199 B1200 B1201 B1209 B1210 B1211 B2013 B2112 B2113 B2114 B2115 B2117 B2120 B2126 B2128 B2190 B2191 B2192 B2193 B2194 B2205 B2552 B2590 C1101 C1102 C1103 C1104 C1105 C1106 C1107 C1108 C1109 C1110 C1111 C1113 C1115 C1116 C1120 C1121 C1122 C1123 C1124 C1125 C1126 C1127 C1130 C1131 C1132 C1133 C1136 C1140 C1142 C1143 C1144 C1145 C1146 C1155 C1156 C1160 C1163 C1164 C1165 C1166 C1167 C1170 C1178 C1179 C1181 C1184 C1189 C1704 C1705 C1706 C1707 C1708 C1709 C1710 C1711 C1712 C1713 C1714 C1715 C1716 C1717 C1718 C1719 C1720 C1721 C1722 C1723 C1724 C1725 C1726 C1727 C1729 C1735 C1801 C1802 C1803 C1804 C1805 C1806 C1807 C1808 P2A00 P2A03 P0011 P0021 P0031 P0032 P0037 P0038 P0051 P0052 P0057 P0058 P0075 P0081 P0101 P0102 P0103 P0112 P0113 P0116 P0117 P0118 P0122 P0123 P0125 P0127 P0128 P0130 P0131 P0132 P0133 P0137 P0138 P0139 P0150 P0151 P0152 P0153 P0157 P0158 P0159 P0171 P0172 P0174 P0175 P0181 P0182 P0183 P0222 P0223 P0300 P0301 P0302 P0303 P0304 P0305 P0306 P0307 P0308 P0327 P0328 P0332 P0333 P0335 P0340 P0420 P0430 P0441 P0442 P0443 P0444 P0445 P0447 P0448 P0451 P0452 P0453 P0455 P0456 P0460 P0461 P0462 P0463 P0500 P0506 P0507 P0550 P0603 P0605 P0607 P0615 P0643 P0700 P0705 P0717 P0720 P0725 P0731 P0732 P0733 P0734 P0735 P0740 P0744 P0745 P0850 P1140 P1145 P1148 P1168 P1211 P1212 P1217 P1220 P1225 P1226 P1421 P1550 P1551 P1552 P1553 P1554 P1564 P1572 P1574 P1610 P1611 P1612 P1614 P1615 P1705 P1710 P1721 P1730 P1731 P1752 P1757 P1762 P1767 P1772 P1774 P1805 P2100 P2101 P2103 P2118 P2119 P2122 P2123 P2127 P2128 P2135 P2138 U121A U121B U121C U121D U121E U121F U1000 U1001 U1010 U1200 U1201 U1204 U1205 U1206 U1207 U1216 U1217 U1218 U1219 U1220 U1240 U1243 U1244 U1248 U1250 U1255 U1256 U1258 U1300 U1310"

/** What the owner types in for a vehicle of their own. Pure, so it is tested on the computer. */
object CarRules {
    const val MAX_CUSTOM = 6
    private val NL = 10.toChar()
    private val TAB = 9.toChar()
    val SHAPES = listOf("qx56" to "SUV", "pickup" to "Pickup", "sedan" to "Car", "hatch" to "Hatchback", "van" to "Van")
    val PAINTS = listOf("White" to 0xFFF4F5F7, "Silver" to 0xFFB9BEC6, "Grey" to 0xFF6E747D, "Black" to 0xFF2B2D33, "Blue" to 0xFF34416F, "Red" to 0xFF9B2B2B, "Green" to 0xFF2F5A43, "Tan" to 0xFFB9A27C)

    /** A file-safe id for a new vehicle that no other vehicle has. */
    fun newId(name: String, taken: Set<String>): String {
        val base = "c-" + name.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(20).ifEmpty { "car" }
        var id = base; var n = 2
        while (id in taken) id = base + (n++)
        return id
    }

    fun cleanName(s: String) = s.filter { it >= ' ' }.trim().take(40)
    /** Tank in US gallons, economy in mpg, engine in litres: null when not a believable figure. */
    fun tank(gal: Float?) = gal?.takeIf { it in 3f..100f }
    fun mpg(v: Float?) = v?.takeIf { it in 4f..150f }
    fun litres(v: Float?) = v?.takeIf { it in 0.5f..10f }

    /** The darker shade used for a paint colour's shadows. */
    fun shade(argb: Long): Long = 0xFF000000 or ((((argb shr 16) and 0xFF) * 55 / 100) shl 16) or ((((argb shr 8) and 0xFF) * 55 / 100) shl 8) or ((argb and 0xFF) * 55 / 100)

    /** Whether a decoded VIN name ("2009 Nissan Armada") is this profile: the same model word, as a whole word. */
    fun sameModel(vinName: String, profile: String): Boolean {
        val model = profile.trim().substringAfterLast(' ').lowercase()
        return model.isNotEmpty() && vinName.lowercase().split(' ', '-').contains(model)
    }

    /** One vehicle to a line, fields apart by tabs (a name cannot hold either). Plain text so it is tested on the computer. */
    fun pack(cars: List<Car>): String = cars.joinToString(NL.toString()) { c -> listOf(c.id, c.name, c.colorName, c.tankGal, c.mpg, c.litres, c.shape, c.premium, c.confirmed, c.vinName).joinToString(TAB.toString()) }

    fun unpack(text: String?): List<Car> = (text ?: "").split(NL).mapNotNull { line ->
        val f = line.split(TAB)
        if (f.size != 9 && f.size != 10) return@mapNotNull null
        val id = f[0].takeIf { it.startsWith("c-") && it.length <= 40 && it.all { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '-' } } ?: return@mapNotNull null
        val name = cleanName(f[1]).ifEmpty { return@mapNotNull null }
        val sure = f[8] == "true"
        // a confirmed vehicle whose figures do not read back is no longer confirmed: its details are asked for again
        val t = tank(f[3].toFloatOrNull()); val m = mpg(f[4].toFloatOrNull()); val l = litres(f[5].toFloatOrNull())
        make(id, name, f[2], t ?: 20f, m ?: 20f, l ?: 3f, f[6], f[7] == "true", sure && t != null && m != null && l != null, cleanName(f.getOrElse(9) { "" }))
    }.distinctBy { it.id }.take(MAX_CUSTOM)

    fun make(id: String, name: String, paint: String, tankGal: Float, mpg: Float, litres: Float, shape: String, premium: Boolean, confirmed: Boolean, vinName: String = ""): Car {
        val p = PAINTS.firstOrNull { it.first == paint } ?: PAINTS[2]
        return Car(id, name, p.first, Color(p.second), Color(shade(p.second)), tankGal, mpg, redline = 6500, rpmMax = 8000, litres = litres,
            bank1Side = "bank 1 side", bank2Side = "bank 2 side", shape = if (SHAPES.any { it.first == shape }) shape else "qx56", rearClimate = false, premium = premium, custom = true, confirmed = confirmed, vinName = vinName)
    }
}

object Cars {
    /** Stands in until a vehicle is added or recognised. Nothing is worked out from its figures. */
    val GENERIC = CarRules.make("generic", "My vehicle", "Grey", 20f, 20f, 3f, "qx56", premium = false, confirmed = false)

    /** Vehicles the owner added on this tablet. */
    var custom by mutableStateOf(listOf<Car>())
        private set
    private var sp: android.content.SharedPreferences? = null

    fun init(ctx: android.content.Context) {
        if (sp != null) return
        sp = ctx.applicationContext.getSharedPreferences("otto_cars", android.content.Context.MODE_PRIVATE)
        custom = CarRules.unpack(sp!!.getString("cars", null))
    }

    /** Adds a vehicle or replaces the one with the same id. */
    fun put(c: Car) {
        custom = (custom.filter { it.id != c.id } + c).take(CarRules.MAX_CUSTOM)
        sp?.edit()?.putString("cars", CarRules.pack(custom))?.apply()
    }

    /** The owner's vehicles from a settings copy take the place of the list held now. */
    fun restore(text: String) {
        custom = CarRules.unpack(text)
        sp?.edit()?.putString("cars", CarRules.pack(custom))?.apply()
    }

    /** Takes a vehicle off the list. What was recorded in it stays on the tablet. */
    fun remove(id: String) {
        custom = custom.filter { it.id != id }
        sp?.edit()?.putString("cars", CarRules.pack(custom))?.apply()
        if (Prefs.car == id) { Prefs.car = GENERIC.id; Prefs.save() }
    }

    val list: List<Car> get() = custom + presets

    val presets = listOf(
        Car("qx56", "2012 Infiniti QX56", "White", Color(0xFFF4F5F7), Color(0xFFBFC3CA), tankGal = 26f, mpg = 16f, redline = 6400, rpmMax = 7000,
            bank1Side = "driver side", bank2Side = "passenger side"),
        Car("armada", "2009 Nissan Armada", "Dark blue", Color(0xFF34416F), Color(0xFF1B2342), tankGal = 28f, mpg = 15f, redline = 6000, rpmMax = 7000,
            // factory manual for this truck: 2009 Armada 2WD, 5.6 L VK56DE
            manualDtc = "https://charm.li/Nissan-Datsun/2009/Armada%202WD%20V8-5.6L%20%28VK56DE%29%20Flex%20Fuel/Repair%20and%20Diagnosis/A%20L%20L%20%20Diagnostic%20Trouble%20Codes%20%28%20DTC%20%29/Testing%20and%20Inspection/",
            manualCodes = ARMADA_MANUAL_CODES.split(' ').toSet(),
        ),
        // 3.5 L V6 mounted crossways: bank 1 is the row of cylinders against the firewall. Paint colour not given yet.
        Car("maxima", "2010 Nissan Maxima", "Grey", Color(0xFF8A9099), Color(0xFF50555D), tankGal = 20f, mpg = 22f, redline = 6600, rpmMax = 7000,
            litres = 3.5f, bank1Side = "firewall side", bank2Side = "radiator side", shape = "sedan", rearClimate = false),
        // the QX56's successor: same body, 5.6 L V8 and 7-speed automatic. Paint colour not given yet.
        Car("qx80", "2019 Infiniti QX80", "Mineral black", Color(0xFF2B2D33), Color(0xFF121317), tankGal = 26f, mpg = 16f, redline = 6400, rpmMax = 7000, shape = "qx56",
            bank1Side = "driver side", bank2Side = "passenger side"),
    )

    val current: Car get() = list.firstOrNull { it.id == Prefs.car } ?: GENERIC

    /**
     * Picks the profile from a decoded VIN name such as "2009 Nissan Armada". A vehicle Otto has no profile for is
     * added under the name the VIN gave, marked as needing its details, so its drives are kept apart from the start.
     */
    fun matchFromName(name: String) {
        val clean = CarRules.cleanName(name)
        if (clean.isEmpty()) return
        // a vehicle of the owner's own is known by what its VIN said, whatever it has been renamed to since
        val own = custom.firstOrNull { it.vinName.equals(clean, ignoreCase = true) } ?: custom.firstOrNull { it.vinName.isEmpty() && it.name.equals(clean, ignoreCase = true) }
        if (own != null && own.vinName.isEmpty()) put(CarRules.make(own.id, own.name, own.colorName, own.tankGal, own.mpg, own.litres, own.shape, own.premium, own.confirmed, clean))
        val hit = own ?: presets.firstOrNull { CarRules.sameModel(clean, it.name) }
            ?: if (custom.size >= CarRules.MAX_CUSTOM) return else CarRules.make(CarRules.newId(clean, (list.map { it.id } + GENERIC.id).toSet()), clean, "Grey", 20f, 20f, 3f, "qx56", premium = false, confirmed = false, vinName = clean).also { put(it); Moments.note = Moment("New vehicle: ${it.name}", "Open Settings, then Vehicle, to enter its details", Warn, holdMs = 12000) }
        if (Prefs.car != hit.id) { Prefs.car = hit.id; Prefs.save() }
    }

    /** Estimated range in km from fuel level, tank size and economy (trip average once there is enough of it). */
    fun rangeKm(): Double? {
        val pct = Obd.data.fuelPct ?: return null
        val c = current
        if (!c.confirmed && !Prefs.demo) return null
        val mpg = Fuel.mpgNow().first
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
