package com.example.fordfocusdpfscan.ui.v6

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator
import com.example.fordfocusdpfscan.car.Tone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ═══════════════════════════════════════════════════════════════════════════════
// DialView.kt — v6 analog instrument (dialSVG in the prototype), drawn on a
// 200 × 200 design grid and scaled to the view: metal bezel, dark face,
// coloured zones, major/minor ticks, scale labels, title, digital value and
// unit, needle with blue tip and an overshoot animation like a real cluster.
//
// 270° sweep: the minimum is at 135° (bottom-left), the maximum at 45°.
// ═══════════════════════════════════════════════════════════════════════════════

class DialView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Zone(val from: Float, val to: Float, val tone: Tone)

    // ── Configuration ───────────────────────────────────────────────────────
    private var min = 0f
    private var max = 100f
    private var major = 10f
    private var minor = 5f
    private var labels: List<Float> = emptyList()
    private var title = ""
    private var unit = ""
    private var mini = false
    private var zones: List<Zone> = emptyList()

    // ── State ───────────────────────────────────────────────────────────────
    private var angle = START                     // current needle angle (degrees)
    private var valueText = "--"
    private var valueColor = V6.STALE
    private var animator: ValueAnimator? = null

    fun configure(
        min: Float, max: Float, major: Float, minor: Float, labels: List<Float>,
        title: String, unit: String, zones: List<Zone>, mini: Boolean = false
    ) {
        this.min = min; this.max = max; this.major = major; this.minor = minor
        this.labels = labels; this.title = title; this.unit = unit
        this.zones = zones; this.mini = mini
        angle = START
        invalidate()
    }

    /**
     * Shows [value] (null = no data: needle at rest, value "--").
     * [text] is the digital readout, [tone] colours it (white when normal).
     */
    fun setValue(value: Float?, text: String, tone: Tone, animate: Boolean = true) {
        valueText = text
        valueColor = V6.valueColor(tone)
        val target = if (value == null || value.isNaN()) START else angleOf(value)
        if (!animate || abs(target - angle) < 0.2f) {
            animator?.cancel(); angle = target; invalidate(); return
        }
        animateTo(target, 1100L)
    }

    /** Start-up sweep: needle to full scale and back, like the cluster self-test. */
    fun sweep(then: () -> Unit = {}) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(angle, START + SWEEP).apply {
            duration = 650L
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { then() }
            })
            start()
        }
    }

    private fun animateTo(target: Float, ms: Long) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(angle, target).apply {
            duration = ms
            interpolator = OvershootInterpolator(1.15f)
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun angleOf(v: Float): Float = START + SWEEP * ((v.coerceIn(min, max) - min) / (max - min))

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w)                // always square
    }

    // ── Paints (design units, the canvas is scaled to 200 × 200) ────────────
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val bezel = LinearGradient(30f, 0f, 170f, 200f,
        intArrayOf(0xFF5C6672.toInt(), 0xFF1D232B.toInt(), 0xFF090C10.toInt()),
        floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    private val face = RadialGradient(100f, 74.5f, 142f,
        intArrayOf(0xFF202938.toInt(), 0xFF0E131A.toInt(), 0xFF07090D.toInt()),
        floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
    private val hub = RadialGradient(98.4f, 97.5f, 13.1f,
        0xFFD2D9E1.toInt(), 0xFF4A5461.toInt(), Shader.TileMode.CLAMP)
    private val arcBox = RectF(20f, 20f, 180f, 180f)          // r = 80
    // "M24 82 A80 80 0 0 1 176 82 Q100 66 24 82Z": the r=80 arc through (24,82) and
    // (176,82) is centred at (100, 106.98); it spans 198.19° → 341.81° clockwise.
    private val glass = Path().apply {
        moveTo(24f, 82f)
        arcTo(RectF(20f, 26.98f, 180f, 186.98f), 198.19f, 143.62f)
        quadTo(100f, 66f, 24f, 82f)
        close()
    }
    private val needle = Path().apply { moveTo(171f, 100f); lineTo(104f, 98.1f); lineTo(92f, 100f); lineTo(104f, 101.9f); close() }
    private val needleTip = Path().apply { moveTo(171f, 100f); lineTo(152f, 99.2f); lineTo(152f, 100.8f); close() }
    private val needleTail = Path().apply { moveTo(92f, 100f); lineTo(80f, 98.6f); lineTo(80f, 101.4f); close() }

    override fun onDraw(canvas: Canvas) {
        val s = width / 200f
        if (s <= 0f) return
        canvas.save()
        canvas.scale(s, s)

        // Bezel, rim, face
        p.shader = bezel; canvas.drawCircle(100f, 100f, 97f, p)
        p.shader = null; p.color = 0xFF05070A.toInt(); canvas.drawCircle(100f, 100f, 93.5f, p)
        p.shader = face; canvas.drawCircle(100f, 100f, 91f, p)
        p.shader = null

        // Zones (small gaps between adjacent zones)
        stroke.strokeWidth = 5f
        stroke.strokeCap = Paint.Cap.BUTT
        for (z in zones) {
            val a0 = angleOf(z.from) + if (z.from > min) 0.9f else 0f
            val a1 = angleOf(z.to) - if (z.to < max) 0.9f else 0f
            if (a1 <= a0) continue
            stroke.color = V6.color(z.tone)
            canvas.drawArc(arcBox, a0, a1 - a0, false, stroke)
        }

        // Ticks
        val n = ((max - min) / minor).roundToInt()
        for (i in 0..n) {
            val v = min + i * minor
            val r = (v - min) / major
            val isMajor = abs(r - r.roundToInt()) < 1e-3f
            val a = Math.toRadians(angleOf(v).toDouble())
            val inner = if (isMajor) 61f else 67f
            stroke.color = if (isMajor) 0xFFEEF2F6.toInt() else 0xFF6F7B8A.toInt()
            stroke.strokeWidth = if (isMajor) 1.9f else 0.9f
            canvas.drawLine(
                100f + 72f * cos(a).toFloat(), 100f + 72f * sin(a).toFloat(),
                100f + inner * cos(a).toFloat(), 100f + inner * sin(a).toFloat(), stroke)
        }

        // Scale labels (centred on the point)
        text.typeface = regular
        text.letterSpacing = 0f
        text.textSize = if (mini) 10f else 11.5f
        text.color = 0xFFB9C2CD.toInt()
        val lr = if (mini) 50f else 49f
        for (v in labels) {
            val a = Math.toRadians(angleOf(v).toDouble())
            val x = 100f + lr * cos(a).toFloat()
            val y = 100f + lr * sin(a).toFloat()
            canvas.drawText(label(v), x, y - (text.ascent() + text.descent()) / 2f, text)
        }

        // Title: between the label ring and the hub, so it never sits on the same
        // line as the upper scale labels (the prototype's y 64/72 did).
        text.typeface = medium
        text.textSize = if (mini) 10f else 10.5f
        text.letterSpacing = 2.2f / text.textSize
        text.color = 0xFF8D99A8.toInt()
        canvas.drawText(title, 100f, if (mini) 80f else 84f, text)

        // Digital value + unit
        val vy = if (mini) 146f else 150f
        text.typeface = medium
        text.textSize = 30f
        text.letterSpacing = 0f
        text.color = valueColor
        canvas.drawText(valueText, 100f, vy, text)
        text.typeface = regular
        text.textSize = 9.5f
        text.letterSpacing = 1.6f / 9.5f
        text.color = 0xFF8D99A8.toInt()
        canvas.drawText(unit, 100f, vy + if (mini) 16f else 15f, text)

        // Needle
        canvas.save()
        canvas.rotate(angle, 100f, 100f)
        p.setShadowLayer(1.2f, 0f, 1.4f, 0xA6000000.toInt())
        p.color = 0xFFF3F6FA.toInt(); canvas.drawPath(needle, p)
        p.clearShadowLayer()
        p.color = V6.BLUE; canvas.drawPath(needleTip, p)
        p.color = 0xFFC9D0D8.toInt(); canvas.drawPath(needleTail, p)
        canvas.restore()

        // Hub
        p.shader = hub; canvas.drawCircle(100f, 100f, 8.2f, p)
        p.shader = null; p.color = 0xFF10151B.toInt(); canvas.drawCircle(100f, 100f, 2.6f, p)

        // Glass highlight
        p.color = 0x0DFFFFFF; canvas.drawPath(glass, p)

        canvas.restore()
    }

    private fun label(v: Float): String =
        if (abs(v - v.roundToInt()) < 1e-3f) v.roundToInt().toString()
        else V6.num(v, 1)

    companion object {
        private const val START = 135f
        private const val SWEEP = 270f
    }
}
