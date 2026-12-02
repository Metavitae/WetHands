package com.metavitae.wethands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceSignsTest {
    private val open = Face.Reading(0.30f, 0.30f, 0.05f, 0.05f, 0f)
    private val logs = mutableListOf<String>()
    /** taught like the teach step would: open 0.30 everywhere, each eye shuts to 0.05 while the other stays 0.30 */
    private val taught = FaceSigns.Calib(0.30f, 0.30f, 0.30f, 0.30f, 0.05f, 0.30f, 0.05f, 0.30f)
    private fun signs(c: FaceSigns.Calib? = taught) = FaceSigns { k, t -> logs += "$k: $t" }.also { it.calib = c }
    private val star = { _: Long -> P(0.4f, 0.6f) }

    /** ~8 readings a second, like Handloft with the face reader on */
    private fun run(f: FaceSigns, seq: List<Pair<Face.Reading, Int>>, pointing: Boolean = true, handUp: Boolean = true, t0: Long = 10_000, y: Float = 0.5f): List<FaceSigns.Ev> {
        val out = mutableListOf<FaceSigns.Ev>(); var t = t0
        for ((r, n) in seq) repeat(n) { f.frame(r, t, pointing, handUp, star, y)?.let { out += it }; t += 125 }
        return out
    }

    @Test fun winkTapsWhereTheStarWas() {
        val wink = Face.Reading(0.30f, 0.05f, 0.05f, 0.9f, 1f)
        val ev = run(signs(), listOf(open to 10, wink to 3, open to 4))
        assertEquals(1, ev.size); assertTrue(ev[0] is FaceSigns.Ev.Wink); assertEquals(0.4f, (ev[0] as FaceSigns.Ev.Wink).at.x)
    }

    @Test fun blinkDoesNothing() {
        val blink = Face.Reading(0.04f, 0.05f, 0.9f, 0.9f, 0f)
        assertTrue(run(signs(), listOf(open to 10, blink to 2, open to 4, blink to 1, open to 4)).isEmpty())
    }

    @Test fun noPointingNoWink() {
        val wink = Face.Reading(0.30f, 0.05f, 0.05f, 0.9f, 1f)
        assertTrue(run(signs(), listOf(open to 10, wink to 3, open to 4), pointing = false).isEmpty())
    }

    @Test fun lopsidedFirstPictureNeverWinks() {
        // POCO, Nov 30 (0.84 after a restart): the first picture had the left eye looking bigger; the old rule never
        // corrected it and every point became a left wink. Both eyes open (blink scores low) must never wink.
        val lopsided = Face.Reading(0.60f, 0.30f, 0.05f, 0.05f, 0f)
        assertTrue(run(signs(), listOf(lopsided to 1, open to 40)).isEmpty())
    }

    @Test fun heldLeanNeverWinks() {
        // POCO, Nov 23 (0.82): a head leaning and staying there makes one eye look smaller; that must never be a wink
        val leanSmallEye = Face.Reading(0.30f, 0.14f, 0.05f, 0.35f, 18f)
        assertTrue(run(signs(), listOf(open to 10, leanSmallEye to 24, open to 4)).isEmpty())
    }

    @Test fun leaningEyeIsNotAWink() {
        // tilted 12 degrees: one eye looks smaller, but that's the lean, not a wink
        val lean = Face.Reading(0.30f, 0.12f, 0.05f, 0.3f, 12f)
        val ev = run(signs(), listOf(open to 10, lean to 2, open to 4))
        assertTrue(ev.none { it is FaceSigns.Ev.Wink })
    }

    @Test fun briefOneFrameWinkStillCountsLate() {
        val wink = Face.Reading(0.30f, 0.05f, 0.05f, 0.9f, 1f)
        val ev = run(signs(), listOf(open to 10, wink to 1, open to 3))
        // one picture shut (125 ms) = at least LATE_MS: counted when the eye opens again
        assertEquals(1, ev.count { it is FaceSigns.Ev.Wink })
        assertNull(null)
    }

    @Test fun untaughtNeverWinks() {
        // Dec 1: WINKS is off until taught; no teaching = no winks, whatever the eyes do
        val wink = Face.Reading(0.30f, 0.05f, 0.05f, 0.9f, 1f)
        assertTrue(run(signs(null), listOf(open to 10, wink to 3, open to 4)).isEmpty())
    }

    @Test fun lookingDownIsNotAWink() {
        // POCO, Dec 1 (0.85): 14 winks the founder never made, most while pointing low on the screen. Looking down lowers
        // both lids, the left more. Taught: at the bottom his open eyes are L 0.15, R 0.24.
        val c = FaceSigns.Calib(0.30f, 0.30f, 0.15f, 0.24f, 0.05f, 0.28f, 0.06f, 0.27f)
        val downOpen = Face.Reading(0.15f, 0.24f, 0.05f, 0.05f, 0f)
        val downMore = Face.Reading(0.11f, 0.22f, 0.2f, 0.1f, 0f)
        assertTrue(run(signs(c), listOf(downOpen to 12, downMore to 4, downOpen to 6, downMore to 3, downOpen to 6), y = 0.9f).isEmpty())
        // a real wink at the bottom still taps
        val wink = Face.Reading(0.03f, 0.23f, 0.9f, 0.05f, 0f)
        assertEquals(1, run(signs(c), listOf(downOpen to 12, wink to 3, downOpen to 4), y = 0.9f).count { it is FaceSigns.Ev.Wink })
    }

    @Test fun teachStepLearnsBothEyesAndTheLookDown() {
        val t = WinkTeach(); var now = 1_000L
        fun f(r: Face.Reading, y: Float, x: Float = 0.5f) { now += 150; t.feed(r, y, x, now) }
        val top = Face.Reading(0.30f, 0.31f, 0.05f, 0.05f, 0f); val bot = Face.Reading(0.16f, 0.25f, 0.05f, 0.05f, 0f)
        val mid = Face.Reading(0.23f, 0.28f, 0.05f, 0.05f, 0f)
        repeat(5) { f(bot, 0.9f) }                  // pointing low too early: not counted for the top
        repeat(10) { f(top, 0.25f) }                // near the top but not on the circle: not counted
        repeat(10) { f(top, 0.12f, 0.9f) }          // top right corner, off the circle: not counted
        assertEquals(WinkTeach.Step.TOP, t.step); assertEquals(0, t.count)
        // Dec 1 founder: "barely adjusting my pointer when it goes onto the next point": the first moments on the circle don't count
        repeat(3) { f(top, 0.12f) }
        assertEquals(0, t.count); assertTrue(t.onTarget)
        repeat(WinkTeach.NEED_OPEN + 2) { f(top, 0.12f) }   // + the rest of the half-second hold
        assertEquals(WinkTeach.Step.BOTTOM, t.step)
        repeat(5) { f(bot, 0.88f) }                 // still the "Good." pause: nothing counts
        assertEquals(0, t.count)
        repeat(4 + WinkTeach.NEED_OPEN) { f(bot, 0.88f) }
        assertEquals(WinkTeach.Step.EYE_A, t.step)
        repeat(8) { f(mid, 0.6f) }                  // the pause
        // the right eye first (either eye may go first), with a blink in between that must not count
        val wR = Face.Reading(0.22f, 0.04f, 0.05f, 0.9f, 0f); val blink = Face.Reading(0.03f, 0.03f, 0.9f, 0.9f, 0f)
        repeat(3) { f(mid, 0.6f); f(wR, 0.6f); f(wR, 0.6f); f(mid, 0.6f); f(blink, 0.6f); f(mid, 0.6f) }
        assertEquals(WinkTeach.Step.EYE_B, t.step)
        repeat(8) { f(mid, 0.6f) }
        val wL = Face.Reading(0.03f, 0.27f, 0.9f, 0.05f, 0f)
        repeat(3) { f(mid, 0.6f); f(wR, 0.6f); f(mid, 0.6f) }   // the same eye again: not the other eye
        assertEquals(0, t.count)
        repeat(3) { f(mid, 0.6f); f(wL, 0.6f); f(mid, 0.6f) }
        assertEquals(WinkTeach.Step.DONE, t.step)
        val c = t.result!!
        assertEquals(0.30f, c.topL, 1e-4f); assertEquals(0.16f, c.botL, 1e-4f); assertEquals(0.03f, c.winkLL, 1e-4f); assertEquals(0.04f, c.winkRR, 1e-4f)
        assertEquals(c, FaceSigns.Calib.load(c.save()))
    }
}
