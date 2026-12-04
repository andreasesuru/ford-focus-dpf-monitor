package com.example.fordfocusdpfscan.ui.v6

import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.DpfRepository
import com.example.fordfocusdpfscan.data.RegenStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ═══════════════════════════════════════════════════════════════════════════════
// LiveHistory.kt — the last 5 minutes of live values, for the v6 Diagnosis chart
// and sparklines, plus a little regen bookkeeping for the dashboard message box.
//
// Tab screens are separate activities (finished on every tab switch), so this
// state lives at process level. Started once from FocusApp; samples
// DpfRepository every 2 s and stores nothing while the dongle is offline.
// ═══════════════════════════════════════════════════════════════════════════════

object LiveHistory {

    enum class Key { SOOT, LOAD, DP, EGT, EGT_OUT, RPM, SPEED, ELOAD, BOOST, COOL, OIL, VOLT, RAIL, IAT }

    const val SAMPLE_MS = 2_000L
    const val CAPACITY = 150                       // 150 × 2 s = 5 minutes

    private val lock = Any()
    private val rings = Key.values().associateWith { FloatArray(CAPACITY) { Float.NaN } }
    private var head = 0                           // next write index
    private var count = 0
    @Volatile private var started = false

    /** Wall-clock time of the last sample taken with the dongle connected (0 = never). */
    @Volatile var lastLiveAtMs: Long = 0L
        private set

    /** When the current active regen was first seen, or null when none is active. */
    @Volatile var regenActiveSinceMs: Long? = null
        private set

    /** Soot % drop of the last completed regen seen in this process, or null. */
    @Volatile var lastRegenSootDrop: Float? = null
        private set
    private var sootAtRegenStart: Float? = null

    fun start() {
        if (started) return
        started = true
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            while (true) {
                sample(DpfRepository.dpfData.value, System.currentTimeMillis())
                delay(SAMPLE_MS)
            }
        }
    }

    /** Visible for tests. */
    internal fun sample(d: DpfData, now: Long) {
        trackRegen(d, now)
        if (!d.bleConnected) return
        lastLiveAtMs = now
        synchronized(lock) {
            put(Key.SOOT, d.sootPercentage); put(Key.LOAD, d.loadPercentage)
            put(Key.DP, d.dpfDeltaPressureKpa); put(Key.EGT, d.egtCelsius)
            put(Key.EGT_OUT, d.egtPostDpfC); put(Key.RPM, d.rpmValue)
            put(Key.SPEED, d.speedKmh); put(Key.ELOAD, d.engineLoadPct)
            put(Key.BOOST, V6.boostBar(d)); put(Key.COOL, d.coolantTempC)
            put(Key.OIL, d.oilTempC); put(Key.VOLT, d.batteryVoltage)
            put(Key.RAIL, V6.railBar(d)); put(Key.IAT, d.intakeAirTempC)
            head = (head + 1) % CAPACITY
            if (count < CAPACITY) count++
        }
    }

    private fun put(k: Key, v: Float) {
        rings.getValue(k)[head] = if (v < 0f && k != Key.IAT) Float.NaN else v
    }

    private fun trackRegen(d: DpfData, now: Long) {
        when (d.regenStatus) {
            RegenStatus.ACTIVE -> if (regenActiveSinceMs == null) {
                regenActiveSinceMs = now
                sootAtRegenStart = d.sootPercentage.takeIf { it >= 0f }
            }
            RegenStatus.COMPLETED -> {
                val start = sootAtRegenStart
                if (start != null && d.sootPercentage >= 0f) lastRegenSootDrop = (start - d.sootPercentage).coerceAtLeast(0f)
                regenActiveSinceMs = null
                sootAtRegenStart = null
            }
            RegenStatus.INACTIVE -> { regenActiveSinceMs = null; sootAtRegenStart = null }
            RegenStatus.WARNING -> { /* keep */ }
        }
    }

    /** Chronological copy (oldest first) of the stored samples; NaN = no data. */
    fun series(k: Key): FloatArray = synchronized(lock) {
        val src = rings.getValue(k)
        FloatArray(count) { i -> src[(head - count + i + CAPACITY) % CAPACITY] }
    }

    /** Visible for tests. */
    internal fun reset() = synchronized(lock) {
        rings.values.forEach { it.fill(Float.NaN) }
        head = 0; count = 0; lastLiveAtMs = 0L
        regenActiveSinceMs = null; lastRegenSootDrop = null; sootAtRegenStart = null
    }
}
