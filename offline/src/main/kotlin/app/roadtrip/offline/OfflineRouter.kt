package app.roadtrip.offline

import app.roadtrip.engine.LatLng
import app.roadtrip.engine.RouteData
import app.roadtrip.engine.RoutingException
import btools.router.OsmNodeNamed
import btools.router.OsmPathElement
import btools.router.RoutingContext
import btools.router.RoutingEngine
import java.io.File
import kotlin.math.floor

/**
 * Routing preferences. The default profile `car-fast` minimises travel time on a US-tuned speed model; `car-vario` is
 * BRouter's kinematic eco/time blend (its 90 km/h default target makes it prefer short roads over interstates).
 */
data class RouteOptions(
    val profile: String = OfflineRouter.DEFAULT_PROFILE,
    val avoidTolls: Boolean = false,
    val avoidMotorways: Boolean = false,
) {
    /**
     * Only enabled flags are passed. BRouter caches a compiled profile under a checksum that SUMS the hashes of the
     * overrides, so {avoid_toll=1, avoid_motorways=0} and {avoid_toll=0, avoid_motorways=1} would share one cache entry.
     */
    internal fun toParams(): HashMap<String, String> = HashMap<String, String>().also {
        if (avoidTolls) it["avoid_toll"] = "1"
        if (avoidMotorways) it["avoid_motorways"] = "1"
    }
}

/**
 * Car routing with no network, on top of BRouter and its `.rd5` segment files.
 *
 * [segmentDir] holds the downloaded 5x5-degree tiles (`E5_N50.rd5`...). [profileDir] holds
 * the `.brf` profiles and `lookups.dat`; [installProfile] puts the bundled copies there.
 *
 * BRouter keeps global caches, so calls are serialised. Routing a long trip takes a while
 * (seconds to a minute on a phone-class CPU): call [route] off the main thread.
 */
class OfflineRouter(
    private val segmentDir: File,
    private val profileDir: File,
) {
    /** Route start -> [via]... -> end. Time per point is BRouter's kinematic estimate. */
    @Synchronized
    fun route(start: LatLng, end: LatLng, via: List<LatLng> = emptyList(), options: RouteOptions = RouteOptions()): RouteData {
        val missing = missingTiles(listOf(start) + via + end)
        if (missing.isNotEmpty()) {
            throw RoutingException("Missing map data: " + missing.joinToString(", "))
        }
        val profileFile = File(profileDir, "${options.profile}.brf")
        if (!profileFile.isFile || !File(profileDir, "lookups.dat").isFile) {
            throw RoutingException("Routing profile not installed in $profileDir")
        }
        val waypoints = (listOf(start) + via + end).mapIndexed { i, p -> waypoint("wp$i", p) }
        val ctx = RoutingContext().apply {
            localFunction = profileFile.absolutePath
            keyValues = options.toParams()
        }
        val engine = RoutingEngine(null, null, segmentDir, waypoints, ctx)
        engine.quite = true
        engine.doRun(0)
        engine.errorMessage?.let { throw RoutingException(it) }
        val track = engine.foundTrack ?: throw RoutingException("No route found")
        return toRouteData(track.nodes, track.distance.toDouble())
    }

    /** Tile files that [points] would need but [segmentDir] does not have. */
    fun missingTiles(points: List<LatLng>): List<String> =
        tilesFor(points).filterNot { File(segmentDir, it).isFile }

    companion object {
        const val DEFAULT_PROFILE = "car-fast"
        val PROFILES = listOf("car-fast", "car-vario")

        /** Copy the bundled profiles and lookup table into [dir] (idempotent). */
        fun installProfile(dir: File) {
            dir.mkdirs()
            for (name in PROFILES.map { "$it.brf" } + "lookups.dat") {
                val src = OfflineRouter::class.java.getResourceAsStream("/brouter/$name")
                    ?: throw IllegalStateException("bundled $name missing")
                src.use { input -> File(dir, name).outputStream().use { input.copyTo(it) } }
            }
        }

        /** Name of the `.rd5` tile containing a point, e.g. `E5_N50.rd5`. */
        fun tileName(p: LatLng): String {
            val lon = floor(p.lon / 5.0).toInt() * 5
            val lat = floor(p.lat / 5.0).toInt() * 5
            return (if (lon < 0) "W${-lon}" else "E$lon") + "_" +
                (if (lat < 0) "S${-lat}" else "N$lat") + ".rd5"
        }

        /**
         * Tiles a trip touches, judged from the waypoints and the straight lines between them
         * (sampled every ~0.5 degrees). A real route can stray into a neighbour tile near an
         * edge; a failed route then reports the actual miss.
         */
        fun tilesFor(points: List<LatLng>): List<String> {
            val out = LinkedHashSet<String>()
            for (i in points.indices) {
                out += tileName(points[i])
                if (i == 0) continue
                val a = points[i - 1]; val b = points[i]
                val steps = maxOf(1, (maxOf(kotlin.math.abs(b.lat - a.lat), kotlin.math.abs(b.lon - a.lon)) / 0.5).toInt())
                for (s in 1 until steps) {
                    val f = s / steps.toDouble()
                    out += tileName(LatLng(a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f))
                }
            }
            return out.toList()
        }

        private fun waypoint(name: String, p: LatLng) = OsmNodeNamed().apply {
            this.name = name
            ilon = 180_000_000 + Math.round(p.lon * 1_000_000).toInt()
            ilat = 90_000_000 + Math.round(p.lat * 1_000_000).toInt()
        }

        internal fun toRouteData(nodes: List<OsmPathElement>, distanceM: Double): RouteData {
            val pts = ArrayList<LatLng>(nodes.size)
            val times = ArrayList<Double>(nodes.size)
            val t0 = nodes.first().time.toDouble()
            var last = 0.0
            for (n in nodes) {
                val p = LatLng((n.iLat - 90_000_000) / 1e6, (n.iLon - 180_000_000) / 1e6)
                if (pts.isNotEmpty() && pts.last() == p) continue
                last = maxOf(last, n.time - t0) // never run backwards
                pts += p
                times += last
            }
            if (pts.size < 2) throw RoutingException("Route has no length")
            return RouteData(pts, distanceM, last, times.toDoubleArray())
        }
    }
}
