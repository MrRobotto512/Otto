package com.cardash.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.util.Locale

/** Settings, Vehicle: the vehicles this tablet knows, four to a page, and a way to add one of your own. */
@Composable
fun VehiclePicker() {
    var page by remember { mutableStateOf(0) }
    /** The vehicle being edited; a new one has an empty id. */
    var editing by remember { mutableStateOf<Car?>(null) }
    val all = Cars.list
    val pages = (all.size + 3) / 4
    if (page >= pages) page = pages - 1
    val room = Cars.custom.size < CarRules.MAX_CUSTOM
    // one line: what this is, the way to add a vehicle, and the pager once there are more than four
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // what Otto can read beyond standard OBD in the vehicle selected, or why a pack on this tablet was refused
        val pack = Packs.forCar(Cars.current)
        val bad = Packs.refused.firstOrNull()
        Text(
            when { bad != null -> "Pack refused: $bad"; pack != null -> "Vehicle pack in use: ${pack.name}"; else -> "No vehicle pack for the ${Cars.current.name}: standard OBD readings only." },
            fontSize = 15.sp, color = if (bad != null) Warn else Dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        // a vehicle with no pack can look in the shared library; a pack that was added to this tablet can be taken off again
        var finding by remember { mutableStateOf(false) }
        var removing by remember { mutableStateOf<Pack?>(null) }
        val addedPack = pack?.takeIf { p -> Packs.added.any { it.id == p.id } }
        if (pack == null && PackShare.exact(Cars.current.packName)) OutlinedButton({ finding = true }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { Text("Look for a pack", fontSize = 15.sp, maxLines = 1) }
        if (addedPack != null) OutlinedButton({ removing = addedPack }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) { Text("Remove pack", fontSize = 15.sp, maxLines = 1) }
        if (finding) FindPackDialog { finding = false }
        removing?.let { RemovePackDialog(it) { removing = null } }
        if (pages > 1) PagerBar(page, pages, modifier = Modifier.padding(bottom = 6.dp)) { page = it }
        Row(
            Modifier.clip(RoundedCornerShape(14.dp)).border(1.dp, if (room) Accent.copy(alpha = 0.6f) else Color(0xFF2A313B), RoundedCornerShape(14.dp))
                .clickable(enabled = room) { editing = CarRules.make("", Obd.vehicleName?.takeIf { n -> !Prefs.demo && Cars.list.none { it.name.equals(n, true) } } ?: "", "Grey", 0f, 0f, 0f, "qx56", premium = false, confirmed = false) }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, null, Modifier.size(22.dp), tint = if (room) Accent else Dim)
            Spacer(Modifier.width(8.dp))
            Text(if (room) "Add a vehicle" else "Six of your own is the limit", fontSize = 16.sp, color = if (room) Color.White else Dim, maxLines = 1)
        }
    }
    all.drop(page * 4).take(4).chunked(2).forEach { pair ->
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pair.forEach { c ->
                val sel = Prefs.car == c.id
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(if (sel) Color(0xFF12305E) else Card)
                        .clickable { Prefs.car = c.id; Prefs.save() }.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(c.body))
                    Spacer(Modifier.width(12.dp))
                    Text(c.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (!c.confirmed) Text("Needs details", fontSize = 12.sp, color = Warn, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
                    else Text("${c.tankGal.toInt()} gal", fontSize = 12.sp, color = Dim, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
                    if (sel) Icon(Icons.Filled.Check, "Selected", tint = Accent)
                    if (c.custom) Box(Modifier.padding(start = 6.dp).size(34.dp).clip(CircleShape).clickable { editing = c }, contentAlignment = Alignment.Center) { Icon(Icons.Filled.Edit, "Edit ${c.name}", Modifier.size(20.dp), tint = Dim) }
                }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    editing?.let { c -> VehicleEditor(c) { editing = null } }
}

/** The form for a vehicle of the owner's own. Nothing is saved until every figure is a believable one. */
@Composable
private fun VehicleEditor(car: Car, onClose: () -> Unit) {
    val new = car.id.isEmpty()
    val metric = !Prefs.imperial
    fun show(v: Float, digits: Int = 0) = if (v <= 0f) "" else String.format(Locale.US, "%.${digits}f", v)
    var name by remember { mutableStateOf(car.name) }
    // an unconfirmed vehicle's figures are placeholders, so its form starts empty
    var tank by remember { mutableStateOf(if (!car.confirmed) "" else show(if (metric) car.tankGal * 3.78541f else car.tankGal)) }
    var econ by remember { mutableStateOf(if (!car.confirmed) "" else show(if (metric) 235.215f / car.mpg else car.mpg, if (metric) 1 else 0)) }
    var litres by remember { mutableStateOf(if (!car.confirmed) "" else show(car.litres, 1)) }
    var shape by remember { mutableStateOf(car.shape) }
    var paint by remember { mutableStateOf(car.colorName) }
    var premium by remember { mutableStateOf(car.premium) }
    var sure by remember { mutableStateOf(false) }

    val tankGal = CarRules.tank(tank.toFloatOrNull()?.let { if (metric) it / 3.78541f else it })
    val mpg = CarRules.mpg(econ.toFloatOrNull()?.takeIf { it > 0f }?.let { if (metric) 235.215f / it else it })
    val eng = CarRules.litres(litres.toFloatOrNull())
    val cleanName = CarRules.cleanName(name)
    val taken = Cars.list.any { it.id != car.id && it.name.equals(cleanName, ignoreCase = true) }
    val ok = cleanName.isNotEmpty() && !taken && tankGal != null && mpg != null && eng != null

    Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.width(620.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF14181E)).border(1.dp, Color(0xFF2A313B), RoundedCornerShape(22.dp)).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (new) "Add a vehicle" else "Vehicle details", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name, for example 2016 Ford F-150") }, isError = taken)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val num = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                OutlinedTextField(tank, { tank = it.take(5) }, Modifier.weight(1f), singleLine = true, keyboardOptions = num, label = { Text(if (metric) "Tank, litres" else "Tank, gallons") }, isError = tank.isNotEmpty() && tankGal == null)
                OutlinedTextField(econ, { econ = it.take(5) }, Modifier.weight(1f), singleLine = true, keyboardOptions = num, label = { Text(if (metric) "Usual L/100 km" else "Usual mpg") }, isError = econ.isNotEmpty() && mpg == null)
                OutlinedTextField(litres, { litres = it.take(4) }, Modifier.weight(1f), singleLine = true, keyboardOptions = num, label = { Text("Engine, litres") }, isError = litres.isNotEmpty() && eng == null)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Drawn as", fontSize = 15.sp, color = Dim, modifier = Modifier.width(84.dp))
                CarRules.SHAPES.forEach { (id, label) -> Choice(label, shape == id) { shape = id } }
                Spacer(Modifier.width(8.dp))
                Text("Fuel", fontSize = 15.sp, color = Dim)
                Choice("Regular", !premium) { premium = false }
                Choice("Premium", premium) { premium = true }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Paint", fontSize = 15.sp, color = Dim, modifier = Modifier.width(84.dp))
                CarRules.PAINTS.forEach { (label, argb) ->
                    Box(Modifier.size(40.dp).clip(CircleShape).background(Color(argb)).border(if (paint == label) 3.dp else 1.dp, if (paint == label) Accent else Color(0xFF3A424E), CircleShape).clickable { paint = label })
                }
            }
            Text(
                when {
                    taken -> "Another vehicle already has that name."
                    !ok -> "Otto works out range, fuel cost and the air-flow check from these. All three figures are needed; the owner's manual has them."
                    else -> "Range, fuel cost and the air-flow check for this vehicle use these figures."
                },
                fontSize = 14.sp, color = if (taken) Warn else Dim,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!new) {
                    if (sure) Button({ Cars.remove(car.id); onClose() }, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) { Text("Yes, remove it", fontSize = 16.sp) }
                    else OutlinedButton({ sure = true }, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) { Text("Remove", fontSize = 16.sp) }
                    if (sure) Text("Its recorded drives stay on the tablet.", fontSize = 13.sp, color = Dim)
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClose, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp)) { Text("Cancel", fontSize = 16.sp) }
                Button({
                    val id = if (new) CarRules.newId(cleanName, (Cars.list.map { it.id } + Cars.GENERIC.id).toSet()) else car.id
                    Cars.put(CarRules.make(id, cleanName, paint, tankGal!!, mpg!!, eng!!, shape, premium, confirmed = true, vinName = car.vinName))
                    if (new) { Prefs.car = id; Prefs.save() }
                    onClose()
                }, enabled = ok, contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) { Text("Save", fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun Choice(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 15.sp, color = if (on) Color.White else Dim, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) Color(0xFF12305E) else Color.Transparent).border(1.dp, if (on) Accent else Color(0xFF2A313B), RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
    )
}
