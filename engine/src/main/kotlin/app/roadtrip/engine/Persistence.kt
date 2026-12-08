package app.roadtrip.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** A planned trip as stored on disk: names plus the route geometry and planned times. */
class StoredTrip(val id: String, val originName: String, val destinationName: String, val data: RouteData) {
    fun toTrip(lookup: StateLookup = PolygonStateLookup.bundled()): Trip =
        TripFactory.fromRouteData(id, originName, destinationName, data, lookup)
}

/**
 * Compact storage for a trip (binary, lossless) and its event log (one text line per event, append-only,
 * so a crash can only damage the last line, which [decodeEvent] skips).
 */
object TripCodec {
    private const val MAGIC = 0x52544731 // "RTG1"

    fun encodeTrip(t: StoredTrip): ByteArray {
        val bos = ByteArrayOutputStream(t.data.points.size * 24 + 256)
        DataOutputStream(bos).use { o ->
            o.writeInt(MAGIC)
            o.writeUTF(t.id); o.writeUTF(t.originName); o.writeUTF(t.destinationName)
            o.writeDouble(t.data.distanceM); o.writeDouble(t.data.durationS)
            val n = t.data.points.size
            o.writeInt(n)
            val times = t.data.cumTimeS
            o.writeBoolean(times != null)
            for (i in 0 until n) {
                o.writeDouble(t.data.points[i].lat); o.writeDouble(t.data.points[i].lon)
                if (times != null) o.writeDouble(times[i])
            }
        }
        return bos.toByteArray()
    }

    fun decodeTrip(bytes: ByteArray): StoredTrip? = try {
        DataInputStream(ByteArrayInputStream(bytes)).use { i ->
            if (i.readInt() != MAGIC) return null
            val id = i.readUTF(); val origin = i.readUTF(); val dest = i.readUTF()
            val dist = i.readDouble(); val dur = i.readDouble()
            val n = i.readInt()
            val hasTimes = i.readBoolean()
            if (n < 2 || n > 5_000_000) return null
            val pts = ArrayList<LatLng>(n)
            val times = if (hasTimes) DoubleArray(n) else null
            for (k in 0 until n) {
                pts += LatLng(i.readDouble(), i.readDouble())
                if (times != null) times[k] = i.readDouble()
            }
            StoredTrip(id, origin, dest, RouteData(pts, dist, dur, times))
        }
    } catch (e: java.io.IOException) { null }

    fun encodeEvent(e: TrackEvent): String = when (e) {
        is TrackEvent.Start -> "S|${e.timeMs}"
        is TrackEvent.Pause -> "P|${e.timeMs}"
        is TrackEvent.Resume -> "R|${e.timeMs}"
        is TrackEvent.Gps -> with(e.fix) { "G|$timeMs|$lat|$lon|${speedMps ?: ""}|${accuracyM ?: ""}" }
    }

    /** Null for a blank, unknown or truncated line. */
    fun decodeEvent(line: String): TrackEvent? = try {
        val p = line.trim().split('|')
        when (p[0]) {
            "S" -> TrackEvent.Start(p[1].toLong())
            "P" -> TrackEvent.Pause(p[1].toLong())
            "R" -> TrackEvent.Resume(p[1].toLong())
            "G" -> if (p.size == 6) TrackEvent.Gps(
                Fix(p[1].toLong(), p[2].toDouble(), p[3].toDouble(), p[4].toDoubleOrNull(), p[5].toDoubleOrNull()),
            ) else null
            else -> null
        }
    } catch (e: RuntimeException) { null }

    fun decodeEvents(lines: Sequence<String>): List<TrackEvent> = lines.mapNotNull(::decodeEvent).toList()
}
