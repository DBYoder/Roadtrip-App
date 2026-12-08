package app.roadtrip.offline

import app.roadtrip.engine.Geo
import app.roadtrip.engine.LatLng
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaceIndexTest {
    private val idx = PlaceIndex.bundled()

    private fun first(q: String) = idx.search(q).first()

    @Test fun cityAndStateCode() {
        val p = first("Harrisonburg, VA")
        assertEquals("Harrisonburg, VA", p.displayName)
        assertTrue(Geo.distanceM(p.location, LatLng(38.449, -78.869)) < 3_000)
        assertEquals("Kalona, IA", first("Kalona, IA").displayName)
    }

    @Test fun stateNameAndNoComma() {
        assertEquals("Harrisonburg, VA", first("harrisonburg virginia").displayName)
        assertEquals("Harrisonburg, VA", first("Harrisonburg, Virginia").displayName)
        assertEquals("Harrisonburg, VA", first("harrisonburg va").displayName)
        assertEquals("Harrisonburg, LA", first("Harrisonburg, LA").displayName)
    }

    @Test fun multiWordStatesAndCities() {
        assertEquals("Charleston, WV", first("charleston west virginia").displayName)
        assertEquals("Salt Lake City, UT", first("salt lake city, ut").displayName)
    }

    @Test fun ambiguousNamesListEveryState() {
        val all = idx.search("Springfield", limit = 50).map { it.displayName }
        assertTrue("Springfield, IL" in all && "Springfield, MO" in all && "Springfield, MA" in all)
    }

    @Test fun prefixAndWordPrefix() {
        assertTrue(idx.search("kalo").any { it.displayName == "Kalona, IA" })
        assertTrue(idx.search("vegas, nv").any { it.displayName.startsWith("Las Vegas") })
    }

    @Test fun coordinatesPassThrough() {
        val p = first("38.45, -78.87")
        assertEquals(LatLng(38.45, -78.87), p.location)
        assertTrue(idx.search("95, 200").isEmpty() || idx.search("95, 200").none { it.location.lat == 95.0 })
    }

    @Test fun nonsenseIsEmpty() {
        assertTrue(idx.search("zzzzqx").isEmpty())
        assertTrue(idx.search("   ").isEmpty())
    }
}
