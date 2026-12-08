package app.roadtrip.offline

import app.roadtrip.engine.LatLng
import app.roadtrip.engine.RoutingException
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Runs the real BRouter over a tiny real rd5 (OSM extract of Dreieich, DE) with no network. */
class OfflineRouterTest {
    private val segments: File = run {
        // Copy the fixtures out of the classpath so BRouter gets a plain directory.
        val dir = Files.createTempDirectory("rd5").toFile().apply { deleteOnExit() }
        for (n in listOf("E5_N45.rd5", "E5_N50.rd5")) {
            OfflineRouterTest::class.java.getResourceAsStream("/segments/$n")!!.use { i ->
                File(dir, n).outputStream().use { i.copyTo(it) }
            }
        }
        dir
    }
    private val profiles: File = Files.createTempDirectory("brf").toFile().apply { deleteOnExit() }
        .also { OfflineRouter.installProfile(it) }
    private val router = OfflineRouter(segments, profiles)

    private val a = LatLng(50.002515, 8.720897)
    private val b = LatLng(50.002899, 8.712737)

    @Test fun routesWithPerPointTimes() {
        val data = router.route(a, b)
        assertTrue(data.points.size > 10, "points: ${data.points.size}")
        // Straight line is ~580 m; the road route is longer but not absurdly so.
        assertTrue(data.distanceM in 600.0..1500.0, "distance ${data.distanceM}")
        assertTrue(data.durationS in 30.0..400.0, "duration ${data.durationS}")
        val cum = data.cumTimeS!!
        assertEquals(data.points.size, cum.size)
        assertEquals(0.0, cum.first())
        assertTrue((1 until cum.size).all { cum[it] >= cum[it - 1] }, "times must not run backwards")
        // The result plugs straight into the engine.
        val route = data.toRoute()
        assertTrue(route.totalM > 500.0)
        assertTrue(route.plannedTotalS > 0.0)
    }

    @Test fun bothProfilesRouteAndOptionsParse() {
        for (opt in listOf(RouteOptions(), RouteOptions(profile = "car-vario"), RouteOptions(avoidTolls = true, avoidMotorways = true))) {
            val d = router.route(a, b, options = opt)
            assertTrue(d.distanceM > 500.0 && d.durationS > 10.0, "$opt: ${d.distanceM} m ${d.durationS} s")
        }
    }

    @Test fun viaPointForcesDetour() {
        val direct = router.route(a, b)
        val via = LatLng(50.0005, 8.7237)
        val detour = router.route(a, b, listOf(via))
        assertTrue(detour.distanceM > direct.distanceM, "${detour.distanceM} vs ${direct.distanceM}")
    }

    @Test fun reportsMissingTilesByName() {
        val berlin = LatLng(52.52, 13.40)
        assertEquals(listOf("E10_N50.rd5"), router.missingTiles(listOf(berlin)))
        val ex = assertFailsWith<RoutingException> { router.route(a, berlin) }
        assertTrue("E10_N50.rd5" in ex.message!!, ex.message)
    }

    @Test fun failsCleanlyWithoutProfile() {
        val bare = OfflineRouter(segments, Files.createTempDirectory("empty").toFile())
        assertFailsWith<RoutingException> { bare.route(a, b) }
    }

    @Test fun tileNames() {
        assertEquals("E5_N50.rd5", OfflineRouter.tileName(LatLng(50.0, 8.7)))
        assertEquals("E5_N45.rd5", OfflineRouter.tileName(LatLng(49.99, 8.7)))
        assertEquals("W80_N35.rd5", OfflineRouter.tileName(LatLng(38.4, -78.9))) // Harrisonburg, VA
        assertEquals("W95_N40.rd5", OfflineRouter.tileName(LatLng(41.48, -91.7))) // Kalona, IA
        assertEquals("W5_S5.rd5", OfflineRouter.tileName(LatLng(-1.0, -1.0)))
    }

    @Test fun tripCorridorTiles() {
        val tiles = OfflineRouter.tilesFor(listOf(LatLng(38.4496, -78.8689), LatLng(41.4800, -91.7060)))
        assertTrue("W80_N35.rd5" in tiles && "W95_N40.rd5" in tiles, tiles.toString())
        assertTrue(tiles.size in 4..8, tiles.toString())
    }
}
