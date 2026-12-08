# Health and diagnostics: the check list

This is the written list of everything the app checks about a vehicle, as the code stands on 2026-12-04. It is the
reference the code must follow: a check is changed here first, then in code.

## How to read it

**Proof** says how far a limit can be trusted:

| Mark | Meaning |
|---|---|
| **Truck** | Seen to behave correctly on the real vehicle, for both the healthy and the faulty case |
| **Half** | Seen on the real vehicle for one case only (usually healthy) |
| **Source** | The limit comes from a named document for this vehicle or its maker, not yet seen on the vehicle |
| **Generic** | General workshop practice, written from memory. Not tied to this vehicle. Unproven |
| **+Replay** | Added to any mark: the rule is run against a made-up drive with that fault, and against a similar harmless drive, every time the tests run. This proves the code does what this list says. It does not prove the limit is right for the vehicle |

**Level** is what the driver is told: 0 = keep an eye on it (Health trends only, no banner), 1 = have it checked this
week (banner at start-up), 2 = deal with it before driving far (banner, always spoken).

**Rule going forward:** a check whose proof is *Generic* may show at level 0 and in the history, but must not raise a
level 1 or 2 banner until it is at least *Source* or *Half*. Section 7 lists the checks that break this rule today.

Terms: *typical* = the middle value over a drive. *Recent* = the middle of the last 3 drives. *Normal* = the middle of
all earlier drives, once there are at least 5 of them. A drive counts once the engine has run 5 minutes.

## Replaying drives on the computer

`gradle testDebugUnitTest` runs the real check code on the PC against made-up drives and against every real drive in
`cardash/recordings` (copied from the tablet with `tools/pull-drives.ps1`; that folder is not published). What each
real drive raised is written to `app/build/replay-report.txt`. The tests are in
`app/src/test/java/com/cardash/app/HealthChecksTest.kt`; each test name is one promise from this list.

Covered by replay today: healthy truck with lowered charging voltage raises nothing; weak alternator; alternator
failing on the road; short voltage dip; resting at 12.7 V; overheating; a hot day at 108 °C; a short sensor spike;
check-engine light coming on; unproven limits stay notes; the warning history closing an entry.
A recorded drive is replayed at the times written in the file. The tablet manages a reading about every 2.2 seconds,
not every second, and the transmission checks need them about half a second apart (live, they see each value as it
arrives). So replay leaves the transmission checks out of any recording with readings more than 1.2 seconds apart,
and says so in the report. On the drive of 2026-12-04 replay then raised exactly what the tablet raised.

Not covered yet: transmission flare, slip and lock-up (recordings are too coarse, see above), fuel fill detection, door open,
drift against the vehicle's own normal, service intervals, the Fault finder.

## 1. Live checks (while driving)

| Check | Reads | Rule | Level | Saved | Proof |
|---|---|---|---|---|---|
| Engine overheating | Coolant temperature | 110 °C (230 °F) or more for 10 s | 2 | Event with readings | Generic +Replay |
| Battery not charging | Battery voltage, engine running | Under 12.5 V for 2 min, after the first minute | 2 | Event with readings | Generic +Replay. Lower than the old 12.8 V after the false alarm of 2026-12-04. Fired on the truck on 2026-12-04 (12.1 V, stopped, 13 minutes in); whether that was a true alarm waits on a meter at the battery |
| Check-engine light came on | Light state from the engine computer | Off, then on, during a drive | 1 | Event with readings | Generic +Replay; the light state itself is read exactly |
| Door open on the move | Body computer door switches, speed | Any door open above 8 km/h for 3 s | 2 | Not saved | Half: all four doors and the tailgate decoded on the Armada from its own recordings (+Replay for the decoding); the hood has no switch found. The warning itself has not been seen on the truck |
| Transmission slip at steady load | Engine speed against road speed | 12% above the locked speed for 3 s, steady speed and throttle, over 50 km/h, 3rd gear or higher | Event only | Event with readings | Generic. Depends on the gear table and measured top-gear ratio |
| Upshift flare | Engine speed against road speed just before an upshift | Jump of more than 8% of locked speed with throttle steady | Event only | Event with readings | Half: one flare caught on the Armada; not yet compared with the transmission computer's own slip figure |

**How a warning is shown.** Otto gives it: his card drops in at the top of the screen in the warning's colour, with
the same title, the same advice and the same Details and Dismiss buttons as before. Level 0 beats once, level 1 five
times, and level 2 keeps beating with the edges of the screen lit until it is dismissed (levels 0 and 1 take
themselves away after 45 s, level 2 never does). With the card showing, saying only "details" or "dismiss" (or
"okay", "got it") to Otto does what the buttons do; anything longer is treated as an ordinary request. Hiding the
card clears nothing on the truck and does not stop the warning being saved. Which warnings are raised, when, and
what is spoken are unchanged.

### 1a. Fuel: low-fuel stop and trip cost

These are estimates and are always worded as estimates. They never hide or change a reading.

| Check | Reads | Rule | Level | Saved | Proof |
|---|---|---|---|---|---|
| Low fuel | Fuel gauge from the engine computer | Under 12% for 20 s in a row (the gauge moves with the fuel sloshing) | 1 | Not saved | Generic. The rule is tested on the computer; the warning has not been seen on a truck |
| Not enough fuel for this route | Range estimate, distance left on the route | A route is under way and the range estimate is less than 1.1 times the distance left, for 20 s | 1 | Not saved | Generic. The range is an estimate (below), so this can be early or late |

What each warning does: it looks up gas stations around the truck's position (the map service and OpenStreetMap, the
same search as "find gas station"), names the nearest ones with their straight-line distance, and offers "take me to
gas". The position is sent to those two services to do this. With no connection or no GPS fix it gives the warning
without stations. Once per key-on each.

**Fuel prices at stations are not known.** The map service returned no prices for stations with this account
(checked 2026-12-04), so stations are ranked by distance only and nothing is said about which is cheaper.

How the figures are worked out:

- **Economy used**: this trip's own average once the trip computer has more than 8 km and 0.3 L behind it; before
  that, the vehicle's usual figure from its profile (Armada 15 mpg, QX56 16 mpg). Held between 5 and 40 mpg.
- **Range estimate**: gauge % × tank size × economy used.
- **Trip fuel**: route distance ÷ economy used.
- **Trip cost**: trip fuel × the gas price **the driver has set** (Settings → Map, or "regular gas is 2.65" to
  Otto). There is one price for regular and one for premium, and each vehicle is costed at the grade in its profile
  (both the Armada and the QX56 take premium) unless the driver has said regular is in the tank (Settings → Map, or
  "we filled up with regular" to Otto), which stays until it is switched back. With no price set for that grade, only the gallons are given.
- **Tolls**: the route says whether it uses a toll road. What the toll costs is not known and is never included in
  the cost.

## 2. Start-up checks from recent drives (fixed limits)

| Check | Reads | Rule | Level | Proof |
|---|---|---|---|---|
| Battery not being charged | Typical and highest running voltage | Typical under 12.8 V and highest under 13.3 V (or not known) | 2 | Generic |
| Charging is weak | Same | Typical under 13.3 V and highest under 13.8 V | 1 | Source for the idea (Nissan says the computer lowers voltage on purpose); the 13.8 V figure is Generic. +Replay |
| Charging low, not judged | Same | Typical under 13.3 V, highest not recorded yet | 0 | n/a (a holding note) |
| Charging low, alternator working | Same | Typical under 13.3 V, highest 13.8 V or more | 0 | Generic |
| Charging too high | Typical running voltage | Over 15.1 V | 0 (was 1) | Generic. Nissan gives a control range up to 15.6 V for one model; needs this truck's figure |
| Battery low before starting | Voltage, key on, engine off (shown as "Battery, key on"; it is not a resting voltage, the key-on loads are drawing) | Under 11.9 V | 0 (was 1) | Generic |
| Battery a little low | Same | Under 12.2 V | 0 | Generic |
| Engine running hot | Typical coolant once warm (after 15 min) | Over 106 °C | 0 (was 2) | Generic |
| Engine never warms up | Same | Under 74 °C | 0 (was 1) | Generic |
| Fuel mixture far off | Long-term fuel trim, each bank | 20% or more either way | 0 (was 1) | Generic |
| Fuel mixture drifting | Same | 10% or more either way | 0 | Generic |
| Banks disagree | Both trims | 9 points apart, each under 10% | 0 | Generic |
| Transmission slipped or flared | Events from section 1 | Any in the last 3 drives; 3 or more | 0; 1 | Generic |
| Service overdue / due soon | Logbook, tablet's distance and hours | 110% / 90% of the interval used | 0 / 0 (overdue was 1) | Intervals are Generic, not from each vehicle's maintenance schedule |
| Check-engine light is on | Light state at start-up | On, or codes stored | 1 | Exact reading |

**Where voltage is read.** The charging and battery checks, the Battery tiles and each drive's kept voltages use
the engine computer's own battery voltage (standard reading 42) whenever it answers, and fall back to the adapter's
reading at the diagnostic port only when it does not. Reason, measured 2026-12-06 from the recordings, engine
running, both figures on the same row:

| Vehicle | Drives | Adapter, typical | Engine computer, typical | Difference |
|---|---|---|---|---|
| 2009 Armada | 9 | 12.6 to 13.3 V | 13.4 to 14.0 V | +0.72 to +0.86 V |
| 2012 QX56 | 3 | 13.1 to 13.2 V | 13.8 to 13.9 V | +0.72 to +0.74 V |

The adapter read about three quarters of a volt low on every drive of both trucks, which is what made a normally
charging QX56 (13.8 V, peaks of 14.0 V) show as "Charging is weak" at 13.1 V. The limits themselves are unchanged.
The "Battery not charging" alarm of 2026-12-04 fired at 12.1 V on the adapter, before the engine computer's figure
was recorded; by this difference it was probably near 12.9 V and a false alarm, but that drive cannot prove it.
Each drive record says which source its voltages came from. Once a vehicle has any drive with the engine
computer's voltage, the charging and battery findings and the three voltage trends use only those drives, so the
two sources are never averaged together; the older drives stay in the Drives list as recorded. History says
"engine computer" or "diagnostic port" to match. The battery and alternator tests in Faults still use the
adapter's reading, because the engine computer may not answer while the starter turns. A meter at the battery
is still the confirmation either way.
"Battery, key on" is the reading with the key on before the engine starts; it was called "Battery at rest", which
it is not.

## 3. Start-up checks against the vehicle's own normal

All level 0. All need 5 earlier drives plus 3 recent ones.

| Check | Change that triggers it | Proof |
|---|---|---|
| Charging voltage has dropped | 0.4 V lower | Generic. Weak on a truck that varies voltage on purpose |
| Battery resting lower | 0.3 V lower | Generic |
| Running warmer or cooler | 6 °C either way | Generic |
| Fuel trim shifted (each bank) | 6 points | Generic |
| Idling faster or slower | 80 rpm | Generic |

Warm-up time is recorded and shown, but nothing checks it yet.

## 4. Transmission page (since the app started, not kept)

| Check | Rule | Proof |
|---|---|---|
| Top gear at 60 mph | Measured cruise rpm fits one of the known axle ratios within 3% | Half on the Armada |
| Lock-up at cruise | Locked for 70% or more of steady highway cruise = good; under 30% = bad | Generic |
| Flare on upshifts | 1 = marginal, 2 or more = bad | Generic |
| Slip at steady load | 1–2 = marginal, 3 or more = bad | Generic |

### 4a. Shifting panel (Drivetrain section, "Now")

On a vehicle whose pack has a Transmission page with confirmed solenoid currents (today the QX56 only), the Now
panel is built around shifting instead of engine figures. It judges nothing and raises no warning.

- **Gear, converter lock and slip** are calculated from engine speed and road speed, as in the table above.
- The last shift is not repeated here: Recent shifts is the panel beside it.
- **Solenoid current**: one straight bar per solenoid (line pressure, converter clutch, low brake, front brake,
  high/low reverse, input clutch, direct clutch, 2-3-4-6 brake). The bar and the number are the current the
  transmission computer reports as measured, in amps, on a fixed 0 to 1 A scale; a tick marks the current it
  commands. Nothing says "applied" or "released": whether a given solenoid applies its clutch at high or at low
  current has not been confirmed on this transmission, so the panel shows the current and stops there.
- **Line pressure target** is the computer's own target in kPa (psi with imperial units), as read. It is a target,
  not a measured pressure; this transmission reports no measured line pressure.
- The note that gear ratios and tire size are factory figures is left off this panel for room; the page's
  heading already says the gear is calculated from engine speed and road speed.
- **Fluid temperature** is shown as the sensor's voltage only. The pack has a candidate for degrees but it is not
  confirmed, so no temperature is shown until a recording with the scan tool's temperature beside it (cold and
  warm) confirms the conversion.
- **Requests**: the same single read request the Performance section uses (5g), to the page the pack names, each
  round while the Drivetrain section is open and not otherwise. When both sections' pages are the same it is read
  once. Five rounds without an answer end it until the next connection, and the panel says so.

## 5. Fault finder (parked tests, run by hand)

Limits shown on screen with each test: fuel trim within ±8%; air-flow at idle inside a per-engine range; rear oxygen
sensor swing under 0.25 V; misfire counters at 0; idle swing under 100 rpm; coolant 75 °C or more after 10 min;
oxygen sensor signal 0.1–0.9 V; battery running 12.5 V or more (marginal below; was 13.2 V); lowest voltage in the last minute above 11 V; every
module answering. All Generic except the computer's own pass/fail test results (heater and leak tests), which are
reported exactly as the computer gives them.

### 5b. Battery test and alternator test (Fault finder, Tests tab)

Run by hand at any time; no fault code is needed. Both judge voltage only: neither measures current, so neither is a
capacity test, and every verdict says so. Every verdict also says that the reading is taken at the diagnostic plug,
which can sit a few tenths under the battery posts (problem 10), so a borderline result wants a meter. While either
test runs the app reads only engine speed and voltage, several times a second, so a cranking dip of about a second
is seen; the very first instant of the starter's draw is not. Each finished test is saved in the Events list with
its figures. The rules are in `Electrical.kt`, which has no other job, and every row below is a test in
`ElectricalTest.kt`. All limits are Generic +Replay: workshop practice, not either vehicle's manual.

**Battery test.** Key on, engine off (30 readings); then "start the engine now" (lowest reading until the engine has
run above 400 rpm for six readings, or one minute); then 30 readings running.

| What is seen | Verdict |
|---|---|
| Rest under 12.2 V | Discharged. Not judged on its cranking: charge fully, rest an hour, test again |
| Rest 12.2 to 12.4 V, cranking fine | Partly charged: run the alternator test |
| Lowest while cranking at or above the limit | Pass |
| Up to 0.6 V under the limit | Weak |
| More than 0.6 V under the limit | Fails under load |
| Just after starting, not 0.3 V above rest | Added note: run the alternator test |
| Engine start not seen | Verdict on rest only, and says the load part did not run |

The cranking limit follows the outside temperature when the weather is known: 9.6 V at 21 °C or warmer (and when not
known), 9.4 V from 10 °C, 9.1 V from -1 °C, 8.9 V from -7 °C, 8.7 V from -12 °C, 8.5 V colder.

**Alternator test.** At idle in Park with everything off (40 readings); at idle after switching on headlights, rear
defrost and the fan on high (90 readings, the last 40 used); holding 2,000 rpm with them still on (60 readings, the
last 40 used). The app cannot tell whether the loads were switched on, and says so.

| What is seen | Verdict |
|---|---|
| Any reading over 15.6 V | Overcharging |
| 2,000 rpm with loads under 12.6 V | Not charging |
| 2,000 rpm with loads under 13.0 V | Not keeping up |
| 2,000 rpm with loads under 13.5 V | Weak |
| Any reading over 15.1 V | On the high side, not a failure |
| 13.5 V or more at 2,000 rpm, under 12.6 V at idle with loads | Low output at idle |
| 13.5 V or more at 2,000 rpm, 12.6 V or more at idle with loads | Pass |
| Voltage moving more than 0.5 V while held at 2,000 rpm | Added note: slipping belt or failed diode |

The figure at idle with the loads off is shown but never judged, because these trucks lower the voltage on purpose
at light load. Switching the loads on is what makes the truck ask for full charging, which is why the test does it.

**Also on the Tests tab, unchanged:** the fuel trim, warm-up and network tests, which could already be run from a
code and can now be run without one.

### 5c. Idle, throttle, air-flow and readiness tests (Fault finder, Tests tab)

Run by hand, no fault code needed. The rules are in `EngineTests.kt`, which has no other job, and every row below is
a test in `EngineTestsTest.kt`. All limits are Generic +Replay: workshop practice, not either vehicle's manual. Each
finished test is saved in the Events list with its figures. None has been run on a truck yet.

**Idle and A/C test.** Warm, in Park: 40 readings with the A/C off, then 70 after switching it on (the last 45
used). First match wins.

| What is seen | Verdict |
|---|---|
| A/C off, idle moving more than 150 rpm | Unsteady before any load: vacuum leak, throttle body or misfire |
| Body computer never reports the compressor asked for (Armada only; not read on the QX56) | Load step proves nothing |
| A/C on, lowest under 450 rpm | Nearly stalls under load |
| A/C on, average more than 100 rpm under the A/C-off idle | Sags under load |
| A/C on only, moving more than 150 rpm | Hunts under load |
| Steady, but outside 500 to 900 rpm | Idle speed off |
| Moving 100 to 150 rpm | A little unsteady |
| None of these | Pass |
| Battery under 12.5 V with the A/C on | Added note: run the alternator test |

**Throttle sweep.** Key on, engine off: 15 readings foot off, then 12 seconds while the pedal goes slowly down and
up. Only engine speed and throttle are read, several times a second.

| What is seen | Verdict |
|---|---|
| No throttle reading | Cannot be run |
| Reading moves less than 10 points | Not judged: pedal not pressed, or this truck keeps its throttle shut with the engine off |
| A reading more than 12 points below both its neighbours | Dropout: worn sensor or loose connector |
| Smooth, top under 75% | Not opening fully |
| Smooth, foot-off over 30% | Closed position high |
| None of these | Pass |

Whether either truck opens its throttle with the engine off is not known until this is run on it.

**Air-flow sensor test.** Warm, in Park, A/C off: 30 readings at idle, 30 at 2,500 rpm, then the peak over 8 seconds
with one quick blip. Only engine speed and air flow are read.

| What is seen | Verdict |
|---|---|
| Idle air flow under 0.8 g/s per litre of engine | Reads low (failed under 0.68) |
| Idle air flow over 1.4 g/s per litre | Reads high (failed over 1.68) |
| At 2,500 rpm, under 1.6 times idle | Not following air flow |
| At 2,500 rpm, 1.6 to 2 times idle | Rises less than expected |
| None of these | Pass |

The idle range is the one the fuel trim test already used. The blip peak is shown and never judged: there is no
figure for it worth trusting on a parked engine.

**Emissions readiness.** From the last scan: the light, the engine's codes and its readiness monitors.

| What is seen | Verdict |
|---|---|
| Monitors not reported | Not judged |
| Check-engine light commanded on | Not ready |
| Two or more monitors unfinished | Not ready, with the drive that finishes them |
| One unfinished | Nearly ready; most states allow one on 2001 and newer |
| All finished, light off, a code held | Finished, but look at the code |
| All finished, light off, no codes | Ready |

The app does not know any state's inspection rule and says to check it.

### 5d. Climate page (Armada): what is shown and where it comes from

Listen-only. Every few seconds (more often while the Climate page is open) the adapter listens for a quarter of a
second for the two messages the climate computer broadcasts, 54A and 54B, and then goes back to its normal
readings. Nothing is sent to the vehicle for this. Found on the truck on 2026-12-05 (checklist C12).

| Shown | From | Rule |
|---|---|---|
| Driver and passenger set temperature | 54A bytes 4 and 5 | Only when byte 3 says degrees F (0x80) and the figure is 60 to 90; otherwise a dash |
| Air direction | 54B byte 1, lower seven bits | 04 face, 08 face and feet, 0C feet, 10 feet and windshield, 34 windshield; any other value shows nothing |
| Auto | 54B byte 1, top bit | Seen once on the truck, and as documented for the related Pathfinder; to be checked (C14) |
| A/C | 54B byte 0, bits 0x18 | Both set = on, both clear = off; anything else (as in windshield defrost) shows nothing |
| Off | 54B byte 0, top bit | |
| Dual | 54B byte 3, top two bits | Both set = on, both clear = off. Worked out from the passenger temperature following the driver or not; to be checked (C14) |
| Fan speed | 54B byte 2 | Recorded stepping lowest to highest: 02 04 06 08 0A 0C 0E for the dash's 1 to 7 bars. Odd values (the automatic setting uses them) show as the higher bar; above 0E shows nothing |
| Recirculate | 54B byte 3, lower six bits | 12 = on, 24 = off, anything else nothing. 24 is what windshield defrost reported, which always takes outside air; the light itself is still to be checked (C14) |
| Air moving | 54B byte 2 above zero and not off | |
| Rear temperature dial | Climate module page 21 02, byte 11 | **Asked for, not listened for**: Otto sends the climate module the read request the Bus recorder already uses, every few seconds (more often with the Climate page open). Nothing is written. 00 at full cold, FF at full hot, about 7D in the middle, recorded 2026-12-05 in one sweep of the dial. Shown as a position on a cold-to-hot bar, not as degrees: the dial has no numbers. No pop-up for it. After five unanswered requests it is not asked again until reconnect |
| Rear window defrost | 35D byte 0, bits 0x06 | Both set = on, both clear = off. Recorded 2026-12-05 with the button worked on, off, on, off. Listened for on every third listen, so it can lag the others by a few seconds |

**Pop-up.** When a setting changes and the Climate page is not open, a small panel at the top of the screen says
what changed (for example "Fan 4" or "Driver 68°") over a line with the rest of the settings, for four seconds
after the last change; tapping it opens the Climate page. A change is a value that was read before and reads
differently now: the first reading after connecting shows nothing. While Auto is on, the fan, air direction and
A/C moving by themselves show nothing, since no control was touched. After a change the adapter listens more
often for fifteen seconds so the next press shows quickly. Away from the Climate page a change can take about
five seconds to show.

Left out on purpose until checked on the truck: the outside
temperature in 54A, and the rear fan and rear air direction (working them changed nothing on the network in a recording of
everything on 2026-12-05, and nothing clear on page 21 02; the module's other pages have not been looked at). If neither message is heard three times running, the
page goes back to dashes rather than showing old settings. If the engine readings stop answering after a listen,
the listening is switched off until Otto is restarted and the adapter is reconnected.

### 5a. Misfire investigation (part of the Fault finder misfire test)

The test cannot prove a cause. It ranks the likely groups from the evidence below, gives the reason for each, and
names the next physical test. It always says what it cannot see: compression, plug condition, coil strength, fuel
pressure. The rules are in `Misfire.kt`, which has no other job, and every row below is a replay test in
`MisfireTest.kt`. All limits are Generic +Replay: the code is proven to follow this table; the table itself is
workshop practice, not this vehicle's manual, and no real misfire has been seen on either vehicle yet.

**Evidence used**

| Evidence | From |
|---|---|
| Which cylinders have counted misfires (this drive, and the ten-drive average) | The engine computer's own counters. If it does not report them, the cylinder named by the code (P0301–P0308) |
| Fuel mixture correction on each bank at idle, and at 2,500 rpm when idle is lean | Short plus long fuel trim, measured during the test. Lean = +8% or more; rich = -8% or more |
| Conditions when the code set | Freeze frame: coolant, engine speed, load |
| Lowest battery voltage during the test | Live reading |
| Other codes stored with it | The last scan |
| Idle steadiness | Engine speed swing over the idle sample |

Odd cylinders are bank 1, even are bank 2 (true for both vehicles' V8).

**Rules, most specific first.** Each adds weight to a cause; the heaviest is named first.

| What is seen | Leads with | Next test it gives |
|---|---|---|
| A coil circuit code (P0351–P0358) for a missing cylinder | That coil or its wiring | Check the coil connector and wiring, then swap the coil |
| An injector circuit code (P0201–P0208) for a missing cylinder | That injector or its wiring | Check the injector connector and resistance |
| A crank or cam sensor code (P0335, P0340, P0345) | The sensor signal, before any cylinder part | Follow that code first |
| One cylinder, its bank's mixture in range | Coil or plug on that cylinder | Swap the coil with a neighbour and see if the count moves |
| One cylinder, its bank lean and the other bank not | Injector on that cylinder, or an intake leak at its runner | Injector balance or swap; smoke-test that runner |
| Two neighbouring cylinders on one bank, mixture in range | Coil or plug still first, but compression is raised to second | Compression test on both: a gasket failed between neighbours shows this way |
| Several cylinders, both banks lean at idle, much less lean (6 points or more) at 2,500 rpm | Vacuum leak | Smoke-test the intake, PCV and brake-booster hose |
| Several cylinders, both banks lean at idle and still lean at 2,500 rpm | Fuel delivery or air metering | Fuel pressure under load, then the air-flow sensor |
| Several cylinders, lean, no 2,500 rpm reading | A shared lean cause, not yet split | Run the Fuel trim test |
| Several cylinders, one bank only, that bank lean | Intake leak or fuel supply on that bank | Smoke-test that bank's intake |
| Several cylinders, mixture in range | Worn plugs or aged coils | Pull and inspect the plugs |
| Any bank rich (-8% or more) with misfires | Too much fuel: leaking injector or purge valve | Fuel trim test |
| Lowest voltage under 12.0 V with the engine running | Adds "low system voltage weakens the spark" as a cause to fix first when several cylinders miss with mixture in range; otherwise listed as contributing | Fix charging, then re-test |
| Nothing counted now and no cylinder named | Not present now | Recreate the freeze-frame conditions, then re-run |

**Conditions from the freeze frame** adjust the order and are always shown:

| Set when | Effect |
|---|---|
| Cold (coolant under 50 °C) | Raises injector and plug; mentions an intake gasket that seals once warm |
| High load (60% or more) or over 3,000 rpm | Raises coil (spark breaks down under load) and fuel delivery |
| At idle (under 1,000 rpm) | Raises vacuum leak and injector |

**Not built yet:** remembering a coil swap and judging afterwards whether the misfire followed the coil; using wet
weather. (Watching the counters during every drive is built: section 5h.)

## 6. What is saved, and where

| Record | Kept | Holds |
|---|---|---|
| Drives | Last 300 | One summary per drive: typical and highest voltage, rest voltage, warm temperature, both trims, idle speed, warm-up time, code count, flare and slip counts |
| Warning history | Last 400 | Every start-up finding: first and last reported, start-up count, first and latest wording, date it stopped |
| Events | Last 300 | Live warnings, flares, slips and link failures with the readings at that moment |
| Fuel, service, repairs | All | Fill-ups, logged jobs, before/after comparison for repairs |

| Misfire watch | Last 40 drives | Per drive and cylinder: the engine computer's own misfire count, and the part of it seen building up split by what the engine was mostly doing (`files/misfire.json`). No positions |
| Full drive recordings | Up to 300 MB, oldest dropped | Every engine reading once a second, plus what the climate system reports where the vehicle gives it (cabin and outside temperature, sunlight each side, set temperatures, fan), one text file per drive (`files/drives/<vehicle>-<date>-<time>.csv`), with a note at each event. No positions. Drives under two minutes are not kept |

Full recording started on 2026-12-04. Earlier drives exist only as summaries.

The first real recording (2026-12-04, 27 minutes) holds a reading about every 2.2 seconds, not every second, with
longer gaps while the bus recorder was using the adapter. Since version 2 of the file each reading also holds the
battery voltage as the engine computer measures it (`ecuVolts`), beside the adapter's own reading at the plug
(`voltage`), which every charging check uses and which may sit a few tenths low. Whether the Armada answers that
request is not known yet.

## 7. Problems this list exposes

1. **Almost every limit is Generic.** Only the charging idea has a maker's document behind it. Each needs either the
   vehicle's service-manual figure or enough recorded drives to set it from the vehicle itself.
2. **Fixed 2026-12-04.** Six banners rested on Generic limits (engine running hot, never warms up, fuel mixture far
   off, battery low before starting, charging too high, service overdue). All are now level 0 until proven. Still
   banners on Generic limits by choice: the two live alarms (overheating, not charging) and three or more
   transmission flares or slips in the last 3 drives.
3. **Fixed 2026-12-04.** The Fault finder called under 13.2 V running "marginal" and under 12.8 V "bad". It now
   marks only under 12.5 V, as marginal.
4. **Partly fixed 2026-12-04.** Two live alarms have never fired on the truck (overheating, not charging). Both now
   fire correctly on made-up fault drives in replay. Their limits are still Generic.
5. **Limits are the same for every vehicle.** Nothing is stored per vehicle except gearing, tank size and redline.
   With two vehicles now and more planned, each limit needs a per-vehicle value with its own proof mark.
6. **Trends compare typical values only.** A fault that shows for a minute of a long drive disappears in the middle
   value.
7. **Transmission page counts are lost at restart**, though the events themselves are kept.
8. **Door-open warnings are not saved.**
9. **Readings are 2.2 seconds apart, not one.** Found 2026-12-04. The recording is coarser than this list said, and
   the transmission checks, which compare engine speed with road speed, work from values read at slightly different
   moments. The reading loop needs speeding up or the checks need to allow for it.
10. **Charging on the Armada is unresolved.** On 2026-12-04 the voltage at the plug never passed 13.1 V in 27
    minutes and sat at 12.1 to 12.3 V for ten of them. Either the truck is undercharging or the adapter reads low.
    The warnings stay as they are until a meter at the battery settles which.
    **Half settled 2026-12-05.** A mechanic tested the charging system: everything passed, peak charging voltage
    14.08 V. So the alternator and battery are sound, and the "not charging" alarm of 2026-12-04 was a false one.
    Still not known: why Otto saw no more than 13.1 V. Either the adapter reads low, or the truck's computer holds
    the voltage down at light load and Otto never saw it ask for full charging. Otto's alternator test (loads on,
    2,000 rpm) should show about 14 V if the adapter is honest; if it shows about 13 V, the adapter reads roughly
    a volt low and every charging limit needs that allowance on this truck. No limit has been changed yet.

### 5e. All readings (Vehicle page) and the QX56 climate sensors

The **All readings** list (called More readings before the page was reworked) shows every measured value a vehicle's pack marks confirmed: sensor voltages, solenoid
currents, temperatures. It draws no conclusions and raises no warnings; no check in this document uses these values
yet. The modules are asked only while the list is open (the QX56's climate module is the one exception: its page is
read every few seconds so the Climate page can show outside, cabin and sunlight). Every request is a read (service 21
or 22) after the same diagnostic session the scan tool opens (10 C0). Nothing is written.

The QX56 engine computer is the one module that is also put back to normal afterwards (10 81, as the scan tool does
when it leaves the engine), each time Otto has read a batch from it. Seen on the truck 2026-12-06: with the list open
the adapter link dropped about every 30 seconds, which fits the engine computer not answering the everyday speed and
rpm requests while that session is open. A module that stays silent three rounds running (the pedal actuator did) is
not asked again until the next connection.

### 5f. Engine view (Vehicle page, Engine section)

On the Armada, QX56 and QX80 the Vehicle page's drawing has a third view: the V8 from above, front up. Each coil
carries its cylinder number and the misfires the engine computer itself has counted on that cylinder this drive (OBD
mode 06, monitors A2 to A9, test 0C); nothing is estimated, and a cylinder with no counter reported stays grey. Green
is a count of zero, amber any count above zero (this drive or the ten-drive average), red a stored misfire code naming
the cylinder (from the last scan). Under each bank are its fuel trims. The counters are asked for when the view opens
and every half minute while it is open; the request is a read. The view raises no warning of its own.

Bank 1 (odd cylinders, numbered from the front) is drawn on the side the vehicle's own entry names. On the QX56 and
QX80 that is the driver side (the owner's word, 2026-12-06; Otto said passenger side before that and was wrong). The
Armada's entry still says passenger side and has not been checked.

A value in the QX56 pack counts as confirmed in one of two ways, both against the scan tool's own display of
2026-12-06: its value changed during the recording and the bytes followed it; or it sits in an unbroken run of
neighbouring values that each matched to the last digit shown. Values matched at a single point with nothing beside
them (transmission fluid temperature, ride height) and one whose figure cannot be right (converter clutch target
pressure) are in the pack but not marked confirmed, so they are not shown.

The scan tool labels several QX56 values with the wrong unit (Fahrenheit shown as "deg C", pound-feet as "Nm", psi as
"kPa"). The pack stores what the truck sends: Celsius, newton-metres, kilopascals.

### 5g. Performance view (Vehicle page, Performance section)

Offered on a vehicle whose pack has a confirmed "Engine torque" reading in Nm (today the QX56 only). It raises no
warning and judges nothing; every figure is a reading or plain arithmetic on readings.

- **Torque** is the transmission computer's own engine-torque figure, the number it shifts by. One read request to
  the page the pack names, each round while the view is open (the Drivetrain section's shifting panel reads the same page while it is
  open, 4a), and not otherwise. It is the computer's estimate, not a
  dyno measurement. In the pack it was matched against the scan tool at idle only (about 8 Nm in Park, 2026-12-06);
  it has not been seen under load. A value above 800 Nm is not shown (the field would read that way if the computer
  ever reports a negative torque by wrapping round).
- **Power** is that torque times engine speed (standard request 0C, read in the same round, so a fraction of a second
  apart): kW = Nm x rpm / 9549. Peaks are the highest seen since the view was opened this drive.
- **Timing advance** (standard request 0E), engine load, intake air and air flow are shown as read. No "pulling
  timing" flag is raised: what counts as normal advance for this engine at a given load is not known yet, so that
  limit stays off until drives have been recorded.
- **Timers** run whenever the adapter is connected: 0-60, 30-50 and 50-70 mph (0-100, 50-80, 80-120 km/h in metric).
  Speed is the vehicle's own figure in whole km/h, read about twice a second, so the start and the finish are each
  known only to within one reading. The time shown is the middle of what the readings allow, with the plus-or-minus
  beside it; nothing is interpolated. A run is dropped if the speed falls 3 km/h below its highest, if two readings
  are more than 2 s apart, or after 90 s. "Best" is the shortest this drive (since the engine was started).

- **Graph** (the view after the figures): torque and power against engine speed, like a dyno sheet. For each 250 rpm
  step it keeps the single reading with the highest torque seen this drive while either view was open, and plots
  that reading at its own engine speed, with power worked out from it. Points are joined only between neighbouring
  steps that both have a reading; a gap is left as a gap, and no curve is smoothed or filled in. Readings below
  500 rpm are left out. Because torque is read about twice a second, one pull through a gear gives a handful of
  points; more pulls fill the curve in. It shows what the engine did, which is its full-throttle curve only where
  it was actually driven at full throttle. The same caution applies as for the torque figure: the computer's
  estimate, not a dyno.

### 5h. Misfire watch (every drive, in the background)

While the engine runs, Otto reads the engine computer's misfire monitors every half minute: one request for which
of monitors A1 to AD exist (once per connection), then one read request for each (nine on a V8). These are the
same OBD mode 06 reads the Engine view and the Fault finder already make; nothing is written. If the computer
gives no per-cylinder counter three times running, the watch stops until the next connection.

- **Counts** are the computer's own "this drive" counter for each cylinder (test 0C), shown as read. Otto counts
  nothing itself.
- **Building up**: the rise in a cylinder's counter between two readings. If any counter falls, the computer has
  started a new count; no rise is taken from that pair and a new drive begins in the record.
- **What the engine was doing**: every engine reading in the half minute is sorted as *under load* (load 60% or
  more, or above 3,000 rpm), *at idle* (below 1,000 rpm) or *at light throttle* (the rest), the same lines as
  section 5a. A rise is put down to whichever the engine did most in that half minute, and to *cold* when the
  coolant was under 50 C. This is coarse: the computer itself only moves its counters every so often, so "mostly at
  idle" means "counted during half minutes spent mostly at idle", not that each misfire happened at idle. Rises
  that happened before Otto connected are in the count but not in this split.
- **The one warning**: when any misfire monitor result is outside the limits the engine computer itself reports
  with it, Otto says so once per key-on ("Misfire test failing"), with the reading, the computer's limit and the
  cylinder with the most counted. The limit is the computer's own; Otto adds none. A cylinder counter that the
  computer reports with no limit raises nothing however high it is; it is only shown.
- **Where it shows**: the Engine view adds the rise in the last half minute beside each count; the Engine section's
  Misfires button shows this drive's split and the last drives side by side, so a repair can be judged by the
  drives after it. Never recorded from demo data.

Seen on the QX56 on 2026-12-06 by a manual read (cylinder 7: 1,666 this drive; the all-cylinders test 58 against a
limit of 43). The watch itself has not yet run on a drive.

### 5i. Animation overload (a setting, off unless switched on)

Settings, Display, "Animation overload". It changes how readings are drawn, never what is read or judged.

- **Figures glide** from one reading to the next over about a third of a second (power, torque, the rings on the
  graph, the bars under power and torque). While a figure is moving it is between two readings, not a reading.
- **Bars under power and torque** show the figure now as a share of the peak kept for this drive.
- **Engine view**: with the engine running, the coils light one after another in the firing order (1-8-7-3-6-5-4-2
  on the 5.6 V8, confirmed by the owner 2026-12-06) at one eighth of the true rate for the engine speed read, capped at four rounds a second. It is a
  picture of engine speed, not a reading of each spark. A cylinder whose misfire count rose in the last half
  minute does not take its turn; it shows a slow amber pulse.
- **Changing view** slides the new drawing in from the side, and a Vehicle page section in from above or below.

With the setting off, everything is drawn as before: figures change at once and nothing keeps moving.

### 5j. Vehicle page layout (where each thing lives)

The page has a rail of six named sections down the left and the chosen section beside it. Nothing scrolls, and
every reading has one home, at most two taps from the dock. No check was added or changed by this layout.

| Section | What is there |
|---|---|
| Overview | What needs attention, the vehicle drawing (side and above), lights and doors, fuel, engine and battery, trip, Body and chassis readings |
| Engine | Engine view with misfire counts (5f); beside it either the engine's readings over the last minute and Engine readings (Now), or the misfire watch's this-drive table and last drives (Misfires, 5h) |
| Drivetrain | Transmission page (section 4) with the shifting panel (4a), and a Readings button for the Drivetrain readings |
| Performance | Figures and timed runs beside the graph (5g). The torque page is asked for only while this section is open |
| Faults | Fault finder (section 5): codes, the computer's own tests, parked tests, captured events |
| History | Health trends, Drives and the logbook (sections 2 and 3). Drives lists the last nine drives side by side with the figures each recorded, exactly as kept; it judges nothing |

- **Needs attention** (top of the Overview) lists what the existing checks already say, most serious first: health-check
  lines that are not normal (section 1), a failing misfire test (5h), transmission findings (section 4), start-up
  findings (sections 2 and 3), and anything open. It shows two and counts the rest. Tapping one opens its section.
  With no adapter connected it says nothing is being checked, rather than that all is well.
  A start-up finding of the lowest kind ("keep an eye on it") is drawn plain grey with an eye mark and says so;
  amber is kept for "have it checked" and red for serious. Grey lines come after amber ones.
- **Nothing is claimed that was not read.** The header says "Driving" from road speed, "Engine running" or
  "Engine off" only while the adapter is connected, "Stopped" when only the tablet's own GPS speed is known, and
  nothing otherwise (it used to say "Parked"). The codes mark under the drawing reads "No codes" or "Codes stored"
  only while connected (the engine computer's own count), and is a grey "Codes" otherwise; it used to say "No
  faults", which is more than a code count can tell. Trip time and average speed are dashes until the trip has
  covered some distance (0.05 km), so a parked tablet does not show "0 mph average".
- **Counts on the rail** are how many of those lines belong to each section: red when one is serious, amber when
  one should be checked, grey when all of them are "keep an eye on it".
- The climate card is no longer on this page; climate has its own page. The engine, performance and graph views are
  no longer reached by tapping the drawing.
- **Look** (all six sections): one flat panel
  with a hairline edge and one corner size; four type sizes (title, value, body, label); values white with grey
  units; an empty value is always a dash. Colour means something or is not used: amber and red only where a check
  in this document says so, and no blue anywhere on the page: buttons, switches, chosen rows and chart lines are
  neutral. Drawings sit inside a panel with their captions. Each section's heading is its name on the rail
  (Drivetrain, Faults, History; they used to read Transmission, Fault finder, Health trends). Small headings are
  sentence case, not capitals. A conclusion or instruction box is neutral; it is no longer amber, since amber
  now always means a warning. On the Performance graph torque is the white line and power the grey one. In
  History a "keep an eye on it" finding is grey with an eye mark, as on the Overview.
  - Overview tiles: fuel (percent, with range, and a straight bar of the percent), battery voltage, coolant and
    engine speed, each shown only while the adapter is connected. Battery and coolant turn amber or red only when
    the live check of section 1 does. Doors, lights and the stored-code count are captions under the drawing; the
    locks and ignition marks are gone (locks were never read).
  - Engine tiles: engine speed, load, throttle, long fuel trim for each bank, air flow, coolant, intake air (boost
    on a turbo vehicle) and battery, each with its last minute as a plain line. Road speed and oil temperature are
    no longer tiles; both are still in the readings lists where the vehicle reports them. The trims are read every
    tenth round, as before.
- **Not connected** is said one way, "Not connected to the vehicle", once per section (the Drivetrain's large
  state line shortens it to "Not connected"). Sections no longer each word their own "connect the adapter" line.
- **Checks and shift lines** put the note beside the name on the left and the value at the right edge, so the
  values line up.
- **Voltage findings**: where the figure is read is said once, in one line above the findings ("Voltages are read
  at the diagnostic port; a meter at the battery confirms them."), shown only when a charging or battery finding is
  listed. The findings themselves stay short so two fit in view.
- **Key off (nothing connected)**: when at least one drive is recorded for the vehicle, the Overview and the Engine
  section show that last drive's own kept figures in place of dashes: battery with the key on, charging voltage,
  warm coolant, warm idle, and on Engine the two long fuel trims. They are that one drive's record exactly (not the
  median History uses), drawn grey, under "From the last drive, <date>" and "not live". A figure that drive never
  reached is a dash. Engine speed, load, throttle, air flow and intake air are not kept, so one short line names them
  ("Speed, load, throttle and air flow appear once connected"). The Overview state line reads "Not connected · last drive <date and time>"
  (not "Parked": Otto cannot know that), and the codes caption gives the count held on that drive. Fuel level is
  not kept in a drive record, so it is not shown. With no recorded drive the dashes stay.
- **Charging and battery together**: when "Charging is weak" or "The battery is not being charged" is listed along
  with a low-battery-before-starting note, History shows them as one finding, the battery note inside the charging
  one under "Seen with it". Display only: both are still recorded, counted and warned about separately.
- **History trends** are eight tiles in two columns of four, all in view; nothing on the Trends tab scrolls unless
  more findings are listed than fit.
- **Engine tile limits**: the Coolant tile prints "warns at 230°F" and the Battery tile "warns under 12.5 V", the
  two live-check limits of section 1. No other tile prints a range, because no other limit is proven.
- **Trip time** on every screen (and when Otto is asked) shows a dash until the trip has moved 50 m, as on the
  Vehicle page; before that it is only the clock running.
- **Part drawings**: the Drivetrain section shows a line drawing of a rear-wheel-drive driveline while two or
  fewer shifts are listed (there is no drawing of the transmission itself: the panel beside it is about shifting, 4a); the battery and alternator tests show an
  alternator and battery before a test is run. They are pictures of the kind of part, made for Otto, not of this
  vehicle's own parts, and nothing on them is a reading. The driveline drawing appears only for the rear-drive
  V8 trucks. Its front end is deliberately bare (two tires and a tie rod): the trucks are two-wheel drive, so
  nothing is drawn between the engine and the front wheels that could be read as a drive shaft.
- **Readings by section**: the All readings list (5e) is split by the module each value comes from. Engine module
  values are under Engine, transmission and driveline modules under Drivetrain, every other module (body, climate,
  suspension, lamps, radar and the rest) under Body and chassis on the Overview. Only the modules of the list on
  screen are asked, and only while it is open.

**Faults page (2026-12-06).** Layout and wording only; no check, limit or request changed. The three views
(Overview, Monitors, Tests) share one row; "Monitors" is the OBD mode 06 list. Codes are three to a page with the
whole description, and captured events open from one button and page on the right. Fuel trims are a table (bank
rows; short, long, total), in the freeze frame too; the freeze frame's fuel-control line is shown only when it was
not closed loop. The computer keeps one freeze frame, so on another code it reads "saved for Pxxxx" in grey, not
amber. A code shows the kept evidence and its test side by side with the likely causes beneath, two at a time and
"Next" for the rest; live values replace the freeze frame while a test runs, and its readings afterwards. A monitor
test the standard does not name is shown by its number ("test 80"), never given a guessed name. Small capitals are
gone ("Stored", "Pass", "Fail", "Near"), and "MIL" reads "check-engine light".

### 5k. What the owner tells Otto, and what Otto knows about the vehicle

Otto is the one watching the vehicle, so what the owner says about it is health information. Before this, his
brain could read only the live gauges: told "I changed the number 7 ignition coil" it had nothing to set that
against. Two things change that.

**The health record (`vehicle_health`).** One text Otto's brain can ask for, put together from what the app already
records, nothing new measured: the live checks; the check-engine light and code count; the last full scan's codes
with their meaning; the repair watch; every finding from recent drives with its wording; the typical figures of
recent drives (charging, battery, warm temperature, both fuel trims, idle, warm-up); the engine computer's misfire
count per cylinder on the last five drives; a failing misfire test; transmission findings; and the last eight things
the owner told him, each repair that names a cylinder with its counts before and since. Figures are given as
recorded; the brain is told to reason from them and never to add one.

**What the owner says (`owner_report`).** Work done ("I changed the number 7 ignition coil", "new battery", "I did
the oil") or something noticed (a noise, a smell, a rough idle). Otto must not just acknowledge it:

- **Kept**: work goes in the same service and repair log the History page uses, with the part as said and the
  cylinder when one was named; a remark is kept beside it. No code is cleared and nothing is sent to the vehicle.
- **Dated**: a part cannot be changed while driving, so work told during a drive is dated just before that drive
  began. The drive under way then counts as a drive since the repair, not one before it.
- **Answered from the record**: for a named cylinder, the engine computer's own count for that cylinder on up to
  three drives before; whether the last scan holds that cylinder's misfire code, and that it stays until cleared;
  and that the next three drives will be followed. For charging, cooling and fuel work, the typical figures and
  open findings that bear on it. The online brain also gets the whole record with the answer and is told to say what
  it had been seeing, what the repair does and does not settle, and what it will watch. If the record holds nothing
  related, Otto says so.
- **Followed**: for a repair that names a cylinder, that cylinder's count on the drives before and on each drive
  since. After three drives since, one of two plain statements: "none counted since the repair" (all three zero) or
  "misfires are still counted since the repair" (any above zero). These are the computer's counts, not a limit of
  Otto's. The existing before-and-after comparison of the health figures still follows.
- **Used afterwards**: while three drives are not yet in, the Overview lists it as being followed and Otto adds it
  when asked how the vehicle is. For sixty days a misfire warning says how it stands with the cylinder that was
  worked on ("this is the cylinder whose ignition coil was logged as changed on Dec 7", or that cylinder's count
  when another one is worst). No new banner is raised by any of this.
- **Limits**: the same job said twice within twelve hours is not logged twice. The built-in brain (no connection)
  has only word rules: it takes in a statement that names a part or service it knows and gives the same answer from
  the record, without the reasoning; a part it does not know, a remark, or a question ("when should I change the
  oil") is left alone rather than guessed. Demo mode keeps its entries apart from the real log.

How well Otto reasons depends on the online brain; the record limits what it can claim. Not yet proven on a vehicle.
The misfire comparison needs the misfire watch (5h) to have recorded the drives.

### 5l. Otto can look up anything in the records

Otto is not given a list of questions he can answer. He is given the records and works the answer out. Two look-ups cover everything the tablet keeps:

| Look-up | What it reaches | What comes back |
|---|---|---|
| `query_recordings` | Any reading in the drive recordings, over any span of time (today, a weekday, N days ago, a date, a time of day) | Average, lowest, highest, first and last of each reading, with drives, distance, engine time, stopped time and estimated fuel, as one total or split by day or by drive. Can count only readings taken with the engine running, moving, stopped, or warmed up (coolant 80 °C or more) |
| `query_logs` | Warnings and start-up findings, drive summaries, misfire counts per drive, fill-ups, the work log, the last full scan | The entries in the span asked, oldest first |

Rules:

- The list of readings Otto is told about is built from the recording's own columns, so a reading added to the recording becomes something he can be asked about with no other change.
- A reading that is not recorded, or a span with no drives, is said to be so. Nothing is filled in or estimated, except fuel used, which is worked out from air flow and always called an estimate.
- A drive recorded before a reading was added says "not recorded here" for it.
- This only reads files already on the tablet. It asks the vehicle nothing. The climate readings added to the recording are ones already being read for the Climate page.
- Only the online brain does this. The built-in brain answers its fixed questions as before.
- Figures go to the online brain as text for that one question. No position, vehicle number or name is in them.

## 8. Per-vehicle status

| | 2009 Armada | 2012 QX56 | 2019 QX80 | 2010 Maxima |
|---|---|---|---|---|
| Drives recorded | 3 (1 in full) | 0 | 0 | 0 |
| Limits from its own service manual | None | None | None | None |
| Gear table for transmission checks | Yes, top gear measured | To confirm | The QX56's table (same 7-speed), to confirm | None: it has a CVT, so the gear, flare and lock-up checks are off |
| Body computer decoded | All four doors, tailgate, brake pedal, lock and unlock buttons, headlights, high beams, signals. parking lights, fog lights. Not found: hood, reverse (neither is reported by this computer) | No: nothing was switched while it was recorded | Not checked | Not checked |
| Checks proven on the vehicle | Flare (half), top gear (half), doors (half) | None | None | None |
| Other modules read (More readings list) | Light sensor only | 79 values from 7 modules, matched to a scan-tool recording of 2026-12-06 made parked at idle; not yet read with Otto's own adapter | None | None |
| Modules asked for codes | 6 | 21, each address and request taken from the same log | The QX56's list, not tried | None |

The 2019 QX80 and 2010 Maxima were added on 2026-12-04 from published figures only (tank, engine size, redline,
typical mpg); neither has been connected. Every limit on them is the generic one. The Maxima's engine sits crossways,
so its banks are named firewall side (bank 1) and radiator side (bank 2), and it has no rear climate zone.

Adding a vehicle should mean filling in one sheet: its limits with a source for each, its gear table, and which body
signals are decoded. Until a line is filled in, that check stays at level 0 for that vehicle.
