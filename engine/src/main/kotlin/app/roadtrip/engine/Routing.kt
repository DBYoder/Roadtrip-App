package app.roadtrip.engine

import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class RoutingException(message: String) : Exception(message)

/** A geocoded place. */
data class Place(val displayName: String, val location: LatLng)

/** Result of a routing request, before it becomes a [Route]. */
class RouteData(
    val points: List<LatLng>,
    val distanceM: Double,
    val durationS: Double,
    /** Planned cumulative seconds per point, when the service gave per-edge durations. */
    val cumTimeS: DoubleArray?,
) {
    fun toRoute(): Route = Route(points, cumTimeS ?: uniformTime())

    private fun uniformTime(): DoubleArray {
        // Spread the service's total duration proportionally to distance.
        val r = Route(points)
        return DoubleArray(points.size) { r.cumDistM[it] / r.totalM * durationS }
    }
}

/** Google encoded-polyline decoding (OSRM uses precision 6 by default for `polyline6`). */
object Polyline {
    fun decode(encoded: String, precision: Int = 6): List<LatLng> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<LatLng>()
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            var result = 0L; var shift = 0; var b: Int
            do { b = encoded[index++].code - 63; result = result or ((b and 0x1f).toLong() shl shift); shift += 5 } while (b >= 0x20)
            lat += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            result = 0L; shift = 0
            do { b = encoded[index++].code - 63; result = result or ((b and 0x1f).toLong() shl shift); shift += 5 } while (b >= 0x20)
            lon += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            out += LatLng(lat / factor, lon / factor)
        }
        return out
    }
}

/**
 * OSRM (router.project-osrm.org or self-hosted). The public demo server is for light personal use only.
 * This module never does network I/O: the app fetches [routeUrl] and hands the body to [parse].
 */
object OsrmSpec {
    const val DEMO_BASE = "https://router.project-osrm.org"

    fun routeUrl(from: LatLng, to: LatLng, via: List<LatLng> = emptyList(), base: String = DEMO_BASE): String {
        val coords = (listOf(from) + via + to).joinToString(";") { "${it.lon},${it.lat}" }
        return "$base/route/v1/driving/$coords?overview=full&geometries=polyline6" +
            "&annotations=duration&steps=false&alternatives=false"
    }

    fun parse(json: String): RouteData {
        val root = try { Json.parseToJsonElement(json).jsonObject } catch (e: Exception) {
            throw RoutingException("Not JSON: ${e.message}")
        }
        val code = root["code"]?.jsonPrimitive?.content
        if (code != "Ok") throw RoutingException("OSRM said ${code ?: "nothing"}: ${root["message"]?.jsonPrimitive?.content ?: ""}")
        val route = root["routes"]?.jsonArray?.firstOrNull()?.jsonObject ?: throw RoutingException("No route returned")

        val geometry = route["geometry"] ?: throw RoutingException("Route has no geometry")
        val points: List<LatLng> = if (geometry is JsonObject) {
            // geometries=geojson
            geometry["coordinates"]!!.jsonArray.map { LatLng(it.jsonArray[1].jsonPrimitive.double, it.jsonArray[0].jsonPrimitive.double) }
        } else Polyline.decode(geometry.jsonPrimitive.content, 6)
        if (points.size < 2) throw RoutingException("Route geometry too short")

        val distance = route["distance"]!!.jsonPrimitive.double
        val duration = route["duration"]!!.jsonPrimitive.double

        // Per-edge durations (one per consecutive point pair, across all legs) give a realistic time profile.
        val edgeDurations = route["legs"]?.jsonArray?.flatMap { leg ->
            leg.jsonObject["annotation"]?.jsonObject?.get("duration")?.jsonArray?.map { it.jsonPrimitive.double } ?: emptyList()
        } ?: emptyList()
        val cum = if (edgeDurations.size == points.size - 1 && edgeDurations.sum() > 0) {
            val scale = duration / edgeDurations.sum()
            DoubleArray(points.size).also { for (i in 1 until points.size) it[i] = it[i - 1] + edgeDurations[i - 1] * scale }
        } else null
        return RouteData(points, distance, duration, cum)
    }
}

/**
 * Nominatim (OpenStreetMap) geocoding. Their policy: identify your app in the User-Agent, max ~1 request/second,
 * no autocomplete-as-you-type. Fine for "enter two places, tap go".
 */
object NominatimSpec {
    const val DEMO_BASE = "https://nominatim.openstreetmap.org"

    fun searchUrl(query: String, limit: Int = 5, countryCodes: String? = "us", base: String = DEMO_BASE): String {
        val q = URLEncoder.encode(query, "UTF-8")
        val cc = if (countryCodes != null) "&countrycodes=$countryCodes" else ""
        return "$base/search?q=$q&format=jsonv2&limit=$limit$cc"
    }

    fun parse(json: String): List<Place> {
        val arr = try { Json.parseToJsonElement(json) as? JsonArray } catch (e: Exception) { null }
            ?: throw RoutingException("Unexpected geocoder response")
        return arr.mapNotNull { e ->
            val o = e.jsonObject
            val lat = o["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = o["lon"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return@mapNotNull null
            Place(o["display_name"]?.jsonPrimitive?.content ?: "$lat,$lon", LatLng(lat, lon))
        }
    }
}
