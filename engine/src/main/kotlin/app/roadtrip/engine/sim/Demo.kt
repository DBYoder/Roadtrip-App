package app.roadtrip.engine.sim

import app.roadtrip.engine.Fmt
import app.roadtrip.engine.TripFactory
import app.roadtrip.engine.TripSnapshot
import app.roadtrip.engine.TripTracker
import java.time.ZoneId

/** `gradle :engine:run` — drives the synthetic Harrisonburg → Kalona trip and prints the HUD every simulated hour. */
fun main() {
    val route = SampleRoutes.harrisonburgToKalona()
    val trip = TripFactory.create("demo", SampleRoutes.ORIGIN, SampleRoutes.DESTINATION, route)
    println("${trip.originName} -> ${trip.destinationName}: ${Fmt.distance(trip.totalM)}, planned ${Fmt.duration((trip.plannedDurationS * 1000).toLong())}")
    println("states: " + trip.states.joinToString(" > ") { "${it.code} ${Fmt.distance(it.lengthM)}" })
    println()

    val mi = 1609.344
    val sim = DriveSimulator.generate(
        route,
        SimConfig(
            stops = listOf(
                SimStop(150 * mi, 8 * 60), SimStop(210 * mi, 20), SimStop(380 * mi, 35 * 60),
                SimStop(470 * mi, 20), SimStop(600 * mi, 6 * 60),
            ),
            dropouts = listOf(20_000..20_300),
            glitchSeconds = listOf(9_000),
        ),
    )
    val tracker = TripTracker(trip)
    tracker.start(sim.startMs)
    var nextPrint = sim.startMs
    var last: TripSnapshot? = null
    for (f in sim.fixes) {
        last = tracker.onFix(f)
        if (f.timeMs >= nextPrint) { println(hud(last)); nextPrint += 3_600_000L }
    }
    println(hud(last!!))
    println("\nfinal: ${last.status}, driven ${Fmt.distance(last.distanceDrivenM)}, " +
        "elapsed ${Fmt.duration(last.elapsedMs)} (moving ${Fmt.duration(last.movingMs)}, stopped ${Fmt.duration(last.stoppedMs)} in ${last.stopCount} stops)")
    println("avg ${Fmt.speed(last.avgSpeedOverallMps)} mph overall / ${Fmt.speed(last.avgSpeedMovingMps)} mph moving, max ${Fmt.speed(last.maxSpeedMps)} mph")
    println("per state:")
    last.states.forEach {
        println("  ${it.code} ${it.status.name.padEnd(8)} time ${Fmt.duration(it.timeInStateMs).padStart(7)}  stopped ${Fmt.duration(it.stoppedInStateMs).padStart(6)}  " +
            "avg ${it.avgMovingSpeedMps?.let { s -> Fmt.speed(s) + " mph" } ?: "-"}")
    }
}

private fun hud(s: TripSnapshot): String {
    val bar = 40
    val filled = (s.fraction * bar).toInt()
    val zone = ZoneId.of("America/New_York")
    val sb = StringBuilder()
    sb.append("[").append("#".repeat(filled)).append("-".repeat(bar - filled)).append("] ").append(Fmt.percent(s.fraction))
        .append("  ").append(s.currentStateCode ?: "--").append("  ").append(Fmt.speed(s.speedMps)).append(" mph")
        .append("  moving avg ").append(Fmt.speed(s.avgSpeedMovingMps))
        .append("  stopped ").append(Fmt.duration(s.stoppedMs))
        .append("  left ").append(Fmt.distance(s.remainingM))
    s.etaMs?.let { sb.append("  ETA ").append(Fmt.timeOfDay(it, zone)) }
    if (s.gpsStale) sb.append("  [GPS STALE]")
    if (s.offRoute) sb.append("  [OFF ROUTE]")
    sb.append("  vs plan ").append(Fmt.signedDuration(s.aheadOfPlanWithStopsMs))
    return sb.toString()
}
