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
Not covered yet: transmission flare, slip and lock-up (need a real recorded drive), fuel fill detection, door open,
drift against the vehicle's own normal, service intervals, the Fault finder.

## 1. Live checks (while driving)

| Check | Reads | Rule | Level | Saved | Proof |
|---|---|---|---|---|---|
| Engine overheating | Coolant temperature | 110 °C (230 °F) or more for 10 s | 2 | Event with readings | Generic +Replay |
| Battery not charging | Battery voltage, engine running | Under 12.5 V for 2 min, after the first minute | 2 | Event with readings | Generic +Replay. Lower than the old 12.8 V after the false alarm of 2026-12-04 |
| Check-engine light came on | Light state from the engine computer | Off, then on, during a drive | 1 | Event with readings | Generic +Replay; the light state itself is read exactly |
| Door open on the move | Body computer door switches, speed | Any door open above 8 km/h for 3 s | 2 | Not saved | Half: door switches decoded on the Armada; rear doors, tailgate and hood not yet recorded |
| Transmission slip at steady load | Engine speed against road speed | 12% above the locked speed for 3 s, steady speed and throttle, over 50 km/h, 3rd gear or higher | Event only | Event with readings | Generic. Depends on the gear table and measured top-gear ratio |
| Upshift flare | Engine speed against road speed just before an upshift | Jump of more than 8% of locked speed with throttle steady | Event only | Event with readings | Half: one flare caught on the Armada; not yet compared with the transmission computer's own slip figure |

## 2. Start-up checks from recent drives (fixed limits)

| Check | Reads | Rule | Level | Proof |
|---|---|---|---|---|
| Battery not being charged | Typical and highest running voltage | Typical under 12.8 V and highest under 13.3 V (or not known) | 2 | Generic |
| Charging is weak | Same | Typical under 13.3 V and highest under 13.8 V | 1 | Source for the idea (Nissan says the computer lowers voltage on purpose); the 13.8 V figure is Generic. +Replay |
| Charging low, not judged | Same | Typical under 13.3 V, highest not recorded yet | 0 | n/a (a holding note) |
| Charging low, alternator working | Same | Typical under 13.3 V, highest 13.8 V or more | 0 | Generic |
| Charging too high | Typical running voltage | Over 15.1 V | 0 (was 1) | Generic. Nissan gives a control range up to 15.6 V for one model; needs this truck's figure |
| Battery low before starting | Voltage, key on, engine off | Under 11.9 V | 0 (was 1) | Generic |
| Battery a little low | Same | Under 12.2 V | 0 | Generic |
| Engine running hot | Typical coolant once warm (after 15 min) | Over 106 °C | 0 (was 2) | Generic |
| Engine never warms up | Same | Under 74 °C | 0 (was 1) | Generic |
| Fuel mixture far off | Long-term fuel trim, each bank | 20% or more either way | 0 (was 1) | Generic |
| Fuel mixture drifting | Same | 10% or more either way | 0 | Generic |
| Banks disagree | Both trims | 9 points apart, each under 10% | 0 | Generic |
| Transmission slipped or flared | Events from section 1 | Any in the last 3 drives; 3 or more | 0; 1 | Generic |
| Service overdue / due soon | Logbook, tablet's distance and hours | 110% / 90% of the interval used | 0 / 0 (overdue was 1) | Intervals are Generic, not from each vehicle's maintenance schedule |
| Check-engine light is on | Light state at start-up | On, or codes stored | 1 | Exact reading |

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

## 5. Fault finder (parked tests, run by hand)

Limits shown on screen with each test: fuel trim within ±8%; air-flow at idle inside a per-engine range; rear oxygen
sensor swing under 0.25 V; misfire counters at 0; idle swing under 100 rpm; coolant 75 °C or more after 10 min;
oxygen sensor signal 0.1–0.9 V; battery running 12.5 V or more (marginal below; was 13.2 V); lowest voltage in the last minute above 11 V; every
module answering. All Generic except the computer's own pass/fail test results (heater and leak tests), which are
reported exactly as the computer gives them.

## 6. What is saved, and where

| Record | Kept | Holds |
|---|---|---|
| Drives | Last 300 | One summary per drive: typical and highest voltage, rest voltage, warm temperature, both trims, idle speed, warm-up time, code count, flare and slip counts |
| Warning history | Last 400 | Every start-up finding: first and last reported, start-up count, first and latest wording, date it stopped |
| Events | Last 300 | Live warnings, flares, slips and link failures with the readings at that moment |
| Fuel, service, repairs | All | Fill-ups, logged jobs, before/after comparison for repairs |

| Full drive recordings | Up to 300 MB, oldest dropped | Every engine reading once a second, one text file per drive (`files/drives/<vehicle>-<date>-<time>.csv`), with a note at each event. No positions. Drives under two minutes are not kept |

Full recording started on 2026-12-04. Earlier drives exist only as summaries.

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

## 8. Per-vehicle status

| | 2009 Armada | 2012 QX56 | Next vehicle |
|---|---|---|---|
| Drives recorded | 2 | 0 | 0 |
| Limits from its own service manual | None | None | None |
| Gear table for transmission checks | Yes, top gear measured | To confirm | Needs entering |
| Body computer (doors) decoded | Front doors | Not checked | Not checked |
| Checks proven on the vehicle | Flare (half), top gear (half), doors (half) | None | None |

Adding a vehicle should mean filling in one sheet: its limits with a source for each, its gear table, and which body
signals are decoded. Until a line is filled in, that check stays at level 0 for that vehicle.
