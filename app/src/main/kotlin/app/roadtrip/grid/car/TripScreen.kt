package app.roadtrip.grid.car

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.TravelEstimate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.roadtrip.engine.Fmt
import app.roadtrip.grid.NeonFonts
import app.roadtrip.grid.NeonRenderer
import app.roadtrip.grid.TripRepository
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The car screen: a NavigationTemplate (host-drawn action strip + native ETA chip) over a Surface we draw ourselves.
 * The Surface carries the whole Neon Grid HUD.
 */
class TripScreen(carContext: CarContext) : Screen(carContext) {
    private val handler = Handler(Looper.getMainLooper())
    private val renderer = NeonRenderer(NeonFonts(carContext))

    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private val visible = Rect()
    private var lastTemplateRefreshMs = 0L
    private var frames = 0L

    private val frame = object : Runnable {
        override fun run() {
            drawFrame()
            if (surface != null) handler.postDelayed(this, FRAME_MS)
        }
    }

    private val surfaceCallback = object : SurfaceCallback {
        override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
            Log.i(TAG, "surface available ${surfaceContainer.width}x${surfaceContainer.height} dpi=${surfaceContainer.dpi}")
            surface = surfaceContainer.surface
            width = surfaceContainer.width
            height = surfaceContainer.height
            handler.removeCallbacks(frame)
            handler.post(frame)
        }

        override fun onVisibleAreaChanged(visibleArea: Rect) {
            Log.i(TAG, "visible area $visibleArea")
            visible.set(visibleArea)
        }

        override fun onStableAreaChanged(stableArea: Rect) {
            Log.i(TAG, "stable area $stableArea")
        }

        override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
            Log.i(TAG, "surface destroyed")
            handler.removeCallbacks(frame)
            surface = null
        }
    }

    private val repoListener = Runnable { }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                carContext.getCarService(AppManager::class.java).setSurfaceCallback(surfaceCallback)
                TripRepository.addListener(repoListener)
            }

            override fun onDestroy(owner: LifecycleOwner) {
                TripRepository.removeListener(repoListener)
                handler.removeCallbacks(frame)
                carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
            }
        })
    }

    private fun drawFrame() {
        val sfc = surface ?: return
        if (!sfc.isValid) return
        val canvas = try { sfc.lockCanvas(null) } catch (e: Exception) { Log.w(TAG, "lockCanvas failed", e); null } ?: return
        try {
            renderer.draw(canvas, width, height, visible, TripRepository.trip, TripRepository.snapshot)
        } finally {
            try { sfc.unlockCanvasAndPost(canvas) } catch (e: Exception) { Log.w(TAG, "unlockCanvasAndPost failed", e) }
        }
        if (++frames % 100 == 1L) Log.i(TAG, "frames drawn: $frames")

        // Keep the host-drawn ETA chip fresh without hammering the template pipeline.
        val now = System.currentTimeMillis()
        if (TripRepository.running && now - lastTemplateRefreshMs > TEMPLATE_REFRESH_MS) {
            lastTemplateRefreshMs = now
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val running = TripRepository.running
        val strip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(if (running) "STOP SIM" else "START SIM")
                    .setOnClickListener {
                        TripRepository.toggleSim()
                        invalidate()
                    }
                    .build(),
            )
            .build()

        val builder = NavigationTemplate.Builder().setActionStrip(strip)

        val s = TripRepository.snapshot
        val eta = s?.etaMs
        if (s != null && eta != null) {
            val zone = ZoneId.systemDefault()
            builder.setDestinationTravelEstimate(
                TravelEstimate.Builder(
                    Distance.create(Fmt.miles(s.remainingM), Distance.UNIT_MILES_P1),
                    DateTimeWithZone.create(ZonedDateTime.ofInstant(Instant.ofEpochMilli(eta), zone)),
                )
                    .setRemainingTime(Duration.ofMillis(s.remainingDriveMs))
                    .build(),
            )
        }
        return builder.build()
    }

    private companion object {
        const val TAG = "RoadtripGrid"
        const val FRAME_MS = 100L
        const val TEMPLATE_REFRESH_MS = 10_000L
    }
}
