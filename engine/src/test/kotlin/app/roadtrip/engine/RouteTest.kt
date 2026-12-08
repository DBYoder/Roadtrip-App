package app.roadtrip.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteTest {
    private val eq = LatLng(0.0, 0.0)

    @Test fun `one degree of latitude is about 111 km`() {
        assertEquals(111_195.0, Geo.distanceM(eq, LatLng(1.0, 0.0)), 50.0)
    }

    @Test fun `known city pair distance is sane`() {
        // Harrisonburg VA -> Kalona IA great-circle is ~1,140 km
        val d = Geo.distanceM(LatLng(38.4496, -78.8689), LatLng(41.4817, -91.7035))
        assertEquals(1_140_000.0, d, 25_000.0)
    }

    @Test fun `pointAt and snap round trip`() {
        val r = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.1), LatLng(0.1, 0.1)))
        for (frac in listOf(0.0, 0.1, 0.5, 0.77, 1.0)) {
            val d = r.totalM * frac
            val s = r.snap(r.pointAt(d), 0.0, r.totalM)
            assertEquals(d, s.distM, 0.5)
            assertEquals(0.0, s.offsetM, 0.5)
        }
    }

    @Test fun `offset from route is measured perpendicular`() {
        val r = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.2)))
        val p = LatLng(0.001, 0.1) // ~111 m north of the midpoint
        val s = r.snap(p, 0.0, r.totalM)
        assertEquals(111.2, s.offsetM, 1.0)
        assertEquals(r.totalM / 2, s.distM, 5.0)
    }

    @Test fun `window keeps us on the outbound leg of an out-and-back`() {
        // A -> B -> back over the same road. Standing at the midpoint on the way OUT must not snap to the way BACK.
        val r = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.2), LatLng(0.0, 0.0)))
        val mid = LatLng(0.0, 0.1)
        val out = r.snap(mid, 0.0, r.totalM * 0.3)
        assertEquals(r.totalM * 0.25, out.distM, 5.0)
        val back = r.snap(mid, r.totalM * 0.6, r.totalM)
        assertEquals(r.totalM * 0.75, back.distM, 5.0)
    }

    @Test fun `rejoin finds the first stretch near the position`() {
        val r = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.2), LatLng(0.0, 0.0)))
        val s = assertNotNull(r.rejoin(LatLng(0.0, 0.1), 0.0, 100.0))
        assertEquals(r.totalM * 0.25, s.distM, 5.0)
        assertNull(r.rejoin(LatLng(0.5, 0.1), 0.0, 100.0))
    }

    @Test fun `planned time interpolates and falls back to speed`() {
        val r = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.1)), fallbackSpeedMps = 20.0)
        assertEquals(r.totalM / 20.0, r.plannedTotalS, 1e-6)
        assertEquals(r.totalM / 40.0, r.plannedTimeAtS(r.totalM / 2), 1e-6)
        val custom = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.05), LatLng(0.0, 0.1)), doubleArrayOf(0.0, 100.0, 1000.0))
        assertEquals(550.0, custom.plannedTimeAtS(custom.cumDistM[1] + (custom.totalM - custom.cumDistM[1]) / 2), 1e-6)
    }

    @Test fun `duplicate points do not break snapping`() {
        val r = Route(listOf(LatLng(0.0, 0.0), LatLng(0.0, 0.0), LatLng(0.0, 0.1)))
        val s = r.snap(LatLng(0.0, 0.05), 0.0, r.totalM)
        assertTrue(s.offsetM < 1.0)
    }
}
