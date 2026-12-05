package com.example.fordfocusdpfscan.car

import android.content.Intent
import android.util.Log
import androidx.car.app.Screen
import androidx.car.app.Session
import com.example.fordfocusdpfscan.service.DpfForegroundService

// ═══════════════════════════════════════════════════════════════════════════════
// DpfSession.kt — Android Auto session manager.
//
// A Session is created for each Android Auto connection lifecycle.
// Responsibilities:
//   1. Provide the first screen to display: DashboardScreen "Auto" (Car API ≥ 6) or the
//      legacy DpfScreen on older hosts.
//   2. Ensure the BLE foreground service is running when the car connects —
//      even if the user didn't open the phone app first.
// ═══════════════════════════════════════════════════════════════════════════════

class DpfSession : Session() {

    /**
     * Called when Android Auto needs the first screen to display.
     * This is equivalent to Activity.setContentView().
     *
     * We also ensure the BLE foreground service is started here, so that if the
     * user plugs in Android Auto without having opened the phone app, monitoring
     * still starts automatically.
     */
    override fun onCreateScreen(intent: Intent): Screen {
        // Start the BLE foreground service (safe to call if already running).
        // ACTION_CONNECT = "connect to the SAVED dongle" and re-arms the reconnect
        // supervisor. startForegroundService() can throw on Android 12+ when the app
        // is in the background (ForegroundServiceStartNotAllowedException) — never let
        // that take down the Android Auto session: the screen still opens, and the
        // "Ricollega" action retries.
        try {
            val serviceIntent = Intent(carContext, DpfForegroundService::class.java).apply {
                action = DpfForegroundService.ACTION_CONNECT
            }
            carContext.startForegroundService(serviceIntent)
        } catch (e: Exception) {
            Log.w("DpfSession", "Could not start DpfForegroundService from Android Auto: ${e.javaClass.simpleName}: ${e.message}")
        }

        // Dashboard v7 (screens Auto / Valori). Kept on Car API 6+, the level it has been
        // tested on; older hosts keep the original 3-row ListTemplate screen.
        val api = carContext.carAppApiLevel
        Log.d("DpfSession", "Host Car API level = $api")
        return if (api >= 6) DashboardScreen(carContext) else DpfScreen(carContext)
    }
}
