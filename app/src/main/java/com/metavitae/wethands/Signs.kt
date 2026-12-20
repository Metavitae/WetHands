package com.metavitae.wethands

import android.content.Context

/**
 * MY SIGNS (founder, Oct 26): what the optional signs do; which app the Call sign uses is chosen on Home (CALL APP, Oct 27). Kept on the phone only.
 * - Optional signs (horns, Vulcan salute): open an app the user picks, or nothing. A new user starts with nothing.
 * - CALL (hang loose, one of the ten normal signs): "" = the phone's own Phone app (the default), [CALL_RULE] = the
 *   founder's rule (WhatsApp on wifi, contacts without), or an app's package.
 * - The middle finger is not here: it stays the founder's hidden sign (the "personal" switch).
 */
class Signs(private val store: Store) {
    /** The few reads and writes Signs needs, so the rules can be checked without a phone. */
    interface Store {
        fun get(key: String): String?
        fun put(key: String, value: String)
        fun remove(key: String)
    }

    /** The app an optional sign opens, or "" for nothing (also for any sign that is not optional).
     *  HORNS = music in every version (founder, Dec 20): YouTube Music to start, any music app the person picks in MY SIGNS
     *  ("it could be any music app of choice"); without it on the phone, the phone's own music app. "none" = chose nothing. */
    fun app(sign: String): String = if (sign !in OPTIONAL) "" else when (val v = store.get("app_$sign")) {
        null -> DEFAULTS[sign] ?: ""
        NONE -> ""
        else -> v
    }

    /** Sets what an optional sign opens ("" = nothing). Fixed signs cannot be given a job: false. */
    fun setApp(sign: String, pkg: String): Boolean {
        if (sign !in OPTIONAL) return false
        if (pkg.isEmpty()) { if (sign in DEFAULTS) store.put("app_$sign", NONE) else store.remove("app_$sign") } else store.put("app_$sign", pkg)
        return true
    }

    fun call(): String = store.get("call") ?: CALL_PHONE
    fun setCall(value: String) { if (value == CALL_PHONE) store.remove("call") else store.put("call", value) }

    /** RESET ALL SIGNS: every optional sign back to its start (horns = YouTube Music, the rest nothing). The Call app lives in
     *  Settings now (founder, Oct 27), so it stays. */
    fun reset() { OPTIONAL.forEach { store.remove("app_$it") } }

    /** Once: the founder's phones (the old hidden "personal" switch on) keep what they did before MY SIGNS. */
    fun migrate(personal: Boolean) {
        if (store.get("migrated") != null) return
        if (personal) {
            store.put("app_HORNS", "com.google.android.apps.youtube.music")
            store.put("app_VULCAN", "com.anthropic.claude")
            store.put("call", CALL_RULE)
        }
        store.put("migrated", "1")
    }

    companion object {
        val OPTIONAL = listOf("HORNS", "VULCAN")
        const val YT_MUSIC = "com.google.android.apps.youtube.music"
        /** What an optional sign does before anyone changes it (founder, Dec 20: horns = YouTube Music in every version). */
        val DEFAULTS = mapOf("HORNS" to YT_MUSIC)
        private const val NONE = "none"
        const val CALL_PHONE = ""
        const val CALL_RULE = "rule"
        const val CALL_CONTACTS = "contacts"
        /** The calling apps CALL APP offers when they are on the phone (founder, Oct 27: the sign is only for calls). */
        val CALL_APPS = listOf(
            "com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp Business", "org.telegram.messenger" to "Telegram",
            "org.thoughtcrime.securesms" to "Signal", "com.facebook.orca" to "Messenger", "com.google.android.apps.tachyon" to "Google Meet",
            "com.viber.voip" to "Viber", "com.skype.raider" to "Skype", "us.zoom.videomeetings" to "Zoom", "jp.naver.line.android" to "LINE",
            "com.tencent.mm" to "WeChat", "com.microsoft.teams" to "Microsoft Teams", "com.imo.android.imoim" to "imo",
            "im.thebot.messenger" to "BOTIM", "com.discord" to "Discord")

        fun of(c: Context): Signs {
            val p = c.getSharedPreferences("signs", Context.MODE_PRIVATE)
            return Signs(object : Store {
                override fun get(key: String) = p.getString(key, null)
                override fun put(key: String, value: String) { p.edit().putString(key, value).apply() }
                override fun remove(key: String) { p.edit().remove(key).apply() }
            })
        }
    }
}
