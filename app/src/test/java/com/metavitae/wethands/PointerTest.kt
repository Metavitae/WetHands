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

    @Test fun relaxingOutOfAVictoryIsNotASecondTap() {
        // founder's self-test, Oct 29 (R2 "TAP TAP"): fingers relaxing from the victory sign pass through nothing (OTHER)
        // and look like a victory again; only a clear other sign arms the next tap
        val p = Pointer()
        p.frame("POINT", tip, 0)
        var t = 33L
        while (p.frame("PEACE", tip, t).tap == null) t += 33
        var taps = 0
        for (i in 1..300) {
            val g = if ((i / 10) % 2 == 0) "OTHER" else "PEACE"
            if (p.frame(g, tip, t + i * 33L).tap != null) taps++
        }
        assertEquals(0, taps)
        t += 301 * 33
        for (i in 1..8) p.frame("POINT", tip, t + i * 33)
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
        val acts = (0L..3000L step 33).mapNotNull { t -> p.frame("OPEN", tip, t).action?.let { t to it } }
        assertEquals(1, acts.size); assertEquals("BACK", acts[0].second); assert(acts[0].first >= 1500)
        val q = Pointer() // a hand left open for a second (relaxing during a video): no Back
        assertEquals(emptyList<String>(), (0L..1100L step 33).mapNotNull { t -> q.frame("OPEN", tip, t).action })
    }

    @Test fun thumbsUpHeldIsHomeAndFistIsOnlyThePause() {
        val p = Pointer()
        assertEquals(listOf("HOME"), (0L..800L step 33).mapNotNull { t -> p.frame("THUMB", tip, t).action })
        val q = Pointer()
        assertEquals(listOf("SLEEP"), (0L..3500L step 33).mapNotNull { t -> q.frame("FIST", tip, t).action })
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

    @Test fun hitchhikerIsTheSidewaysThumb() {
        assertEquals("HITCH", Gestures.classify(hand(P(0.25f, 0.62f), P(0.32f, 0.63f), P(0.40f, 0.66f))))   // ~15° from level
        assertEquals("OTHER", Gestures.classify(hand(P(0.27f, 0.50f), P(0.35f, 0.58f), P(0.42f, 0.65f))))   // ~45°: neither
        assertEquals("THUMB", Gestures.classify(hand(P(0.39f, 0.45f), P(0.40f, 0.55f), P(0.42f, 0.65f))))   // ~81°: Home
    }

    @Test fun hitchhikerHeldTwoSecondsOpensMapsOnce() {
        val p = Pointer()
        val acts = (0L..4000L step 33).mapNotNull { t -> p.frame("HITCH", tip, t).action?.let { t to it } }
        assertEquals(1, acts.size); assertEquals("MAPS", acts[0].second); assert(acts[0].first >= 2000)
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

    @Test fun lowerScreenNeedsHandOnlyAtTwoThirdsOfThePicture() {
        assertEquals(1f, Gestures.toScreen(P(0.5f, 0.68f)).y, 1e-4f)
        assertEquals(0f, Gestures.toScreen(P(0.5f, 0.08f)).y, 1e-4f)
    }

    @Test fun relaxedOpenHandIsBackOnlyOnce() {
        val p = Pointer()
        var backs = 0
        var t = 0L
        repeat(5) { // open hand, flickering to "other" now and then, for ~10 s
            for (i in 0..60) { if (p.frame("OPEN", tip, t).action != null) backs++; t += 33 }
            p.frame("OTHER", tip, t); t += 33
        }
        assertEquals(1, backs)
        for (i in 0..5) { p.frame("POINT", tip, t); t += 33 } // point again: Back is available again
        for (i in 0..60) { if (p.frame("OPEN", tip, t).action != null) backs++; t += 33 }
        assertEquals(2, backs)
    }

    @Test fun fistIsNotAPinchAndLongPinchIsNotHome() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        assertNull(p.frame("FIST", tip, 33, pin(0.3f, 0.6f, reach = 0.8f)).flick)
        val q = Pointer()
        q.frame("POINT", tip, 0)
        for (t in 33L..3000L step 33) assertNull(q.frame("FIST", tip, t, pin(0.3f, 0.6f)).action)
    }


    /** Pinch held at `at` from t until it counts (0.15 s), then moved by (dx, dy) over 0.3 s; returns the flicks. */
    private fun pinchMove(p: Pointer, from: Long, at: P, dx: Float, dy: Float, settle: Int = 6): List<String> {
        val out = mutableListOf<String>()
        var t = from
        repeat(settle) { p.frame("OTHER", tip, t, pin(at.x, at.y)).flick?.let { out += it }; t += 33 }
        for (i in 1..10) { p.frame("OTHER", tip, t, pin(at.x + dx * i / 10, at.y + dy * i / 10)).flick?.let { out += it }; t += 33 }
        for (i in 1..10) { p.frame("OTHER", tip, t, pin(at.x + dx, at.y + dy)).flick?.let { out += it }; t += 33 }
        return out
    }

    @Test fun pinchAndMoveIsOnePageThatWay() {
        assertEquals(listOf("UP"), pinchMove(Pointer().also { it.frame("POINT", tip, 0) }, 33, P(0.5f, 0.6f), 0f, -0.3f))
        assertEquals(listOf("DOWN"), pinchMove(Pointer().also { it.frame("POINT", tip, 0) }, 33, P(0.5f, 0.3f), 0.02f, 0.3f))
        assertEquals(listOf("LEFT"), pinchMove(Pointer().also { it.frame("POINT", tip, 0) }, 33, P(0.6f, 0.5f), -0.3f, 0.05f))
        assertEquals(listOf("RIGHT"), pinchMove(Pointer().also { it.frame("POINT", tip, 0) }, 33, P(0.3f, 0.5f), 0.3f, 0f))
    }

    @Test fun stillOrSmallPinchDoesNothing() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        assertEquals(emptyList<String>(), pinchMove(p, 33, P(0.5f, 0.5f), 0f, 0f, settle = 40))
        val q = Pointer()
        q.frame("POINT", tip, 0)
        assertEquals(emptyList<String>(), pinchMove(q, 33, P(0.5f, 0.5f), 0.05f, -0.05f))
    }

    @Test fun onePagePerPinch() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        // Keeps moving a long way while still pinched: still one page.
        assertEquals(listOf("UP"), pinchMove(p, 33, P(0.5f, 0.9f), 0f, -0.8f))
    }

    @Test fun noPageRightAfterATap() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        var t = 33L
        while (p.frame("PEACE", tip, t).tap == null) t += 33
        // The victory sign closes onto the thumb and the hand moves while relaxing: no page.
        assertEquals(emptyList<String>(), pinchMove(p, t + 33, P(0.5f, 0.6f), 0f, -0.3f))
    }

    @Test fun nextPageNeedsThePinchOpened() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        assertEquals(listOf("UP"), pinchMove(p, 33, P(0.5f, 0.7f), 0f, -0.3f))
        var t = 33L + 26 * 33
        for (i in 0..5) { p.frame("POINT", tip, t, pin(0.5f, 0.4f, ratio = 0.6f)); t += 33 } // open
        t += 1600 // past the quiet moment
        assertEquals(listOf("UP"), pinchMove(p, t, P(0.5f, 0.7f), 0f, -0.3f))
    }

    @Test fun threeFingersHeldIsCastOnce() {
        val p = Pointer()
        val acts = (0L..4000L step 33).mapNotNull { t -> p.frame("THREE", tip, t).action?.let { t to it } }
        assertEquals(1, acts.size); assertEquals("CAST", acts[0].second); assert(acts[0].first >= 1500)
        val q = Pointer()
        assertEquals(emptyList<String>(), (0L..1300L step 33).mapNotNull { t -> q.frame("THREE", tip, t).action })
    }

    @Test fun threeFingersAreRecognised() {
        val lm = MutableList(21) { P(0.5f, 0.6f) }
        lm[0] = P(0.5f, 0.9f)
        for ((k, x) in listOf(5 to 0.45f, 9 to 0.5f, 13 to 0.55f, 17 to 0.6f)) {
            lm[k] = P(x, 0.7f); lm[k + 1] = P(x, 0.6f); lm[k + 2] = P(x, 0.5f); lm[k + 3] = P(x, 0.4f) // straight
        }
        lm[20] = P(0.6f, 0.75f) // pinky folded
        assertEquals("THREE", Gestures.classify(lm))
    }

    private fun hand(wristX: Float, wristY: Float, size: Float) = MutableList(21) { P(wristX, wristY - size) }.also { it[0] = P(wristX, wristY) }

    @Test fun secondHandDoesNotStealTheDot() {
        val mine = hand(0.3f, 0.7f, 0.12f); val other = hand(0.7f, 0.7f, 0.2f)
        assertEquals(0, Gestures.pickHand(listOf(mine, other), P(0.32f, 0.69f)))
        assertEquals(1, Gestures.pickHand(listOf(other, mine), P(0.32f, 0.69f)))
        assertEquals(0, Gestures.pickHand(listOf(mine), P(0.9f, 0.1f)))
    }

    @Test fun pinchPointIsNotHeldAtTheEdge() {
        assertEquals(1f, Gestures.toScreen(P(0.1f, 0.5f)).x, 1e-4f)
        assert(Gestures.toScreen(P(0.1f, 0.5f), clamp = false).x > 1.1f)
    }

    @Test fun pageStartedAtTheEdgeStillCounts() {
        // Pinch starts right at the screen's left edge and moves further left (off the screen in screen units).
        assertEquals(listOf("LEFT"), pinchMove(Pointer().also { it.frame("POINT", tip, 0) }, 33, P(0.02f, 0.5f), -0.15f, 0f))
    }

    @Test fun fistHeldOneAndAHalfSecondsSleepsAndAgainWakes() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        val acts = (1..100).mapNotNull { i -> p.frame("FIST", tip, i * 33L).action }
        assertEquals(listOf("SLEEP"), acts)
        // Asleep: nothing fires, the star stays put.
        var t = 3400L  // well after the sleep
        for (g in listOf("PEACE", "OPEN", "THUMB", "THREE")) for (i in 0..80) {
            val o = p.frame(g, P(0.9f, 0.1f), t); t += 33
            assertNull(o.tap); assertNull(o.action); assertEquals(Pointer.Look.ASLEEP, o.look); assertEquals(0.3f, o.x, 1e-4f)
        }
        val wake = (1..100).mapNotNull { i -> p.frame("FIST", tip, t + i * 33L).action }
        assertEquals(listOf("WAKE"), wake)
    }

    @Test fun onlyAnUprightFistIsThePause() {
        // wrist at lm[0], middle knuckle at lm[9]: the line from one to the other is the arm's direction
        fun arm(deg: Double): Float {
            val lm = MutableList(21) { P(0.5f, 0.5f) }
            val r = Math.toRadians(deg)
            lm[9] = P((0.5 + 0.1 * kotlin.math.sin(r)).toFloat(), (0.5 - 0.1 * kotlin.math.cos(r)).toFloat())
            return Gestures.armAngle(lm)
        }
        assert(arm(13.0) <= Gestures.PAUSE_ARM_MAX_DEG)    // his real pauses: 13-35°
        assert(arm(35.0) <= Gestures.PAUSE_ARM_MAX_DEG)
        assert(arm(55.0) > Gestures.PAUSE_ARM_MAX_DEG)     // tilted: the old rule let it pause
        assert(arm(90.0) > Gestures.PAUSE_ARM_MAX_DEG)     // lying sideways
        assert(arm(170.0) > Gestures.PAUSE_ARM_MAX_DEG)    // hanging down
    }

    @Test fun shortFistDoesNothing() {
        val p = Pointer()
        p.frame("POINT", tip, 0)
        assertEquals(emptyList<String>(), (1..40).mapNotNull { i -> p.frame("FIST", tip, i * 33L).action })   // 1.32 s: under the 1.5 s pause
        assertEquals(emptyList<String>(), (1..40).mapNotNull { i -> p.frame("FIST", tip, 3200 + i * 33L).action }) // hand away, fist again
    }

    @Test fun fingersTogetherAreNotAVictorySign() {
        fun hand(spreadDeg: Double): List<P> {
            val lm = MutableList(21) { P(0.5f, 0.8f) }
            val r = Math.toRadians(spreadDeg / 2)
            lm[5] = P(0.48f, 0.5f); lm[8] = P((0.48f - 0.2f * kotlin.math.sin(r)).toFloat(), (0.5f - 0.2f * kotlin.math.cos(r)).toFloat())
            lm[9] = P(0.52f, 0.5f); lm[12] = P((0.52f + 0.2f * kotlin.math.sin(r)).toFloat(), (0.5f - 0.2f * kotlin.math.cos(r)).toFloat())
            return lm
        }
        assertEquals(30f, Gestures.spread(hand(30.0)), 0.5f)
        assert(Gestures.spread(hand(4.0)) < Gestures.V_MIN)
        assert(Gestures.spread(hand(25.0)) > Gestures.V_MIN)
    }

    @Test fun aHeldPinchIsNotThePause() {
        val p = Pointer()
        val pin = Pinch(0.1f, 1.3f, P(0.5f, 0.5f))
        // the tracker reads the pinching hand's fingers as folded (FIST) while thumb and index touch
        val acts = (1..90).mapNotNull { i -> p.frame("FIST", tip, i * 33L, pin).action }
        assertEquals(emptyList<String>(), acts)
    }

    @Test fun okRingPagesEasierThanTheCurledPinch() {
        fun pages(ok: Boolean): List<String> {
            val p = Pointer()
            p.frame("POINT", tip, 0)
            return (1..40).mapNotNull { i -> val t = 500L + i * 33; p.frame("OTHER", tip, t, Pinch(0.36f, 0.9f, P(0.5f, 0.5f - i * 0.006f), ok)).flick }
        }
        assertEquals(listOf("UP"), pages(true))      // ring at 0.36 with the other fingers up: a page
        assertEquals(emptyList<String>(), pages(false)) // the same gap with the fingers curled: not a pinch
    }

    @Test fun starGoesBackWhenTheRingCloses() {
        val p = Pointer()
        for (t in 0L..600L step 33) p.frame("POINT", P(0.3f, 0.6f), t)
        // the index curls in: the star is dragged down a little before the ring is read
        for (t in 633L..800L step 33) p.frame("POINT", P(0.3f, 0.6f + (t - 600) * 0.0005f), t)
        var o = p.frame("OTHER", tip, 833, Pinch(0.2f, 0.9f, P(0.5f, 0.5f), true))
        for (t in 866L..1100L step 33) o = p.frame("OTHER", tip, t, Pinch(0.2f, 0.9f, P(0.5f, 0.5f), true))
        assertEquals(Pointer.Look.DRAGGING, o.look)
        assertEquals(0.6f, o.y, 0.02f)
    }

    @Test fun fartherHandNeedsLessMovement() {
        assertEquals(1f, Gestures.reach(0.30f), 1e-4f)          // close: unchanged
        assertEquals(2f, Gestures.reach(0.13f), 1e-4f)          // about twice as far: twice the reach
        assertEquals(3.25f, Gestures.reach(0.08f), 1e-3f)       // under 1 m (founder, Oct 25): was capped at 2.5
        assertEquals(Gestures.REACH_MAX, Gestures.reach(0.03f), 1e-4f)
        val near = Gestures.toScreen(P(0.4f, 0.38f)); val far = Gestures.toScreen(P(0.4f, 0.38f), gain = 2f)
        assertEquals(0.667f, near.x, 0.01f); assertEquals(0.833f, far.x, 0.01f)
        assertEquals(0.5f, far.y, 1e-4f)                         // the middle stays the middle
    }

    /** A hand pointing up with the given fingers straight (index, middle, ring, little); [splay] = degrees each finger leans out. */
    private fun fingers(up: List<Boolean>, splay: List<Float> = listOf(0f, 0f, 0f, 0f)): List<P> {
        val lm = MutableList(21) { P(0.5f, 0.8f) }
        val bases = listOf(5 to 0.44f, 9 to 0.48f, 13 to 0.52f, 17 to 0.56f)
        bases.forEachIndexed { i, (k, x) ->
            val a = Math.toRadians(splay[i].toDouble())
            val len = if (up[i]) 0.25f else 0.03f
            lm[k] = P(x, 0.6f)
            lm[k + 1] = P(x, 0.55f); lm[k + 2] = P(x, 0.5f)
            lm[k + 3] = P((x + len * kotlin.math.sin(a)).toFloat(), (0.6f - len * kotlin.math.cos(a)).toFloat())
        }
        return lm
    }

    @Test fun hornsAndMiddleFingerAreRead() {
        assertEquals("HORNS", Gestures.classify(fingers(listOf(true, false, false, true))))
        assertEquals("BIRD", Gestures.classify(fingers(listOf(false, true, false, false))))
    }

    @Test fun halfStraightLittleFingerWithThumbOutIsCallNotMaps() {
        // Oct 26: hang loose with the little finger at ~1.28 read as the hitchhiker (fist + sideways thumb) and opened Maps
        val lm = fingers(listOf(false, false, false, false)).toMutableList().also {
            it[8] = P(0.44f, 0.64f); it[12] = P(0.48f, 0.64f); it[16] = P(0.52f, 0.64f)   // curled tight
            it[20] = P(0.62f, 0.56f)                                                      // little finger half straight (1.28)
            it[2] = P(0.42f, 0.7f); it[3] = P(0.34f, 0.69f); it[4] = P(0.26f, 0.68f)       // thumb out sideways
        }
        assertEquals("LOOSE", Gestures.classify(lm))
        val hitch = lm.toMutableList().also { it[20] = P(0.58f, 0.64f) }                  // little finger curled: the real hitchhiker
        assertEquals("HITCH", Gestures.classify(hitch))
    }

    @Test fun hangLooseNeedsTheThumbOut() {
        val tucked = fingers(listOf(false, false, false, true)).toMutableList().also { it[4] = P(0.47f, 0.6f) }   // thumb tip on the curled fingers
        val out = fingers(listOf(false, false, false, true)).toMutableList().also { it[4] = P(0.26f, 0.55f) }      // thumb stretched to the side
        assertEquals("PINKY", Gestures.classify(tucked))
        assertEquals("LOOSE", Gestures.classify(out))
        assertEquals("HORNS", Gestures.classify(fingers(listOf(true, false, false, true)).toMutableList().also { it[4] = P(0.26f, 0.55f) }))
    }

    /** Index up, the thumb from its base (0.42, 0.7) out [deg] degrees from the index (0 = along it, 90 = straight out to the side). */
    private fun pointWithThumb(deg: Double, len: Float = 0.17f) = fingers(listOf(true, false, false, false)).toMutableList().also {
        val a = Math.toRadians(deg)
        it[2] = P(0.42f, 0.7f)
        it[3] = P((0.42 - len / 2 * kotlin.math.sin(a)).toFloat(), (0.7 - len / 2 * kotlin.math.cos(a)).toFloat())
        it[4] = P((0.42 - len * kotlin.math.sin(a)).toFloat(), (0.7 - len * kotlin.math.cos(a)).toFloat())
    }

    @Test fun lNeedsTheThumbStraightOutToTheSide() {
        assertEquals("L", Gestures.classify(pointWithThumb(90.0)))
        assertEquals("L", Gestures.classify(pointWithThumb(75.0)))
        assertEquals("L", Gestures.classify(pointWithThumb(62.0)))   // his real L on the POCO: 58-70°
        assertEquals("POINT", Gestures.classify(pointWithThumb(40.0)))   // a relaxed point, thumb loosely out
        assertEquals("POINT", Gestures.classify(fingers(listOf(true, false, false, false)).toMutableList().also { it[4] = P(0.47f, 0.6f) }))   // thumb tucked
        assertEquals("POINT", Gestures.classify(pointWithThumb(90.0, len = 0.06f)))   // thumb only a little out
    }

    @Test fun lHeldStillZoomsOnceAndMovingNever() {
        val still = Pointer(); val fired = mutableListOf<String>()
        for (t in 0L..3000L step 33) still.frame("L", P(0.5f, 0.5f), t).action?.let { fired += it }
        assertEquals(listOf("ZOOM"), fired)
        val moving = Pointer(); fired.clear()
        for (t in 0L..3000L step 33) moving.frame("L", P(0.2f + t / 6000f, 0.5f), t).action?.let { fired += it }
        assertEquals(emptyList<String>(), fired)
        val o = Pointer().frame("L", P(0.3f, 0.4f), 0)
        assertEquals(Pointer.Look.POINTING, o.look)   // the star still follows an L
    }

    /** A fist held upright (seen from the side, index knuckle on top) with the thumb's middle joint and tip at [j] and [tip]. */
    private fun uprightFist(j: P, tip: P): List<P> = MutableList(21) { P(0.5f, 0.8f) }.also {
        listOf(5 to 0.5f, 9 to 0.6f, 13 to 0.66f, 17 to 0.72f).forEach { (k, y) ->
            it[k] = P(0.5f, y); it[k + 1] = P(0.55f, y); it[k + 2] = P(0.57f, y + 0.02f); it[k + 3] = P(0.56f, y + 0.02f)   // curled
        }
        it[1] = P(0.47f, 0.7f); it[2] = P(0.46f, 0.62f); it[3] = j; it[4] = tip
    }

    @Test fun micIsTheThumbOnTheIndexNotThumbsUpOrFist() {
        val mic = uprightFist(P(0.52f, 0.56f), P(0.58f, 0.53f))        // founder's photo: nothing sticks out, thumb tip on the index end joint
        val thumbsUp = uprightFist(P(0.45f, 0.48f), P(0.44f, 0.34f))   // straight up, far above
        val fist = hand(P(0.47f, 0.63f), P(0.43f, 0.66f), P(0.42f, 0.70f))   // pause fist: knuckles to the camera (upright 0)
        val micMiddleJoint = uprightFist(P(0.47f, 0.56f), P(0.54f, 0.58f))     // phone log: upright fist, thumb tip on the middle finger
        assertEquals("MIC", Gestures.classify(micMiddleJoint))
        assertEquals("MIC", Gestures.classify(mic))
        assertEquals("THUMB", Gestures.classify(thumbsUp))
        assertEquals("FIST", Gestures.classify(fist))
        assertEquals("FIST", Gestures.classify(mic, mic = false))
        // a thumb tucked on the fist never reaches the hitchhiker's distance (photos: MIC 0.32, hitchhiker 1.29)
        assert(Gestures.thumbNear(mic).first < Gestures.HITCH_NEAR)
    }

    @Test fun micHeldFiresOnceAfterOneAndAHalfSeconds() {
        val p = Pointer(); val fired = mutableListOf<Pair<Long, String>>()
        for (t in 0L..3000L step 33) p.frame("MIC", P(0.5f, 0.5f), t).action?.let { fired += t to it }
        assertEquals(listOf("MIC"), fired.map { it.second })
        assert(fired[0].first in 1500L..1600L) { "fired at ${fired[0].first}" }
    }

    @Test fun volumeModeHasItsOwnLook() {
        val p = Pointer()
        var o = p.frame("PINKY", P(0.5f, 0.5f), 0)
        for (t in 33L..1200L step 33) o = p.frame("PINKY", P(0.5f, 0.5f), t)
        assertEquals(Pointer.Look.VOLUME, o.look)
    }

    /** Volume run: hold the little finger at [startY] (raw picture), then move the knuckle by [dy] over 1.5 s; count notches. */
    private fun volumeRun(startY: Float, dy: Float, hand: Float = 0.2f): Pair<Int, Int> {
        val p = Pointer(); var up = 0; var down = 0
        for (t in 0L..1200L step 33) p.frame("PINKY", P(0.5f, 0.5f), t, knuckleY = startY, hand = hand)
        for (i in 1..45) {
            val o = p.frame("PINKY", P(0.5f, 0.5f), 1200L + i * 33, knuckleY = startY + dy * i / 45, hand = hand)
            if (o.action == "VOL_UP") up++; if (o.action == "VOL_DOWN") down++
        }
        for (i in 1..30) { val o = p.frame("PINKY", P(0.5f, 0.5f), 2700L + i * 33, knuckleY = startY + dy, hand = hand)
            if (o.action == "VOL_UP") up++; if (o.action == "VOL_DOWN") down++ }
        return up to down
    }

    @Test fun volumeDownFiveNotchesIsFive() {
        // 5 notches = 5 x 0.35 hand down (picture y grows downward); the founder (Oct 26): "it doesn't come down"
        assertEquals(0 to 5, volumeRun(0.5f, 5 * Pointer.VOL_STEP_HAND * 0.2f + 0.02f))
        assertEquals(5 to 0, volumeRun(0.5f, -(5 * Pointer.VOL_STEP_HAND * 0.2f + 0.02f)))
    }

    @Test fun volumeGoesDownWithTheHandLow() {
        // the old height stopped at the bottom of the screen: a hand already low could not go down at all
        assertEquals(0 to 3, volumeRun(0.7f, 3 * Pointer.VOL_STEP_HAND * 0.2f + 0.02f))
    }

    @Test fun volumeStepIsTheSameRealMoveFarAway() {
        // at 1 m the hand is small (0.08): the same move in hand-lengths gives the same notches
        assertEquals(0 to 4, volumeRun(0.5f, 4 * Pointer.VOL_STEP_HAND * 0.08f + 0.01f, hand = 0.08f))
    }

    @Test fun volumeRezeroMakesTurningBackOneStep() {
        val p = Pointer(); val step = Pointer.VOL_STEP_HAND * 0.2f; var t = 0L
        fun at(y: Float, ms: Long): List<String> { val got = mutableListOf<String>(); val end = t + ms
            while (t < end) { t += 33; p.frame("PINKY", P(0.5f, 0.5f), t, knuckleY = y, hand = 0.2f).action?.let { got += it } }; return got }
        at(0.5f, 1200)
        assertEquals(listOf("VOL_UP"), at(0.5f - 1.4f * step, 800))   // 1 notch up, then held still (re-zero)
        assertEquals(listOf("VOL_DOWN"), at(0.5f - 0.5f * step, 800)) // back down less than one step: still one notch down
    }

    @Test fun vulcanNeedsTheWideMiddleGap() {
        val vulcan = Gestures.gaps(fingers(listOf(true, true, true, true), listOf(-12f, -10f, 12f, 14f)))
        val relaxed = Gestures.gaps(fingers(listOf(true, true, true, true), listOf(-15f, -5f, 5f, 15f)))
        assert(Gestures.vulcan(vulcan)) { "vulcan gaps $vulcan" }
        assert(!Gestures.vulcan(relaxed)) { "relaxed gaps $relaxed" }
    }

    @Test fun personalSignHeldTwoSecondsOpensOnce() {
        val p = Pointer()
        assertEquals(emptyList<String>(), (0L..1900L step 33).mapNotNull { t -> p.frame("BIRD", tip, t).action })   // 1.9 s: nothing
        val q = Pointer()
        val acts = (0L..4000L step 33).mapNotNull { t -> q.frame("HORNS", tip, t).action?.let { t to it } }
        assertEquals(1, acts.size); assertEquals("APP:HORNS", acts[0].second); assert(acts[0].first >= 2000)
    }
}
