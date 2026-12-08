package app.roadtrip.engine

enum class TripStatus { NOT_STARTED, RUNNING, PAUSED, ARRIVED }
enum class StateStatus { UPCOMING, CURRENT, DONE }

/** A confirmed stop (stationary long enough to count). [endMs] null = still stopped. */
data class StopInfo(val startMs: Long, val endMs: Long?, val progressM: Double, val durationMs: Long)

/** Per-state progress and timing. */
data class StateProgress(
    val code: String,
    val name: String,
    val startM: Double,
    val endM: Double,
    val status: StateStatus,
    /** 0..1 through this state. */
    val fraction: Double,
    val remainingM: Double,
    /** Pace-adjusted driving time still to go in this state. */
    val remainingMs: Long,
    /** Wall time spent in the state so far (stops included, pauses excluded). */
    val timeInStateMs: Long,
    val stoppedInStateMs: Long,
    /** Distance covered in the state / moving time in it; null until there's enough data. */
    val avgMovingSpeedMps: Double?,
    val enteredAtMs: Long?,
) {
    val lengthM get() = endM - startM
}

/** Everything the UI needs, as of [timeMs]. Pure data: phone and car render the same snapshot. */
data class TripSnapshot(
    val status: TripStatus,
    val timeMs: Long,

    // Progress
    val progressM: Double,
    val totalM: Double,
    val remainingM: Double,
    /** 0..1 */
    val fraction: Double,
    val offRoute: Boolean,
    val offRouteM: Double,
    val gpsStale: Boolean,

    // Speed & distance
    val speedMps: Double,
    val maxSpeedMps: Double,
    val distanceDrivenM: Double,

    // Clocks
    val elapsedMs: Long,
    val movingMs: Long,
    val stoppedMs: Long,
    val avgSpeedOverallMps: Double,
    val avgSpeedMovingMps: Double,

    // Stops
    val stopCount: Int,
    val longestStopMs: Long,
    val currentlyStopped: Boolean,
    val currentStopMs: Long,
    val stops: List<StopInfo>,

    // Forecast
    /** Your actual driving pace relative to the plan: 1.10 = 10% slower than planned. */
    val paceFactor: Double,
    val remainingDriveMs: Long,
    /** Projected arrival including stops at your observed stop rate. Null once arrived/not started. */
    val etaMs: Long?,
    val etaDriveOnlyMs: Long?,
    /** Positive = ahead of plan, driving time only. */
    val aheadOfPlanDrivingMs: Long,
    /** Positive = ahead of plan, counting stops. */
    val aheadOfPlanWithStopsMs: Long,

    // States
    val states: List<StateProgress>,
    val currentStateCode: String?,
)
