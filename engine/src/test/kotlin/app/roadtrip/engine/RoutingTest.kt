package app.roadtrip.engine

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoutingTest {

    /** Reference encoder so decode can be round-tripped at precision 6. */
    private fun encode(points: List<LatLng>, precision: Int): String {
        val f = Math.pow(10.0, precision.toDouble())
        val sb = StringBuilder()
        var pLat = 0L; var pLon = 0L
        fun put(v0: Long) {
            var v = if (v0 < 0) (v0 shl 1).inv() else v0 shl 1
            while (v >= 0x20) { sb.append(((0x20 or (v and 0x1f).toInt()) + 63).toChar()); v = v shr 5 }
            sb.append((v.toInt() + 63).toChar())
        }
        for (p in points) {
            val la = Math.round(p.lat * f); val lo = Math.round(p.lon * f)
            put(la - pLat); put(lo - pLon); pLat = la; pLon = lo
        }
        return sb.toString()
    }

    @Test fun `decodes the canonical Google example`() {
        val pts = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].lat, 1e-9); assertEquals(-120.2, pts[0].lon, 1e-9)
        assertEquals(40.7, pts[1].lat, 1e-9); assertEquals(-120.95, pts[1].lon, 1e-9)
        assertEquals(43.252, pts[2].lat, 1e-9); assertEquals(-126.453, pts[2].lon, 1e-9)
    }

    @Test fun `precision 6 round trip`() {
        val pts = listOf(LatLng(38.449612, -78.868901), LatLng(38.449999, -78.870123), LatLng(41.481700, -91.703500))
        val back = Polyline.decode(encode(pts, 6), 6)
        assertEquals(pts.size, back.size)
        pts.zip(back).forEach { (a, b) -> assertTrue(abs(a.lat - b.lat) < 1e-6 && abs(a.lon - b.lon) < 1e-6) }
    }

    private fun osrmJson(points: List<LatLng>, durations: List<Double>?, duration: Double = 100.0, code: String = "Ok"): String {
        val ann = durations?.joinToString(",", prefix = "\"annotation\":{\"duration\":[", postfix = "]}") ?: ""
        return """{"code":"$code","routes":[{"geometry":"${encode(points, 6).replace("\\", "\\\\")}","distance":5000.0,"duration":$duration,"legs":[{${ann}}]}],"waypoints":[]}"""
    }

    private val line = listOf(LatLng(38.0, -78.0), LatLng(38.0, -78.01), LatLng(38.0, -78.02), LatLng(38.0, -78.03))

    @Test fun `parses an OSRM response with per-edge durations`() {
        val data = OsrmSpec.parse(osrmJson(line, listOf(10.0, 10.0, 30.0), duration = 100.0))
        assertEquals(4, data.points.size)
        val cum = assertNotNull(data.cumTimeS)
        // durations are rescaled so the profile ends at the service's total duration
        assertEquals(0.0, cum[0], 1e-9)
        assertEquals(100.0, cum.last(), 1e-6)
        assertEquals(20.0, cum[1], 1e-6); assertEquals(40.0, cum[2], 1e-6)
        val route = data.toRoute()
        assertEquals(100.0, route.plannedTotalS, 1e-6)
    }

    @Test fun `falls back to uniform time when annotations do not line up`() {
        val data = OsrmSpec.parse(osrmJson(line, listOf(10.0, 10.0), duration = 90.0)) // 2 durations for 3 edges
        assertNull(data.cumTimeS)
        val route = data.toRoute()
        assertEquals(90.0, route.plannedTotalS, 1e-6)
        assertEquals(45.0, route.plannedTimeAtS(route.totalM / 2), 0.5)
    }

    @Test fun `parses geojson geometry too`() {
        val json = """{"code":"Ok","routes":[{"geometry":{"type":"LineString","coordinates":[[-78.0,38.0],[-78.1,38.0]]},"distance":8700.0,"duration":500.0,"legs":[]}]}"""
        val d = OsrmSpec.parse(json)
        assertEquals(LatLng(38.0, -78.1), d.points[1])
    }

    @Test fun `routing errors become RoutingException`() {
        assertFailsWith<RoutingException> { OsrmSpec.parse("""{"code":"NoRoute","message":"Impossible route"}""") }
        assertFailsWith<RoutingException> { OsrmSpec.parse("not json") }
    }

    @Test fun `route url is lon,lat ordered and requests full geometry`() {
        val url = OsrmSpec.routeUrl(LatLng(38.4496, -78.8689), LatLng(41.4817, -91.7035))
        assertTrue(url.contains("/route/v1/driving/-78.8689,38.4496;-91.7035,41.4817?"))
        assertTrue(url.contains("overview=full") && url.contains("geometries=polyline6"))
    }

    @Test fun `parses nominatim results`() {
        val json = """[{"lat":"38.4495688","lon":"-78.8689155","display_name":"Harrisonburg, Virginia, United States"},
            {"lat":"bad","lon":"1","display_name":"broken"}]"""
        val places = NominatimSpec.parse(json)
        assertEquals(1, places.size)
        assertEquals("Harrisonburg, Virginia, United States", places[0].displayName)
        assertEquals(38.4495688, places[0].location.lat, 1e-9)
        assertTrue(NominatimSpec.searchUrl("Kalona, IA").contains("q=Kalona%2C+IA"))
    }
}
