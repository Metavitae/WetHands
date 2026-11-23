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

    private fun meShort(c: Context) = ComponentName(c, HandService::class.java).flattenToShortString()

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** true when Handloft was off and has just been switched back on (the service connects a moment later). */
    fun ensure(c: Context): Boolean {
        if (HandService.instance != null || !allowed(c)) return false
        return runCatching {
            val me = ComponentName(c, HandService::class.java).flattenToString()
            val cr = c.contentResolver
            val list = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            val items = list.split(':').filter { it.isNotBlank() }
            val others = items.filterNot { it.equals(me, ignoreCase = true) || it.equals(meShort(c), ignoreCase = true) }
            // Nov 22: when Handloft's process dies while on, Android marks it "crashed" and never reconnects it, even though it is
            // still on the list (POCO showed Enabled + Crashed, Bound empty). Taking it off the list and putting it back clears that
            // mark — the same as switching it off and on in Settings. Proven by adb on the POCO before this change.
            if (others.size != items.size) Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (others + me).joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "accessibility switched back on")
            true
        }.getOrElse { Log.w(TAG, "could not switch accessibility on: $it"); false }
    }
}
