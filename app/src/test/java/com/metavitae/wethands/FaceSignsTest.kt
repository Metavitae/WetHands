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

    private fun roll(deg: Float) = Face.Reading(0.28f, 0.28f, 0.05f, 0.05f, deg)

    @Test fun heldLeanDoesNothing() {
        // the founder's complaint (8T, Nov 23): leaning the head and staying there scrolled
        assertTrue(run(signs(), listOf(open to 10, roll(-16f) to 24, open to 4)).isEmpty())
        assertTrue(run(signs(), listOf(open to 10, roll(20f) to 12)).isEmpty())
    }

    @Test fun tiltAndBackScrollsOnce() {
        // out to the right shoulder for ~0.4 s and back: one scroll, RIGHT
        val ev = run(signs(), listOf(open to 10, roll(-8f) to 1, roll(-18f) to 3, roll(-2f) to 1, open to 6))
        assertEquals(listOf<FaceSigns.Ev>(FaceSigns.Ev.Tilt("RIGHT")), ev)
        val ev2 = run(signs(), listOf(open to 10, roll(17f) to 2, open to 6))
        assertEquals(listOf<FaceSigns.Ev>(FaceSigns.Ev.Tilt("LEFT")), ev2)
    }

    @Test fun slowLeanAndBackDoesNothing() {
        // drifting over a second and a half to 16 degrees and back is a lean, not a tilt
        val drift = (1..12).map { roll(-1.4f * it) to 1 } + listOf(roll(-17f) to 2) + (12 downTo 0).map { roll(-1.3f * it) to 1 }
        assertTrue(run(signs(), listOf(open to 10) + drift).isEmpty())
    }

    @Test fun restingLeanBecomesStraight() {
        // leaned at 14 degrees for a while, then a quick tilt-and-back from THERE still counts
        val ev = run(signs(), listOf(open to 10, roll(14f) to 20, roll(32f) to 2, roll(15f) to 4))
        assertEquals(listOf<FaceSigns.Ev>(FaceSigns.Ev.Tilt("LEFT")), ev)
    }

    @Test fun tiltNeedsAHandUp() {
        assertTrue(run(signs(), listOf(open to 10, roll(17f) to 2, open to 6), handUp = false).isEmpty())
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
