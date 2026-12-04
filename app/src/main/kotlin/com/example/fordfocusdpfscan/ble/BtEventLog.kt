package com.example.fordfocusdpfscan.ble

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ═══════════════════════════════════════════════════════════════════════════════
// BtEventLog.kt — Small rolling, file-backed log of connection events.
//
// Purpose: when the dongle refuses to connect "in the field" there is no adb —
// this keeps the last [maxLines] connection events (attempts + strategy,
// failures + exception text, ELM init results, watchdog trips, state changes,
// Bluetooth adapter changes) in filesDir/bt_log.txt so the user can share them.
//
// Pure JVM (java.io only) so it can be unit-tested without Android.
// The file never grows beyond ~2 × maxLines: new lines are appended, and the
// file is rewritten from the in-memory ring every [maxLines] appends.
// ═══════════════════════════════════════════════════════════════════════════════

class BtEventLog(
    val file: File,
    private val maxLines: Int = 300,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        /** File name inside Context.filesDir — UI code can read it without a BleManager. */
        const val FILE_NAME = "bt_log.txt"

        /** Whole persisted log as text ("" if missing/unreadable). */
        fun read(file: File): String =
            try { if (file.exists()) file.readText() else "" } catch (_: Exception) { "" }
    }

    private val lines = ArrayDeque<String>()
    private var appendsSinceRewrite = 0
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    init {
        try {
            if (file.exists()) {
                file.readLines().takeLast(maxLines).forEach { lines.addLast(it) }
            }
        } catch (_: Exception) { /* start empty */ }
    }

    /** Appends one timestamped line. Never throws. */
    @Synchronized
    fun log(message: String) {
        val line = fmt.format(Date(clock())) + "  " + message.replace('\n', ' ').replace('\r', ' ')
        lines.addLast(line)
        while (lines.size > maxLines) lines.removeFirst()
        try {
            file.parentFile?.mkdirs()
            file.appendText(line + "\n")
            appendsSinceRewrite++
            if (appendsSinceRewrite >= maxLines) rewriteLocked()
        } catch (_: Exception) { /* logging must never break the connection */ }
    }

    /** The in-memory ring as text, oldest first. [header] is prepended if given. */
    @Synchronized
    fun dump(header: String? = null): String =
        (if (header != null) header + "\n" else "") + lines.joinToString("\n")

    /** Number of lines currently held. */
    @Synchronized
    fun size(): Int = lines.size

    @Synchronized
    fun clear() {
        lines.clear()
        appendsSinceRewrite = 0
        try { file.delete() } catch (_: Exception) {}
    }

    private fun rewriteLocked() {
        try {
            file.writeText(lines.joinToString("\n") + "\n")
            appendsSinceRewrite = 0
        } catch (_: Exception) {}
    }
}
