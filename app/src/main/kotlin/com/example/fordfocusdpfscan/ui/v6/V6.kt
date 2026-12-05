package com.example.fordfocusdpfscan.ui.v6

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import com.example.fordfocusdpfscan.car.DashThresholds
import com.example.fordfocusdpfscan.car.Tone
import com.example.fordfocusdpfscan.data.DpfData
import java.util.Locale

// ═══════════════════════════════════════════════════════════════════════════════
// V6.kt — shared colours, number formatting and phone-only thresholds of the
// v6 "Cruscotto" UI (approved prototype: preview/redesign_v6.html).
//
// The DPF / EGT / ΔP / coolant thresholds come from DashThresholds, the same
// object used by the Android Auto dashboard, so phone and car always agree.
// ═══════════════════════════════════════════════════════════════════════════════

object V6 {
    // Text
    const val TX = 0xFFEEF2F6.toInt()
    const val TX2 = 0xFF9AA6B4.toInt()
    const val TX3 = 0xFF66727F.toInt()
    const val STALE = 0xFF566170.toInt()
    // Status
    const val OK = 0xFF35C97C.toInt()
    const val WARN = 0xFFFFB02E.toInt()
    const val BAD = 0xFFFF4D4D.toInt()
    /** Red for text on dark panels (slightly lighter than BAD, reads better). */
    const val BAD_TEXT = 0xFFFF5A52.toInt()
    const val BLUE = 0xFF3D8BFF.toInt()
    const val BRAND = 0xFF003478.toInt()
    // Surfaces / lines
    const val P1 = 0xFF171C24.toInt()
    const val P2 = 0xFF11151B.toInt()
    const val LINE = 0xFF232B35.toInt()
    const val LINE2 = 0xFF2E3844.toInt()
    const val OFF = 0xFF2F3742.toInt()

    private val IT: Locale = Locale.ITALY

    /** Status colour for a tone (MUTED = no data). */
    fun color(t: Tone): Int = when (t) {
        Tone.OK -> OK
        Tone.WARN -> WARN
        Tone.BAD -> BAD
        Tone.COLD, Tone.INFO -> BLUE
        Tone.MUTED -> TX3
    }

    /** Colour of a value that is "normal" in white and coloured only when it needs attention. */
    fun valueColor(t: Tone): Int = when (t) {
        Tone.OK, Tone.INFO -> TX
        Tone.MUTED -> STALE
        else -> color(t)
    }

    /** Translucent background for a status (message box, strip, tag). */
    fun tint(t: Tone): Int {
        val c = color(t)
        val a = when (t) { Tone.OK -> 0x1A; Tone.WARN -> 0x1C; Tone.BAD -> 0x1F; else -> 0x1C }
        return Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
    }

    /** Italian number: "151.340", "0,02", "--" when missing (v < 0 unless [allowNegative]). */
    fun num(v: Float, decimals: Int = 0, allowNegative: Boolean = false): String {
        if (v.isNaN() || (!allowNegative && v < 0f)) return "--"
        return if (decimals == 0) String.format(IT, "%,d", Math.round(v).toLong())
        else String.format(IT, "%,.${decimals}f", v)
    }

    fun num(v: Long): String = if (v < 0L) "--" else String.format(IT, "%,d", v)

    fun dp(ctx: Context, v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)

    fun dpi(ctx: Context, v: Float): Int = Math.round(dp(ctx, v))

    // ── Derived values ──────────────────────────────────────────────────────

    /** Relative boost in bar from MAP (absolute) and baro; -1 when MAP is missing. */
    fun boostBar(d: DpfData): Float {
        if (d.intakeMapKpa < 0f) return -1f
        val baro = if (d.baroKpa > 0f) d.baroKpa else 101f
        return ((d.intakeMapKpa - baro) / 100f).coerceAtLeast(0f)
    }

    /** Fuel rail pressure in bar (stored in kPa); -1 when missing. */
    fun railBar(d: DpfData): Float = if (d.fuelRailPressureKpa < 0f) -1f else d.fuelRailPressureKpa / 100f

    /** Engine running = RPM reported by the ECU above idle-off threshold. */
    fun engineRunning(d: DpfData): Boolean = d.bleConnected && d.rpmValue > 400f
}

/** Phone thresholds: the shared ones delegate to DashThresholds, the rest exist only on the phone. */
object PhoneThresholds {
    fun pct(v: Float) = DashThresholds.pct(v)
    fun egt(v: Float) = DashThresholds.egt(v)
    fun deltaP(v: Float) = DashThresholds.deltaP(v)
    fun coolant(v: Float) = DashThresholds.coolant(v)

    /** Oil temperature: same scale as the Android Auto "Olio" dial. */
    fun oil(v: Float) = DashThresholds.oil(v)

    /** Battery: charging 13.2–15 V with the engine on; resting 12.2 V or more with it off. */
    fun battery(v: Float, running: Boolean): Tone = when {
        v < 0f -> Tone.MUTED
        running -> when { v < 12f || v > 15f -> Tone.BAD; v < 13.2f -> Tone.WARN; else -> Tone.OK }
        else -> when { v < 11.8f -> Tone.BAD; v < 12.2f -> Tone.WARN; else -> Tone.OK }
    }

    /** Calculated engine load: normal below 60 %, high above 85 %. */
    fun engineLoad(v: Float): Tone = when {
        v < 0f -> Tone.MUTED
        v >= 85f -> Tone.BAD
        v >= 60f -> Tone.WARN
        else -> Tone.OK
    }

    /** Values without a judgement (RPM, speed, rail…): white when present. */
    fun plain(v: Float): Tone = if (v < 0f) Tone.MUTED else Tone.INFO
}
