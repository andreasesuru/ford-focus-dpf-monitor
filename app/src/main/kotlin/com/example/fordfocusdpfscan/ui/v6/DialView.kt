package com.example.fordfocusdpfscan.ui.v6

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.example.fordfocusdpfscan.car.DashboardBitmaps
import com.example.fordfocusdpfscan.car.Tone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ═══════════════════════════════════════════════════════════════════════════════
// DialView.kt — phone instrument in the v7 style (preview/phone_v7.html), the same
// dial Android Auto shows in "Valori": metal bezel and dark face drawn by
// DashboardBitmaps.face, coloured zones with small gaps, white major ticks, a
// short Ford ST red pointer that runs along the scale and the value in the centre.
//
// Big dials (Soot, Load) also carry the scale numbers; their pointer starts outside
// them so it never covers a number. Titles live below the view, in the layout.
//
// 128-unit design grid, 270° sweep: minimum at 135° (bottom-left), maximum at 45°.
// The static part (face, zones, ticks, numbers) is cached in a bitmap, so the
// needle animation only redraws the pointer and the text.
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
    private var unit = ""
    private var big = false
    private var zones: List<Zone> = emptyList()

    // ── State ───────────────────────────────────────────────────────────────
    private var angle = START                     // pointer angle (degrees)
    private var pointerShown = false
    private var hasValue = false
    private var valueText = "--"
    private var tone = Tone.MUTED
    private var animator: ValueAnimator? = null

    private var layer: Bitmap? = null
    private var layerMuted = true

    /**
     * [major] / [minor] are tick steps in scale units; [labels] are drawn only on
     * [big] dials. Zones are greyed out while the value is MUTED.
     */
    fun configure(
        min: Float, max: Float, major: Float, minor: Float, labels: List<Float>,
        unit: String, zones: List<Zone>, big: Boolean = false
    ) {
        this.min = min; this.max = max; this.major = major; this.minor = minor
        this.labels = labels; this.unit = unit; this.zones = zones; this.big = big
        angle = START
        layer = null
        invalidate()
    }

    /**
     * Shows [value] (null = no data: the pointer goes back to rest and disappears,
     * value "--"). [text] is the digital readout; [tone] colours it, and MUTED
     * (stale data) greys out the zones and the pointer.
     */
    fun setValue(value: Float?, text: String, tone: Tone, animate: Boolean = true) {
        valueText = text
        this.tone = tone
        if (value == null || value.isNaN()) {
            hasValue = false
            if (pointerShown && animate) animateTo(START, 500L, hideAtEnd = true)
            else { animator?.cancel(); pointerShown = false; angle = START; invalidate() }
            return
        }
        hasValue = true
        pointerShown = true
        val target = angleOf(value)
        if (!animate || abs(target - angle) < 0.2f) {
            animator?.cancel(); angle = target; invalidate(); return
        }
        animateTo(target, 1100L)
    }

    /** Start-up sweep: pointer to full scale, like the cluster self-test. */
    fun sweep(then: () -> Unit = {}) {
        animator?.cancel()
        pointerShown = true
        animator = ValueAnimator.ofFloat(angle, START + SWEEP).apply {
            duration = 650L
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { then() }
            })
            start()
        }
    }

    private fun animateTo(target: Float, ms: Long, hideAtEnd: Boolean = false) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(angle, target).apply {
            duration = ms
            interpolator = if (hideAtEnd) DecelerateInterpolator() else OvershootInterpolator(1.15f)
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
            if (hideAtEnd) addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) { if (!cancelled) { pointerShown = false; invalidate() } }
            })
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layer = null
    }

    // ── Paints (design units, the canvas is scaled to 128 × 128) ────────────
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
    }
    private val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val zoneOval = RectF(12f, 12f, 116f, 116f)        // r = 52
    // Faint glass reflection on the upper half (big dials), arc r 51.2 centred (64, 68.47).
    private val glass = Path().apply {
        moveTo(15.36f, 52.48f)
        arcTo(RectF(12.8f, 17.27f, 115.2f, 119.67f), 198.19f, 143.62f)
        quadTo(64f, 42.24f, 15.36f, 52.48f)
        close()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        if (w <= 0) return
        val muted = tone == Tone.MUTED
        val l = layer?.takeIf { it.width == w && layerMuted == muted } ?: buildLayer(w, muted)
        canvas.drawBitmap(l, 0f, 0f, null)

        canvas.save()
        canvas.scale(w / 128f, w / 128f)
        if (pointerShown) {
            val color = if (hasValue && muted) DashboardBitmaps.NEEDLE_STALE else DashboardBitmaps.NEEDLE
            DashboardBitmaps.pointer(canvas, angle, color, if (big) 37.5f else 29f)
        }

        // Value: smaller when long; on big dials 3 digits would touch the "300" label
        text.typeface = medium
        text.letterSpacing = 0f
        text.textSize = when {
            valueText.length >= 4 -> 27f
            big && valueText.length == 3 -> 29f
            else -> 33f
        }
        text.color = V6.valueColor(tone)
        canvas.drawText(valueText, 64f, 76f, text)
        if (unit.isNotEmpty()) {
            text.typeface = regular
            text.textSize = if (big) 11f else 15f
            text.letterSpacing = 1f / text.textSize
            text.color = 0xFF8D99A8.toInt()
            canvas.drawText(unit, 64f, if (big) 101f else 103f, text)
        }
        canvas.restore()
    }

    /** Face, glass, zones, ticks and scale numbers: everything that does not move. */
    private fun buildLayer(w: Int, muted: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(w, w, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(w / 128f, w / 128f)
        DashboardBitmaps.face(c)
        if (big) { p.style = Paint.Style.FILL; p.color = 0x09FFFFFF; c.drawPath(glass, p) }

        // Zones (small gaps between adjacent zones)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 5f
        p.strokeCap = Paint.Cap.BUTT
        for (z in zones) {
            val a0 = angleOf(z.from) + if (z.from > min) 1.2f else 0f
            val a1 = angleOf(z.to) - if (z.to < max) 1.2f else 0f
            if (a1 <= a0) continue
            p.color = if (muted) DashboardBitmaps.ZONE_OFF else V6.color(z.tone)
            c.drawArc(zoneOval, a0, a1 - a0, false, p)
        }

        // Ticks: majors long and white, minors short and grey
        p.strokeCap = Paint.Cap.ROUND
        val n = ((max - min) / minor).roundToInt()
        for (i in 0..n) {
            val v = min + i * minor
            val r = (v - min) / major
            val isMajor = abs(r - r.roundToInt()) < 1e-3f
            val a = Math.toRadians(angleOf(v).toDouble())
            val inner = if (isMajor) 40f else 43.5f
            p.color = if (isMajor) 0xFFE9EEF3.toInt() else 0xFF6F7B8A.toInt()
            p.strokeWidth = if (isMajor) 2f else 1f
            c.drawLine(
                64f + 46.5f * cos(a).toFloat(), 64f + 46.5f * sin(a).toFloat(),
                64f + inner * cos(a).toFloat(), 64f + inner * sin(a).toFloat(), p)
        }

        // Scale numbers (big dials), centred on their point inside the ticks
        if (big) {
            text.typeface = regular
            text.letterSpacing = 0f
            text.textSize = 7.6f
            text.color = 0xFFB9C2CD.toInt()
            for (v in labels) {
                val a = Math.toRadians(angleOf(v).toDouble())
                val x = 64f + 33.5f * cos(a).toFloat()
                val y = 64f + 33.5f * sin(a).toFloat()
                c.drawText(label(v), x, y - (text.ascent() + text.descent()) / 2f, text)
            }
        }
        layer = bmp
        layerMuted = muted
        return bmp
    }

    private fun label(v: Float): String =
        if (abs(v - v.roundToInt()) < 1e-3f) v.roundToInt().toString()
        else V6.num(v, 1)

    companion object {
        private const val START = 135f
        private const val SWEEP = 270f
    }
}
