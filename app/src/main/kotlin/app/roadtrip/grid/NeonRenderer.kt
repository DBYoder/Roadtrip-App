package app.roadtrip.grid

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import app.roadtrip.engine.Fmt
import app.roadtrip.engine.StateStatus
import app.roadtrip.engine.Trip
import app.roadtrip.engine.TripSnapshot
import app.roadtrip.engine.TripStatus
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the whole trip HUD with plain Canvas calls, so the *same* code renders on the phone preview [NeonView]
 * and on the Android Auto navigation Surface. Everything is sized from the visible area, so it adapts to any screen.
 *
 * Software canvas only (glow uses setShadowLayer, which hardware canvases don't support for shapes).
 */
class NeonRenderer(private val fonts: NeonFonts) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    /** How the six stat tiles are arranged, chosen from the drawing area's aspect ratio. */
    enum class Layout(val cols: Int, val rows: Int) {
        WIDE(6, 1),      // ultra-wide head unit strips
        STANDARD(3, 2),  // phone preview, 16:9 head units, Android Auto
        NARROW(2, 3);    // tall/narrow panels

        companion object {
            fun forAspect(aspect: Float) = when {
                aspect >= 2.2f -> WIDE
                aspect >= 1.25f -> STANDARD
                else -> NARROW
            }
        }
    }

    /** @param visible area not covered by the host's UI overlays (Android Auto reports this); empty = whole canvas. */
    fun draw(c: Canvas, width: Int, height: Int, visible: Rect, trip: Trip?, s: TripSnapshot?) {
        c.drawColor(Neon.VOID)
        drawGrid(c, width, height)

        val vis = if (visible.isEmpty) Rect(0, 0, width, height) else visible
        val m = vis.height() * 0.03f
        val area = RectF(vis.left + m * 1.5f, vis.top + m, vis.right - m * 1.5f, vis.bottom - m)
        val layout = Layout.forAspect(area.width() / area.height())
        // Narrow panels (e.g. a third of a head unit) are sized by their width so text doesn't outgrow the box.
        val u = if (layout == Layout.NARROW) min(area.height() / 100f, area.width() / 80f) else area.height() / 100f

        if (trip == null) {
            text(c, "LOADING TRIP...", area.centerX(), area.centerY(), 7 * u, fonts.mono, Neon.CYAN, Paint.Align.CENTER, glow = 3 * u)
            scanlines(c, width, height)
            return
        }

        drawHeader(c, area, u, trip, s)
        drawBar(c, area, u, trip, s)
        drawTiles(c, area, u, trip, s, layout)
        scanlines(c, width, height)
    }

    // ------------------------------------------------------------------ header

    private fun drawHeader(c: Canvas, a: RectF, u: Float, trip: Trip, s: TripSnapshot?) {
        val base = a.top + 6.5f * u
        val third = a.width() / 3f
        val origin = trip.originName.uppercase(Locale.US)
        val dest = trip.destinationName.uppercase(Locale.US)
        // One shared size so a long place name doesn't make the pair look mismatched.
        val size = min(fitSize(origin, 4.6f * u, third * 0.95f), fitSize(dest, 4.6f * u, third * 0.95f))
        text(c, origin, a.left, base, size, fonts.mono, Neon.FG_PRIMARY, Paint.Align.LEFT)
        text(c, dest, a.right, base, size, fonts.mono, Neon.FG_PRIMARY, Paint.Align.RIGHT)
        val (banner, color) = when {
            s == null -> "STANDBY" to Neon.FG_SECONDARY
            s.status == TripStatus.ARRIVED -> "ARRIVED" to Neon.LIME
            s.status == TripStatus.PAUSED -> "PAUSED" to Neon.YELLOW
            s.offRoute -> "OFF ROUTE" to Neon.RED
            s.gpsStale -> "GPS LOST" to Neon.YELLOW
            else -> "ROADTRIP//GRID" to Neon.CYAN
        }
        text(c, banner, a.centerX(), base, 4.6f * u, fonts.mono, color, Paint.Align.CENTER, glow = 1.8f * u, maxWidth = third * 0.95f)
    }

    // ------------------------------------------------------------------ progress bar

    private fun drawBar(c: Canvas, a: RectF, u: Float, trip: Trip, s: TripSnapshot?) {
        val bar = RectF(a.left, a.top + 11f * u, a.left + a.width() * 0.79f, a.top + 25f * u)
        val bw = bar.width()
        val fraction = (s?.fraction ?: 0.0).toFloat()

        // track
        p.style = Paint.Style.FILL; p.color = Neon.CARD; p.clearShadowLayer()
        c.drawRect(bar, p)

        // progress fill with glow
        if (fraction > 0f) {
            p.color = Neon.CYAN
            p.setShadowLayer(2.4f * u, 0f, 0f, Neon.CYAN)
            r.set(bar.left, bar.top + 0.5f * u, bar.left + bw * fraction, bar.bottom - 0.5f * u)
            c.drawRect(r, p)
            p.clearShadowLayer()
        }

        // state separators + labels
        val total = trip.totalM.toFloat()
        for ((i, seg) in trip.states.withIndex()) {
            val x0 = bar.left + (seg.startM.toFloat() / total) * bw
            val x1 = bar.left + (seg.endM.toFloat() / total) * bw
            if (i > 0) {
                p.color = Neon.VOID; p.style = Paint.Style.FILL
                c.drawRect(x0 - 0.5f * u, bar.top, x0 + 0.5f * u, bar.bottom, p)
            }
            val status = s?.states?.getOrNull(i)?.status ?: StateStatus.UPCOMING
            val (col, glow) = when (status) {
                StateStatus.CURRENT -> Neon.MAGENTA to 1.6f * u
                StateStatus.DONE -> Neon.CYAN to 0f
                StateStatus.UPCOMING -> Neon.FG_DIM to 0f
            }
            if (status == StateStatus.CURRENT) {
                p.style = Paint.Style.STROKE; p.strokeWidth = 0.9f * u; p.color = Neon.MAGENTA
                p.setShadowLayer(1.6f * u, 0f, 0f, Neon.MAGENTA)
                r.set(x0 + 0.8f * u, bar.top - 0.9f * u, x1 - 0.8f * u, bar.bottom + 0.9f * u)
                c.drawRect(r, p)
                p.clearShadowLayer(); p.style = Paint.Style.FILL
            }
            text(c, seg.code, (x0 + x1) / 2f, bar.bottom + 7.2f * u, 4.2f * u, fonts.mono, col, Paint.Align.CENTER, glow = glow, maxWidth = (x1 - x0) - 0.8f * u)
        }

        // position tick
        if (fraction in 0.001f..0.999f) {
            val x = bar.left + bw * fraction
            p.style = Paint.Style.FILL; p.color = Neon.FG_PRIMARY
            p.setShadowLayer(1.8f * u, 0f, 0f, Neon.CYAN)
            c.drawRect(x - 0.45f * u, bar.top - 1.6f * u, x + 0.45f * u, bar.bottom + 1.6f * u, p)
            p.clearShadowLayer()
        }

        // frame + corner brackets
        p.style = Paint.Style.STROKE; p.strokeWidth = max(1f, 0.35f * u); p.color = Neon.BORDER_BRIGHT
        c.drawRect(bar, p)
        brackets(c, bar, u, Neon.CYAN)

        // percent
        val pctLeft = bar.right + 2.5f * u
        text(
            c, Fmt.percent(s?.fraction ?: 0.0), pctLeft, bar.centerY() + 4.6f * u, 11f * u, fonts.display, Neon.CYAN, Paint.Align.LEFT,
            glow = 2.2f * u, maxWidth = a.right - pctLeft, bold = true,
        )
    }

    // ------------------------------------------------------------------ stat tiles

    private fun drawTiles(c: Canvas, a: RectF, u: Float, trip: Trip, s: TripSnapshot?, layout: Layout) {
        val top = a.top + 38.5f * u
        val gap = 2.2f * u
        val rows = layout.rows
        val cols = layout.cols
        val tw = (a.width() - gap * (cols - 1)) / cols
        val th = (a.bottom - top - gap * (rows - 1)) / rows

        val cur = s?.states?.firstOrNull { it.status == StateStatus.CURRENT } ?: s?.states?.firstOrNull { it.status == StateStatus.UPCOMING }
        val ahead = s?.aheadOfPlanWithStopsMs ?: 0L
        val tiles = mutableListOf(
            Tile("SPEED", s?.let { Fmt.speed(it.speedMps) } ?: "--", "MPH", s?.let { "MAX ${Fmt.speed(it.maxSpeedMps)}" } ?: "", Neon.CYAN, true),
            Tile("MOVING AVG", s?.let { Fmt.speed(it.avgSpeedMovingMps) } ?: "--", "MPH", s?.let { "OVERALL ${Fmt.speed(it.avgSpeedOverallMps)}" } ?: "", Neon.FG_PRIMARY, false),
            Tile(
                if (s?.currentlyStopped == true) "STOPPED NOW" else "TIME STOPPED",
                s?.let { Fmt.duration(it.stoppedMs) } ?: "--", "",
                s?.let { if (it.currentlyStopped) "THIS STOP ${Fmt.duration(it.currentStopMs)}" else "${it.stopCount} STOP${if (it.stopCount == 1) "" else "S"}" } ?: "",
                if (s?.currentlyStopped == true) Neon.YELLOW else Neon.FG_PRIMARY, s?.currentlyStopped == true,
            ),
            Tile(
                "ETA",
                when {
                    s == null -> "--"
                    s.status == TripStatus.ARRIVED -> "DONE"
                    s.etaMs != null -> Fmt.timeOfDay(s.etaMs!!)
                    else -> "--"
                }, "",
                if (s?.etaMs != null) "VS PLAN ${Fmt.signedDuration(ahead)}" else "",
                if (s?.etaMs == null) Neon.FG_PRIMARY else if (ahead >= 0) Neon.LIME else Neon.RED, false,
            ),
            Tile("REMAINING", s?.let { String.format(Locale.US, "%,.0f", Fmt.miles(it.remainingM)) } ?: "--", "MI", s?.let { "OF ${Fmt.distance(it.totalM).uppercase(Locale.US)}" } ?: "", Neon.FG_PRIMARY, false),
            Tile(
                if (cur != null) "${cur.code} TIME LEFT" else "STATE LEFT",
                cur?.let { Fmt.duration(it.remainingMs) } ?: "--", "",
                cur?.let { "${Fmt.distance(it.remainingM).uppercase(Locale.US)} IN ${it.name.uppercase(Locale.US)}" } ?: "",
                Neon.MAGENTA, true,
            ),
        )
        if (s?.status == TripStatus.ARRIVED) {
            tiles[5] = Tile("TRIP TIME", Fmt.duration(s.elapsedMs), "", "${Fmt.distance(s.distanceDrivenM).uppercase(Locale.US)} DRIVEN", Neon.LIME, true)
        }
        for ((i, t) in tiles.withIndex()) {
            val col = i % cols
            val row = i / cols
            val x = a.left + col * (tw + gap)
            val y = top + row * (th + gap)
            tile(c, RectF(x, y, x + tw, y + th), u, t)
        }
    }

    private class Tile(val label: String, val value: String, val unit: String, val sub: String, val color: Int, val glow: Boolean)

    private fun tile(c: Canvas, box: RectF, u: Float, t: Tile) {
        p.style = Paint.Style.FILL; p.color = Neon.CARD; p.clearShadowLayer()
        c.drawRect(box, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = max(1f, 0.3f * u); p.color = Neon.BORDER
        c.drawRect(box, p)
        brackets(c, box, u, if (t.glow) t.color else Neon.CYAN)

        // Everything inside a tile scales with the tile itself (not the screen), so short or narrow tiles never overlap.
        // A tile's content is designed in a 40 x 29 "tile unit" box; extra height is split above and below.
        val tu = min(box.height() / 29f, box.width() / 40f)
        val top = box.top + max(0f, (box.height() - 29f * tu) / 2f)
        val pad = 2.4f * tu
        val inner = box.width() - pad * 2
        text(c, t.label, box.left + pad, top + pad + 3.4f * tu, 3.5f * tu, fonts.mono, Neon.FG_SECONDARY, Paint.Align.LEFT, maxWidth = inner, tracking = 0.12f)

        // value (+ small unit on the same baseline)
        val valueSize = 12.5f * tu
        val baseline = top + 29f * tu * 0.66f
        val unitSize = 4f * tu
        p.typeface = fonts.mono; p.fontVariationSettings = null; p.textSize = unitSize
        val unitW = if (t.unit.isEmpty()) 0f else p.measureText(t.unit) + 1.6f * tu
        val used = text(
            c, t.value, box.left + pad, baseline, valueSize, fonts.display, t.color, Paint.Align.LEFT,
            glow = if (t.glow) 1.8f * tu else 0f, maxWidth = inner - unitW, bold = true,
        )
        if (t.unit.isNotEmpty()) text(c, t.unit, box.left + pad + used + 1.6f * tu, baseline, unitSize, fonts.mono, Neon.FG_SECONDARY, Paint.Align.LEFT)

        if (t.sub.isNotEmpty()) text(c, t.sub, box.left + pad, top + 29f * tu - pad - 0.6f * tu, 3.7f * tu, fonts.mono, Neon.FG_SECONDARY, Paint.Align.LEFT, maxWidth = inner, tracking = 0.06f)
    }

    // ------------------------------------------------------------------ primitives

    /** Largest size <= [size] at which [str] (mono face) fits in [maxWidth]. */
    private fun fitSize(str: String, size: Float, maxWidth: Float): Float {
        p.typeface = fonts.mono; p.fontVariationSettings = null; p.letterSpacing = 0f; p.textSize = size
        val w = p.measureText(str)
        return if (w > maxWidth && w > 0f) size * maxWidth / w else size
    }

    /** Draws text; returns the width actually used. [maxWidth] > 0 shrinks the text to fit. */
    private fun text(
        c: Canvas, str: String, x: Float, baseline: Float, size: Float, face: android.graphics.Typeface, color: Int,
        align: Paint.Align, glow: Float = 0f, maxWidth: Float = 0f, bold: Boolean = false, tracking: Float = 0f,
    ): Float {
        p.style = Paint.Style.FILL
        p.typeface = face
        p.fontVariationSettings = if (bold && face === fonts.display) "'wght' 700" else null
        p.letterSpacing = tracking
        p.textSize = size
        if (maxWidth > 0f) {
            val w = p.measureText(str)
            if (w > maxWidth && w > 0f) p.textSize = size * maxWidth / w
        }
        p.textAlign = align
        p.color = color
        if (glow > 0f) p.setShadowLayer(glow, 0f, 0f, color) else p.clearShadowLayer()
        c.drawText(str, x, baseline, p)
        val used = p.measureText(str)
        p.clearShadowLayer(); p.letterSpacing = 0f; p.textAlign = Paint.Align.LEFT; p.fontVariationSettings = null
        return used
    }

    /** The design system's signature corner brackets (top-left, bottom-right). */
    private fun brackets(c: Canvas, b: RectF, u: Float, color: Int) {
        val len = 2.6f * u
        p.style = Paint.Style.STROKE; p.strokeWidth = max(1.5f, 0.55f * u); p.color = color
        p.setShadowLayer(1.2f * u, 0f, 0f, color)
        c.drawLine(b.left, b.top, b.left + len, b.top, p); c.drawLine(b.left, b.top, b.left, b.top + len, p)
        c.drawLine(b.right, b.bottom, b.right - len, b.bottom, p); c.drawLine(b.right, b.bottom, b.right, b.bottom - len, p)
        p.clearShadowLayer(); p.style = Paint.Style.FILL
    }

    private fun drawGrid(c: Canvas, w: Int, h: Int) {
        val step = max(24f, h / 10f)
        p.style = Paint.Style.FILL; p.clearShadowLayer(); p.color = 0x0AFFFFFF
        var x = 0f
        while (x < w) { c.drawRect(x, 0f, x + 1f, h.toFloat(), p); x += step }
        var y = 0f
        while (y < h) { c.drawRect(0f, y, w.toFloat(), y + 1f, p); y += step }
    }

    private fun scanlines(c: Canvas, w: Int, h: Int) {
        p.style = Paint.Style.FILL; p.clearShadowLayer(); p.color = 0x14000000
        var y = 0
        while (y < h) { c.drawRect(0f, y.toFloat(), w.toFloat(), (y + 2).toFloat(), p); y += 4 }
    }
}
