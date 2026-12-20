package com.metavitae.wethands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** MY SIGNS rules (Chat, Oct 26): no job = nothing, a chosen app is kept, reset clears, fixed signs can't be reassigned. */
class SignsTest {
    private fun signs() = Signs(object : Signs.Store {
        val m = mutableMapOf<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    })

    @Test fun aNewUserGetsYouTubeMusicOnHornsAndThePhoneApp() {
        val s = signs(); s.migrate(personal = false)
        assertEquals(Signs.YT_MUSIC, s.app("HORNS")); assertEquals("", s.app("VULCAN"))
        assertEquals(Signs.CALL_PHONE, s.call())
    }

    @Test fun aChosenAppIsKeptAndResetClearsTheOptionalSignsOnly() {
        val s = signs()
        s.setApp("HORNS", "com.example.music"); s.setCall("com.example.chat")
        assertEquals("com.example.music", s.app("HORNS")); assertEquals("com.example.chat", s.call())
        s.reset()
        assertEquals(Signs.YT_MUSIC, s.app("HORNS")); assertEquals("", s.app("VULCAN")); assertEquals("com.example.chat", s.call())
    }

    @Test fun choosingNothingForHornsSticks() {
        val s = signs(); s.setApp("HORNS", "")
        assertEquals("", s.app("HORNS"))
    }

    @Test fun fixedSignsCannotBeReassigned() {
        val s = signs()
        for (fixed in listOf("POINT", "PEACE", "THUMB", "OPEN", "FIST", "PINKY", "HITCH", "L", "MIC", "LOOSE", "BIRD", "THREE", "PINCH")) {
            assertFalse(fixed, s.setApp(fixed, "com.example.app"))
            assertEquals("", s.app(fixed))
        }
    }

    @Test fun theFoundersPhonesKeepWhatTheyDid() {
        val s = signs(); s.migrate(personal = true)
        assertEquals("com.google.android.apps.youtube.music", s.app("HORNS"))
        assertEquals("com.anthropic.claude", s.app("VULCAN"))
        assertEquals(Signs.CALL_RULE, s.call())
        s.setApp("HORNS", ""); s.migrate(personal = true)   // once only: a later change is never undone
        assertEquals("", s.app("HORNS"))
    }
}
