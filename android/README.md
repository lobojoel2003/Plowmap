# Plowmap Driver (Android)

The in-cab app for Plowmap. A snowplow driver signs in to their truck on a cheap Android tablet,
gets the truck's published plow route from the town's Plowmap server, and follows it turn by
turn. While the truck drives, the app records its GPS track with the blade state, and the server
uses it to paint streets as plowed on the public map.

The app is built for night driving in a storm: a dark screen, large type, big buttons you can hit
with gloves on, voice prompts, and everything keeps working when the cell network drops.

## Features

- **Truck sign-in.** Choose the server, pick your truck from the list and enter the truck's PIN.
  The session lasts a full shift (the server's token is valid for 18 hours).
- **Turn-by-turn route.** A MapLibre map shows the town's streets, the route split into plow
  stretches (solid, in the route colour) and deadhead stretches (dashed grey), the part already
  driven (dimmed), the next maneuver point and the truck. The banner shows the maneuver arrow, the
  distance to it, the instruction and a "Then …" preview of the one after.
- **Same street, both directions.** Plow routes often drive a street out and back. The matcher
  uses the GPS heading and the progress so far, not just the nearest street, so it never jumps to
  the wrong side of the route.
- **Blade switch.** A large BLADE DOWN / BLADE UP button follows the route's plan. The driver can
  override it; the override lasts until the next instruction. Each GPS point carries the blade state.
- **Voice prompts.** About half a mile (800 m) before a maneuver, again at 500 ft (150 m), and at
  the maneuver, e.g. "In 500 feet, turn left onto Elm Street and plow 0.4 miles". Uses the
  tablet's text-to-speech engine and stays silent if there is none.
- **Off-route warning.** After three GPS fixes more than 50 m from the route the app says
  "Off route — return to the highlighted street". Plow routes are fixed, so it does not reroute.
- **Progress.** Percent of the route driven, time left (from the solver's planned duration) and
  distance left. Previous / Next buttons move through the instructions by hand when GPS is poor.
- **Works offline.** See [Offline behaviour](#offline-behaviour).
- **Tablet first.** Landscape and portrait layouts; the screen stays on while navigating.

## Requirements

- Android 8.0 (API 26) or newer. Google Play Services are not needed; location comes from the
  platform `LocationManager` (GPS, with the network provider as a fallback).
- A Plowmap web server (see the repository root) reachable from the tablet.
- To build: JDK 17. The Gradle wrapper downloads Gradle 9.9.4; the Android Gradle Plugin (9.5)
  needs the Android SDK with platform 37.1 (`ANDROID_HOME` or `sdk.dir` in `local.properties`).

## Build

```bash
cd android
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug   # tests and lint
```

The project has two modules:

| Module | What it is |
| --- | --- |
| `core` | Pure Kotlin, no Android: geometry, the route progress matcher, voice prompt timing, distance and time formatting. Fully unit tested. |
| `app` | The Android app: Jetpack Compose UI, MapLibre map, GPS tracking service, offline cache and the HTTP client. |

## Install

Enable USB debugging on the tablet, connect it and run:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

or `./gradlew installDebug`. Release APKs from CI can be copied to the tablet and opened there
(allow installs from that source when Android asks).

## Configure the server

On the sign-in screen enter the address of the town's Plowmap server and tap **Connect**, e.g.
`https://plowmap.mytown.gov` or `http://192.168.1.20:3000`. The address is remembered.

- If you leave out the scheme, the app uses `http://` for LAN addresses (IP addresses,
  `*.local`, names without a dot, or an explicit port) and `https://` for everything else.
- A path prefix is kept: `https://mytown.gov/plowmap` calls `https://mytown.gov/plowmap/api/driver/...`.
- The default, `http://10.0.2.2:3000`, is the development machine as seen from the Android emulator.

**Plain HTTP is allowed** (`usesCleartextTraffic` and `res/xml/network_security_config.xml`)
because many towns run the server on the town hall network without TLS. Use HTTPS whenever the
server is reachable from the internet; the driver PIN and session token travel in these requests.

The app talks to the driver endpoints documented in [`docs/api.md`](../docs/api.md), section 1.

## Permissions

| Permission | Why |
| --- | --- |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | Follow the route and record where the truck plowed. Asked for when the route screen opens. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION` | Keep recording while the screen is off or another app is in front, shown by the "Plowmap is recording Truck 3" notification. |
| `POST_NOTIFICATIONS` (Android 13+) | Show that notification. Recording works without it, the notification is just hidden. |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Talk to the Plowmap server and download map tiles. |

Background location ("Allow all the time") is not needed: recording runs in a foreground service
started while the app is open. Recording stops when the driver signs out.

## Offline behaviour

Storms knock out cell coverage, so nothing in the cab depends on a live connection:

- **Route and streets.** The last route and the town's street map are saved on the tablet. If the
  server can't be reached, the app opens the saved copy and says
  "Offline — using saved route from 6:12 AM".
- **GPS track.** Every point is written to a queue file on the tablet first
  (`files/positions/truck-<id>.jsonl`, one JSON object per line). An uploader sends the queue in
  order, in batches of up to 500 points, every 15 seconds, and backs off up to 5 minutes while the
  server is unreachable. Points are deleted only after the server accepted them; re-sending a
  batch is harmless. The queue is kept per truck and survives restarts.
- **Map.** When the town has no basemap (`style_url` is null) the map draws only Plowmap's layers
  on a plain background, which needs no network at all. When the town configured a basemap, the
  **Save map** button downloads its tiles for the route area (zoom 11–17) into MapLibre's offline
  database. If the basemap can't load, the app falls back to the plain background.
- **Expired session.** If the server answers 401, uploading stops, the app returns to the sign-in
  screen with "Signed out — log in again", and the queued points are sent after the next sign-in.

## Versioning and release builds

- `VERSION_NAME` in `gradle.properties` is the app version (`1.0.0`).
- `versionCode` is derived from it: `major * 10000 + minor * 100 + patch` (1.0.0 is 10000).
- CI sets `BUILD_NUMBER` and `GIT_SHA`; they are compiled into `BuildConfig` and shown on the
  sign-in screen as `v1.0.0 (build 42) · 3f0c1a2`. Local builds show `build 0`.

Release builds are minified with R8. They are signed with the release key when all four of these
environment variables are set, and with the debug key otherwise (so CI artifacts still install):

| Variable | Meaning |
| --- | --- |
| `PLOWMAP_KEYSTORE_FILE` | Path to the keystore file |
| `PLOWMAP_KEYSTORE_PASSWORD` | Keystore password |
| `PLOWMAP_KEY_ALIAS` | Key alias |
| `PLOWMAP_KEY_PASSWORD` | Key password |

```bash
keytool -genkeypair -v -keystore plowmap-release.jks -alias plowmap \
  -keyalg RSA -keysize 4096 -validity 10000
PLOWMAP_KEYSTORE_FILE=$PWD/plowmap-release.jks PLOWMAP_KEYSTORE_PASSWORD=... \
PLOWMAP_KEY_ALIAS=plowmap PLOWMAP_KEY_PASSWORD=... BUILD_NUMBER=42 ./gradlew assembleRelease
```

Keep the keystore out of the repository; Android only installs updates signed with the same key.

## How navigation works

`core` holds the logic, with no Android dependencies:

- `RouteProgressTracker` matches each GPS fix to the route path. It searches up to 2 km ahead of
  the last match (and 30 m behind, for GPS jitter), rejects path segments pointing more than 60°
  away from the GPS course when the truck moves faster than 2 m/s, and prefers small forward
  progress over jumps. After three unmatched fixes or 30 s without a match it searches the whole
  route, which recovers from GPS gaps and detours.
- The current instruction is the last one whose maneuver point is at or behind the matched
  position; each instruction's `plow` flag sets the planned blade state.
- `VoicePromptScheduler` decides what to say and speaks each prompt once per instruction.
- `DistanceFormatter`: feet in steps of 50 below 0.1 mi, then miles with one decimal; metres in
  steps of 10 below 1 km, then kilometres with one decimal.

## License

AGPL-3.0, like the rest of the Plowmap app. See [`LICENSE`](../LICENSE).
