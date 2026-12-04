package com.example.fordfocusdpfscan.ui

import android.content.Intent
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
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.car.Tone
import com.example.fordfocusdpfscan.data.RegenHistoryRepository
import com.example.fordfocusdpfscan.data.db.RegenSession
import com.example.fordfocusdpfscan.ui.v6.BeforeAfterChartView
import com.example.fordfocusdpfscan.ui.v6.SessionChartView
import com.example.fordfocusdpfscan.ui.v6.Ui
import com.example.fordfocusdpfscan.ui.v6.V6
import com.example.fordfocusdpfscan.ui.v6.V6Type
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.exp

// ═══════════════════════════════════════════════════════════════════════════════
// HistoryActivity.kt — v6 "Storico" tab.
//
//   Stats            total, completed, average duration, average soot reduction
//   Export           HTML report for the mechanic (share sheet)
//   Before / after   soot before and after the last 5 regenerations
//   DPF health       average km between regenerations (Buona / Corta / Frequente)
//   Sessions         one row per regeneration with its soot + EGT curve
//
// While the database is empty, sample sessions are shown and labelled as such.
// ═══════════════════════════════════════════════════════════════════════════════

class HistoryActivity : BaseTabActivity() {

    override val tabIndex = 2

    private lateinit var historyRepo: RegenHistoryRepository
    private lateinit var statValues: List<TextView>
    private lateinit var chart: BeforeAfterChartView
    private lateinit var list: LinearLayout
    private val dateFmt = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.ITALY)

    private companion object {
        const val MAX_ROWS = 30
    }

    // ── Sample sessions shown while the DB is empty (newest first, like the DAO) ──
    private val mockSessions: List<RegenSession> by lazy {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        listOf(
            RegenSession(
                id = -4, startTimestamp = now - 14 * day, endTimestamp = now - 14 * day + 21 * 60_000,
                preOdometerKm = 154_020, preSootPct = 68f, preLoadPct = 66f,
                preDeltaPKpa = 13.6f, preEgtC = 203f, preCoolantC = 90f,
                peakEgtC = 652f, peakDeltaPKpa = 19.1f,
                postSootPct = 17f, postLoadPct = 13f, postOdometerKm = 154_046,
                postEgtC = 321f, postCoolantC = 92f,
                durationMinutes = 21, regenType = "ACTIVE", result = "COMPLETED"
            ),
            RegenSession(
                id = -3, startTimestamp = now - 28 * day, endTimestamp = now - 28 * day + 9 * 60_000,
                preOdometerKm = 152_944, preSootPct = 58f, preLoadPct = 54f,
                preDeltaPKpa = 9.1f, preEgtC = 176f, preCoolantC = 84f,
                peakEgtC = 447f, peakDeltaPKpa = 11.3f,
                postSootPct = null, postLoadPct = null, postOdometerKm = null,
                postEgtC = null, postCoolantC = null,
                durationMinutes = 9, regenType = "WARNING", result = "INTERRUPTED"
            ),
            RegenSession(
                id = -2, startTimestamp = now - 55 * day, endTimestamp = now - 55 * day + 26 * 60_000,
                preOdometerKm = 152_108, preSootPct = 72f, preLoadPct = 69f,
                preDeltaPKpa = 10.8f, preEgtC = 211f, preCoolantC = 88f,
                peakEgtC = 683f, peakDeltaPKpa = 16.5f,
                postSootPct = 18f, postLoadPct = 14f, postOdometerKm = 152_127,
                postEgtC = 298f, postCoolantC = 90f,
                durationMinutes = 26, regenType = "ACTIVE", result = "COMPLETED"
            ),
            RegenSession(
                id = -1, startTimestamp = now - 90 * day, endTimestamp = now - 90 * day + 24 * 60_000,
                preOdometerKm = 151_340, preSootPct = 65f, preLoadPct = 61f,
                preDeltaPKpa = 12.4f, preEgtC = 198f, preCoolantC = 87f,
                peakEgtC = 671f, peakDeltaPKpa = 18.2f,
                postSootPct = 12f, postLoadPct = 9f, postOdometerKm = 151_358,
                postEgtC = 312f, postCoolantC = 91f,
                durationMinutes = 24, regenType = "ACTIVE", result = "COMPLETED"
            )
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)

        historyRepo = RegenHistoryRepository(this)
        chart = findViewById(R.id.chartBeforeAfter)
        list = findViewById(R.id.sessionsList)
        statValues = buildStats(findViewById(R.id.layoutStats))
        buildLegend(findViewById(R.id.legend))
        findViewById<View>(R.id.btnExport).setOnClickListener { exportReport() }

        lifecycleScope.launch {
            historyRepo.sessions.collectLatest { sessions ->
                val mock = sessions.isEmpty()
                val shown = if (mock) mockSessions else sessions
                findViewById<View>(R.id.tvMockBanner).visibility = if (mock) View.VISIBLE else View.GONE
                findViewById<TextView>(R.id.tvSessionsSub).text =
                    if (mock) "dati di esempio" else if (sessions.size == 1) "1 registrata" else "${sessions.size} registrate"
                updateStats(shown)
                updateChart(shown)
                updateHealth(shown)
                renderSessions(shown, mock)
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Stats + legend
    // ═════════════════════════════════════════════════════════════════════════

    private fun buildStats(row: LinearLayout): List<TextView> {
        val labels = listOf("Totali", "Complete", "Durata", "Soot medio")
        return labels.mapIndexed { i, l ->
            if (i > 0) row.addView(View(this).apply { setBackgroundColor(V6.LINE) },
                LinearLayout.LayoutParams(V6.dpi(this, 1f), LinearLayout.LayoutParams.MATCH_PARENT))
            val value = Ui.text(this, "--", 20f, V6.TX, V6Type.light).apply {
                gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; maxLines = 1
            }
            row.addView(Ui.vertical(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(V6.dpi(context, 4f), V6.dpi(context, 12f), V6.dpi(context, 4f), V6.dpi(context, 12f))
                addView(value, Ui.lp())
                addView(Ui.cap(context, l).apply { textSize = 10f; letterSpacing = 0.08f; gravity = Gravity.CENTER },
                    Ui.lp().apply { topMargin = V6.dpi(context, 5f) })
            }, Ui.lp(0, Ui.WRAP, 1f))
            value
        }
    }

    private fun buildLegend(row: LinearLayout) {
        listOf("Prima" to V6.BAD, "Dopo" to V6.OK).forEachIndexed { i, (label, color) ->
            row.addView(View(this).apply {
                background = GradientDrawable().apply { cornerRadius = V6.dp(context, 2f); setColor(color) }
            }, LinearLayout.LayoutParams(V6.dpi(this, 9f), V6.dpi(this, 9f)).apply {
                if (i > 0) marginStart = V6.dpi(this@HistoryActivity, 16f)
            })
            row.addView(Ui.text(this, label, 11.5f, V6.TX2), Ui.lp(Ui.WRAP).apply { marginStart = V6.dpi(this@HistoryActivity, 6f) })
        }
    }

    private fun small(value: String, unit: String): CharSequence {
        val s = SpannableStringBuilder(value)
        if (value != "--") {
            val start = s.length
            s.append(" ").append(unit)
            s.setSpan(RelativeSizeSpan(0.55f), start, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(ForegroundColorSpan(V6.TX3), start, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return s
    }

    private fun updateStats(sessions: List<RegenSession>) {
        val completed = sessions.count { it.result == "COMPLETED" || it.result == "ENDED_NATURAL" }
        val durations = sessions.mapNotNull { it.durationMinutes }
        val reductions = sessions.filter { it.preSootPct > 0f && it.postSootPct != null }
            .map { (it.preSootPct - it.postSootPct!!) / it.preSootPct * 100f }
        statValues[0].text = sessions.size.toString()
        statValues[1].text = completed.toString()
        statValues[2].text = if (durations.isEmpty()) "--" else small(durations.average().toInt().toString(), "min")
        statValues[3].text = if (reductions.isEmpty()) "--" else small("−${V6.num(reductions.average().toFloat())}", "%")
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Before / after chart + health
    // ═════════════════════════════════════════════════════════════════════════

    private fun updateChart(sessions: List<RegenSession>) {
        val total = sessions.size
        val bars = sessions.mapIndexedNotNull { i, s ->
            val post = s.postSootPct
            if (s.preSootPct < 0f || post == null) null
            else BeforeAfterChartView.Bar("#${total - i}", s.preSootPct, post)
        }.take(5).reversed()                       // newest 5, oldest on the left
        findViewById<View>(R.id.cardSootChart).visibility = if (bars.isEmpty()) View.GONE else View.VISIBLE
        chart.set(bars)
    }

    private fun updateHealth(sessions: List<RegenSession>) {
        // Newest first: the gap between adjacent odometer readings is the distance
        // driven between two regens. A shrinking gap means it regenerates more often.
        val odos = sessions.mapNotNull { it.preOdometerKm.takeIf { km -> km >= 0 } }
        val intervals = odos.zipWithNext { newer, older -> newer - older }.filter { it in 1..5000 }
        val tvValue = findViewById<TextView>(R.id.tvRegenInterval)
        val tag = findViewById<TextView>(R.id.tvHealthTag)
        if (intervals.isEmpty()) {
            tvValue.text = "--"
            tag.text = "servono 2 regen"
            styleTag(tag, Tone.MUTED)
            return
        }
        val avg = intervals.average().toLong()
        val v = SpannableStringBuilder(V6.num(avg))
        val start = v.length
        v.append(" km")
        v.setSpan(RelativeSizeSpan(0.5f), start, v.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        v.setSpan(ForegroundColorSpan(V6.TX3), start, v.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        tvValue.text = v
        val (label, tone) = when {
            avg >= 400 -> "Buona" to Tone.OK
            avg >= 250 -> "Corta" to Tone.WARN
            else -> "Frequente" to Tone.BAD
        }
        tag.text = label
        styleTag(tag, tone)
    }

    private fun styleTag(tag: TextView, tone: Tone) {
        tag.setTextColor(if (tone == Tone.MUTED) V6.TX3 else V6.color(tone))
        tag.background = GradientDrawable().apply {
            cornerRadius = V6.dp(this@HistoryActivity, 4f)
            setColor(if (tone == Tone.MUTED) V6.LINE else V6.tint(tone))
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Sessions
    // ═════════════════════════════════════════════════════════════════════════

    private fun renderSessions(sessions: List<RegenSession>, mock: Boolean) {
        list.removeAllViews()
        val total = sessions.size
        sessions.take(MAX_ROWS).forEachIndexed { i, s ->
            if (i > 0) list.addView(Ui.hLine(this))
            list.addView(sessionRow(s, total - i, mock))
        }
        if (total > MAX_ROWS) {
            list.addView(Ui.hLine(this))
            list.addView(Ui.text(this, "Le ${total - MAX_ROWS} sessioni più vecchie sono nel report esportato", 12f, V6.TX3).apply {
                gravity = Gravity.CENTER
                setPadding(V6.dpi(context, 14f), V6.dpi(context, 12f), V6.dpi(context, 14f), V6.dpi(context, 12f))
            })
        }
    }

    private fun sessionRow(s: RegenSession, n: Int, mock: Boolean): View {
        val ctx = this
        val root = Ui.vertical(ctx).apply {
            setPadding(V6.dpi(ctx, 14f), V6.dpi(ctx, 12f), V6.dpi(ctx, 14f), V6.dpi(ctx, 12f))
        }
        val (resultText, resultColor) = when (s.result) {
            "COMPLETED" -> "Completata" to V6.OK
            "ENDED_NATURAL" -> "Terminata" to V6.OK
            "INTERRUPTED" -> "Interrotta" to V6.WARN
            "IN_PROGRESS" -> "In corso" to V6.BLUE
            else -> s.result to V6.TX3
        }
        root.addView(Ui.horizontal(ctx, Gravity.CENTER_VERTICAL).apply {
            addView(Ui.text(ctx, "#$n · ${dateFmt.format(Date(s.startTimestamp))}", 14.5f, V6.TX, V6Type.medium).apply { maxLines = 1 },
                Ui.lp(0, Ui.WRAP, 1f))
            addView(Ui.text(ctx, resultText.uppercase(), 11f, resultColor, V6Type.medium).apply { letterSpacing = 0.08f })
        })
        val odo = if (s.preOdometerKm >= 0) "${V6.num(s.preOdometerKm)} km" else "km --"
        val dur = s.durationMinutes?.let { "$it min" } ?: "durata --"
        root.addView(Ui.text(ctx, "$odo · $dur · rilevata dalla temperatura", 12f, V6.TX2),
            Ui.lp().apply { topMargin = V6.dpi(ctx, 4f) })

        val sessionChart = SessionChartView(ctx).apply { visibility = View.GONE }
        root.addView(sessionChart, Ui.lp().apply { topMargin = V6.dpi(ctx, 8f) })
        val minutes = (s.durationMinutes ?: 0).coerceAtLeast(1)
        if (mock) {
            showSynthetic(sessionChart, s, minutes)
        } else {
            lifecycleScope.launch {
                val pts = try { historyRepo.dataPoints(s.id) } catch (_: Exception) { emptyList() }
                if (pts.size >= 2) {
                    val t0 = pts.first().elapsedSeconds.toFloat()
                    val span = (pts.last().elapsedSeconds - pts.first().elapsedSeconds).toFloat().coerceAtLeast(1f)
                    sessionChart.set(
                        FloatArray(pts.size) { (pts[it].elapsedSeconds - t0) / span },
                        FloatArray(pts.size) { pts[it].sootPct },
                        FloatArray(pts.size) { pts[it].egtC },
                        ((span / 60f).toInt()).coerceAtLeast(1))
                    sessionChart.visibility = View.VISIBLE
                }
            }
        }

        val sootTxt = when {
            s.preSootPct < 0f -> "--"
            s.postSootPct != null -> "${V6.num(s.preSootPct)} → ${V6.num(s.postSootPct)} %"
            else -> "${V6.num(s.preSootPct)} % → --"
        }
        val footer = Ui.horizontal(ctx, Gravity.TOP)
        listOf(
            Triple("Soot", sootTxt, 1.2f),
            Triple("EGT picco", if (s.peakEgtC > 0f) "${V6.num(s.peakEgtC)} °C" else "--", 1f),
            Triple("Coolant", if (s.preCoolantC >= 0f) "${V6.num(s.preCoolantC)} °C" else "--", 1f)
        ).forEachIndexed { i, (cap, value, w) ->
            footer.addView(Ui.vertical(ctx).apply {
                addView(Ui.cap(ctx, cap).apply { textSize = 10f; letterSpacing = 0.08f })
                addView(Ui.text(ctx, value, 14f, V6.TX, V6Type.medium).apply { fontFeatureSettings = "tnum"; maxLines = 1 },
                    Ui.lp().apply { topMargin = V6.dpi(ctx, 3f) })
            }, Ui.lp(0, Ui.WRAP, w).apply { if (i > 0) marginStart = V6.dpi(ctx, 8f) })
        }
        root.addView(footer, Ui.lp().apply { topMargin = V6.dpi(ctx, 9f) })

        if (s.result == "INTERRUPTED") {
            root.addView(Ui.text(ctx,
                "Interrotta: il soot non è sceso. Alla prossima, se puoi, guida 15–20 minuti a velocità costante.",
                12f, V6.WARN).apply { setLineSpacing(0f, 1.2f) },
                Ui.lp().apply { topMargin = V6.dpi(ctx, 8f) })
        }
        return root
    }

    /** Plausible curve for the sample sessions (same shape as the prototype). */
    private fun showSynthetic(view: SessionChartView, s: RegenSession, minutes: Int) {
        val n = 28
        var seed = (s.id * -9301L + 49297L) % 233280L
        fun rnd(): Float { seed = (seed * 9301L + 49297L) % 233280L; return seed / 233280f }
        val a = s.preSootPct
        val b = s.postSootPct ?: (a * 0.92f)
        val peak = s.peakEgtC
        val t = FloatArray(n) { it / (n - 1f) }
        val soot = FloatArray(n) { i ->
            val x = t[i]
            a - (a - b) * (1f - exp(-3.2f * x)) / (1f - exp(-3.2f)) + (rnd() - 0.5f) * 1.4f
        }
        val egt = FloatArray(n) { i ->
            val x = t[i]
            val ramp = minOf(1f, x / 0.18f)
            val fall = if (x > 0.82f) 1f - (x - 0.82f) / 0.18f * 0.45f else 1f
            220f + (peak - 220f) * ramp * fall + (rnd() - 0.5f) * 14f
        }
        view.set(t, soot, egt, minutes)
        view.visibility = View.VISIBLE
    }

    // ═════════════════════════════════════════════════════════════════════════
    // HTML export + share
    // ═════════════════════════════════════════════════════════════════════════

    private fun exportReport() {
        lifecycleScope.launch {
            try {
                val html = historyRepo.generateHtmlReport()
                val fileName = "DPF_Report_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.ITALY).format(Date())}.html"
                val file = File(cacheDir, fileName)
                file.writeText(html, Charsets.UTF_8)
                val uri = FileProvider.getUriForFile(this@HistoryActivity, "${packageName}.provider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/html"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "Report DPF, Ford Focus 1.5 TDCi")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "Invia report al meccanico"))
            } catch (e: Exception) {
                Toast.makeText(this@HistoryActivity, "Errore export: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
