package com.example.fordfocusdpfscan.ui.v6

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.example.fordfocusdpfscan.car.Tone

// ═══════════════════════════════════════════════════════════════════════════════
// TelltaleView.kt — round cluster telltale of the v7 Cruscotto (preview/phone_v7.html):
// thin metal rim, dark centre and the line icon. Off it stays dark grey, like an
// unlit lamp; lit (WARN / BAD) the icon takes the colour and the centre glows.
// Same rim and proportions as the Android Auto row telltales (48-unit grid,
// icon box 28 units centred).
// ═══════════════════════════════════════════════════════════════════════════════

class TelltaleView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var icon: Drawable? = null
    private var tone: Tone? = null                 // null = off

    fun setIcon(@DrawableRes res: Int) {
        icon = ContextCompat.getDrawable(context, res)?.mutate()
        icon?.setTint(iconColor())
        invalidate()
    }

    /** null = off; any other tone lights the telltale in that colour. */
    fun setTone(t: Tone?) {
        if (t == tone) return
        tone = t
        icon?.setTint(iconColor())
        glow.shader = null
        invalidate()
    }

    private fun iconColor(): Int = tone?.let { V6.color(it) } ?: OFF_ICON

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w)
    }

    private val rim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B0F15.toInt() }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val u = w / 48f
        rim.shader = LinearGradient(7f * u, 0f, 41f * u, 48f * u,
            intArrayOf(0xFF6A7480.toInt(), 0xFF1D232B.toInt(), 0xFF090C10.toInt()),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        glow.shader = null
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        if (w <= 0) return
        val u = w / 48f
        val cx = 24f * u
        canvas.drawCircle(cx, cx, 23.5f * u, rim)
        canvas.drawCircle(cx, cx, 21.5f * u, fill)
        tone?.let { t ->
            if (glow.shader == null) {
                val c = V6.color(t)
                glow.shader = RadialGradient(cx, cx, 21.5f * u,
                    Color.argb(0x4D, Color.red(c), Color.green(c), Color.blue(c)),
                    Color.argb(0x12, Color.red(c), Color.green(c), Color.blue(c)),
                    Shader.TileMode.CLAMP)
            }
            canvas.drawCircle(cx, cx, 21.5f * u, glow)
        }
        icon?.let {
            it.setBounds((10f * u).toInt(), (10f * u).toInt(), (38f * u).toInt(), (38f * u).toInt())
            it.draw(canvas)
        }
    }

    companion object {
        /** Unlit lamp: barely visible on the dark centre. */
        const val OFF_ICON = 0xFF39424E.toInt()
        /** Label colour under an unlit telltale. */
        const val OFF_LABEL = 0xFF4A5563.toInt()
    }
}
