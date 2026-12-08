package app.roadtrip.engine

import app.roadtrip.engine.sim.DemoDrive
import app.roadtrip.engine.sim.Leg
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrackerTest {
    private val mph = 2.2369362921
    private fun near(expected: Double, actual: Double, tol: Double, what: String = "") =
        assertTrue(abs(expected - actual) <= tol, "$what expected $expected +/- $tol, got $actual")

    /** Run a whole drive through a fresh tracker; returns the final snapshot. */
    private fun run(legs: List<Leg>): Triple<TripTracker, DemoDrive, TripSnapshot> {
        val d = DemoDrive.generate(legs)
        val t = TripTracker().also { it.start(d.startMs) }
        d.fixes.forEach { t.apply(TrackEvent.Gps(it)) }
        return Triple(t, d, t.snapshot(d.fixes.last().timeMs))
    }

    @Test fun steadyDriveGivesRightDistanceAndSpeed() {
        val (_, _, s) = run(listOf(Leg.drive(60, 60.0)))
        near(60.0, s.distanceM / 1609.344, 1.0, "miles after 1 h at 60 mph (accel ramp costs a little)")
        near(60.0, s.avgSpeedMovingMps * mph, 1.5, "moving avg")
        assertEquals(0L, s.stoppedMs)
        assertEquals(TripStatus.RUNNING, s.status)
    }

    @Test fun stopsAreCountedAndExcludedFromMovingAverage() {
        val (_, _, s) = run(listOf(Leg.drive(30, 60.0), Leg.stop(10.0), Leg.drive(30, 60.0)))
        assertEquals(1, s.stopCount)
        near(10.0 * 60_000, s.stoppedMs.toDouble(), 90_000.0, "stopped ms (decel/accel seconds count as moving)")
        assertTrue(s.avgSpeedMovingMps > s.avgSpeedOverallMps)
        near(s.distanceM / (s.movingMs / 1000.0), s.avgSpeedMovingMps, 1e-9)
        near(s.distanceM / (s.elapsedMs / 1000.0), s.avgSpeedOverallMps, 1e-9)
        assertEquals(s.elapsedMs, s.movingMs + s.stoppedMs)
        assertEquals(s.stoppedMs, s.longestStopMs)
    }

    @Test fun shortSlowdownIsNotAStop() {
        val (_, _, s) = run(listOf(Leg.drive(10, 60.0), Leg.stop(0.5), Leg.drive(10, 60.0))) // 30 s at a light
        assertEquals(0, s.stopCount)
        assertEquals(0L, s.stoppedMs)
    }

    @Test fun ongoingStopShowsAsCurrent() {
        val (_, _, s) = run(listOf(Leg.drive(10, 60.0), Leg.stop(5.0)))
        assertTrue(s.currentlyStopped)
        assertEquals(1, s.stopCount)
        assertTrue(s.currentStopMs in 4 * 60_000L..5 * 60_000L, "current stop ${s.currentStopMs}")
        assertEquals(0.0, s.speedMps)
    }

    @Test fun pauseIsExcludedFromElapsedAndDistance() {
        val d = DemoDrive.generate(listOf(Leg.drive(20, 60.0)))
        val t = TripTracker().also { it.start(d.startMs) }
        val half = d.fixes.size / 2
        d.fixes.take(half).forEach { t.apply(TrackEvent.Gps(it)) }
        val pauseAt = d.fixes[half - 1].timeMs
        t.pause(pauseAt)
        val before = t.snapshot(pauseAt)
        // an hour passes; fixes arriving while paused are ignored
        t.apply(TrackEvent.Gps(Fix(pauseAt + 1000, 10.0, 10.0, 30.0, 5.0)))
        t.resume(pauseAt + 3_600_000)
        val after = t.snapshot(pauseAt + 3_600_000)
        assertEquals(before.elapsedMs, after.elapsedMs)
        assertEquals(before.distanceM, after.distanceM)
        // a Doppler-less jump across the gap must not add distance
        d.fixes.drop(half).forEach { t.apply(TrackEvent.Gps(it.copy(timeMs = it.timeMs + 3_600_000))) }
        val end = t.snapshot(d.fixes.last().timeMs + 3_600_000)
        near(d.fixes.size * 1.0, end.elapsedMs / 1000.0, 2.0, "elapsed seconds (1 per fix, pause excluded)")
        near(20.0, end.distanceM / 1609.344, 1.0, "miles")
    }

    @Test fun finishFreezesTheNumbers() {
        val (t, d, _) = run(listOf(Leg.drive(30, 60.0)))
        val end = d.fixes.last().timeMs
        t.finish(end)
        val a = t.snapshot(end)
        val b = t.snapshot(end + 5 * 3_600_000L)
        assertEquals(TripStatus.FINISHED, a.status)
        assertEquals(a.elapsedMs, b.elapsedMs)
        assertEquals(a.distanceM, b.distanceM)
        assertEquals(0.0, b.speedMps)
        t.apply(TrackEvent.Gps(Fix(end + 1000, 40.0, -80.0, 30.0)))
        assertEquals(a.distanceM, t.snapshot(end + 2000).distanceM)
    }

    @Test fun finishWhilePausedKeepsElapsedAtPause() {
        val t = TripTracker().also { it.start(0) }
        t.pause(600_000)
        t.finish(9_000_000)
        assertEquals(600_000L, t.snapshot(9_000_000).elapsedMs)
    }

    @Test fun gpsGlitchIsRejected() {
        val d = DemoDrive.generate(listOf(Leg.drive(10, 60.0)))
        val t = TripTracker().also { it.start(d.startMs) }
        for ((i, f) in d.fixes.withIndex()) {
            t.apply(TrackEvent.Gps(if (i == 300) f.copy(lat = f.lat + 1.0) else f)) // 111 km jump for one second
        }
        val s = t.snapshot(d.fixes.last().timeMs)
        assertTrue(t.droppedFixes >= 1)
        near(10.0, s.distanceM / 1609.344, 0.5, "miles")
    }

    @Test fun inaccurateFixesAreDropped() {
        val t = TripTracker().also { it.start(0) }
        t.apply(TrackEvent.Gps(Fix(1000, 38.0, -78.0, 20.0, 500.0)))
        assertEquals(1, t.droppedFixes)
    }

    @Test fun staleGpsIsFlagged() {
        val t = TripTracker().also { it.start(0) }
        t.apply(TrackEvent.Gps(Fix(1000, 38.0, -78.0, 25.0, 5.0)))
        assertFalse(t.snapshot(5_000).gpsStale)
        assertTrue(t.snapshot(30_000).gpsStale)
    }

    @Test fun maxSpeedTracked() {
        val (_, _, s) = run(listOf(Leg.drive(5, 50.0), Leg.drive(5, 80.0)))
        near(80.0, s.maxSpeedMps * mph, 1.0, "max mph")
    }

    @Test fun notStartedIsAllZeros() {
        val s = TripTracker().snapshot(123456)
        assertEquals(TripStatus.NOT_STARTED, s.status)
        assertEquals(0L, s.elapsedMs)
        assertEquals(0.0, s.distanceM)
        assertEquals(null, s.startedAtMs)
    }

    @Test fun defaultDemoDriveLooksSane() {
        val d = DemoDrive.generate()
        val t = TripTracker().also { it.start(d.startMs) }
        d.fixes.forEach { t.apply(TrackEvent.Gps(it)) }
        val s = t.snapshot(d.fixes.last().timeMs)
        assertEquals(3, s.stopCount) // fuel, lunch, rest; the 18 s light is not a stop
        assertTrue(s.distanceM / 1609.344 in 250.0..400.0, "miles ${s.distanceM / 1609.344}")
    }
}
