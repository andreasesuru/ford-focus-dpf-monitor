package com.example.fordfocusdpfscan

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.example.fordfocusdpfscan.car.NotificationHelper
import com.example.fordfocusdpfscan.data.DpfRepository
import com.example.fordfocusdpfscan.data.RegenHistoryRepository
import com.example.fordfocusdpfscan.ui.SystemBarInsets
import com.example.fordfocusdpfscan.ui.v6.LiveHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// ═══════════════════════════════════════════════════════════════════════════════
// FocusApp.kt — Application class.
//
// Executed once when the process starts, before any Activity or Service.
// Responsible for one-time global initialisation:
//   1. DpfRepository — loads persisted history from SharedPreferences.
//   2. NotificationHelper — creates notification channels (idempotent).
//   3. DpfChimeGenerator — the chime WAV is generated lazily on first access.
// ═══════════════════════════════════════════════════════════════════════════════

class FocusApp : Application() {

    override fun onCreate() {
        super.onCreate()

        // Force dark mode regardless of system setting — the app uses a custom
        // dark-blue theme that must not be inverted by the DayNight mechanism.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)

        // targetSdk 36: Android 16 forces edge-to-edge. Keep every screen clear of the
        // status / navigation bars and the keyboard (see SystemBarInsets).
        SystemBarInsets.install(this)

        // Initialise the data repository with the application context
        // so it can access SharedPreferences for last-regen / last-service km
        DpfRepository.init(this)

        // Last 5 minutes of live values for the v6 Diagnosi charts and sparklines.
        LiveHistory.start()

        // Create notification channels — must happen before any notification is posted
        NotificationHelper.createChannels(this)

        // Pre-warm the Ford Focus icon bitmap on a background thread.
        // ic_ford_focus.png is 5 MB — decoding it on the main thread when the first
        // regen notification fires caused a ServiceANR. Doing it here at startup
        // (background thread) ensures it is ready before any notification fires.
        NotificationHelper.warmIconCache(this)

        // One-time cleanup: re-label legacy false-positive "interrupted" regens
        // (recorded by the old detector) so they aren't shown or read by the AI
        // as problems. Runs once; guarded by a flag.
        val prefs = getSharedPreferences("focus_prefs", MODE_PRIVATE)
        if (!prefs.getBoolean("relabel_legacy_v1", false)) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    RegenHistoryRepository(this@FocusApp).relabelLegacyInterrupted()
                    prefs.edit().putBoolean("relabel_legacy_v1", true).apply()
                } catch (_: Exception) { /* retry on next launch */ }
            }
        }
    }
}
