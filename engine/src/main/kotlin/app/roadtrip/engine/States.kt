package app.roadtrip.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A stretch of the route inside one state. Distances are meters along the route. */
data class StateSegment(
    val code: String,
    val name: String,
    val startM: Double,
    val endM: Double,
    val plannedDurationS: Double,
) {
    val lengthM get() = endM - startM
}

/** Maps a position to a USPS state code (null when outside every known boundary). */
fun interface StateLookup {
    fun stateAt(p: LatLng): String?
}

object UsStates {
    val names: Map<String, String> = mapOf(
        "AL" to "Alabama", "AK" to "Alaska", "AZ" to "Arizona", "AR" to "Arkansas", "CA" to "California",
        "CO" to "Colorado", "CT" to "Connecticut", "DE" to "Delaware", "DC" to "District of Columbia",
        "FL" to "Florida", "GA" to "Georgia", "HI" to "Hawaii", "ID" to "Idaho", "IL" to "Illinois",
        "IN" to "Indiana", "IA" to "Iowa", "KS" to "Kansas", "KY" to "Kentucky", "LA" to "Louisiana",
        "ME" to "Maine", "MD" to "Maryland", "MA" to "Massachusetts", "MI" to "Michigan", "MN" to "Minnesota",
        "MS" to "Mississippi", "MO" to "Missouri", "MT" to "Montana", "NE" to "Nebraska", "NV" to "Nevada",
        "NH" to "New Hampshire", "NJ" to "New Jersey", "NM" to "New Mexico", "NY" to "New York",
        "NC" to "North Carolina", "ND" to "North Dakota", "OH" to "Ohio", "OK" to "Oklahoma", "OR" to "Oregon",
        "PA" to "Pennsylvania", "RI" to "Rhode Island", "SC" to "South Carolina", "SD" to "South Dakota",
        "TN" to "Tennessee", "TX" to "Texas", "UT" to "Utah", "VT" to "Vermont", "VA" to "Virginia",
        "WA" to "Washington", "WV" to "West Virginia", "WI" to "Wisconsin", "WY" to "Wyoming",
        "PR" to "Puerto Rico",
    )
    private val codeByName = names.entries.associate { it.value to it.key }
    fun codeForName(name: String): String? = codeByName[name]
}

/** Point-in-polygon state lookup over GeoJSON boundaries (even-odd rule, so holes work). */
class PolygonStateLookup private constructor(private val shapes: List<Shape>) : StateLookup {

    private class Shape(val code: String, val polygons: List<List<DoubleArray>>) {
        // polygon = list of rings; ring = flat [lon0, lat0, lon1, lat1, ...]
        val minLon: Double
        val maxLon: Double
        val minLat: Double
        val maxLat: Double

        init {
            var a = Double.MAX_VALUE; var b = -Double.MAX_VALUE
            var c = Double.MAX_VALUE; var d = -Double.MAX_VALUE
            for (poly in polygons) for (ring in poly) {
                var i = 0
                while (i < ring.size) {
                    a = minOf(a, ring[i]); b = maxOf(b, ring[i])
                    c = minOf(c, ring[i + 1]); d = maxOf(d, ring[i + 1])
                    i += 2
                }
            }
            minLon = a; maxLon = b; minLat = c; maxLat = d
        }
    }

    override fun stateAt(p: LatLng): String? {
        for (s in shapes) {
            if (p.lon < s.minLon || p.lon > s.maxLon || p.lat < s.minLat || p.lat > s.maxLat) continue
            for (poly in s.polygons) if (insidePolygon(poly, p.lon, p.lat)) return s.code
        }
        return null
    }

    private fun insidePolygon(rings: List<DoubleArray>, x: Double, y: Double): Boolean {
        var inside = false
        for (ring in rings) {
            val n = ring.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = ring[2 * i]; val yi = ring[2 * i + 1]
                val xj = ring[2 * j]; val yj = ring[2 * j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
        }
        return inside
    }

    companion object {
        /** Boundaries bundled in this module's resources (coarse: good to a few km, fine for "which state am I in"). */
        fun bundled(): PolygonStateLookup {
            val text = PolygonStateLookup::class.java.getResourceAsStream("/us-states.geojson")
                ?.bufferedReader()?.use { it.readText() }
                ?: error("us-states.geojson missing from resources")
            return fromGeoJson(text)
        }

        /** Features need a `properties.name` that is a full state name (or `properties.code`). */
        fun fromGeoJson(text: String): PolygonStateLookup {
            val root = Json.parseToJsonElement(text).jsonObject
            val shapes = root["features"]!!.jsonArray.mapNotNull { f ->
                val obj = f.jsonObject
                val props = obj["properties"]?.jsonObject
                val code = props?.get("code")?.jsonPrimitive?.content
                    ?: UsStates.codeForName(props?.get("name")?.jsonPrimitive?.content ?: return@mapNotNull null)
                    ?: return@mapNotNull null
                val geom = obj["geometry"]!!.jsonObject
                val coords = geom["coordinates"]!!.jsonArray
                val polys: List<JsonArray> = when (geom["type"]!!.jsonPrimitive.content) {
                    "Polygon" -> listOf(coords)
                    "MultiPolygon" -> coords.map { it.jsonArray }
                    else -> return@mapNotNull null
                }
                Shape(code, polys.map { poly -> poly.map { ring -> flatten(ring.jsonArray) } })
            }
            return PolygonStateLookup(shapes)
        }

        private fun flatten(ring: JsonArray): DoubleArray {
            val out = DoubleArray(ring.size * 2)
            ring.forEachIndexed { i, pt ->
                val a = pt.jsonArray
                out[2 * i] = a[0].jsonPrimitive.double
                out[2 * i + 1] = a[1].jsonPrimitive.double
            }
            return out
        }
    }
}

object StateSegmenter {
    /**
     * Splits [route] into per-state stretches. Samples every [stepM], then bisects each state change to
     * locate the boundary to ~1 m. Gaps in coarse boundary data (null lookups) never start a new state;
     * stretches shorter than [minSegmentM] are absorbed by their neighbour.
     */
    fun segment(
        route: Route,
        lookup: StateLookup,
        stepM: Double = 250.0,
        minSegmentM: Double = 100.0,
    ): List<StateSegment> {
        data class Raw(val code: String, var start: Double)

        val raws = ArrayList<Raw>()
        var current: String? = null
        var lastCurrentD = 0.0
        var d = 0.0
        while (true) {
            val s = lookup.stateAt(route.pointAt(d))
            if (s != null) {
                if (current == null) {
                    current = s; raws += Raw(s, 0.0); lastCurrentD = d
                } else if (s != current) {
                    var lo = lastCurrentD
                    var hi = d
                    repeat(14) {
                        val mid = (lo + hi) / 2
                        val ms = lookup.stateAt(route.pointAt(mid))
                        if (ms == null || ms == current) lo = mid else hi = mid
                    }
                    raws += Raw(s, hi)
                    current = s; lastCurrentD = d
                } else lastCurrentD = d
            }
            if (d >= route.totalM) break
            d = minOf(d + stepM, route.totalM)
        }
        if (raws.isEmpty()) return emptyList()

        // Absorb slivers (but never the first stretch's start).
        val merged = ArrayList<Raw>()
        for ((i, r) in raws.withIndex()) {
            val end = if (i + 1 < raws.size) raws[i + 1].start else route.totalM
            val tooShort = end - r.start < minSegmentM
            if (tooShort && merged.isNotEmpty()) continue
            if (merged.isNotEmpty() && merged.last().code == r.code) continue
            merged += r
        }
        return merged.mapIndexed { i, r ->
            val end = if (i + 1 < merged.size) merged[i + 1].start else route.totalM
            StateSegment(
                code = r.code,
                name = UsStates.names[r.code] ?: r.code,
                startM = r.start,
                endM = end,
                plannedDurationS = route.plannedTimeAtS(end) - route.plannedTimeAtS(r.start),
            )
        }
    }
}
