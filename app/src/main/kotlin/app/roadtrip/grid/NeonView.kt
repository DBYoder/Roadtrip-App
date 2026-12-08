package app.roadtrip.grid

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View

/** Phone-side preview of exactly what the car Surface draws. */
class NeonView(context: Context) : View(context) {
    private val renderer = NeonRenderer(NeonFonts(context))
    private val empty = Rect()
    private val refresh = Runnable { invalidate() }

    init {
        // setShadowLayer glow on shapes needs the software pipeline.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        TripRepository.addListener(refresh)
    }

    override fun onDetachedFromWindow() {
        TripRepository.removeListener(refresh)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        renderer.draw(canvas, width, height, empty, TripRepository.trip, TripRepository.snapshot)
    }
}
