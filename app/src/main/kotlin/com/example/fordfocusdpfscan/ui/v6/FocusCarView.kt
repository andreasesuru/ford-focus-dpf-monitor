package com.example.fordfocusdpfscan.ui.v6

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.car.Tone

// ═══════════════════════════════════════════════════════════════════════════════
// FocusCarView.kt — the Focus Mk3.5 side view of the v7 Cruscotto, without a frame:
// drawn straight on the page background, standing on a ground line in the regen
// colour (green idle, amber possible, red burning, grey without fresh data) with a
// soft glow on the floor below. Same idea as the Android Auto "Auto" image.
// ═══════════════════════════════════════════════════════════════════════════════

class FocusCarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val car: Bitmap? = BitmapFactory.decodeResource(resources, R.drawable.focus_side)
    private var color = GREY
    private var preparedFor = 0L                   // width + colour the shaders were built for

    fun setTone(t: Tone) {
        val c = if (t == Tone.MUTED) GREY else V6.color(t)
        if (c == color) return
        color = c
        invalidate()
    }

    private val dp = resources.displayMetrics.density
    private val inset get() = 2f * dp
    private val below get() = 22f * dp             // room for the floor glow

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val carH = (w - 2f * inset) / ASPECT
        setMeasuredDimension(w, (carH + below).toInt())
    }

    private val floor = Paint(Paint.ANTI_ALIAS_FLAG)
    private val band = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val carRect = RectF()
    private val lineRect = RectF()
    private val bandRect = RectF()
    private var groundY = 0f
    private var glowR = 1f

    private fun prepare(w: Int) {
        val key = (w.toLong() shl 32) or (color.toLong() and 0xFFFFFFFFL)
        if (key == preparedFor) return
        preparedFor = key
        val carW = w - 2f * inset
        val carH = carW / ASPECT
        carRect.set(inset, 0f, inset + carW, carH)
        groundY = carH * GROUND
        glowR = w * 0.48f
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        floor.shader = RadialGradient(0f, 0f, glowR,
            Color.argb(0x3D, r, g, b), Color.argb(0, r, g, b), Shader.TileMode.CLAMP)
        val x0 = w * 0.03f; val x1 = w * 0.97f
        bandRect.set(x0, groundY - 6f * dp, x1, groundY + 6f * dp)
        band.shader = LinearGradient(0f, bandRect.top, 0f, bandRect.bottom,
            intArrayOf(Color.argb(0, r, g, b), Color.argb(0x5C, r, g, b), Color.argb(0, r, g, b)),
            null, Shader.TileMode.CLAMP)
        lineRect.set(x0, groundY - 1.5f * dp, x1, groundY + 1.5f * dp)
        line.color = color
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        if (w <= 0) return
        prepare(w)

        // Floor glow: the lower half of a flat ellipse centred on the ground line
        canvas.save()
        canvas.clipRect(0f, groundY, w.toFloat(), height.toFloat())
        canvas.translate(w / 2f, groundY)
        canvas.scale(1f, (below - 2f * dp) / glowR)
        canvas.drawCircle(0f, 0f, glowR, floor)
        canvas.restore()

        // Ground line: soft band plus a solid line, under the wheels
        canvas.drawRect(bandRect, band)
        canvas.drawRoundRect(lineRect, 1.5f * dp, 1.5f * dp, line)

        car?.let { canvas.drawBitmap(it, null, carRect, bmpPaint) }
    }

    companion object {
        /** res/drawable-nodpi/focus_side.png is 1200 × 418. */
        private const val ASPECT = 1200f / 418f
        /** Where the tyres touch the ground, as a fraction of the image height. */
        private const val GROUND = 0.9775f
        private const val GREY = 0xFF5B6472.toInt()
    }
}
