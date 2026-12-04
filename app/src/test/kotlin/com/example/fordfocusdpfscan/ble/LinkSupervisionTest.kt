package com.example.fordfocusdpfscan.ble

import com.example.fordfocusdpfscan.data.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// ═══════════════════════════════════════════════════════════════════════════════
// LinkSupervisionTest.kt — Unit tests for the pure connection-supervision logic
// (strategy rotation, back-off, watchdog, ELM handshake, status text).
//
// Run on the JVM (no emulator): ./gradlew testDebugUnitTest
// ═══════════════════════════════════════════════════════════════════════════════

class LinkSupervisionTest {

    // ── SppStrategy rotation ──────────────────────────────────────────────────

    @Test fun strategy_rotatesSecureInsecureChannel1() {
        val seq = (1..7).map { SppStrategy.forAttempt(it) }
        assertEquals(
            listOf(
                SppStrategy.SECURE, SppStrategy.INSECURE, SppStrategy.REFLECTION_CH1,
                SppStrategy.SECURE, SppStrategy.INSECURE, SppStrategy.REFLECTION_CH1,
                SppStrategy.SECURE
            ), seq
        )
    }

    @Test fun strategy_isSafeForZeroAndNegativeAttempts() {
        assertEquals(SppStrategy.SECURE, SppStrategy.forAttempt(1))
        // Must not throw / index out of range.
        SppStrategy.forAttempt(0)
        SppStrategy.forAttempt(-5)
    }

    // ── ReconnectBackoff ──────────────────────────────────────────────────────

    private fun noJitter() = ReconnectBackoff(random = { 0.5 })

    @Test fun backoff_growsFromBaseToCap() {
        val b = noJitter()
        val d = (1..8).map { b.delayFor(it, elapsedSinceArmedMs = 0L) }
        assertTrue("attempt 1 ≈ 1500 ms: ${d[0]}", Math.abs(d[0] - 1_500L) <= 2L)
        assertTrue("attempt 2 ≈ 2550 ms: ${d[1]}", Math.abs(d[1] - 2_550L) <= 3L)
        assertTrue("attempt 3 ≈ 4335 ms: ${d[2]}", Math.abs(d[2] - 4_335L) <= 4L)
        assertEquals(15_000L, d[7])
        for (i in 1 until d.size) assertTrue("non-decreasing at $i: $d", d[i] >= d[i - 1])
        assertTrue("never above the cap", d.all { it <= 15_000L })
    }

    @Test fun backoff_jitterStaysWithinBounds() {
        for (r in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
            val b = ReconnectBackoff(random = { r })
            for (attempt in 1..30) {
                val d = b.delayFor(attempt, 0L)
                assertTrue("attempt $attempt r=$r → $d too small", d >= 1_200L)
                assertTrue("attempt $attempt r=$r → $d too big", d <= 15_000L)
            }
        }
    }

    @Test fun backoff_switchesToSlowHeartbeatAfterTenMinutes_neverGivesUp() {
        val lo = ReconnectBackoff(random = { 0.0 }).delayFor(40, 10 * 60_000L)
        val hi = ReconnectBackoff(random = { 1.0 }).delayFor(40, 10 * 60_000L)
        assertEquals(45_000L, lo)
        assertEquals(60_000L, hi)
        // Still fast just before the threshold.
        assertTrue(ReconnectBackoff(random = { 0.5 }).delayFor(40, 10 * 60_000L - 1) <= 15_000L)
        // And it keeps going an hour later.
        assertTrue(noJitter().delayFor(500, 60 * 60_000L) in 45_000L..60_000L)
    }

    @Test fun backoff_zeroOrNegativeAttemptIsTreatedAsFirst() {
        assertEquals(noJitter().delayFor(1, 0L), noJitter().delayFor(0, 0L))
        assertEquals(noJitter().delayFor(1, 0L), noJitter().delayFor(-3, 0L))
    }

    // ── LinkWatchdog ──────────────────────────────────────────────────────────

    @Test fun watchdog_needsBothTimeoutsAndSilence() {
        val w = LinkWatchdog(maxConsecutiveTimeouts = 5, silenceLimitMs = 15_000L)
        repeat(4) { w.onTimeout() }
        assertFalse("4 timeouts, long silence → not yet", w.isLinkDead(nowMs = 100_000L, lastRxMs = 0L))
        w.onTimeout()
        assertFalse("5 timeouts but bytes arrived 5 s ago → ELM still talking", w.isLinkDead(100_000L, 95_000L))
        assertTrue("5 timeouts and 15 s of silence → dead", w.isLinkDead(100_000L, 85_000L))
    }

    @Test fun watchdog_anyResponseResetsTheStreak() {
        val w = LinkWatchdog()
        repeat(10) { w.onTimeout() }
        w.onResponse()                     // even "NO DATA" counts
        assertEquals(0, w.consecutiveTimeouts())
        assertFalse(w.isLinkDead(1_000_000L, 0L))
    }

    @Test fun watchdog_resetClearsStreak() {
        val w = LinkWatchdog()
        repeat(7) { w.onTimeout() }
        w.reset()
        assertEquals(0, w.consecutiveTimeouts())
        assertEquals(1, w.onTimeout())
    }

    // ── ElmHandshake ──────────────────────────────────────────────────────────

    @Test fun handshake_requiresARealElmReply() {
        assertFalse(ElmHandshake.isAlive(null, null))
        assertFalse(ElmHandshake.isAlive("", "  "))
        assertFalse("stale/garbage reply is not a handshake", ElmHandshake.isAlive("NO DATA >", "? >"))
    }

    @Test fun handshake_acceptsBannerOrOk() {
        assertTrue(ElmHandshake.isAlive("ATZ  ELM327 v2.1 >", null))
        assertTrue(ElmHandshake.isAlive(null, "ATE0 OK >"))
        assertTrue(ElmHandshake.isAlive("elm327 v1.5", "?"))
        assertTrue(ElmHandshake.isAlive("garbage", "OK"))
    }

    // ── ElmProfiles ───────────────────────────────────────────────────────────

    @Test fun profiles_matchKnownDongles() {
        for (n in listOf("IOS-Vlink", "Android-Vlink", "OBDII", "OBD2 Scanner", "ELM327", "Vgate iCar Pro",
            "  vlink-1234", "Veepeak OBDCheck BLE", "My ELM327 clone")) {
            assertTrue("should match: $n", ElmProfiles.looksLikeElm(n))
        }
    }

    @Test fun profiles_neverMatchRandomDevicesOrBlank() {
        for (n in listOf(null, "", "   ", "Galaxy Watch5", "JBL Flip 6", "Ford SYNC", "Mi Band 7", "Tile")) {
            assertFalse("should NOT match: $n", ElmProfiles.looksLikeElm(n))
        }
    }

    @Test fun profiles_transportPersonalities() {
        assertTrue(ElmProfiles.isClassicSppName("Android-Vlink"))
        assertFalse(ElmProfiles.isClassicSppName("IOS-Vlink"))
        assertTrue(ElmProfiles.isBleOnlyName("IOS-Vlink"))
        assertFalse(ElmProfiles.isBleOnlyName(null))
    }

    // ── LinkPhase / ConnectionStatus ──────────────────────────────────────────

    @Test fun phase_mapsOntoLegacyConnectionState() {
        assertEquals(ConnectionState.DISCONNECTED, LinkPhase.IDLE.toConnectionState())
        assertEquals(ConnectionState.DISCONNECTED, LinkPhase.BT_OFF.toConnectionState())
        assertEquals(ConnectionState.DISCONNECTED, LinkPhase.NO_PERMISSION.toConnectionState())
        assertEquals(ConnectionState.DISCONNECTED, LinkPhase.NOT_BONDED.toConnectionState())
        assertEquals(ConnectionState.DISCONNECTED, LinkPhase.WAITING_RETRY.toConnectionState())
        assertEquals(ConnectionState.SCANNING, LinkPhase.SCANNING.toConnectionState())
        assertEquals(ConnectionState.CONNECTING, LinkPhase.CONNECTING.toConnectionState())
        assertEquals(ConnectionState.CONNECTING, LinkPhase.HANDSHAKE.toConnectionState())
        assertEquals(ConnectionState.CONNECTED, LinkPhase.CONNECTED.toConnectionState())
    }

    @Test fun status_summaryShowsAttemptAndCountdown() {
        val now = 1_000_000L
        val s = ConnectionStatus(
            LinkPhase.WAITING_RETRY, attempt = 3, nextRetryAtMs = now + 8_000L,
            detail = "Dongle non raggiungibile"
        )
        assertEquals(8_000L, s.nextRetryInMs(now))
        assertEquals("Dongle non raggiungibile · tentativo 3 · riprovo tra 8s", s.summary(now))
    }

    @Test fun status_countdownNeverNegativeAndSummariesAreSane() {
        val now = 5_000L
        assertEquals(0L, ConnectionStatus(nextRetryAtMs = 1_000L).nextRetryInMs(now))
        assertEquals(0L, ConnectionStatus().nextRetryInMs(now))
        assertEquals("Connesso a Android-Vlink",
            ConnectionStatus(LinkPhase.CONNECTED, deviceName = "Android-Vlink").summary(now))
        assertEquals("Ricerca dongle… · tentativo 2",
            ConnectionStatus(LinkPhase.SCANNING, attempt = 2).summary(now))
        assertTrue(ConnectionStatus(LinkPhase.BT_OFF).summary(now).contains("Bluetooth spento"))
        assertTrue(ConnectionStatus(LinkPhase.NOT_BONDED).summary(now).contains("non associato"))
    }
}
