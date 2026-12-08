package app.roadtrip.engine.sim

import app.roadtrip.engine.Fix
import app.roadtrip.engine.LatLng
import kotlin.math.cos
import kotlin.random.Random

/** One piece of a simulated drive: cruise at [speedMps] for [seconds], or sit still ([speedMps] = 0). */
class Leg(val seconds: Int, val speedMps: Double) {
    companion object {
        fun drive(minutes: Int, mph: Double) = Leg(minutes * 60, mph / 2.2369362921)
        fun stop(minutes: Double) = Leg((minutes * 60).toInt(), 0.0)
    }
}

/** A deterministic fake drive (1 Hz fixes heading west) for tests and the app's demo mode. */
class DemoDrive(val startMs: Long, val fixes: List<Fix>) {
    companion object {
        /** About 4 h 40 m of driving with a fuel stop, a quick light stop, lunch and a rest stop. */
        val DEFAULT_LEGS = listOf(
            Leg.drive(40, 65.0), Leg.stop(8.0), Leg.drive(55, 68.0), Leg.stop(0.3), Leg.drive(25, 45.0),
            Leg.stop(35.0), Leg.drive(90, 70.0), Leg.stop(5.0), Leg.drive(45, 60.0),
        )

        fun generate(
            legs: List<Leg> = DEFAULT_LEGS,
            startMs: Long = 1_800_000_000_000L,
            start: LatLng = LatLng(38.4496, -78.8689),
            seed: Int = 7,
        ): DemoDrive {
            val rnd = Random(seed)
            val fixes = ArrayList<Fix>()
            var lat = start.lat
            var lon = start.lon
            var v = 0.0
            var t = startMs
            val accel = 1.6 // m/s^2
            for (leg in legs) {
                repeat(leg.seconds) {
                    v = when {
                        v < leg.speedMps -> minOf(leg.speedMps, v + accel)
                        v > leg.speedMps -> maxOf(leg.speedMps, v - 2.5)
                        else -> v
                    }
                    val noisy = if (v > 0.5) (v + rnd.nextDouble(-0.3, 0.3)).coerceAtLeast(0.0) else 0.0
                    lon -= v / (111_320.0 * cos(Math.toRadians(lat)))
                    t += 1000
                    fixes += Fix(t, lat, lon, noisy, 4.0)
                }
            }
            return DemoDrive(startMs, fixes)
        }
    }
}
