package app.roadtrip.engine

import kotlin.math.max

/** A GPS reading. [speedMps]/[accuracyM] null when the device didn't provide them. */
data class Fix(
    val timeMs: Long,
    val lat: Double,
    val lon: Double,
    val speedMps: Double? = null,
    val accuracyM: Double? = null,
) {
    val position get() = LatLng(lat, lon)
}

/**
 * Everything that can happen during a trip. The tracker is a pure function of this log, so a trip can be stored as
 * events and replayed (after the app is killed, or in a test).
 */
sealed interface TrackEvent {
    val timeMs: Long
    data class Start(override val timeMs: Long) : TrackEvent
    data class Pause(override val timeMs: Long) : TrackEvent
    data class Resume(override val timeMs: Long) : TrackEvent
    data class Finish(override val timeMs: Long) : TrackEvent
    data class Gps(val fix: Fix) : TrackEvent { override val timeMs get() = fix.timeMs }
}

enum class TripStatus { NOT_STARTED, RUNNING, PAUSED, FINISHED }

data class TrackerConfig(
    /** Fixes less accurate than this are dropped. */
    val maxAccuracyM: Double = 50.0,
    /** Implied speed above this between two fixes = GPS glitch, dropped. */
    val glitchSpeedMps: Double = 70.0,
    /** After this many glitches in a row, believe the new position (we really did move). */
    val maxConsecutiveRejects: Int = 3,
    /** Below this speed you're "slow". Slow for [stopConfirmMs] straight = a stop. (1.5 m/s ~ 3.4 mph) */
    val stopSpeedMps: Double = 1.5,
    val stopConfirmMs: Long = 45_000,
    /** No fix for this long = GPS stale. */
    val staleAfterMs: Long = 10_000,
)

/** Everything the screen shows, as of [timeMs]. Pure data: phone, head unit and car render the same snapshot. */
data class TripSnapshot(
    val status: TripStatus,
    val timeMs: Long,
    val startedAtMs: Long?,
    val gpsStale: Boolean,

    val speedMps: Double,
    val maxSpeedMps: Double,
    val distanceM: Double,

    /** Wall time since start, pauses excluded. */
    val elapsedMs: Long,
    val movingMs: Long,
    val stoppedMs: Long,
    /** Distance / elapsed time (stops included). */
    val avgSpeedOverallMps: Double,
    /** Distance / moving time (stops excluded). */
    val avgSpeedMovingMps: Double,

    val stopCount: Int,
    val longestStopMs: Long,
    val currentlyStopped: Boolean,
    val currentStopMs: Long,
)

/** Tracks one trip from GPS fixes: distance, speeds, moving vs stopped time. No route needed. */
class TripTracker(private val cfg: TrackerConfig = TrackerConfig()) {

    private class OpenStop(val startMs: Long)
    private class ClosedStop(val startMs: Long, val endMs: Long)

    var status = TripStatus.NOT_STARTED
        private set

    private var startMs = 0L
    private var endMs = 0L
    private var pausedAccumMs = 0L
    private var pausedAtMs = 0L

    private var lastFix: Fix? = null
    private var consecutiveRejects = 0
    private var speedMps = 0.0
    private var maxSpeedMps = 0.0
    private var odometerM = 0.0

    private var slowRunStartMs: Long? = null
    private var lastSlowMs = 0L
    private var openStop: OpenStop? = null
    private val closedStops = ArrayList<ClosedStop>()

    var droppedFixes = 0
        private set

    fun apply(event: TrackEvent) {
        when (event) {
            is TrackEvent.Start -> if (status == TripStatus.NOT_STARTED) {
                status = TripStatus.RUNNING
                startMs = event.timeMs
            }
            is TrackEvent.Pause -> if (status == TripStatus.RUNNING) {
                closeOpenStop(event.timeMs)
                slowRunStartMs = null
                status = TripStatus.PAUSED
                pausedAtMs = event.timeMs
            }
            is TrackEvent.Resume -> if (status == TripStatus.PAUSED) {
                pausedAccumMs += event.timeMs - pausedAtMs
                status = TripStatus.RUNNING
                lastFix = null // don't measure distance or speed across the gap
                slowRunStartMs = null
            }
            is TrackEvent.Finish -> when (status) {
                TripStatus.RUNNING -> { closeOpenStop(event.timeMs); endMs = event.timeMs; status = TripStatus.FINISHED }
                TripStatus.PAUSED -> { endMs = pausedAtMs; status = TripStatus.FINISHED }
                else -> {}
            }
            is TrackEvent.Gps -> if (status == TripStatus.RUNNING) handleFix(event.fix)
        }
    }

    fun start(timeMs: Long) = apply(TrackEvent.Start(timeMs))
    fun pause(timeMs: Long) = apply(TrackEvent.Pause(timeMs))
    fun resume(timeMs: Long) = apply(TrackEvent.Resume(timeMs))
    fun finish(timeMs: Long) = apply(TrackEvent.Finish(timeMs))
    fun onFix(fix: Fix): TripSnapshot { apply(TrackEvent.Gps(fix)); return snapshot(fix.timeMs) }

    private fun handleFix(f: Fix) {
        if (f.accuracyM != null && f.accuracyM > cfg.maxAccuracyM) { droppedFixes++; return }
        val prev = lastFix
        var dtS = 0.0
        var stepM = 0.0
        var implied = 0.0
        if (prev != null) {
            dtS = (f.timeMs - prev.timeMs) / 1000.0
            if (dtS <= 0.0) { droppedFixes++; return } // duplicate / out of order
            stepM = Geo.distanceM(prev.position, f.position)
            implied = stepM / dtS
            if (implied > cfg.glitchSpeedMps && consecutiveRejects < cfg.maxConsecutiveRejects) {
                consecutiveRejects++; droppedFixes++; return
            }
        }
        consecutiveRejects = 0

        val speed = (f.speedMps?.takeIf { it >= 0 } ?: implied).coerceAtMost(cfg.glitchSpeedMps)
        speedMps = speed
        if (speed > maxSpeedMps) maxSpeedMps = speed
        if (prev != null && speed >= cfg.stopSpeedMps) {
            // Integrating the device's Doppler speed is far less jittery than summing position deltas (which inflate
            // distance ~2% from GPS noise). Fall back to position deltas over gaps / when there is no speed.
            odometerM += if (f.speedMps != null && dtS <= 5.0) speed * dtS else stepM
        }
        trackStops(f, speed)
        lastFix = f
    }

    private fun trackStops(f: Fix, speed: Double) {
        if (speed < cfg.stopSpeedMps) {
            lastSlowMs = f.timeMs
            if (openStop == null) {
                val runStart = slowRunStartMs ?: f.timeMs.also { slowRunStartMs = it }
                if (f.timeMs - runStart >= cfg.stopConfirmMs) openStop = OpenStop(runStart)
            }
        } else {
            slowRunStartMs = null
            closeOpenStop(max(lastSlowMs, openStop?.startMs ?: 0L))
        }
    }

    private fun closeOpenStop(atMs: Long) {
        val s = openStop ?: return
        closedStops += ClosedStop(s.startMs, max(atMs, s.startMs))
        openStop = null
    }

    /** Compute stats as of [nowMs]. Cheap: call every second for a ticking clock. */
    fun snapshot(nowMs: Long): TripSnapshot {
        val now = when (status) {
            TripStatus.NOT_STARTED -> 0L
            TripStatus.RUNNING -> max(nowMs, startMs)
            TripStatus.PAUSED -> pausedAtMs
            TripStatus.FINISHED -> endMs
        }
        val started = status != TripStatus.NOT_STARTED
        val elapsedMs = if (started) max(0L, now - startMs - pausedAccumMs) else 0L

        val open = openStop?.let { max(0L, now - it.startMs) }
        val closed = closedStops.map { it.endMs - it.startMs }
        val stoppedMs = (closed.sum() + (open ?: 0L)).coerceAtMost(elapsedMs)
        val movingMs = elapsedMs - stoppedMs
        val gpsStale = status == TripStatus.RUNNING && (nowMs - (lastFix?.timeMs ?: startMs)) > cfg.staleAfterMs

        return TripSnapshot(
            status = status,
            timeMs = now,
            startedAtMs = if (started) startMs else null,
            gpsStale = gpsStale,
            speedMps = if (gpsStale || status != TripStatus.RUNNING) 0.0 else speedMps,
            maxSpeedMps = maxSpeedMps,
            distanceM = odometerM,
            elapsedMs = elapsedMs,
            movingMs = movingMs,
            stoppedMs = stoppedMs,
            avgSpeedOverallMps = if (elapsedMs > 0) odometerM / (elapsedMs / 1000.0) else 0.0,
            avgSpeedMovingMps = if (movingMs > 0) odometerM / (movingMs / 1000.0) else 0.0,
            stopCount = closed.size + (if (open != null) 1 else 0),
            longestStopMs = max(closed.maxOrNull() ?: 0L, open ?: 0L),
            currentlyStopped = open != null,
            currentStopMs = open ?: 0L,
        )
    }

    companion object {
        /** Rebuild a tracker from a stored event log. */
        fun replay(events: List<TrackEvent>, cfg: TrackerConfig = TrackerConfig()): TripTracker =
            TripTracker(cfg).also { t -> events.forEach(t::apply) }
    }
}
