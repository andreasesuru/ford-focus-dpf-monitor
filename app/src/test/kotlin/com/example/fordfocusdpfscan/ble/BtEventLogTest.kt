package com.example.fordfocusdpfscan.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

// ═══════════════════════════════════════════════════════════════════════════════
// BtEventLogTest.kt — Unit tests for the rolling connection event log.
//
// Run on the JVM (no emulator): ./gradlew testDebugUnitTest
// ═══════════════════════════════════════════════════════════════════════════════

class BtEventLogTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun file(): File = File(tmp.root, BtEventLog.FILE_NAME)

    @Test fun logsAreTimestampedAndOrdered() {
        val log = BtEventLog(file(), maxLines = 10, clock = { 0L })
        log.log("first")
        log.log("second")
        val lines = log.dump().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].endsWith("  first"))
        assertTrue(lines[1].endsWith("  second"))
        assertTrue("has a date prefix", Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}  ").containsMatchIn(lines[0]))
    }

    @Test fun ringKeepsOnlyTheLastMaxLines() {
        val log = BtEventLog(file(), maxLines = 5)
        for (i in 1..12) log.log("event $i")
        val lines = log.dump().lines()
        assertEquals(5, lines.size)
        assertTrue(lines.first().endsWith("event 8"))
        assertTrue(lines.last().endsWith("event 12"))
        assertEquals(5, log.size())
    }

    @Test fun persistsAcrossInstances_andTrimsToMax() {
        val f = file()
        val a = BtEventLog(f, maxLines = 4)
        for (i in 1..9) a.log("e$i")
        val b = BtEventLog(f, maxLines = 4)
        val lines = b.dump().lines()
        assertEquals(4, lines.size)
        assertTrue(lines.first().endsWith("e6"))
        assertTrue(lines.last().endsWith("e9"))
        b.log("e10")
        assertTrue(BtEventLog.read(f).trim().lines().last().endsWith("e10"))
    }

    @Test fun fileNeverGrowsBeyondTwiceMax() {
        val f = file()
        val log = BtEventLog(f, maxLines = 20)
        for (i in 1..500) log.log("event $i")
        val onDisk = f.readLines().size
        assertTrue("file has $onDisk lines", onDisk <= 40)
        assertTrue(f.readLines().last().endsWith("event 500"))
    }

    @Test fun multilineMessagesAreFlattenedToOneLine() {
        val log = BtEventLog(file(), maxLines = 10)
        log.log("a\nb\r\nc")
        assertEquals(1, log.dump().lines().size)
        assertEquals(1, BtEventLog.read(file()).trim().lines().size)
    }

    @Test fun dumpPrependsHeader_andClearEmptiesEverything() {
        val log = BtEventLog(file(), maxLines = 10)
        log.log("x")
        assertTrue(log.dump("HEADER").startsWith("HEADER\n"))
        log.clear()
        assertEquals(0, log.size())
        assertEquals("", log.dump())
        assertFalse(file().exists())
        assertEquals("", BtEventLog.read(file()))
    }

    @Test fun unwritablePath_neverThrows() {
        // A "file" whose parent is a regular file can't be created — logging must swallow it.
        val blocker = tmp.newFile("blocker")
        val log = BtEventLog(File(blocker, "bt_log.txt"), maxLines = 3)
        log.log("still works in memory")
        assertEquals(1, log.size())
    }
}
