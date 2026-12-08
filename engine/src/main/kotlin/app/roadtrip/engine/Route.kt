package app.roadtrip.engine

import kotlin.math.cos
import kotlin.math.hypot

/** Where a position lands on a [Route]: distance along it and how far off it the position was. */
data class Snap(val distM: Double, val offsetM: Double)

/**
 * A driving route as a polyline, with cumulative distance and (optionally) planned cumulative
 * driving time at every vertex. Immutable after construction.
 *
 * @param cumTimeS planned cumulative seconds at each point (same size as [points], non-decreasing).
 *   When null, time is derived from [fallbackSpeedMps].
 */
class Route(
    val points: List<LatLng>,
    cumTimeS: DoubleArray? = null,
    fallbackSpeedMps: Double = 27.0, // ~60 mph
) {
    val cumDistM: DoubleArray
    val totalM: Double
    val plannedCumTimeS: DoubleArray
    val plannedTotalS: Double

    init {
        require(points.size >= 2) { "A route needs at least 2 points" }
        require(cumTimeS == null || cumTimeS.size == points.size) { "cumTimeS must match points" }
        cumDistM = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cumDistM[i] = cumDistM[i - 1] + Geo.distanceM(points[i - 1], points[i])
        }
        totalM = cumDistM.last()
        require(totalM > 0.0) { "Route has zero length" }
        plannedCumTimeS = cumTimeS?.copyOf() ?: DoubleArray(points.size) { cumDistM[it] / fallbackSpeedMps }
        plannedTotalS = plannedCumTimeS.last()
    }

    /** Index i of the segment (points[i] -> points[i+1]) containing [distM] (clamped). */
    fun segmentIndexAt(distM: Double): Int {
        val d = distM.coerceIn(0.0, totalM)
        var lo = 0
        var hi = points.size - 2
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (cumDistM[mid] <= d) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun pointAt(distM: Double): LatLng {
        val d = distM.coerceIn(0.0, totalM)
        val i = segmentIndexAt(d)
        val len = cumDistM[i + 1] - cumDistM[i]
        val t = if (len > 0) (d - cumDistM[i]) / len else 0.0
        return Geo.lerp(points[i], points[i + 1], t)
    }

    /** Planned driving seconds from the start to [distM] along the route. */
    fun plannedTimeAtS(distM: Double): Double {
        val d = distM.coerceIn(0.0, totalM)
        val i = segmentIndexAt(d)
        val len = cumDistM[i + 1] - cumDistM[i]
        val t = if (len > 0) (d - cumDistM[i]) / len else 0.0
        return plannedCumTimeS[i] + (plannedCumTimeS[i + 1] - plannedCumTimeS[i]) * t
    }

    /** Closest point to [p] among segments overlapping the distance window [fromM]..[toM]. */
    fun snap(p: LatLng, fromM: Double, toM: Double): Snap {
        val i0 = segmentIndexAt(fromM)
        val i1 = segmentIndexAt(toM)
        var best = Snap(0.0, Double.MAX_VALUE)
        for (i in i0..i1) {
            val s = projectOnSegment(p, i)
            if (s.offsetM < best.offsetM) best = s
        }
        return best
    }

    /**
     * First stretch of route at/after [minDistM] that passes within [maxOffsetM] of [p]; returns the
     * closest point of that stretch, or null when the route never comes that close. Used to rejoin the
     * route after a detour without being fooled by an out-and-back overlap earlier in the trip.
     */
    fun rejoin(p: LatLng, minDistM: Double, maxOffsetM: Double): Snap? {
        var best: Snap? = null
        for (i in segmentIndexAt(minDistM) until points.size - 1) {
            val s = projectOnSegment(p, i)
            if (s.offsetM <= maxOffsetM) {
                if (best == null || s.offsetM < best.offsetM) best = s
            } else if (best != null) {
                break // left the first matching stretch
            }
        }
        return best
    }

    private fun projectOnSegment(p: LatLng, i: Int): Snap {
        val a = points[i]
        val b = points[i + 1]
        val ky = Geo.METERS_PER_DEGREE_LAT
        val kx = ky * cos(Geo.rad(p.lat))
        // Local flat frame centered on p.
        val ax = (a.lon - p.lon) * kx
        val ay = (a.lat - p.lat) * ky
        val bx = (b.lon - p.lon) * kx
        val by = (b.lat - p.lat) * ky
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 > 0) (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
        val offset = hypot(ax + dx * t, ay + dy * t)
        val segLen = cumDistM[i + 1] - cumDistM[i]
        return Snap(cumDistM[i] + segLen * t, offset)
    }
}
