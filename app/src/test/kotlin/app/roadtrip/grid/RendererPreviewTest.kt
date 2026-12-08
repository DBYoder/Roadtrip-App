package app.roadtrip.grid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import app.roadtrip.engine.TrackEvent
import app.roadtrip.engine.TripFactory
import app.roadtrip.engine.TripSnapshot
import app.roadtrip.engine.TripStatus
import app.roadtrip.engine.TripTracker
import app.roadtrip.engine.sim.DriveSimulator
import app.roadtrip.engine.sim.SampleRoutes
import app.roadtrip.engine.sim.SimConfig
import app.roadtrip.engine.sim.SimStop
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Not a pixel-diff test: it draws the real renderer onto real bitmaps (native Skia) at several screen shapes and
 * writes PNGs to build/previews, which CI publishes, so layout problems are visible before anything reaches a device.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class RendererPreviewTest {
    private val mile = 1609.344

    private data class Shape(val name: String, val w: Int, val h: Int)

    private val shapes = listOf(
        Shape("wide-2400x896", 2400, 896),      // ultra-wide head unit (Open Launcher's own screenshots)
        Shape("standard-1280x720", 1280, 720),  // 16:9 head unit / Android Auto
        Shape("narrow-640x720", 640, 720),     // roughly a third-of-screen panel
        Shape("phone-480x854", 480, 854),      // portrait phone
    )

    @Test fun renderPreviews() {
        val out = File(System.getProperty("previews.dir") ?: "build/previews").also { it.mkdirs() }
        val route = SampleRoutes.harrisonburgToKalona()
        val trip = TripFactory.create("t", SampleRoutes.ORIGIN, SampleRoutes.DESTINATION, route)
        val sim = DriveSimulator.generate(
            route,
            SimConfig(stops = listOf(SimStop(150 * mile, 8 * 60), SimStop(380 * mile, 35 * 60), SimStop(600 * mile, 6 * 60))),
        )

        // Snapshots at interesting moments of one simulated drive.
        val tracker = TripTracker(trip).also { it.start(sim.startMs) }
        val moments = linkedMapOf<String, TripSnapshot?>("idle" to null)
        var wantFraction = listOf(0.22 to "driving", 0.80 to "late")
        var stoppedSeen = false
        for (f in sim.fixes) {
            tracker.apply(TrackEvent.Gps(f))
            val s = tracker.snapshot(f.timeMs)
            if (wantFraction.isNotEmpty() && s.fraction >= wantFraction.first().first) {
                moments[wantFraction.first().second] = s; wantFraction = wantFraction.drop(1)
            }
            if (!stoppedSeen && s.currentlyStopped && s.currentStopMs > 10 * 60_000 && s.fraction > 0.4) {
                moments["stopped"] = s; stoppedSeen = true
            }
            if (s.status == TripStatus.ARRIVED) { moments["arrived"] = s; break }
        }

        val renderer = NeonRenderer(NeonFonts(RuntimeEnvironment.getApplication()))
        var written = 0
        for (shape in shapes) for ((label, snap) in moments) {
            val bmp = Bitmap.createBitmap(shape.w, shape.h, Bitmap.Config.ARGB_8888)
            renderer.draw(Canvas(bmp), shape.w, shape.h, Rect(), trip, snap)
            val file = File(out, "${shape.name}_$label.png")
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("empty preview ${file.name}", file.length() > 5_000)
            written++
        }
        assertTrue(written == shapes.size * moments.size)
    }
}
