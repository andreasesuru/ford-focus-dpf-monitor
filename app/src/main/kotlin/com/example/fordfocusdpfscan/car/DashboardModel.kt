package com.example.fordfocusdpfscan.car

import com.example.fordfocusdpfscan.ble.LinkPhase
import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.RegenStatus
import java.util.Locale
import kotlin.math.roundToInt

// ═══════════════════════════════════════════════════════════════════════════════
// DashboardModel.kt — pure logic behind the Android Auto dashboard (design "B").
//
// No Android dependencies: thresholds, texts and per-value colour roles are
// computed here and unit-tested (DashboardModelTest). DashboardScreen only maps
// the result onto Car App Library templates and DashboardBitmaps draws the images.
//
// Host rules this model is built around (Car App Library 1.7.0, verified on the
// released sources):
//   • Row / GridItem / Tab TITLES must be constant and plain (no colour spans), so
//     that a periodic update counts as a template "refresh" for the host.
//   • Colour only goes into Row texts (ForegroundCarColorSpan) and into our bitmaps.
//   • No long dashes in user-visible text (product decision).
// ═══════════════════════════════════════════════════════════════════════════════

/** Colour role of a value. Mapped to CarColor for text and to ARGB for the bitmaps. */
enum class Tone { OK, WARN, BAD, COLD, INFO, MUTED }

/** Shared thresholds: the same scale is used on the phone and in Android Auto. */
object DashThresholds {
    /** Soot / Load %, 0–320 scale: 100 % = regen trigger, 200 % = critical. */
    fun pct(v: Float): Tone = when {
        v < 0f    -> Tone.MUTED
        v >= 200f -> Tone.BAD
        v >= 100f -> Tone.WARN
        else      -> Tone.OK
    }

    /** Inlet / outlet EGT in °C. */
    fun egt(v: Float): Tone = when {
        v < 0f    -> Tone.MUTED
        v >= 550f -> Tone.BAD
        v >= 450f -> Tone.WARN
        else      -> Tone.OK
    }

    /** DPF differential pressure in kPa. */
    fun deltaP(v: Float): Tone = when {
        v < 0f   -> Tone.MUTED
        v >= 15f -> Tone.BAD
        v >= 8f  -> Tone.WARN
        else     -> Tone.OK
    }

    /**
     * Coolant (scale agreed with the owner): < 70 °C cold · 70–80 °C warming up
     * (the 1.5 TDCi thermostat opens around 83 °C) · 80–100 °C normal · > 100 °C hot.
     */
    fun coolant(v: Float): Tone = when {
        v < 0f     -> Tone.MUTED
        v < 70f    -> Tone.COLD
        v < 80f    -> Tone.WARN
        v <= 100f  -> Tone.OK
        else       -> Tone.BAD
    }

    fun regen(s: RegenStatus): Tone = when (s) {
        RegenStatus.WARNING -> Tone.WARN
        RegenStatus.ACTIVE  -> Tone.BAD
        else                -> Tone.OK
    }
}

/** What the connection row says. DEMO = simulated data (debug build, no dongle). */
enum class LinkView { CONNECTED, SEARCHING, OFFLINE, DEMO }

data class Segment(val text: String, val tone: Tone)
data class PaneRowModel(val title: String, val segments: List<Segment>)

/** A coloured band of a ring gauge, as fractions (0..1) of the scale. */
data class Zone(val from: Float, val to: Float, val tone: Tone)

sealed class GridTileModel {
    abstract val title: String

    /** Ring gauge: zones, value arc, big number + unit. */
    data class Ring(
        override val title: String,
        val fraction: Float,
        val tone: Tone,
        val valueText: String,
        val unit: String,
        val zones: List<Zone>
    ) : GridTileModel()

    /** DPF telltale in the colour of the regen state. */
    data class RegenIcon(override val title: String, val tone: Tone) : GridTileModel()
}

object DashboardModel {

    const val SEP = "  ·  "

    // ── Constant titles (refresh rule: never change these at runtime) ─────────
    const val ROW_REGEN = "Rigenerazione"
    const val ROW_DPF   = "Filtro DPF"
    const val ROW_TEMPS = "Temperature"
    const val ROW_LINK  = "Connessione"
    val GRID_TITLES = listOf("Soot", "Load", "Rigenerazione", "EGT ingresso", "ΔP filtro", "Refrigerante")

    private val PCT_ZONES = listOf(
        Zone(0f, 100f / 320f, Tone.OK), Zone(100f / 320f, 200f / 320f, Tone.WARN), Zone(200f / 320f, 1f, Tone.BAD))
    private val EGT_ZONES = listOf(
        Zone(0f, 450f / 700f, Tone.OK), Zone(450f / 700f, 550f / 700f, Tone.WARN), Zone(550f / 700f, 1f, Tone.BAD))
    private val DP_ZONES = listOf(
        Zone(0f, 8f / 20f, Tone.OK), Zone(8f / 20f, 15f / 20f, Tone.WARN), Zone(15f / 20f, 1f, Tone.BAD))
    /** Coolant ring spans 40–130 °C. */
    private val COOL_ZONES = listOf(
        Zone(0f, 30f / 90f, Tone.COLD), Zone(30f / 90f, 40f / 90f, Tone.WARN),
        Zone(40f / 90f, 60f / 90f, Tone.OK), Zone(60f / 90f, 1f, Tone.BAD))

    fun linkView(connected: Boolean, phase: LinkPhase?, demo: Boolean): LinkView = when {
        demo      -> LinkView.DEMO
        connected -> LinkView.CONNECTED
        phase == LinkPhase.SCANNING || phase == LinkPhase.CONNECTING ||
            phase == LinkPhase.HANDSHAKE || phase == LinkPhase.WAITING_RETRY -> LinkView.SEARCHING
        else      -> LinkView.OFFLINE
    }

    fun linkSegment(view: LinkView, phase: LinkPhase?, deviceName: String?): Segment = when (view) {
        LinkView.CONNECTED -> Segment("Connesso · " + (deviceName?.takeIf { it.isNotBlank() } ?: "dongle OBD2"), Tone.OK)
        LinkView.DEMO      -> Segment("Demo · dati simulati", Tone.INFO)
        LinkView.SEARCHING -> Segment("Ricerca dongle…", Tone.INFO)
        LinkView.OFFLINE   -> Segment(
            when (phase) {
                LinkPhase.BT_OFF        -> "Bluetooth spento"
                LinkPhase.NOT_BONDED    -> "Dongle non associato"
                LinkPhase.NO_PERMISSION -> "Permesso Bluetooth mancante"
                else                    -> "Dongle offline"
            }, Tone.WARN)
    }

    /** Values are fresh only when connected (or simulated); otherwise every data tone goes MUTED. */
    fun isLive(view: LinkView): Boolean = view == LinkView.CONNECTED || view == LinkView.DEMO

    fun regenText(s: RegenStatus): String = when (s) {
        RegenStatus.INACTIVE  -> "Inattiva, puoi spegnere"
        RegenStatus.WARNING   -> "Possibile, non spegnere"
        RegenStatus.ACTIVE    -> "In corso, non spegnere!"
        RegenStatus.COMPLETED -> "Completata, puoi spegnere"
    }

    /** The 4 rows of the "Auto" tab (PaneTemplate: max 4 rows, titles constant). */
    fun paneRows(d: DpfData, view: LinkView, link: Segment): List<PaneRowModel> {
        val live = isLive(view)
        fun t(tone: Tone) = if (live) tone else Tone.MUTED
        return listOf(
            PaneRowModel(ROW_REGEN, listOf(
                if (live) Segment(regenText(d.regenStatus), DashThresholds.regen(d.regenStatus))
                else Segment("Dati fermi", Tone.MUTED))),
            PaneRowModel(ROW_DPF, listOf(
                Segment("Soot ${int(d.sootPercentage)} %", t(DashThresholds.pct(d.sootPercentage))),
                Segment("Load ${int(d.loadPercentage)} %", t(DashThresholds.pct(d.loadPercentage))))),
            PaneRowModel(ROW_TEMPS, listOf(
                Segment("EGT in ${int(d.egtCelsius)}°", t(DashThresholds.egt(d.egtCelsius))),
                Segment("EGT out ${int(d.egtPostDpfC)}°", t(DashThresholds.egt(d.egtPostDpfC))),
                Segment("Motore ${int(d.coolantTempC)}°", t(DashThresholds.coolant(d.coolantTempC))))),
            PaneRowModel(ROW_LINK, listOf(link))
        )
    }

    /** The 6 tiles of the "Valori" tab, in display order (titles = [GRID_TITLES]). */
    fun gridTiles(d: DpfData, view: LinkView): List<GridTileModel> {
        val live = isLive(view)
        /** The arc is computed from the value AS DISPLAYED ([step] = display resolution), so a
         *  sub-display change (223.0 → 223.2 °C) leaves the tile, its bitmap and the content
         *  key untouched: no redraw and no needless template update sent to the host. */
        fun ring(i: Int, v: Float, step: Float, lo: Float, hi: Float, tone: Tone, text: String, unit: String, zones: List<Zone>): GridTileModel.Ring {
            val shown = if (v < 0f) v else Math.round(v / step) * step
            return GridTileModel.Ring(
                title = GRID_TITLES[i],
                fraction = if (shown < 0f) 0f else ((shown - lo) / (hi - lo)).coerceIn(0f, 1f),
                tone = if (live) tone else Tone.MUTED,
                valueText = text, unit = unit, zones = zones)
        }
        return listOf(
            ring(0, d.sootPercentage, 1f, 0f, 320f, DashThresholds.pct(d.sootPercentage), int(d.sootPercentage), "%", PCT_ZONES),
            ring(1, d.loadPercentage, 1f, 0f, 320f, DashThresholds.pct(d.loadPercentage), int(d.loadPercentage), "%", PCT_ZONES),
            GridTileModel.RegenIcon(GRID_TITLES[2], if (live) DashThresholds.regen(d.regenStatus) else Tone.MUTED),
            ring(3, d.egtCelsius, 1f, 0f, 700f, DashThresholds.egt(d.egtCelsius), int(d.egtCelsius), "°C", EGT_ZONES),
            ring(4, d.dpfDeltaPressureKpa, 0.1f, 0f, 20f, DashThresholds.deltaP(d.dpfDeltaPressureKpa), dec1(d.dpfDeltaPressureKpa), "kPa", DP_ZONES),
            ring(5, d.coolantTempC, 1f, 40f, 130f, DashThresholds.coolant(d.coolantTempC), int(d.coolantTempC), "°C", COOL_ZONES)
        )
    }

    /** Colour of the ground line under the car = regen state (it supports the "can I switch off" decision). */
    fun carTone(d: DpfData, view: LinkView): Tone =
        if (isLive(view)) DashThresholds.regen(d.regenStatus) else Tone.MUTED

    /** CarToast text for a regen transition, or null when nothing should be shown. */
    fun regenToast(s: RegenStatus): String? = when (s) {
        RegenStatus.WARNING   -> "Possibile rigenerazione: non spegnere il motore"
        RegenStatus.ACTIVE    -> "Rigenerazione in corso: non spegnere il motore"
        RegenStatus.COMPLETED -> "Rigenerazione completata"
        RegenStatus.INACTIVE  -> null
    }

    /** Fingerprint of everything visible: the screen invalidates only when this changes. */
    fun contentKey(rows: List<PaneRowModel>, tiles: List<GridTileModel>, carTone: Tone): String =
        rows.joinToString("|") + "#" + tiles.joinToString("|") + "#" + carTone

    fun int(v: Float): String = if (v < 0f) "--" else v.roundToInt().toString()
    fun dec1(v: Float): String = if (v < 0f) "--" else String.format(Locale.ITALY, "%.1f", v)
}
