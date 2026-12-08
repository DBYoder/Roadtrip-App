package app.roadtrip.grid

import android.content.Context
import android.graphics.Typeface

/** NEON//GRID tokens (see the design system's colors_and_type.css). ARGB ints. */
object Neon {
    const val VOID = 0xFF050508.toInt()
    const val SURFACE = 0xFF0D0D14.toInt()
    const val CARD = 0xFF16161F.toInt()
    const val CYAN = 0xFF00F5FF.toInt()
    const val MAGENTA = 0xFFFF00AA.toInt()
    const val LIME = 0xFFAAFF00.toInt()
    const val YELLOW = 0xFFFFEE00.toInt()
    const val RED = 0xFFFF2052.toInt()
    const val FG_PRIMARY = 0xFFE8E8F0.toInt()
    const val FG_SECONDARY = 0xFF8888AA.toInt()

    /**
     * Deliberate deviation from the design system: `fg-muted` (#44445a) is ~2:1 on the void background, far too
     * dim to read at a glance while driving. Upcoming-state labels use this instead (~4.9:1).
     */
    const val FG_DIM = 0xFF7A7A9C.toInt()
    const val BORDER = 0xFF2A2A3A.toInt()
    const val BORDER_BRIGHT = 0xFF44446A.toInt()
}

/** Orbitron (display, variable weight), Rajdhani (UI), Share Tech Mono (labels). All OFL, bundled in assets/fonts. */
class NeonFonts(context: Context) {
    val display: Typeface
    val body: Typeface
    val mono: Typeface

    init {
        val assets = context.applicationContext.assets
        display = Typeface.createFromAsset(assets, "fonts/Orbitron.ttf")
        body = Typeface.createFromAsset(assets, "fonts/Rajdhani-SemiBold.ttf")
        mono = Typeface.createFromAsset(assets, "fonts/ShareTechMono-Regular.ttf")
    }
}
