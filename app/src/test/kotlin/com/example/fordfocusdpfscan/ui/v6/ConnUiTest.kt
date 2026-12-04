package com.example.fordfocusdpfscan.ui.v6

import com.example.fordfocusdpfscan.ble.ConnectionStatus
import com.example.fordfocusdpfscan.ble.LinkPhase
import com.example.fordfocusdpfscan.data.DpfData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Unit tests for the v6 connection chip / strip mapping and the live history ring.

class ConnUiTest {

    private val now = 1_000_000L

    @Test fun connected_isOn_withoutStrip() {
        val l = ConnUi.map(ConnectionStatus(LinkPhase.CONNECTED), hasPermission = true, hasSavedDongle = true, nowMs = now)
        assertEquals(LinkLook.ON, l.look)
        assertEquals("Connesso", l.chip)
        assertNull(l.strip)
    }

    @Test fun scanning_isSearching_withAttempt() {
        val l = ConnUi.map(ConnectionStatus(LinkPhase.SCANNING, attempt = 3), true, true, now)
        assertEquals(LinkLook.SEARCHING, l.look)
        assertEquals("Ricerca del dongle · tentativo 3", l.strip)
        assertEquals(StripAction.DETAILS, l.action)
    }

    @Test fun shortRetry_isSearching_longRetry_isOff() {
        val soon = ConnUi.map(ConnectionStatus(LinkPhase.WAITING_RETRY, attempt = 2, nextRetryAtMs = now + 8_000L), true, true, now)
        assertEquals(LinkLook.SEARCHING, soon.look)
        assertEquals("Ricerca del dongle · tentativo 2 · prossimo tra 8 s", soon.strip)

        val later = ConnUi.map(ConnectionStatus(LinkPhase.WAITING_RETRY, attempt = 9, nextRetryAtMs = now + 120_000L), true, true, now)
        assertEquals(LinkLook.OFF, later.look)
        assertEquals("Dongle non raggiungibile · riprovo tra 2 min", later.strip)
        assertEquals(StripAction.RETRY, later.action)
    }

    @Test fun missingPermission_asksToGrant() {
        val l = ConnUi.map(null, hasPermission = false, hasSavedDongle = true, nowMs = now)
        assertEquals(LinkLook.OFF, l.look)
        assertEquals(StripAction.GRANT, l.action)
    }

    @Test fun noService_noDongle_opensPicker() {
        assertEquals(StripAction.PICK, ConnUi.map(null, true, hasSavedDongle = false, nowMs = now).action)
        assertEquals(StripAction.CONNECT, ConnUi.map(null, true, hasSavedDongle = true, nowMs = now).action)
    }

    @Test fun btOff_and_notBonded_openSettings() {
        assertEquals(StripAction.BT_SETTINGS, ConnUi.map(ConnectionStatus(LinkPhase.BT_OFF), true, true, now).action)
        assertEquals(StripAction.BT_SETTINGS, ConnUi.map(ConnectionStatus(LinkPhase.NOT_BONDED), true, true, now).action)
    }

    @Test fun texts_haveNoLongDash() {
        for (phase in LinkPhase.values()) {
            val s = ConnectionStatus(phase, attempt = 1, nextRetryAtMs = now + 5_000L)
            val l = ConnUi.map(s, true, true, now)
            assertFalse("$phase strip", (l.strip ?: "").contains('—'))
            assertFalse("$phase summary", s.summary(now).contains('—'))
        }
    }

    @Test fun ago_formats() {
        assertEquals("mai", ConnUi.ago(0L, now))
        assertEquals("adesso", ConnUi.ago(now - 1_000L, now))
        assertEquals("12 s fa", ConnUi.ago(now - 12_000L, now))
        assertEquals("3 min fa", ConnUi.ago(now - 180_000L, now))
    }

    @Test fun liveHistory_recordsOnlyWhileConnected_oldestFirst() {
        LiveHistory.reset()
        LiveHistory.sample(DpfData(sootPercentage = 40f, bleConnected = false), now)
        assertEquals(0, LiveHistory.series(LiveHistory.Key.SOOT).size)

        LiveHistory.sample(DpfData(sootPercentage = 41f, bleConnected = true), now + 2_000L)
        LiveHistory.sample(DpfData(sootPercentage = -1f, bleConnected = true), now + 4_000L)
        LiveHistory.sample(DpfData(sootPercentage = 43f, bleConnected = true), now + 6_000L)
        val s = LiveHistory.series(LiveHistory.Key.SOOT)
        assertEquals(3, s.size)
        assertEquals(41f, s[0])
        assertTrue(s[1].isNaN())
        assertEquals(43f, s[2])
        assertEquals(now + 6_000L, LiveHistory.lastLiveAtMs)
    }

    @Test fun liveHistory_ringKeepsLastFiveMinutes() {
        LiveHistory.reset()
        repeat(LiveHistory.CAPACITY + 10) { i ->
            LiveHistory.sample(DpfData(rpmValue = i.toFloat(), bleConnected = true), now + i * 2_000L)
        }
        val s = LiveHistory.series(LiveHistory.Key.RPM)
        assertEquals(LiveHistory.CAPACITY, s.size)
        assertEquals(10f, s.first())
        assertEquals((LiveHistory.CAPACITY + 9).toFloat(), s.last())
    }
}
