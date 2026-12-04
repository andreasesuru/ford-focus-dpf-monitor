package com.example.fordfocusdpfscan.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GestureDetectorCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.fordfocusdpfscan.BuildConfig
import com.example.fordfocusdpfscan.R
import com.example.fordfocusdpfscan.ble.BleManagerHolder
import com.example.fordfocusdpfscan.ble.BtEventLog
import com.example.fordfocusdpfscan.ble.LinkPhase
import com.example.fordfocusdpfscan.service.DpfForegroundService
import com.example.fordfocusdpfscan.ui.v6.BtPermissions
import com.example.fordfocusdpfscan.ui.v6.ConnLook
import com.example.fordfocusdpfscan.ui.v6.ConnUi
import com.example.fordfocusdpfscan.ui.v6.ConnectionSheet
import com.example.fordfocusdpfscan.ui.v6.DevicePickerSheet
import com.example.fordfocusdpfscan.ui.v6.LinkLook
import com.example.fordfocusdpfscan.ui.v6.LiveHistory
import com.example.fordfocusdpfscan.ui.v6.StripAction
import com.example.fordfocusdpfscan.ui.v6.ToolsSheet
import com.example.fordfocusdpfscan.ui.v6.V6
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

// ═══════════════════════════════════════════════════════════════════════════════
// BaseTabActivity.kt — shared frame of the 4 v6 tab screens.
//
//   Header      vehicle line, connection chip, tools button, screen title
//   Strip       why the dongle is not connected and the action that fixes it
//   Bottom nav  Cruscotto / Diagnosi / Storico / Servizi
//   Sheets      connection details, tools, dongle picker
//   Body        R.id.contentBody slides in on tab change; swipe between tabs
//
// Each layout includes layout_tab_bar, layout_conn_strip and layout_bottom_nav
// and has a view with id contentBody. A 1 s ticker refreshes the connection
// UI; subclasses can hook into it with onTick().
// ═══════════════════════════════════════════════════════════════════════════════

abstract class BaseTabActivity : AppCompatActivity(), ConnectionSheet.Callbacks {

    /** Position of this tab: 0 = Cruscotto, 1 = Diagnosi, 2 = Storico, 3 = Servizi. */
    abstract val tabIndex: Int

    private lateinit var gestureDetector: GestureDetectorCompat

    private val SWIPE_MIN_DISTANCE = 120
    private val SWIPE_MIN_VELOCITY = 200
    private val SWIPE_MAX_OFF_AXIS = 0.5f

    private var connSheet: ConnectionSheet? = null
    private var picker: DevicePickerSheet? = null
    private var look: ConnLook? = null
    private var blink: ObjectAnimator? = null
    private var afterPermission: (() -> Unit)? = null

    companion object {
        /** +1 body enters from the right, -1 from the left, 0 no animation. */
        var pendingSlideDir = 0
        /** True between a tab switch and the next onStart: no auto-connect then. */
        private var switchingTabs = false
        /** The user pressed Disconnect: stay offline until they connect again. */
        private var userDisconnected = false

        private const val PREFS = "focus_prefs"
        private const val KEY_ADDRESS = "last_device_address"
        private const val KEY_NAME = "last_device_name"
        private val TITLES = listOf("Cruscotto", "Diagnosi", "Storico", "Manutenzione")
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val next = afterPermission
        afterPermission = null
        if (BtPermissions.has(this)) next?.invoke()
        else Toast.makeText(this, "Senza il permesso Bluetooth l'app non può leggere la centralina", Toast.LENGTH_LONG).show()
        renderConnection()
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Lifecycle
    // ═════════════════════════════════════════════════════════════════════════

    override fun onPostCreate(savedInstanceState: android.os.Bundle?) {
        super.onPostCreate(savedInstanceState)
        gestureDetector = GestureDetectorCompat(this, TabSwipeListener())
        setupHeader()
        setupBottomNav()
        animateBodyEntrance()
        renderConnection()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    renderConnection()
                    onTick()
                    delay(1_000L)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (switchingTabs) { switchingTabs = false; return }
        autoConnect()
    }

    override fun onDestroy() {
        blink?.cancel()
        connSheet?.dismiss()
        picker?.dismiss()
        super.onDestroy()
    }

    /** Called every second while the screen is visible. */
    protected open fun onTick() {}

    // ═════════════════════════════════════════════════════════════════════════
    // Header
    // ═════════════════════════════════════════════════════════════════════════

    private fun setupHeader() {
        findViewById<TextView>(R.id.tvVehicle)?.let { tv ->
            val s = SpannableString("FOCUS 1.5 TDCI · EDC17C70")
            s.setSpan(ForegroundColorSpan(V6.TX), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            tv.isAllCaps = false
            tv.text = s
        }
        findViewById<TextView>(R.id.tvScreenTitle)?.text = TITLES.getOrElse(tabIndex) { "" }
        findViewById<View>(R.id.chipConn)?.setOnClickListener { openConnectionSheet() }
        findViewById<View>(R.id.btnTools)?.setOnClickListener { ToolsSheet(this).show() }
        findViewById<View>(R.id.connStripBody)?.setOnClickListener { openConnectionSheet() }
        findViewById<View>(R.id.tvStripAction)?.setOnClickListener { look?.let { perform(it.action) } }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Connection chip + strip
    // ═════════════════════════════════════════════════════════════════════════

    private fun savedAddress(): String? =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ADDRESS, null)?.takeIf { it.isNotBlank() }

    private fun savedName(): String? =
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_NAME, null)?.takeIf { it.isNotBlank() }

    protected fun renderConnection() {
        val now = System.currentTimeMillis()
        val status = BleManagerHolder.instance?.status?.value
        val l = ConnUi.map(status, BtPermissions.has(this), savedAddress() != null, now)
        val previous = look?.look
        look = l

        val color = when (l.look) { LinkLook.ON -> V6.OK; LinkLook.SEARCHING -> V6.BLUE; LinkLook.OFF -> V6.WARN }
        findViewById<TextView>(R.id.tvConnChip)?.text = l.chip
        findViewById<View>(R.id.vConnDot)?.let { dot ->
            dot.backgroundTintList = ColorStateList.valueOf(color)
            if (l.look != previous) {
                blink?.cancel(); blink = null; dot.alpha = 1f
                if (l.look == LinkLook.SEARCHING) {
                    blink = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.25f).apply {
                        duration = 700L
                        repeatMode = ValueAnimator.REVERSE
                        repeatCount = ValueAnimator.INFINITE
                        start()
                    }
                }
            }
        }

        val strip = findViewById<View>(R.id.connStrip)
        if (l.strip == null) {
            strip?.visibility = View.GONE
        } else {
            strip?.visibility = View.VISIBLE
            val searching = l.look == LinkLook.SEARCHING
            findViewById<View>(R.id.connStripBody)?.setBackgroundColor(
                ContextCompat.getColor(this, if (searching) R.color.info_tint else R.color.warn_tint))
            findViewById<ImageView>(R.id.ivStripIcon)?.let {
                it.setImageResource(if (searching) R.drawable.ic_v6_bt else R.drawable.ic_v6_alert)
                it.imageTintList = ColorStateList.valueOf(color)
            }
            findViewById<TextView>(R.id.tvStripText)?.text = l.strip
            findViewById<TextView>(R.id.tvStripAction)?.text = l.actionLabel
        }

        connSheet?.takeIf { it.isShowing }?.refresh(
            l, status, savedName() ?: BleManagerHolder.instance?.savedTargetName(),
            LiveHistory.lastLiveAtMs, now, logText())
    }

    private fun logText(): String =
        BleManagerHolder.instance?.connectionLog()
            ?: BtEventLog.read(File(filesDir, BtEventLog.FILE_NAME))

    private fun perform(action: StripAction) {
        when (action) {
            StripAction.NONE -> {}
            StripAction.DETAILS -> openConnectionSheet()
            StripAction.RETRY, StripAction.CONNECT -> onRetryNow()
            StripAction.PICK -> onPickDongle()
            StripAction.GRANT -> withPermission { connectSaved() }
            StripAction.BT_SETTINGS -> try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Apri Impostazioni › Bluetooth", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openConnectionSheet() {
        val sheet = connSheet ?: ConnectionSheet(this, this).also { connSheet = it }
        sheet.show()
        renderConnection()
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Connection actions (strip, sheet)
    // ═════════════════════════════════════════════════════════════════════════

    private fun withPermission(then: () -> Unit) {
        if (BtPermissions.has(this)) { then(); return }
        afterPermission = then
        permissionLauncher.launch(BtPermissions.required().toTypedArray())
    }

    private fun sendToService(action: String, address: String? = null) {
        val intent = Intent(this, DpfForegroundService::class.java).apply {
            this.action = action
            if (address != null) putExtra(DpfForegroundService.EXTRA_DEVICE_ADDRESS, address)
        }
        try {
            if (action == DpfForegroundService.ACTION_DISCONNECT) startService(intent)
            else ContextCompat.startForegroundService(this, intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Impossibile avviare il servizio: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Saved dongle: wake the supervisor (non-destructive). No dongle yet: open the picker. */
    private fun connectSaved() {
        if (savedAddress() == null) { onPickDongle(); return }
        userDisconnected = false
        sendToService(DpfForegroundService.ACTION_CONNECT)
        renderConnection()
    }

    /** Foreground auto-connect: only with permissions, a saved dongle and no explicit disconnect. */
    private fun autoConnect() {
        if (userDisconnected || !BtPermissions.has(this) || savedAddress() == null) return
        val phase = BleManagerHolder.instance?.status?.value?.phase
        if (phase == LinkPhase.CONNECTED || phase == LinkPhase.HANDSHAKE || phase == LinkPhase.CONNECTING) return
        sendToService(DpfForegroundService.ACTION_CONNECT)
    }

    override fun onRetryNow() = withPermission { connectSaved() }

    override fun onReconnect() = withPermission {
        userDisconnected = false
        sendToService(if (BleManagerHolder.instance != null) DpfForegroundService.ACTION_RECONNECT
                      else DpfForegroundService.ACTION_CONNECT)
    }

    override fun onDisconnect() {
        userDisconnected = true
        sendToService(DpfForegroundService.ACTION_DISCONNECT)
        renderConnection()
    }

    override fun onPickDongle() = withPermission {
        picker?.dismiss()
        picker = DevicePickerSheet(this, savedAddress()) { address, name ->
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ADDRESS, address)
                .putString(KEY_NAME, name)
                .apply()
            userDisconnected = false
            sendToService(DpfForegroundService.ACTION_CONNECT_ADDRESS, address)
            renderConnection()
        }.also { it.start() }
    }

    override fun onShareLog() {
        val header = "DPF Monitor v${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · log connessione"
        val text = BleManagerHolder.instance?.connectionLog(header)
            ?: (header + "\n" + BtEventLog.read(File(filesDir, BtEventLog.FILE_NAME)))
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "DPF Monitor, log Bluetooth")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { startActivity(Intent.createChooser(send, "Condividi log")) } catch (_: Exception) {}
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Bottom navigation
    // ═════════════════════════════════════════════════════════════════════════

    private fun setupBottomNav() {
        val ids = listOf(R.id.tabMonitor, R.id.tabDiagnostica, R.id.tabStorico, R.id.tabManutenzione)
        ids.forEachIndexed { index, id ->
            val tab = findViewById<LinearLayout>(id) ?: return@forEachIndexed
            val active = index == tabIndex
            tab.getChildAt(0)?.setBackgroundColor(if (active) V6.BLUE else 0)
            (tab.getChildAt(1) as? ImageView)?.imageTintList =
                ColorStateList.valueOf(if (active) V6.BLUE else V6.TX3)
            (tab.getChildAt(2) as? TextView)?.setTextColor(if (active) V6.TX else V6.TX3)
            tab.isSelected = active
            if (!active) tab.setOnClickListener { navigateToTab(index, goingForward = index > tabIndex) }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Body entrance + swipe navigation
    // ═════════════════════════════════════════════════════════════════════════

    private fun animateBodyEntrance() {
        val dir = pendingSlideDir
        if (dir == 0) return
        pendingSlideDir = 0
        val body = findViewById<View>(R.id.contentBody) ?: return
        body.translationX = dir * resources.displayMetrics.widthPixels.toFloat()
        body.animate()
            .translationX(0f)
            .setDuration(220)
            .setInterpolator(DecelerateInterpolator(1.5f))
            .start()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::gestureDetector.isInitialized) gestureDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    private inner class TabSwipeListener : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val startX = e1?.x ?: return false
            val diffX = e2.x - startX
            val diffY = e2.y - e1.y
            if (abs(diffX) < SWIPE_MIN_DISTANCE) return false
            if (abs(velocityX) < SWIPE_MIN_VELOCITY) return false
            if (abs(diffY) / abs(diffX) > SWIPE_MAX_OFF_AXIS) return false
            return if (diffX < 0) navigateToTab(tabIndex + 1, goingForward = true)
            else navigateToTab(tabIndex - 1, goingForward = false)
        }
    }

    private fun navigateToTab(index: Int, goingForward: Boolean): Boolean {
        val targetClass: Class<*> = when (index) {
            0 -> MainActivity::class.java
            1 -> DiagnosticaActivity::class.java
            2 -> HistoryActivity::class.java
            3 -> MaintenanceActivity::class.java
            else -> return false
        }
        pendingSlideDir = if (goingForward) 1 else -1
        switchingTabs = true
        startActivity(Intent(this, targetClass))
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        finish()
        return true
    }
}
