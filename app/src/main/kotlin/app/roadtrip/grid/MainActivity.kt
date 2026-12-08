package app.roadtrip.grid

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.roadtrip.engine.Fmt
import app.roadtrip.engine.LatLng
import app.roadtrip.engine.Place
import app.roadtrip.engine.TripStatus
import app.roadtrip.offline.RouteOptions

/**
 * Phone / head-unit control screen: plan a trip (offline), manage map data, begin / pause / end, open the full-screen HUD.
 * Plain views on purpose: no UI-toolkit dependency, and the look comes from the Neon tokens.
 */
class MainActivity : Activity() {
    private lateinit var fonts: NeonFonts
    private val dp by lazy { resources.displayMetrics.density }
    private fun px(v: Int) = (v * dp).toInt()

    private lateinit var status: TextView
    private lateinit var note: TextView
    private lateinit var tripRow: LinearLayout
    private lateinit var beginBtn: Button
    private lateinit var pauseBtn: Button
    private lateinit var resumeBtn: Button
    private lateinit var endBtn: Button
    private lateinit var planSection: LinearLayout
    private lateinit var originField: PlaceField
    private lateinit var destField: PlaceField
    private lateinit var viaField: PlaceField
    private lateinit var planBtn: Button
    private lateinit var tollsBtn: Button
    private var avoidTolls = false
    private lateinit var downloadBtn: Button
    private lateinit var cancelBtn: Button
    private lateinit var mapInfo: TextView
    private lateinit var allFilesBtn: Button
    private lateinit var demoSection: LinearLayout
    private val onChange = Runnable { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fonts = NeonFonts(this)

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
        root.addView(label("// offline trip tracker", Neon.FG_SECONDARY, 13f).apply { setPadding(0, px(2), 0, px(12)) })

        // Same renderer as the car Surface and the full-screen HUD, sized 16:9 like a head unit.
        val dm = resources.displayMetrics
        val previewWidth = minOf(dm.widthPixels - px(32), (dm.heightPixels * 0.6f * 16 / 9).toInt())
        root.addView(NeonView(this), LinearLayout.LayoutParams(previewWidth, previewWidth * 9 / 16))

        status = label("", Neon.FG_PRIMARY, 14f).apply { setPadding(0, px(12), 0, px(4)) }
        root.addView(status)
        note = label("", Neon.YELLOW, 13f).apply { setPadding(0, 0, 0, px(8)) }
        root.addView(note)

        // ---- trip controls
        beginBtn = neonButton("begin trip", Neon.LIME) { requestPermsThen(REQ_BEGIN) { TripRepository.begin() } }
        pauseBtn = neonButton("pause", Neon.YELLOW) { TripRepository.pause() }
        resumeBtn = neonButton("resume", Neon.LIME) { TripRepository.resume() }
        endBtn = neonButton("end trip", Neon.RED) { confirmEnd() }
        tripRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(beginBtn, pauseBtn, resumeBtn, endBtn).forEach { addWeighted(tripRow, it) }
        root.addView(tripRow)

        // ---- planning
        planSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        planSection.addView(label("PLAN A TRIP", Neon.MAGENTA, 13f).apply { setPadding(0, px(12), 0, px(4)) })
        originField = PlaceField("from  (e.g. Harrisonburg, VA)", withHere = true)
        destField = PlaceField("to  (e.g. Kalona, IA)", withHere = false)
        viaField = PlaceField("via  (optional, steers the route)", withHere = false)
        listOf(originField, destField, viaField).forEach { planSection.addView(it.view) }
        tollsBtn = neonButton("toll roads: allowed", Neon.FG_SECONDARY) {
            avoidTolls = !avoidTolls
            tollsBtn.text = if (avoidTolls) "TOLL ROADS: AVOIDED" else "TOLL ROADS: ALLOWED"
        }
        planSection.addView(tollsBtn, matchWidth().also { it.setMargins(px(3), px(8), px(3), 0) })
        planBtn = neonButton("plan route", Neon.CYAN) { planRoute() }
        planSection.addView(planBtn, matchWidth().also { it.setMargins(px(3), px(8), px(3), 0) })
        downloadBtn = neonButton("download missing map tiles", Neon.MAGENTA) { TripRepository.downloadMissing() }
        cancelBtn = neonButton("cancel download", Neon.RED) { TripRepository.cancelDownload() }
        planSection.addView(downloadBtn, matchWidth().also { it.setMargins(px(3), px(6), px(3), 0) })
        planSection.addView(cancelBtn, matchWidth().also { it.setMargins(px(3), px(6), px(3), 0) })
        root.addView(planSection)

        // ---- map data
        root.addView(label("MAP DATA", Neon.MAGENTA, 13f).apply { setPadding(0, px(18), 0, px(4)) })
        mapInfo = label("", Neon.FG_PRIMARY, 12f)
        root.addView(mapInfo)
        root.addView(label(
            "Routing works fully offline from BRouter .rd5 tiles. Copy them (from brouter.de/brouter/segments4) " +
                "into the folder above, or into RoadtripGrid/segments on a USB stick / SD card or shared storage, " +
                "or use the download button after planning a trip. Put all tiles in one folder.",
            Neon.FG_SECONDARY, 12f,
        ).apply { setPadding(0, px(4), 0, px(4)) })
        allFilesBtn = neonButton("grant all files access (usb / shared folder)", Neon.YELLOW) { openAllFilesAccess() }
        root.addView(allFilesBtn, matchWidth().also { it.setMargins(px(3), px(4), px(3), 0) })

        // ---- HUD + demo
        root.addView(label("DISPLAY", Neon.MAGENTA, 13f).apply { setPadding(0, px(18), 0, px(4)) })
        root.addView(
            neonButton("full screen hud", Neon.LIME) { startActivity(Intent(this, HudActivity::class.java)) },
            matchWidth().also { it.setMargins(px(3), 0, px(3), 0) },
        )
        demoSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        demoSection.addView(label("DEMO DRIVE (simulated, 842 mi sample trip)", Neon.FG_SECONDARY, 12f).apply { setPadding(0, px(10), 0, px(4)) })
        val demoRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addWeighted(demoRow, neonButton("sim 120x", Neon.CYAN) { TripRepository.startSim(120) })
        addWeighted(demoRow, neonButton("sim 600x", Neon.MAGENTA) { TripRepository.startSim(600) })
        addWeighted(demoRow, neonButton("stop", Neon.RED) { TripRepository.stopSim() })
        addWeighted(demoRow, neonButton("clear", Neon.YELLOW) { TripRepository.clearSim() })
        demoSection.addView(demoRow)
        root.addView(demoSection)

        setContentView(ScrollView(this).apply { setBackgroundColor(Neon.VOID); isFillViewport = true; addView(root) })
        TripRepository.ensureLoaded(this)
    }

    override fun onStart() { super.onStart(); TripRepository.addListener(onChange); refresh() }
    override fun onResume() { super.onResume(); refresh() }
    override fun onStop() { TripRepository.removeListener(onChange); super.onStop() }

    // ================================================================ actions

    private fun planRoute() {
        val o = originField.resolve(); val d = destField.resolve()
        if (o == null) { note.text = "Pick a starting place (or tap HERE)."; return }
        if (d == null) { note.text = "Pick a destination."; return }
        val vText = viaField.edit.text.toString().trim()
        val v = if (vText.isEmpty()) null else viaField.resolve().also {
            if (it == null) { note.text = "Couldn't find the via place \"$vText\"."; return }
        }
        TripRepository.plan(TripRepository.PlanRequest(o, d, v, RouteOptions(avoidTolls = avoidTolls)))
    }

    private fun confirmEnd() {
        val s = TripRepository.snapshot
        if (s == null || s.status == TripStatus.ARRIVED || s.status == TripStatus.NOT_STARTED) { TripRepository.endTrip(); return }
        AlertDialog.Builder(this)
            .setTitle("End this trip?")
            .setMessage("Tracking stops and the trip's stats are discarded.")
            .setPositiveButton("End trip") { _, _ -> TripRepository.endTrip() }
            .setNegativeButton("Keep going", null)
            .show()
    }

    private fun neededPermissions(): Array<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    private var afterPermission: (() -> Unit)? = null

    private fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestPermsThen(code: Int, action: () -> Unit) {
        if (hasLocation()) { action(); return }
        afterPermission = action
        requestPermissions(neededPermissions(), code)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val action = afterPermission; afterPermission = null
        if (hasLocation()) action?.invoke() else note.text = "Location permission is needed to track the trip."
    }

    private fun useHere() {
        requestPermsThen(REQ_HERE) {
            val lm = getSystemService(LocationManager::class.java)
            val loc = lm.allProviders.mapNotNull { p ->
                try { lm.getLastKnownLocation(p) } catch (e: Exception) { null }
            }.maxByOrNull { it.time }
            if (loc == null) {
                Toast.makeText(this, "No GPS position yet. Wait for a fix or type a place.", Toast.LENGTH_LONG).show()
            } else {
                originField.choose(Place("Current location", LatLng(loc.latitude, loc.longitude)))
            }
        }
    }

    private fun openAllFilesAccess() {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            catch (e2: Exception) { Toast.makeText(this, "Open Settings > Apps > Special access > All files access", Toast.LENGTH_LONG).show() }
        }
    }

    // ================================================================ state -> views

    private fun refresh() {
        val repo = TripRepository
        val busy = repo.planning || repo.downloading
        if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val live = repo.source == TripRepository.Source.LIVE
        val st = repo.liveStatus
        val trip = repo.trip
        val s = repo.snapshot

        status.text = when {
            repo.planning -> {
                val secs = (System.currentTimeMillis() - repo.planStartedMs) / 1000
                "PLANNING ROUTE ${secs / 60}:${"%02d".format(secs % 60)}\noffline routing can take a few minutes on a head unit"
            }
            repo.downloading -> "DOWNLOADING MAP DATA"
            live && trip != null -> {
                val head = "${trip.originName}  >  ${trip.destinationName}\n" +
                    "${Fmt.distance(trip.totalM)}, ${Fmt.duration((trip.plannedDurationS * 1000).toLong())} planned, " +
                    trip.states.joinToString(" > ") { it.code }
                when (st) {
                    TripStatus.NOT_STARTED -> "$head\nready: tap BEGIN TRIP when you set off"
                    TripStatus.RUNNING -> "$head\ndriving: ${s?.currentStateCode ?: "--"} ${Fmt.percent(s?.fraction ?: 0.0)}" + if (s?.gpsStale == true) "  (waiting for GPS)" else ""
                    TripStatus.PAUSED -> "$head\npaused at ${Fmt.percent(s?.fraction ?: 0.0)}"
                    TripStatus.ARRIVED -> "$head\narrived"
                    null -> head
                }
            }
            repo.source == TripRepository.Source.SIM && s != null ->
                (if (repo.running) "demo drive ${repo.speedup}x" else "demo drive stopped") + " — ${s.currentStateCode ?: "--"} ${Fmt.percent(s.fraction)}"
            else -> if (repo.places == null) "loading..." else "no trip yet. Plan one below."
        }
        note.text = if (repo.planning || repo.downloading || repo.planNote != null) (repo.planNote ?: "") else ""
        note.visibility = if (note.text.isEmpty()) View.GONE else View.VISIBLE

        show(beginBtn, live && st == TripStatus.NOT_STARTED)
        show(pauseBtn, live && st == TripStatus.RUNNING)
        show(resumeBtn, live && st == TripStatus.PAUSED)
        show(endBtn, live)
        endBtn.text = if (st == TripStatus.ARRIVED || st == TripStatus.NOT_STARTED) "NEW TRIP" else "END TRIP"
        tripRow.visibility = if (live) View.VISIBLE else View.GONE

        planSection.visibility = if (live) View.GONE else View.VISIBLE
        enable(planBtn, !busy && repo.places != null)
        show(downloadBtn, repo.missingTiles.isNotEmpty() && !busy)
        show(cancelBtn, repo.downloading)
        demoSection.visibility = if (live) View.GONE else View.VISIBLE

        mapInfo.text = MapData.describe(this)
        show(allFilesBtn, !MapData.hasAllFilesAccess())
    }

    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun enable(b: Button, on: Boolean) { b.isEnabled = on; b.alpha = if (on) 1f else 0.4f }

    // ================================================================ view helpers

    private fun label(text: String, color: Int, sp: Float) = TextView(this).apply {
        this.text = text
        typeface = fonts.mono
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    private fun neonButton(label: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = label
        typeface = fonts.mono
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        isAllCaps = true
        background = GradientDrawable().apply { setColor(Neon.CARD); setStroke(px(1), color); cornerRadius = 0f }
        setOnClickListener { onClick() }
    }

    private fun matchWidth() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun addWeighted(row: LinearLayout, b: View) {
        row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(px(3), 0, px(3), 0) })
    }

    /** A text box with live suggestions from the offline place list. */
    private inner class PlaceField(hintText: String, withHere: Boolean) {
        val view = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        val edit = EditText(this@MainActivity)
        private val list = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        var chosen: Place? = null
            private set
        private var muted = false

        init {
            edit.apply {
                this.hint = hintText
                setHintTextColor(Neon.FG_DIM)
                setTextColor(Neon.FG_PRIMARY)
                typeface = fonts.mono
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setSingleLine()
                setPadding(px(10), px(8), px(10), px(8))
                background = GradientDrawable().apply { setColor(Neon.CARD); setStroke(px(1), Neon.FG_DIM) }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { if (!muted) { chosen = null; suggest() } }
                })
            }
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (withHere) {
                row.addView(neonButton("here", Neon.LIME) { useHere() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.setMargins(px(6), 0, 0, 0) })
            }
            view.addView(row, matchWidth().also { it.setMargins(0, px(6), 0, 0) })
            view.addView(list)
        }

        private fun suggest() {
            list.removeAllViews()
            val idx = TripRepository.places ?: return
            val q = edit.text.toString()
            if (q.trim().length < 2) return
            idx.search(q, 4).forEach { p ->
                list.addView(label(p.displayName, Neon.CYAN, 14f).apply {
                    setPadding(px(10), px(10), px(10), px(10))
                    setBackgroundColor(Neon.CARD)
                    setOnClickListener { choose(p) }
                }, matchWidth().also { it.setMargins(0, px(2), 0, 0) })
            }
        }

        fun choose(p: Place) {
            muted = true
            edit.setText(p.displayName)
            edit.setSelection(edit.text.length)
            muted = false
            chosen = p
            list.removeAllViews()
        }

        /** The tapped suggestion, else the best match for whatever was typed. */
        fun resolve(): Place? = chosen ?: TripRepository.places?.search(edit.text.toString(), 1)?.firstOrNull()
    }

    private companion object {
        const val REQ_BEGIN = 1
        const val REQ_HERE = 2
    }
}
