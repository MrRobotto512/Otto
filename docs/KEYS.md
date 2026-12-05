# Keys

Otto uses three outside services. Each person who installs Otto uses a free key from their own account, entered
on the tablet in **Settings, Keys**. Otto runs without any of them, with less.

| Key | What it switches on | Without it | Where to get it |
|---|---|---|---|
| TomTom | Place search, traffic on routes and the map, speed limits | A simpler place search, no traffic, no speed limits | developer.tomtom.com: make an account, copy the key from its dashboard |
| Gemini | Otto understanding everyday speech, and the deals lookup | Fixed voice commands only | aistudio.google.com: sign in with a Google account, choose Get API key |
| YouTube | Finding a video by name ("play the ... video") | Saved channels still play | Google Cloud console: make a project, enable YouTube Data API v3, create an API key |

## Entering a key

Each row has four buttons while it has no key:

- **Get a key** opens the service's page in the tablet's browser.
- **Paste** takes the key from the clipboard. Copying it in the tablet's browser and pasting is the easiest way.
- **Scan** reads a QR code holding the key, using the scanner in Google Play services (Otto asks for no camera
  permission). Make the QR code with something that works offline; do not paste a key into a QR website.
- **Type** opens a box at the top of the page.

Otto tests a key as soon as it is saved, with one small request to the service, and shows **Working** or the
service's own reason for refusing it. **Test** repeats that. **Remove** deletes the key from the tablet.

## Where keys are kept

- On the tablet only, encrypted with a lock held in the tablet's key store, in a file left out of Android backups
  and device-to-device transfers.
- Only the last four characters are ever shown again.
- What Otto uses counts against the free allowance of the account the key came from.

## Building a copy to share

    gradle assembleDebug -PpublicBuild

builds a copy with no keys inside it; it shows a welcome card on first start that leads to the Keys page.
Without `-PpublicBuild`, keys in `local.properties` (`tomtom.key`, `gemini.key`, `youtube.key`) are built in, which
is for your own tablets only: never hand that copy to anyone else. A key entered on the tablet is used in place
of a built-in one.
