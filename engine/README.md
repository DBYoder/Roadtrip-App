# :engine

Pure Kotlin/JVM trip logic. **No Android dependencies**, so it builds and tests anywhere (`./gradlew :engine:test`)
and is shared by the phone app and the Android Auto screen.

## Flow

```kotlin
// 1. Trip setup (phone, online). The app does the HTTP; the engine builds URLs and parses bodies.
val places  = NominatimSpec.parse(httpGet(NominatimSpec.searchUrl("Kalona, IA")))
val data    = OsrmSpec.parse(httpGet(OsrmSpec.routeUrl(origin, destination)))
val trip    = TripFactory.fromRouteData("trip-1", "Harrisonburg, VA", "Kalona, IA", data)
// trip.states = [VA 91.8 mi, WV 133 mi, ...] computed offline from the bundled boundaries.

// 2. Driving (foreground location service). Everything is an event, so the log can be persisted & replayed.
val tracker = TripTracker(trip)
tracker.start(now)
tracker.apply(TrackEvent.Gps(Fix(timeMs, lat, lon, speedMps = loc.speed.takeIf { loc.hasSpeed() }, accuracyM = ...)))
tracker.pause(now); tracker.resume(now)          // overnight stops etc.

// 3. UI tick (1 Hz) and on each fix — phone and car both render this same object.
val snap: TripSnapshot = tracker.snapshot(System.currentTimeMillis())

// 4. App restarted mid-trip? Replay the stored event log.
val tracker = TripTracker.replay(trip, storedEvents)
```

## What's measured, and how

| Stat | Definition |
|---|---|
| Progress | GPS snapped to the route polyline in a forward-biased window; never moves backwards; off-route flagged at >120 m, rejoined automatically |
| Stop | Under 1.5 m/s (~3.4 mph) for 45 s straight (backdated to when you slowed). Red lights and crawling traffic are not stops |
| Moving avg speed | Distance driven / (elapsed − stopped). Overall avg uses elapsed. Distance integrates Doppler speed, not position jitter |
| Pace factor | Your driving time vs planned, measured after the first 5 km and shrunk toward 1.0 early on |
| ETA | now + remaining planned drive × pace factor, plus your observed stop rate once 20 min of driving exist |
| Per state | Entry time, time in state, stopped time in state, avg moving speed, and pace-adjusted time/distance remaining |
| Clocks | Pausing excludes the gap from every clock; pausing mid-stop closes the stop |

Bad data handling: fixes worse than 50 m accuracy are dropped; implied speed >70 m/s is a glitch and dropped
(3 in a row are believed); >10 s without a fix flags `gpsStale`.

## `sim/` — drive without driving

`DriveSimulator` generates a deterministic, noisy 1 Hz GPS stream (stops, red lights, dropouts, glitches,
detours) over any `Route`. `SampleRoutes.harrisonburgToKalona()` is a synthetic stand-in route. Used by the tests,
and meant for the emulator / Android Auto Desktop Head Unit: replay `Fix`es into the same `TripTracker`.

```
./gradlew :engine:run      # prints a full simulated Harrisonburg -> Kalona drive
```

## Known limits

- **State boundaries are coarse** (`us-states.geojson`, ~3.5k vertices for the whole US). Crossings can be off by a few
  km, more on rivers. Swapping in a finer file is a data change, no code change.
- **OSRM/Nominatim parsing is tested against hand-written fixtures**, not live responses (the build sandbox blocks those
  hosts). Verify against a real response on first run; per-edge durations fall back to uniform if the arrays don't line up.
- Public OSRM and Nominatim are demo servers: light personal use only, send a real User-Agent to Nominatim, ~1 req/s.
- Miles/mph only.
