package app.roadtrip.grid

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.roadtrip.engine.Fix
import app.roadtrip.engine.Place
import app.roadtrip.engine.StoredTrip
import app.roadtrip.engine.TrackEvent
import app.roadtrip.engine.Trip
import app.roadtrip.engine.TripSnapshot
import app.roadtrip.engine.TripStatus
import app.roadtrip.engine.TripTracker
import app.roadtrip.engine.TripFactory
import app.roadtrip.engine.sim.DriveSimulator
import app.roadtrip.engine.sim.SampleRoutes
import app.roadtrip.engine.sim.SimConfig
import app.roadtrip.engine.sim.SimStop
import app.roadtrip.offline.OfflineRouter
import app.roadtrip.offline.PlaceIndex
import app.roadtrip.offline.RouteOptions
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Single source of truth shared by the phone UI, the full-screen HUD and the Android Auto screen (same process).
 *
 * Sources of the trip on screen: [Source.LIVE] is a real trip (planned offline, tracked from GPS, stored on disk so it
 * survives the app being killed); [Source.SIM] is the demo drive. Everything runs on the main thread; routing,
 * downloads and loading use background threads and post their results back.
 */
object TripRepository {
    enum class Source { NONE, SIM, LIVE }

    class PlanRequest(val origin: Place, val destination: Place, val via: Place?, val options: RouteOptions = RouteOptions())

    private const val TICK_MS = 100L
    private const val MILE = 1609.344

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()

    // ---- what the UI shows
    var source = Source.NONE; private set
    var trip: Trip? = null; private set
    var snapshot: TripSnapshot? = null; private set
    var speedup = 120; private set

    // ---- planning / map data
    var planning = false; private set
    var planStartedMs = 0L; private set
    var planNote: String? = null; private set
    var missingTiles: List<String> = emptyList(); private set
    var downloading = false; private set
    private var pendingPlan: PlanRequest? = null
    @Volatile private var cancelDownload = false

    @Volatile var places: PlaceIndex? = null; private set

    private lateinit var appCtx: Context
    private lateinit var store: TripStore
    private var tracker: TripTracker? = null

    // ---- simulator
    private var simTrip: Trip? = null
    private var simBuilding = false
    private var simRunning = false
    private var fixes: List<Fix> = emptyList()
    private var simStartMs = 0L
    private var simNowMs = 0L
    private var simIdx = 0

    fun addListener(l: Runnable) { listeners.addIfAbsent(l) }
    fun removeListener(l: Runnable) { listeners.remove(l) }
    private fun changed() { listeners.forEach { it.run() } }

    /** True while time is passing on screen (a live trip that is RUNNING, or the demo drive). */
    val running: Boolean get() = when (source) {
        Source.LIVE -> tracker?.status == TripStatus.RUNNING
        Source.SIM -> simRunning
        Source.NONE -> false
    }

    val liveStatus: TripStatus? get() = if (source == Source.LIVE) tracker?.status else null

    /** A live trip that has begun and not arrived: planning another would throw it away. */
    val tripInProgress: Boolean get() = liveStatus == TripStatus.RUNNING || liveStatus == TripStatus.PAUSED

    // ================================================================ loading

    /** Idempotent. Loads the stored trip (and replays its events) and the place index in the background. */
    fun ensureLoaded(ctx: Context) {
        if (::appCtx.isInitialized) return
        appCtx = ctx.applicationContext
        store = TripStore(File(appCtx.filesDir, "trip"))
        Thread { places = PlaceIndex.bundled(); main.post { changed() } }.start()
        Thread {
            val stored = try { store.loadTrip() } catch (e: Exception) { null }
            if (stored != null) {
                val t = stored.toTrip()
                val tr = TripTracker.replay(t, store.loadEvents())
                main.post { if (source == Source.NONE) adopt(t, tr) }
            }
        }.start()
    }

    private fun adopt(t: Trip, tr: TripTracker) {
        source = Source.LIVE; trip = t; tracker = tr
        snapshot = tr.snapshot(System.currentTimeMillis())
        if (tr.status == TripStatus.RUNNING) { LocationService.start(appCtx); startTicker() }
        changed()
    }

    // ================================================================ planning

    /** Route offline, then store the trip. Missing map tiles are reported in [missingTiles] instead. */
    fun plan(req: PlanRequest) {
        if (planning || downloading || tripInProgress) return
        pendingPlan = req
        planNote = null; missingTiles = emptyList()
        planning = true; planStartedMs = System.currentTimeMillis()
        changed(); startPlanTicker()
        val ctx = appCtx
        Thread {
            var missing: List<String> = emptyList()
            var error: String? = null
            var stored: StoredTrip? = null
            var newTrip: Trip? = null
            try {
                val profiles = MapData.profileDir(ctx)
                OfflineRouter.installProfile(profiles)
                val router = OfflineRouter(MapData.segmentDir(ctx), profiles)
                val points = listOfNotNull(req.origin.location, req.via?.location, req.destination.location)
                missing = router.missingTiles(points)
                if (missing.isEmpty()) {
                    val data = router.route(req.origin.location, req.destination.location, listOfNotNull(req.via?.location), req.options)
                    val s = StoredTrip(System.currentTimeMillis().toString(), req.origin.displayName, req.destination.displayName, data)
                    newTrip = s.toTrip()
                    store.saveTrip(s)
                    stored = s
                }
            } catch (e: OutOfMemoryError) {
                error = "Ran out of memory while routing. Try a shorter trip or add a via point."
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
            main.post {
                planning = false
                missingTiles = missing
                planNote = error ?: if (missing.isNotEmpty()) "Missing ${missing.size} map tiles: ${missing.joinToString(", ") { it.removeSuffix(".rd5") }}" else null
                val t = newTrip
                if (stored != null && t != null) {
                    simRunning = false; main.removeCallbacks(simTick)
                    source = Source.LIVE; this.trip = t
                    tracker = TripTracker(t)
                    snapshot = tracker!!.snapshot(System.currentTimeMillis())
                    pendingPlan = null
                }
                changed()
            }
        }.start()
    }

    /** Fetch the tiles listed in [missingTiles] (needs internet once), then plan again. */
    fun downloadMissing() {
        val names = missingTiles
        val req = pendingPlan
        if (names.isEmpty() || downloading || planning) return
        downloading = true; cancelDownload = false; planNote = "Starting download..."
        changed()
        val dir = MapData.segmentDir(appCtx)
        Thread {
            val failed = TileDownloader(dir).download(names, { cancelDownload }) { p ->
                val mb = p.doneBytes / 1_000_000; val tot = p.totalBytes / 1_000_000
                main.post { planNote = "Downloading ${p.index + 1}/${p.count} ${p.name.removeSuffix(".rd5")}: $mb of $tot MB"; changed() }
            }
            main.post {
                downloading = false
                if (failed.isEmpty()) {
                    missingTiles = emptyList(); planNote = null
                    changed()
                    if (req != null) plan(req)
                } else {
                    missingTiles = failed.keys.toList()
                    planNote = "Could not download: " + failed.entries.joinToString("; ") { "${it.key.removeSuffix(".rd5")} (${it.value})" }
                    changed()
                }
            }
        }.start()
    }

    fun cancelDownload() { cancelDownload = true }

    private val planTicker = object : Runnable {
        override fun run() { if (planning) { changed(); main.postDelayed(this, 1000) } }
    }
    private fun startPlanTicker() { main.removeCallbacks(planTicker); main.postDelayed(planTicker, 1000) }

    // ================================================================ live trip controls

    fun begin() {
        val tr = tracker ?: return
        if (source != Source.LIVE || tr.status != TripStatus.NOT_STARTED) return
        record(TrackEvent.Start(System.currentTimeMillis()))
        LocationService.start(appCtx)
        startTicker()
    }

    fun pause() { if (tracker?.status == TripStatus.RUNNING) { record(TrackEvent.Pause(System.currentTimeMillis())); LocationService.stop(appCtx) } }

    fun resume() {
        if (tracker?.status == TripStatus.PAUSED) { record(TrackEvent.Resume(System.currentTimeMillis())); LocationService.start(appCtx); startTicker() }
    }

    /** Throw the current trip away (stops tracking, deletes the stored copy). */
    fun endTrip() {
        LocationService.stop(appCtx)
        main.removeCallbacks(ticker)
        store.clear()
        tracker = null; trip = null; snapshot = null; source = Source.NONE
        planNote = null; missingTiles = emptyList()
        changed()
    }

    private fun record(e: TrackEvent) {
        val tr = tracker ?: return
        tr.apply(e)
        store.append(e)
        snapshot = tr.snapshot(e.timeMs)
        changed()
    }

    /** From [LocationService]. */
    fun onFix(fix: Fix) {
        val tr = tracker ?: return
        if (source != Source.LIVE) return
        if (tr.status != TripStatus.RUNNING) { LocationService.stop(appCtx); return }
        val e = TrackEvent.Gps(fix)
        tr.apply(e)
        store.append(e)
        snapshot = tr.snapshot(fix.timeMs)
        if (tr.status == TripStatus.ARRIVED) { LocationService.stop(appCtx); main.removeCallbacks(ticker) }
        changed()
    }

    /** Once a second while running, so clocks, stop timers and "GPS lost" tick even between fixes. */
    private val ticker = object : Runnable {
        override fun run() {
            val tr = tracker ?: return
            if (source != Source.LIVE || tr.status != TripStatus.RUNNING) return
            snapshot = tr.snapshot(System.currentTimeMillis())
            changed()
            main.postDelayed(this, 1000)
        }
    }
    private fun startTicker() { main.removeCallbacks(ticker); main.postDelayed(ticker, 1000) }

    // ================================================================ one button for the head unit / car

    /** Label for the single action on the car screen. */
    fun primaryLabel(): String = when (source) {
        Source.LIVE -> when (tracker?.status) {
            TripStatus.RUNNING -> "PAUSE"
            TripStatus.PAUSED -> "RESUME"
            TripStatus.ARRIVED -> "ARRIVED"
            else -> "READY"
        }
        else -> if (simRunning) "STOP SIM" else "START SIM"
    }

    fun primaryAction() {
        when (source) {
            Source.LIVE -> when (tracker?.status) {
                TripStatus.RUNNING -> pause()
                TripStatus.PAUSED -> resume()
                else -> {}
            }
            else -> toggleSim()
        }
    }

    // ================================================================ demo drive

    /** Plays the sample Harrisonburg -> Kalona trip faster than real time. Not available while a real trip exists. */
    fun startSim(speedup: Int = this.speedup) {
        if (source == Source.LIVE) return
        this.speedup = speedup
        val t = simTrip
        if (t == null) {
            if (simBuilding) return
            simBuilding = true
            Thread {
                val route = SampleRoutes.harrisonburgToKalona()
                val built = TripFactory.create("sim", SampleRoutes.ORIGIN, SampleRoutes.DESTINATION, route)
                val sim = DriveSimulator.generate(
                    route,
                    SimConfig(
                        stops = listOf(
                            SimStop((150 * MILE), 8 * 60), SimStop((210 * MILE), 20), SimStop((380 * MILE), 35 * 60),
                            SimStop((470 * MILE), 20), SimStop((600 * MILE), 6 * 60),
                        ),
                    ),
                )
                main.post { simTrip = built; fixes = sim.fixes; simStartMs = sim.startMs; simBuilding = false; startSim(speedup) }
            }.start()
            return
        }
        main.removeCallbacks(simTick)
        source = Source.SIM; trip = t
        tracker = TripTracker(t).also { it.start(simStartMs) }
        simIdx = 0; simNowMs = simStartMs
        snapshot = tracker!!.snapshot(simStartMs)
        simRunning = true
        changed()
        main.postDelayed(simTick, TICK_MS)
    }

    fun stopSim() {
        if (source != Source.SIM) return
        main.removeCallbacks(simTick)
        simRunning = false
        changed()
    }

    /** Leave the demo and show the empty HUD again. */
    fun clearSim() {
        if (source != Source.SIM) return
        stopSim(); source = Source.NONE; trip = null; snapshot = null; tracker = null
        changed()
    }

    fun toggleSim() { if (simRunning) stopSim() else startSim() }

    private val simTick = object : Runnable {
        override fun run() {
            val tr = tracker ?: return
            if (source != Source.SIM) return
            simNowMs += speedup * TICK_MS
            while (simIdx < fixes.size && fixes[simIdx].timeMs <= simNowMs) tr.apply(TrackEvent.Gps(fixes[simIdx++]))
            snapshot = tr.snapshot(simNowMs)
            if (tr.status == TripStatus.ARRIVED || simIdx >= fixes.size) simRunning = false
            changed()
            if (simRunning) main.postDelayed(this, TICK_MS)
        }
    }
}
