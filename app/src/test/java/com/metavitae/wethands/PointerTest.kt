package com.metavitae.wethands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PointerTest {
    private val tip = P(0.3f, 0.6f)

    @Test fun pointMovesTheDot() {
        val p = Pointer()
        val o = p.frame("POINT", tip, 0)
        assertEquals(0.3f, o.x, 1e-4f); assertEquals(Pointer.Look.POINTING, o.look)
    }

    @Test fun peaceHeldTapsOnceAtTheDot() {
        val p = Pointer()
        for (t in 0L..500L step 33) p.frame("POINT", tip, t)
        var taps = 0
        for (t in 533L..1500L step 33) {
            val o = p.frame("PEACE", P(0.35f, 0.55f), t) // index tip nudged by the second finger
            o.tap?.let { taps++; assertEquals(0.3f, it.x, 0.01f); assertEquals(0.6f, it.y, 0.01f) }
        }
        assertEquals(1, taps)
    }

    @Test fun shortPeaceDoesNotTap() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        assertNull(p.frame("PEACE", tip, 33).tap)
        assertNull(p.frame("PEACE", tip, 100).tap)
        assertNull(p.frame("POINT", tip, 133).tap)
    }

    @Test fun secondTapNeedsTheSignDroppedFirst() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        var t = 33L
        while (p.frame("PEACE", tip, t).tap == null) t += 33
        for (i in 1..5) p.frame("POINT", tip, t + i * 33) // drop the sign for 165 ms: not enough
        t += 6 * 33
        for (i in 0..20) assertNull(p.frame("PEACE", tip, t + i * 33).tap)
        t += 21 * 33
        for (i in 1..8) p.frame("POINT", tip, t + i * 33) // 264 ms: re-armed
        t += 9 * 33
        var tapped = false
        for (i in 0..10) if (p.frame("PEACE", tip, t + i * 33).tap != null) tapped = true
        assert(tapped)
    }

    @Test fun noDotNoTapAndHidesWhenHandGone() {
        val p = Pointer()
        for (t in 0L..400L step 33) assertNull(p.frame("PEACE", tip, t).tap)
        p.frame("POINT", tip, 500)
        assertEquals(Pointer.Look.WAITING, p.frame(null, null, 700).look)
        assertEquals(Pointer.Look.HIDDEN, p.frame(null, null, 1200).look)
    }

    @Test fun screenIsMirrored() {
        val s = Gestures.toScreen(P(0.25f, 0.5f))
        assertNotNull(s)
        assert(s.x > 0.5f) // hand on the camera's left = person's right = dot on the right
    }
}
