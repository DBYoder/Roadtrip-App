package app.roadtrip.engine

/**
 * Event-log storage format: one text line per event, append-only, so a crash can only damage the last line,
 * which [decodeEvent] skips.
 */
object EventLog {
    fun encode(e: TrackEvent): String = when (e) {
        is TrackEvent.Start -> "S|${e.timeMs}"
        is TrackEvent.Pause -> "P|${e.timeMs}"
        is TrackEvent.Resume -> "R|${e.timeMs}"
        is TrackEvent.Finish -> "F|${e.timeMs}"
        is TrackEvent.Gps -> with(e.fix) { "G|$timeMs|$lat|$lon|${speedMps ?: ""}|${accuracyM ?: ""}" }
    }

    /** Null for a blank, unknown or truncated line. */
    fun decode(line: String): TrackEvent? = try {
        val p = line.trim().split('|')
        when (p[0]) {
            "S" -> TrackEvent.Start(p[1].toLong())
            "P" -> TrackEvent.Pause(p[1].toLong())
            "R" -> TrackEvent.Resume(p[1].toLong())
            "F" -> TrackEvent.Finish(p[1].toLong())
            "G" -> if (p.size == 6) TrackEvent.Gps(
                Fix(p[1].toLong(), p[2].toDouble(), p[3].toDouble(), p[4].toDoubleOrNull(), p[5].toDoubleOrNull()),
            ) else null
            else -> null
        }
    } catch (e: RuntimeException) { null }

    fun decodeAll(lines: Sequence<String>): List<TrackEvent> = lines.mapNotNull(::decode).toList()
}
