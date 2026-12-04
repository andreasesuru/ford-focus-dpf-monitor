package com.example.fordfocusdpfscan.ui.v6

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.fordfocusdpfscan.R

// ═══════════════════════════════════════════════════════════════════════════════
// Ui.kt — small builders for the v6 views created in code (sheets, rows,
// readouts), so they match the XML styles without one layout file per row.
// ═══════════════════════════════════════════════════════════════════════════════

internal object Ui {

    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    enum class Kind { OUTLINE, PRIMARY, DANGER, ACCENT }

    fun lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    fun text(
        ctx: Context, s: CharSequence = "", sp: Float = 13f, color: Int = V6.TX,
        face: Typeface = V6Type.regular
    ): TextView = TextView(ctx).apply {
        text = s
        textSize = sp
        setTextColor(color)
        typeface = face
        includeFontPadding = false
    }

    fun cap(ctx: Context, s: CharSequence = ""): TextView =
        TextView(ctx, null, 0, R.style.V6_Cap).apply { text = s }

    fun hLine(ctx: Context, color: Int = V6.LINE): View = View(ctx).apply {
        setBackgroundColor(color)
        layoutParams = lp(MATCH, 1)
    }

    fun vertical(ctx: Context): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    fun horizontal(ctx: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout =
        LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; this.gravity = gravity }

    /** 44 dp button: icon + label centred, like .btn / .btn-o in the prototype. */
    fun button(ctx: Context, label: String, icon: Int?, kind: Kind, onClick: () -> Unit): LinearLayout {
        val fg = when (kind) {
            Kind.PRIMARY -> 0xFFFFFFFF.toInt()
            Kind.DANGER -> V6.BAD
            Kind.ACCENT -> V6.BLUE
            Kind.OUTLINE -> V6.TX
        }
        return horizontal(ctx, Gravity.CENTER).apply {
            setBackgroundResource(if (kind == Kind.PRIMARY) R.drawable.bg_btn_primary else R.drawable.bg_btn_outline)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setPadding(V6.dpi(ctx, 12f), 0, V6.dpi(ctx, 12f), 0)
            layoutParams = lp(MATCH, V6.dpi(ctx, 44f))
            if (icon != null) {
                addView(ImageView(ctx).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(fg)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(V6.dpi(ctx, 17f), V6.dpi(ctx, 17f)).apply { marginEnd = V6.dpi(ctx, 8f) })
            }
            addView(text(ctx, label, 13.5f, fg, V6Type.medium).apply { maxLines = 1 })
            setOnClickListener { onClick() }
        }
    }

    /** Puts [views] side by side with equal widths and an 8 dp gap. */
    fun row(ctx: Context, vararg views: View): LinearLayout = horizontal(ctx).apply {
        views.forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(0, v.layoutParams?.height ?: WRAP, 1f).apply {
                if (i > 0) marginStart = V6.dpi(ctx, 8f)
            })
        }
    }

    fun ImageView.tint(color: Int) { imageTintList = ColorStateList.valueOf(color) }

    fun View.tintBackground(color: Int) { backgroundTintList = ColorStateList.valueOf(color) }
}
