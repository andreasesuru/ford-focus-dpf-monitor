package com.example.fordfocusdpfscan.ui.v6

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.fordfocusdpfscan.BuildConfig
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.ble.ConnectionStatus
import com.example.fordfocusdpfscan.ui.AiChatActivity
import com.example.fordfocusdpfscan.ui.DtcActivity
import com.example.fordfocusdpfscan.ui.EcuScanActivity
import com.example.fordfocusdpfscan.ui.SettingsActivity
import com.example.fordfocusdpfscan.ui.v6.Ui.tint
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

// ═══════════════════════════════════════════════════════════════════════════════
// Sheets.kt — the v6 bottom sheets opened from the header:
//   ConnectionSheet    chip → dongle, state, last data, BT log, connect actions
//   ToolsSheet         grid button → fault codes, ECU scanner, AI assistant
//   DevicePickerSheet  choose the OBD2 dongle (paired devices + BLE scan)
// All share V6Sheet: graphite sheet with rounded top, grab handle, title.
// ═══════════════════════════════════════════════════════════════════════════════

open class V6Sheet(protected val activity: Activity, title: String, subtitle: String?) {

    val dialog = BottomSheetDialog(activity)
    protected val body: LinearLayout = Ui.vertical(activity)
    protected val tvSub: TextView = Ui.text(activity, subtitle ?: "", 12.5f, V6.TX2)

    init {
        val ctx = activity
        val root = Ui.vertical(ctx).apply {
            setBackgroundResource(R.drawable.bg_sheet)
            setPadding(V6.dpi(ctx, 16f), V6.dpi(ctx, 10f), V6.dpi(ctx, 16f), V6.dpi(ctx, 18f))
        }
        root.addView(View(ctx).apply { setBackgroundResource(R.drawable.bg_grab) },
            LinearLayout.LayoutParams(V6.dpi(ctx, 34f), V6.dpi(ctx, 3f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = V6.dpi(ctx, 14f)
            })
        root.addView(Ui.text(ctx, title, 19f, V6.TX, V6Type.regular))
        tvSub.setLineSpacing(0f, 1.15f)
        tvSub.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
        root.addView(tvSub, Ui.lp().apply { topMargin = V6.dpi(ctx, 4f) })
        root.addView(body, Ui.lp().apply { topMargin = V6.dpi(ctx, 14f) })

        dialog.setContentView(root)
        val basePad = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            v.updatePadding(bottom = basePad + insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom)
            insets
        }
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
            dialog.behavior.skipCollapsed = true
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    protected fun setSubtitle(s: String) {
        tvSub.text = s
        tvSub.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
    }

    fun show() { if (!activity.isFinishing) dialog.show() }
    fun dismiss() { if (dialog.isShowing) dialog.dismiss() }
    val isShowing: Boolean get() = dialog.isShowing

    protected fun selectable(ctx: Context): Int {
        val tv = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
        return tv.resourceId
    }
}

// ─────────────────────────────────────────────────────────────────────────────

class ConnectionSheet(activity: Activity, private val cb: Callbacks) :
    V6Sheet(activity, "Connessione dongle", null) {

    interface Callbacks {
        fun onRetryNow()
        fun onReconnect()
        fun onDisconnect()
        fun onPickDongle()
        fun onShareLog()
    }

    private val vDongle: TextView
    private val vState: TextView
    private val vLast: TextView
    private val vMethod: TextView
    private val logCap = Ui.cap(activity, "Ultimi eventi Bluetooth")
    private val log = Ui.text(activity, "", 10.5f, V6.TX2, Typeface.MONOSPACE)
    private val actions = Ui.vertical(activity)
    private var builtConnected: Boolean? = null

    init {
        val table = Ui.vertical(activity).apply { setBackgroundResource(R.drawable.bg_kvt) }
        vDongle = kv(table, "Dongle", first = true)
        vState = kv(table, "Stato")
        vLast = kv(table, "Ultimo dato")
        vMethod = kv(table, "Metodo")
        body.addView(table)
        body.addView(logCap, Ui.lp().apply { topMargin = V6.dpi(activity, 16f) })
        log.setBackgroundResource(R.drawable.bg_log)
        val p = V6.dpi(activity, 10f)
        log.setPadding(p, p, p, p)
        log.setLineSpacing(0f, 1.3f)
        body.addView(log, Ui.lp().apply { topMargin = V6.dpi(activity, 6f) })
        body.addView(actions, Ui.lp().apply { topMargin = V6.dpi(activity, 16f) })
    }

    private fun kv(table: LinearLayout, key: String, first: Boolean = false): TextView {
        val ctx = activity
        if (!first) table.addView(Ui.hLine(ctx))
        val value = Ui.text(ctx, "--", 12.5f, V6.TX).apply { gravity = Gravity.END }
        val row = Ui.horizontal(ctx).apply {
            setPadding(V6.dpi(ctx, 12f), V6.dpi(ctx, 10f), V6.dpi(ctx, 12f), V6.dpi(ctx, 10f))
            addView(Ui.text(ctx, key, 12.5f, V6.TX3), Ui.lp(Ui.WRAP))
            addView(value, Ui.lp(0, Ui.WRAP, 1f).apply { marginStart = V6.dpi(ctx, 12f) })
        }
        table.addView(row)
        return value
    }

    fun refresh(look: ConnLook, status: ConnectionStatus?, dongleName: String?, lastLiveAtMs: Long, nowMs: Long, logText: String) {
        setSubtitle(when (look.look) {
            LinkLook.ON -> "Collegato, i valori arrivano dalla centralina"
            LinkLook.SEARCHING -> "Ricerca in corso, puoi lasciare l'app aperta"
            LinkLook.OFF -> look.strip ?: "Dongle non connesso"
        })
        vDongle.text = dongleName ?: status?.deviceName ?: "nessuno scelto"
        vState.text = status?.summary(nowMs) ?: "Servizio non avviato"
        vState.setTextColor(when (look.look) { LinkLook.ON -> V6.OK; LinkLook.SEARCHING -> V6.BLUE; LinkLook.OFF -> V6.WARN })
        vLast.text = ConnUi.ago(lastLiveAtMs, nowMs)
        vMethod.text = status?.strategy?.let { "Bluetooth classico · $it" }
            ?: if (look.look == LinkLook.ON) "Bluetooth" else "--"

        val showLog = look.look != LinkLook.ON
        logCap.visibility = if (showLog) View.VISIBLE else View.GONE
        log.visibility = if (showLog) View.VISIBLE else View.GONE
        if (showLog) {
            val lines = logText.lines().filter { it.isNotBlank() }.takeLast(8)
            log.text = if (lines.isEmpty()) "Nessun evento registrato" else lines.joinToString("\n")
        }

        val connected = look.look == LinkLook.ON
        if (builtConnected != connected) {
            builtConnected = connected
            buildActions(connected)
        }
    }

    private fun buildActions(connected: Boolean) {
        val ctx = activity
        actions.removeAllViews()
        if (connected) {
            actions.addView(Ui.row(ctx,
                Ui.button(ctx, "Riconnetti", R.drawable.ic_v6_refresh, Ui.Kind.OUTLINE) { cb.onReconnect() },
                Ui.button(ctx, "Cambia dongle", R.drawable.ic_v6_bt, Ui.Kind.OUTLINE) { dismiss(); cb.onPickDongle() }))
            actions.addView(Ui.button(ctx, "Disconnetti", R.drawable.ic_v6_power, Ui.Kind.DANGER) { dismiss(); cb.onDisconnect() },
                Ui.lp(Ui.MATCH, V6.dpi(ctx, 44f)).apply { topMargin = V6.dpi(ctx, 8f) })
        } else {
            actions.addView(Ui.button(ctx, "Riprova ora", R.drawable.ic_v6_refresh, Ui.Kind.PRIMARY) { cb.onRetryNow() })
            actions.addView(Ui.row(ctx,
                Ui.button(ctx, "Condividi log", R.drawable.ic_v6_upload, Ui.Kind.OUTLINE) { cb.onShareLog() },
                Ui.button(ctx, "Cerca dongle", R.drawable.ic_v6_bt, Ui.Kind.OUTLINE) { dismiss(); cb.onPickDongle() }),
                Ui.lp().apply { topMargin = V6.dpi(ctx, 8f) })
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────

class ToolsSheet(activity: Activity) : V6Sheet(activity, "Strumenti", "Funzioni avanzate della centralina") {

    private data class Tool(val icon: Int, val title: String, val sub: String, val target: Class<*>)

    init {
        val tools = listOf(
            Tool(R.drawable.ic_v6_alert, "Codici errore", "Leggi e cancella i DTC della centralina", DtcActivity::class.java),
            Tool(R.drawable.ic_v6_cpu, "Scanner ECU", "Cerca i parametri che la centralina supporta", EcuScanActivity::class.java),
            Tool(R.drawable.ic_v6_spark, "Assistente AI", "Domande sui valori e sulle rigenerazioni", AiChatActivity::class.java),
            Tool(R.drawable.ic_v6_sliders, "Impostazioni AI", "Chiave API e modello dell'assistente", SettingsActivity::class.java)
        )
        val list = Ui.vertical(activity).apply { setBackgroundResource(R.drawable.bg_kvt) }
        tools.forEachIndexed { i, t ->
            if (i > 0) list.addView(Ui.hLine(activity))
            list.addView(toolRow(t))
        }
        body.addView(list)
        body.addView(Ui.text(activity, "DPF Monitor v${BuildConfig.VERSION_NAME} · github.com/andreasesuru", 11f, V6.TX3).apply {
            gravity = Gravity.CENTER
            setPadding(0, V6.dpi(activity, 14f), 0, V6.dpi(activity, 2f))
            setOnClickListener {
                try { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/andreasesuru"))) } catch (_: Exception) {}
            }
        })
    }

    private fun toolRow(t: Tool): View {
        val ctx = activity
        return Ui.horizontal(ctx).apply {
            minimumHeight = V6.dpi(ctx, 60f)
            setPadding(V6.dpi(ctx, 12f), V6.dpi(ctx, 10f), V6.dpi(ctx, 12f), V6.dpi(ctx, 10f))
            setBackgroundResource(selectable(ctx))
            isClickable = true
            isFocusable = true
            addView(FrameLayout(ctx).apply {
                setBackgroundResource(R.drawable.bg_chip)
                addView(ImageView(ctx).apply { setImageResource(t.icon); tint(V6.BLUE) },
                    FrameLayout.LayoutParams(V6.dpi(ctx, 18f), V6.dpi(ctx, 18f), Gravity.CENTER))
            }, LinearLayout.LayoutParams(V6.dpi(ctx, 36f), V6.dpi(ctx, 36f)))
            addView(Ui.vertical(ctx).apply {
                addView(Ui.text(ctx, t.title, 14f, V6.TX, V6Type.medium))
                addView(Ui.text(ctx, t.sub, 11.5f, V6.TX3), Ui.lp().apply { topMargin = V6.dpi(ctx, 3f) })
            }, Ui.lp(0, Ui.WRAP, 1f).apply { marginStart = V6.dpi(ctx, 12f); marginEnd = V6.dpi(ctx, 8f) })
            addView(ImageView(ctx).apply { setImageResource(R.drawable.ic_v6_chev); tint(V6.TX3) },
                LinearLayout.LayoutParams(V6.dpi(ctx, 16f), V6.dpi(ctx, 16f)))
            setOnClickListener {
                dismiss()
                activity.startActivity(Intent(activity, t.target))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────

/**
 * Lists the paired Classic-BT devices first (the Vlink dongle is usually there),
 * then adds BLE devices found by a 10 s scan. Call only with BT permissions granted.
 */
class DevicePickerSheet(
    activity: Activity,
    private val savedAddress: String?,
    private val onPick: (address: String, name: String) -> Unit
) : V6Sheet(activity, "Scegli il dongle", "Dongle già associati e dispositivi BLE nelle vicinanze") {

    private val list = Ui.vertical(activity).apply { setBackgroundResource(R.drawable.bg_kvt) }
    private val status = Ui.text(activity, "", 12f, V6.TX3)
    private val seen = mutableSetOf<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var callback: ScanCallback? = null

    init {
        body.addView(status, Ui.lp().apply { bottomMargin = V6.dpi(activity, 10f) })
        body.addView(list)
        list.visibility = View.GONE
        dialog.setOnDismissListener { stopScan() }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val adapter = (activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null) {
            status.text = "Bluetooth non disponibile su questo telefono"
            show(); return
        }
        try {
            adapter.bondedDevices?.forEach { add(it, "Associato") }
        } catch (_: SecurityException) {}
        show()
        val scanner = try { adapter.bluetoothLeScanner } catch (_: SecurityException) { null }
        if (scanner == null || !adapter.isEnabled) {
            status.text = if (!adapter.isEnabled) "Bluetooth spento, attivalo per cercare il dongle" else "Ricerca BLE non disponibile"
            return
        }
        status.text = "Ricerca BLE in corso…"
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                activity.runOnUiThread { add(result.device, "BLE") }
            }
            override fun onScanFailed(errorCode: Int) {
                activity.runOnUiThread { status.text = "Ricerca BLE non riuscita (codice $errorCode)" }
            }
        }
        callback = cb
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        } catch (_: SecurityException) {
            status.text = "Permesso Bluetooth mancante"; callback = null; return
        }
        handler.postDelayed({
            stopScan()
            status.text = if (seen.isEmpty()) "Nessun dispositivo trovato. Il dongle è inserito e acceso?"
            else "Ricerca terminata · ${seen.size} dispositivi"
        }, 10_000L)
    }

    @SuppressLint("MissingPermission")
    private fun add(device: BluetoothDevice, tag: String) {
        val address = device.address ?: return
        if (!seen.add(address)) return
        val name = try { device.name } catch (_: SecurityException) { null }?.takeIf { it.isNotBlank() }
        if (tag == "BLE" && name == null) { seen.remove(address); return }   // nameless BLE beacons: noise
        val label = name ?: address
        val ctx = activity
        if (list.childCount > 0) list.addView(Ui.hLine(ctx))
        list.visibility = View.VISIBLE
        val inUse = address.equals(savedAddress, ignoreCase = true)
        list.addView(Ui.horizontal(ctx).apply {
            minimumHeight = V6.dpi(ctx, 56f)
            setPadding(V6.dpi(ctx, 12f), V6.dpi(ctx, 9f), V6.dpi(ctx, 12f), V6.dpi(ctx, 9f))
            setBackgroundResource(selectable(ctx))
            isClickable = true
            isFocusable = true
            addView(Ui.vertical(ctx).apply {
                addView(Ui.text(ctx, label, 14f, V6.TX, V6Type.medium))
                addView(Ui.text(ctx, address, 11f, V6.TX3, Typeface.MONOSPACE), Ui.lp().apply { topMargin = V6.dpi(ctx, 3f) })
            }, Ui.lp(0, Ui.WRAP, 1f))
            addView(Ui.cap(ctx, if (inUse) "In uso" else tag).apply {
                setTextColor(if (inUse) V6.OK else V6.TX3)
            })
            setOnClickListener {
                stopScan()
                dismiss()
                onPick(address, label)
            }
        })
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        handler.removeCallbacksAndMessages(null)
        val cb = callback ?: return
        callback = null
        try {
            (activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
                ?.adapter?.bluetoothLeScanner?.stopScan(cb)
        } catch (_: Exception) {}
    }
}
