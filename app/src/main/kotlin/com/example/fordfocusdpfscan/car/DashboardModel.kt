package com.example.fordfocusdpfscan.car

import com.example.fordfocusdpfscan.ble.LinkPhase
import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.RegenStatus
import java.util.Locale
import kotlin.math.roundToInt

// ═══════════════════════════════════════════════════════════════════════════════
// DashboardModel.kt — pure logic behind the Android Auto dashboard (design v7).
//
// No Android dependencies: thresholds, texts and per-value colour roles are
// computed here and unit-tested (DashboardModelTest). DashboardScreen /
// ValuesScreen only map the result onto Car App Library templates and
// DashboardBitmaps draws the images.
//
// Host rules this model is built around (Car App Library 1.7.0, verified on the
// released sources):
//   • Row / GridItem TITLES must be constant and plain (no colour spans), so that a
//     periodic update counts as a template "refresh" for the host.
//   • Colour only goes into Row texts (ForegroundCarColorSpan), action icon tints
//     and our bitmaps.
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

    /** Oil temperature: normal up to 110 °C, high above 110, critical above 125. */
    fun oil(v: Float): Tone = when {
        v < 0f    -> Tone.MUTED
        v > 125f  -> Tone.BAD
        v > 110f  -> Tone.WARN
        else      -> Tone.OK
    }

    fun regen(s: RegenStatus): Tone = when (s) {
        RegenStatus.WARNING -> Tone.WARN
        RegenStatus.ACTIVE  -> Tone.BAD
        else                -> Tone.OK
    }
}

/** State of the dongle link. DEMO = simulated data (debug build, no dongle). */
enum class LinkView { CONNECTED, SEARCHING, OFFLINE, DEMO }

/** The telltale drawn on the left of each "Auto" row. */
enum class RowIcon { FAP, GAUGE, TEMP }

data class Segment(val text: String, val tone: Tone)
data class PaneRowModel(val title: String, val segments: List<Segment>, val icon: RowIcon, val iconTone: Tone)

/** A coloured band of a dial, as fractions (0..1) of the scale. */
data class Zone(val from: Float, val to: Float, val tone: Tone)

sealed class GridTileModel {
    abstract val title: String

    /**
     * Dial: [zones] on the rim, [ticks] major intervals, red pointer at [fraction],
     * big number + unit in the centre. [tone] MUTED = no pointer, grey zones.
     */
    data class Ring(
        override val title: String,
        val fraction: Float,
        val tone: Tone,
        val valueText: String,
        val unit: String,
        val zones: List<Zone>,
        val ticks: Int
    ) : GridTileModel()

    /** DPF telltale in the colour of the regen state. */
    data class RegenIcon(override val title: String, val tone: Tone) : GridTileModel()
}

object DashboardModel {

    const val SEP = "  ·  "
    const val TITLE_AUTO = "Focus 1.5 TDCi"
    const val TITLE_VALUES = "Valori"

    // ── Constant titles (refresh rule: never change these at runtime) ─────────
    const val ROW_REGEN = "Rigenerazione"
    const val ROW_DPF   = "Filtro DPF"
    const val ROW_TEMPS = "Temperature"
    val GRID_TITLES = listOf(
        "Soot", "Load", "Rigenerazione", "ΔP filtro",
        "EGT ingresso", "EGT uscita", "Refrigerante", "Olio")

    private val PCT_ZONES = listOf(
        Zone(0f, 100f / 320f, Tone.OK), Zone(100f / 320f, 200f / 320f, Tone.WARN), Zone(200f / 320f, 1f, Tone.BAD))
    private val EGT_ZONES = listOf(
        Zone(0f, 450f / 700f, Tone.OK), Zone(450f / 700f, 550f / 700f, Tone.WARN), Zone(550f / 700f, 1f, Tone.BAD))
    private val DP_ZONES = listOf(
        Zone(0f, 8f / 20f, Tone.OK), Zone(8f / 20f, 15f / 20f, Tone.WARN), Zone(15f / 20f, 1f, Tone.BAD))
    /** Coolant dial spans 40–130 °C. */
    private val COOL_ZONES = listOf(
        Zone(0f, 30f / 90f, Tone.COLD), Zone(30f / 90f, 40f / 90f, Tone.WARN),
        Zone(40f / 90f, 60f / 90f, Tone.OK), Zone(60f / 90f, 1f, Tone.BAD))
    /** Oil dial spans 40–140 °C. */
    private val OIL_ZONES = listOf(
        Zone(0f, 70f / 100f, Tone.OK), Zone(70f / 100f, 85f / 100f, Tone.WARN), Zone(85f / 100f, 1f, Tone.BAD))

    fun linkView(connected: Boolean, phase: LinkPhase?, demo: Boolean): LinkView = when {
        demo      -> LinkView.DEMO
        connected -> LinkView.CONNECTED
        phase == LinkPhase.SCANNING || phase == LinkPhase.CONNECTING ||
            phase == LinkPhase.HANDSHAKE || phase == LinkPhase.WAITING_RETRY -> LinkView.SEARCHING
        else      -> LinkView.OFFLINE
    }

    /** What the link state is called when the values are stale. */
    fun linkSegment(view: LinkView, phase: LinkPhase?, deviceName: String?): Segment = when (view) {
        LinkView.CONNECTED -> Segment("Connesso · " + (deviceName?.takeIf { it.isNotBlank() } ?: "dongle OBD2"), Tone.OK)
        LinkView.DEMO      -> Segment("Demo · dati simulati", Tone.INFO)
        LinkView.SEARCHING -> Segment("Ricerca dongle", Tone.WARN)
        LinkView.OFFLINE   -> Segment(
            when (phase) {
                LinkPhase.BT_OFF        -> "Bluetooth spento"
                LinkPhase.NOT_BONDED    -> "Dongle non associato"
                LinkPhase.NO_PERMISSION -> "Permesso Bluetooth mancante"
                else                    -> "Dongle offline"
            }, Tone.WARN)
    }

    /** Tint of the "Ricollega" icon: green connected, amber searching, red offline, blue demo. */
    fun linkTone(view: LinkView): Tone = when (view) {
        LinkView.CONNECTED -> Tone.OK
        LinkView.SEARCHING -> Tone.WARN
        LinkView.OFFLINE   -> Tone.BAD
        LinkView.DEMO      -> Tone.INFO
    }

    /** Values are fresh only when connected (or simulated); otherwise every data tone goes MUTED. */
    fun isLive(view: LinkView): Boolean = view == LinkView.CONNECTED || view == LinkView.DEMO

    fun regenText(s: RegenStatus): String = when (s) {
        RegenStatus.INACTIVE  -> "Inattiva, puoi spegnere"
        RegenStatus.WARNING   -> "Possibile, non spegnere"
        RegenStatus.ACTIVE    -> "In corso, non spegnere!"
        RegenStatus.COMPLETED -> "Completata, puoi spegnere"
    }

    /** The most serious tone of a group (for the row telltale): BAD > WARN > anything else = OK. */
    fun worst(tones: List<Tone>): Tone = when {
        tones.all { it == Tone.MUTED } -> Tone.MUTED
        Tone.BAD in tones              -> Tone.BAD
        Tone.WARN in tones             -> Tone.WARN
        else                           -> Tone.OK
    }

    /**
     * The 3 rows of "Auto" (PaneTemplate, titles constant). Three rows fit on the
     * Sync 3 without scrolling; the link state lives in the Ricollega icon tint and,
     * when the data is stale, in the first row.
     */
    fun paneRows(d: DpfData, view: LinkView, link: Segment): List<PaneRowModel> {
        val live = isLive(view)
        fun t(tone: Tone) = if (live) tone else Tone.MUTED
        val dpf = listOf(
            Segment("Soot ${int(d.sootPercentage)} %", t(DashThresholds.pct(d.sootPercentage))),
            Segment("Load ${int(d.loadPercentage)} %", t(DashThresholds.pct(d.loadPercentage))),
            Segment("ΔP ${dec1(d.dpfDeltaPressureKpa)} kPa", t(DashThresholds.deltaP(d.dpfDeltaPressureKpa))))
        val temps = listOf(
            Segment("EGT in ${int(d.egtCelsius)}°", t(DashThresholds.egt(d.egtCelsius))),
            Segment("out ${int(d.egtPostDpfC)}°", t(DashThresholds.egt(d.egtPostDpfC))),
            Segment("Motore ${int(d.coolantTempC)}°", t(DashThresholds.coolant(d.coolantTempC))))
        val regenTone = DashThresholds.regen(d.regenStatus)
        return listOf(
            if (live) PaneRowModel(ROW_REGEN, listOf(Segment(regenText(d.regenStatus), regenTone)), RowIcon.FAP, regenTone)
            else PaneRowModel(ROW_REGEN, listOf(Segment("${link.text}, dati fermi", Tone.WARN)), RowIcon.FAP, Tone.WARN),
            PaneRowModel(ROW_DPF, dpf, RowIcon.GAUGE, worst(dpf.map { it.tone })),
            PaneRowModel(ROW_TEMPS, temps, RowIcon.TEMP, worst(temps.map { it.tone }))
        )
    }

    /** The 8 tiles of "Valori" in display order (titles = [GRID_TITLES]): filter on top, temperatures below. */
    fun gridTiles(d: DpfData, view: LinkView): List<GridTileModel> {
        val live = isLive(view)
        /** The pointer is computed from the value AS DISPLAYED ([step] = display resolution), so a
         *  sub-display change (223.0 → 223.2 °C) leaves the tile, its bitmap and the content
         *  key untouched: no redraw and no needless template update sent to the host. */
        fun ring(i: Int, v: Float, step: Float, lo: Float, hi: Float, tone: Tone, text: String, unit: String,
                 zones: List<Zone>, ticks: Int): GridTileModel.Ring {
            val shown = if (v < 0f) v else Math.round(v / step) * step
            return GridTileModel.Ring(
                title = GRID_TITLES[i],
                fraction = if (shown < 0f) 0f else ((shown - lo) / (hi - lo)).coerceIn(0f, 1f),
                tone = if (live) tone else Tone.MUTED,
                valueText = text, unit = unit, zones = zones, ticks = ticks)
        }
        return listOf(
            ring(0, d.sootPercentage, 1f, 0f, 320f, DashThresholds.pct(d.sootPercentage), int(d.sootPercentage), "%", PCT_ZONES, 8),
            ring(1, d.loadPercentage, 1f, 0f, 320f, DashThresholds.pct(d.loadPercentage), int(d.loadPercentage), "%", PCT_ZONES, 8),
            GridTileModel.RegenIcon(GRID_TITLES[2], if (live) DashThresholds.regen(d.regenStatus) else Tone.MUTED),
            ring(3, d.dpfDeltaPressureKpa, 0.1f, 0f, 20f, DashThresholds.deltaP(d.dpfDeltaPressureKpa), dec1(d.dpfDeltaPressureKpa), "kPa", DP_ZONES, 4),
            ring(4, d.egtCelsius, 1f, 0f, 700f, DashThresholds.egt(d.egtCelsius), int(d.egtCelsius), "°C", EGT_ZONES, 7),
            ring(5, d.egtPostDpfC, 1f, 0f, 700f, DashThresholds.egt(d.egtPostDpfC), int(d.egtPostDpfC), "°C", EGT_ZONES, 7),
            ring(6, d.coolantTempC, 1f, 40f, 130f, DashThresholds.coolant(d.coolantTempC), int(d.coolantTempC), "°C", COOL_ZONES, 6),
            ring(7, d.oilTempC, 1f, 40f, 140f, DashThresholds.oil(d.oilTempC), int(d.oilTempC), "°C", OIL_ZONES, 4)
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

    /** Fingerprint of what "Auto" shows: that screen invalidates only when this changes. */
    fun autoKey(rows: List<PaneRowModel>, carTone: Tone, linkTone: Tone): String =
        rows.joinToString("|") + "#" + carTone + "#" + linkTone

    /** Fingerprint of what "Valori" shows. */
    fun valuesKey(tiles: List<GridTileModel>, linkTone: Tone): String =
        tiles.joinToString("|") + "#" + linkTone

    fun int(v: Float): String = if (v < 0f) "--" else v.roundToInt().toString()
    fun dec1(v: Float): String = if (v < 0f) "--" else String.format(Locale.ITALY, "%.1f", v)
}
