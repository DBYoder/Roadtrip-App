package app.roadtrip.engine

import app.roadtrip.engine.sim.DemoDrive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EventLogTest {
    @Test fun eventsRoundTripAndSkipDamagedLines() {
        val events = listOf(
            TrackEvent.Start(1000), TrackEvent.Gps(Fix(2000, 38.5, -78.9, 12.5, 4.0)),
            TrackEvent.Gps(Fix(3000, 38.51, -78.91)), TrackEvent.Pause(4000), TrackEvent.Resume(5000), TrackEvent.Finish(6000),
        )
        val lines = events.map(EventLog::encode)
        assertEquals(events, EventLog.decodeAll(lines.asSequence()))
        val damaged = lines + lines[1].dropLast(6) // crash mid-write
        assertEquals(events, EventLog.decodeAll(damaged.asSequence()))
        assertNull(EventLog.decode(""))
        assertNull(EventLog.decode("X|1"))
    }

    @Test fun replayFromStoredLogMatchesLiveRun() {
        val d = DemoDrive.generate()
        val live = TripTracker().also { it.start(d.startMs) }
        val log = arrayListOf(EventLog.encode(TrackEvent.Start(d.startMs)))
        for (f in d.fixes.take(5000)) { val e = TrackEvent.Gps(f); live.apply(e); log += EventLog.encode(e) }
        val replayed = TripTracker.replay(EventLog.decodeAll(log.asSequence()))
        val t = d.fixes[4999].timeMs
        assertEquals(live.snapshot(t), replayed.snapshot(t))
    }
}
