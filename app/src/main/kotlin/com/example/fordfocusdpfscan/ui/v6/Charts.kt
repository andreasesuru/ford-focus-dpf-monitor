package com.example.fordfocusdpfscan.ui.v6

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.ceil

// ═══════════════════════════════════════════════════════════════════════════════
// Charts.kt — the small v6 charts, drawn by hand on fixed design grids
// (same numbers as the prototype) and scaled to the view width.
//   SparklineView        Diagnosis rows, 64 × 22
//   TrendChartView       Diagnosis "Andamento · ultimi 5 minuti", 340 × 140
//   BeforeAfterChartView Storico "Soot prima / dopo", 340 × 150
//   SessionChartView     Storico, one regen session (soot + EGT), 340 × 84
//   ScaleBarView         Servizi, km used of the interval with a marker
// NaN in a series = no sample: the line breaks there.
// ═══════════════════════════════════════════════════════════════════════════════

private fun alpha(color: Int, a: Float): Int = (color and 0x00FFFFFF) or ((a * 255).toInt() shl 24)

/** Builds a polyline over the non-NaN points; returns the number of points used. */
private fun polyline(path: Path, xs: FloatArray, ys: FloatArray): Int {
    path.reset()
    var drawing = false
    var n = 0
    for (i in xs.indices) {
        if (ys[i].isNaN()) { drawing = false; continue }
        if (!drawing) path.moveTo(xs[i], ys[i]) else path.lineTo(xs[i], ys[i])
        drawing = true; n++
    }
    return n
}

// ─────────────────────────────────────────────────────────────────────────────

class SparklineView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private var data = FloatArray(0)
    private var lo = 0f
    private var hi = 1f
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    fun set(series: FloatArray, lo: Float, hi: Float, color: Int) {
        data = series; this.lo = lo; this.hi = hi
        paint.color = alpha(color, 0.9f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (data.size < 2 || width == 0) return
        val s = width / 64f
        canvas.save(); canvas.scale(s, s)
        paint.strokeWidth = 1.5f
        val n = LiveHistory.CAPACITY
        val off = n - data.size
        val xs = FloatArray(data.size) { i -> (i + off) / (n - 1f) * 64f }
        val ys = FloatArray(data.size) { i ->
            val v = data[i]; if (v.isNaN()) Float.NaN else 22f - 2f - ((v.coerceIn(lo, hi) - lo) / (hi - lo)) * 18f
        }
        if (polyline(path, xs, ys) >= 2) canvas.drawPath(path, paint)
        canvas.restore()
    }
}

// ─────────────────────────────────────────────────────────────────────────────

class TrendChartView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private var data = FloatArray(0)
    private var lo = 0f
    private var hi = 1f
    private var color = V6.OK
    private var threshold: Float? = null
    private var decimals = 0
    private val line = Path()
    private val area = Path()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9.5f; color = V6.TX3; fontFeatureSettings = "tnum" }

    fun set(series: FloatArray, lo: Float, hi: Float, color: Int, threshold: Float?, decimals: Int = 0) {
        data = series; this.lo = lo; this.hi = hi; this.color = color; this.threshold = threshold; this.decimals = decimals
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 140f / 340f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val W = 340f; val H = 140f; val pl = 32f; val pb = 18f; val pt = 8f
        val s = width / W
        canvas.save(); canvas.scale(s, s)
        fun y(v: Float) = pt + (H - pt - pb) * (1f - (v.coerceIn(lo, hi) - lo) / (hi - lo))

        // Grid + y labels
        stroke.pathEffect = null; stroke.strokeWidth = 1f; stroke.color = 0xFF1D242D.toInt()
        text.textAlign = Paint.Align.RIGHT; text.color = V6.TX3
        for (i in 0..4) {
            val v = lo + (hi - lo) * i / 4f
            val yy = y(v)
            canvas.drawLine(pl, yy, W - 6f, yy, stroke)
            canvas.drawText(V6.num(v, if (hi - lo < 5f) 1 else 0), pl - 6f, yy + 3.5f, text)
        }
        // Threshold
        threshold?.let { th ->
            stroke.color = alpha(V6.WARN, 0.7f)
            stroke.pathEffect = DashPathEffect(floatArrayOf(4f, 4f), 0f)
            canvas.drawLine(pl, y(th), W - 6f, y(th), stroke)
            stroke.pathEffect = null
            text.color = V6.WARN; text.textSize = 9f
            canvas.drawText("soglia ${V6.num(th, 0)}", W - 8f, y(th) - 4f, text)
            text.textSize = 9.5f
        }
        // X labels
        text.color = V6.TX3
        text.textAlign = Paint.Align.LEFT; canvas.drawText("−5 min", pl, H - 4f, text)
        text.textAlign = Paint.Align.CENTER; canvas.drawText("−2:30", (W + pl) / 2f, H - 4f, text)
        text.textAlign = Paint.Align.RIGHT; canvas.drawText("ora", W - 6f, H - 4f, text)

        // Series: samples fill in from the right as the 5-minute window builds up
        val n = LiveHistory.CAPACITY
        val off = n - data.size
        val xs = FloatArray(data.size) { i -> pl + (W - pl - 6f) * (i + off) / (n - 1f) }
        val ys = FloatArray(data.size) { i -> if (data[i].isNaN()) Float.NaN else y(data[i]) }
        val used = polyline(line, xs, ys)
        if (used >= 2) {
            // Area under the line (over the valid points)
            area.reset()
            var first = -1; var last = -1
            for (i in xs.indices) if (!ys[i].isNaN()) { if (first < 0) { first = i; area.moveTo(xs[i], H - pb) }; area.lineTo(xs[i], ys[i]); last = i }
            area.lineTo(xs[last], H - pb); area.close()
            fill.shader = LinearGradient(0f, pt, 0f, H - pb, alpha(color, 0.28f), alpha(color, 0f), Shader.TileMode.CLAMP)
            canvas.drawPath(area, fill)
            fill.shader = null
            stroke.color = color; stroke.strokeWidth = 1.8f
            canvas.drawPath(line, stroke)
            fill.color = color
            canvas.drawCircle(xs[last], ys[last], 3.4f, fill)
        } else {
            text.textAlign = Paint.Align.CENTER; text.color = V6.TX3; text.textSize = 11f
            canvas.drawText("In attesa dei dati live dal dongle", (W + pl) / 2f, (H - pb) / 2f + 4f, text)
            text.textSize = 9.5f
        }
        canvas.restore()
    }
}

// ─────────────────────────────────────────────────────────────────────────────

class BeforeAfterChartView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    data class Bar(val label: String, val before: Float, val after: Float)

    private var bars: List<Bar> = emptyList()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f; color = 0xFF1D242D.toInt() }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    private val r = RectF()

    fun set(bars: List<Bar>) { this.bars = bars; invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 150f / 340f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val W = 340f; val H = 150f; val pl = 28f; val pb = 20f; val pt = 8f
        val s = width / W
        canvas.save(); canvas.scale(s, s)
        val top = maxOf(80f, ceil((bars.maxOfOrNull { maxOf(it.before, it.after) } ?: 80f) / 20f) * 20f)
        fun y(v: Float) = pt + (H - pt - pb) * (1f - v.coerceIn(0f, top) / top)
        text.textSize = 9.5f; text.color = V6.TX3; text.textAlign = Paint.Align.RIGHT
        var g = 0f
        while (g <= top + 0.1f) {
            canvas.drawLine(pl, y(g), W - 4f, y(g), line)
            canvas.drawText(V6.num(g, 0), pl - 6f, y(g) + 3.5f, text)
            g += 20f
        }
        if (bars.isEmpty()) { canvas.restore(); return }
        val gap = (W - pl - 6f) / bars.size
        val bw = minOf(17f, gap / 2f - 4f)
        text.textAlign = Paint.Align.CENTER
        bars.forEachIndexed { i, b ->
            val cx = pl + gap * i + gap / 2f
            p.color = alpha(V6.BAD, 0.9f)
            r.set(cx - bw - 2f, y(b.before), cx - 2f, H - pb); canvas.drawRoundRect(r, 2.5f, 2.5f, p)
            p.color = V6.OK
            r.set(cx + 2f, y(b.after), cx + 2f + bw, H - pb); canvas.drawRoundRect(r, 2.5f, 2.5f, p)
            text.textSize = 9f; text.color = V6.TX2
            canvas.drawText(V6.num(b.before, 0), cx - bw / 2f - 2f, y(b.before) - 4f, text)
            canvas.drawText(V6.num(b.after, 0), cx + bw / 2f + 2f, y(b.after) - 4f, text)
            text.textSize = 10f
            canvas.drawText(b.label, cx, H - 6f, text)
        }
        canvas.restore()
    }
}

// ─────────────────────────────────────────────────────────────────────────────

class SessionChartView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private var t = FloatArray(0)       // 0..1 time fraction
    private var soot = FloatArray(0)
    private var egt = FloatArray(0)
    private var caption = ""
    private val path = Path()
    private val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = V6.TX3 }

    fun set(time: FloatArray, soot: FloatArray, egt: FloatArray, minutes: Int) {
        t = time; this.soot = soot; this.egt = egt
        caption = "soot % (verde) · EGT °C (ambra) · 0–$minutes min"
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 84f / 340f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || t.size < 2) return
        val W = 340f; val H = 84f; val pl = 4f; val pr = 4f
        val s = width / W
        canvas.save(); canvas.scale(s, s)
        fun xs(f: Float) = pl + (W - pl - pr) * f
        fun ys(v: Float) = H - 6f - (v.coerceIn(0f, 100f) / 100f) * (H - 14f)
        fun ye(v: Float) = H - 6f - ((v.coerceIn(150f, 750f) - 150f) / 600f) * (H - 14f)
        st.pathEffect = DashPathEffect(floatArrayOf(3f, 4f), 0f)
        st.strokeWidth = 1f; st.color = alpha(V6.WARN, 0.45f)
        canvas.drawLine(pl, ye(550f), W - pr, ye(550f), st)
        st.pathEffect = null
        val x = FloatArray(t.size) { xs(t[it]) }
        if (polyline(path, x, FloatArray(egt.size) { if (egt[it] < 0f) Float.NaN else ye(egt[it]) }) >= 2) {
            st.strokeWidth = 1.6f; st.color = alpha(V6.WARN, 0.9f); canvas.drawPath(path, st)
        }
        if (polyline(path, x, FloatArray(soot.size) { if (soot[it] < 0f) Float.NaN else ys(soot[it]) }) >= 2) {
            st.strokeWidth = 2f; st.color = V6.OK; canvas.drawPath(path, st)
        }
        canvas.drawText(caption, pl, 10f, text)
        canvas.restore()
    }
}

// ─────────────────────────────────────────────────────────────────────────────

class ScaleBarView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private var frac = 0f
    private var color = V6.OK
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    fun set(fraction: Float, color: Int) { frac = fraction.coerceIn(0f, 1f); this.color = color; invalidate() }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), V6.dpi(context, 12f))
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val cy = height / 2f
        val half = 3f * d
        p.color = V6.LINE
        r.set(0f, cy - half, width.toFloat(), cy + half); canvas.drawRoundRect(r, half, half, p)
        val x = width * frac
        if (frac > 0f) {
            p.color = color
            r.set(0f, cy - half, x, cy + half); canvas.drawRoundRect(r, half, half, p)
        }
        p.color = V6.TX
        val mx = x.coerceIn(d, width - d)
        canvas.drawRect(mx - d, 0f, mx + d, height.toFloat(), p)
    }
}

/** Shared typeface helper for programmatic text. */
internal object V6Type {
    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}
