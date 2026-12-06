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

## License

MIT; see `LICENSE`.

## Fonts

Orbitron and Rajdhani are used under the SIL Open Font License; see `OFL-orbitron.txt` and `OFL-rajdhani.txt`.
