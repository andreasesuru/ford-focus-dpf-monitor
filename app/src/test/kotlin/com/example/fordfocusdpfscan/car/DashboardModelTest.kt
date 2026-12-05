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
        coolantTempC = 86f, egtCelsius = 223f, egtPostDpfC = 231f, oilTempC = 95f,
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

    @Test fun oilBandsAreSharedWithThePhone() {
        assertEquals(Tone.OK, DashThresholds.oil(110f));   assertEquals(Tone.WARN, DashThresholds.oil(110.5f))
        assertEquals(Tone.WARN, DashThresholds.oil(125f)); assertEquals(Tone.BAD, DashThresholds.oil(125.5f))
        assertEquals(Tone.MUTED, DashThresholds.oil(-1f))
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

    @Test fun reconnectIconTintFollowsTheLink() {
        assertEquals(Tone.OK,   DashboardModel.linkTone(LinkView.CONNECTED))
        assertEquals(Tone.WARN, DashboardModel.linkTone(LinkView.SEARCHING))
        assertEquals(Tone.BAD,  DashboardModel.linkTone(LinkView.OFFLINE))
        assertEquals(Tone.INFO, DashboardModel.linkTone(LinkView.DEMO))
    }

    // ── "Auto" rows ───────────────────────────────────────────────────────────

    @Test fun threeRowsWithConstantTitlesAndCompactTexts() {
        val link = DashboardModel.linkSegment(LinkView.CONNECTED, LinkPhase.CONNECTED, "Android-Vlink")
        val rows = DashboardModel.paneRows(live, LinkView.CONNECTED, link)
        assertEquals(listOf("Rigenerazione", "Filtro DPF", "Temperature"), rows.map { it.title })
        assertEquals(listOf(RowIcon.FAP, RowIcon.GAUGE, RowIcon.TEMP), rows.map { it.icon })
        assertEquals("Inattiva, puoi spegnere", rows[0].segments[0].text)
        assertEquals(listOf("Soot 31 %", "Load 4 %", "ΔP 0,4 kPa"), rows[1].segments.map { it.text })
        assertEquals(listOf("EGT in 223°", "out 231°", "Motore 86°"), rows[2].segments.map { it.text })
        assertEquals(Tone.OK, rows[2].segments[2].tone)
    }

    @Test fun rowTelltaleTakesTheWorstToneOfItsRow() {
        val link = DashboardModel.linkSegment(LinkView.CONNECTED, null, "V")
        val hot = live.copy(egtCelsius = 600f, coolantTempC = 75f, regenStatus = RegenStatus.ACTIVE)
        val rows = DashboardModel.paneRows(hot, LinkView.CONNECTED, link)
        assertEquals(Tone.BAD, rows[0].iconTone)
        assertEquals(Tone.OK, rows[1].iconTone)
        assertEquals(Tone.BAD, rows[2].iconTone)
        assertEquals(Tone.WARN, DashboardModel.worst(listOf(Tone.OK, Tone.WARN, Tone.COLD)))
        assertEquals(Tone.OK, DashboardModel.worst(listOf(Tone.OK, Tone.COLD)))
        assertEquals(Tone.MUTED, DashboardModel.worst(listOf(Tone.MUTED, Tone.MUTED)))
    }

    @Test fun offlineSaysWhyAndMutesEveryDataTone() {
        val link = DashboardModel.linkSegment(LinkView.OFFLINE, LinkPhase.WAITING_RETRY, null)
        val rows = DashboardModel.paneRows(live.copy(bleConnected = false), LinkView.OFFLINE, link)
        assertEquals("Dongle offline, dati fermi", rows[0].segments[0].text)
        assertEquals(Tone.WARN, rows[0].segments[0].tone)
        rows.drop(1).flatMap { it.segments }.forEach { assertEquals(Tone.MUTED, it.tone) }
        rows.drop(1).forEach { assertEquals(Tone.MUTED, it.iconTone) }
        DashboardModel.gridTiles(live, LinkView.OFFLINE).forEach {
            val tone = when (it) { is GridTileModel.Ring -> it.tone; is GridTileModel.RegenIcon -> it.tone }
            assertEquals(Tone.MUTED, tone)
        }
        val searching = DashboardModel.linkSegment(LinkView.SEARCHING, LinkPhase.SCANNING, null)
        assertEquals("Ricerca dongle, dati fermi",
            DashboardModel.paneRows(live, LinkView.SEARCHING, searching)[0].segments[0].text)
    }

    @Test fun missingValuesShowDoubleDash() {
        assertEquals("--", DashboardModel.int(-1f))
        assertEquals("--", DashboardModel.dec1(-1f))
        assertEquals("0,4", DashboardModel.dec1(0.4f))
    }

    // ── "Valori" tiles ────────────────────────────────────────────────────────

    @Test fun eightTilesWithTitlesThatNeverChange() {
        // Refresh rule: same item count and titles in every state, so updates are "refreshes".
        assertEquals(listOf("Soot", "Load", "Rigenerazione", "ΔP filtro",
            "EGT ingresso", "EGT uscita", "Refrigerante", "Olio"), DashboardModel.GRID_TITLES)
        val states = listOf(
            live, live.copy(regenStatus = RegenStatus.ACTIVE, egtCelsius = 612f),
            live.copy(sootPercentage = -1f, coolantTempC = -1f, oilTempC = -1f))
        for (s in states) for (v in LinkView.values()) {
            assertEquals(DashboardModel.GRID_TITLES, DashboardModel.gridTiles(s, v).map { it.title })
        }
    }

    @Test fun dialFractionsAreClampedAndUseTheirOwnScales() {
        val tiles = DashboardModel.gridTiles(
            live.copy(sootPercentage = 500f, coolantTempC = 85f, egtPostDpfC = 350f, oilTempC = 115f), LinkView.CONNECTED)
        val soot = tiles[0] as GridTileModel.Ring
        val egtOut = tiles[5] as GridTileModel.Ring
        val cool = tiles[6] as GridTileModel.Ring
        val oil = tiles[7] as GridTileModel.Ring
        assertEquals(1f, soot.fraction, 1e-6f)
        assertEquals(0.5f, egtOut.fraction, 1e-6f)
        assertEquals("350", egtOut.valueText)
        assertEquals((85f - 40f) / 90f, cool.fraction, 1e-6f)
        assertEquals(Tone.OK, cool.tone)
        assertEquals((115f - 40f) / 100f, oil.fraction, 1e-6f)
        assertEquals(Tone.WARN, oil.tone)
        assertTrue(tiles.filterIsInstance<GridTileModel.Ring>().all { it.ticks in 4..8 })
    }

    // ── Texts ─────────────────────────────────────────────────────────────────

    @Test fun noLongDashesInVisibleTexts() {
        val link = DashboardModel.linkSegment(LinkView.OFFLINE, LinkPhase.BT_OFF, "X")
        val texts = RegenStatus.values().flatMap { listOfNotNull(DashboardModel.regenText(it), DashboardModel.regenToast(it)) } +
            LinkView.values().map { DashboardModel.linkSegment(it, LinkPhase.BT_OFF, "X").text } +
            LinkView.values().flatMap { v -> DashboardModel.paneRows(live, v, link).flatMap { r -> r.segments.map { it.text } } } +
            DashboardModel.GRID_TITLES + listOf(DashboardModel.TITLE_AUTO, DashboardModel.TITLE_VALUES)
        texts.forEach { assertFalse("long dash in: $it", it.contains('—') || it.contains('–')) }
        assertNull(DashboardModel.regenToast(RegenStatus.INACTIVE))
    }

    @Test fun screenKeysChangeOnlyWithWhatEachScreenShows() {
        val link = DashboardModel.linkSegment(LinkView.CONNECTED, null, "V")
        fun auto(d: DpfData) = DashboardModel.autoKey(
            DashboardModel.paneRows(d, LinkView.CONNECTED, link), DashboardModel.carTone(d, LinkView.CONNECTED), Tone.OK)
        fun values(d: DpfData) = DashboardModel.valuesKey(DashboardModel.gridTiles(d, LinkView.CONNECTED), Tone.OK)
        assertEquals(auto(live), auto(live.copy(egtCelsius = 223.2f)))       // same rounded value
        assertNotEquals(auto(live), auto(live.copy(egtCelsius = 230f)))
        assertEquals(auto(live), auto(live.copy(oilTempC = 120f)))           // oil is not on "Auto"
        assertNotEquals(values(live), values(live.copy(oilTempC = 120f)))
        assertNotEquals(DashboardModel.valuesKey(DashboardModel.gridTiles(live, LinkView.CONNECTED), Tone.OK),
            DashboardModel.valuesKey(DashboardModel.gridTiles(live, LinkView.CONNECTED), Tone.BAD))
    }

    // ── Demo data ─────────────────────────────────────────────────────────────

    @Test fun demoCyclesThroughTheWholeRegenLifecycle() {
        val seen = (0 until DemoTelemetry.sceneCount).map { DemoTelemetry.at(it * DemoTelemetry.SCENE_MS + 1_000L).regenStatus }.toSet()
        assertEquals(RegenStatus.values().toSet(), seen)
        val d = DemoTelemetry.at(123_456L)
        assertFalse(d.bleConnected)
        assertTrue(d.egtCelsius > 0f && d.coolantTempC > 0f && d.dpfDeltaPressureKpa >= 0f && d.oilTempC > 0f)
    }
}
