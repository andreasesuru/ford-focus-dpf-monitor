package com.example.fordfocusdpfscan.car

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.fordfocusdpfscan.R
import kotlin.math.cos
import kotlin.math.sin

// ═══════════════════════════════════════════════════════════════════════════════
// DashboardBitmaps.kt — the images we hand to Android Auto as CarIcon bitmaps
// (design v7, preview/aa_v7.html).
//
// Android Auto lets an IOT app show only templates; the only pixels we control are
// these bitmaps. Rules followed (Car App Library 1.7.0 + design guidelines):
//   • Transparent background, no tint set by us → shown as drawn.
//   • Dials and telltales have their own dark face, like the Focus cluster, so they
//     look the same whatever the host theme (the owner wants the dark one).
//   • The host shows grid images small on the Sync 3 (~64 px): big digits, few details.
//   • Sizes kept small for the Binder transaction:
//       "Valori" 8 × 112² ARGB ≈ 400 KB · "Auto" 288² + 3 × 96² ARGB ≈ 440 KB.
// ═══════════════════════════════════════════════════════════════════════════════

object DashboardBitmaps {

    const val RING_PX = 112
    const val BADGE_PX = 96
    const val CAR_PX = 288

    /** Pointer colour: Ford ST red (owner's choice). Shared with the phone dials. */
    const val NEEDLE = 0xFFFF3B2F.toInt()
    /** Pointer colour on stale data. */
    const val NEEDLE_STALE = 0xFF5B6472.toInt()

    /** Source aspect ratio of res/drawable-nodpi/focus_side.png (1200×418). */
    private const val CAR_ASPECT = 1200f / 418f
    /** Ground line position inside the source image, as a fraction of its height. */
    private const val CAR_GROUND = 0.9775f

    private val MEDIUM  = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val REGULAR = Typeface.create("sans-serif", Typeface.NORMAL)

    @Volatile private var carSource: Bitmap? = null

    /** Zone / telltale colours (the same as the phone). */
    fun argb(t: Tone): Int = when (t) {
        Tone.OK    -> 0xFF35C97C.toInt()
        Tone.WARN  -> 0xFFFFB02E.toInt()
        Tone.BAD   -> 0xFFFF4D4D.toInt()
        Tone.COLD,
        Tone.INFO  -> 0xFF3D8BFF.toInt()
        Tone.MUTED -> 0xFF5B6472.toInt()
    }

    /** Digit colour: white when normal, amber / red when it needs attention. */
    private fun valueArgb(t: Tone): Int = when (t) {
        Tone.OK    -> 0xFFF3F6FA.toInt()
        Tone.COLD,
        Tone.INFO  -> 0xFF7FB2FF.toInt()
        Tone.WARN  -> 0xFFFFB02E.toInt()
        Tone.BAD   -> 0xFFFF5A52.toInt()
        Tone.MUTED -> 0xFF7C8794.toInt()
    }

    /** Zone colour when there is no fresh value. */
    const val ZONE_OFF = 0xFF3A414C.toInt()

    // ═════════════════════════════════════════════════════════════════════════
    // Dial face (128-unit design space, centre 64,64). Also used by the phone's
    // DialView, so the car and the phone draw the very same instrument.
    // ═════════════════════════════════════════════════════════════════════════

    /** Metal bezel, black rim and dark face. */
    fun face(c: Canvas) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(19f, 0f, 109f, 128f,
            intArrayOf(0xFF6A7480.toInt(), 0xFF1D232B.toInt(), 0xFF090C10.toInt()),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(64f, 64f, 63f, p)
        p.shader = null; p.color = 0xFF05070A.toInt()
        c.drawCircle(64f, 64f, 60f, p)
        p.shader = RadialGradient(64f, 50f, 88f,
            intArrayOf(0xFF222B39.toInt(), 0xFF0E131A.toInt(), 0xFF07090D.toInt()),
            floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(64f, 64f, 58.5f, p)
    }

    private fun px(r: Float, deg: Float) = 64f + r * cos(Math.toRadians(deg.toDouble())).toFloat()
    private fun py(r: Float, deg: Float) = 64f + r * sin(Math.toRadians(deg.toDouble())).toFloat()

    /**
     * Dial for "Valori": coloured zones on the rim, major/minor ticks, a short red
     * pointer that runs along the scale and the value in the centre. 270° sweep from
     * 135° (bottom-left) to 45° (bottom-right), like the cluster.
     */
    fun ring(m: GridTileModel.Ring, size: Int = RING_PX): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(size / 128f, size / 128f)
        face(c)
        val live = m.tone != Tone.MUTED

        // Zones (small gaps between adjacent zones)
        val zone = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; strokeCap = Paint.Cap.BUTT }
        val oval = RectF(12f, 12f, 116f, 116f)                                // r = 52
        for (z in m.zones) {
            val a0 = 135f + 270f * z.from + if (z.from > 0f) 1.2f else 0f
            val a1 = 135f + 270f * z.to - if (z.to < 1f) 1.2f else 0f
            zone.color = if (live) argb(z.tone) else ZONE_OFF
            if (a1 > a0) c.drawArc(oval, a0, a1 - a0, false, zone)
        }

        // Ticks: one minor between two majors
        val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        val n = m.ticks.coerceAtLeast(1) * 2
        for (i in 0..n) {
            val a = 135f + 270f * i / n
            val major = i % 2 == 0
            tick.color = if (major) 0xFFE9EEF3.toInt() else 0xFF6F7B8A.toInt()
            tick.strokeWidth = if (major) 2f else 1f
            val inner = if (major) 40f else 43.5f
            c.drawLine(px(46.5f, a), py(46.5f, a), px(inner, a), py(inner, a), tick)
        }

        // Pointer (only with a fresh value)
        if (live) pointer(c, 135f + 270f * m.fraction.coerceIn(0f, 1f), NEEDLE)

        // Value + unit
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = MEDIUM; fontFeatureSettings = "tnum"
            textSize = if (m.valueText.length >= 4) 27f else 33f
            color = valueArgb(m.tone)
        }
        c.drawText(m.valueText, 64f, 76f, txt)
        if (m.unit.isNotEmpty()) {
            txt.typeface = REGULAR; txt.textSize = 11f; txt.letterSpacing = 1f / 11f; txt.color = 0xFF8D99A8.toInt()
            c.drawText(m.unit, 64f, 101f, txt)
        }
        return bmp
    }

    /**
     * Short wedge pointer that runs along the scale at [deg] degrees, from radius [base]
     * to 55, with a thin dark outline. The phone's big dials start it further out
     * (37.5) so it never covers their scale numbers.
     */
    fun pointer(c: Canvas, deg: Float, color: Int, base: Float = 29f) {
        val n90 = Math.toRadians((deg + 90f).toDouble())
        val w = 2.6f
        val bx = px(base, deg); val by = py(base, deg)
        val needle = Path().apply {
            moveTo(px(55f, deg), py(55f, deg))
            lineTo(bx + w * cos(n90).toFloat(), by + w * sin(n90).toFloat())
            lineTo(bx - w * cos(n90).toFloat(), by - w * sin(n90).toFloat())
            close()
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        c.drawPath(needle, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 0.8f; p.strokeJoin = Paint.Join.ROUND; p.color = 0xFF05070A.toInt()
        c.drawPath(needle, p)
    }

    /** Regeneration tile: same face, full ring and the FAP telltale in the state colour. */
    fun regenIcon(tone: Tone, size: Int = RING_PX): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(size / 128f, size / 128f)
        face(c)
        val col = if (tone == Tone.MUTED) argb(Tone.MUTED) else argb(tone)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 5f; color = if (tone == Tone.MUTED) ZONE_OFF else col
        }
        c.drawCircle(64f, 64f, 52f, ring)
        val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1f; strokeCap = Paint.Cap.ROUND; color = 0xFF4A5563.toInt()
        }
        for (i in 0 until 24) { val a = i * 15f; c.drawLine(px(46.5f, a), py(46.5f, a), px(43.5f, a), py(43.5f, a), tick) }

        c.save()
        c.translate(36.4f, 36.4f); c.scale(2.3f, 2.3f)
        drawIcon(c, RowIcon.FAP, col, 1.45f)
        c.restore()
        return bmp
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Row telltales for "Auto" (48-unit design space)
    // ═════════════════════════════════════════════════════════════════════════

    /** Round dark telltale with a thin metal rim and the icon in [tone]. */
    fun rowBadge(icon: RowIcon, tone: Tone, size: Int = BADGE_PX): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(size / 48f, size / 48f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(7f, 0f, 41f, 48f,
            intArrayOf(0xFF6A7480.toInt(), 0xFF1D232B.toInt(), 0xFF090C10.toInt()),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(24f, 24f, 23.5f, p)
        p.shader = null; p.color = 0xFF0B0F15.toInt()
        c.drawCircle(24f, 24f, 21.5f, p)
        c.save()
        c.translate(10f, 10f); c.scale(1.17f, 1.17f)
        drawIcon(c, icon, argb(tone), 1.6f)
        c.restore()
        return bmp
    }

    /**
     * The three line icons on a 24-unit grid:
     *  FAP   = the cluster DPF telltale (dotted filter with inlet and outlet pipes, no smoke),
     *  GAUGE = dial with needle, TEMP = thermometer with level marks.
     */
    private fun drawIcon(c: Canvas, icon: RowIcon, color: Int, stroke: Float) {
        val s = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; this.color = color
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        when (icon) {
            RowIcon.FAP -> {
                c.drawRoundRect(RectF(4.6f, 7.6f, 19.4f, 16.4f), 1.3f, 1.3f, s)
                c.drawLine(1.4f, 12f, 4.6f, 12f, s)
                c.drawLine(19.4f, 12f, 22.6f, 12f, s)
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
                for (x in floatArrayOf(8.3f, 12f, 15.7f)) for (y in floatArrayOf(10.4f, 13.6f)) c.drawCircle(x, y, 1f, dot)
            }
            RowIcon.GAUGE -> {
                // arc through (3.34,19) and (20.66,19), r = 10, centre (12,14), over the top
                c.drawPath(Path().apply { arcTo(RectF(2f, 4f, 22f, 24f), 150f, 240f, true) }, s)
                c.drawLine(12f, 14f, 16f, 10f, s)
            }
            RowIcon.TEMP -> {
                val t = Path().apply {
                    moveTo(9f, 4.5f); lineTo(9f, 12.7f)
                    // bulb: r 3.1 centred (10.6, 15.355), round the bottom to (12.2, 12.7)
                    arcTo(RectF(7.5f, 12.255f, 13.7f, 18.455f), 238.93f, -297.86f)
                    lineTo(12.2f, 4.5f)
                    arcTo(RectF(9f, 2.9f, 12.2f, 6.1f), 0f, -180f)
                    close()
                }
                c.drawPath(t, s)
                for (y in floatArrayOf(7.5f, 11f, 14.5f)) c.drawLine(15.5f, y, 19.5f, y, s)
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // The Focus for "Auto"
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * Square image (the host centres a Pane image in a square box, so the car ends
     * up in the middle of the column): the Focus Mk3.5 untouched on a transparent
     * background, no frame, and the ground line in the regen-state colour.
     * The drawing is pale line art made for the dark theme; [darkHost] false is only
     * a safety net (light host theme) that inks it dark so it does not vanish.
     */
    fun car(res: Resources, tone: Tone, darkHost: Boolean = true): Bitmap {
        val bmp = Bitmap.createBitmap(CAR_PX, CAR_PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val w = CAR_PX - 4f
        val h = w / CAR_ASPECT
        val left = 2f
        val top = (CAR_PX - h) / 2f
        val groundY = top + h * CAR_GROUND
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(tone); maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL) }
        c.drawRoundRect(RectF(10f, groundY - 1.5f, CAR_PX - 10f, groundY + 2.5f), 2f, 2f, line)
        line.maskFilter = null
        c.drawRoundRect(RectF(10f, groundY - 0.2f, CAR_PX - 10f, groundY + 1.6f), 1f, 1f, line)

        val src = carSource ?: BitmapFactory.decodeResource(res, R.drawable.focus_side,
            BitmapFactory.Options().apply { inScaled = false }).also { carSource = it }
        if (src != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (!darkHost) paint.colorFilter = PorterDuffColorFilter(0xFF2A3440.toInt(), PorterDuff.Mode.SRC_IN)
            c.drawBitmap(src, null, RectF(left, top, left + w, top + h), paint)
        }
        return bmp
    }
}
