package com.metavitae.wethands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceSignsTest {
    private val open = Face.Reading(0.30f, 0.30f, 0.05f, 0.05f, 0f)
    private val logs = mutableListOf<String>()
    private fun signs() = FaceSigns { k, t -> logs += "$k: $t" }
    private val star = { _: Long -> P(0.4f, 0.6f) }

    /** ~8 readings a second, like Handloft with the face reader on */
    private fun run(f: FaceSigns, seq: List<Pair<Face.Reading, Int>>, pointing: Boolean = true, handUp: Boolean = true, t0: Long = 10_000): List<FaceSigns.Ev> {
        val out = mutableListOf<FaceSigns.Ev>(); var t = t0
        for ((r, n) in seq) repeat(n) { f.frame(r, t, pointing, handUp, star)?.let { out += it }; t += 125 }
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
}
