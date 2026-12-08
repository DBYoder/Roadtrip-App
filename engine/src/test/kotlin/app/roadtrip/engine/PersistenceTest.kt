package app.roadtrip.engine

import app.roadtrip.engine.sim.DriveSimulator
import app.roadtrip.engine.sim.SampleRoutes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersistenceTest {
    @Test fun tripRoundTripsLosslessly() {
        val route = SampleRoutes.harrisonburgToKalona()
        val data = RouteData(route.points, route.totalM, route.plannedTotalS, route.plannedCumTimeS)
        val back = TripCodec.decodeTrip(TripCodec.encodeTrip(StoredTrip("id1", "Harrisonburg, VA", "Kalona, IA", data)))!!
        assertEquals("Harrisonburg, VA", back.originName)
        assertEquals(route.points, back.data.points)
        assertTrue(route.plannedCumTimeS.contentEquals(back.data.cumTimeS!!))
        assertEquals(route.totalM, back.toTrip().totalM, 1e-6)
        assertEquals(listOf("VA", "WV", "OH", "IN", "IL", "IA"), back.toTrip().states.map { it.code })
    }

    @Test fun corruptTripIsRejected() {
        assertNull(TripCodec.decodeTrip(ByteArray(0)))
        assertNull(TripCodec.decodeTrip(ByteArray(40) { 7 }))
        val ok = TripCodec.encodeTrip(StoredTrip("x", "a", "b", RouteData(listOf(LatLng(1.0, 2.0), LatLng(1.1, 2.1)), 10.0, 5.0, null)))
        assertNull(TripCodec.decodeTrip(ok.copyOf(ok.size - 3))) // truncated
        assertNotNull(TripCodec.decodeTrip(ok))
    }

    @Test fun eventsRoundTripAndSkipDamagedLines() {
        val events = listOf(
            TrackEvent.Start(1000), TrackEvent.Gps(Fix(2000, 38.5, -78.9, 12.5, 4.0)),
            TrackEvent.Gps(Fix(3000, 38.51, -78.91)), TrackEvent.Pause(4000), TrackEvent.Resume(5000),
        )
        val lines = events.map(TripCodec::encodeEvent)
        assertEquals(events, TripCodec.decodeEvents(lines.asSequence()))
        // crash mid-write: last line cut off
        val damaged = lines + lines[1].dropLast(6)
        assertEquals(events, TripCodec.decodeEvents(damaged.asSequence()))
        assertNull(TripCodec.decodeEvent(""))
        assertNull(TripCodec.decodeEvent("X|1"))
    }

    @Test fun replayFromStoredLogMatchesLiveRun() {
        val route = SampleRoutes.harrisonburgToKalona()
        val trip = TripFactory.create("t", "a", "b", route)
        val sim = DriveSimulator.generate(route)
        val live = TripTracker(trip).also { it.start(sim.startMs) }
        val log = ArrayList<String>().also { it += TripCodec.encodeEvent(TrackEvent.Start(sim.startMs)) }
        for (f in sim.fixes.take(3000)) {
            val e = TrackEvent.Gps(f); live.apply(e); log += TripCodec.encodeEvent(e)
        }
        val replayed = TripTracker.replay(trip, TripCodec.decodeEvents(log.asSequence()))
        val t = sim.fixes[2999].timeMs
        val a = live.snapshot(t); val b = replayed.snapshot(t)
        assertEquals(a.progressM, b.progressM, 1e-6)
        assertEquals(a.stoppedMs, b.stoppedMs)
        assertEquals(a.etaMs, b.etaMs)
    }
}
