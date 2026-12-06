# Otto / CarDash

An Android car dashboard for a tablet mounted in place of the radio: live-traffic maps and navigation,
OBD-II vehicle data over Bluetooth, music controls, and "Otto", a voice assistant.

Built for a Samsung Galaxy Tab S7 (landscape, Android 13). Kotlin + Jetpack Compose.

## Features

- **Maps and navigation** — MapLibre map, TomTom live traffic and routing, 3D view while navigating,
  speed-limit sign, category search (gas, food, coffee…) shown as pins, offline map regions.
- **Vehicle data** — speed, rpm, coolant, fuel, mpg, voltage and trouble codes from an ELM327 adapter
  (Bluetooth classic or BLE). Read-only CAN bus recorder for finding body signals.
- **Seven dashboard styles** — Default, Fancy, Aero, Tesla, Trio, Glass, Holo.
  Nothing scrolls; controls are biased to the driver's side.
- **Music** — now-playing card for whatever app is playing, thumbs up/down for Pandora,
  swipe left for the next track, tap to swap music and map between the big and small panels.
- **Otto** — "Hey Otto" wake word (offline, Vosk), speech in and out, Gemini for understanding,
  with a keyword fallback when offline.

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

## Otto Companion (phone app)

`phone/` is a small Android phone app that sends destinations to the dashboard: share an address from Maps or any
app and it shows on the tablet with a Go button. Pair it once by scanning the code under Settings, Phone. The two
talk directly over the Wi-Fi or hotspot they share (port 47115), encrypted with a secret that only crosses in that
code; there is no server and no account. Otto listens on the network only while a phone is paired or the pairing
code is showing, and reads nothing from a caller that cannot prove it holds a pairing secret. `link/` holds the
protocol both apps share, with its tests.

## Updating

Settings, System, "Check for updates" looks at this project's GitHub releases, downloads a later one, checks the
file against the size and SHA-256 GitHub lists, and hands it to Android to install. It runs only when tapped and
sends nothing about the tablet. A copy you built yourself is signed with your own key, so a release cannot
install over it; Otto says so rather than failing silently.

## Vehicles and vehicle packs

Otto works with any car that has a standard OBD-II port (1996 on): gauges, trouble codes, the health checks, trips and the service log need nothing else. Add your vehicle under Settings, Vehicle; when the adapter reports a VIN Otto has no profile for, the vehicle is added under the name the VIN gives and marked as needing its tank size, usual economy and engine size.

Readings beyond standard OBD (doors, lamps, and more to come) are different on every vehicle. Otto keeps them out of the code, in a **vehicle pack**: a small JSON file in `app/src/main/resources/packs/` that names the modules to ask, the page of live data to read, and which bit or byte is which signal. `nissan-armada-2009.json` is the first.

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

## License

MIT; see `LICENSE`.

## Fonts

Orbitron and Rajdhani are used under the SIL Open Font License; see `OFL-orbitron.txt` and `OFL-rajdhani.txt`.
