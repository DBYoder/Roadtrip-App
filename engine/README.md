# :engine

Pure Kotlin/JVM trip tracker. **No Android dependencies**: `./gradlew :engine:test`.

```kotlin
val tracker = TripTracker()
tracker.start(now)
tracker.apply(TrackEvent.Gps(Fix(timeMs, lat, lon, speedMps = loc.speed.takeIf { loc.hasSpeed() }, accuracyM = ...)))
tracker.pause(now); tracker.resume(now); tracker.finish(now)
val s = tracker.snapshot(now)   // elapsed / moving / stopped time, distance, speeds, stops
```

- Distance integrates the device's Doppler speed (position deltas inflate ~2% from GPS jitter).
- A *stop* is under 1.5 m/s for 45 s or more (backdated to when you slowed), so lights and traffic don't count.
- Bad fixes (poor accuracy, 70 m/s jumps, duplicates) are dropped.
- Everything is an event, so a trip can be stored with `EventLog` (append-only text lines) and replayed with `TripTracker.replay`.
- `sim.DemoDrive` generates a deterministic fake drive for tests and demos.
