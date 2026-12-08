# Running Roadtrip//Grid on the head unit

The head unit is an Android device, so the app runs on it directly: its own GPS, no phone, no Android Auto.

## Install
1. On the head unit, open this link in its browser (or download on a phone/PC and copy via USB stick):
   https://github.com/DBYoder/Roadtrip-App/releases/download/spike-latest/roadtrip-grid-debug.apk
2. Allow "install unknown apps" for that browser/file manager when asked, then open the APK.
   (Needs Android 8.0+; minSdk is 26.)

## Map data (once, then everything works offline)
Routing uses BRouter tiles (`.rd5`, 5x5 degree squares, 40-120 MB each in the eastern US). Pick one:
- **Whole US on a USB stick or SD card (recommended):** on a PC run `tools/fetch-us-tiles.sh /path/to/stick/RoadtripGrid/segments`
  (about 60 tiles, probably several GB; it is resumable). Plug it into the head unit, open the app and tap
  **GRANT ALL FILES ACCESS** once. The MAP DATA section then shows the tile count and folder. All tiles must be in one folder.
- **Just what a trip needs:** plan the trip; if tiles are missing the app lists them and **DOWNLOAD MISSING MAP TILES** fetches
  them over any Wi-Fi/hotspot, one time. (Harrisonburg to Kalona needs 5 tiles, about 330 MB.)
- **Copy files yourself:** into `Android/data/app.roadtrip.grid/files/segments` (some file managers cannot open that folder on Android 11+)
  or `RoadtripGrid/segments` in shared storage.

This is separate from any offline map you put on the unit for a navigation app (OsmAnd, Organic Maps): those formats are not
interchangeable, but both can sit on the same unit.

## Use it
1. **PLAN A TRIP:** type a start and destination (suggestions come from a built-in US place list, no internet); **HERE** uses the
   unit's last GPS position. Optional **via** steers the route (the router may pick turnpikes; a via such as Columbus changes that).
2. **PLAN ROUTE** takes seconds on a PC and probably minutes on a head unit (a timer is shown). The screen stays on meanwhile.
3. **BEGIN TRIP** when you set off (asks for location permission once). Tracking runs in a foreground service, so it keeps going
   when you switch to Android Auto or another app. **PAUSE / RESUME / END TRIP** are on the same screen.
4. **FULL SCREEN HUD** is the in-car view. If the app is killed mid-trip it restores the trip and its history when reopened.

## Demo (no GPS needed)
**SIM 120x / 600x** plays a simulated Harrisonburg to Kalona drive (shown only when no real trip exists). In the full-screen HUD, tap
starts/stops the demo; long-press or Back exits.

## Please report
- Head unit screen resolution (or just a photo of the HUD on it) and Android version (Settings -> About).
- Does it fit the screen? Anything cut off, too small to read at a glance, or too bright at night?
- Does it keep running/awake, and does switching to Android Auto and back behave?
- Does the unit have GPS (does HERE find a position, and does a trip start tracking)?
- How long does PLAN ROUTE take for a long trip, and does it finish without running out of memory?
- Can the app see the tiles on your USB stick / SD card after granting all files access?
