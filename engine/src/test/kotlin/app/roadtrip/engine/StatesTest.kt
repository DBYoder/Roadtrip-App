package app.roadtrip.engine

import app.roadtrip.engine.sim.SampleRoutes
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StatesTest {
    private val lookup = PolygonStateLookup.bundled()

    @Test fun `bundled boundaries place cities in the right state`() {
        val cases = mapOf(
            "VA" to LatLng(38.4496, -78.8689), // Harrisonburg
            "IA" to LatLng(41.4817, -91.7035), // Kalona
            "WV" to LatLng(38.3498, -81.6326), // Charleston
            "OH" to LatLng(39.9612, -82.9988), // Columbus
            "IN" to LatLng(39.7684, -86.1581), // Indianapolis
            "IL" to LatLng(40.1164, -88.2434), // Champaign
            "CA" to LatLng(34.0522, -118.2437),
        )
        cases.forEach { (code, p) -> assertEquals(code, lookup.stateAt(p), "for $code") }
        assertNull(lookup.stateAt(LatLng(35.0, -60.0))) // Atlantic
    }

    @Test fun `corridor route crosses VA WV OH IN IL IA in order, contiguously`() {
        val route = SampleRoutes.harrisonburgToKalona()
        val segs = StateSegmenter.segment(route, lookup)
        assertEquals(listOf("VA", "WV", "OH", "IN", "IL", "IA"), segs.map { it.code })
        assertEquals(0.0, segs.first().startM, 1e-9)
        assertEquals(route.totalM, segs.last().endM, 1e-9)
        segs.zipWithNext().forEach { (a, b) -> assertEquals(a.endM, b.startM, 1e-9) }
        assertEquals(route.plannedTotalS, segs.sumOf { it.plannedDurationS }, 1e-3)
        segs.forEach { assertTrue(it.lengthM > 20_000, "${it.code} too short: ${it.lengthM}") }
    }

    /** Two unit squares side by side: boundary at lon=0.5; route runs west->east along lat 0.5. */
    private val twoSquares = """{"type":"FeatureCollection","features":[
      {"type":"Feature","properties":{"code":"VA"},"geometry":{"type":"Polygon","coordinates":[[[0,0],[0.5,0],[0.5,1],[0,1],[0,0]]]}},
      {"type":"Feature","properties":{"code":"WV"},"geometry":{"type":"Polygon","coordinates":[[[0.5,0],[1,0],[1,1],[0.5,1],[0.5,0]]]}}]}"""

    @Test fun `boundary crossing is located to within a few meters`() {
        val route = Route(listOf(LatLng(0.5, 0.05), LatLng(0.5, 0.95)))
        val segs = StateSegmenter.segment(route, PolygonStateLookup.fromGeoJson(twoSquares), stepM = 5_000.0)
        assertEquals(listOf("VA", "WV"), segs.map { it.code })
        val expected = Geo.distanceM(LatLng(0.5, 0.05), LatLng(0.5, 0.5))
        assertTrue(abs(segs[0].endM - expected) < 5.0, "boundary at ${segs[0].endM}, expected $expected")
    }

    @Test fun `holes are respected and gaps do not create segments`() {
        val holey = """{"type":"FeatureCollection","features":[
          {"type":"Feature","properties":{"code":"VA"},"geometry":{"type":"Polygon","coordinates":[
            [[0,0],[1,0],[1,1],[0,1],[0,0]], [[0.4,0.4],[0.6,0.4],[0.6,0.6],[0.4,0.6],[0.4,0.4]]]}}]}"""
        val l = PolygonStateLookup.fromGeoJson(holey)
        assertEquals("VA", l.stateAt(LatLng(0.2, 0.2)))
        assertNull(l.stateAt(LatLng(0.5, 0.5))) // inside the hole
        // a route through the hole stays one VA segment
        val segs = StateSegmenter.segment(Route(listOf(LatLng(0.5, 0.05), LatLng(0.5, 0.95))), l, stepM = 2_000.0)
        assertEquals(listOf("VA"), segs.map { it.code })
    }
}
