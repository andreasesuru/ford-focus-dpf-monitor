package com.example.fordfocusdpfscan.car

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ForegroundCarColorSpan
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.fordfocusdpfscan.BuildConfig
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.ble.BleManagerHolder
import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.DpfRepository
import com.example.fordfocusdpfscan.data.RegenStatus
import com.example.fordfocusdpfscan.service.DpfForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// ═══════════════════════════════════════════════════════════════════════════════
// DashboardScreen.kt — Android Auto dashboard, design v7 (preview/aa_v7.html).
//
//   ┌ Auto (this screen, root) ──────────────────────── [Valori] [Ricollega] ┐
//   │ PaneTemplate: 3 rows with telltales (constant titles, coloured texts)  │
//   │               · the Focus in the middle of the side column             │
//   └────────────────────────────────────────────────────────────────────────┘
//   ┌ ← Valori (ValuesScreen, pushed) ─────────────────────────── [Ricollega] ┐
//   │ GridTemplate: 8 dials (constant titles)                                 │
//   └────────────────────────────────────────────────────────────────────────┘
//
// Why two screens and not tabs: a TabTemplate only allows the app icon in its
// header, and its tab contents may not carry an ActionStrip (Car App Library
// 1.7.0 sources). The owner wants "Ricollega" top right on both pages, so each
// page is a normal template with an ActionStrip (max 2 actions, icons only).
//
// Updates: one tick every TICK_MS on the screen that is visible. invalidate() is
// called only when what that screen shows changed (DashboardModel.autoKey /
// valuesKey), and titles/counts never change, so each update is a host "refresh".
//
// Demo: debug builds (BuildConfig.AA_DEMO_DATA) with no dongle connected show
// simulated data (DemoTelemetry): the Ricollega icon turns blue.
// ═══════════════════════════════════════════════════════════════════════════════

/** Everything both dashboard screens need, computed once per tick. */
data class DashSnapshot(
    val rows: List<PaneRowModel>,
    val tiles: List<GridTileModel>,
    val carTone: Tone,
    val linkTone: Tone
)

/** Shared tick, model, regen toasts and "Ricollega" action of the two dashboard screens. */
abstract class DashboardBaseScreen(carContext: CarContext) : Screen(carContext) {

    companion object {
        private const val TAG = "DashboardScreen"
        /** Host updates at most this often (guideline: no animation, slow data refresh). */
        private const val TICK_MS = 2_000L
        /** Demo clock shared by both screens, so the simulated scenes run on. */
        private val demoStart = SystemClock.elapsedRealtime()
        /** Last regen state seen with fresh data: shared, so a transition toasts once. */
        @Volatile private var lastRegen: RegenStatus? = null
    }

    protected var snap: DashSnapshot = snapshot()
        private set
    /** Key of the content last handed to the host. */
    private var shownKey: String? = null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var ticker: Job? = null

    init {
        // Tick only while this screen is visible (the one below a pushed screen is stopped).
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                ticker?.cancel()
                ticker = scope.launch {
                    while (isActive) {
                        try {
                            tick()
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            Log.w(TAG, "refresh failed: ${t.message}")
                        }
                        delay(TICK_MS)
                    }
                }
            }
            override fun onStop(owner: LifecycleOwner) { ticker?.cancel(); ticker = null }
            override fun onDestroy(owner: LifecycleOwner) { scope.cancel() }
        })
    }

    /** Fingerprint of what this screen shows. */
    protected abstract fun key(s: DashSnapshot): String

    /** The template for [s]. */
    protected abstract fun template(s: DashSnapshot): Template

    final override fun onGetTemplate(): Template {
        shownKey = key(snap)
        return template(snap)
    }

    private fun tick() {
        val s = snapshot()
        snap = s
        if (key(s) != shownKey) safeInvalidate()
    }

    /** Pulls the latest data and builds the snapshot; toasts regen transitions. */
    private fun snapshot(): DashSnapshot {
        val real: DpfData = DpfRepository.dpfData.value
        val manager = BleManagerHolder.instance
        val status = manager?.status?.value
        val demo = BuildConfig.AA_DEMO_DATA && !real.bleConnected
        val d = if (demo) DemoTelemetry.at(SystemClock.elapsedRealtime() - demoStart) else real

        val view = DashboardModel.linkView(real.bleConnected, status?.phase, demo)
        val link = DashboardModel.linkSegment(view, status?.phase, status?.deviceName ?: manager?.connectedDeviceName)

        if (DashboardModel.isLive(view)) {
            val prev = lastRegen
            if (prev != null && prev != d.regenStatus) DashboardModel.regenToast(d.regenStatus)?.let(::safeToast)
            lastRegen = d.regenStatus
        }

        return DashSnapshot(
            rows = DashboardModel.paneRows(d, view, link),
            tiles = DashboardModel.gridTiles(d, view),
            carTone = DashboardModel.carTone(d, view),
            linkTone = DashboardModel.linkTone(view))
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Shared pieces
    // ═════════════════════════════════════════════════════════════════════════

    /** "Ricollega": icon only, tinted with the link state. */
    protected fun reconnectAction(tone: Tone): Action =
        Action.Builder()
            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_aa_refresh))
                .setTint(carColor(tone) ?: CarColor.DEFAULT).build())
            .setOnClickListener { reconnect() }
            .build()

    protected fun resIcon(res: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, res)).setTint(CarColor.DEFAULT).build()

    protected fun bitmapIcon(bmp: Bitmap): CarIcon = CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()

    /** Joins the segments with " · " and colours each one (colour only in texts, never in titles). */
    protected fun spans(segments: List<Segment>): CharSequence {
        val text = segments.joinToString(DashboardModel.SEP) { it.text }
        val s = SpannableString(text)
        var start = 0
        for (seg in segments) {
            carColor(seg.tone)?.let { s.setSpan(ForegroundCarColorSpan.create(it), start, start + seg.text.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE) }
            start += seg.text.length + DashboardModel.SEP.length
        }
        return s
    }

    /** Standard CarColors only (guaranteed by the host). MUTED = host default colour. */
    private fun carColor(t: Tone): CarColor? = when (t) {
        Tone.OK    -> CarColor.GREEN
        Tone.WARN  -> CarColor.YELLOW
        Tone.BAD   -> CarColor.RED
        Tone.COLD,
        Tone.INFO  -> CarColor.BLUE
        Tone.MUTED -> null
    }

    private fun reconnect() {
        try {
            carContext.startForegroundService(
                Intent(carContext, DpfForegroundService::class.java).apply { action = DpfForegroundService.ACTION_RECONNECT })
        } catch (e: Exception) {
            Log.w(TAG, "Reconnect: could not start service: ${e.message}")
        }
        safeToast("Riconnessione al dongle…")
    }

    protected fun safeInvalidate() {
        try { invalidate() } catch (e: IllegalStateException) {
            Log.w(TAG, "invalidate() outside car lifecycle: ${e.message}")
        }
    }

    private fun safeToast(message: String) {
        try { CarToast.makeText(carContext, message, CarToast.LENGTH_LONG).show() } catch (e: Exception) {
            Log.w(TAG, "CarToast failed: ${e.message}")
        }
    }
}

/** "Auto": the root screen. 3 rows + the Focus, [Valori] [Ricollega] top right. */
class DashboardScreen(carContext: CarContext) : DashboardBaseScreen(carContext) {

    /** Bitmap caches: an image is redrawn only when what it shows changes. */
    private var badges: Map<Pair<RowIcon, Tone>, Bitmap> = emptyMap()
    private var carBitmap: Bitmap? = null
    private var carBitmapKey: Pair<Tone, Boolean>? = null

    override fun key(s: DashSnapshot): String = DashboardModel.autoKey(s.rows, s.carTone, s.linkTone)

    @Suppress("DEPRECATION")   // title / header action / action strip: work on every Car API level
    override fun template(s: DashSnapshot): Template {
        val pane = Pane.Builder()
        val used = HashMap<Pair<RowIcon, Tone>, Bitmap>()
        for (r in s.rows) {
            val k = r.icon to r.iconTone
            val badge = badges[k] ?: used[k] ?: DashboardBitmaps.rowBadge(r.icon, r.iconTone)
            used[k] = badge
            pane.addRow(Row.Builder()
                .setTitle(r.title)
                .addText(spans(r.segments))
                .setImage(bitmapIcon(badge), Row.IMAGE_TYPE_SMALL)
                .build())
        }
        badges = used
        pane.setImage(bitmapIcon(carImage(s.carTone)))

        val valori = Action.Builder()
            .setIcon(resIcon(R.drawable.ic_aa_gauge))
            .setOnClickListener { screenManager.push(ValuesScreen(carContext)) }
            .build()
        return PaneTemplate.Builder(pane.build())
            .setTitle(DashboardModel.TITLE_AUTO)
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(ActionStrip.Builder().addAction(valori).addAction(reconnectAction(s.linkTone)).build())
            .build()
    }

    private fun carImage(tone: Tone): Bitmap {
        val dark = try { carContext.isDarkMode } catch (e: Exception) { true }
        val k = tone to dark
        carBitmap?.let { if (carBitmapKey == k) return it }
        return DashboardBitmaps.car(carContext.resources, tone, dark).also { carBitmap = it; carBitmapKey = k }
    }
}
