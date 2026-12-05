package com.example.fordfocusdpfscan.car

import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.RegenStatus
import kotlin.math.PI
import kotlin.math.sin

// ═══════════════════════════════════════════════════════════════════════════════
// DemoTelemetry.kt — simulated data for testing the Android Auto dashboard on the
// Desktop Head Unit (DHU) at home, without the car or the OBD2 dongle.
//
// Used ONLY when BuildConfig.AA_DEMO_DATA is true (debug builds) AND the dongle is
// not connected; the Ricollega icon then turns blue so simulated values can never
// be mistaken for real ones. Release builds never use it.
//
// It cycles through the regen life-cycle (one scene every SCENE_MS) and adds a
// small jitter so values keep changing: that exercises the periodic updates whose
// host behaviour (refresh vs. new template step) we want to observe on the DHU.
// ═══════════════════════════════════════════════════════════════════════════════

object DemoTelemetry {

    /** How long each scene lasts. */
    const val SCENE_MS = 14_000L

    private data class Scene(
        val soot: Float, val load: Float, val dp: Float,
        val egtIn: Float, val egtOut: Float, val coolant: Float, val oil: Float, val rpm: Float,
        val regen: RegenStatus
    )

    private val SCENES = listOf(
        Scene(31f, 4f, 0.4f, 160f, 172f, 48f, 41f, 820f, RegenStatus.INACTIVE),    // avvio a freddo
        Scene(33f, 6f, 3.2f, 262f, 285f, 88f, 92f, 1650f, RegenStatus.INACTIVE),   // marcia normale
        Scene(96f, 98f, 6.4f, 468f, 481f, 92f, 101f, 2100f, RegenStatus.WARNING),   // possibile regen
        Scene(61f, 70f, 7.9f, 612f, 644f, 94f, 112f, 1900f, RegenStatus.ACTIVE),    // regen in corso
        Scene(19f, 9f, 2.1f, 341f, 352f, 90f, 104f, 1500f, RegenStatus.COMPLETED)   // regen completata
    )

    val sceneCount: Int get() = SCENES.size

    /** Snapshot at [elapsedMs] since the demo started. */
    fun at(elapsedMs: Long): DpfData {
        val t = elapsedMs.coerceAtLeast(0L)
        val s = SCENES[((t / SCENE_MS) % SCENES.size).toInt()]
        val w = sin(2.0 * PI * (t % 9_000L) / 9_000.0).toFloat()     // smooth jitter, period 9 s
        return DpfData(
            sootPercentage      = s.soot,
            loadPercentage      = s.load,
            dpfDeltaPressureKpa = (s.dp + 0.3f * w).coerceAtLeast(0f),
            coolantTempC        = s.coolant + 0.6f * w,
            oilTempC            = s.oil + 0.5f * w,
            egtCelsius          = s.egtIn + 6f * w,
            egtPostDpfC         = s.egtOut + 6f * w,
            rpmValue            = s.rpm + 60f * w,
            regenStatus         = s.regen,
            kmSinceLastRegen    = 480L,
            bleConnected        = false      // simulated: the real link state stays untouched
        )
    }
}
