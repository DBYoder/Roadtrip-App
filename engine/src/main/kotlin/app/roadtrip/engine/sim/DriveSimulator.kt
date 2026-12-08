package app.roadtrip.engine.sim

import app.roadtrip.engine.Fix
import app.roadtrip.engine.Geo
import app.roadtrip.engine.Route
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class SimStop(val atM: Double, val durationS: Int)

/** Drive sideways off the route by up to [offsetM] for [lengthM] starting at [atM]. */
data class SimDetour(val atM: Double, val lengthM: Double, val offsetM: Double)

data class SimConfig(
    val startTimeMs: Long = 1_800_000_000_000L,
    val cruiseMps: Double = 29.0,
    /** +/- fraction of speed variation, slowly varying over ~25 km. */
    val wobble: Double = 0.12,
    val accelMps2: Double = 1.5,
    val decelMps2: Double = 2.5,
    val stops: List<SimStop> = emptyList(),
    val detours: List<SimDetour> = emptyList(),
    val gpsNoiseM: Double = 4.0,
    val speedNoiseMps: Double = 0.25,
    /** Seconds-since-start ranges with no fixes at all (tunnel, dead zone). */
    val dropouts: List<IntRange> = emptyList(),
    /** Seconds-since-start at which a single fix is wildly wrong (~5 km off). */
    val glitchSeconds: List<Int> = emptyList(),
    val seed: Long = 7,
)

class SimResult(
    val fixes: List<Fix>,
    val startMs: Long,
    val truthArrivalMs: Long,
    /** Sum of the injected stops (only those long enough to count as stops are meant to be asserted on). */
    val truthStoppedMs: Long,
)

/** Generates a plausible, noisy 1 Hz GPS stream for driving [route]. Deterministic for a given seed. */
object DriveSimulator {
    fun generate(route: Route, cfg: SimConfig = SimConfig()): SimResult {
        val rnd = Random(cfg.seed)
        val fixes = ArrayList<Fix>()
        val stops = cfg.stops.sortedBy { it.atM }.toMutableList()
        var d = 0.0
        var v = 0.0
        var tS = 0
        var stoppedS = 0L
        var holdLeft = 0

        fun emit(distM: Double, speed: Double) {
            if (cfg.dropouts.any { tS in it }) return
            var p = route.pointAt(distM)
            // detour displacement
            val det = cfg.detours.firstOrNull { distM >= it.atM && distM <= it.atM + it.lengthM }
            var latM = 0.0
            var lonM = 0.0
            if (det != null) {
                val ramp = min(1.0, min((distM - det.atM) / 300.0, (det.atM + det.lengthM - distM) / 300.0))
                val a = route.pointAt(distM)
                val b = route.pointAt(min(route.totalM, distM + 10.0))
                val dy = (b.lat - a.lat) * Geo.METERS_PER_DEGREE_LAT
                val dx = (b.lon - a.lon) * Geo.METERS_PER_DEGREE_LAT * cos(Geo.rad(a.lat))
                val n = hypot(dx, dy).takeIf { it > 0 } ?: 1.0
                latM += (dx / n) * det.offsetM * ramp  // rotate heading 90deg
                lonM += (-dy / n) * det.offsetM * ramp
            }
            latM += rnd.nextGaussian() * cfg.gpsNoiseM
            lonM += rnd.nextGaussian() * cfg.gpsNoiseM
            if (tS in cfg.glitchSeconds) latM += 5_000.0
            p = p.copy(
                lat = p.lat + latM / Geo.METERS_PER_DEGREE_LAT,
                lon = p.lon + lonM / (Geo.METERS_PER_DEGREE_LAT * cos(Geo.rad(p.lat))),
            )
            val reported = if (speed < 0.2) abs01(rnd) * 0.1 else max(0.0, speed + rnd.nextGaussian() * cfg.speedNoiseMps)
            fixes += Fix(cfg.startTimeMs + tS * 1000L, p.lat, p.lon, reported, 4.0 + rnd.nextDouble() * 6.0)
        }

        emit(0.0, 0.0)
        while (d < route.totalM && tS < 60 * 60 * 40) {
            tS++
            if (holdLeft > 0) {
                holdLeft--; stoppedS++
                emit(d, 0.0)
                continue
            }
            var target = cfg.cruiseMps * (1 + cfg.wobble * sin(2 * PI * d / 25_000.0))
            val next = stops.firstOrNull()
            if (next != null) {
                val gap = max(0.0, next.atM - d)
                target = min(target, sqrt(2 * cfg.decelMps2 * gap))
                if (gap <= 15.0) {
                    d = next.atM; v = 0.0
                    holdLeft = next.durationS
                    stops.removeAt(0)
                    emit(d, 0.0)
                    continue
                }
            }
            val dv = (target - v).coerceIn(-cfg.decelMps2, cfg.accelMps2)
            v = max(0.0, v + dv)
            d = min(route.totalM, d + v)
            emit(d, v)
        }
        return SimResult(fixes, cfg.startTimeMs, cfg.startTimeMs + tS * 1000L, stoppedS * 1000L)
    }

    private fun abs01(r: Random) = kotlin.math.abs(r.nextGaussian())
}
