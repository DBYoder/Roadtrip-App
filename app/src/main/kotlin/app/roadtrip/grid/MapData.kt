package app.roadtrip.grid

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File

/**
 * Where the offline routing tiles (`.rd5`, from brouter.de) live on the device.
 *
 * Several places are checked and the one holding the most tiles wins, so a full map can simply be copied to the
 * head unit however is easiest:
 *  - `<shared storage>/RoadtripGrid/segments` (needs "all files access" on Android 11+)
 *  - `/storage/<usb or sd card>/RoadtripGrid/segments` (same permission)
 *  - the app's own folder `Android/data/app.roadtrip.grid/files/segments` (always works; some file managers can't reach it)
 * All tiles must be in ONE of these folders.
 */
object MapData {
    const val SEGMENTS_URL = "https://brouter.de/brouter/segments4"
    private const val SUB = "RoadtripGrid/segments"

    fun profileDir(ctx: Context) = File(ctx.filesDir, "brouter")

    fun candidateDirs(ctx: Context): List<File> {
        val out = ArrayList<File>()
        ctx.getExternalFilesDir(null)?.let { out += File(it, "segments") }
        @Suppress("DEPRECATION")
        out += File(Environment.getExternalStorageDirectory(), SUB)
        File("/storage").listFiles()?.forEach { v ->
            if (v.name != "emulated" && v.name != "self" && v.isDirectory) out += File(v, SUB)
        }
        out += File(ctx.filesDir, "segments")
        return out
    }

    fun tiles(dir: File): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".rd5") }?.sortedBy { it.name } ?: emptyList()

    /** The folder to route from: the candidate with the most tiles, else the app's own folder. */
    fun segmentDir(ctx: Context): File {
        val c = candidateDirs(ctx)
        return c.maxByOrNull { tiles(it).size }?.takeIf { tiles(it).isNotEmpty() } ?: c.first()
    }

    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

    fun describe(ctx: Context): String {
        val dir = segmentDir(ctx)
        val t = tiles(dir)
        val mb = t.sumOf { it.length() } / 1_000_000
        val where = if (t.isEmpty()) "no tiles yet" else "${t.size} tiles, ${if (mb >= 1000) "%.1f GB".format(mb / 1000.0) else "$mb MB"}"
        return "$where\n${dir.path}"
    }
}
