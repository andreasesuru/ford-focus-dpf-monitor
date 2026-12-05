package com.example.fordfocusdpfscan.ui

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.car.DashboardBitmaps
import com.example.fordfocusdpfscan.car.Tone
import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.DpfRepository
import com.example.fordfocusdpfscan.data.RegenStatus
import com.example.fordfocusdpfscan.databinding.ActivityMainBinding
import com.example.fordfocusdpfscan.ui.v6.ConnUi
import com.example.fordfocusdpfscan.ui.v6.DialView
import com.example.fordfocusdpfscan.ui.v6.DialView.Zone
import com.example.fordfocusdpfscan.ui.v6.LiveHistory
import com.example.fordfocusdpfscan.ui.v6.PhoneThresholds
import com.example.fordfocusdpfscan.ui.v6.TelltaleView
import com.example.fordfocusdpfscan.ui.v6.Ui
import com.example.fordfocusdpfscan.ui.v6.V6
import com.example.fordfocusdpfscan.ui.v6.V6Type
import kotlinx.coroutines.launch
import java.util.Locale

// ═══════════════════════════════════════════════════════════════════════════════
// MainActivity.kt — "Cruscotto" (first tab, launched by the splash). Layout of v6,
// style of v7 (preview/phone_v7.html, variant A): the dials and the regen telltale
// are the same ones Android Auto draws.
//
// Shows the live DpfRepository data as a Ford-style instrument cluster:
//   1. Soot + Load dials (0–320 %, 100 % = regeneration), red ST pointer
//   2. Round telltales: off when all is fine, lit amber / red like the real cluster
//   3. Regeneration message (what to do with the engine right now)
//   4. The Focus without a frame, on a ground line in the regen colour
//   5. DPF section with segmented bars, animated only with the engine on
//   6. Engine mini dials in one row: coolant, oil, boost, battery
//   7. Odometer, km since oil change, rail pressure
//
// Connection (chip, strip, sheets, picker, permissions, auto-connect) is handled
// by BaseTabActivity for every tab.
// ═══════════════════════════════════════════════════════════════════════════════

class MainActivity : BaseTabActivity() {

    override val tabIndex = 0

    private lateinit var b: ActivityMainBinding
    private val readValues = arrayOfNulls<TextView>(4)
    private val readCaps = arrayOfNulls<TextView>(4)
    private val tellIcons = mutableListOf<TelltaleView>()
    private val tellLabels = mutableListOf<TextView>()
    private val regenBadges = HashMap<Tone, Bitmap>()
    private lateinit var kvOdo: TextView
    private lateinit var kvOil: TextView
    private lateinit var kvRail: TextView
    private var lastData: DpfData = DpfData()
    private var ready = false

    companion object {
        /** The needle self-test runs once per app start, not on every tab switch. */
        private var sweptOnce = false
        private val TELLS = listOf(
            R.drawable.ic_tt_dpf to "DPF",
            R.drawable.ic_tt_engine to "Motore",
            R.drawable.ic_tt_batt to "Batt.",
            R.drawable.ic_tt_oil to "Olio",
            R.drawable.ic_tt_cool to "Acqua"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        configureDials()
        buildTelltales()
        buildDpfReadout()
        buildKv()

        lastData = DpfRepository.dpfData.value
        if (!sweptOnce) {
            sweptOnce = true
            val dials = listOf(b.dialSoot, b.dialLoad, b.dialCool, b.dialOil, b.dialBoost, b.dialVolt)
            var left = dials.size
            dials.forEach { d -> d.sweep { if (--left == 0) { ready = true; render(lastData) } } }
        } else {
            ready = true
        }
        render(lastData, animate = false)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                DpfRepository.dpfData.collect { d ->
                    lastData = d
                    render(d)
                }
            }
        }
    }

    override fun onTick() {
        renderUpdated(lastData)
        renderRegenMessage(lastData)
    }

    // ═════════════════════════════════════════════════════════════════════════
    // One-time setup
    // ═════════════════════════════════════════════════════════════════════════

    private fun configureDials() {
        // Big dials: numbers 0 / 100 / 200 / 300 on the long ticks, short ticks every 20 %
        val pctZones = listOf(Zone(0f, 100f, Tone.OK), Zone(100f, 200f, Tone.WARN), Zone(200f, 320f, Tone.BAD))
        val pctLabels = listOf(0f, 100f, 200f, 300f)
        b.dialSoot.configure(0f, 320f, 100f, 20f, pctLabels, "%", pctZones, big = true)
        b.dialLoad.configure(0f, 320f, 100f, 20f, pctLabels, "%", pctZones, big = true)
        // Mini dials: the same tick spacing as the Android Auto "Valori" dials
        b.dialCool.configure(40f, 130f, 15f, 7.5f, emptyList(), "°C",
            listOf(Zone(40f, 70f, Tone.COLD), Zone(70f, 80f, Tone.WARN), Zone(80f, 100f, Tone.OK), Zone(100f, 130f, Tone.BAD)))
        b.dialOil.configure(40f, 140f, 25f, 12.5f, emptyList(), "°C",
            listOf(Zone(40f, 110f, Tone.OK), Zone(110f, 125f, Tone.WARN), Zone(125f, 140f, Tone.BAD)))
        b.dialBoost.configure(0f, 2f, 0.5f, 0.25f, emptyList(), "bar",
            listOf(Zone(0f, 2f, Tone.INFO)))
        b.dialVolt.configure(10f, 16f, 1f, 0.5f, emptyList(), "V",
            listOf(Zone(10f, 12f, Tone.BAD), Zone(12f, 13.2f, Tone.WARN), Zone(13.2f, 15f, Tone.OK), Zone(15f, 16f, Tone.BAD)))
    }

    private fun buildTelltales() {
        TELLS.forEach { (icon, label) ->
            val tt = TelltaleView(this).apply { setIcon(icon) }
            val tv = TextView(this).apply {
                text = label.uppercase()
                textSize = 9.5f
                letterSpacing = 0.1f
                typeface = V6Type.medium
                setTextColor(TelltaleView.OFF_LABEL)
                gravity = Gravity.CENTER
            }
            val cell = Ui.vertical(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(tt, LinearLayout.LayoutParams(V6.dpi(this@MainActivity, 44f), V6.dpi(this@MainActivity, 44f)))
                addView(tv, Ui.lp(Ui.WRAP).apply { topMargin = V6.dpi(this@MainActivity, 6f) })
            }
            b.tellsRow.addView(cell, Ui.lp(0, Ui.WRAP, 1f))
            tellIcons += tt
            tellLabels += tv
        }
    }

    private fun buildDpfReadout() {
        val caps = listOf("EGT in", "Soot", "Load", "EGT out")
        caps.forEachIndexed { i, c ->
            if (i > 0) b.dpfRead.addView(View(this).apply { setBackgroundColor(V6.LINE) },
                LinearLayout.LayoutParams(V6.dpi(this, 1f), LinearLayout.LayoutParams.MATCH_PARENT))
            val cap = Ui.cap(this, c).apply { textSize = 9.5f; letterSpacing = 0.1f; gravity = Gravity.CENTER }
            val value = Ui.text(this, "--", 21f, V6.TX, V6Type.light).apply {
                gravity = Gravity.CENTER
                fontFeatureSettings = "tnum"
                maxLines = 1
            }
            val cell = Ui.vertical(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(V6.dpi(context, 4f), V6.dpi(context, 10f), V6.dpi(context, 4f), V6.dpi(context, 12f))
                addView(cap, Ui.lp())
                addView(value, Ui.lp().apply { topMargin = V6.dpi(context, 5f) })
            }
            b.dpfRead.addView(cell, Ui.lp(0, Ui.WRAP, 1f))
            readCaps[i] = cap
            readValues[i] = value
        }
    }

    private fun buildKv() {
        fun row(key: String, first: Boolean): TextView {
            if (!first) b.kvBox.addView(Ui.hLine(this))
            val v = Ui.text(this, "--", 14f, V6.TX, V6Type.medium).apply { fontFeatureSettings = "tnum" }
            b.kvBox.addView(Ui.horizontal(this).apply {
                setPadding(V6.dpi(context, 14f), V6.dpi(context, 12f), V6.dpi(context, 14f), V6.dpi(context, 12f))
                addView(Ui.text(context, key, 14f, V6.TX2), Ui.lp(0, Ui.WRAP, 1f))
                addView(v, Ui.lp(Ui.WRAP))
            })
            return v
        }
        kvOdo = row("Odometro ECU", true)
        kvOil = row("Dall'ultimo cambio olio", false)
        kvRail = row("Pressione rail", false)
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Rendering
    // ═════════════════════════════════════════════════════════════════════════

    /** Data kept from a connection that is no longer live. */
    private fun isStale(d: DpfData) = !d.bleConnected && d.sootPercentage >= 0f

    private fun render(d: DpfData, animate: Boolean = true) {
        if (!ready) return
        val stale = isStale(d)
        val running = V6.engineRunning(d) && !stale

        // 1. Dials
        dial(b.dialSoot, d.sootPercentage, V6.num(d.sootPercentage), PhoneThresholds.pct(d.sootPercentage), stale, animate)
        dial(b.dialLoad, d.loadPercentage, V6.num(d.loadPercentage), PhoneThresholds.pct(d.loadPercentage), stale, animate)
        dial(b.dialCool, d.coolantTempC, V6.num(d.coolantTempC), PhoneThresholds.coolant(d.coolantTempC), stale, animate)
        dial(b.dialOil, d.oilTempC, V6.num(d.oilTempC), PhoneThresholds.oil(d.oilTempC), stale, animate)
        val boost = V6.boostBar(d)
        dial(b.dialBoost, boost, V6.num(boost, 2), PhoneThresholds.plain(boost), stale, animate)
        dial(b.dialVolt, d.batteryVoltage, V6.num(d.batteryVoltage, 1),
            PhoneThresholds.battery(d.batteryVoltage, running), stale, animate)
        renderUpdated(d)

        // 2. Telltales: lit only when something needs attention, all off on stale data
        val dpfTone = when {
            d.regenStatus == RegenStatus.ACTIVE -> Tone.BAD
            d.regenStatus == RegenStatus.WARNING || d.sootPercentage >= 100f -> Tone.WARN
            else -> null
        }
        val battTone = PhoneThresholds.battery(d.batteryVoltage, running).takeIf { it == Tone.WARN || it == Tone.BAD }
        val oilTone = PhoneThresholds.oil(d.oilTempC).takeIf { it == Tone.WARN || it == Tone.BAD }
        val coolTone = PhoneThresholds.coolant(d.coolantTempC).takeIf { it == Tone.BAD }
        val tones = if (stale) List(TELLS.size) { null } else listOf(dpfTone, null, battTone, oilTone, coolTone)
        tones.forEachIndexed { i, t ->
            tellIcons[i].setTone(t)
            tellLabels[i].setTextColor(if (t == null) TelltaleView.OFF_LABEL else V6.color(t))
        }
        val lit = TELLS.indices.filter { tones[it] != null }.map { TELLS[it].second }
        b.tvTellsCap.text = when {
            stale -> "Dati fermi · spie non aggiornate"
            lit.isEmpty() -> "Nessuna spia accesa · tutto regolare"
            else -> "Spie accese: " + lit.joinToString(", ")
        }

        // 3. Regen message
        renderRegenMessage(d)

        // 4. The Focus: ground line in the regen colour, grey without fresh data
        b.carView.setTone(if (stale || noData(d)) Tone.MUTED else regenTone(d.regenStatus))

        // 5. DPF section
        val egtTone = PhoneThresholds.egt(d.egtCelsius)
        val egtOutTone = PhoneThresholds.egt(d.egtPostDpfC)
        b.dpfSection.update(
            d.sootPercentage, d.loadPercentage,
            PhoneThresholds.pct(d.sootPercentage), PhoneThresholds.pct(d.loadPercentage),
            egtTone, egtOutTone, d.egtCelsius,
            running, d.rpmValue, stale, d.regenStatus == RegenStatus.ACTIVE)
        b.tvExhHint.text = when {
            stale -> "dati fermi"
            !running -> "motore spento"
            d.regenStatus == RegenStatus.ACTIVE -> "combustione soot in corso"
            else -> "flusso gas · ${V6.num(d.rpmValue)} giri"
        }
        val dpTone = PhoneThresholds.deltaP(d.dpfDeltaPressureKpa)
        b.tvDpH.text = "ΔP ${V6.num(d.dpfDeltaPressureKpa, 2)} kPa"
        b.tvDpH.setTextColor(when {
            stale || dpTone == Tone.MUTED -> V6.STALE
            dpTone == Tone.OK -> V6.BLUE
            else -> V6.color(dpTone)
        })
        readout(0, V6.num(d.egtCelsius), "°C", egtTone, stale)
        readout(1, V6.num(d.sootPercentage), "%", PhoneThresholds.pct(d.sootPercentage), stale)
        readout(2, V6.num(d.loadPercentage), "%", PhoneThresholds.pct(d.loadPercentage), stale)
        readout(3, V6.num(d.egtPostDpfC), "°C", egtOutTone, stale)
        b.tvNextRegen.text = if (d.kmSinceLastRegen >= 0L) "~${V6.num(d.kmSinceLastRegen)} km" else "--"
        b.tvNextRegen.setTextColor(if (stale) V6.STALE else V6.TX)

        // 7. Key values
        kv(kvOdo, if (d.odometerKm > 0L) "${V6.num(d.odometerKm)} km" else "--", stale)
        kv(kvOil, if (d.kmSinceOilChange >= 0L) "${V6.num(d.kmSinceOilChange)} km" else "--", stale)
        val rail = V6.railBar(d)
        kv(kvRail, if (rail >= 0f) "${V6.num(rail)} bar" else "--", stale)
    }

    private fun dial(v: DialView, value: Float, text: String, tone: Tone, stale: Boolean, animate: Boolean) {
        val has = value >= 0f
        v.setValue(if (has) value else null, if (has) text else "--", if (stale || !has) Tone.MUTED else tone, animate)
    }

    private fun readout(i: Int, value: String, unit: String, tone: Tone, stale: Boolean) {
        val tv = readValues[i] ?: return
        val color = when {
            stale || value == "--" -> V6.STALE
            tone == Tone.WARN || tone == Tone.BAD -> V6.color(tone)
            else -> V6.TX
        }
        val s = SpannableStringBuilder(value)
        if (value != "--") {
            val start = s.length
            s.append(" ").append(unit)
            s.setSpan(RelativeSizeSpan(0.5f), start, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(ForegroundColorSpan(V6.TX3), start, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tv.text = s
        tv.setTextColor(color)
    }

    private fun kv(tv: TextView, text: String, stale: Boolean) {
        tv.text = text
        tv.setTextColor(if (stale || text == "--") V6.STALE else V6.TX)
    }

    private fun renderUpdated(d: DpfData) {
        val now = System.currentTimeMillis()
        b.tvUpdated.text = when {
            d.bleConnected -> "aggiornato " + ConnUi.ago(LiveHistory.lastLiveAtMs.takeIf { it > 0 } ?: now, now).let {
                if (it == "adesso") "ora" else it
            }
            isStale(d) && LiveHistory.lastLiveAtMs > 0 -> "dati non aggiornati · " + ConnUi.ago(LiveHistory.lastLiveAtMs, now)
            isStale(d) -> "dati non aggiornati"
            else -> "in attesa del dongle"
        }
    }

    /** Never had data in this session: nothing to show yet. */
    private fun noData(d: DpfData) = !d.bleConnected && d.sootPercentage < 0f

    private fun regenTone(s: RegenStatus): Tone = when (s) {
        RegenStatus.INACTIVE, RegenStatus.COMPLETED -> Tone.OK
        RegenStatus.WARNING -> Tone.WARN
        RegenStatus.ACTIVE -> Tone.BAD
    }

    private fun renderRegenMessage(d: DpfData) {
        val (title, sub) = when (d.regenStatus) {
            RegenStatus.INACTIVE -> "Inattiva" to "Puoi spegnere il motore"
            RegenStatus.WARNING -> "Possibile rigenerazione" to "Non spegnere il motore"
            RegenStatus.ACTIVE -> "Rigenerazione in corso" to "Non spegnere il motore"
            RegenStatus.COMPLETED -> "Completata" to "Puoi spegnere il motore"
        }
        val noData = noData(d)
        val stale = isStale(d)
        val shownTone = if (noData || stale) Tone.MUTED else regenTone(d.regenStatus)
        if (b.msgBox.tag != shownTone) {
            b.msgBox.tag = shownTone
            b.msgBox.background = msgBackground(shownTone)
            b.ivMsgIcon.setImageBitmap(regenBadge(shownTone))
        }
        b.tvMsgTitle.setTextColor(if (shownTone == Tone.BAD) V6.BAD_TEXT else V6.TX)
        b.tvMsgTitle.text = when {
            noData -> "Nessun dato"
            stale -> "Dongle offline"
            else -> title
        }
        b.tvMsgSub.text = when {
            noData -> "Collega il dongle per leggere lo stato del filtro"
            stale -> "Ultimo stato: " + title.lowercase(Locale.ITALY) +
                (LiveHistory.lastLiveAtMs.takeIf { it > 0L }?.let { ", " + ConnUi.ago(it, System.currentTimeMillis()) } ?: "")
            else -> sub
        }

        val r: Pair<String, String>? = if (noData || stale) null else when (d.regenStatus) {
            RegenStatus.ACTIVE -> LiveHistory.regenActiveSinceMs?.let { since ->
                val s = ((System.currentTimeMillis() - since) / 1000L).coerceAtLeast(0L)
                String.format(Locale.ITALY, "%02d:%02d", s / 60, s % 60) to "durata"
            }
            RegenStatus.WARNING ->
                if (d.egtCelsius >= 0f) "${V6.num(d.egtCelsius)}°" to "EGT ingresso" else null
            RegenStatus.COMPLETED -> LiveHistory.lastRegenSootDrop?.let { drop -> "−${V6.num(drop)}" to "punti soot" }
            RegenStatus.INACTIVE -> null
        }
        b.msgRight.visibility = if (r == null) View.GONE else View.VISIBLE
        if (r != null) { b.tvMsgRight.text = r.first; b.tvMsgRightCap.text = r.second }
    }

    /** Round FAP telltale on a dial face, the same image as the "Rigenerazione" tile in the car. */
    private fun regenBadge(tone: Tone): Bitmap =
        regenBadges.getOrPut(tone) { DashboardBitmaps.regenIcon(tone, V6.dpi(this, 58f)) }

    /** Graphite card whose left side fades in from the state colour (.msg in phone_v7.html). */
    private fun msgBackground(tone: Tone): Drawable {
        val r = V6.dp(this, 14f)
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(V6.P1, V6.P2)).apply {
            cornerRadius = r
            setStroke(V6.dpi(this@MainActivity, 1f), V6.LINE)
        }
        if (tone == Tone.MUTED) return base
        val c = V6.color(tone)
        val a = if (tone == Tone.BAD) 0x2B else 0x24
        val tint = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(
            ColorUtils.setAlphaComponent(c, a), ColorUtils.setAlphaComponent(c, a / 3), ColorUtils.setAlphaComponent(c, 0)
        )).apply { cornerRadius = r }
        return LayerDrawable(arrayOf<Drawable>(base, tint))
    }
}
