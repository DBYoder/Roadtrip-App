package app.roadtrip.offline

import app.roadtrip.engine.LatLng
import app.roadtrip.engine.Place
import app.roadtrip.engine.UsStates

/**
 * Offline place lookup over a bundled list of US cities and towns. Accepts "Harrisonburg, VA",
 * "harrisonburg virginia", a bare name, a prefix ("kalo"), or plain coordinates ("38.45, -78.87").
 */
class PlaceIndex(private val entries: List<Entry>) {
    class Entry(val name: String, val state: String, val location: LatLng) {
        internal val key = norm(name)
        val label get() = "$name, $state"
    }

    /** Best matches first. A state after a comma (or as the trailing words) narrows the search. */
    fun search(query: String, limit: Int = 8): List<Place> {
        parseCoordinates(query)?.let { return listOf(Place("%.4f, %.4f".format(it.lat, it.lon), it)) }
        val (namePart, state) = split(query)
        val q = norm(namePart)
        if (q.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Int, Entry>>()
        for (e in entries) {
            if (state != null && e.state != state) continue
            val score = when {
                e.key == q -> 0
                e.key.startsWith(q) -> 1
                e.key.split(' ').any { it.startsWith(q) } -> 2
                else -> continue
            }
            scored += score to e
        }
        // Stable sort: ties keep file order (state, name), so results are deterministic.
        return scored.sortedBy { it.first }.take(limit).map { Place(it.second.label, it.second.location) }
    }

    private fun split(query: String): Pair<String, String?> {
        val parts = query.split(',', limit = 2)
        if (parts.size == 2) {
            val st = stateOf(parts[1])
            if (st != null) return parts[0] to st
        }
        // "harrisonburg virginia" / "harrisonburg va": trailing state words with no comma.
        val words = query.trim().split(Regex("\\s+"))
        for (n in minOf(3, words.size - 1) downTo 1) { // longest state name first ("west virginia" before "virginia")
            val st = stateOf(words.takeLast(n).joinToString(" "))
            if (st != null && (n > 1 || words.last().length == 2 || stateOf(words.last()) != null)) {
                return words.dropLast(n).joinToString(" ") to st
            }
        }
        return query to null
    }

    private fun stateOf(s: String): String? {
        val t = s.trim()
        if (t.length == 2 && UsStates.names.containsKey(t.uppercase())) return t.uppercase()
        return UsStates.names.entries.firstOrNull { it.value.equals(t, ignoreCase = true) }?.key
    }

    companion object {
        private fun norm(s: String) =
            s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

        fun parseCoordinates(q: String): LatLng? {
            val m = Regex("^\\s*(-?\\d{1,2}(?:\\.\\d+)?)\\s*[, ]\\s*(-?\\d{1,3}(?:\\.\\d+)?)\\s*$").find(q) ?: return null
            val lat = m.groupValues[1].toDouble(); val lon = m.groupValues[2].toDouble()
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) LatLng(lat, lon) else null
        }

        fun parse(tsv: String): PlaceIndex = PlaceIndex(
            tsv.lineSequence().filter { it.isNotBlank() }.map {
                val c = it.split('\t')
                Entry(c[0], c[1], LatLng(c[2].toDouble(), c[3].toDouble()))
            }.toList(),
        )

        /** The bundled US list. */
        fun bundled(): PlaceIndex {
            val text = PlaceIndex::class.java.getResourceAsStream("/places/us-places.tsv")!!
                .bufferedReader().use { it.readText() }
            return parse(text)
        }
    }
}
