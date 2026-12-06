# Vehicle checklist

What only the vehicle can confirm. Each item says what to do, and what settles it. An item is ticked here with the
date and the evidence (a recording, a screenshot, or what was heard), and its proof mark in `CHECKS.md` is raised.

Recordings are made automatically for any drive over two minutes. Nothing needs switching on.

## A. Settled by any ordinary drive (15 minutes or more, some of it over 45 mph)

Just drive, then put the tablet on Wi-Fi.

| # | Question | Settled by |
|---|---|---|
| A2 | **Charging, with a meter:** engine running, put a multimeter across the battery posts and read the tablet's battery figure at the same moment. Once just after starting, once after ten minutes | Whether the tablet reads low, and whether the truck really charges under 13 V. Under about 13.2 V on the meter after a start: have the alternator and battery tested |
| A4 | Does "Drives recorded in full" in the Logbook count the drive? | Logbook after the drive |
| A8 | Any drive after 2026-12-04 | Whether the recording holds the engine computer's own voltage (`ecuVolts`), and how far it sits from the adapter's |

## B. Needs something specific to happen during a drive

| # | Do this | Look for | Settled by |
|---|---|---|---|
| B1 | Follow a route through a turn on a road with two or more lanes | The turn picture: both arrows fully inside the frame | Screenshot or your word |
| B2 | Follow a route with music playing | Music gets quieter while a direction is spoken, then comes back | Your ear |
| B3 | Listen to a few directions at 30 mph and at highway speed | Each one comes early enough to act on, none too early | Your ear |
| B4 | Deliberately miss a turn | "Off route" bar, then a new route within about 15 seconds | Screenshot or your word |
| B5 | Steady highway cruise for a few minutes, **Direct readings on** (Vehicle, Transmission) | The transmission page's lock-up check gives a verdict | The recording, which then also holds the transmission computer's own slip figure |
| B6 | Same drive as B5, normal acceleration through the gears | Whether a flare is logged, and whether the transmission computer's slip figure agrees at that moment | The recording and the Events list |
| B7 | Fill the tank (from under three-quarters) | "Fuel added" card at the next start, and a line under Fuel in the Logbook | Logbook |

## C. Parked, engine running, about ten minutes in all

| # | Do this | Settled by |
|---|---|---|
| C1 | Turn on headlights, rear defrost and the fan on high for a minute, then all off | The recording: a working charging system holds or raises its voltage under load |
| C2 | Open a rear door and the tailgate with the tablet connected | The Vehicle page switches to the top view and shows the right one open |
| C6 | Bus recorder: engine running, foot on the brake, move the lever from Park to Reverse and back three times, holding each for five seconds | Bus recording. On 2026-12-04 only the brake pedal showed |
| C7 | Bus recorder: hood only, all doors shut, open and close three times | Bus recording. On 2026-12-04 nothing but the light sensor moved; the truck may have no hood switch on this computer |
| C4 | Bus recorder: record while pressing the A/C button on and off a few times, ten seconds apart | Bus recording, so the A/C card can follow the button and not the compressor |
| C5 | Settings, Bus recorder: run the tire read test | The saved result, to decode tire pressures |
| C9 | **Battery and alternator tests.** Vehicle, Diagnostics, Fault finder, Tests. Battery test from engine off; then the alternator test. If a meter is to hand, read the battery posts during the 2,000 rpm step | Whether the cranking dip is caught on the real truck, whether the link survives the start, and how far the plug reading sits from the meter |
| C10 | **Idle, throttle, air-flow and readiness tests.** Same Tests tab. Throttle sweep first, engine off; then warm it up and run the idle and A/C test and the air-flow test; readiness needs only a scan | Whether the throttle opens with the engine off on this truck, whether the readings come fast enough, and whether the idle and air-flow ranges fit a healthy truck |
| C8 | **Climate zones.** Engine running, climate on, both front zones set to the same middle temperature. Settings, Bus recorder, Start, wait for "Ready". Then tap each climate button in turn (Driver temp, Passenger temp, Rear climate, Fan speed, Air mode, A/C button, Recirculate, Front defrost) and in its 30 seconds change that one control a step, wait 5 seconds, change it back, wait 5 seconds, twice. For Rear climate turn the rear knob from one end to the other. Write down the temperature each front zone showed before and after its step | Bus recording, to decode the set temperatures, fan speed and mode for the climate card. Whether the rear knob reports anything at all. **Done 4 Dec.** The one page recorded (climate module, request 2102) is sensor and flap feedback, not settings: the rear knob shows (byte 11, 0 when off, 56 and 70 seen), the air-mode flap shows (byte 17, 233 to 41), byte 13 moves with fan speed and air mode. Set temperatures, A/C and recirculate are not on this page. Next: C11 |
| C11 | **Climate module's other pages.** Key on, engine running or not, climate on. Settings, Bus recorder, "Climate tests", "Read test" (not while recording). It takes a few minutes and ends with "Climate read: N pages saved". Then set the driver zone to its lowest, run it again; set the driver zone to its highest, run it a third time. Read-only: each of the module's data pages is asked for once, nothing is written | Where the set temperatures, A/C and recirculate are reported, if anywhere |
| C12 | **Climate messages on the network.** Key on, climate on. Settings, Bus recorder, "Climate tests", "Listen test" (not while recording). It takes about 25 seconds; change the driver temperature one step while it runs. Listen-only: nothing is sent to the vehicle. Worth running on every vehicle | Whether the climate computer broadcasts its settings (messages 54A and 54B) and whether a head unit sends button presses (540 and 541). That decides how climate control could be done, and may give temperatures, fan speed and air direction live. **Armada, 2026-12-05: done.** All six messages are there. Seen changing as the controls were worked: set temperatures (plain degrees F), air direction (all five), A/C, Dual, recirculate, off. Rear window defrost found later the same day in 35D. The rear panel changed nothing in a recording of the whole network |
| C14 | **Live climate page against the dash (Armada).** Engine running, climate on, Climate page open. Change each of these and see the page follow within a few seconds: driver and passenger temperature, MODE through all five directions, A/C, the AUTO push, the DUAL push, OFF. Then note what the truck's own fan display shows at three fan speeds, and whether the recirculate light is lit | That the page shows what the truck shows. Settles the two things left out on purpose: the fan speed number and which recirculate value means "on" |
| C15 | **Rear temperature dial on the Climate page (Armada).** Built 2026-12-05 after the engine was switched off, so never seen working. Engine running, Climate page open: the rear row's "Temp" should become a cold-to-hot bar within about ten seconds, and its marker should follow the rear temperature dial end to end. Then check the home screen still says "Connected" after a minute. Also press rear window defrost and see its switch light | That asking the climate module during normal use works and does not upset the adapter link. If the link keeps dropping, tell Claude: the request comes back out |
| C13 | **Vent doors.** Engine running, fan on a middle speed. Settings, Bus recorder, "Climate tests", "Vent door test". It names an air direction every 12 seconds (face vents; face vents and feet; feet; feet and windshield; windshield defrost): set that direction when asked. Read-only: it reads the climate page the recorder already reads (21 02), nothing is written | The mode-door and defrost-door voltage for each direction, which is what makes the air on the Climate page live |

## D. Cannot be tried on purpose

These are proven only by replaying made-up drives, until the day one really happens: engine overheating, the
alternator failing on the road, the check-engine light coming on. If one does happen, the recording of that drive
becomes the test.

## E. The 2012 QX56

On 2026-12-06 a scan-tool log and thirteen live-data recordings were made on it, parked and idling. From them Otto
has a pack for it (`infiniti-qx56-2012`): 79 measured values across the engine, transmission, climate, suspension,
headlight aiming, cruise radar and pedal actuator, and the full list of 21 modules for the code scan. Nothing has yet
been confirmed with Otto's own adapter on the truck, and nothing that only switches on and off (doors, lamps, the
hood) could be found, because nothing was switched while recording. Start with section A (one ordinary drive), then:

| # | Do this | Settled by |
|---|---|---|
| E1 | Plug the adapter in and start it | The tablet picks "2012 Infiniti QX56" by itself |
| E2 | One ordinary drive | Its first recording and summary; whether its charging voltage is lowered on purpose like the Armada's |
| E3 | Vehicle page while driving | Whether the gear shown matches the gear it is in (its gear table is unconfirmed) |
| E4 | Open a front door with the tablet connected | Whether the door shows on the Vehicle page (its body computer is not decoded yet) |
| E6 | Vehicle page → **More readings**, engine idling | Whether Otto's adapter gets the same answers the scan tool did: the list should fill within about ten seconds, with battery about 14 V in four places and coolant matching the gauge |
| E7 | Climate page | "Outside", "Cabin" and "Sun" lines appear, marked "Climate module", and the cabin figure is believable |
| E8 | Fault finder → scan | All 21 modules answer; before this only nine were asked |
| E9 | With the scan tool recording **body computer** live data: open each door, the tailgate and the hood, switch headlights, high beams, signals | The recording that lets doors and lamps be found on this truck, as was done for the Armada |
| E10 | With the scan tool recording **transmission** live data: a short drive through the gears | Settles fluid temperature (matched at one point only), the shaft speeds and the gear, which the tool showed blank while parked |
| E5 | **Climate zones**, as C8, using the digital rear controls for Rear climate. The recorder only listens on this truck: nothing is sent to it | Bus recording. Whether the climate settings pass the diagnostic connector at all; if not, its climate module has to be found first |

## Done

| # | Date | Result | Evidence |
|---|---|---|---|
| A1 | 2026-12-04 | **No.** The drive was recorded start to finish, but with a reading about every 2.2 seconds, and longer gaps while the bus recorder ran | Recording of 12:42, 721 readings in 27 minutes |
| A2 (first form) | 2026-12-04 | Never above 13.1 V. 12.8 to 13.1 V for the first ten minutes, 12.1 to 12.3 V from minute 11 to 20 including steady 40 mph, back to 12.8 to 13.0 V after. Never reached 13.8 V. Not settled: the figure is the adapter's own. Replaced by the meter check above | Same recording |
| A3 | 2026-12-04 | Yes: "Charging voltage is low; the alternator is not judged yet" at 12:43, closed 13:04 when "Charging is weak" took over | Warning history on the tablet |
| A5 | 2026-12-04 | Settles at 87 to 89 °C. From 57 °C to 80 °C took about 3 minutes; a cold start has not been recorded | Same recording |
| A6 | 2026-12-04 | Trims: bank 1 between -3 and +4%, bank 2 between 0 and +5.5%. Warm idle 612 rpm in the summary. No codes, light off | Recording and drive summary |
| A7 | 2026-12-04 | Yes, once replay used the recording's own times: both raised "The battery is not charging" and nothing else. The transmission checks cannot be replayed at this spacing | Replay report against the Events list |
| C2 | 2026-12-04 | Rear left door, rear right door and tailgate decoded, each inside its own marked window. Hood: not found | Bus recordings of 12:1x |
| C3 | 2026-12-04 | Parking lights and fog lights decoded from a second set of recordings: each switched three times inside its own marked window. Each was on for about a second, not five | Bus recordings of 13:51 and 13:52 |
| extra | 2026-12-04 | Brake pedal, lock button and unlock button decoded. Reverse: not found | Bus recordings |
