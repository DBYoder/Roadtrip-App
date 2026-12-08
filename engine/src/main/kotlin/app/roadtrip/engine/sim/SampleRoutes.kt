package app.roadtrip.engine.sim

import app.roadtrip.engine.Geo
import app.roadtrip.engine.LatLng
import app.roadtrip.engine.Route

/**
 * Offline stand-ins for a routing-service response, for tests, demos and emulator runs.
 * SYNTHETIC: straight lines between real cities roughly along the I-81 / I-64 / US-35 / I-70 / I-74 / I-80
 * corridor. Distances and times are plausible, not what a real router returns.
 */
object SampleRoutes {
    private class Leg(val name: String, val lat: Double, val lon: Double, val speedMps: Double)

    // speed = typical speed on the leg ENDING at this waypoint (mountains slower, plains faster)
    private val corridor = listOf(
        Leg("Harrisonburg, VA", 38.4496, -78.8689, 0.0),
        Leg("Staunton, VA", 38.1496, -79.0717, 25.0),
        Leg("Clifton Forge, VA", 37.8160, -79.8225, 26.0),
        Leg("Lewisburg, WV", 37.8018, -80.4456, 27.0),
        Leg("Charleston, WV", 38.3498, -81.6326, 25.0),
        Leg("Huntington, WV", 38.4192, -82.4452, 29.0),
        Leg("Chillicothe, OH", 39.3331, -82.9824, 27.0),
        Leg("Columbus, OH", 39.9612, -82.9988, 28.0),
        Leg("Springfield, OH", 39.9242, -83.8088, 30.0),
        Leg("Indianapolis, IN", 39.7684, -86.1581, 30.0),
        Leg("Champaign, IL", 40.1164, -88.2434, 31.0),
        Leg("Bloomington, IL", 40.4842, -88.9937, 31.0),
        Leg("Peoria, IL", 40.6936, -89.5890, 29.0),
        Leg("Moline, IL", 41.5067, -90.5151, 30.0),
        Leg("Iowa City, IA", 41.6611, -91.5302, 31.0),
        Leg("Kalona, IA", 41.4817, -91.7035, 24.0),
    )

    const val ORIGIN = "Harrisonburg, VA"
    const val DESTINATION = "Kalona, IA"

    fun harrisonburgToKalona(spacingM: Double = 400.0): Route {
        val pts = ArrayList<LatLng>()
        val cumTime = ArrayList<Double>()
        var t = 0.0
        pts += LatLng(corridor[0].lat, corridor[0].lon); cumTime += 0.0
        for (i in 1 until corridor.size) {
            val a = LatLng(corridor[i - 1].lat, corridor[i - 1].lon)
            val b = LatLng(corridor[i].lat, corridor[i].lon)
            val len = Geo.distanceM(a, b)
            val n = maxOf(1, (len / spacingM).toInt())
            for (k in 1..n) {
                val f = k.toDouble() / n
                pts += Geo.lerp(a, b, f)
                cumTime += t + (len * f) / corridor[i].speedMps
            }
            t += len / corridor[i].speedMps
        }
        return Route(pts, cumTime.toDoubleArray())
    }
}
