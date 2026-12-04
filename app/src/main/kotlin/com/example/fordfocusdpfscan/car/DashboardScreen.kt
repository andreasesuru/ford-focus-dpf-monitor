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
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ForegroundCarColorSpan
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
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
// DashboardScreen.kt — Android Auto dashboard, design "B" (needs Car API ≥ 6).
//
//   TabTemplate (header = APP_ICON), two tabs, "Auto" first and active at start:
//   ┌ Auto ──────────────────────────────────────────────────────────────────┐
//   │ PaneTemplate: 4 rows (constant titles, coloured texts) · Focus image   │
//   │               · button "Ricollega" (FLAG_PRIMARY)                       │
//   ├ Valori ────────────────────────────────────────────────────────────────┤
//   │ GridTemplate: 6 items (constant titles, 128 px ring bitmaps)           │
//   │               · FAB "Ricollega" (icon + background only, Car API ≥ 7)  │
//   └────────────────────────────────────────────────────────────────────────┘
//
// Updates: one tick every TICK_MS. invalidate() is called only when the visible
// content (DashboardModel.contentKey) changed, and titles/counts never change, so
// each update is meant to be a host "refresh" (no extra template step). Whether
// the host really treats tab-content updates as refreshes is what the DHU test
// must confirm: watch the template step counter in Android Auto's developer settings.
//
// Demo: debug builds (BuildConfig.AA_DEMO_DATA) with no dongle connected show
// simulated data (DemoTelemetry) and say so in the "Connessione" row.
// ═══════════════════════════════════════════════════════════════════════════════

class DashboardScreen(carContext: CarContext) : Screen(carContext) {

    companion object {
        private const val TAG = "DashboardScreen"
        const val TAB_CAR  = "car"
        const val TAB_VALS = "vals"
        /** Host updates at most this often (guideline: no animation, slow data refresh). */
        private const val TICK_MS = 2_000L
        /** FAB background: must not be CarColor.DEFAULT (ActionsConstraints FAB rule). */
        private val FAB_COLOR = CarColor.createCustom(0xFF1F5FBF.toInt(), 0xFF3D8BFF.toInt())
    }

    private var activeTab = TAB_CAR

    private var rows: List<PaneRowModel> = emptyList()
    private var tiles: List<GridTileModel> = emptyList()
    private var carTone: Tone = Tone.MUTED
    private var lastKey: String? = null
    private var lastRegen: RegenStatus? = null

    /** Bitmap caches: a tile/car image is redrawn only when its model changes. */
    private var tileBitmaps: Map<GridTileModel, Bitmap> = emptyMap()
    private var carBitmap: Bitmap? = null
    private var carBitmapTone: Tone? = null

    private val demoStart = SystemClock.elapsedRealtime()

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var ticker: Job? = null

    init {
        refreshModel()
        // Same lifecycle pattern as DpfScreen: tick only while the screen is visible.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                ticker?.cancel()
                ticker = scope.launch {
                    while (isActive) {
                        try {
                            if (refreshModel()) safeInvalidate()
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

    // ═════════════════════════════════════════════════════════════════════════
    // Model
    // ═════════════════════════════════════════════════════════════════════════

    /** Pulls the latest snapshot. Returns true when something visible changed. */
    private fun refreshModel(): Boolean {
        val real: DpfData = DpfRepository.dpfData.value
        val manager = BleManagerHolder.instance
        val status = manager?.status?.value
        val demo = BuildConfig.AA_DEMO_DATA && !real.bleConnected
        val d = if (demo) DemoTelemetry.at(SystemClock.elapsedRealtime() - demoStart) else real

        val view = DashboardModel.linkView(real.bleConnected, status?.phase, demo)
        val link = DashboardModel.linkSegment(view, status?.phase, status?.deviceName ?: manager?.connectedDeviceName)
        rows = DashboardModel.paneRows(d, view, link)
        tiles = DashboardModel.gridTiles(d, view)
        carTone = DashboardModel.carTone(d, view)

        // CarToast on regen transitions (only with fresh data)
        if (DashboardModel.isLive(view)) {
            val prev = lastRegen
            if (prev != null && prev != d.regenStatus) DashboardModel.regenToast(d.regenStatus)?.let(::safeToast)
            lastRegen = d.regenStatus
        }

        val key = DashboardModel.contentKey(rows, tiles, carTone)
        if (key == lastKey) return false
        lastKey = key
        return true
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Template
    // ═════════════════════════════════════════════════════════════════════════

    override fun onGetTemplate(): Template {
        val callback = object : TabTemplate.TabCallback {
            override fun onTabSelected(tabContentId: String) {
                activeTab = tabContentId
                safeInvalidate()
            }
        }
        val contents = if (activeTab == TAB_CAR) carTemplate() else valuesTemplate()
        return TabTemplate.Builder(callback)
            .setHeaderAction(Action.APP_ICON)
            .addTab(tab("Auto", R.drawable.ic_aa_car, TAB_CAR))
            .addTab(tab("Valori", R.drawable.ic_aa_gauge, TAB_VALS))
            .setTabContents(TabContents.Builder(contents).build())
            .setActiveTabContentId(activeTab)
            .build()
    }

    private fun tab(title: String, iconRes: Int, id: String): Tab =
        Tab.Builder().setTitle(title).setIcon(resIcon(iconRes)).setContentId(id).build()

    /** "Auto": 4 rows + the Focus + "Ricollega". No title/header: TabContents ignores them. */
    private fun carTemplate(): Template {
        val pane = Pane.Builder()
        for (r in rows) pane.addRow(Row.Builder().setTitle(r.title).addText(spans(r.segments)).build())
        pane.setImage(CarIcon.Builder(IconCompat.createWithBitmap(carImage())).build())
        pane.addAction(
            Action.Builder()
                .setTitle("Ricollega")
                .setIcon(resIcon(R.drawable.ic_aa_refresh))
                .setFlags(Action.FLAG_PRIMARY)
                .setOnClickListener { reconnect() }
                .build())
        return PaneTemplate.Builder(pane.build()).build()
    }

    /** "Valori": 6 ring tiles (title only) + FAB "Ricollega" when the host supports it. */
    private fun valuesTemplate(): Template {
        val cache = HashMap<GridTileModel, Bitmap>()
        val list = ItemList.Builder()
        for (t in tiles) {
            val bmp = tileBitmaps[t] ?: when (t) {
                is GridTileModel.Ring      -> DashboardBitmaps.ring(t)
                is GridTileModel.RegenIcon -> DashboardBitmaps.regenIcon(t.tone)
            }
            cache[t] = bmp
            list.addItem(
                GridItem.Builder()
                    .setTitle(t.title)
                    .setImage(CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build(), GridItem.IMAGE_TYPE_LARGE)
                    .build())
        }
        tileBitmaps = cache
        val grid = GridTemplate.Builder().setSingleList(list.build())
        if (carContext.carAppApiLevel >= 7) addReconnectFab(grid)
        return grid.build()
    }

    @androidx.annotation.OptIn(markerClass = [ExperimentalCarApi::class])
    private fun addReconnectFab(grid: GridTemplate.Builder) {
        // FAB rules (ActionsConstraints): icon + non-default background, no title, no FLAG_PRIMARY.
        grid.addAction(
            Action.Builder()
                .setIcon(resIcon(R.drawable.ic_aa_refresh))
                .setBackgroundColor(FAB_COLOR)
                .setOnClickListener { reconnect() }
                .build())
    }

    private fun carImage(): Bitmap {
        val cached = carBitmap
        if (cached != null && carBitmapTone == carTone) return cached
        return DashboardBitmaps.car(carContext.resources, carTone).also { carBitmap = it; carBitmapTone = carTone }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Helpers
    // ═════════════════════════════════════════════════════════════════════════

    /** Joins the segments with " · " and colours each one (colour only in texts, never in titles). */
    private fun spans(segments: List<Segment>): CharSequence {
        val text = segments.joinToString(DashboardModel.SEP) { it.text }
        val s = SpannableString(text)
        var start = 0
        for (seg in segments) {
            carColor(seg.tone)?.let { s.setSpan(ForegroundCarColorSpan.create(it), start, start + seg.text.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE) }
            start += seg.text.length + DashboardModel.SEP.length
        }
        return s
    }

    /** Standard CarColors only (guaranteed by the host). MUTED = host default text colour. */
    private fun carColor(t: Tone): CarColor? = when (t) {
        Tone.OK    -> CarColor.GREEN
        Tone.WARN  -> CarColor.YELLOW
        Tone.BAD   -> CarColor.RED
        Tone.COLD,
        Tone.INFO  -> CarColor.BLUE
        Tone.MUTED -> null
    }

    private fun resIcon(res: Int): CarIcon = CarIcon.Builder(IconCompat.createWithResource(carContext, res)).build()

    private fun reconnect() {
        try {
            carContext.startForegroundService(
                Intent(carContext, DpfForegroundService::class.java).apply { action = DpfForegroundService.ACTION_RECONNECT })
        } catch (e: Exception) {
            Log.w(TAG, "Reconnect: could not start service: ${e.message}")
        }
        safeToast("Riconnessione al dongle…")
    }

    private fun safeInvalidate() {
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
