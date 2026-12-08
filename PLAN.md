> **Direction change (latest):** the goal is now just a trip dashboard: trip timer, miles, average / moving speed, time stopped.
> No routing, no progress-against-route, no maps. The plan below is the old route-based design and is kept for history.
> `:engine` is now a small route-free tracker (`TripTracker`, 13 tests). The Android app is parked (see `settings.gradle.kts`;
> last working version `0f780cf`). Next: port the tracker into a fork of Open Launcher as a dashboard widget.

# ROADTRIP//GRID — plan & feasibility

A phone + Android Auto trip tracker. Enter `Harrisonburg, VA → Kalona, IA`, drive, and watch a
neon progress bar plus trip stats. No map.

Design language: **NEON//GRID Personal Design System** (artifact `62480b16-d5db-42b6-b07a-1de73c1a9289`).

---

## 1. Feasibility verdict

| Piece | Feasibility | Notes |
|---|---|---|
| Trip entry, route, progress along route | **High** | Standard: geocode → route polyline → snap GPS to it |
| Avg speed, moving vs. stopped time, ETA | **High** | Pure math on GPS samples |
| Per-state progress and time remaining | **High** | Bundle US state boundaries, intersect with the route once at trip creation, works offline |
| Neon Grid UI on the **phone** | **High** | Tokens port 1:1 to Compose |
| Neon Grid UI on **Android Auto** | **Medium — the one real risk** | See §2 |
| Publishing on Play Store with the Auto UI | **Low** | Auto has no "trip stats" app category. Personal sideload is fine |
| Building/testing in this cloud container | **Partial** | `dl.google.com` / Google Maven are blocked here, so no Android compile. See §6 |

**Bottom line:** doable. The tracking/stats half is routine. Android Auto is the half with a catch,
and it's solvable for a personal app, but not for a store release.

---

## 2. The Android Auto problem (read this first)

Android Auto does not let phone apps draw arbitrary UI on the car screen. Apps use the **Car App
Library** (`androidx.car.app`) and fill in **host-rendered templates** (List, Pane, Grid, Message…).
The car owns fonts, colors, and layout. Consequences:

- No Orbitron, no glow, no corner brackets in template UIs. You get text rows and small icons.
- No native progress-bar widget. Text bars (`▓▓▓▓░░░░`) work but look nothing like Neon Grid.
- App categories are restricted (media, messaging, navigation, POI, IoT, weather, parked-only
  categories). "Trip stats" isn't one.

**The workable route: declare the app in the *Navigation* category.** Navigation apps get a raw
`Surface` on the car display (`SurfaceCallback`) that they can draw on with Canvas/OpenGL. Nothing
requires it to contain a map. Draw the neon progress bar, big speed numbers, per-state bars and
scanlines there, using real Neon Grid colors and fonts, and put controls (pause, mark stop) in the
template's `ActionStrip`. `NavigationTemplate` also gives native ETA / remaining-distance chips.

Trade-offs:
- **Play Store:** Google reviews navigation apps for real turn-by-turn. This would be rejected.
  Run it through Android Auto's developer mode → **Unknown sources** (sideload). Fine for one user.
- **Safe area:** the host overlays template UI on the surface; we must respect
  `onVisibleAreaChanged` / `onStableAreaChanged` insets.
- **Input while driving:** no keyboard. All trip setup happens on the phone before departure; the car
  screen is glance-only.
- **Unverified assumption:** that `NavigationTemplate` accepts an empty/no-route state and that
  sideloaded nav-category apps appear in the launcher on current Android Auto. This is what the
  Phase 0 spike proves. *If it fails*, fallback is a `PaneTemplate` with big text rows plus a bitmap
  (Canvas-rendered, Orbitron) as the pane image: less glow, still glanceable.

I'm working from the Car App Library as I know it; Auto policy shifts, so Phase 0 re-checks current docs before anything else.

---

## 3. Architecture

```
:engine     pure Kotlin/JVM    ← route model, snapping, state segmentation, stats, ETA
:app        Android            ← phone UI (Compose), foreground location service, Room, trip setup
:car        Android            ← CarAppService + Surface renderer + ActionStrip
:design     Android            ← Neon Grid tokens, fonts, Compose components, shared Canvas drawing
```

- **Single source of truth:** a `TripRepository` exposing `StateFlow<TripSnapshot>`, fed by the
  foreground location service. Phone UI and car UI both just render the snapshot. Car app service
  runs in the same process as the phone app, so they share it directly.
- **`:engine` has zero Android deps** so it compiles and is unit-tested with plain Gradle, including
  here. Test by replaying recorded GPX files through it.
- **`:design` draws with Canvas** (not Compose-only) so the *same* neon bar/gauge code renders on
  the phone and on the car `Surface`.

### Data model (sketch)
```
Trip        id, origin, destination, polyline[], cumDistM[], plannedDurationS, stateSegments[]
StateSeg    code ("VA"), startDistM, endDistM, plannedDurationS
TrackPoint  t, lat, lon, speedMps, accuracyM, routeDistM          (Room, 1 sample / 2–5 s)
Stop        startT, endT, routeDistM
```
Everything shown is **derived from the track log**, so stats can be recomputed after a bug fix.

---

## 4. How each requested stat works

| Feature | Method |
|---|---|
| **Trip entry** | Geocode both ends (Nominatim/Photon or Google Geocoding) → route via OSRM / OpenRouteService / Google Routes → store polyline + per-segment durations. Cached; trip runs fully offline afterwards (rural WV/IA dead zones) |
| **Progress bar** | Snap each fix to the polyline (nearest segment within a forward-biased window so loops/overlaps don't jump backward) → `routeDistM / totalM` |
| **Per-state breakdown** | At trip creation, sample the polyline against a bundled simplified US-states GeoJSON (Census 20m, <1 MB) with point-in-polygon → state entry/exit distances. Offline, no reverse-geocode calls |
| **Avg speed** | Two numbers, both shown: *overall* (distance ÷ elapsed) and *moving* (distance ÷ moving time) |
| **Time stopped** | Stopped = speed < ~1.5 m/s for ≥ 45 s (hysteresis to ignore GPS jitter and traffic crawl). Total, count, longest. Optional manual "mark stop" (fuel/food) |
| **Time remaining (trip & per state)** | `remaining distance × planned pace × pace factor`, where pace factor = your actual vs. planned speed so far (smoothed). Gets honest as the day goes on |
| **Bonus** | Time banked/lost vs. plan, per-state elapsed, max speed, projected arrival, post-trip summary + GPX export |

Edge cases to handle deliberately: GPS accuracy filter (>30 m dropped), tunnels / signal loss
(dead-reckon on last speed, flag stale), detours/off-route (show "OFF ROUTE", keep counting distance,
re-snap when back), app killed mid-trip (foreground service + resume from Room).

---

## 5. Neon Grid → Android mapping

**Tokens** (from `colors_and_type.css`):

| Token | Value | Use here |
|---|---|---|
| `bg-void` | `#050508` | Screen background |
| `bg-card` | `#16161f` | Stat cards |
| `neon-cyan` | `#00f5ff` | Primary: progress fill, key numbers |
| `neon-magenta` | `#ff00aa` | Secondary: current state, pace |
| `neon-lime` | `#aaff00` | Ahead of plan / good |
| `neon-yellow` | `#ffee00` | Stopped timer, caution |
| `neon-red` | `#ff2052` | Off route, behind plan, GPS lost |
| `fg-primary / secondary / muted` | `#e8e8f0 / #8888aa / #44445a` | Text tiers |
| `border` | `#2a2a3a` | Card edges |

**Type:** Orbitron (big numbers, headings), Rajdhani (UI), Share Tech Mono (labels, caps +
`0.2em` tracking), VT323 (accent). The design system loads them from Google Fonts CSS, so **bundle
the TTFs in `res/font/`** (all OFL). Android can't use the CSS `@import`.

**Components:** 0 px radii; 1–2 px borders; corner-bracket motif via `drawBehind`; glow via
`BlurMaskFilter` / layered strokes (used sparingly, *one* primary neon per context); faint 48 px grid
and scanline overlays; `//` separators; lowercase mono labels. Motion: 150/300 ms, `cubic-bezier(0.16,1,0.3,1)`.

**Driving legibility override:** the design system's `fg-muted` (`#44445a`) on black fails contrast
for anything read at a glance. In the car UI use `fg-secondary` or brighter, 4.5:1 minimum, minimum
~32 sp for anything glanceable. I'll flag this in the code, not silently diverge.

### Car screen concept (landscape, glance-only)
```
┌──────────────────────────────────────────────────────────────┐
│ HARRISONBURG VA ▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸▸ KALONA IA     │
│ ██████████████████████████░░░░░░░░░░░░░░░░░░░░░░░░░░  58%    │
│  VA ██ WV █ OH ░░░ IN ░░ IL ░░░ IA ░░                        │
│                                                              │
│  MOVING AVG        STOPPED          IN OH          ETA       │
│  63 mph            1h 12m           2h 05m left    9:41 pm   │
│                                      [ PAUSE ] [ MARK STOP ] │
└──────────────────────────────────────────────────────────────┘
```

---

## 6. Phases

**Phase 0 — Spike (go/no-go).** 🟡 **Built, CI-verified, awaiting a device run.** `app/` is a Navigation-category
Car App whose `Surface` draws the full Neon Grid HUD (progress bar split by state, speed / moving avg / stopped / ETA /
remaining / per-state tiles), driven by the engine's drive simulator. One `NeonRenderer` serves both the phone preview
and the car. GitHub Actions builds the debug APK and asserts the merged manifest (nav category, both Car permissions,
fonts, boundary data). **Not yet verified:** that a real Android Auto host (DHU or car) accepts it and shows the Surface.
Test steps and a pass/fail table: `docs/ANDROID_AUTO_SPIKE.md`.

**Phase 1 — `:engine`.** ✅ **Done** (see `engine/README.md`). Route model, snapping, state segmentation,
moving/stopped detection, pace and ETA, a drive simulator, and 35 unit tests (all passing; CI in
`.github/workflows/engine.yml`). `./gradlew :engine:run` prints a full simulated Harrisonburg → Kalona drive.
Still to do here: replay a *real* recorded GPX once you have one, and check OSRM/Nominatim parsing against live
responses (the build sandbox can't reach them).

**Phase 2 — Phone app.** Trip setup (geocode/route/preview with state list), foreground location
service, Room, Neon Grid Compose screens (Setup · Live · Summary).

**Phase 3 — Car app.** Shared Canvas renderer on `Surface`, `ActionStrip` controls, insets, day/night
handling, ~1 Hz updates.

**Phase 4 — Polish.** Glitch/scanline touches, GPX export, trip history, battery tuning, crash-resume,
a real test drive.

**MVP = Phases 0–3.** Phase 1 is the bulk of the logic; Phase 0 is the biggest unknown and comes
first for that reason.

---

## 7. Risks

| Risk | Severity | Mitigation |
|---|---|---|
| Nav-category/Surface approach rejected or behaves differently on current Auto | **High** | Phase 0 spike before building more; PaneTemplate+bitmap fallback |
| Not publishable to Play with the Auto UI | Medium | Accept sideload-only (personal use) |
| GPS drift/loops break snapping | Medium | Forward-biased window, accuracy filter, GPX-replay tests |
| Routing API cost/limits | Low | One route per trip; OSRM/ORS free tiers suffice |
| Battery/thermal on long drives | Low | 1–2 s fixes, foreground service, no wakelocks beyond need |
| Can't compile Android here | Medium | `:engine` is pure JVM; Android modules built on your machine or CI |

## 7b. Head unit pivot (new information)

The car is an **aftermarket Android head unit (Android 13 per the owner, to be confirmed)** that installs APKs and auto-starts
Android Auto when the phone connects over Bluetooth. Android Auto fills the screen but the owner can switch back to the unit's
home screen. Google Maps and Podcast Addict run through the phone via Android Auto.

Consequences:
- Android Auto has fixed panels (navigation app, media app, calls/suggestions): a third-party HUD cannot take a "third of the
  screen" beside Maps and a podcast app. Our Auto service would *replace Maps* in the nav panel. Messaging/communication
  categories have no surface at all (notifications only).
- **Primary target is now the head unit itself:** install this APK on it, full-screen HUD, its own GPS, no phone or Android Auto
  involved. The owner flips between Android Auto and the home screen to glance at it.
- The Android Auto service stays in the code, dormant, until the car test says otherwise.
- Open Launcher (github.com/dw2lam/openlauncher) is a head-unit home screen with speed/trip-meter/altimeter widgets but no route
  or state tracking, and its widgets are hidden while Android Auto is up. Optional later: a floating/embedded HUD there.
- Head units are often offline: trip entry needs internet (phone hotspot) or a trip file made on the phone.
- Head unit location: use the platform `LocationManager` (many units have no Google Play Services, so no Fused provider).
- Tracking must survive switching to Android Auto (our app goes to the background): foreground service.

## 8. Decisions (settled)
- **Build:** GitHub Actions produces the sideloadable APK. No local Android Studio assumed.
- **Routing/geocoding:** ~~online OSRM + Nominatim~~ superseded: the head unit must work **completely offline** (connecting it to
  Wi-Fi or a hotspot is a pain). Routing is on-device BRouter (`:brouter`, vendored; `:offline` adapter `OfflineRouter`); map data
  is `.rd5` tiles loaded once. The OSRM/Nominatim URL builders stay in `:engine` as an optional online path.
- **Testing:** emulator / Android Auto Desktop Head Unit first, driven by the simulator in `:engine`; real head unit later.
- **Units:** miles / mph.

## 9. Next
1. Install on the head unit and try `FULL SCREEN HUD` with the simulated drive (`docs/HEAD_UNIT.md`). HUD layouts for ultra-wide,
   16:9, narrow panels and portrait are already adaptive and are rendered in CI (branch `ci-previews`).
2. Offline routing: **proven on real data** (CI workflow `offline-check`, tiles from brouter.de). Harrisonburg to Kalona needs
   5 of the 8 tiles in the corridor; the 8 tiles are 610 MB (39-116 MB each; the 5 needed are ~330 MB). BRouter picked
   VA > WV > MD > PA > OH > IN > IL > IA (I-81, I-68, PA/OH turnpikes, I-80): 879 mi, 17.8 h planned (49 mph average, so
   conservative), computed in ~34 s on a CI core with ~150 MB heap. Offline place search is done (`PlaceIndex`, 29,880 US places,
   MIT data). Still to do: map-data provisioning in the app (copy tiles by USB/file manager or one-time Wi-Fi download; show
   which tiles a trip needs), routing on a background thread with a progress screen (expect minutes on a head unit CPU, set
   `largeHeap`), and an optional via-point so the user can steer the route (e.g. via Columbus).
3. ~~Phase 2, head-unit first:~~ **built, untested on a device** (CI compiles it): foreground location service (platform GPS), trip entry (offline place search + `OfflineRouter`), persisted trip + event log for crash-resume, real controls (pause / resume / finish) replacing the sim taps.
4. Android Auto car test (`docs/ANDROID_AUTO_SPIKE.md`) stays optional.

Build notes: the spike is a single `:app` module (renderer + car + phone), not the `:design`/`:car` split sketched in §3;
we split once the spike proves out. Sandboxes that can't reach Google's Maven can still run `./gradlew :engine:test :offline:test -PnoAndroid=true`.
