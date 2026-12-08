# Android Auto spike: does a navigation-category app render a custom Neon Grid HUD?

**Question (Phase 0 go/no-go):** can a sideloaded navigation-category Car App draw our own HUD on the car display,
with no map, plus show up and behave on a real Android Auto host?

**What the spike is:** `app/` is a minimal Android app whose `TripCarAppService` is declared in the NAVIGATION category.
It shows a `NavigationTemplate` (one action button + native ETA chip) over a `Surface` that `NeonRenderer` draws on.
The "GPS" is the engine's drive simulator, replayed at 120x or 600x, so the full Harrisonburg -> Kalona trip plays out
in minutes with no car and no location permission.

## 1. Get the APK

GitHub -> **Actions** -> latest `android` run -> artifact **roadtrip-grid-debug-apk** (a zip; unzip to `app-debug.apk`).

Install on your phone: `adb install -r app-debug.apk` (or copy to the phone and open it; allow installs from that source).

## 2. Phone-only check (no Android Auto needed)

Open **Roadtrip//Grid**. You should see the HUD preview. Tap **sim 600x**: the bar fills, states change
VA > WV > OH > IN > IL > IA, stops appear (yellow "STOPPED NOW"), ETA updates. This is the exact drawing code the car uses.

## 3. Android Auto via the Desktop Head Unit (DHU), no car needed

1. Phone: Android Auto settings -> tap **Version** 10 times -> developer mode on.
2. Android Auto -> three dots -> **Developer settings** -> enable **Unknown sources**, then three dots -> **Start head unit server**.
3. Computer (with Android SDK platform-tools + the DHU from SDK Manager > "Android Auto Desktop Head Unit Emulator"):
   ```bash
   adb forward tcp:5277 tcp:5277
   ```
   ```bash
   desktop-head-unit
   ```
4. In the DHU: open the app launcher / navigation, pick **Roadtrip//Grid**.

## 4. On your car's head unit (later)

Same phone settings (steps 3.1 and 3.2, but no "Start head unit server"), plug in / connect wirelessly.
Unknown-sources apps appear in the car launcher like any other.

## What to check, and what each result means

| Check | Pass | If it fails |
|---|---|---|
| App appears in the car launcher / nav list | Proceed | Missing Unknown sources, or category/manifest rejected. Check `adb logcat -s CarApp RoadtripGrid` |
| Neon HUD visible on the car screen (not black/blank) | **Core assumption holds** | Blank + "surface available" log line = draw problem; no log line = host never gave a Surface (template/category issue) |
| Text/bars fit and nothing important hidden under host UI | Insets OK | Compare the `visible area` log with what's cut off |
| **START SIM** action button works; bar animates ~10 fps | Template + Surface cooperate | Note actual smoothness and any host throttling |
| Native ETA chip shows after the sim starts | `TravelEstimate` OK | Template validation exception in logcat; the chip is optional, we can drop it |
| Readable at arm's length on a real/DHU screen | Typography OK | Note which sizes are too small; sizes are all multiples of `u` in `NeonRenderer` |
| Survives night/day mode, screen on/off, reconnect | Robust | Note it |

**Please report back:** pass/fail per row, a DHU screenshot, and any `RoadtripGrid` / `CarApp` logcat errors.

## If the Surface route is rejected

Fallback (already planned): `PaneTemplate` with big text rows plus a Canvas-rendered bitmap as the pane image.
Less glow, still glanceable. We'd decide after seeing exactly how it failed.

## Experiments, if needed (all small)

- Call `NavigationManager.navigationStarted()` when the sim starts (some hosts treat nav apps differently while "navigating").
- Add a `RoutingInfo`/`MessageInfo` card to the template to see how it composes with the Surface.
- Try `minCarApiLevel` 2+ and the newer Car App Library if the host complains.
