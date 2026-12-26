package com.metavitae.wethands

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Three fingers held = cast to the TV, or stop casting. Android lets only its own Cast screen connect to a
 * TV, so this opens that screen and taps the TV for the user (reading the screen through Accessibility),
 * then taps Disconnect when stopping. The TV's name is remembered each time a cast starts. If the TV
 * isn't found the Cast screen stays open for the user to pick it by hand.
 */
class Caster(private val svc: HandService, private val record: (where: String, result: String) -> Unit) {
    private val prefs = svc.getSharedPreferences("cast", Context.MODE_PRIVATE)
    private val dm = svc.getSystemService(DisplayManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var search = 0 // bumped to cancel an older search

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {
            val d = dm.getDisplay(id) ?: return
            if (!isCast(d)) return
            if (!isGeneric(d.name)) prefs.edit().putString("tv", d.name).apply()
            record(d.name, "connected")
        }
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {}
    }

    fun start() = dm.registerDisplayListener(listener, main)

    fun stop() { search++; runCatching { dm.unregisterDisplayListener(listener) } }

    private fun isGeneric(name: String) = GENERIC.any { name.equals(it, ignoreCase = true) }

    private fun isCast(d: Display) = d.displayId != Display.DEFAULT_DISPLAY && (d.flags and Display.FLAG_PRESENTATION) != 0

    /** On the TV right now. */
    fun casting() = dm.displays.any { isCast(it) }

    fun toggle() {
        val on = dm.displays.firstOrNull { isCast(it) }
        // Every name the TV might go by on the Cast screen; a generic one ("Cast Receiver", from YouTube's own
        // casting) is never there and in v0.9 replaced the real TV name.
        val names = listOfNotNull(on?.name, prefs.getString("tv", null), rememberedByPhone()).filterNot { isGeneric(it) }.distinct()
        val tv = names.firstOrNull()
        record(tv ?: "", "three-finger sign seen")
        try {
            svc.startActivity(Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { record("", "Cast screen did not open: ${e.message}"); return }
        if (tv == null) { record("", "no TV known yet: pick it on the Cast screen once, it is remembered after"); return }
        val id = ++search
        val until = SystemClock.uptimeMillis() + 15_000
        if (on == null) find(id, until, names) { record(tv, "tapped the TV") }
        else find(id, until, names) {
            find(id, SystemClock.uptimeMillis() + 5_000, STOP_WORDS) { record(tv, "tapped Disconnect") }
        }
    }

    /** Looks every half second until [until] for a node showing one of [texts], taps it, then runs [then]. */
    private fun find(id: Int, until: Long, texts: List<String>, then: () -> Unit) {
        if (id != search) return
        val node = svc.windows.mapNotNull { it.root }.plus(listOfNotNull(svc.rootInActiveWindow))
            .firstNotNullOfOrNull { root -> texts.firstNotNullOfOrNull { t -> root.findAccessibilityNodeInfosByText(t).firstOrNull() } }
        val target = node?.let { clickable(it) }
        if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { then(); return }
        if (SystemClock.uptimeMillis() > until) { record(texts.first(), "not found on the Cast screen: left open to pick by hand"); return }
        main.postDelayed({ find(id, until, texts, then) }, 500)
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        return c
    }

    /** First run only: the TV the phone itself remembers from earlier casts (hidden Android call; may be refused). */
    private fun rememberedByPhone(): String? = runCatching {
        val status = dm.javaClass.getMethod("getWifiDisplayStatus").invoke(dm) ?: return null
        @Suppress("UNCHECKED_CAST")
        val shown = status.javaClass.getMethod("getDisplays").invoke(status) as Array<Any>
        shown.firstOrNull()?.let { it.javaClass.getMethod("getFriendlyDisplayName").invoke(it) as String }
    }.getOrNull()

    companion object {
        val GENERIC = listOf("Cast Receiver", "Built-in Screen", "Overlay")
        val STOP_WORDS = listOf("Disconnect", "Desconectar", "Stop casting", "Dejar de transmitir", "Stop", "Detener")
    }
}
