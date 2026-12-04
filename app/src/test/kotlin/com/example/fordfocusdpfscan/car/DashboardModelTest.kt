package com.example.fordfocusdpfscan.car

import com.example.fordfocusdpfscan.ble.LinkPhase
import com.example.fordfocusdpfscan.data.DpfData
import com.example.fordfocusdpfscan.data.RegenStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// ═══════════════════════════════════════════════════════════════════════════════
// DashboardModelTest.kt — Unit tests for the Android Auto dashboard logic.
// ═══════════════════════════════════════════════════════════════════════════════

class DashboardModelTest {

    private val live = DpfData(
        sootPercentage = 31f, loadPercentage = 4f, dpfDeltaPressureKpa = 0.4f,
        coolantTempC = 86f, egtCelsius = 223f, egtPostDpfC = 231f,
        regenStatus = RegenStatus.INACTIVE, bleConnected = true)

    // ── Thresholds ────────────────────────────────────────────────────────────

    @Test fun coolantScaleMatchesAgreedBands() {
        assertEquals(Tone.COLD, DashThresholds.coolant(69.9f))
        assertEquals(Tone.WARN, DashThresholds.coolant(70f))
        assertEquals(Tone.WARN, DashThresholds.coolant(79.9f))
        assertEquals(Tone.OK,   DashThresholds.coolant(80f))
        assertEquals(Tone.OK,   DashThresholds.coolant(100f))
        assertEquals(Tone.BAD,  DashThresholds.coolant(100.1f))
        assertEquals(Tone.MUTED, DashThresholds.coolant(-1f))
    }

    @Test fun pctEgtAndDeltaPBands() {
        assertEquals(Tone.OK, DashThresholds.pct(99f));   assertEquals(Tone.WARN, DashThresholds.pct(100f))
        assertEquals(Tone.BAD, DashThresholds.pct(200f))
        assertEquals(Tone.OK, DashThresholds.egt(449f));  assertEquals(Tone.WARN, DashThresholds.egt(450f))
        assertEquals(Tone.BAD, DashThresholds.egt(550f))
        assertEquals(Tone.OK, DashThresholds.deltaP(7.9f)); assertEquals(Tone.WARN, DashThresholds.deltaP(8f))
        assertEquals(Tone.BAD, DashThresholds.deltaP(15f))
    }

    // ── Connection ────────────────────────────────────────────────────────────

    @Test fun linkViewMapping() {
        assertEquals(LinkView.DEMO, DashboardModel.linkView(false, null, demo = true))
        assertEquals(LinkView.CONNECTED, DashboardModel.linkView(true, LinkPhase.CONNECTED, demo = false))
        assertEquals(LinkView.SEARCHING, DashboardModel.linkView(false, LinkPhase.WAITING_RETRY, demo = false))
        assertEquals(LinkView.SEARCHING, DashboardModel.linkView(false, LinkPhase.CONNECTING, demo = false))
        assertEquals(LinkView.OFFLINE, DashboardModel.linkView(false, LinkPhase.BT_OFF, demo = false))
        assertEquals(LinkView.OFFLINE, DashboardModel.linkView(false, null, demo = false))
        assertEquals("Bluetooth spento", DashboardModel.linkSegment(LinkView.OFFLINE, LinkPhase.BT_OFF, null).text)
        assertEquals("Connesso · Android-Vlink",
            DashboardModel.linkSegment(LinkView.CONNECTED, LinkPhase.CONNECTED, "Android-Vlink").text)
    }

    // ── "Auto" tab rows ───────────────────────────────────────────────────────

    @Test fun paneRowsHaveConstantTitlesAndExplicitEgtLabels() {
        val link = DashboardModel.linkSegment(LinkView.CONNECTED, LinkPhase.CONNECTED, "Android-Vlink")
        val rows = DashboardModel.paneRows(live, LinkView.CONNECTED, link)
        assertEquals(listOf("Rigenerazione", "Filtro DPF", "Temperature", "Connessione"), rows.map { it.title })
        val temps = rows[2].segments.map { it.text }
        assertEquals(listOf("EGT in 223°", "EGT out 231°", "Motore 86°"), temps)
        assertEquals("Inattiva, puoi spegnere", rows[0].segments[0].text)
        assertEquals(Tone.OK, rows[2].segments[2].tone)
    }

    @Test fun offlineMutesEveryDataTone() {
        val link = DashboardModel.linkSegment(LinkView.OFFLINE, LinkPhase.WAITING_RETRY, null)
        val rows = DashboardModel.paneRows(live.copy(bleConnected = false), LinkView.OFFLINE, link)
        rows.dropLast(1).flatMap { it.segments }.forEach { assertEquals(Tone.MUTED, it.tone) }
        assertEquals("Dati fermi", rows[0].segments[0].text)
        DashboardModel.gridTiles(live, LinkView.OFFLINE).forEach {
            val tone = when (it) { is GridTileModel.Ring -> it.tone; is GridTileModel.RegenIcon -> it.tone }
            assertEquals(Tone.MUTED, tone)
        }
    }

    @Test fun missingValuesShowDoubleDash() {
        assertEquals("--", DashboardModel.int(-1f))
        assertEquals("--", DashboardModel.dec1(-1f))
        assertEquals("0,4", DashboardModel.dec1(0.4f))
    }

    // ── "Valori" tab tiles ────────────────────────────────────────────────────

    @Test fun gridTitlesNeverChangeAcrossStates() {
        // Refresh rule: same item count and titles in every state, so updates are "refreshes".
        val states = listOf(
            live, live.copy(regenStatus = RegenStatus.ACTIVE, egtCelsius = 612f),
            live.copy(sootPercentage = -1f, coolantTempC = -1f))
        for (s in states) for (v in LinkView.values()) {
            assertEquals(DashboardModel.GRID_TITLES, DashboardModel.gridTiles(s, v).map { it.title })
        }
    }

    @Test fun ringFractionsAreClampedAndCoolantUsesItsOwnScale() {
        val tiles = DashboardModel.gridTiles(live.copy(sootPercentage = 500f, coolantTempC = 85f), LinkView.CONNECTED)
        val soot = tiles[0] as GridTileModel.Ring
        val cool = tiles[5] as GridTileModel.Ring
        assertEquals(1f, soot.fraction, 1e-6f)
        assertEquals((85f - 40f) / 90f, cool.fraction, 1e-6f)
        assertEquals(Tone.OK, cool.tone)
    }

    // ── Texts ─────────────────────────────────────────────────────────────────

    @Test fun noLongDashesInVisibleTexts() {
        val texts = RegenStatus.values().flatMap { listOfNotNull(DashboardModel.regenText(it), DashboardModel.regenToast(it)) } +
            LinkView.values().map { DashboardModel.linkSegment(it, LinkPhase.BT_OFF, "X").text }
        texts.forEach { assertFalse("long dash in: $it", it.contains('—') || it.contains('–')) }
        assertNull(DashboardModel.regenToast(RegenStatus.INACTIVE))
    }

    @Test fun contentKeyChangesOnlyWithVisibleContent() {
        val link = DashboardModel.linkSegment(LinkView.CONNECTED, null, "V")
        fun key(d: DpfData) = DashboardModel.contentKey(
            DashboardModel.paneRows(d, LinkView.CONNECTED, link), DashboardModel.gridTiles(d, LinkView.CONNECTED),
            DashboardModel.carTone(d, LinkView.CONNECTED))
        assertEquals(key(live), key(live.copy(egtCelsius = 223.2f)))       // same rounded value
        assertNotEquals(key(live), key(live.copy(egtCelsius = 230f)))
    }

    // ── Demo data ─────────────────────────────────────────────────────────────

    @Test fun demoCyclesThroughTheWholeRegenLifecycle() {
        val seen = (0 until DemoTelemetry.sceneCount).map { DemoTelemetry.at(it * DemoTelemetry.SCENE_MS + 1_000L).regenStatus }.toSet()
        assertEquals(RegenStatus.values().toSet(), seen)
        val d = DemoTelemetry.at(123_456L)
        assertFalse(d.bleConnected)
        assertTrue(d.egtCelsius > 0f && d.coolantTempC > 0f && d.dpfDeltaPressureKpa >= 0f)
    }
}
