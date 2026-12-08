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
        val trip = app.roadtrip.engine.TripFactory.fromRouteData("t", "Harrisonburg, VA", "Kalona, IA", data)
        println("STATES: " + trip.states.joinToString(" > ") { "%s %.0fmi %.1fh".format(it.code, (it.endM - it.startM) / 1609.344, it.plannedDurationS / 3600) })
        val r = trip.route
        println("WAYPOINTS: " + (0..10).joinToString(" ") { k ->
            val p = r.pointAt(r.totalM * k / 10); "%.2f,%.2f".format(p.lat, p.lon) })
        println("STRAIGHT: %.0f mi".format(app.roadtrip.engine.Geo.distanceM(start, end) / 1609.344))
        // Second route (warm caches) to see steady-state cost.
        val t1 = System.nanoTime()
        router.route(start, end)
        println("SECOND RUN: %.1f s".format((System.nanoTime() - t1) / 1e9))

        // Straight-line is ~ 700 mi; the road route is longer.
        assertTrue(data.distanceM / 1609.344 in 650.0..1000.0, "miles ${data.distanceM / 1609.344}")
        assertTrue(route.plannedTotalS / 3600 in 9.0..20.0, "hours ${route.plannedTotalS / 3600}")
    }

    /** Same trip with different preferences, to see what actually changes the road chosen. */
    @Test fun optionVariants() {
        val dir = System.getenv("RD5_DIR")?.let(::File)
        if (dir == null || !dir.isDirectory) return
        val profiles = Files.createTempDirectory("brf").toFile().also { OfflineRouter.installProfile(it) }
        val router = OfflineRouter(dir, profiles)
        val start = PlaceIndex.bundled().search("Harrisonburg, VA").first().location
        val end = PlaceIndex.bundled().search("Kalona, IA").first().location
        val variants = listOf(
            "vmax90 (old default)" to RouteOptions(targetSpeedKmh = 90),
            "vmax110" to RouteOptions(targetSpeedKmh = 110),
            "vmax120" to RouteOptions(targetSpeedKmh = 120),
            "vmax130" to RouteOptions(targetSpeedKmh = 130),
            "vmax120 no tolls" to RouteOptions(targetSpeedKmh = 120, avoidTolls = true),
        )
        for ((name, opt) in variants) {
            val t0 = System.nanoTime()
            val d = router.route(start, end, options = opt)
            val secs = (System.nanoTime() - t0) / 1e9
            val trip = app.roadtrip.engine.TripFactory.fromRouteData("v", "a", "b", d)
            println("VARIANT %-22s %4.0f mi %5.2f h  avg %4.1f mph  %4.0fs  %s".format(
                name, d.distanceM / 1609.344, d.durationS / 3600, d.distanceM / d.durationS * 2.23694, secs,
                trip.states.joinToString(">") { it.code + (it.endM - it.startM).let { m -> "" + (m / 1609.344).toInt() } }))
        }
    }

    /** Diagnostic: BRouter's own log for a variant that fails. */
    @Test fun debugLog() {
        val dir = System.getenv("RD5_DIR")?.let(::File)
        if (dir == null || !dir.isDirectory || System.getenv("RD5_DEBUG") == null) return
        val profiles = Files.createTempDirectory("brf").toFile().also { OfflineRouter.installProfile(it) }
        val start = PlaceIndex.bundled().search("Harrisonburg, VA").first().location
        val end = PlaceIndex.bundled().search("Kalona, IA").first().location
        val wl = listOf(start, end).mapIndexed { i, p -> btools.router.OsmNodeNamed().apply {
            name = "wp$i"; ilon = 180_000_000 + Math.round(p.lon * 1e6).toInt(); ilat = 90_000_000 + Math.round(p.lat * 1e6).toInt() } }
        val ctx = btools.router.RoutingContext().apply {
            localFunction = File(profiles, "car-vario.brf").absolutePath
            keyValues = hashMapOf("vmax" to "110")
        }
        val out = Files.createTempDirectory("out").toFile()
        val buf = java.io.ByteArrayOutputStream()
        val old = System.out
        System.setOut(java.io.PrintStream(buf, true))
        try {
            val e = btools.router.RoutingEngine(File(out, "t").absolutePath, null, dir, wl, ctx)
            e.doRun(0)
            System.setOut(old)
            println("DBG error=" + e.errorMessage)
        } finally { System.setOut(old) }
        val lines = buf.toString().lines()
        println("DBG lines=" + lines.size)
        lines.takeLast(60).forEach { println("DBG " + it.take(200)) }
    }
}
