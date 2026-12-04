package com.example.fordfocusdpfscan.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.example.fordfocusdpfscan.data.ConnectionState
import com.example.fordfocusdpfscan.data.DpfRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

// ═══════════════════════════════════════════════════════════════════════════════
// BleManager.kt — OBD2 connection manager supporting BOTH transport types:
//
//  ① Classic Bluetooth SPP (BluetoothSocket)
//     Device name: "Android-Vlink"   PIN: 1234
//     Pair first in Android Settings → Bluetooth, then select from picker.
//     This is the primary method for Vgate iCar Pro on Android.
//
//  ② BLE GATT (BluetoothGatt)
//     Device name: "IOS-Vlink"
//     Appears directly in BLE scan — no pre-pairing needed.
//     Fallback / alternative method.
//
// Protocol for both: ELM327 ASCII, commands terminated with \r,
//   responses accumulated until the '>' prompt character.
//
// Init sequence (once per connection):
//   ATZ → ATE0 → ATL0 → ATH0 → ATAT1 → ATSP0 → ATSH7E0
//
// ── v4.21 connection architecture ──────────────────────────────────────────────
//   ONE supervisor coroutine owns the whole life-cycle (connect → run → link
//   lost → back-off → reconnect). Every entry point (connect(), connectToSaved(),
//   connectByAddress(), reconnect(), Android Auto, app foreground, BT turned on)
//   just re-arms it — so there is exactly one connect attempt in flight, it can
//   always be aborted, and no state can get stuck:
//
//   • Target: persisted in SharedPreferences "focus_prefs" (the same keys
//     MainActivity writes). Never overwritten by a speculative scan hit.
//   • Attempt: SPP rotates socket strategies (secure → insecure → channel 1),
//     hard connect time-out, handshake must be answered by the ELM327 itself.
//   • Link: a watchdog declares the link lost on write failure / total silence,
//     the transport is closed and the supervisor reconnects with back-off
//     (1.5 s → 15 s, then a slow heartbeat — it never gives up).
//   • Every event is appended to a rolling log (BtEventLog → bt_log.txt).
// ═══════════════════════════════════════════════════════════════════════════════

@SuppressLint("MissingPermission")
class BleManager(private val context: Context) {

    companion object {
        private const val TAG = "FOCUS_BLE"

        // ── Classic Bluetooth SPP UUID (Serial Port Profile — standard) ────────
        val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        // ── BLE GATT UUIDs (IOS-Vlink / FFF0 profile) ─────────────────────────
        val GATT_SERVICE_UUID  = UUID.fromString("0000FFF0-0000-1000-8000-00805F9B34FB")
        val GATT_NOTIFY_UUID   = UUID.fromString("0000FFF1-0000-1000-8000-00805F9B34FB")
        val GATT_WRITE_UUID    = UUID.fromString("0000FFF2-0000-1000-8000-00805F9B34FB")
        val GATT_DESCRIPTOR    = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

        // Additional BLE UUID sets tried if FFF0 is not found
        private data class UuidSet(val service: UUID, val notify: UUID, val write: UUID, val label: String)
        private val EXTRA_UUID_SETS = listOf(
            UuidSet(
                UUID.fromString("000018F0-0000-1000-8000-00805F9B34FB"),
                UUID.fromString("00002AF1-0000-1000-8000-00805F9B34FB"),
                UUID.fromString("00002AF0-0000-1000-8000-00805F9B34FB"),
                "18F0 (Android-Vlink BLE)"
            ),
            UuidSet(
                UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),
                UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E"),
                UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E"),
                "Nordic UART (NUS)"
            )
        )

        // ── ELM327 init sequence ───────────────────────────────────────────────
        val ELM_INIT = listOf(
            "ATZ",      // soft reset
            "ATE0",     // echo off
            "ATL0",     // linefeeds off
            "ATH0",     // headers off
            "ATAT1",    // adaptive timing
            "ATSP0",    // auto-detect OBD protocol
            "ATSH7E0",  // set CAN header to Ford PCM (7E0 → responses on 7E8)
            "1003"      // UDS DiagnosticSessionControl — request extended session
                        // (unlocks DPF/EGT PIDs on Bosch EDC17C70)
        )

        // ── ELM327 commands ────────────────────────────────────────────────────
        const val CMD_COOLANT_TEMP    = "0105"
        // DD01 confirmed: response 62 DD 01 XX XX XX → bytes[3..5] = km (3-byte big-endian)
        const val CMD_ODOMETER        = "22DD01"
        // 0178 confirmed: EGT Sensors Bank1 — formula: (A*256+B)*0.1 - 40 = °C
        // Sensor 1 (pre-DPF): bytes[3..4]. Sensor 2 (post-DPF): bytes[5..6] if present.
        const val CMD_EGT             = "0178"
        // 017A confirmed: DPF differential pressure (SAE J1979)
        // Byte A = support flags, Bytes B-C = delta P / 100 kPa (signed 16-bit)
        // Normal: ~0 kPa idle, 5–15 kPa cruise. High (>20 kPa) = filter loading.
        const val CMD_DPF_PRESSURE    = "017A"
        // 220579 CONFIRMED — DPF LOAD % (closed-loop, from pressure sensor)
        // raw integer = % directly. 100% = dynamic regen trigger, 320% = replace DPF.
        // Cross-validated vs competitor app: raw=1 → 1% ✓
        const val CMD_DPF_LOAD        = "220579"
        // 22057B CONFIRMED — DPF SOOT % (open-loop, combustion model)
        // raw integer = % directly. 100% = dynamic regen trigger, 320% = replace DPF.
        // Cross-validated vs competitor app: raw≈14 → 14% ✓
        const val CMD_DPF_SOOT        = "22057B"
        // 22050B CONFIRMED — km since last DPF regeneration (LST REG)
        // Exact match: raw=0x019A=410 km vs competitor 411.5 km (~1.5 km scan offset)
        const val CMD_LAST_REGEN_DIST = "22050B"
        // 220542 CONFIRMED — km since last oil change (OILCHG)
        // Exact match: raw=0x2313=8979 km vs competitor 8979 km ✓ (perfect match)
        const val CMD_OIL_CHANGE      = "220542"

        // ── Standard OBD2 Mode 01 — universally supported ─────────────────────
        // 010C: Engine RPM. Formula: ((A*256)+B)/4. Typical: 750–4500 rpm.
        const val CMD_RPM             = "010C"
        // 010D: Vehicle speed in km/h. Formula: A.
        const val CMD_SPEED           = "010D"
        // 0104: Calculated engine load %. Formula: A*100/255.
        const val CMD_ENGINE_LOAD     = "0104"
        // 010B: Intake Manifold Absolute Pressure (MAP) in kPa. Formula: A.
        // Boost = MAP − baroKpa. Idle: ~100 kPa. Full load: 180–220 kPa.
        const val CMD_INTAKE_MAP      = "010B"
        // 0133: Barometric pressure in kPa. Formula: A. Typically 95–103 kPa.
        const val CMD_BARO_PRESSURE   = "0133"
        // 015C: Engine oil temperature in °C. Formula: A-40. Warm: 90–110°C.
        const val CMD_OIL_TEMP        = "015C"
        // 0142: Control module (battery) voltage. Formula: ((A*256)+B)/1000 V.
        // Running ~13.8–14.4 V; key-off ~12.6 V. Flags weak battery / alternator.
        const val CMD_BATTERY_VOLTAGE   = "0142"
        // 0123: Fuel rail gauge pressure (diesel common rail). ((A*256)+B)*10 kPa.
        // 0159: Fuel rail absolute pressure — same formula; polled as fallback since
        //       ECUs expose one or the other. Both map to the same value.
        const val CMD_FUEL_RAIL_PRESS   = "0123"
        const val CMD_FUEL_RAIL_PRESS_A = "0159"
        // 22 0551 CONFIRMED on the EDC17C70 via scan RPM-correlation (standard 0123/0159
        // return NO DATA on this ECU). 62 05 51 <hi> <lo> → (A*256+B)/10 = bar
        // (idle ~290 bar, 1600 rpm ~408 bar). Stored as ×10 kPa to match the field.
        const val CMD_FUEL_RAIL_PRESS_FORD = "220551"
        // 010F: Intake air temperature. Formula: A-40 °C.
        const val CMD_INTAKE_AIR_TEMP   = "010F"

        val ALL_PIDS = listOf(
            CMD_COOLANT_TEMP, CMD_EGT, CMD_DPF_PRESSURE,
            CMD_DPF_LOAD, CMD_DPF_SOOT, CMD_ODOMETER,
            CMD_LAST_REGEN_DIST, CMD_OIL_CHANGE,
            CMD_RPM, CMD_SPEED, CMD_ENGINE_LOAD,
            CMD_INTAKE_MAP, CMD_BARO_PRESSURE, CMD_OIL_TEMP,
            CMD_BATTERY_VOLTAGE, CMD_FUEL_RAIL_PRESS_FORD,
            CMD_INTAKE_AIR_TEMP
        )

        // ── Polling timing ────────────────────────────────────────────────────
        private const val COMMAND_TIMEOUT_MS      = 3000L
        private const val INTER_COMMAND_DELAY_MS  = 100L   // was 300 — ~1.5s full cycle
        private const val INTER_CYCLE_DELAY_MS    = 200L   // was 1000 — 100×13 + 200 = 1500ms/cycle
        private const val ELM_INIT_TIMEOUT_MS     = 4000L
        private const val ELM_CMD_TIMEOUT_MS      = 1500L

        // ── Link establishment ────────────────────────────────────────────────
        /** Hard cap on BluetoothSocket.connect() — a hung connect is aborted by closing the socket. */
        private const val SPP_CONNECT_TIMEOUT_MS   = 12_000L
        /** How long one BLE scan waits for the dongle. */
        private const val BLE_SCAN_TIMEOUT_MS      = 12_000L
        /** connectGatt → services → CCCD write must all finish within this. */
        private const val GATT_SETUP_TIMEOUT_MS    = 15_000L
        /** ATZ+ATE0 handshake passes before the attempt is declared failed. */
        private const val HANDSHAKE_PASSES         = 3
        private const val HANDSHAKE_RETRY_DELAY_MS = 700L
        /** Pause after a lost link / aborted attempt so the dongle can release RFCOMM. */
        private const val LINK_SETTLE_MS           = 1_200L
        /** Settle time used by a manual Ricollega / target change. */
        private const val MANUAL_RECONNECT_SETTLE_MS = 800L

        // ── Link watchdog (see LinkWatchdog) ──────────────────────────────────
        private const val WATCHDOG_MAX_TIMEOUTS = 5
        private const val WATCHDOG_SILENCE_MS   = 15_000L

        // ── Persisted target — SAME prefs file + keys MainActivity already writes ──
        private const val PREFS_NAME         = "focus_prefs"
        private const val KEY_LAST_ADDRESS   = "last_device_address"
        private const val KEY_LAST_NAME      = "last_device_name"
        /** Transport that last worked for [KEY_TRANSPORT_ADDR] ("spp" | "ble"). */
        private const val KEY_TRANSPORT      = "last_device_transport"
        private const val KEY_TRANSPORT_ADDR = "last_device_transport_addr"
        private const val TRANSPORT_SPP      = "spp"
        private const val TRANSPORT_BLE      = "ble"

        /** Service UUIDs that identify an ELM327-over-BLE adapter in a scan record. */
        private val KNOWN_BLE_SERVICES: Set<UUID> =
            setOf(GATT_SERVICE_UUID) + EXTRA_UUID_SETS.map { it.service }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Public state
    // ═════════════════════════════════════════════════════════════════════════

    /** Legacy 4-state view of the link (kept for every existing observer). */
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    /**
     * Rich status for the UI / Android Auto: phase, attempt number, time of the
     * next retry and the last error in plain Italian. See [ConnectionStatus.summary].
     */
    private val _status = MutableStateFlow(ConnectionStatus())
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /** Name of the currently connected device, or null if not connected. */
    var connectedDeviceName: String? = null
        private set

    // ── Connection event log (BtEventLog → filesDir/bt_log.txt) ───────────────
    private val btLog = BtEventLog(File(context.filesDir, BtEventLog.FILE_NAME))

    /** The persisted log file — share it from the UI when a connection fails in the field. */
    val connectionLogFile: File get() = btLog.file

    /** The rolling log as text (oldest first). */
    fun connectionLog(header: String? = null): String = btLog.dump(header)

    fun clearConnectionLog() = btLog.clear()

    /** Always logged: lifecycle milestones, link loss, errors. */
    private fun ev(message: String) {
        Log.d(TAG, message)
        btLog.log(message)
    }

    /**
     * Per-attempt chatter. Suppressed during a long failure streak (attempt > 6,
     * except every 10th) so a night of retries cannot rotate the ORIGINAL failure
     * out of the 300-line ring — the diagnostic that matters most.
     */
    @Volatile private var quietLogging = false

    private fun evc(message: String) {
        Log.d(TAG, message)
        if (!quietLogging) btLog.log(message)
    }

    private fun now(): Long = System.currentTimeMillis()

    // ═════════════════════════════════════════════════════════════════════════
    // Internal state
    // ═════════════════════════════════════════════════════════════════════════

    private val scope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() +
            CoroutineExceptionHandler { _, t ->
                ev("UNCAUGHT in coroutine: ${t.javaClass.simpleName}: ${t.message}")
            }
    )

    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    /** Guards phase/epoch transitions that are touched from IO, binder and main threads. */
    private val stateLock = Any()

    /**
     * Incremented for EVERY connect attempt, restart and user disconnect. Every
     * callback / read loop / polling job captures the epoch it was born in and
     * ignores itself once the epoch moved on — so a stale GATT callback or a
     * late socket result can never flip the state of a newer attempt.
     */
    @Volatile private var linkEpoch = 0

    /** True between "ELM327 handshake done" and "link lost". */
    @Volatile private var sessionLive = false

    /** Completed with the reason when the live link of the current cycle is lost. */
    @Volatile private var sessionLost: CompletableDeferred<String>? = null

    /** Address of the device the current attempt/session is using. */
    @Volatile private var activeAddress: String? = null

    /** Last failure reason (shown as [ConnectionStatus.detail]). */
    @Volatile private var lastError: String? = null

    /** False after an explicit user Disconnect — nothing reconnects then. */
    @Volatile private var autoReconnectEnabled = false

    private var supervisorJob: Job? = null
    /** Re-arm signal: wakes a sleeping supervisor and resets its back-off. */
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private val backoff = ReconnectBackoff()

    // ── Response channel — shared by both SPP and BLE paths ───────────────────
    private val responseChannel = Channel<String>(Channel.CONFLATED)
    private val responseBuffer = StringBuilder()

    // ── SPP (Classic Bluetooth) state ─────────────────────────────────────────
    @Volatile private var sppSocket: BluetoothSocket? = null
    @Volatile private var sppOutput: OutputStream? = null
    /** Socket whose connect() is in flight — closing it aborts the attempt. */
    @Volatile private var pendingSocket: BluetoothSocket? = null
    private var sppReadJob: Job? = null

    // ── BLE (GATT) state ──────────────────────────────────────────────────────
    @Volatile private var bluetoothGatt: BluetoothGatt? = null
    @Volatile private var writeCharacteristic: BluetoothGattCharacteristic? = null

    // ── Polling + liveness ────────────────────────────────────────────────────
    private var pollingJob: Job? = null
    @Volatile private var pollingPaused = false
    @Volatile private var usingSpp = false
    private val watchdog = LinkWatchdog(WATCHDOG_MAX_TIMEOUTS, WATCHDOG_SILENCE_MS)
    /** Wall-clock time of the last byte received from the dongle (any byte). */
    @Volatile private var lastRxAt = 0L

    // ═════════════════════════════════════════════════════════════════════════
    // Public API
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * (Re)arms the connection to the SAVED target (the device chosen in the
     * picker / last successfully used). Non-destructive: it never tears down a
     * live link or an attempt in progress — it only wakes a sleeping retry and
     * resets its back-off. Called on service start, app foreground, Android Auto
     * session start and after a START_STICKY restart.
     */
    fun connectToSaved() {
        autoReconnectEnabled = true
        if (sessionLive) {
            Log.d(TAG, "connectToSaved: already connected")
            return
        }
        ev("connectToSaved (target=${savedAddress() ?: "none — auto-discover"})")
        rearm()
    }

    /**
     * Legacy entry point (Android Auto, service start). It used to BLE-scan and
     * grab the first device that merely had a name; it now simply uses the saved
     * target (or strict ELM327 discovery when nothing is saved yet).
     */
    fun connect() = connectToSaved()

    /**
     * Connects to a device the USER explicitly chose (device picker). The choice
     * is stored as the new persistent target. A different device than the one in
     * use restarts the connection; the same device just re-arms it.
     */
    fun connectByAddress(address: String) {
        if (!address.equals(savedAddress(), ignoreCase = true)) {
            saveTarget(address, bondedName(address) ?: address)
        }
        val active = activeAddress
        when {
            sessionLive && active.equals(address, ignoreCase = true) ->
                Log.d(TAG, "connectByAddress: already connected to $address")
            active != null && !active.equals(address, ignoreCase = true) ->
                restart("target changed → $address", MANUAL_RECONNECT_SETTLE_MS)
            else -> {
                ev("connectByAddress $address")
                connectToSaved()
            }
        }
    }

    /** Connects to an already-paired Classic-BT [device] (stored as the target). */
    fun connectSpp(device: BluetoothDevice) = connectByAddress(device.address)

    /**
     * Manual "Ricollega": aborts whatever is in flight (an attempt, a hung
     * connect, a zombie link), closes the transport and starts over from the
     * saved target with a fresh back-off.
     */
    fun reconnect() = restart("manual reconnect", MANUAL_RECONNECT_SETTLE_MS)

    /**
     * User-initiated disconnect. Cancels the supervisor, aborts any in-flight
     * connect, closes the transport. Nothing reconnects until the next connect*().
     */
    fun disconnect() {
        ev("Disconnect (user-initiated)")
        synchronized(stateLock) {
            autoReconnectEnabled = false
            linkEpoch++
            sessionLive = false
            supervisorJob?.cancel()
            supervisorJob = null
        }
        abortPending()
        teardownTransport()
        activeAddress = null
        connectedDeviceName = null
        setPhase(LinkPhase.IDLE)
        DpfRepository.updateBleConnected(false)
    }

    /**
     * Fed by DpfForegroundService from BluetoothAdapter.ACTION_STATE_CHANGED.
     * OFF → drop the link cleanly and show "Bluetooth spento"; ON → retry at once.
     */
    fun onBluetoothAdapterStateChanged(on: Boolean) {
        ev("Bluetooth adapter ${if (on) "ON" else "OFF"}")
        if (on) {
            if (autoReconnectEnabled) rearm()
        } else {
            abortPending()
            if (sessionLive) onLinkLost(linkEpoch, "Bluetooth spento")
            if (autoReconnectEnabled) {
                lastError = "Bluetooth spento"
                setPhase(LinkPhase.BT_OFF, detail = "Bluetooth spento")
            }
        }
    }

    /** Address of the persisted target dongle, or null if none was ever chosen. */
    fun savedTargetAddress(): String? = savedAddress()

    /** Display name of the persisted target dongle. */
    fun savedTargetName(): String? = savedName()

    fun pausePolling() {
        pollingPaused = true
        pollingJob?.cancel()
        pollingJob = null
        Log.d(TAG, "Polling paused")
    }

    fun resumePolling() {
        pollingPaused = false
        val canResume = sessionLive &&
            (if (usingSpp) sppSocket != null else bluetoothGatt != null && writeCharacteristic != null)
        if (canResume) {
            startPollingLoop(linkEpoch)
            Log.d(TAG, "Polling resumed")
        }
    }

    /**
     * Sends an ELM327 [command] and returns the cleaned response, or null on timeout.
     * Polling MUST be paused before calling this.
     */
    suspend fun sendRawCommand(command: String, timeoutMs: Long): String? {
        if (!sessionLive) return null
        val epoch = linkEpoch
        // Drain any stale/late reply left in the CONFLATED channel by a previous
        // command, so we read THIS command's fresh response and not the prior one.
        // (Without this the ECU scanner logged every reply shifted by one PID.)
        while (responseChannel.tryReceive().isSuccess) { /* discard stale */ }
        if (!sendElmCommand(command)) { noteTimeout(epoch, "$command (send failed)"); return null }
        val raw = withTimeoutOrNull(timeoutMs) { responseChannel.receive() }
        if (raw == null) { noteTimeout(epoch, command); return null }
        watchdog.onResponse()
        return cleanElmResponse(raw)
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Supervisor — the single owner of connect / run / reconnect
    // ═════════════════════════════════════════════════════════════════════════

    private fun rearm() {
        kick.trySend(Unit)
        startSupervisor(0L)
    }

    /** Aborts everything in flight and restarts the supervisor from scratch. */
    private fun restart(reason: String, settleMs: Long) {
        ev("Restart: $reason")
        synchronized(stateLock) {
            linkEpoch++
            autoReconnectEnabled = true
            sessionLive = false
            supervisorJob?.cancel()
            supervisorJob = null
        }
        abortPending()
        teardownTransport()
        DpfRepository.updateBleConnected(false)
        setPhase(LinkPhase.WAITING_RETRY, nextRetryAtMs = now() + settleMs, detail = "Riconnessione in corso")
        startSupervisor(settleMs)
    }

    private fun startSupervisor(initialDelayMs: Long) {
        synchronized(stateLock) {
            if (!autoReconnectEnabled) return
            if (supervisorJob?.isActive == true) return
            supervisorJob = scope.launch {
                try {
                    superviseLoop(initialDelayMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    ev("Supervisor crashed: ${t.javaClass.simpleName}: ${t.message}")
                    try { teardownTransport() } catch (_: Throwable) {}
                    DpfRepository.updateBleConnected(false)
                    setPhase(LinkPhase.WAITING_RETRY, nextRetryAtMs = now() + 5_000L, detail = "Errore interno — riprovo")
                    // Self-heal: relaunch the supervisor shortly.
                    scope.launch {
                        delay(5_000L)
                        synchronized(stateLock) { supervisorJob = null }
                        startSupervisor(0L)
                    }
                }
            }
        }
    }

    private suspend fun superviseLoop(initialDelayMs: Long) {
        if (initialDelayMs > 0L) delay(initialDelayMs)
        var attempt = 0
        var armedAt = now()
        ev("Supervisor started")

        while (currentCoroutineContext().isActive && autoReconnectEnabled) {
            // A kick that arrived while we were busy = "start again from the fast end".
            if (kick.tryReceive().isSuccess) { attempt = 0; armedAt = now() }

            try {
                val plan = planFor()
                if (plan is Plan.Blocked) {
                    lastError = plan.detail
                    setPhase(plan.phase, attempt = attempt, detail = plan.detail)
                    if (waitForKick(plan.waitMs)) { attempt = 0; armedAt = now() }
                    continue
                }

                attempt++
                quietLogging = attempt > 6 && attempt % 10 != 0
                val lost = CompletableDeferred<String>()
                sessionLost = lost
                lastError = null

                val ok = when (plan) {
                    is Plan.Spp     -> attemptSpp(plan.device, attempt)
                    is Plan.Ble     -> attemptBle(plan.address, attempt)
                    is Plan.Blocked -> false
                }
                currentCoroutineContext().ensureActive()

                if (ok) {
                    attempt = 0
                    armedAt = now()
                    val reason = lost.await()          // suspends while the link is alive
                    lastError = reason
                    delay(LINK_SETTLE_MS)              // let the dongle release the channel
                    continue
                }

                if (btAdapter()?.isEnabled != true) continue     // next iteration reports BT_OFF
                val wait = backoff.delayFor(attempt, now() - armedAt)
                val why = lastError ?: "Dongle non raggiungibile"
                setPhase(LinkPhase.WAITING_RETRY, attempt = attempt, nextRetryAtMs = now() + wait, detail = why)
                evc("Attempt $attempt failed ($why) — next in ${wait} ms")
                if (waitForKick(wait)) {
                    attempt = 0
                    armedAt = now()
                    ev("Re-armed — back-off reset")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Nothing may escape: log, clean up, back off, carry on.
                ev("Supervisor cycle error: ${t.javaClass.simpleName}: ${t.message}")
                lastError = "Errore interno: ${t.message ?: t.javaClass.simpleName}"
                try { teardownTransport() } catch (_: Throwable) {}
                setPhase(LinkPhase.WAITING_RETRY, attempt = attempt, nextRetryAtMs = now() + 5_000L, detail = lastError)
                delay(5_000L)
            }
        }
        ev("Supervisor stopped")
    }

    private suspend fun waitForKick(ms: Long): Boolean =
        withTimeoutOrNull(ms.coerceAtLeast(1L)) { kick.receive() } != null

    // ═════════════════════════════════════════════════════════════════════════
    // Planning — what to connect to, and why we might not be able to
    // ═════════════════════════════════════════════════════════════════════════

    private sealed class Plan {
        class Spp(val device: BluetoothDevice) : Plan()
        /** [address] == null → strict discovery of a known ELM327 BLE profile. */
        class Ble(val address: String?) : Plan()
        class Blocked(val phase: LinkPhase, val detail: String, val waitMs: Long) : Plan()
    }

    private fun planFor(): Plan {
        val adapter = btAdapter()
            ?: return Plan.Blocked(LinkPhase.BT_OFF, "Bluetooth non disponibile", 30_000L)
        if (!adapter.isEnabled)
            return Plan.Blocked(LinkPhase.BT_OFF, "Bluetooth spento", 8_000L)
        if (!hasConnectPermission())
            return Plan.Blocked(LinkPhase.NO_PERMISSION, "Permesso Bluetooth mancante", 10_000L)

        val bonded: Set<BluetoothDevice> = try {
            adapter.bondedDevices ?: emptySet()
        } catch (_: SecurityException) {
            return Plan.Blocked(LinkPhase.NO_PERMISSION, "Permesso Bluetooth mancante", 10_000L)
        }

        val addr = savedAddress()
        if (addr != null) {
            val hint = savedTransport()
            val dev  = bonded.firstOrNull { it.address.equals(addr, ignoreCase = true) }
            if (dev != null && hint != TRANSPORT_BLE) return Plan.Spp(dev)
            if (dev == null &&
                (hint == TRANSPORT_SPP || (hint == null && ElmProfiles.isClassicSppName(savedName())))) {
                // Classic-BT dongle that is no longer paired: say so instead of scanning BLE in vain.
                return Plan.Blocked(LinkPhase.NOT_BONDED,
                    "Dongle non associato — associalo da Impostazioni › Bluetooth", 30_000L)
            }
            if (!hasScanPermission())
                return Plan.Blocked(LinkPhase.NO_PERMISSION, "Permesso scansione BLE mancante", 10_000L)
            return Plan.Ble(addr)
        }

        // Nothing saved yet: a paired ELM-looking device wins; otherwise strict BLE discovery.
        val auto = bonded.firstOrNull { ElmProfiles.looksLikeElm(it.name) }
        if (auto != null) {
            return if (ElmProfiles.isBleOnlyName(auto.name)) Plan.Ble(auto.address) else Plan.Spp(auto)
        }
        if (!hasScanPermission())
            return Plan.Blocked(LinkPhase.NO_PERMISSION, "Permesso scansione BLE mancante", 10_000L)
        return Plan.Ble(null)
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Attempt: Classic Bluetooth SPP
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * One SPP connect attempt. Returns true only when the ELM327 itself answered
     * the handshake and the link is CONNECTED. On any failure the transport is
     * closed and [lastError] says why.
     */
    private suspend fun attemptSpp(device: BluetoothDevice, attempt: Int): Boolean {
        val epoch    = beginLink(spp = true, address = device.address, name = safeName(device))
        val strategy = SppStrategy.forAttempt(attempt)
        setPhase(LinkPhase.CONNECTING, attempt = attempt, strategy = "SPP ${strategy.label}")
        evc("SPP attempt $attempt via ${strategy.label} → ${connectedDeviceName} (${device.address})")

        // cancelDiscovery() is CRITICAL — an active Bluetooth scan makes
        // BluetoothSocket.connect() fail on many devices.
        try { btAdapter()?.cancelDiscovery() } catch (_: Throwable) {}
        delay(150)

        var socket: BluetoothSocket? = null
        try {
            socket = createSppSocket(device, strategy)
            pendingSocket = socket
            connectWithTimeout(socket)
            currentCoroutineContext().ensureActive()
            if (epoch != linkEpoch) { closeQuietly(socket); return false }   // aborted meanwhile
            pendingSocket = null

            sppSocket = socket
            sppOutput = socket.outputStream
            evc("SPP socket connected (${strategy.label})")
            startSppReadLoop(socket.inputStream, epoch)

            setPhase(LinkPhase.HANDSHAKE, attempt = attempt, strategy = "SPP ${strategy.label}")
            if (!performElmInit(epoch)) {
                if (epoch == linkEpoch) {
                    lastError = "Dongle raggiunto ma l'ELM327 non risponde"
                    teardownTransport()
                }
                return false
            }
            return markConnected(epoch, TRANSPORT_SPP)
        } catch (e: CancellationException) {
            closeQuietly(socket)
            throw e
        } catch (t: Throwable) {
            evc("SPP attempt $attempt (${strategy.label}) failed: ${t.javaClass.simpleName}: ${t.message}")
            closeQuietly(socket)
            if (epoch == linkEpoch) {
                lastError = "Dongle non raggiungibile (${(t.message ?: t.javaClass.simpleName).take(60)})"
                teardownTransport()
            }
            return false
        } finally {
            if (pendingSocket === socket) pendingSocket = null
        }
    }

    /**
     * Creates the RFCOMM socket for [strategy]:
     *   SECURE         — standard secure socket (SDP lookup + pairing key)
     *   INSECURE       — insecure socket; skips the link-key phase
     *   REFLECTION_CH1 — hidden createRfcommSocket(1); skips SDP, hard-wires channel 1
     */
    @Suppress("DiscouragedPrivateApi")
    private fun createSppSocket(device: BluetoothDevice, strategy: SppStrategy): BluetoothSocket =
        when (strategy) {
            SppStrategy.SECURE   -> device.createRfcommSocketToServiceRecord(SPP_UUID)
            SppStrategy.INSECURE -> device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
            SppStrategy.REFLECTION_CH1 -> {
                val method = device.javaClass.getMethod("createRfcommSocket", Int::class.java)
                method.invoke(device, 1) as BluetoothSocket
            }
        }

    /** socket.connect() with a watchdog that closes the socket after [SPP_CONNECT_TIMEOUT_MS]. */
    private suspend fun connectWithTimeout(socket: BluetoothSocket) = coroutineScope {
        val timedOut = AtomicBoolean(false)
        val watchdogJob = launch {
            delay(SPP_CONNECT_TIMEOUT_MS)
            timedOut.set(true)
            evc("SPP connect() hung > ${SPP_CONNECT_TIMEOUT_MS} ms — aborting socket")
            closeQuietly(socket)
        }
        try {
            socket.connect()
        } catch (e: IOException) {
            if (timedOut.get()) throw IOException("timeout ${SPP_CONNECT_TIMEOUT_MS / 1000}s")
            throw e
        } finally {
            watchdogJob.cancel()
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // SPP read loop
    // ═════════════════════════════════════════════════════════════════════════

    private fun startSppReadLoop(inputStream: InputStream, epoch: Int) {
        sppReadJob = scope.launch {
            val buffer    = StringBuilder()
            val byteArray = ByteArray(1024)
            var endReason = "stream closed"
            Log.d(TAG, "SPP read loop started")
            try {
                while (isActive) {
                    val bytes = inputStream.read(byteArray)
                    if (bytes == -1) break
                    lastRxAt = now()
                    val chunk = String(byteArray, 0, bytes, Charsets.UTF_8)
                    buffer.append(chunk)
                    Log.v(TAG, "← SPP chunk: ${chunk.replace("\r","\\r")}")
                    if (buffer.contains('>')) {
                        val full = buffer.toString()
                        buffer.clear()
                        responseChannel.trySend(full)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                endReason = e.message ?: "IOException"
            } catch (t: Throwable) {
                endReason = "${t.javaClass.simpleName}: ${t.message}"
            }

            // Cancelled by teardown/disconnect → someone else already handled it.
            if (!isActive || epoch != linkEpoch) return@launch
            Log.d(TAG, "SPP read loop exited: $endReason")
            if (sessionLive) {
                onLinkLost(epoch, "link closed ($endReason)")
            } else {
                // Dropped during setup: close so pending writes fail fast and the attempt aborts.
                evc("SPP link dropped during setup: $endReason")
                closeQuietly(sppSocket)
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Attempt: BLE GATT
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * One BLE attempt: scan (by address when known, else strict ELM327 profile
     * match — NEVER "first device with a name"), connectGatt, discover services,
     * enable notifications, ELM327 handshake.
     */
    private suspend fun attemptBle(address: String?, attempt: Int): Boolean {
        val epoch = beginLink(spp = false, address = address, name = address)
        setPhase(LinkPhase.SCANNING, attempt = attempt, detail = if (address == null) "Ricerca dongle ELM327…" else null)
        evc("BLE attempt $attempt: scanning for ${address ?: "known ELM327 profile"}")

        try {
            val device = scanForBleDevice(address)
            currentCoroutineContext().ensureActive()
            if (epoch != linkEpoch) return false
            if (device == null) return false          // lastError set by the scan

            activeAddress = device.address
            connectedDeviceName = safeName(device) ?: device.address
            setPhase(LinkPhase.CONNECTING, attempt = attempt)
            evc("BLE found ${connectedDeviceName} (${device.address}) — connecting GATT")

            val ready = CompletableDeferred<String>()      // "" = ok, otherwise the failure reason
            val gatt = device.connectGatt(context, false, ElmGattCallback(epoch, ready), BluetoothDevice.TRANSPORT_LE)
            bluetoothGatt = gatt

            val result = withTimeoutOrNull(GATT_SETUP_TIMEOUT_MS) { ready.await() }
            currentCoroutineContext().ensureActive()
            if (epoch != linkEpoch) return false
            if (result == null || result.isNotEmpty()) {
                lastError = result ?: "GATT: timeout (${GATT_SETUP_TIMEOUT_MS / 1000}s)"
                evc("BLE attempt $attempt failed: $lastError")
                teardownTransport()
                return false
            }

            setPhase(LinkPhase.HANDSHAKE, attempt = attempt)
            if (!performElmInit(epoch)) {
                if (epoch == linkEpoch) {
                    lastError = "Dongle raggiunto ma l'ELM327 non risponde"
                    teardownTransport()
                }
                return false
            }
            return markConnected(epoch, TRANSPORT_BLE)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            evc("BLE attempt $attempt failed: ${t.javaClass.simpleName}: ${t.message}")
            if (epoch == linkEpoch) {
                lastError = "Connessione BLE fallita (${(t.message ?: t.javaClass.simpleName).take(60)})"
                teardownTransport()
            }
            return false
        }
    }

    private suspend fun scanForBleDevice(address: String?): BluetoothDevice? {
        val scanner = btAdapter()?.bluetoothLeScanner
        if (scanner == null) {
            lastError = "Scanner BLE non disponibile (Bluetooth spento?)"
            return null
        }
        val found = CompletableDeferred<BluetoothDevice?>()
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                try { if (bleResultMatches(result, address)) found.complete(result.device) }
                catch (_: Throwable) { /* ignore a malformed record */ }
            }
            override fun onScanFailed(errorCode: Int) {
                lastError = "Scansione BLE fallita (codice $errorCode)"
                evc("BLE scan failed: $errorCode")
                found.complete(null)
            }
        }
        val filters = ArrayList<ScanFilter>()
        if (address != null && BluetoothAdapter.checkBluetoothAddress(address.uppercase())) {
            filters.add(ScanFilter.Builder().setDeviceAddress(address.uppercase()).build())
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(filters, settings, cb)
        } catch (t: Throwable) {
            lastError = "Scansione BLE non avviata (${t.message ?: t.javaClass.simpleName})"
            evc("BLE startScan threw: ${t.javaClass.simpleName}: ${t.message}")
            return null
        }
        try {
            val dev = withTimeoutOrNull(BLE_SCAN_TIMEOUT_MS) { found.await() }
            if (dev == null && lastError == null) {
                lastError = if (address != null) "Dongle BLE non trovato" else "Nessun dongle ELM327 trovato"
            }
            return dev
        } finally {
            try { scanner.stopScan(cb) } catch (_: Throwable) {}
        }
    }

    /** Saved address → exact match. No address → known ELM327 name or service UUID only. */
    private fun bleResultMatches(result: ScanResult, address: String?): Boolean {
        if (address != null) return result.device.address.equals(address, ignoreCase = true)
        val name = result.device.name ?: result.scanRecord?.deviceName
        if (ElmProfiles.looksLikeElm(name)) return true
        return result.scanRecord?.serviceUuids?.any { it.uuid in KNOWN_BLE_SERVICES } == true
    }

    private inner class ElmGattCallback(
        private val epoch: Int,
        private val ready: CompletableDeferred<String>
    ) : BluetoothGattCallback() {

        private fun stale() = epoch != linkEpoch

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (stale()) return
            try {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        Log.d(TAG, "GATT connected — discovering services…")
                        if (!gatt.discoverServices()) ready.complete("GATT: discoverServices() rifiutato")
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        evc("GATT disconnected (status=$status)")
                        if (!ready.isCompleted) {
                            ready.complete("GATT disconnesso durante la connessione (status=$status)")
                        } else if (sessionLive) {
                            onLinkLost(epoch, "GATT disconnected (status=$status)")
                        } else {
                            // Dropped during the ELM handshake: make writes fail fast.
                            try { gatt.close() } catch (_: Throwable) {}
                            bluetoothGatt = null
                            writeCharacteristic = null
                        }
                    }
                }
            } catch (t: Throwable) {
                ready.complete("GATT: ${t.javaClass.simpleName}: ${t.message}")
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (stale()) return
            try {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    ready.complete("GATT: scoperta servizi fallita ($status)")
                    return
                }
                // Log everything for debugging
                Log.d(TAG, "Services on ${gatt.device.address}:")
                gatt.services.forEach { svc ->
                    Log.d(TAG, "  ${svc.uuid}")
                    svc.characteristics.forEach { Log.d(TAG, "    char=${it.uuid} props=${it.properties}") }
                }

                // Build full list of UUID sets to try (FFF0 first, then extras)
                val allSets = listOf(UuidSet(GATT_SERVICE_UUID, GATT_NOTIFY_UUID, GATT_WRITE_UUID, "FFF0")) +
                    EXTRA_UUID_SETS

                var notifyChar: BluetoothGattCharacteristic? = null
                for (set in allSets) {
                    val svc = gatt.getService(set.service) ?: continue
                    val w   = svc.getCharacteristic(set.write)  ?: continue
                    val n   = svc.getCharacteristic(set.notify) ?: continue
                    writeCharacteristic = w
                    notifyChar = n
                    evc("BLE matched UUID set: ${set.label}")
                    break
                }
                if (notifyChar == null) {
                    ready.complete("Nessun servizio ELM327 noto sul dispositivo")
                    return
                }

                gatt.setCharacteristicNotification(notifyChar, true)
                val desc = notifyChar.getDescriptor(GATT_DESCRIPTOR)
                if (desc == null) {
                    ready.complete("")        // no CCCD: notifications are already enabled locally
                } else {
                    @Suppress("DEPRECATION")
                    desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    if (!gatt.writeDescriptor(desc)) ready.complete("GATT: scrittura descrittore rifiutata")
                }
            } catch (t: Throwable) {
                ready.complete("GATT: ${t.javaClass.simpleName}: ${t.message}")
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (stale()) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.d(TAG, "Descriptor written — GATT ready")
                ready.complete("")
            } else {
                ready.complete("GATT: scrittura descrittore fallita ($status)")
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (stale()) return
            lastRxAt = now()
            val text = value.toString(Charsets.UTF_8)
            var full: String? = null
            synchronized(responseBuffer) {
                responseBuffer.append(text)
                if (responseBuffer.contains('>')) {
                    full = responseBuffer.toString()
                    responseBuffer.clear()
                }
            }
            full?.let { responseChannel.trySend(it) }
        }

        @Deprecated("Legacy API")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            onCharacteristicChanged(gatt, characteristic, characteristic.value ?: return)
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // ELM327 init + polling — shared by SPP and BLE
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * Runs the ELM327 init sequence. Returns true only when the ELM327 itself
     * answered the ATZ/ATE0 handshake (see [ElmHandshake]) — a socket that is
     * merely "connected" (the dongle's BT module is up, the ELM chip is not)
     * is NOT a connection.
     */
    private suspend fun performElmInit(epoch: Int): Boolean {
        evc("ELM327 init sequence started")
        resetResponseState()

        var alive = false
        for (pass in 1..HANDSHAKE_PASSES) {
            if (epoch != linkEpoch) return false
            val z = exchange("ATZ", ELM_INIT_TIMEOUT_MS)
            delay(150)
            val e = exchange("ATE0", ELM_CMD_TIMEOUT_MS)
            if (ElmHandshake.isAlive(z, e)) { alive = true; break }
            evc("ELM327 handshake pass $pass/$HANDSHAKE_PASSES: no valid reply")
            delay(HANDSHAKE_RETRY_DELAY_MS)
        }
        if (!alive) {
            evc("ELM327 init FAILED — dongle not answering")
            return false
        }

        for (cmd in ELM_INIT) {
            if (cmd == "ATZ" || cmd == "ATE0") continue        // handshake already done
            if (epoch != linkEpoch) return false
            exchange(cmd, ELM_CMD_TIMEOUT_MS)
            delay(100)
        }
        evc("ELM327 init complete")
        return epoch == linkEpoch
    }

    /** Sends [cmd] on a clean channel and returns the raw reply (null on timeout / send failure). */
    private suspend fun exchange(cmd: String, timeoutMs: Long): String? {
        while (responseChannel.tryReceive().isSuccess) { /* drop stale replies */ }
        if (!sendElmCommand(cmd)) {
            evc("Init [$cmd] → SEND FAILED")
            return null
        }
        val resp = withTimeoutOrNull(timeoutMs) { responseChannel.receive() }
        evc("Init [$cmd] → ${resp?.let { cleanElmResponse(it) } ?: "TIMEOUT"}")
        return resp
    }

    private fun resetResponseState() {
        while (responseChannel.tryReceive().isSuccess) { /* drain */ }
        synchronized(responseBuffer) { responseBuffer.clear() }
    }

    /** Handshake done → publish CONNECTED, persist the target, start polling. */
    private fun markConnected(epoch: Int, transport: String): Boolean {
        synchronized(stateLock) {
            if (epoch != linkEpoch) return false
            sessionLive = true
        }
        watchdog.reset()
        lastRxAt = now()
        lastError = null
        quietLogging = false
        persistTargetOnSuccess(transport)
        setPhase(LinkPhase.CONNECTED)
        DpfRepository.updateBleConnected(true)
        startPollingLoop(epoch)
        ev("CONNECTED to ${connectedDeviceName} via ${if (usingSpp) "SPP" else "BLE"}")
        return true
    }

    private fun startPollingLoop(epoch: Int) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            Log.d(TAG, "Polling loop started")
            try {
                while (isActive && epoch == linkEpoch) {
                    for (cmd in ALL_PIDS) {
                        if (!isActive || pollingPaused || epoch != linkEpoch) break
                        sendAndReceive(cmd, epoch)
                        delay(INTER_COMMAND_DELAY_MS)
                    }
                    delay(INTER_CYCLE_DELAY_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ev("Polling loop crashed: ${t.javaClass.simpleName}: ${t.message}")
                onLinkLost(epoch, "polling crashed (${t.message ?: t.javaClass.simpleName})")
            }
        }
    }

    private suspend fun sendAndReceive(cmd: String, epoch: Int) {
        if (!sendElmCommand(cmd)) { noteTimeout(epoch, "$cmd (send failed)"); return }
        val raw = withTimeoutOrNull(COMMAND_TIMEOUT_MS) { responseChannel.receive() } ?: run {
            Log.w(TAG, "Timeout: $cmd")
            noteTimeout(epoch, cmd)
            return
        }
        watchdog.onResponse()
        val cleaned = cleanElmResponse(raw)
        if (cleaned.isNotEmpty()) {
            try {
                parseResponse(cmd, cleaned)
            } catch (t: Throwable) {
                // One odd reply must never take the link down.
                Log.w(TAG, "parseResponse($cmd) failed: ${t.message}")
            }
        }
    }

    /** A command got no reply (or could not be written): feed the watchdog. */
    private fun noteTimeout(epoch: Int, what: String) {
        val streak = watchdog.onTimeout()
        if (streak == 1) btLog.log("No reply: $what")
        val t = now()
        if (watchdog.isLinkDead(t, lastRxAt)) {
            onLinkLost(epoch, "dongle silent for ${(t - lastRxAt) / 1000}s ($streak timeouts in a row)")
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Link life-cycle helpers
    // ═════════════════════════════════════════════════════════════════════════

    /** Starts a fresh link generation: invalidates every older callback/job. */
    private fun beginLink(spp: Boolean, address: String?, name: String?): Int {
        teardownTransport()                       // previous attempt's leftovers
        synchronized(stateLock) {
            linkEpoch++
            sessionLive = false
            usingSpp = spp
            activeAddress = address
            connectedDeviceName = name ?: address
            return linkEpoch
        }
    }

    /**
     * The live link is gone (read loop ended, write failed, watchdog tripped,
     * GATT disconnected, adapter off). Idempotent and epoch-guarded: only the
     * first report for the current link counts. Closes the transport, publishes
     * DISCONNECTED and wakes the supervisor, which reconnects with back-off.
     */
    private fun onLinkLost(epoch: Int, reason: String) {
        synchronized(stateLock) {
            if (epoch != linkEpoch || !sessionLive) return
            sessionLive = false
        }
        ev("LINK LOST: $reason")
        teardownTransport()
        lastError = "Connessione persa ($reason)".let { if (it.length > 90) it.take(90) + "…" else it }
        DpfRepository.updateBleConnected(false)
        setPhase(LinkPhase.WAITING_RETRY, nextRetryAtMs = now() + LINK_SETTLE_MS, detail = "Connessione persa")
        sessionLost?.complete(reason)
    }

    /** Closes every transport object and cancels the per-link jobs. Idempotent. */
    private fun teardownTransport() {
        sessionLive = false
        pollingJob?.cancel(); pollingJob = null
        sppReadJob?.cancel(); sppReadJob = null
        closeQuietly(sppSocket)
        sppSocket = null
        sppOutput = null
        bluetoothGatt?.let { g ->
            try { g.disconnect() } catch (_: Throwable) {}
            try { g.close() } catch (_: Throwable) {}
        }
        bluetoothGatt = null
        writeCharacteristic = null
        synchronized(responseBuffer) { responseBuffer.clear() }
    }

    /** Closes the socket whose connect() is in flight → the blocked connect() throws at once. */
    private fun abortPending() {
        closeQuietly(pendingSocket)
        pendingSocket = null
    }

    private fun closeQuietly(socket: BluetoothSocket?) {
        try { socket?.close() } catch (_: Throwable) {}
    }

    private fun setPhase(
        phase: LinkPhase,
        attempt: Int = 0,
        nextRetryAtMs: Long = 0L,
        detail: String? = null,
        strategy: String? = null
    ) {
        synchronized(stateLock) {
            val prev = _status.value.phase
            _status.value = ConnectionStatus(phase, attempt, nextRetryAtMs, detail, connectedDeviceName, strategy)
            _connectionState.value = phase.toConnectionState()
            if (prev != phase) {
                val line = "State $prev → $phase" + (detail?.let { " ($it)" } ?: "")
                when (phase) {
                    LinkPhase.CONNECTED, LinkPhase.IDLE, LinkPhase.BT_OFF,
                    LinkPhase.NO_PERMISSION, LinkPhase.NOT_BONDED -> ev(line)
                    else -> evc(line)
                }
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Persisted target
    // ═════════════════════════════════════════════════════════════════════════

    private fun savedAddress(): String? =
        prefs.getString(KEY_LAST_ADDRESS, null)?.takeIf { it.isNotBlank() }

    private fun savedName(): String? =
        prefs.getString(KEY_LAST_NAME, null)?.takeIf { it.isNotBlank() }

    /** Transport hint — only trusted if it was recorded for the CURRENT saved address. */
    private fun savedTransport(): String? {
        val addr = savedAddress() ?: return null
        return if (addr.equals(prefs.getString(KEY_TRANSPORT_ADDR, null), ignoreCase = true))
            prefs.getString(KEY_TRANSPORT, null) else null
    }

    private fun saveTarget(address: String, name: String) {
        prefs.edit().putString(KEY_LAST_ADDRESS, address).putString(KEY_LAST_NAME, name).apply()
        ev("Target saved: $name ($address)")
    }

    /**
     * After a verified connection (ELM327 answered): remember the transport and,
     * if nothing was saved yet (auto-discovery), the device itself. A speculative
     * scan hit never reaches here — only a real, answering dongle does.
     */
    private fun persistTargetOnSuccess(transport: String) {
        val addr = activeAddress ?: return
        val saved = savedAddress()
        val ed = prefs.edit()
        if (saved == null) {
            ed.putString(KEY_LAST_ADDRESS, addr).putString(KEY_LAST_NAME, connectedDeviceName ?: addr)
            ev("Target saved after successful connect: ${connectedDeviceName ?: addr} ($addr)")
        }
        if (saved == null || saved.equals(addr, ignoreCase = true)) {
            ed.putString(KEY_TRANSPORT, transport).putString(KEY_TRANSPORT_ADDR, addr)
        }
        ed.apply()
    }

    private fun bondedName(address: String): String? = try {
        btAdapter()?.bondedDevices?.firstOrNull { it.address.equals(address, ignoreCase = true) }?.name
    } catch (_: Throwable) { null }

    private fun safeName(device: BluetoothDevice): String? = try { device.name } catch (_: Throwable) { null }

    // ═════════════════════════════════════════════════════════════════════════
    // Permissions
    // ═════════════════════════════════════════════════════════════════════════

    private fun hasPermission(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || hasPermission(Manifest.permission.BLUETOOTH_CONNECT)

    private fun hasScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) hasPermission(Manifest.permission.BLUETOOTH_SCAN)
        else hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)

    // ═════════════════════════════════════════════════════════════════════════
    // Send — routes to SPP output stream or BLE write characteristic
    // ═════════════════════════════════════════════════════════════════════════

    private fun sendElmCommand(command: String): Boolean {
        val epoch = linkEpoch
        val bytes = "$command\r".toByteArray(Charsets.UTF_8)
        return if (usingSpp) {
            val out = sppOutput ?: return false
            try {
                out.write(bytes)
                out.flush()
                Log.v(TAG, "→ SPP: $command")
                true
            } catch (e: IOException) {
                Log.e(TAG, "SPP write failed: ${e.message}")
                if (sessionLive) onLinkLost(epoch, "write failed (${e.message})")
                false
            }
        } else {
            val gatt = bluetoothGatt ?: return false
            val char = writeCharacteristic ?: return false
            try {
                char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION")
                char.value = bytes
                @Suppress("DEPRECATION")
                val ok = gatt.writeCharacteristic(char)
                Log.v(TAG, "→ BLE: $command (ok=$ok)")
                ok
            } catch (t: Throwable) {
                Log.e(TAG, "BLE write failed: ${t.message}")
                false
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Response parser
    // ═════════════════════════════════════════════════════════════════════════

    private fun parseResponse(cmd: String, cleaned: String) {
        if (cleaned.contains("NO DATA") || cleaned.contains("ERROR") ||
            cleaned.startsWith("?") || cleaned.isEmpty()) return

        val bytes = hexStringToBytes(cleaned) ?: return
        if (bytes.isEmpty()) return
        val first = bytes[0].toInt() and 0xFF
        if (first == 0x7F) return   // UDS negative response

        // ── Echo byte validation ───────────────────────────────────────────────
        // Each OBD2 response echoes the requested PID in the first 1-3 bytes.
        // We MUST verify this before applying any formula, because:
        //   - stale responses from timed-out commands can be consumed by the next
        //     command (CONFLATED channel keeps only the last value), and
        //   - applying the wrong formula to mismatched bytes produces wild values.
        //
        // Mode 01: cmd="01XX" → response[0]=0x41, response[1]=0xXX
        // Mode 22: cmd="22XXYY" → response[0]=0x62, response[1]=0xXX, response[2]=0xYY
        fun b(i: Int) = bytes[i].toInt() and 0xFF
        fun checkMode01(pid: Int) = first == 0x41 && bytes.size >= 2 && b(1) == pid
        fun checkMode22(p1: Int, p2: Int) = first == 0x62 && bytes.size >= 3 && b(1) == p1 && b(2) == p2

        when (cmd) {
            CMD_COOLANT_TEMP -> if (checkMode01(0x05) && bytes.size >= 3) {
                // 41 05 <A> — A - 40 = °C. Range: -40..215°C; plausible: -10..130°C.
                val v = (b(2) - 40).toFloat()
                if (v in -10f..130f) DpfRepository.updateCoolantTemp(v)
            }
            CMD_ODOMETER -> if (checkMode22(0xDD, 0x01) && bytes.size >= 6) {
                // 62 DD 01 XX XX XX (3 data bytes → km big-endian)
                val km = ((bytes[3].toLong() and 0xFF) shl 16) or
                         ((bytes[4].toLong() and 0xFF) shl 8)  or
                          (bytes[5].toLong() and 0xFF)
                DpfRepository.updateOdometer(km)
            }
            CMD_EGT -> if (checkMode01(0x78) && bytes.size >= 5) {
                // 41 78 <support> <sens1Hi> <sens1Lo> [<sens2Hi> <sens2Lo>]
                // Formula: (A*256+B) * 0.1 - 40 = °C. Plausible range: 0..950°C.
                val raw1 = (b(3) shl 8) or b(4)
                val egt1 = raw1 * 0.1f - 40f
                if (egt1 in 0f..950f) DpfRepository.updateEgt(egt1)
                if (bytes.size >= 7) {
                    val raw2 = (b(5) shl 8) or b(6)
                    val egt2 = raw2 * 0.1f - 40f
                    if (egt2 in 0f..950f) DpfRepository.updateEgtPost(egt2)
                }
            }
            CMD_DPF_LOAD -> if (checkMode22(0x05, 0x79) && bytes.size >= 5) {
                // 62 05 79 <hi> <lo> — raw integer = % load (0–320 scale)
                val raw = (b(3) shl 8) or b(4)
                DpfRepository.updateLoad(raw.toFloat().coerceIn(0f, 320f))
            }
            CMD_DPF_SOOT -> if (checkMode22(0x05, 0x7B) && bytes.size >= 5) {
                // 62 05 7B <hi> <lo> — raw integer = % soot (0–320 scale)
                val raw = (b(3) shl 8) or b(4)
                DpfRepository.updateSoot(raw.toFloat().coerceIn(0f, 320f))
            }
            CMD_LAST_REGEN_DIST -> if (checkMode22(0x05, 0x0B) && bytes.size >= 5) {
                // 62 05 0B <hi> <lo> — km since last regen
                val km = ((bytes[3].toLong() and 0xFF) shl 8) or (bytes[4].toLong() and 0xFF)
                DpfRepository.updateKmSinceLastRegen(km)
            }
            CMD_OIL_CHANGE -> if (checkMode22(0x05, 0x42) && bytes.size >= 5) {
                // 62 05 42 <hi> <lo> — km since last oil change
                val km = ((bytes[3].toLong() and 0xFF) shl 8) or (bytes[4].toLong() and 0xFF)
                DpfRepository.updateKmSinceOilChange(km)
            }
            CMD_RPM -> if (checkMode01(0x0C) && bytes.size >= 4) {
                // 41 0C <A> <B> — ((A*256)+B)/4 = rpm. Plausible: 0..7000 rpm.
                val raw = (b(2) shl 8) or b(3)
                val rpm = raw / 4f
                if (rpm in 0f..7000f) DpfRepository.updateRpm(rpm)
            }
            CMD_SPEED -> if (checkMode01(0x0D) && bytes.size >= 3) {
                // 41 0D <A> — A = km/h. Plausible: 0..250 km/h.
                val v = b(2).toFloat()
                if (v in 0f..250f) DpfRepository.updateSpeed(v)
            }
            CMD_ENGINE_LOAD -> if (checkMode01(0x04) && bytes.size >= 3) {
                // 41 04 <A> — A*100/255 = %. Always 0..100.
                DpfRepository.updateEngineLoad((b(2) * 100f) / 255f)
            }
            CMD_INTAKE_MAP -> if (checkMode01(0x0B) && bytes.size >= 3) {
                // 41 0B <A> — A = kPa absolute. Plausible: 50..300 kPa.
                val v = b(2).toFloat()
                if (v in 50f..300f) DpfRepository.updateIntakeMap(v)
            }
            CMD_BARO_PRESSURE -> if (checkMode01(0x33) && bytes.size >= 3) {
                // 41 33 <A> — A = kPa ambient. Plausible: 85..110 kPa.
                val v = b(2).toFloat()
                if (v in 85f..110f) DpfRepository.updateBaroPressure(v)
            }
            CMD_OIL_TEMP -> if (checkMode01(0x5C) && bytes.size >= 3) {
                // 41 5C <A> — A - 40 = °C. Plausible: -20..150°C.
                val v = (b(2) - 40).toFloat()
                if (v in -20f..150f) DpfRepository.updateOilTemp(v)
            }
            CMD_BATTERY_VOLTAGE -> if (checkMode01(0x42) && bytes.size >= 4) {
                // 41 42 <A> <B> — (A*256+B)/1000 = Volts. Plausible: 6..16 V.
                val v = ((b(2) shl 8) or b(3)) / 1000f
                if (v in 6f..16f) DpfRepository.updateBatteryVoltage(v)
            }
            CMD_FUEL_RAIL_PRESS, CMD_FUEL_RAIL_PRESS_A -> {
                // 41 23/59 <A> <B> — (A*256+B)*10 = kPa (diesel common rail).
                val pid = if (cmd == CMD_FUEL_RAIL_PRESS) 0x23 else 0x59
                if (checkMode01(pid) && bytes.size >= 4) {
                    val kPa = ((b(2) shl 8) or b(3)) * 10f
                    if (kPa in 0f..250_000f) DpfRepository.updateFuelRailPressure(kPa)
                }
            }
            CMD_INTAKE_AIR_TEMP -> if (checkMode01(0x0F) && bytes.size >= 3) {
                // 41 0F <A> — A - 40 = °C. Plausible: -40..120°C.
                val t = (b(2) - 40).toFloat()
                if (t in -40f..120f) DpfRepository.updateIntakeAirTemp(t)
            }
            CMD_FUEL_RAIL_PRESS_FORD -> if (checkMode22(0x05, 0x51) && bytes.size >= 5) {
                // 62 05 51 <hi> <lo> — (A*256+B)/10 = bar → stored as ×10 kPa
                val kPa = ((b(3) shl 8) or b(4)) * 10f
                if (kPa in 0f..250_000f) DpfRepository.updateFuelRailPressure(kPa)
            }
            CMD_DPF_PRESSURE -> if (checkMode01(0x7A) && bytes.size >= 7) {
                // 41 7A <support> <B> <C> <D> <E>. On the EDC17C70 the live DPF
                // backpressure is in bytes D,E (B,C always read 0). (256*D+E)/100 = kPa.
                // Verified on-car: scales with exhaust flow (idle ~0.2, ~1600 rpm ~3.9 kPa).
                val raw      = (b(5) shl 8) or b(6)
                val signed16 = if (raw > 0x7FFF) raw - 0x10000 else raw
                val kPa      = signed16 / 100f
                if (kPa >= -5f) DpfRepository.updateDpfDeltaPressure(kPa.coerceAtLeast(0f))
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Utilities
    // ═════════════════════════════════════════════════════════════════════════

    fun cleanElmResponse(raw: String): String =
        raw.replace(">", "").replace("\r", " ").replace("\n", " ")
           .trim().replace(Regex("\\s+"), " ")

    fun hexStringToBytes(hex: String): ByteArray? = try {
        // Regex filter strips multi-frame markers like "0:" "1:" "00B" that are
        // inserted by the ELM327 for ISO-TP multi-frame responses (e.g. PID 0178).
        // Only tokens that are exactly 2 valid hex digits are kept.
        hex.trim().split(" ")
           .filter { it.matches(Regex("[0-9A-Fa-f]{2}")) }
           .map { it.toInt(16).toByte() }.toByteArray()
    } catch (_: Exception) { null }

    private fun btAdapter(): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
}

// ─────────────────────────────────────────────────────────────────────────────
object BleManagerHolder {
    @Volatile var instance: BleManager? = null
}
