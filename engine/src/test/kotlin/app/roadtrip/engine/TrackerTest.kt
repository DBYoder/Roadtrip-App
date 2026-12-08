package app.roadtrip.engine

import app.roadtrip.engine.sim.DriveSimulator
import app.roadtrip.engine.sim.SampleRoutes
import app.roadtrip.engine.sim.SimConfig
import app.roadtrip.engine.sim.SimDetour
import app.roadtrip.engine.sim.SimResult
import app.roadtrip.engine.sim.SimStop
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackerTest {
    private fun assertEquals(expected: Long, actual: Long, delta: Long, message: String? = null) =
        assertTrue(abs(expected - actual) <= delta, (message ?: "") + " expected $expected +/- $delta but was $actual")

    private val mi = 1609.344
    private val trip: Trip by lazy { TripFactory.create("t", SampleRoutes.ORIGIN, SampleRoutes.DESTINATION, SampleRoutes.harrisonburgToKalona()) }

    private val stops = listOf(
        SimStop(150 * mi, 8 * 60),  // fuel, in WV
        SimStop(210 * mi, 20),      // red light: must NOT count
        SimStop(380 * mi, 35 * 60), // lunch, in OH
        SimStop(470 * mi, 20),      // red light
        SimStop(600 * mi, 6 * 60),  // fuel, in IL
    )

    private fun drive(cfg: SimConfig = SimConfig(stops = stops), cut: (TripTracker, Fix) -> Unit = { _, _ -> }): Triple<TripTracker, SimResult, TripSnapshot> {
        val sim = DriveSimulator.generate(trip.route, cfg)
        val t = TripTracker(trip)
        t.start(sim.startMs)
        var snap = t.snapshot(sim.startMs)
        for (f in sim.fixes) { snap = t.onFix(f); cut(t, f) }
        return Triple(t, sim, snap)
    }

    @Test fun `full drive arrives and counts exactly the real stops`() {
        val (_, sim, s) = drive()
        assertEquals(TripStatus.ARRIVED, s.status)
        assertEquals(1.0, s.fraction, 0.0)
        assertEquals(3, s.stopCount, "20s red lights must not count as stops")
        // detected stop time = injected stop time, plus a few seconds of braking/launch either side
        val injected = (8 + 35 + 6) * 60_000L
        assertTrue(abs(s.stoppedMs - injected) < 90_000, "stopped=${s.stoppedMs} injected=$injected")
        assertEquals(35 * 60_000L, s.longestStopMs, 45_000)
        assertEquals(sim.truthArrivalMs - sim.startMs, s.elapsedMs, 15_000, "arrival is declared within 200 m of the end")
        assertEquals(s.elapsedMs, s.movingMs + s.stoppedMs)
    }

    @Test fun `speed statistics are consistent`() {
        val (_, _, s) = drive()
        val routeMi = trip.totalM / mi
        assertEquals(routeMi, s.distanceDrivenM / mi, routeMi * 0.02, "odometer within 2% of route length")
        val hours = s.elapsedMs / 3.6e6
        assertEquals(s.distanceDrivenM / mi / hours, Fmt.mph(s.avgSpeedOverallMps), 0.5)
        assertTrue(Fmt.mph(s.avgSpeedMovingMps) > Fmt.mph(s.avgSpeedOverallMps), "moving avg must beat overall avg when stops happened")
        assertEquals(65.0, Fmt.mph(s.avgSpeedMovingMps), 4.0) // sim cruises at 29 m/s ~ 65 mph
        assertTrue(Fmt.mph(s.maxSpeedMps) in 65.0..85.0, "max=${Fmt.mph(s.maxSpeedMps)}")
    }

    @Test fun `per state breakdown adds up and attributes stops to the right state`() {
        val (_, _, s) = drive()
        assertEquals(listOf("VA", "WV", "OH", "IN", "IL", "IA"), s.states.map { it.code })
        assertTrue(s.states.all { it.status == StateStatus.DONE })
        assertEquals(s.elapsedMs.toDouble(), s.states.sumOf { it.timeInStateMs }.toDouble(), 5_000.0)
        assertEquals(s.stoppedMs, s.states.sumOf { it.stoppedInStateMs }, "every stop lands in exactly one state")
        val byCode = s.states.associateBy { it.code }
        assertEquals(8 * 60_000L, byCode.getValue("WV").stoppedInStateMs, 30_000)
        assertEquals(35 * 60_000L, byCode.getValue("OH").stoppedInStateMs, 30_000)
        assertEquals(6 * 60_000L, byCode.getValue("IL").stoppedInStateMs, 30_000)
        assertTrue(byCode.getValue("VA").stoppedInStateMs < 10_000)
        s.states.forEach { assertNotNull(it.avgMovingSpeedMps); assertEquals(0L, it.remainingMs); assertEquals(0.0, it.remainingM) }
    }

    @Test fun `mid trip states are upcoming, current or done and remaining time shrinks`() {
        var mid: TripSnapshot? = null
        var prevRemaining = Long.MAX_VALUE / 2
        drive { t, f ->
            val s = t.snapshot(f.timeMs)
            assertTrue(s.remainingDriveMs <= prevRemaining + 120_000, "remaining time rose ${(s.remainingDriveMs - prevRemaining)/1000}s at ${(s.fraction*100).toInt()}% (pace=${s.paceFactor}, moving=${s.movingMs/1000}s, stopped=${s.stoppedMs/1000}s)")
            prevRemaining = s.remainingDriveMs
            if (mid == null && s.fraction >= 0.5) mid = s
        }
        val s = assertNotNull(mid)
        // ~mile 421 of 842: VA and WV behind us, in Ohio, Indiana/Illinois/Iowa still ahead
        assertEquals(
            listOf(StateStatus.DONE, StateStatus.DONE, StateStatus.CURRENT, StateStatus.UPCOMING, StateStatus.UPCOMING, StateStatus.UPCOMING),
            s.states.map { it.status },
        )
        assertEquals("OH", s.currentStateCode)
        assertTrue(s.states[2].fraction in 0.5..1.0)
        // upcoming state: whole length, pace-adjusted planned time
        val ia = s.states.last()
        assertEquals(ia.lengthM, ia.remainingM, 1.0)
        assertTrue(ia.remainingMs > 0)
        // current state's remaining distance + done states' distance add up
        assertEquals(s.remainingM, s.states.sumOf { it.remainingM }, 100.0)
    }

    @Test fun `eta converges on the real arrival`() {
        var arrivalMs = 0L
        val etaAt = HashMap<Int, Long>() // percent -> eta
        val sim = DriveSimulator.generate(trip.route, SimConfig(stops = stops))
        arrivalMs = sim.truthArrivalMs
        val t = TripTracker(trip); t.start(sim.startMs)
        for (f in sim.fixes) {
            val s = t.onFix(f)
            val pct = (s.fraction * 100).toInt()
            if (pct in listOf(25, 50, 75, 90) && pct !in etaAt) s.etaMs?.let { etaAt[pct] = it }
        }
        // after ~half the trip (incl. the long lunch) we should be within 20 min; later, tighter
        assertTrue(abs(etaAt.getValue(50) - arrivalMs) < 20 * 60_000L, "50%: off by ${(etaAt.getValue(50) - arrivalMs) / 60000} min")
        assertTrue(abs(etaAt.getValue(75) - arrivalMs) < 12 * 60_000L, "75%: off by ${(etaAt.getValue(75) - arrivalMs) / 60000} min")
        assertTrue(abs(etaAt.getValue(90) - arrivalMs) < 8 * 60_000L, "90%: off by ${(etaAt.getValue(90) - arrivalMs) / 60000} min")
    }

    @Test fun `progress never moves backwards`() {
        var prev = 0.0
        drive(SimConfig(stops = stops, gpsNoiseM = 12.0)) { t, f ->
            val p = t.snapshot(f.timeMs).progressM
            assertTrue(p >= prev - 1e-9, "progress went back: $prev -> $p")
            prev = p
        }
    }

    @Test fun `a wildly wrong fix is rejected and does not move progress`() {
        var maxJump = 0.0
        var prev = 0.0
        val (t, _, s) = drive(SimConfig(stops = stops, glitchSeconds = listOf(5_000, 17_000, 30_000))) { tr, f ->
            val p = tr.snapshot(f.timeMs).progressM
            maxJump = maxOf(maxJump, p - prev); prev = p
        }
        assertEquals(3, t.droppedFixes)
        assertTrue(maxJump < 100, "single-step jump of $maxJump m")
        assertEquals(TripStatus.ARRIVED, s.status)
    }

    @Test fun `gps dropout flags stale then recovers without losing the trip`() {
        val cfg = SimConfig(stops = stops, dropouts = listOf(20_000..20_300))
        val sim = DriveSimulator.generate(trip.route, cfg)
        val t = TripTracker(trip); t.start(sim.startMs)
        var sawStale = false
        for (f in sim.fixes) {
            // before applying this fix, the UI is still ticking: was it stale?
            if (t.snapshot(f.timeMs).gpsStale) sawStale = true
            t.onFix(f)
        }
        assertTrue(sawStale, "a 5 minute dropout must show as stale")
        val end = t.snapshot(sim.truthArrivalMs)
        assertEquals(TripStatus.ARRIVED, end.status)
        assertFalse(end.gpsStale)
        assertEquals(0.0, t.snapshot(sim.startMs + 20_100_000L).speedMps, "stale = no speed shown") // arrived by then? no: still running, stale
    }

    @Test fun `detour is flagged off-route then rejoined`() {
        val cfg = SimConfig(stops = emptyList(), detours = listOf(SimDetour(300 * mi, 6_000.0, 1_500.0)))
        var sawOff = false
        var offAtDetour = false
        val sim = DriveSimulator.generate(trip.route, cfg)
        val t = TripTracker(trip); t.start(sim.startMs)
        var s = t.snapshot(sim.startMs)
        var prev = 0.0
        for (f in sim.fixes) {
            s = t.onFix(f)
            assertTrue(s.progressM >= prev - 1e-9); prev = s.progressM
            if (s.offRoute) { sawOff = true; if (s.progressM in (300 * mi - 500)..(300 * mi + 7_000)) offAtDetour = true }
        }
        assertTrue(sawOff && offAtDetour, "detour should be flagged near mile 300")
        assertFalse(s.offRoute, "rejoined")
        assertEquals(TripStatus.ARRIVED, s.status)
    }

    @Test fun `pause excludes the gap from every clock and replay matches live`() {
        val sim = DriveSimulator.generate(trip.route, SimConfig(stops = stops))
        val pauseAfter = 12_000
        val gapMs = 8 * 3_600_000L // overnight
        val events = ArrayList<TrackEvent>()
        events += TrackEvent.Start(sim.startMs)
        sim.fixes.forEachIndexed { i, f ->
            if (i == pauseAfter) { events += TrackEvent.Pause(f.timeMs); events += TrackEvent.Resume(f.timeMs + gapMs) }
            events += TrackEvent.Gps(if (i >= pauseAfter) f.copy(timeMs = f.timeMs + gapMs) else f)
        }
        val live = TripTracker(trip)
        events.forEach(live::apply)
        val s = live.snapshot(Long.MAX_VALUE / 4)
        assertEquals(TripStatus.ARRIVED, s.status)
        assertEquals(sim.truthArrivalMs - sim.startMs, s.elapsedMs, 15_000, "8h pause must not count toward elapsed")
        assertEquals(s.elapsedMs.toDouble(), s.states.sumOf { it.timeInStateMs }.toDouble(), 5_000.0)
        assertEquals(3, s.stopCount)

        val replayed = TripTracker.replay(trip, events).snapshot(Long.MAX_VALUE / 4)
        assertEquals(s, replayed, "replaying the event log reproduces the snapshot exactly")
    }

    @Test fun `pausing while stopped closes the stop instead of counting the night`() {
        val t = TripTracker(trip)
        val p = trip.route.pointAt(1_000.0)
        t.start(0)
        // sit still for 10 min, pause for 9 hours, resume and sit 1 more minute
        var now = 0L
        repeat(601) { t.apply(TrackEvent.Gps(Fix(now, p.lat, p.lon, 0.0, 5.0))); now += 1000 }
        t.pause(now); now += 9 * 3_600_000L; t.resume(now)
        repeat(61) { t.apply(TrackEvent.Gps(Fix(now, p.lat, p.lon, 0.0, 5.0))); now += 1000 }
        val s = t.snapshot(now)
        assertTrue(s.stoppedMs < 12 * 60_000L, "stopped=${Fmt.duration(s.stoppedMs)}")
        assertTrue(s.stoppedMs > 10 * 60_000L)
        assertEquals(2, s.stopCount)
    }

    @Test fun `not started ignores fixes and reports zeros`() {
        val t = TripTracker(trip)
        val p = trip.route.pointAt(5_000.0)
        t.apply(TrackEvent.Gps(Fix(1000, p.lat, p.lon, 20.0, 5.0)))
        val s = t.snapshot(2000)
        assertEquals(TripStatus.NOT_STARTED, s.status)
        assertEquals(0.0, s.progressM)
        assertEquals(0L, s.elapsedMs)
        assertNull(s.etaMs)
    }

    @Test fun `poor accuracy fixes are dropped`() {
        val t = TripTracker(trip); t.start(0)
        val p = trip.route.pointAt(5_000.0)
        t.apply(TrackEvent.Gps(Fix(1000, p.lat, p.lon, 20.0, accuracyM = 500.0)))
        assertEquals(1, t.droppedFixes)
        assertEquals(0.0, t.snapshot(1000).progressM)
    }

    @Test fun `starting off the route is flagged and cleared once on it`() {
        val t = TripTracker(trip); t.start(0)
        val onRoute = trip.route.pointAt(2_000.0)
        val off = LatLng(onRoute.lat + 0.01, onRoute.lon) // ~1.1 km away, e.g. the hotel
        t.apply(TrackEvent.Gps(Fix(1000, off.lat, off.lon, 0.0, 5.0)))
        assertTrue(t.snapshot(1000).offRoute)
        t.apply(TrackEvent.Gps(Fix(121_000, onRoute.lat, onRoute.lon, 20.0, 5.0)))
        val s = t.snapshot(121_000)
        assertFalse(s.offRoute)
        assertEquals(2_000.0, s.progressM, 30.0)
    }

    @Test fun `a long stop-and-go crawl is not a stop but a real stop is`() {
        val t = TripTracker(trip); t.start(0)
        var now = 0L
        var d = 1_000.0
        // 3 minutes crawling at 4 mph (1.8 m/s): above the stop threshold -> not a stop
        repeat(180) { val p = trip.route.pointAt(d); t.apply(TrackEvent.Gps(Fix(now, p.lat, p.lon, 1.8, 5.0))); d += 1.8; now += 1000 }
        assertEquals(0, t.snapshot(now).stopCount)
        // 60 s fully stopped -> a stop
        val p = trip.route.pointAt(d)
        repeat(60) { t.apply(TrackEvent.Gps(Fix(now, p.lat, p.lon, 0.0, 5.0))); now += 1000 }
        val s = t.snapshot(now)
        assertEquals(1, s.stopCount)
        assertTrue(s.currentlyStopped)
        assertEquals(60_000L, s.currentStopMs, 5_000)
    }
}
