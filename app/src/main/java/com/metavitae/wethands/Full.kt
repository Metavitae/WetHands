package com.metavitae.wethands

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * FULL HANDLOFT (founder, Dec 26): the Play app is free to download. The first 7 days every sign works; after that the basics
 * stay free forever (point, tap, wink, pages, Back, Home, volume, pause) and the rest is one payment. The founder's own
 * build and the testers' build are always full. The payment itself is Google Play's (Shop.kt, src/play).
 */
object Full {
    const val TRIAL_DAYS = 7
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private fun prefs(c: Context) = c.getSharedPreferences("full", Context.MODE_PRIVATE)

    /** Whole days left, counting today; the count starts with the first watching, not with the install ([start] 0 = not yet). */
    fun daysLeft(start: Long, now: Long): Int =
        if (start == 0L || now < start) TRIAL_DAYS else (TRIAL_DAYS - ((now - start) / DAY_MS)).coerceIn(0, TRIAL_DAYS.toLong()).toInt()

    /**
     * A sign of the paid part. Never locked: stopping the TV ([casting]) and leaving the big video (ZOOM_SMALL), so nobody is
     * stuck in something they started on the last free day.
     */
    fun paid(action: String, casting: Boolean): Boolean =
        action.startsWith("APP:") || action == "MAPS" || action == "MIC" || action == "ZOOM_BIG" || action == "CAST" && !casting

    /**
     * What a locked sign says, every time (founder, Dec 26: after NOT NOW "the sign doesn't respond", it looked broken).
     * English to Spanish.
     */
    fun lockedText(action: String): Pair<String, String> = when (action) {
        "APP:LOOSE" -> "The call app is part of full Handloft" to "La app de llamadas es parte de Handloft completo"
        "APP:HORNS" -> "Music is part of full Handloft" to "La música es parte de Handloft completo"
        "MAPS" -> "Maps are part of full Handloft" to "Los mapas son parte de Handloft completo"
        "CAST" -> "Sending to the TV is part of full Handloft" to "Enviar a la tele es parte de Handloft completo"
        "ZOOM_BIG" -> "Big video is part of full Handloft" to "El video grande es parte de Handloft completo"
        "MIC" -> "Voice typing is part of full Handloft" to "Dictar por voz es parte de Handloft completo"
        else -> "This sign is part of full Handloft" to "Este gesto es parte de Handloft completo"
    }

    fun begin(c: Context) { if (BuildConfig.PLAY && prefs(c).getLong("start", 0L) == 0L) prefs(c).edit().putLong("start", System.currentTimeMillis()).apply() }
    fun days(c: Context) = daysLeft(prefs(c).getLong("start", 0L), System.currentTimeMillis())
    fun bought(c: Context) = prefs(c).getBoolean("bought", false)
    fun setBought(c: Context, yes: Boolean) { if (yes != bought(c)) prefs(c).edit().putBoolean("bought", yes).apply() }
    /** Everything open: not the Play app, bought, or still in the free days. */
    fun open(c: Context) = !BuildConfig.PLAY || bought(c) || days(c) > 0

    /** The screen comes by itself once a day at most; true = show it now. */
    fun askNow(c: Context): Boolean {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        if (prefs(c).getString("asked", "") == today) return false
        prefs(c).edit().putString("asked", today).apply(); return true
    }
}
