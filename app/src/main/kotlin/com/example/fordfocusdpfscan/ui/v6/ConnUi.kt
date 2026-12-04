package com.example.fordfocusdpfscan.ui.v6

import com.example.fordfocusdpfscan.ble.ConnectionStatus
import com.example.fordfocusdpfscan.ble.LinkPhase

// ═══════════════════════════════════════════════════════════════════════════════
// ConnUi.kt — what the v6 header chip and the connection strip say, derived from
// the supervisor's ConnectionStatus. Pure logic (no Android), unit-tested.
//
//   ON         chip "Connesso" (green), strip hidden
//   SEARCHING  chip "Ricerca" (blue, blinking), strip blue with "Dettagli"
//   OFF        chip "Offline" (amber), strip amber with the action that fixes it
//
// A retry scheduled more than 30 s away is shown as OFF: the app is not really
// "searching" any more, it is waiting for the dongle to come back in range.
// ═══════════════════════════════════════════════════════════════════════════════

enum class LinkLook { ON, SEARCHING, OFF }

enum class StripAction { NONE, DETAILS, RETRY, CONNECT, PICK, GRANT, BT_SETTINGS }

data class ConnLook(
    val look: LinkLook,
    val chip: String,
    /** Strip text, null = strip hidden. */
    val strip: String?,
    val action: StripAction,
    val actionLabel: String
)

object ConnUi {

    const val OFF_AFTER_MS = 30_000L

    /**
     * @param status          supervisor status, null when the service was never started
     * @param hasPermission   Bluetooth runtime permissions granted
     * @param hasSavedDongle  a dongle was chosen before (prefs)
     */
    fun map(status: ConnectionStatus?, hasPermission: Boolean, hasSavedDongle: Boolean, nowMs: Long): ConnLook {
        if (status?.phase == LinkPhase.CONNECTED) return ConnLook(LinkLook.ON, "Connesso", null, StripAction.NONE, "")
        if (!hasPermission) return off("Permesso Bluetooth mancante, serve per leggere la centralina", StripAction.GRANT, "Concedi")
        if (status == null) return idle(hasSavedDongle)
        return when (status.phase) {
            LinkPhase.CONNECTED -> ConnLook(LinkLook.ON, "Connesso", null, StripAction.NONE, "")
            LinkPhase.SCANNING, LinkPhase.CONNECTING -> searching("Ricerca del dongle" + attempt(status))
            LinkPhase.HANDSHAKE -> searching("Dongle trovato, avvio della comunicazione")
            LinkPhase.WAITING_RETRY -> {
                val ms = status.nextRetryInMs(nowMs)
                val secs = (ms + 999L) / 1000L
                if (ms > OFF_AFTER_MS) {
                    off((status.detail ?: "Dongle non raggiungibile") + " · riprovo tra " + wait(secs),
                        StripAction.RETRY, "Riprova")
                } else {
                    searching("Ricerca del dongle" + attempt(status) + if (secs > 0) " · prossimo tra $secs s" else "")
                }
            }
            LinkPhase.BT_OFF -> off("Bluetooth spento, attivalo per ricollegarti", StripAction.BT_SETTINGS, "Attiva")
            LinkPhase.NO_PERMISSION -> off("Permesso Bluetooth mancante", StripAction.GRANT, "Concedi")
            LinkPhase.NOT_BONDED -> off("Dongle non associato, associalo da Impostazioni › Bluetooth",
                StripAction.BT_SETTINGS, "Apri")
            LinkPhase.IDLE -> idle(hasSavedDongle)
        }
    }

    /** "adesso", "12 s fa", "3 min fa", "2 h fa", "mai". */
    fun ago(thenMs: Long, nowMs: Long): String {
        if (thenMs <= 0L) return "mai"
        val s = ((nowMs - thenMs) / 1000L).coerceAtLeast(0L)
        return when {
            s < 3L -> "adesso"
            s < 60L -> "$s s fa"
            s < 3600L -> "${s / 60L} min fa"
            else -> "${s / 3600L} h fa"
        }
    }

    private fun wait(secs: Long): String = if (secs >= 60L) "${(secs + 30L) / 60L} min" else "$secs s"

    private fun attempt(s: ConnectionStatus) = if (s.attempt > 0) " · tentativo ${s.attempt}" else ""

    private fun searching(text: String) = ConnLook(LinkLook.SEARCHING, "Ricerca", text, StripAction.DETAILS, "Dettagli")

    private fun off(text: String, action: StripAction, label: String) = ConnLook(LinkLook.OFF, "Offline", text, action, label)

    private fun idle(saved: Boolean) =
        if (saved) off("Dongle non connesso", StripAction.CONNECT, "Collega")
        else off("Nessun dongle scelto, cercalo e collegalo", StripAction.PICK, "Cerca")
}
