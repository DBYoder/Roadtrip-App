package app.roadtrip.grid

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/** Downloads BRouter `.rd5` tiles with resume. Blocking: call from a background thread. */
class TileDownloader(private val dir: File, private val baseUrl: String = MapData.SEGMENTS_URL) {

    class Progress(val index: Int, val count: Int, val name: String, val doneBytes: Long, val totalBytes: Long)

    /** Returns the tiles that could not be fetched, with a reason. */
    fun download(names: List<String>, cancelled: () -> Boolean, onProgress: (Progress) -> Unit): Map<String, String> {
        val failed = LinkedHashMap<String, String>()
        if (!dir.isDirectory && !dir.mkdirs()) {
            return names.associateWith { "cannot create ${dir.path} (needs all files access?)" }
        }
        if (!dir.canWrite()) return names.associateWith { "${dir.path} is not writable" }
        names.forEachIndexed { i, name ->
            if (cancelled()) { failed[name] = "cancelled"; return@forEachIndexed }
            if (File(dir, name).isFile) return@forEachIndexed
            try { fetch(name, i, names.size, cancelled, onProgress) } catch (e: IOException) { failed[name] = e.message ?: "download failed" }
        }
        return failed
    }

    private fun fetch(name: String, index: Int, count: Int, cancelled: () -> Boolean, onProgress: (Progress) -> Unit) {
        val part = File(dir, "$name.part")
        val have = if (part.isFile) part.length() else 0L
        val conn = URL("$baseUrl/$name").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            if (code == 404) throw IOException("no data for $name on server (open ocean?)")
            if (code == 416) { // already complete
                part.renameTo(File(dir, name)); return
            }
            if (code != 200 && code != 206) throw IOException("server answered $code for $name")
            val resumed = code == 206
            val start = if (resumed) have else 0L
            val total = start + conn.contentLengthLong.coerceAtLeast(0L)
            RandomAccessFile(part, "rw").use { out ->
                if (resumed) out.seek(start) else out.setLength(0)
                var done = start
                var lastReport = 0L
                val buf = ByteArray(64 * 1024)
                conn.inputStream.use { input ->
                    while (true) {
                        if (cancelled()) throw IOException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 500) { lastReport = now; onProgress(Progress(index, count, name, done, total)) }
                    }
                }
                if (total > 0 && done != total) throw IOException("incomplete download of $name ($done of $total bytes)")
            }
            if (!part.renameTo(File(dir, name))) throw IOException("cannot move $name into place")
            onProgress(Progress(index, count, name, 1, 1))
        } finally {
            conn.disconnect()
        }
    }
}
