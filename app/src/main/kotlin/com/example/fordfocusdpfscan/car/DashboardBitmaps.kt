package com.example.fordfocusdpfscan.car

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.fordfocusdpfscan.R

// ═══════════════════════════════════════════════════════════════════════════════
// DashboardBitmaps.kt — the images we hand to Android Auto as CarIcon bitmaps.
//
// Android Auto lets an IOT app show only templates; the only pixels we control are
// these bitmaps. Rules followed (Car App Library 1.7.0 + design guidelines):
//   • Transparent background, no tint set by us → shown as drawn.
//   • Grid images: 128×128 px (the host's grid image box is 128 dp, scaled down only).
//   • Key digits ≥ 32 dp: we use 40 px on the 128 px tile; no small text in images.
//   • Sizes kept small for the Binder transaction (one tab's content per template):
//     6 × 128² ARGB ≈ 390 KB on "Valori", one 360×150 ARGB ≈ 216 KB on "Auto".
// ═══════════════════════════════════════════════════════════════════════════════

object DashboardBitmaps {

    const val RING_PX = 128
    const val CAR_W = 360
    const val CAR_H = 150

    /** Source aspect ratio of res/drawable-nodpi/focus_side.png (1200×418). */
    private const val CAR_ASPECT = 1200f / 418f
    /** Ground line position inside the source image, as a fraction of its height. */
    private const val CAR_GROUND = 0.9775f

    private val MEDIUM  = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val REGULAR = Typeface.create("sans-serif", Typeface.NORMAL)

    @Volatile private var carSource: Bitmap? = null

    fun argb(t: Tone): Int = when (t) {
        Tone.OK    -> 0xFF35C97C.toInt()
        Tone.WARN  -> 0xFFFFB02E.toInt()
        Tone.BAD   -> 0xFFFF4D4D.toInt()
        Tone.COLD,
        Tone.INFO  -> 0xFF3D8BFF.toInt()
        Tone.MUTED -> 0xFF5B6472.toInt()
    }

    /** Ring gauge: faint zones, value arc in its state colour, big digits + unit. */
    fun ring(m: GridTileModel.Ring, px: Int = RING_PX): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(px / 128f, px / 128f)                       // draw in a 128-unit space
        val oval = RectF(12f, 12f, 116f, 116f)              // centre 64, radius 52
        val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f }

        arc.strokeCap = Paint.Cap.BUTT
        for (z in m.zones) {
            val a0 = 135f + 270f * z.from + if (z.from > 0f) 1.5f else 0f
            val a1 = 135f + 270f * z.to - if (z.to < 1f) 1.5f else 0f
            arc.color = argb(z.tone); arc.alpha = 56
            c.drawArc(oval, a0, (a1 - a0).coerceAtLeast(0f), false, arc)
        }
        if (m.fraction > 0.004f) {
            arc.color = argb(m.tone); arc.alpha = 255; arc.strokeCap = Paint.Cap.ROUND
            c.drawArc(oval, 135f, 270f * m.fraction, false, arc)
        }

        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER; typeface = MEDIUM; textSize = 40f
            color = if (m.tone == Tone.MUTED) 0xFF8A94A3.toInt() else 0xFFF1F4F8.toInt()
        }
        c.drawText(m.valueText, 64f, if (m.unit.isEmpty()) 78f else 71f, txt)
        if (m.unit.isNotEmpty()) {
            txt.typeface = REGULAR; txt.textSize = 15f; txt.color = 0xFF9AA0A6.toInt()
            c.drawText(m.unit, 64f, 96f, txt)
        }
        return bmp
    }

    /** Regeneration tile: full ring + the DPF telltale, both in the state colour. */
    fun regenIcon(tone: Tone, px: Int = RING_PX): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(px / 128f, px / 128f)
        val col = argb(tone)
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f; color = col }
        c.drawCircle(64f, 64f, 52f, ring)

        // DPF telltale drawn in a 24-unit box, placed like the prototype: translate(34,34) scale(2.5)
        c.save()
        c.translate(34f, 34f); c.scale(2.5f, 2.5f)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.6f; color = col
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        val glyph = Path().apply {
            addRoundRect(RectF(2.5f, 7.5f, 16.5f, 17f), 2.2f, 2.2f, Path.Direction.CW)
            moveTo(16.5f, 12.2f); lineTo(21.5f, 12.2f)                       // outlet
            for (x in floatArrayOf(5.8f, 9.4f, 13f)) {                        // heat waves
                moveTo(x, 4.8f); cubicTo(x, 3.8f, x + 1.5f, 3.8f, x + 1.5f, 2.8f)
            }
        }
        c.drawPath(glyph, stroke)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = col }
        c.drawCircle(6.3f, 11f, 0.9f, dot); c.drawCircle(9.5f, 14f, 0.9f, dot); c.drawCircle(12.7f, 11f, 0.9f, dot)
        c.restore()
        return bmp
    }

    /**
     * The Focus Mk3.5 for the "Auto" tab (Pane image): the drawing untouched, a faint
     * blue "showroom" glow behind it and the ground line in the regen-state colour.
     */
    fun car(res: Resources, tone: Tone): Bitmap {
        val bmp = Bitmap.createBitmap(CAR_W, CAR_H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val spot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(CAR_W / 2f, 92f, CAR_W / 2f,
                intArrayOf(0x333D8BFF, 0x003D8BFF), null, Shader.TileMode.CLAMP)
        }
        c.drawOval(RectF(2f, 30f, CAR_W - 2f, CAR_H + 4f), spot)

        val imgH = CAR_W / CAR_ASPECT
        val top = 16f
        val groundY = top + imgH * CAR_GROUND
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb(tone); maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL) }
        c.drawRoundRect(RectF(20f, groundY - 1.5f, CAR_W - 20f, groundY + 2.5f), 2f, 2f, line)
        line.maskFilter = null
        c.drawRoundRect(RectF(20f, groundY - 0.2f, CAR_W - 20f, groundY + 1.6f), 1f, 1f, line)

        val src = carSource ?: BitmapFactory.decodeResource(res, R.drawable.focus_side,
            BitmapFactory.Options().apply { inScaled = false }).also { carSource = it }
        if (src != null) {
            c.drawBitmap(src, null, RectF(0f, top, CAR_W.toFloat(), top + imgH),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
        return bmp
    }
}
