package app.roadtrip.engine

import kotlin.math.max
import kotlin.math.min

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
 * Everything that can happen during a trip. The tracker is a pure function of this log, so a trip can be
 * stored as events and replayed (after a crash, after a bug fix, or in a test).
 */
sealed interface TrackEvent {
    val timeMs: Long
    data class Start(override val timeMs: Long) : TrackEvent
    data class Pause(override val timeMs: Long) : TrackEvent
    data class Resume(override val timeMs: Long) : TrackEvent
    data class Gps(val fix: Fix) : TrackEvent { override val timeMs get() = fix.timeMs }
}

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
    /** Within this distance of the route counts as on-route. */
    val onRouteM: Double = 120.0,
    /** Within this distance of the end (and on-route) = arrived. */
    val arriveWithinM: Double = 200.0,
    /** No fix for this long = GPS stale. */
    val staleAfterMs: Long = 10_000,
    /** Pace is not measured until this far along: leaving the driveway and accelerating says nothing about the day's pace. */
    val paceBaseM: Double = 5_000.0,
    /** Pace prior: shrinks the pace estimate toward "as planned" early on (seconds of virtual on-plan driving). */
    val paceWarmupS: Double = 900.0,
    val paceMin: Double = 0.5,
    val paceMax: Double = 2.0,
    /** Need this much moving time before projecting future stops into the ETA. */
    val stopProjectionMinMovingMs: Long = 20 * 60_000,
    val stopProjectionMaxRatio: Double = 0.5,
)

class TripTracker(val trip: Trip, private val cfg: TrackerConfig = TrackerConfig()) {

    private class OpenStop(val startMs: Long, val progressM: Double)
    private class ClosedStop(val startMs: Long, val endMs: Long, val progressM: Double)

    var status = TripStatus.NOT_STARTED
        private set

    // clocks
    private var startMs = 0L
    private var endMs = 0L
    private var pausedAccumMs = 0L
    private var pausedAtMs = 0L
    private var lastEventMs = 0L

    // position
    private var lastFix: Fix? = null
    private var consecutiveRejects = 0
    private var progressM = 0.0
    private var offRoute = false
    private var offRouteM = 0.0
    private var speedMps = 0.0
    private var maxSpeedMps = 0.0
    private var odometerM = 0.0

    // stops
    private var slowRunStartMs: Long? = null
    private var lastSlowMs = 0L
    private var openStop: OpenStop? = null
    private val closedStops = ArrayList<ClosedStop>()

    // pace is measured from the point where progress first passes cfg.paceBaseM
    private var paceBaseSet = false
    private var paceBaseMovingS = 0.0
    private var paceBasePlannedS = 0.0

    // per-state entry bookkeeping
    private val entryMs = arrayOfNulls<Long>(trip.states.size)
    private val pausedAtEntryMs = LongArray(trip.states.size)

    var droppedFixes = 0
        private set

    fun apply(event: TrackEvent) {
        lastEventMs = max(lastEventMs, event.timeMs)
        when (event) {
            is TrackEvent.Start -> if (status == TripStatus.NOT_STARTED) {
                status = TripStatus.RUNNING
                startMs = event.timeMs
                markEntries(event.timeMs)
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
                lastFix = null // don't measure distance/speed across the gap
                slowRunStartMs = null
            }
            is TrackEvent.Gps -> if (status == TripStatus.RUNNING) onFix(event.fix)
        }
    }

    fun start(timeMs: Long) = apply(TrackEvent.Start(timeMs))
    fun pause(timeMs: Long) = apply(TrackEvent.Pause(timeMs))
    fun resume(timeMs: Long) = apply(TrackEvent.Resume(timeMs))
    fun onFix(fix: Fix): TripSnapshot { if (status == TripStatus.RUNNING) handleFix(fix); return snapshot(fix.timeMs) }

    // ---------------------------------------------------------------- fix handling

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
            // Integrating the device's Doppler speed is far less jittery than summing position deltas
            // (which inflate distance ~2% from GPS noise). Fall back to position deltas over gaps / no speed.
            odometerM += if (f.speedMps != null && dtS <= 5.0) speed * dtS else stepM
        }

        matchToRoute(f.position, speed, if (dtS > 0) dtS else 1.0)
        markEntries(f.timeMs)
        if (!paceBaseSet && progressM >= cfg.paceBaseM) {
            paceBaseSet = true
            paceBaseMovingS = movingMsAt(f.timeMs) / 1000.0
            paceBasePlannedS = trip.route.plannedTimeAtS(progressM)
        }
        trackStops(f, speed)

        lastFix = f
        if (!offRoute && progressM >= trip.totalM - cfg.arriveWithinM) {
            closeOpenStop(f.timeMs)
            status = TripStatus.ARRIVED
            endMs = f.timeMs
        }
    }

    private fun matchToRoute(p: LatLng, speed: Double, dtS: Double) {
        val route = trip.route
        val ahead = max(1500.0, speed * dtS * 4 + 500.0)
        val windowed = route.snap(p, progressM - 300.0, progressM + ahead)
        var accepted: Snap? = null
        if (windowed.offsetM <= cfg.onRouteM) {
            accepted = windowed
        } else {
            val rejoin = route.rejoin(p, max(0.0, progressM - 300.0), cfg.onRouteM)
            if (rejoin != null) accepted = rejoin
        }
        if (accepted != null) {
            offRoute = false
            offRouteM = accepted.offsetM
            progressM = max(progressM, accepted.distM)
        } else {
            offRoute = true
            offRouteM = windowed.offsetM
        }
    }

    private fun markEntries(timeMs: Long) {
        for (i in trip.states.indices) {
            if (entryMs[i] == null && progressM >= trip.states[i].startM) {
                entryMs[i] = timeMs
                pausedAtEntryMs[i] = pausedAccumMs
            }
        }
    }

    private fun trackStops(f: Fix, speed: Double) {
        if (speed < cfg.stopSpeedMps) {
            lastSlowMs = f.timeMs
            if (openStop == null) {
                val runStart = slowRunStartMs ?: f.timeMs.also { slowRunStartMs = it }
                if (f.timeMs - runStart >= cfg.stopConfirmMs) openStop = OpenStop(runStart, progressM)
            }
        } else {
            slowRunStartMs = null
            closeOpenStop(max(lastSlowMs, openStop?.startMs ?: 0L))
        }
    }

    private fun stoppedMsAt(nowMs: Long): Long =
        closedStops.sumOf { it.endMs - it.startMs } + (openStop?.let { max(0L, nowMs - it.startMs) } ?: 0L)

    private fun movingMsAt(nowMs: Long): Long =
        max(0L, nowMs - startMs - pausedAccumMs - stoppedMsAt(nowMs))

    private fun closeOpenStop(atMs: Long) {
        val s = openStop ?: return
        closedStops += ClosedStop(s.startMs, max(atMs, s.startMs), s.progressM)
        openStop = null
    }

    // ---------------------------------------------------------------- snapshot

    /** Compute stats as of [nowMs] (call every second for a ticking UI; cheap). */
    fun snapshot(nowMs: Long): TripSnapshot {
        val total = trip.totalM
        val now = when (status) {
            TripStatus.NOT_STARTED -> 0L
            TripStatus.RUNNING -> max(nowMs, startMs)
            TripStatus.PAUSED -> pausedAtMs
            TripStatus.ARRIVED -> endMs
        }
        val started = status != TripStatus.NOT_STARTED
        val elapsedMs = if (started) max(0L, now - startMs - pausedAccumMs) else 0L

        val stops = buildList {
            closedStops.forEach { add(StopInfo(it.startMs, it.endMs, it.progressM, it.endMs - it.startMs)) }
            openStop?.let { add(StopInfo(it.startMs, null, it.progressM, max(0L, now - it.startMs))) }
        }
        val stoppedMs = stops.sumOf { it.durationMs }.coerceAtMost(elapsedMs)
        val movingMs = elapsedMs - stoppedMs

        val gpsStale = status == TripStatus.RUNNING &&
            (nowMs - (lastFix?.timeMs ?: startMs)) > cfg.staleAfterMs

        // pace: actual moving time vs planned time since the pace baseline, shrunk toward 1.0 early on
        val plannedHereS = trip.route.plannedTimeAtS(progressM)
        val paceFactor = if (!paceBaseSet) 1.0 else
            (((movingMs / 1000.0 - paceBaseMovingS) + cfg.paceWarmupS) / ((plannedHereS - paceBasePlannedS) + cfg.paceWarmupS))
                .coerceIn(cfg.paceMin, cfg.paceMax)
        val arrived = status == TripStatus.ARRIVED
        val remainingDriveMs = if (arrived) 0L else ((trip.plannedDurationS - plannedHereS) * paceFactor * 1000).toLong().coerceAtLeast(0L)
        val stopRatio = if (movingMs >= cfg.stopProjectionMinMovingMs) (stoppedMs.toDouble() / movingMs).coerceAtMost(cfg.stopProjectionMaxRatio) else 0.0
        val live = started && !arrived
        val etaMs = if (live) now + (remainingDriveMs * (1 + stopRatio)).toLong() else null
        val etaDriveOnlyMs = if (live) now + remainingDriveMs else null

        val states = trip.states.mapIndexed { i, seg -> stateProgress(i, seg, now, paceFactor, stops) }

        val overallMps = if (elapsedMs > 0) odometerM / (elapsedMs / 1000.0) else 0.0
        val movingMps = if (movingMs > 0) odometerM / (movingMs / 1000.0) else 0.0
        val plannedHereMs = (plannedHereS * 1000).toLong()
        val open = stops.lastOrNull()?.takeIf { it.endMs == null }

        return TripSnapshot(
            status = status,
            timeMs = now,
            progressM = progressM,
            totalM = total,
            remainingM = if (arrived) 0.0 else max(0.0, total - progressM),
            fraction = if (arrived) 1.0 else (progressM / total).coerceIn(0.0, 1.0),
            offRoute = offRoute,
            offRouteM = offRouteM,
            gpsStale = gpsStale,
            speedMps = if (gpsStale || status != TripStatus.RUNNING) 0.0 else speedMps,
            maxSpeedMps = maxSpeedMps,
            distanceDrivenM = odometerM,
            elapsedMs = elapsedMs,
            movingMs = movingMs,
            stoppedMs = stoppedMs,
            avgSpeedOverallMps = overallMps,
            avgSpeedMovingMps = movingMps,
            stopCount = stops.size,
            longestStopMs = stops.maxOfOrNull { it.durationMs } ?: 0L,
            currentlyStopped = open != null,
            currentStopMs = open?.durationMs ?: 0L,
            stops = stops,
            paceFactor = paceFactor,
            remainingDriveMs = remainingDriveMs,
            etaMs = etaMs,
            etaDriveOnlyMs = etaDriveOnlyMs,
            aheadOfPlanDrivingMs = plannedHereMs - movingMs,
            aheadOfPlanWithStopsMs = plannedHereMs - elapsedMs,
            states = states,
            currentStateCode = states.firstOrNull { it.status == StateStatus.CURRENT }?.code,
        )
    }

    private fun stateProgress(i: Int, seg: StateSegment, now: Long, pace: Double, stops: List<StopInfo>): StateProgress {
        val entered = entryMs[i]
        val nextEntered = entryMs.getOrNull(i + 1)
        val isLast = i == trip.states.lastIndex
        val done = entered != null && ((!isLast && nextEntered != null) || (isLast && status == TripStatus.ARRIVED))
        val st = when {
            done -> StateStatus.DONE
            entered != null -> StateStatus.CURRENT
            else -> StateStatus.UPCOMING
        }
        val pos = if (done) seg.endM else progressM.coerceIn(seg.startM, seg.endM)
        val remainingM = if (done) 0.0 else seg.endM - pos
        val remainingMs = if (done) 0L else
            ((trip.route.plannedTimeAtS(seg.endM) - trip.route.plannedTimeAtS(pos)) * pace * 1000).toLong()

        var timeIn = 0L
        if (entered != null) {
            val exitMs = if (done) (if (isLast) endMs else nextEntered!!) else now
            val pausedAtExit = if (done && !isLast) pausedAtEntryMs[i + 1] else pausedAccumMs
            timeIn = max(0L, exitMs - entered - (pausedAtExit - pausedAtEntryMs[i]))
        }
        val stoppedIn = stops.filter { it.progressM >= seg.startM && it.progressM < seg.endM + 1.0 }.sumOf { it.durationMs }
        val movingS = (timeIn - stoppedIn) / 1000.0
        val covered = pos - seg.startM
        return StateProgress(
            code = seg.code, name = seg.name, startM = seg.startM, endM = seg.endM,
            status = st,
            fraction = if (seg.lengthM > 0) (covered / seg.lengthM).coerceIn(0.0, 1.0) else 1.0,
            remainingM = remainingM, remainingMs = remainingMs,
            timeInStateMs = timeIn, stoppedInStateMs = min(stoppedIn, timeIn),
            avgMovingSpeedMps = if (movingS >= 30 && covered > 0) covered / movingS else null,
            enteredAtMs = entered,
        )
    }

    companion object {
        /** Rebuild a tracker from a stored event log. */
        fun replay(trip: Trip, events: List<TrackEvent>, cfg: TrackerConfig = TrackerConfig()): TripTracker =
            TripTracker(trip, cfg).also { t -> events.forEach(t::apply) }
    }
}
