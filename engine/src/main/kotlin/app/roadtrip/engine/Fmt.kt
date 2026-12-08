package app.roadtrip.engine

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Display formatting shared by the phone and car UIs. Miles / mph (the only unit system for now). */
object Fmt {
    const val MPS_TO_MPH = 2.2369362921
    const val M_PER_MILE = 1609.344

    fun mph(mps: Double): Double = mps * MPS_TO_MPH
    fun miles(m: Double): Double = m / M_PER_MILE

    /** "63" */
    fun speed(mps: Double): String = Math.round(mph(mps)).toString()

    /** "412.3 mi" under 1000 mi, "1,024 mi" above; under 0.1 mi shows feet-ish "0.0 mi" */
    fun distance(m: Double): String {
        val mi = miles(m)
        return if (mi >= 100) String.format(Locale.US, "%,.0f mi", mi) else String.format(Locale.US, "%.1f mi", mi)
    }

    /** "2h 05m", "45m", "<1m" */
    fun duration(ms: Long): String {
        val totalMin = abs(ms) / 60_000
        val h = totalMin / 60
        val m = totalMin % 60
        val body = when {
            h > 0 -> String.format(Locale.US, "%dh %02dm", h, m)
            totalMin > 0 -> "${m}m"
            else -> "<1m"
        }
        return if (ms < 0 && totalMin > 0) "-$body" else body
    }

    /** "+12m" ahead / "-1h 05m" behind. */
    fun signedDuration(ms: Long): String = if (ms >= 0) "+${duration(ms)}" else duration(ms)

    /** "03:12:09" */
    fun clock(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60)
    }

    /** "9:41 pm" in [zone]. */
    fun timeOfDay(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("h:mm a", Locale.US).withZone(zone).format(Instant.ofEpochMilli(epochMs)).lowercase(Locale.US)

    fun percent(fraction: Double): String = "${(fraction * 100).toInt().coerceIn(0, 100)}%"
}
