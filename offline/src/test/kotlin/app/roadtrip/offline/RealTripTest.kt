package app.roadtrip.offline

import app.roadtrip.engine.LatLng
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Real-data check, skipped unless RD5_DIR points at downloaded brouter.de tiles (the CI
 * `offline-check` workflow does that). Prints size/time facts and asserts only sanity bounds.
 */
class RealTripTest {
    @Test fun harrisonburgToKalona() {
        val dir = System.getenv("RD5_DIR")?.let(::File)
        if (dir == null || !dir.isDirectory) { println("RealTripTest skipped (RD5_DIR unset)"); return }
        val profiles = Files.createTempDirectory("brf").toFile().also { OfflineRouter.installProfile(it) }
        val router = OfflineRouter(dir, profiles)
        val start = PlaceIndex.bundled().search("Harrisonburg, VA").first().location
        val end = PlaceIndex.bundled().search("Kalona, IA").first().location

        val have = dir.listFiles { f -> f.name.endsWith(".rd5") }!!.sortedBy { it.name }
        println("TILES: " + have.joinToString { "${it.name}=${it.length() / 1_000_000}MB" } +
            " total=${have.sumOf { it.length() } / 1_000_000}MB")
        println("NEEDED: " + OfflineRouter.tilesFor(listOf(start, end)))
        println("MISSING: " + router.missingTiles(listOf(start, end)))

        val rt = Runtime.getRuntime()
        val t0 = System.nanoTime()
        val data = router.route(start, end)
        val secs = (System.nanoTime() - t0) / 1e9
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / 1_000_000
        val route = data.toRoute()
        println("ROUTE: %.0f mi, %.1f h planned, %d points, %.1f s to compute, heap in use ~%d MB (max %d MB)".format(
            data.distanceM / 1609.344, data.durationS / 3600, data.points.size, secs, usedMb, rt.maxMemory() / 1_000_000))
        println("AVG PLANNED SPEED: %.1f mph".format(data.distanceM / data.durationS * 2.23694))
        // Second route (warm caches) to see steady-state cost.
        val t1 = System.nanoTime()
        router.route(start, end)
        println("SECOND RUN: %.1f s".format((System.nanoTime() - t1) / 1e9))

        // Straight-line is ~ 700 mi; the road route is longer.
        assertTrue(data.distanceM / 1609.344 in 650.0..1000.0, "miles ${data.distanceM / 1609.344}")
        assertTrue(route.plannedTotalS / 3600 in 9.0..20.0, "hours ${route.plannedTotalS / 3600}")
    }
}
