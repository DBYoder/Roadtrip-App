package app.roadtrip.grid

import android.os.Handler
import android.os.Looper
import app.roadtrip.engine.Fix
import app.roadtrip.engine.Trip
import app.roadtrip.engine.TripFactory
import app.roadtrip.engine.TripSnapshot
import app.roadtrip.engine.TripStatus
import app.roadtrip.engine.TripTracker
import app.roadtrip.engine.TrackEvent
import app.roadtrip.engine.sim.DriveSimulator
import app.roadtrip.engine.sim.SampleRoutes
import app.roadtrip.engine.sim.SimConfig
import app.roadtrip.engine.sim.SimStop
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Single source of truth shared by the phone UI and the Android Auto screen (same process).
 * SPIKE: the "GPS" is the engine's drive simulator, replayed faster than real time so the whole
 * Harrisonburg -> Kalona trip plays out in a few minutes. Real location comes later; nothing else changes.
 * Main thread only (except the one-time loader).
 */
object TripRepository {
    private const val TICK_MS = 100L
    private const val MILE = 1609.344

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()

    var trip: Trip? = null; private set
    var snapshot: TripSnapshot? = null; private set
    var running = false; private set
    var speedup = 120; private set

    private var loading = false
    private var fixes: List<Fix> = emptyList()
    private var startMs = 0L
    private var simNowMs = 0L
    private var idx = 0
    private var tracker: TripTracker? = null

    fun addListener(l: Runnable) { listeners.addIfAbsent(l) }
    fun removeListener(l: Runnable) { listeners.remove(l) }
    private fun changed() { listeners.forEach { it.run() } }

    /** Builds the trip and the simulated drive on a background thread (takes ~1 s). Safe to call repeatedly. */
    fun ensureLoaded() {
        if (trip != null || loading) return
        loading = true
        Thread {
            val route = SampleRoutes.harrisonburgToKalona()
            val t = TripFactory.create("sim", SampleRoutes.ORIGIN, SampleRoutes.DESTINATION, route)
            val sim = DriveSimulator.generate(
                route,
                SimConfig(
                    stops = listOf(
                        SimStop((150 * MILE), 8 * 60), SimStop((210 * MILE), 20), SimStop((380 * MILE), 35 * 60),
                        SimStop((470 * MILE), 20), SimStop((600 * MILE), 6 * 60),
                    ),
                ),
            )
            main.post {
                trip = t; fixes = sim.fixes; startMs = sim.startMs
                loading = false
                changed()
            }
        }.start()
    }

    fun startSim(speedup: Int = this.speedup) {
        val t = trip ?: return
        this.speedup = speedup
        main.removeCallbacks(tick)
        tracker = TripTracker(t).also { it.start(startMs) }
        idx = 0; simNowMs = startMs
        snapshot = tracker!!.snapshot(startMs)
        running = true
        changed()
        main.postDelayed(tick, TICK_MS)
    }

    fun stopSim() {
        main.removeCallbacks(tick)
        running = false
        changed()
    }

    fun toggleSim() { if (running) stopSim() else startSim() }

    private val tick = object : Runnable {
        override fun run() {
            val tr = tracker ?: return
            simNowMs += speedup * TICK_MS
            while (idx < fixes.size && fixes[idx].timeMs <= simNowMs) tr.apply(TrackEvent.Gps(fixes[idx++]))
            snapshot = tr.snapshot(simNowMs)
            if (tr.status == TripStatus.ARRIVED || idx >= fixes.size) running = false
            changed()
            if (running) main.postDelayed(this, TICK_MS)
        }
    }
}
