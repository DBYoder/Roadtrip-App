package app.roadtrip.grid

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.content.Intent
import android.widget.TextView

/**
 * SPIKE phone screen: starts the simulated drive, shows the same HUD the car draws, and says how to test on Android Auto.
 * Built from plain views on purpose, so the spike has no UI-toolkit dependency to go wrong.
 */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var buttons: List<Button>
    private val onChange = Runnable { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fonts = NeonFonts(this)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(24), px(16), px(16))
            setBackgroundColor(Neon.VOID)
            // Android 15+ draws edge-to-edge: keep content clear of the status/navigation bars and display cutouts.
            @Suppress("DEPRECATION")
            setOnApplyWindowInsetsListener { v, insets ->
                v.setPadding(
                    px(16) + insets.systemWindowInsetLeft,
                    px(24) + insets.systemWindowInsetTop,
                    px(16) + insets.systemWindowInsetRight,
                    px(16) + insets.systemWindowInsetBottom,
                )
                insets
            }
        }

        root.addView(TextView(this).apply {
            text = "ROADTRIP//GRID"
            typeface = fonts.display
            setTextColor(Neon.CYAN)
            setShadowLayer(12f, 0f, 0f, Neon.CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        })
        root.addView(TextView(this).apply {
            text = "// android auto spike — simulated drive"
            typeface = fonts.mono
            setTextColor(Neon.FG_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, px(2), 0, px(12))
        })

        // Same renderer as the car Surface, sized 16:9 like a head unit.
        val dm = resources.displayMetrics
        val previewWidth = minOf(dm.widthPixels - px(32), (dm.heightPixels * 0.6f * 16 / 9).toInt())
        root.addView(NeonView(this), LinearLayout.LayoutParams(previewWidth, previewWidth * 9 / 16))

        status = TextView(this).apply {
            typeface = fonts.mono
            setTextColor(Neon.FG_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, px(12), 0, px(8))
        }
        root.addView(status)

        fun neonButton(label: String, color: Int, onClick: () -> Unit) = Button(this).apply {
            text = label
            typeface = fonts.mono
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isAllCaps = true
            background = GradientDrawable().apply { setColor(Neon.CARD); setStroke(px(1), color); cornerRadius = 0f }
            setOnClickListener { onClick() }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons = listOf(
            neonButton("sim 120x", Neon.CYAN) { TripRepository.startSim(120) },
            neonButton("sim 600x", Neon.MAGENTA) { TripRepository.startSim(600) },
            neonButton("stop", Neon.RED) { TripRepository.stopSim() },
        )
        val hudButton = neonButton("full screen hud", Neon.LIME) { startActivity(Intent(this, HudActivity::class.java)) }
        buttons.forEach { b ->
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(px(3), 0, px(3), 0) })
        }
        root.addView(row)
        root.addView(hudButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(px(3), px(6), px(3), 0) })

        root.addView(TextView(this).apply {
            typeface = Typeface.create(fonts.body, Typeface.NORMAL)
            setTextColor(Neon.FG_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.START
            setPadding(0, px(16), 0, 0)
            text = "FULL SCREEN HUD is the head-unit view: tap starts/stops the simulated drive, long-press or Back exits. " +
                "On Android Auto the app appears as a navigation app; see docs/ANDROID_AUTO_SPIKE.md."
        })

        setContentView(ScrollView(this).apply { setBackgroundColor(Neon.VOID); isFillViewport = true; addView(root) })
        TripRepository.ensureLoaded()
    }

    override fun onStart() { super.onStart(); TripRepository.addListener(onChange); refresh() }
    override fun onStop() { TripRepository.removeListener(onChange); super.onStop() }

    private fun refresh() {
        val loaded = TripRepository.trip != null
        buttons.forEach { it.isEnabled = loaded; it.alpha = if (loaded) 1f else 0.4f }
        val s = TripRepository.snapshot
        status.text = when {
            !loaded -> "loading trip..."
            s == null -> "ready. ${TripRepository.trip!!.states.joinToString(" > ") { it.code }}"
            TripRepository.running -> "driving ${TripRepository.speedup}x — ${s.currentStateCode ?: "--"} ${(s.fraction * 100).toInt()}%"
            else -> "${s.status.name.lowercase()} — ${(s.fraction * 100).toInt()}%"
        }
    }
}
