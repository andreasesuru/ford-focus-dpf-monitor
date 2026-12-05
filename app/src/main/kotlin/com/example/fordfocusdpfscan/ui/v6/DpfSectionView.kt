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
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.example.fordfocusdpfscan.car.Tone

// ═══════════════════════════════════════════════════════════════════════════════
// DpfSectionView.kt — "DPF · sezione" (dpfSVG in preview/phone_v7.html), drawn on a
// 340 × 104 design grid: inlet / outlet pipes with the EGT sensors, the DPF
// canister with two segmented bars (Soot, Load) that fill up to 100 % = regeneration,
// and the gas flow dashes that move ONLY while the engine is running
// (RPM above 400 from the ECU), faster at higher RPM.
// ═══════════════════════════════════════════════════════════════════════════════

class DpfSectionView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var sootFrac = 0f
    private var loadFrac = 0f
    private var sootColor = V6.OK
    private var loadColor = V6.OK
    private var egtInColor = V6.WARN
    private var egtOutColor = V6.WARN
    private var flowColor = 0xFF7C8998.toInt()
    private var running = false
    private var stale = false
    private var regenActive = false
    private var cycleMs = 2400L

    /**
     * @param soot / load      percentages (0–320 scale; the bar is full at 100 %), < 0 = no data
     * @param egtInTone/Out    sensor ring colours
     * @param running          engine running → animate the gas flow
     * @param rpm              flow speed
     */
    fun update(
        soot: Float, load: Float, sootTone: Tone, loadTone: Tone,
        egtInTone: Tone, egtOutTone: Tone, egtIn: Float,
        running: Boolean, rpm: Float, stale: Boolean, regenActive: Boolean
    ) {
        sootFrac = if (soot < 0f) 0f else (soot / 100f).coerceIn(0f, 1f)
        loadFrac = if (load < 0f) 0f else (load / 100f).coerceIn(0f, 1f)
        // Stale data: lit segments and sensor rings turn grey, like the dials
        sootColor = if (stale) STALE_SEG else V6.color(sootTone)
        loadColor = if (stale) STALE_SEG else V6.color(loadTone)
        egtInColor = if (stale || egtInTone == Tone.MUTED) V6.LINE2 else V6.color(egtInTone)
        egtOutColor = if (stale || egtOutTone == Tone.MUTED) V6.LINE2 else V6.color(egtOutTone)
        flowColor = when (PhoneThresholds.egt(egtIn)) {
            Tone.BAD -> 0xFFFF6A3D.toInt()
            Tone.WARN -> V6.WARN
            else -> 0xFF7C8998.toInt()
        }
        val wasRunning = this.running
        this.running = running && !stale
        this.stale = stale
        this.regenActive = regenActive
        cycleMs = ((2.4f - rpm.coerceAtLeast(0f) / 1800f).coerceIn(0.45f, 2.4f) * 1000f).toLong()
        if (this.running && !wasRunning) postInvalidateOnAnimation()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * H / W).toInt())
    }

    // ── Paints / geometry (design units) ────────────────────────────────────
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val pipes = Path().apply { moveTo(14f, 54f); lineTo(96f, 54f); moveTo(244f, 54f); lineTo(326f, 54f) }
    private val can = RectF(96f, 22f, 244f, 86f)
    private val canInner = RectF(104f, 30f, 236f, 78f)
    private val canShader = LinearGradient(0f, 22f, 0f, 86f,
        intArrayOf(0xFF5B6672.toInt(), 0xFF2A313B.toInt(), 0xFF151A21.toInt()),
        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    private val trackSoot = RectF(146f, 36f, 230f, 51f)
    private val trackLoad = RectF(146f, 57f, 230f, 72f)
    private val bar = RectF()

    override fun onDraw(canvas: Canvas) {
        val s = width / W
        if (s <= 0f) return
        canvas.save()
        canvas.scale(s, s)

        // Pipes
        st.pathEffect = null
        st.strokeCap = Paint.Cap.ROUND
        st.strokeWidth = 8f
        st.color = 0xFF2B333E.toInt()
        canvas.drawPath(pipes, st)

        // Gas flow (dashes 6/10, moving downstream while the engine runs)
        val phase = if (running) {
            val t = (SystemClock.uptimeMillis() % cycleMs).toFloat() / cycleMs
            16f - (t * 32f) % 16f
        } else 0f
        st.strokeWidth = 2f
        st.color = flowColor
        st.alpha = when { stale -> 64; running -> 255; else -> 77 }
        st.pathEffect = DashPathEffect(floatArrayOf(6f, 10f), phase)
        canvas.drawPath(pipes, st)
        st.pathEffect = null
        st.alpha = 255

        // Sensor labels and rings
        text.textAlign = Paint.Align.CENTER
        text.textSize = 9f
        text.letterSpacing = 1.4f / 9f
        text.color = 0xFF8D99A8.toInt()
        canvas.drawText("EGT IN", 52f, 36f, text)
        canvas.drawText("EGT OUT", 288f, 36f, text)
        p.color = 0xFF0C1015.toInt()
        canvas.drawCircle(52f, 54f, 6.5f, p)
        canvas.drawCircle(288f, 54f, 6.5f, p)
        st.strokeWidth = 2f
        st.color = egtInColor; canvas.drawCircle(52f, 54f, 6.5f, st)
        st.color = egtOutColor; canvas.drawCircle(288f, 54f, 6.5f, st)

        // Canister (orange glow while a regen burns the soot)
        p.shader = canShader
        if (regenActive) p.setShadowLayer(7f, 0f, 0f, 0xBFFF643C.toInt())
        canvas.drawRoundRect(can, 22f, 22f, p)
        p.clearShadowLayer()
        p.shader = null
        st.strokeWidth = 1.3f
        st.color = 0xFF8793A1.toInt()
        canvas.drawRoundRect(can, 22f, 22f, st)
        p.color = 0xFF090C10.toInt()
        canvas.drawRoundRect(canInner, 15f, 15f, p)

        // Segmented bars like a cluster bar graph: 10 segments = 100 % = regeneration
        drawBar(canvas, trackSoot, sootFrac, sootColor)
        drawBar(canvas, trackLoad, loadFrac, loadColor)
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 1.3f / 9f
        text.color = 0xFFB9C2CD.toInt()
        canvas.drawText("SOOT", 112f, 47f, text)
        canvas.drawText("LOAD", 112f, 68f, text)

        // Caption
        text.textAlign = Paint.Align.CENTER
        text.textSize = 8.5f
        text.letterSpacing = 1.2f / 8.5f
        text.color = V6.TX3
        canvas.drawText("BARRA PIENA = 100 % → RIGENERAZIONE", 170f, 101f, text)

        canvas.restore()

        if (running) postInvalidateDelayed(33L)   // ~30 fps while the engine runs
    }

    /** [SEGMENTS] segments across the track; any value above 0 lights at least one. */
    private fun drawBar(canvas: Canvas, track: RectF, frac: Float, color: Int) {
        val lit = if (frac <= 0f) 0 else maxOf(1, Math.round(frac * SEGMENTS))
        val step = track.width() / SEGMENTS
        for (i in 0 until SEGMENTS) {
            val x = track.left + i * step
            bar.set(x, track.top, x + step - 1f, track.bottom)
            p.color = if (i < lit) color else 0xFF1C232D.toInt()
            canvas.drawRoundRect(bar, 1.6f, 1.6f, p)
        }
    }

    companion object {
        private const val W = 340f
        private const val H = 104f
        private const val SEGMENTS = 10
        private const val STALE_SEG = 0xFF4A5563.toInt()
    }
}
