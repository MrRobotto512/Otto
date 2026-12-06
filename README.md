<p align="center"><img src="docs/logo.svg" width="96" alt="Otto logo"></p>

<h1 align="center">Otto</h1>

<p align="center">
A free, open-source car dashboard for an Android tablet mounted where the radio was.<br>
Live-traffic navigation, real vehicle data and diagnostics, music, a voice assistant, and a companion phone app.
</p>

<p align="center">
<a href="../../releases">Download</a> ·
<a href="#features">Features</a> ·
<a href="#getting-started">Getting started</a> ·
<a href="#using-otto">Using Otto</a> ·
<a href="#vehicles-and-vehicle-packs">Your vehicle</a> ·
<a href="#building">Building</a>
</p>

![Otto home screen: map, speed and speed limit, gauges, music and vehicle status](docs/img/home.png)

Otto (package name `com.cardash.app`, working title CarDash) was built for a Samsung Galaxy Tab S7 in a
2009 Nissan Armada, and runs on any landscape Android 13 tablet with any car that has a standard OBD-II port.
No account, no subscription, no server: everything stays on the tablet unless you choose to share it.

> All screenshots here are from the built-in demo mode, with made-up readings and a made-up position.

## Features

### Maps and navigation

- Live traffic and turn-by-turn routing (TomTom) on a MapLibre map, with a 3D view while navigating.
- Speed-limit sign beside your speed, and the name of the road you are on.
- "Where to?" search, plus categories such as gas, food and coffee shown as pins.
- Offline map regions for places without signal.
- Only exact data is shown. When Otto is not sure of something, it leaves it out instead of guessing.

### Vehicle data

- Speed, engine speed, coolant, fuel, economy, battery voltage and more from a low-cost ELM327 OBD-II adapter
  (Bluetooth classic or BLE).
- A one-minute live graph for every reading, a trip computer, and an estimated range.
- A five-point health check in plain words: engine computer, cooling, charging, fuel and oil.

![Vehicle page: health check, live graphs, trouble codes and trip](docs/img/vehicle.png)

### Diagnostics

Otto is meant to tell an owner what a shop scanner would, in words anyone can follow.
It only reads from the vehicle.

- **Fault finder.** Scans every module that answers (engine, body, instrument cluster, climate and others),
  lists stored codes, shows the readiness monitors, the Mode 06 self-test results, and live fuel control
  with a note on what is normal. It also keeps a record of events it caught while driving.
- **Health trends.** Learns what is normal for *your* vehicle over many drives, then points out slow changes:
  a charging voltage that has dropped, fuel mixture drifting on one bank, a battery that rests lower than it used to.
  A logbook and an exportable report are included.
- **Transmission.** Works out the current gear, torque-converter lock-up and slip from engine and road speed,
  and watches for flare on upshifts and slip under steady load.
- **Warnings while driving.** When something needs attention, a card says so on the map, once, in plain words.

<table>
<tr>
<td><img src="docs/img/fault-finder.png" alt="Fault finder"></td>
<td><img src="docs/img/health-trends.png" alt="Health trends"></td>
</tr>
<tr>
<td><img src="docs/img/transmission.png" alt="Transmission page"></td>
<td><img src="docs/img/warning.png" alt="A health warning shown over the map"></td>
</tr>
</table>

The checks, and the reasoning behind each threshold, are written up in [docs/CHECKS.md](docs/CHECKS.md).

### Climate

Shows what the climate system is doing: both front temperatures, fan speed, where the air is going (drawn on a
sketch of the dash), A/C, defrost and the rear zone. Display only for now; Otto does not change the climate.
Which readings appear depends on the vehicle pack (see below).

![Climate page](docs/img/climate.png)

### Music and audio

- A now-playing card for whichever app is playing, with play, pause and skip.
- Thumbs up and down for Pandora, swipe for the next track, and tap to swap music and map between the big and small panels.
- An Audio page with favorites, recent plays and video channels, and room on the dock for your own app shortcuts.

### Otto, the voice assistant

- Say "Hey Otto" (the wake word is recognised on the tablet, offline) or tap the microphone.
- Ask for directions, a song, a place nearby, or how the vehicle is doing.
- Uses Gemini to understand requests when online, and falls back to keywords when offline.
- Can start a video call to people on a list you save yourself.

### Seven dashboard styles

Default, Fancy, Aero, Tesla, Trio, Glass and Holo. Nothing scrolls while driving, and the controls sit on the driver's side.

![Settings, Display: choosing a dashboard style](docs/img/styles.png)

### Bus recorder and vehicle packs

Doors, lamps, climate and other body signals are different on every vehicle. The Bus recorder is a read-only
tool for finding them. **Teach step by step** talks you through it: Otto says when to open a door or switch a
lamp and when to put it back, keeps only a signal that followed every step and sat still in between, then shows
it live for you to check. Buttons, turn signals and climate are found with the free recorder: start it, work the
switch, and it lists what changed. What you confirm can be used on
your dashboard and shared so the next owner of the same vehicle gets it for free.
See [Vehicles and vehicle packs](#vehicles-and-vehicle-packs).

![Bus recorder with signals found on a 2009 Armada](docs/img/recorder.png)

### Otto Companion (phone app)

A small Android phone app in [`phone/`](phone/) that talks straight to the tablet.

- **Send a destination.** Share an address from Maps or any app; it appears on the tablet with a Go button.
- **Today.** Fuel, range, health and trouble codes as the tablet last saw them, and a log of trips.
- **Service log.** Oil, filters, tires and jobs of your own, each due by miles or months. Mark a job done with the
  date, cost and a note, attach a photo of the receipt, and see what you have spent.
- **Parked.** Where you left the vehicle, with an optional photo.
- **Set up from the couch.** Enter the map and voice keys, edit the video channels and the call list, and keep a
  backup of the tablet's settings to restore later. The tablet asks before it accepts any of these.
- **Guests.** A second phone can be paired as a guest that may send destinations but cannot change anything.

The two talk directly over the Wi-Fi or hotspot they share (port 47115), encrypted with a secret that only crosses
in the pairing code; there is no server and no account. Otto listens on the network only while a phone is paired or
the pairing code is showing, and reads nothing from a caller that cannot prove it holds a pairing secret.
[`link/`](link/) holds the protocol both apps share, with its tests.

## Getting started

**You need**

- An Android tablet (Android 13, landscape; built on a Galaxy Tab S7).
- An ELM327 OBD-II adapter, Bluetooth classic or BLE. Without one, the maps, music and Otto still work.
- Optional, free for personal use: a TomTom key (traffic and routing), a Gemini key (Otto's understanding) and a
  YouTube key (video channels). [docs/KEYS.md](docs/KEYS.md) explains how to get each one.

**Install**

1. Download the latest `Otto-x.y.apk` from [Releases](../../releases) on the tablet and open it.
   Android will ask you to allow installing from that source.
2. Open Otto and allow the permissions it asks for (listed under [Permissions](#permissions-the-app-asks-for)).
3. Plug the adapter into the OBD-II port under the dash, switch the ignition on, and choose it under
   **Settings → OBD adapter**.
4. Under **Settings → Vehicle**, pick or add your vehicle. If the adapter reports a VIN, Otto names the vehicle for
   you and asks for the tank size, usual economy and engine size.
5. Under **Settings → Keys**, enter the keys you have, or send them from the phone app.
6. Optional: download the Otto Companion APK from the same [Releases](../../releases) page on your phone, install
   it, and pair it by scanning the code under **Settings → Phone**.

No adapter yet? **Demo mode** in Settings shows the whole app with made-up data.

## Using Otto

| To do this | Do this |
|---|---|
| Navigate somewhere | Tap **Where to?**, say "Hey Otto, take me to…", or share a place from your phone |
| See how the vehicle is doing | **Vehicle** on the dock; the health check is top left |
| Read trouble codes | **Vehicle → Fault finder → Scan all modules** |
| See slow changes over weeks | **Vehicle → Health trends** |
| Check the transmission | **Vehicle → Transmission** |
| See the climate settings | **Climate** on the dock |
| Control music | The now-playing card on the home screen, or **Audio** |
| Open another app | **Apps**; long-press an app there to pin it to the dock or take it off |
| Change the look | **Settings → Display** |
| Teach Otto your doors and lamps | **Settings → Bus recorder → Teach step by step** |
| Log a service | Otto Companion → Service → the job → **Mark done** |
| Update Otto | **Settings → System → Check for updates** |

## Privacy and safety

- No account and no server of ours. Favorites, trips, the parked spot, the service log, receipts and health
  history stay on your devices.
- Requests leave the tablet only for the services you set up with your own keys (map tiles, traffic, routing,
  Otto's understanding), for weather, and when you tap Check for updates or Look for a pack.
- Vehicle access is read-only. Vehicle packs may contain only read requests; the app refuses any other.
- Otto is a driving aid, not a substitute for your instruments, the road signs or a mechanic. Set it up while parked.

## Building

1. Install Android Studio (or the Android SDK plus JDK 17).
2. Create `local.properties` in the project root — it is git-ignored and must never be committed:

   ```properties
   sdk.dir=/path/to/Android/Sdk
   tomtom.key=YOUR_TOMTOM_KEY
   gemini.key=YOUR_GEMINI_KEY
   ```

   Without the keys the app still builds; traffic, routing and Otto's online brain fall back or switch off.
3. Build and install:

   ```
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

## Permissions the app asks for

Location (map and navigation), Nearby devices (OBD adapter), Microphone (Otto), Notification access
(to read what is playing), and Appear on top (to return to the dashboard after briefly opening a music app).

Optional: the accessibility service "CarDash: play in YouTube Music" lets Otto start a requested song
hands-free. It is limited to YouTube Music's own screen and only acts for a few seconds after you ask Otto
for a song, when it presses the Play button on the top search result. Without it, Otto opens the song and
you tap Play yourself.

Install unknown apps (only if you use Settings, System, "Check for updates"): lets Otto hand a release it
downloaded from this project's GitHub releases to Android. Android still asks before installing.

## Updating

Settings, System, "Check for updates" looks at this project's GitHub releases, downloads a later one, checks the
file against the size and SHA-256 GitHub lists, and hands it to Android to install. It runs only when tapped and
sends nothing about the tablet. A copy you built yourself is signed with your own key, so a release cannot
install over it; Otto says so rather than failing silently.

## Vehicles and vehicle packs

Otto works with any car that has a standard OBD-II port (1996 on): gauges, trouble codes, the health checks, trips and the service log need nothing else. Add your vehicle under Settings, Vehicle; when the adapter reports a VIN Otto has no profile for, the vehicle is added under the name the VIN gives and marked as needing its tank size, usual economy and engine size.

Readings beyond standard OBD (doors, lamps, and more to come) are different on every vehicle. Otto keeps them out of the code, in a **vehicle pack**: a small JSON file in `app/src/main/resources/packs/` that names the modules to ask, the page of live data to read, and which bit or byte is which signal. `nissan-armada-2009.json` is the first.

`infiniti-qx56-2012.json` is the second, and the first with measured values: 79 sensor voltages, solenoid currents and temperatures from the engine, transmission, climate, suspension, headlight aiming, cruise radar and pedal actuator, matched against a scan-tool recording of the vehicle. Where a pack has such values, the Vehicle page gains a **More readings** list; the modules are asked only while it is open. A number in a pack is one byte or two (`"bytes": 2`, high byte first), may be `"signed"`, and is multiplied by `scale` and shifted by `offset`.

Otto picks the pack from what the VIN says the vehicle is (year, make and model), so renaming a vehicle does not lose it. Besides the packs that come with the app, any `.json` pack placed in the tablet's `Android/data/com.cardash.app/files/packs/` folder is loaded at start-up. Settings, Vehicle shows which pack is in use, or why a pack was refused.

Two rules are enforced by the app, not left to the pack:

- A pack can only **read**. A pack containing any request other than a read (service 21 or 22) is refused whole.
- A signal is used only when it is marked `confirmed`, meaning it was checked against the real vehicle. A pack applies only to the model years it names.

### Sharing what you find

The aim is that one owner's work serves everyone with the same vehicle.

- **Sending.** In Settings → Bus recorder, mark a found signal as right ("It follows the switch" or "Use on dashboard"), then press **Share**. Otto builds a ready-filled report for this repository's Issues page, to open on the tablet or scan with a phone. You read it and press Submit yourself (a free GitHub account is needed, and the report is public). It holds the year, make and model and where each signal sits. No VIN, location, times or recordings.
- **Receiving.** On the Vehicle settings page, a vehicle without a pack shows **Look for a pack**. Otto downloads the list in [`packs/`](packs/) and, if there is a pack for exactly that year, make and model, shows what it is and how many owners have checked it. It is used only if you say so, and **Remove pack** takes it off again. The request carries nothing about the tablet or the vehicle.
- **The library.** [`packs/`](packs/) holds one file per vehicle and `index.json`, which lists them with a fingerprint of each file. A downloaded pack must match its fingerprint and then passes the same rules as any other pack. Maintainers add a report with `python tools/packs.py add "<share code>"`; a report that disagrees with the library is not merged.

### Overheard signals

A pack can also list messages the vehicle sends by itself on its network (`frames`). Otto listens for one of them for a quarter of a second between its normal readings and sends nothing for it. Only steady things are followed this way: doors, tailgate, hood and lamps. A turn signal or a button would be caught at random, so those are not shown. A message that goes quiet is forgotten after three listens instead of being shown as it last was. This works on 11-bit 500k CAN vehicles whose OBD port carries network traffic; many newer vehicles keep it behind a gateway.

On a vehicle with no pack, signals you mark as right in the Bus recorder are kept as your own pack on the tablet and used from the next connection.

## Project layout

| Folder | What it is |
|---|---|
| `app/` | The tablet dashboard |
| `phone/` | Otto Companion, the phone app |
| `link/` | The protocol both share, in plain Kotlin, with tests |
| `packs/` | The shared library of vehicle packs |
| `docs/` | Checks, keys and the in-vehicle test checklist |
| `tools/` | Maintainer scripts |

## Contributing

Reports of what works on your vehicle are the most useful thing you can send: use **Share** in the Bus recorder,
or open an issue with the year, make and model. Please leave out your VIN, plate and location.

## License

MIT; see `LICENSE`.

## Fonts

Orbitron and Rajdhani are used under the SIL Open Font License; see `OFL-orbitron.txt` and `OFL-rajdhani.txt`.
