package com.example.fordfocusdpfscan.ble

import com.example.fordfocusdpfscan.data.ConnectionState

// ═══════════════════════════════════════════════════════════════════════════════
// LinkSupervision.kt — Pure (no Android deps) building blocks for the OBD2 link.
//
// BleManager owns the Bluetooth I/O; the DECISIONS live here so they can be
// unit-tested on the JVM:
//
//   • SppStrategy       — which RFCOMM socket flavour to try on attempt N
//   • ReconnectBackoff  — retry cadence (fast exponential, then a slow heartbeat)
//   • LinkWatchdog      — "is the dongle still answering?" liveness verdict
//   • ElmHandshake      — did the ELM327 really answer the init handshake?
//   • ElmProfiles       — name heuristics for known ELM327 dongles
//   • LinkPhase / ConnectionStatus — rich status exposed to the phone UI and
//                         the Android Auto screen
// ═══════════════════════════════════════════════════════════════════════════════

/**
 * RFCOMM socket flavours, tried in rotation across connect attempts.
 *
 * After the dongle is power-cycled the Android stack can keep failing the SDP
 * lookup that the "secure" socket depends on; the insecure socket and the
 * hard-wired channel-1 socket skip parts of that path, so rotating gives every
 * attempt a different chance instead of repeating the same failure.
 */
enum class SppStrategy(val label: String) {
    /** createRfcommSocketToServiceRecord(SPP_UUID) — standard, SDP + pairing. */
    SECURE("secure"),
    /** createInsecureRfcommSocketToServiceRecord(SPP_UUID) — no link-key phase. */
    INSECURE("insecure"),
    /** Reflection createRfcommSocket(1) — skips SDP entirely (channel 1). */
    REFLECTION_CH1("channel-1");

    companion object {
        /** Strategy for the 1-based [attempt] number: secure → insecure → ch.1 → secure … */
        fun forAttempt(attempt: Int): SppStrategy {
            val all = values()
            val idx = ((attempt - 1) % all.size + all.size) % all.size
            return all[idx]
        }
    }
}

/**
 * Retry schedule for the connection supervisor.
 *
 *   attempt 1…  : base · factor^(n-1), capped at [capMs], ±[jitterFraction] jitter
 *   after [slowAfterMs] without a link: a slow heartbeat of [slowMinMs]…[slowMaxMs]
 *                 (instead of giving up — the dongle may simply be unplugged
 *                 for a day; one cheap attempt a minute keeps the app alive).
 *
 * "Elapsed" is measured from the last time the supervisor was (re-)armed, so
 * any manual trigger (Ricollega, app foreground, AA session, BT turned on)
 * starts again from the fast end.
 */
class ReconnectBackoff(
    val baseMs: Long = 1_500L,
    val capMs: Long = 15_000L,
    val factor: Double = 1.7,
    val slowAfterMs: Long = 10 * 60_000L,
    val slowMinMs: Long = 45_000L,
    val slowMaxMs: Long = 60_000L,
    val jitterFraction: Double = 0.2,
    private val random: () -> Double = { Math.random() }
) {
    /** Delay before the next attempt, after [attempt] (1-based) failed. */
    fun delayFor(attempt: Int, elapsedSinceArmedMs: Long): Long {
        if (elapsedSinceArmedMs >= slowAfterMs) {
            return slowMinMs + (random().coerceIn(0.0, 1.0) * (slowMaxMs - slowMinMs)).toLong()
        }
        val n = (attempt - 1).coerceAtLeast(0)
        var raw = baseMs.toDouble()
        repeat(n) { raw = (raw * factor).coerceAtMost(capMs.toDouble()) }
        val jitter = 1.0 - jitterFraction + 2.0 * jitterFraction * random().coerceIn(0.0, 1.0)
        val floor = (baseMs * (1.0 - jitterFraction)).toLong()
        return (raw * jitter).toLong().coerceIn(floor, capMs)
    }
}

/**
 * Liveness verdict for an established link.
 *
 * The dongle is declared dead only when BOTH hold:
 *   1. [maxConsecutiveTimeouts] commands in a row got no reply, AND
 *   2. no byte at all has arrived from the dongle for [silenceLimitMs].
 *
 * (2) matters: a car that is switched off makes the ELM327 answer "NO DATA" /
 * "UNABLE TO CONNECT" — that is a live dongle, not a dead link — and the ELM
 * can legitimately take seconds to finish "SEARCHING…" while still emitting
 * bytes. Only total silence means the link is gone.
 */
class LinkWatchdog(
    val maxConsecutiveTimeouts: Int = 5,
    val silenceLimitMs: Long = 15_000L
) {
    private var consecutive = 0

    @Synchronized fun reset() { consecutive = 0 }

    /** Any reply (even "NO DATA" / "?") proves the dongle is answering. */
    @Synchronized fun onResponse() { consecutive = 0 }

    /** A command timed out (or could not be written). Returns the streak length. */
    @Synchronized fun onTimeout(): Int { consecutive++; return consecutive }

    @Synchronized fun consecutiveTimeouts(): Int = consecutive

    /** [lastRxMs] = wall-clock time of the last byte received from the dongle. */
    @Synchronized fun isLinkDead(nowMs: Long, lastRxMs: Long): Boolean =
        consecutive >= maxConsecutiveTimeouts && (nowMs - lastRxMs) >= silenceLimitMs
}

/**
 * Decides whether the ELM327 init handshake genuinely succeeded.
 *
 * A dongle's Bluetooth module accepts the RFCOMM connection BEFORE the ELM chip
 * behind it is ready, so "socket connected" must never be reported as
 * "connected": ATZ must show the ELM banner, or ATE0 must answer "OK".
 */
object ElmHandshake {
    fun isAlive(atzReply: String?, ate0Reply: String?): Boolean =
        showsElm(atzReply) || showsElm(ate0Reply)

    private fun showsElm(reply: String?): Boolean {
        if (reply.isNullOrBlank()) return false
        val u = reply.uppercase()
        return u.contains("ELM") || u.contains("OK")
    }
}

/** Name heuristics for ELM327-style dongles (used when no device is saved yet). */
object ElmProfiles {
    private val PREFIXES = listOf(
        "ios-vlink", "android-vlink", "vlink", "obd", "elm", "vgate", "icar",
        "veepeak", "viecar", "konnwei"
    )
    private val CONTAINS = listOf("vlink", "obdii", "elm327")

    /** True when [name] looks like an OBD2/ELM327 adapter. Never true for null/blank. */
    fun looksLikeElm(name: String?): Boolean {
        val n = name?.trim()?.lowercase().orEmpty()
        if (n.isEmpty()) return false
        return PREFIXES.any { n.startsWith(it) } || CONTAINS.any { n.contains(it) }
    }

    /** "Android-Vlink" is the Classic-Bluetooth (SPP) personality of the dongle. */
    fun isClassicSppName(name: String?): Boolean =
        name?.trim()?.lowercase()?.startsWith("android-") == true

    /** "IOS-Vlink" is the BLE-only personality. */
    fun isBleOnlyName(name: String?): Boolean =
        name?.trim()?.lowercase()?.startsWith("ios-") == true
}

// ═══════════════════════════════════════════════════════════════════════════════
// Status exposed to the UI
// ═══════════════════════════════════════════════════════════════════════════════

/** Fine-grained phase of the OBD2 link (a superset of [ConnectionState]). */
enum class LinkPhase {
    /** Nothing requested (fresh start or the user pressed Disconnect). */
    IDLE,
    /** The Bluetooth adapter is off (or absent) — waiting for it. */
    BT_OFF,
    /** BLUETOOTH_CONNECT / SCAN permission missing — waiting for the user. */
    NO_PERMISSION,
    /** The saved Classic-BT dongle is no longer paired in Android settings. */
    NOT_BONDED,
    /** BLE scan in progress. */
    SCANNING,
    /** Opening the RFCOMM socket / GATT link. */
    CONNECTING,
    /** Link open — running the ELM327 init handshake. */
    HANDSHAKE,
    /** Handshake done, polling live data. */
    CONNECTED,
    /** An attempt failed or the link dropped — a retry is scheduled. */
    WAITING_RETRY;

    /** Collapses the phase onto the legacy 4-state enum used across the app. */
    fun toConnectionState(): ConnectionState = when (this) {
        SCANNING   -> ConnectionState.SCANNING
        CONNECTING, HANDSHAKE -> ConnectionState.CONNECTING
        CONNECTED  -> ConnectionState.CONNECTED
        else       -> ConnectionState.DISCONNECTED
    }
}

/**
 * Snapshot of what the connection supervisor is doing — everything the phone
 * UI / Android Auto screen needs to say *why* it is not connected yet.
 *
 * @param attempt        1-based attempt counter since the supervisor was armed (0 = none yet)
 * @param nextRetryAtMs  wall-clock time of the next scheduled attempt (0 = none scheduled)
 * @param detail         last error / reason in plain Italian ("Bluetooth spento", …) or null
 * @param deviceName     dongle being used (null if unknown)
 * @param strategy       SPP socket flavour in use for the current attempt (null for BLE)
 */
data class ConnectionStatus(
    val phase: LinkPhase = LinkPhase.IDLE,
    val attempt: Int = 0,
    val nextRetryAtMs: Long = 0L,
    val detail: String? = null,
    val deviceName: String? = null,
    val strategy: String? = null
) {
    /** Milliseconds until the next scheduled attempt, or 0 when none is scheduled. */
    fun nextRetryInMs(nowMs: Long = System.currentTimeMillis()): Long =
        if (nextRetryAtMs > 0L) (nextRetryAtMs - nowMs).coerceAtLeast(0L) else 0L

    /** One-line, human-readable (Italian) summary for UI / Android Auto rows. */
    fun summary(nowMs: Long = System.currentTimeMillis()): String {
        val dev = deviceName?.takeIf { it.isNotBlank() }
        return when (phase) {
            LinkPhase.IDLE          -> "Non connesso"
            LinkPhase.BT_OFF        -> "Bluetooth spento — attivalo per ricollegarti"
            LinkPhase.NO_PERMISSION -> "Permesso Bluetooth mancante"
            LinkPhase.NOT_BONDED    -> "Dongle non associato — associalo da Impostazioni › Bluetooth"
            LinkPhase.SCANNING      -> "Ricerca dongle…" + attemptSuffix()
            LinkPhase.CONNECTING    -> "Connessione a ${dev ?: "dongle"}…" + attemptSuffix()
            LinkPhase.HANDSHAKE     -> "Avvio ELM327…"
            LinkPhase.CONNECTED     -> "Connesso" + (dev?.let { " a $it" } ?: "")
            LinkPhase.WAITING_RETRY -> {
                val secs = (nextRetryInMs(nowMs) + 999L) / 1000L
                val head = detail ?: "Dongle non raggiungibile"
                head + attemptSuffix() + if (secs > 0) " · riprovo tra ${secs}s" else ""
            }
        }
    }

    private fun attemptSuffix(): String = if (attempt > 0) " · tentativo $attempt" else ""
}
