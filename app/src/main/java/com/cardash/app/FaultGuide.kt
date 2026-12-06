package com.cardash.app

enum class TestKind(val title: String, val blurb: String, /** can run for a code from any module, not just the engine */ val anyModule: Boolean = false) {
    FUEL_TRIM("Fuel trim test", "Compares total fuel trim on each bank at idle and at 2,500 rpm, and checks air flow against engine size. Separates a vacuum leak from a fuel-delivery or air-metering fault."),
    CATALYST("Converter test", "Watches both rear oxygen sensors at a steady 2,000–2,500 rpm. A working converter holds the rear sensor steady; a failed one lets it switch like the front sensor."),
    MISFIRE("Misfire test", "Reads the computer's misfire counters for each cylinder, the fuel mixture on each bank, battery voltage, the conditions the code set in and any other codes, then ranks the likely causes and names the next test."),
    WARMUP("Warm-up test", "Compares coolant temperature with how long the engine has been running. A good thermostat has the engine past 70 °C within about ten minutes."),
    EVAP("EVAP test", "Reads the computer's last leak-test and purge-flow results with their limits, and checks whether conditions allow the monitor to run again."),
    O2_HEATER("Sensor heater test", "Reads the computer's own heater test for the sensor this code names, with its limits, and compares it with the same sensor on the other bank."),
    BATTERY("Battery test", "Reads the battery at rest with the key on and the engine off, then the lowest voltage while you start the engine, then the voltage just after. A healthy battery rests at 12.4 V or more and holds about 9.6 V while cranking (less in the cold). Start with the engine off."),
    ALTERNATOR("Alternator test", "Reads charging voltage at idle, then at idle with the headlights, rear defrost and fan on high, then at 2,000 rpm with them still on. These trucks lower the voltage on purpose at light load, so only the readings under load are judged. Engine running, in Park."),
    IDLE("Idle and A/C test", "Reads idle speed and how much it wanders, then again after you switch the A/C on. A healthy engine idles steadily and holds its speed when the compressor loads it. Engine fully warm, in Park."),
    THROTTLE("Throttle sweep", "With the key on and the engine off, you press the pedal slowly to the floor and let it up. The throttle reading should rise and fall smoothly with no dropouts. Start with the engine off."),
    MAF("Air-flow sensor test", "Reads air flow at idle and at 2,500 rpm against what an engine this size should draw, then the peak on a quick blip of the throttle. Engine fully warm, in Park, A/C off."),
    READINESS("Emissions readiness", "Lists which of the engine computer's self-checks have finished since the codes were last cleared, whether the check-engine light is commanded on, and what is left before an inspection. Uses the last scan."),
    NETWORK("Network test", "Checks battery voltage, which modules answered the last scan and which ones logged a network code, to separate a past low-voltage event from a module that is offline.", true),
}

/** A possible cause and the check that confirms or rules it out. */
class Cause(val what: String, val check: String)

/** What to do about a code: likely causes in default order, and the live-data test that narrows them, if there is one. */
class Guide(val system: String, val causes: List<Cause>, val test: TestKind? = null)

private val LEAN = listOf(
    Cause("Vacuum leak (unmetered air)", "Smoke-test the intake. Check PCV hose, brake-booster hose, intake gaskets."),
    Cause("Air-flow sensor under-reading", "Compare g/s at idle to spec. Clean the sensor element; check the air filter and intake duct."),
    Cause("Low fuel delivery", "Fuel pressure at idle and under load. Filter, pump, regulator."),
    Cause("One bank only: injector or runner leak", "Compare bank trims. Injector balance test; inspect that bank's intake runners."),
    Cause("Exhaust leak ahead of the air-fuel sensor", "Listen cold for ticking at the manifold; check sensor and its wiring."),
)
private val RICH = listOf(
    Cause("Purge valve stuck open", "Pinch the purge line at idle and watch short-term trim recover."),
    Cause("Air-flow sensor over-reading", "Compare g/s at idle to spec; inspect for contamination."),
    Cause("Fuel pressure too high or leaking injector", "Fuel pressure and leak-down test; injector balance."),
    Cause("One bank only: injector leaking", "Compare bank trims; pull plugs on the rich bank."),
    Cause("Air-fuel sensor fault", "Check sensor response and heater circuit."),
)
private val CAT = listOf(
    Cause("Converter has lost oxygen storage", "Rear sensor switching at steady cruise confirms it. Replace the converter."),
    Cause("Fuelling fault upstream", "Fix any lean/rich code first: it can damage the converter and skew the test."),
    Cause("Exhaust leak near the rear sensor", "Inspect flanges and flex joints between the manifold and rear sensor."),
    Cause("Rear oxygen sensor fault", "Check that the sensor responds to a snap throttle; check heater circuit."),
    Cause("Misfire or oil/coolant contamination", "Check misfire history and oil consumption before fitting a new converter."),
)
private val MISFIRE = listOf(
    Cause("Ignition coil or spark plug", "Swap the coil to another cylinder and see if the misfire follows. Inspect the plug."),
    Cause("Injector", "Injector balance test or swap; listen with a stethoscope."),
    Cause("Vacuum leak at that cylinder", "Smoke-test; check the intake gasket near that runner."),
    Cause("Low compression", "Compression and leak-down test on the cylinder."),
)
private val EVAP = listOf(
    Cause("Fuel cap not sealing", "Inspect the seal, refit until it clicks, or replace the cap."),
    Cause("Vent control valve stuck", "Common on these trucks. Command it closed and check that it holds vacuum."),
    Cause("Purge valve leaking", "Should hold vacuum when off."),
    Cause("Cracked hose or canister", "Smoke-test the EVAP system."),
)
private val THERMOSTAT = listOf(
    Cause("Thermostat stuck open", "Coolant should reach about 80 °C within 10–15 minutes of driving. Replace if it does not."),
    Cause("Coolant temperature sensor reading low", "Compare to an infrared reading at the thermostat housing."),
    Cause("Low coolant level", "Check level cold; look for leaks."),
)
private val O2HEATER = listOf(
    Cause("Sensor heater open circuit", "Measure heater resistance at the sensor connector."),
    Cause("Fuse or wiring to the heater", "Check supply voltage at the connector with the engine running."),
    Cause("Engine computer driver", "Only after the sensor and wiring test good."),
)
private val MAF = listOf(
    Cause("Contaminated or failed air-flow sensor", "Compare g/s at idle to spec. Clean with sensor cleaner; replace if out of range."),
    Cause("Air leak between sensor and throttle", "Inspect the intake duct and clamps."),
    Cause("Wiring or connector", "Check supply, ground and signal at the sensor."),
)
private val NETWORK = listOf(
    Cause("Low battery voltage during cranking", "Very common for stored U1000-type codes. Check battery condition and terminals."),
    Cause("A module dropped off the network", "See which modules did not answer the scan; check their fuses and grounds."),
    Cause("CAN wiring or connector fault", "Measure about 60 ohms across the CAN pair at the diagnostic connector with the battery disconnected."),
)

fun guideFor(code: String): Guide = when {
    code in setOf("P0171", "P0174") -> Guide("Fuel control: lean", LEAN, TestKind.FUEL_TRIM)
    code in setOf("P0172", "P0175") -> Guide("Fuel control: rich", RICH, TestKind.FUEL_TRIM)
    code in setOf("P0420", "P0430") -> Guide("Catalytic converter efficiency", CAT, TestKind.CATALYST)
    code.startsWith("P030") -> Guide("Misfire", MISFIRE, TestKind.MISFIRE)
    code.startsWith("P044") || code.startsWith("P045") -> Guide("Evaporative emissions", EVAP, TestKind.EVAP)
    code in setOf("P0125", "P0128") -> Guide("Engine warm-up", THERMOSTAT, TestKind.WARMUP)
    code in setOf("P0030", "P0031", "P0032", "P0036", "P0037", "P0038", "P0050", "P0051", "P0052", "P0056", "P0057", "P0058", "P0135", "P0141", "P0155", "P0161") -> Guide("Oxygen sensor heater", O2HEATER, TestKind.O2_HEATER)
    code in setOf("P0100", "P0101", "P0102", "P0103") -> Guide("Air metering", MAF, TestKind.FUEL_TRIM)
    code.startsWith("U") -> Guide("Network communication", NETWORK, TestKind.NETWORK)
    else -> Guide(dtcMeaning(code), emptyList())
}

/** Nissan/Infiniti body and chassis codes seen on these trucks, in addition to the generic table. */
private val MAKER_TEXT = mapOf(
    "U1000" to "CAN communication line: a module missed messages",
    "P0030" to "Air-fuel sensor heater circuit (bank 1 sensor 1)",
    "P0031" to "Air-fuel sensor heater circuit low (bank 1 sensor 1)",
    "P0032" to "Air-fuel sensor heater circuit high (bank 1 sensor 1)",
    "P0036" to "Rear oxygen sensor heater circuit (bank 1 sensor 2)",
    "P0037" to "Rear oxygen sensor heater circuit low (bank 1 sensor 2)",
    "P0038" to "Rear oxygen sensor heater circuit high (bank 1 sensor 2)",
    "P0050" to "Air-fuel sensor heater circuit (bank 2 sensor 1)",
    "P0051" to "Air-fuel sensor heater circuit low (bank 2 sensor 1)",
    "P0052" to "Air-fuel sensor heater circuit high (bank 2 sensor 1)",
    "P0056" to "Rear oxygen sensor heater circuit (bank 2 sensor 2)",
    "P0057" to "Rear oxygen sensor heater circuit low (bank 2 sensor 2)",
    "P0058" to "Rear oxygen sensor heater circuit high (bank 2 sensor 2)",
    "U1001" to "CAN communication line fault",
    "C1729" to "Tire pressure: vehicle speed signal missing",
    "C1708" to "Tire pressure: no data from front-left sensor",
    "C1709" to "Tire pressure: no data from front-right sensor",
    "C1710" to "Tire pressure: no data from rear-right sensor",
    "C1711" to "Tire pressure: no data from rear-left sensor",
    "B2578" to "In-cabin temperature sensor circuit",
    "B2579" to "In-cabin temperature sensor circuit",
    "B257B" to "Ambient temperature sensor circuit",
    "B2581" to "Intake (evaporator) temperature sensor circuit",
    "B2630" to "Sunload sensor circuit",
    "B2631" to "Sunload sensor circuit",
)

/** Which side of the engine bay a bank is on, for the selected truck. */
fun bankSide(bank: Int): String = if (bank == 1) Cars.current.bank1Side else Cars.current.bank2Side

/** "bank 1" becomes "passenger-side bank 1", so nobody has to remember which is which. */
private fun withSides(text: String) = text.replace(Regex("[Bb]ank ([12])")) { m -> "${bankSide(m.groupValues[1].toInt()).replace(' ', '-')} bank ${m.groupValues[1]}" }

/** A code as the phone shows it: its meaning and the likely causes with their checks, worded for the vehicle it was read on. */
fun codeInWords(f: Fault): com.cardash.link.SnapCode =
    com.cardash.link.SnapCode(f.code, f.module, f.state, faultMeaning(f), guideFor(f.code).causes.map { com.cardash.link.SnapCause(it.what, it.check) })

/** Meaning of a code from any module. */
fun faultMeaning(f: Fault): String = withSides(rawMeaning(f))

private fun rawMeaning(f: Fault): String = MAKER_TEXT[f.code] ?: if (f.engine || f.code.startsWith("P")) dtcMeaning(f.code) else when (f.code[0]) {
    'C' -> "Chassis code set by ${f.module}: look it up in the service manual"
    'B' -> "Body code set by ${f.module}: look it up in the service manual"
    else -> "Network code set by ${f.module}"
}
