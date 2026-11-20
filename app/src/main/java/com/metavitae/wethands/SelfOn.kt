package com.metavitae.wethands

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Founder, Nov 20: he switches Handloft's Accessibility off whenever he isn't using it, and was tired of turning it back on in
 * Settings every time. Once the phone has given Handloft WRITE_SECURE_SETTINGS (one adb command, run by him), opening Handloft or
 * tapping its widget/quick button puts Handloft back on Android's Accessibility list by itself. Without that grant nothing changes.
 */
object SelfOn {
    private const val TAG = "SelfOn"

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** true when Handloft was off and has just been switched back on (the service connects a moment later). */
    fun ensure(c: Context): Boolean {
        if (HandService.instance != null || !allowed(c)) return false
        return runCatching {
            val me = ComponentName(c, HandService::class.java).flattenToString()
            val cr = c.contentResolver
            val list = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val items = list.split(':').filter { it.isNotBlank() }
            if (items.none { it.equals(me, ignoreCase = true) }) Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (items + me).joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "accessibility switched back on")
            true
        }.getOrElse { Log.w(TAG, "could not switch accessibility on: $it"); false }
    }
}
