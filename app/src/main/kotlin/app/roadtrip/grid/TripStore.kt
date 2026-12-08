package app.roadtrip.grid

import app.roadtrip.engine.StoredTrip
import app.roadtrip.engine.TrackEvent
import app.roadtrip.engine.TripCodec
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/** The current trip on disk: planned route (`trip.bin`) and the append-only event log (`events.log`). */
class TripStore(private val dir: File) {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "trip-store").also { it.isDaemon = true } }
    private val tripFile get() = File(dir, "trip.bin")
    private val eventsFile get() = File(dir, "events.log")
    private var eventsOut: FileOutputStream? = null

    /** Blocking. */
    fun saveTrip(t: StoredTrip) {
        dir.mkdirs()
        val tmp = File(dir, "trip.bin.tmp")
        tmp.writeBytes(TripCodec.encodeTrip(t))
        if (!tmp.renameTo(tripFile)) { tripFile.delete(); tmp.renameTo(tripFile) }
        closeEvents(); eventsFile.delete()
    }

    fun loadTrip(): StoredTrip? = tripFile.takeIf { it.isFile }?.let { TripCodec.decodeTrip(it.readBytes()) }

    fun loadEvents(): List<TrackEvent> =
        eventsFile.takeIf { it.isFile }?.useLines { TripCodec.decodeEvents(it) } ?: emptyList()

    /** Asynchronous, in order. */
    fun append(e: TrackEvent) {
        val line = TripCodec.encodeEvent(e) + "\n"
        io.execute {
            try {
                val out = eventsOut ?: FileOutputStream(eventsFile, true).also { eventsOut = it }
                out.write(line.toByteArray()); out.flush()
            } catch (_: Exception) { /* disk full etc.: tracking continues in memory */ }
        }
    }

    fun clear() = io.execute { closeEvents(); tripFile.delete(); eventsFile.delete() }

    private fun closeEvents() { try { eventsOut?.close() } catch (_: Exception) {}; eventsOut = null }
}
