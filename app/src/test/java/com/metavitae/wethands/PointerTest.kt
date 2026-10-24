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
        t += 2000 // past the quiet moment
        for (i in 0..20) assertNull(p.frame("PEACE", tip, t + i * 33).tap) // still held: no second tap
        t += 21 * 33
        for (i in 1..8) p.frame("POINT", tip, t + i * 33) // 264 ms dropped: re-armed
        t += 9 * 33
        var tapped = false
        for (i in 0..10) if (p.frame("PEACE", tip, t + i * 33).tap != null) tapped = true
        assert(tapped)
    }

    @Test fun quietMomentAfterATap() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        var t = 33L
        while (p.frame("PEACE", tip, t).tap == null) t += 33
        val tapAt = t
        // The hand relaxes open right after the tap: no Back during the quiet moment.
        val acts = (1..40).mapNotNull { i -> p.frame("OPEN", tip, tapAt + i * 33L).action?.let { tapAt + i * 33L } }
        assert(acts.all { it - tapAt >= 1500 + 500 }) { "Back fired too soon: $acts" }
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

    @Test fun jitterIsDamped() {
        val p = Pointer()
        var lo = 1f; var hi = 0f
        for (i in 0 until 60) {
            val o = p.frame("POINT", P(0.5f + if (i % 2 == 0) 0.006f else -0.006f, 0.5f), i * 33L)
            if (i > 5) { lo = minOf(lo, o.x); hi = maxOf(hi, o.x) }
        }
        assert(hi - lo < 0.005f) { "dot wandered ${hi - lo}" }
    }

    @Test fun bigMoveIsFollowedQuickly() {
        val p = Pointer()
        for (i in 0 until 30) p.frame("POINT", P(0.3f, 0.5f), i * 33L)
        var o = p.frame("POINT", P(0.7f, 0.5f), 30 * 33L)
        for (i in 31 until 40) o = p.frame("POINT", P(0.7f, 0.5f), i * 33L) // 300 ms later
        assert(o.x > 0.65f) { "dot lagging at ${o.x}" }
    }

    @Test fun openHandHeldIsBackOnce() {
        val p = Pointer()
        val acts = (0L..1500L step 33).mapNotNull { t -> p.frame("OPEN", tip, t).action?.let { t to it } }
        assertEquals(1, acts.size); assertEquals("BACK", acts[0].second); assert(acts[0].first >= 500)
    }

    @Test fun thumbsUpHeldIsHomeAndFistIsNothing() {
        val p = Pointer()
        assertEquals(listOf("HOME"), (0L..800L step 33).mapNotNull { t -> p.frame("THUMB", tip, t).action })
        val q = Pointer()
        assertEquals(emptyList<String>(), (0L..3000L step 33).mapNotNull { t -> q.frame("FIST", tip, t).action })
    }

    private fun hand(thumbTip: P, thumbMid: P, thumbBase: P): List<P> {
        val lm = MutableList(21) { P(0.5f, 0.6f) }
        lm[0] = P(0.5f, 0.8f)
        lm[2] = thumbBase; lm[3] = thumbMid; lm[4] = thumbTip
        for ((k, x) in listOf(5 to 0.45f, 9 to 0.5f, 13 to 0.55f, 17 to 0.6f)) {
            lm[k] = P(x, 0.6f); lm[k + 1] = P(x, 0.56f); lm[k + 2] = P(x, 0.6f); lm[k + 3] = P(x, 0.66f) // curled
        }
        return lm
    }

    @Test fun thumbsUpVsFist() {
        assertEquals("THUMB", Gestures.classify(hand(P(0.39f, 0.45f), P(0.40f, 0.55f), P(0.42f, 0.65f))))
        assertEquals("FIST", Gestures.classify(hand(P(0.47f, 0.63f), P(0.43f, 0.66f), P(0.42f, 0.70f))))
    }

    @Test fun briefOpenOrFistDoesNothing() {
        val p = Pointer()
        var t = 0L
        repeat(3) {
            for (i in 0..9) assertNull(p.frame("OPEN", tip, t + i * 33).action)
            t += 330
            for (i in 0..9) assertNull(p.frame("FIST", tip, t + i * 33).action)
            t += 330
        }
    }

    private fun pin(x: Float, y: Float, ratio: Float = 0.1f, reach: Float = 1.2f) = Pinch(ratio, reach, P(x, y))

    /** Holds the pinch from t, starting to move it, until the finger goes down; returns that time. */
    private fun pinchDown(p: Pointer, from: Long, at: Pinch): Long {
        var t = from
        var k = 0
        while (p.frame("OTHER", tip, t, at.copy(point = P(at.point.x, at.point.y - 0.004f * k))).drag?.touch != Pointer.Touch.DOWN) {
            t += 33; k++; assert(t - from < 500) { "no finger down" }
        }
        return t
    }

    @Test fun stillPinchNeverTouches() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        for (t in 33L..1500L step 33) assertNull(p.frame("OTHER", tip, t, pin(0.3f, 0.6f)).drag)
        assertNull(p.frame("POINT", tip, 1533, pin(0.3f, 0.6f, ratio = 0.6f)).drag) // opened: no lift, nothing was down
        var tapped = false
        for (t in 1566L..1900L step 33) if (p.frame("PEACE", tip, t).tap != null) tapped = true
        assert(tapped) { "a still pinch must not block the next tap" }
    }

    @Test fun lowerScreenNeedsHandOnlyAtTwoThirdsOfThePicture() {
        assertEquals(1f, Gestures.toScreen(P(0.5f, 0.68f)).y, 1e-4f)
        assertEquals(0f, Gestures.toScreen(P(0.5f, 0.08f)).y, 1e-4f)
    }

    @Test fun pinchDragsAndLetsGo() {
        val p = Pointer()
        for (t in 0L..300L step 33) p.frame("POINT", P(0.5f, 0.5f), t)
        assertNull(p.frame("OTHER", P(0.52f, 0.5f), 333, pin(0.45f, 0.55f)).drag) // not yet: must stay closed a moment
        val t0 = pinchDown(p, 366, pin(0.45f, 0.55f))
        assert(t0 - 333 >= 150)
        var last: Pointer.Drag? = null
        for (i in 1..15) last = p.frame("OTHER", tip, t0 + i * 33L, pin(0.45f, 0.55f - i * 0.02f)).drag
        assertEquals(Pointer.Touch.MOVE, last?.touch)
        assert(last!!.at.y < 0.35f) { "drag did not follow the hand up: ${last.at.y}" }
        val up = p.frame("POINT", tip, t0 + 600, pin(0.45f, 0.25f, ratio = 0.6f)).drag
        assertEquals(Pointer.Touch.UP, up?.touch)
    }

    @Test fun noPinchRightAfterATapOrADrag() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        var t = 33L
        while (p.frame("PEACE", tip, t).tap == null) t += 33
        // The victory sign closes into a pinch while the hand relaxes: no finger down.
        for (i in 1..30) assertNull(p.frame("OTHER", tip, t + i * 33L, pin(0.3f, 0.6f)).drag)
        val q = Pointer()
        q.frame("POINT", tip, 0)
        val d = pinchDown(q, 33, pin(0.3f, 0.6f))
        assertEquals(Pointer.Touch.UP, q.frame("POINT", tip, d + 33, pin(0.3f, 0.6f, ratio = 0.6f)).drag?.touch)
        for (i in 2..10) assertNull(q.frame("OTHER", tip, d + i * 33L, pin(0.3f, 0.6f)).drag) // flicker shut again: ignored
    }

    @Test fun dragsStayOffTheEdges() {
        val p = Pointer()
        p.frame("POINT", P(0.5f, 0.5f), 0)
        val d = pinchDown(p, 33, pin(0.5f, 0.5f))
        var last: Pointer.Drag? = null
        for (i in 1..20) last = p.frame("OTHER", tip, d + i * 33L, pin(0.5f, 0.5f - i * 0.05f)).drag
        assert(last!!.at.y >= Pointer.EDGE_Y - 1e-4f) { "drag reached the top edge: ${last.at.y}" }
    }

    @Test fun relaxedOpenHandIsBackOnlyOnce() {
        val p = Pointer()
        var backs = 0
        var t = 0L
        repeat(5) { // open hand, flickering to "other" now and then, for ~5 s
            for (i in 0..25) { if (p.frame("OPEN", tip, t).action != null) backs++; t += 33 }
            p.frame("OTHER", tip, t); t += 33
        }
        assertEquals(1, backs)
        for (i in 0..5) { p.frame("POINT", tip, t); t += 33 } // point again: Back is available again
        for (i in 0..25) { if (p.frame("OPEN", tip, t).action != null) backs++; t += 33 }
        assertEquals(2, backs)
    }

    @Test fun fistIsNotAPinchAndLongPinchIsNotHome() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        assertNull(p.frame("FIST", tip, 33, pin(0.3f, 0.6f, reach = 0.8f)).drag)
        val q = Pointer()
        q.frame("POINT", tip, 0)
        for (t in 33L..1500L step 33) assertNull(q.frame("FIST", tip, t, pin(0.3f, 0.6f)).action)
    }

    @Test fun briefHandLossKeepsTheFingerDown() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        val d = pinchDown(p, 33, pin(0.3f, 0.6f))
        assertNull(p.frame(null, null, d + 70).drag)
        assertNull(p.frame(null, null, d + 170).drag)
        assertEquals(Pointer.Touch.UP, p.frame(null, null, d + 370).drag?.touch)
    }
}
