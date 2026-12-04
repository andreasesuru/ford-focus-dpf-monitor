package com.example.fordfocusdpfscan.ui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.car.Tone
import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.DpfRepository
import com.example.fordfocusdpfscan.ui.v6.LiveHistory
import com.example.fordfocusdpfscan.ui.v6.LiveHistory.Key
import com.example.fordfocusdpfscan.ui.v6.PhoneThresholds
import com.example.fordfocusdpfscan.ui.v6.SparklineView
import com.example.fordfocusdpfscan.ui.v6.TrendChartView
import com.example.fordfocusdpfscan.ui.v6.Ui
import com.example.fordfocusdpfscan.ui.v6.V6
import com.example.fordfocusdpfscan.ui.v6.V6Type
import kotlinx.coroutines.launch

// ═══════════════════════════════════════════════════════════════════════════════
// DiagnosticaActivity.kt — v6 "Diagnosi" tab.
//
//   Trend panel   last 5 minutes of one series (Soot / EGT in / ΔP / Giri) with
//                 its threshold, from LiveHistory (sampled every 2 s app-wide)
//   Sections      Filtro antiparticolato, Motore, Alimentazione: one row per
//                 live value with a short "what is normal" hint, a sparkline
//                 of the same 5 minutes, the value and a status square
// ═══════════════════════════════════════════════════════════════════════════════

class DiagnosticaActivity : BaseTabActivity() {

    override val tabIndex = 1

    private class Series(val name: String, val key: Key, val unit: String, val decimals: Int,
                         val lo: Float, val hi: Float, val color: Int, val threshold: Float?)

    private class Param(
        val name: String, val key: Key, val unit: String, val decimals: Int, val hint: String,
        /** Smallest vertical span of the sparkline, so noise does not look like a trend. */
        val minSpan: Float,
        val value: (DpfData) -> Float,
        val tone: (DpfData, Float) -> Tone
    )

    private class Row(val p: Param, val spark: SparklineView, val value: TextView, val square: View)

    private val series = listOf(
        Series("Soot", Key.SOOT, "%", 0, 0f, 320f, V6.OK, 100f),
        Series("EGT in", Key.EGT, "°C", 0, 0f, 700f, V6.WARN, 550f),
        Series("ΔP", Key.DP, "kPa", 2, 0f, 20f, V6.BLUE, 8f),
        Series("Giri", Key.RPM, "rpm", 0, 0f, 4000f, 0xFFB9C2CD.toInt(), null)
    )

    private val sections: List<Triple<String, String, List<Param>>> = listOf(
        Triple("Filtro antiparticolato", "valori live ECU", listOf(
            Param("Soot", Key.SOOT, "%", 0, "modello ECU · rigenera a 100", 10f, { it.sootPercentage }) { _, v -> PhoneThresholds.pct(v) },
            Param("Load", Key.LOAD, "%", 0, "sensore pressione · rigenera a 100", 10f, { it.loadPercentage }) { _, v -> PhoneThresholds.pct(v) },
            Param("Pressione differenziale", Key.DP, "kPa", 2, "idle ~0 · marcia 5–15", 2f, { it.dpfDeltaPressureKpa }) { _, v -> PhoneThresholds.deltaP(v) },
            Param("EGT ingresso", Key.EGT, "°C", 0, "normale < 500 · regen 600–700", 40f, { it.egtCelsius }) { _, v -> PhoneThresholds.egt(v) },
            Param("EGT uscita", Key.EGT_OUT, "°C", 0, "normale < 500", 40f, { it.egtPostDpfC }) { _, v -> PhoneThresholds.egt(v) }
        )),
        Triple("Motore", "OBD2 in tempo reale", listOf(
            Param("Regime", Key.RPM, "giri", 0, "minimo ~800 · normale 1.000–3.000", 400f, { it.rpmValue }) { _, v -> PhoneThresholds.plain(v) },
            Param("Velocità", Key.SPEED, "km/h", 0, "", 20f, { it.speedKmh }) { _, v -> PhoneThresholds.plain(v) },
            Param("Carico motore", Key.ELOAD, "%", 0, "normale < 60 · alto > 85", 20f, { it.engineLoadPct }) { _, v -> PhoneThresholds.engineLoad(v) },
            Param("Boost", Key.BOOST, "bar", 2, "normale 0–1,5", 0.4f, { V6.boostBar(it) }) { _, v -> PhoneThresholds.plain(v) },
            Param("Refrigerante", Key.COOL, "°C", 0, "freddo < 70 · ok 80–100 · alto > 100", 8f, { it.coolantTempC }) { _, v -> PhoneThresholds.coolant(v) },
            Param("Olio motore", Key.OIL, "°C", 0, "a caldo 90–110", 8f, { it.oilTempC }) { _, v -> PhoneThresholds.oil(v) }
        )),
        Triple("Alimentazione", "batteria, rail, aspirazione", listOf(
            Param("Tensione batteria", Key.VOLT, "V", 1, "motore acceso 13,8–14,4", 0.6f, { it.batteryVoltage }) { d, v ->
                PhoneThresholds.battery(v, V6.engineRunning(d))
            },
            Param("Pressione rail", Key.RAIL, "bar", 0, "idle ~290 · 1.600 giri ~410", 100f, { V6.railBar(it) }) { _, v -> PhoneThresholds.plain(v) },
            Param("Aria aspirata", Key.IAT, "°C", 0, "", 6f, { it.intakeAirTempC }) { _, v ->
                if (v == -1f) Tone.MUTED else Tone.INFO
            }
        ))
    )

    private lateinit var trendChart: TrendChartView
    private lateinit var trendValue: TextView
    private val chips = mutableListOf<TextView>()
    private val rows = mutableListOf<Row>()
    private var lastData = DpfData()

    companion object {
        /** Selected trend series, kept across tab switches. */
        private var selected = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diagnostica)
        trendChart = findViewById(R.id.trendChart)
        trendValue = findViewById(R.id.tvTrendValue)
        buildChips(findViewById(R.id.trendChips))
        buildSections(findViewById(R.id.diagBody))

        lastData = DpfRepository.dpfData.value
        renderAll(lastData)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                DpfRepository.dpfData.collect { d ->
                    lastData = d
                    renderValues(d)
                }
            }
        }
    }

    /** Charts follow the 2 s history; refreshing them every second is plenty. */
    override fun onTick() = renderCharts(lastData)

    // ═════════════════════════════════════════════════════════════════════════
    // Building
    // ═════════════════════════════════════════════════════════════════════════

    private fun buildChips(container: LinearLayout) {
        series.forEachIndexed { i, s ->
            val chip = Ui.text(this, s.name, 12f, V6.TX2, V6Type.medium).apply {
                setPadding(V6.dpi(context, 11f), V6.dpi(context, 6f), V6.dpi(context, 11f), V6.dpi(context, 6f))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selected = i
                    styleChips()
                    renderCharts(lastData)
                    renderTrendValue(lastData)
                }
            }
            container.addView(chip, Ui.lp(Ui.WRAP).apply { if (i > 0) marginStart = V6.dpi(this@DiagnosticaActivity, 6f) })
            chips += chip
        }
        styleChips()
    }

    private fun styleChips() {
        chips.forEachIndexed { i, c ->
            val on = i == selected
            c.setBackgroundResource(if (on) R.drawable.bg_seg_chip_on else R.drawable.bg_seg_chip)
            c.setTextColor(if (on) 0xFFFFFFFF.toInt() else V6.TX2)
        }
    }

    private fun buildSections(body: LinearLayout) {
        for ((title, sub, params) in sections) {
            body.addView(Ui.horizontal(this).apply {
                setPadding(V6.dpi(context, 2f), 0, V6.dpi(context, 2f), 0)
                addView(Ui.cap(context, title), Ui.lp(0, Ui.WRAP, 1f))
                addView(Ui.text(context, sub, 11f, V6.TX3), Ui.lp(Ui.WRAP))
            }, Ui.lp().apply { topMargin = V6.dpi(this@DiagnosticaActivity, 20f); bottomMargin = V6.dpi(this@DiagnosticaActivity, 8f) })

            val panel = Ui.vertical(this).apply { setBackgroundResource(R.drawable.bg_card) }
            params.forEachIndexed { i, p ->
                if (i > 0) panel.addView(Ui.hLine(this))
                panel.addView(buildRow(p))
            }
            body.addView(panel)
        }
    }

    private fun buildRow(p: Param): View {
        val ctx = this
        val spark = SparklineView(ctx)
        val value = Ui.text(ctx, "--", 18f, V6.TX).apply {
            gravity = Gravity.END
            fontFeatureSettings = "tnum"
            maxLines = 1
        }
        val square = View(ctx).apply {
            background = GradientDrawable().apply { cornerRadius = V6.dp(ctx, 2f); setColor(V6.LINE2) }
        }
        val row = Ui.horizontal(ctx).apply {
            setPadding(V6.dpi(ctx, 14f), V6.dpi(ctx, 10f), V6.dpi(ctx, 14f), V6.dpi(ctx, 10f))
            addView(Ui.vertical(ctx).apply {
                addView(Ui.text(ctx, p.name, 14f, V6.TX, V6Type.medium))
                addView(Ui.text(ctx, p.hint.ifEmpty { " " }, 11f, V6.TX3), Ui.lp().apply { topMargin = V6.dpi(ctx, 3f) })
            }, Ui.lp(0, Ui.WRAP, 1f))
            addView(spark, LinearLayout.LayoutParams(V6.dpi(ctx, 64f), V6.dpi(ctx, 22f)).apply { marginStart = V6.dpi(ctx, 10f) })
            addView(value, LinearLayout.LayoutParams(V6.dpi(ctx, 90f), Ui.WRAP).apply { marginStart = V6.dpi(ctx, 6f) })
            addView(square, LinearLayout.LayoutParams(V6.dpi(ctx, 7f), V6.dpi(ctx, 7f)).apply { marginStart = V6.dpi(ctx, 10f) })
        }
        rows += Row(p, spark, value, square)
        return row
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Rendering
    // ═════════════════════════════════════════════════════════════════════════

    private fun renderAll(d: DpfData) {
        renderValues(d)
        renderCharts(d)
    }

    private fun stale(d: DpfData) = !d.bleConnected

    private fun renderValues(d: DpfData) {
        val stale = stale(d)
        for (r in rows) {
            val v = r.p.value(d)
            val missing = if (r.p.key == Key.IAT) v == -1f else v < 0f
            val text = if (missing) "--" else V6.num(v, r.p.decimals, allowNegative = true)
            val s = SpannableStringBuilder(text)
            if (!missing) {
                val start = s.length
                s.append(" ").append(r.p.unit)
                s.setSpan(RelativeSizeSpan(11f / 18f), start, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                s.setSpan(ForegroundColorSpan(V6.TX3), start, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            r.value.text = s
            r.value.setTextColor(if (stale || missing) V6.STALE else V6.TX)
            val tone = if (missing) Tone.MUTED else r.p.tone(d, v)
            (r.square.background as? GradientDrawable)?.setColor(squareColor(tone, stale))
        }
        renderTrendValue(d)
    }

    private fun renderTrendValue(d: DpfData) {
        val s = series[selected]
        val v = when (s.key) {
            Key.SOOT -> d.sootPercentage
            Key.EGT -> d.egtCelsius
            Key.DP -> d.dpfDeltaPressureKpa
            else -> d.rpmValue
        }
        trendValue.text = if (v < 0f) "--" else "${V6.num(v, s.decimals)} ${s.unit}"
        trendValue.setTextColor(if (stale(d) || v < 0f) V6.STALE else V6.TX2)
    }

    private fun renderCharts(d: DpfData) {
        val s = series[selected]
        trendChart.set(LiveHistory.series(s.key), s.lo, s.hi, s.color, s.threshold, s.decimals)
        val stale = stale(d)
        for (r in rows) {
            val data = LiveHistory.series(r.p.key)
            var lo = Float.MAX_VALUE
            var hi = -Float.MAX_VALUE
            for (x in data) if (!x.isNaN()) { if (x < lo) lo = x; if (x > hi) hi = x }
            if (lo > hi) { r.spark.set(FloatArray(0), 0f, 1f, V6.LINE2); continue }
            if (hi - lo < r.p.minSpan) {
                val mid = (hi + lo) / 2f
                lo = mid - r.p.minSpan / 2f
                hi = mid + r.p.minSpan / 2f
            }
            val v = r.p.value(d)
            val tone = r.p.tone(d, v)
            r.spark.set(data, lo, hi, if (stale) V6.STALE else sparkColor(tone))
        }
    }

    private fun squareColor(t: Tone, stale: Boolean): Int = when {
        stale -> V6.LINE2
        t == Tone.INFO || t == Tone.MUTED -> V6.LINE2
        else -> V6.color(t)
    }

    private fun sparkColor(t: Tone): Int = when (t) {
        Tone.INFO, Tone.MUTED -> 0xFF7C8998.toInt()
        else -> V6.color(t)
    }
}
