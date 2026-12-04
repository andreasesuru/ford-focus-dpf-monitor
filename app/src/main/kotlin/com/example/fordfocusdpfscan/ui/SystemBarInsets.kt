package com.example.fordfocusdpfscan.ui

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

// ═══════════════════════════════════════════════════════════════════════════════
// SystemBarInsets.kt — keeps every screen out of the status / navigation bars.
//
// From targetSdk 36 (required by Google Play since 31 Aug 2026), Android 16 forces
// edge-to-edge and IGNORES the theme's android:windowOptOutEdgeToEdgeEnforcement:
// without this, all layouts would draw under the status bar and the gesture bar,
// and adjustResize would no longer lift the input field above the keyboard.
//
// One central fix instead of touching every Activity: after each Activity's
// onCreate, the content root gets a padding equal to the system bars + display
// cutout, and at the bottom the larger of navigation bar and keyboard (IME).
// Where edge-to-edge is not enforced (Android ≤ 15 with the theme opt-out) the
// window already fits the bars, the reported insets are 0 and nothing changes.
// ═══════════════════════════════════════════════════════════════════════════════

object SystemBarInsets {

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            // Called after Activity.onCreate() returns (setContentView done). Edge-to-edge is only
            // enforced on Android 15+ (API 35), so this API 29+ callback covers every case.
            override fun onActivityPostCreated(activity: Activity, savedInstanceState: Bundle?) = apply(activity)
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    fun apply(activity: Activity) {
        val content = activity.findViewById<View>(android.R.id.content) ?: return
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime  = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(content)
    }
}
