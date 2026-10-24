package com.metavitae.wethands

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One hand point, 0..1 across the camera picture (z = rough depth). */
data class P(val x: Float, val y: Float, val z: Float = 0f)

/** Thumb tip to index tip, as a share of the hand (wrist to middle knuckle); how far the index tip reaches; the pinch point (0..1 picture). */
data class Pinch(val ratio: Float, val reach: Float, val point: P)

/** Point vs victory sign. Same finger test as Finger Paint Lab (copied, theirs unchanged). */
object Gestures {
    /** Tip-to-wrist vs knuckle-to-wrist above this = finger straight. */
    const val EXTEND_RATIO = 1.35f
    private val FINGERS = listOf(5 to 8, 9 to 12, 13 to 16, 17 to 20) // index, middle, ring, pinky

    private fun d(a: P, b: P): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    fun classify(lm: List<P>): String {
        val e = FINGERS.map { (knuckle, tip) -> d(lm[0], lm[tip]) / max(1e-6f, d(lm[0], lm[knuckle])) > EXTEND_RATIO }
        val n = e.count { it }
        return when {
            e[0] && !e[1] && !e[2] && !e[3] -> "POINT"
            e[0] && e[1] && !e[2] && !e[3] -> "PEACE"
            n == 4 -> "OPEN"
            n == 0 && thumbUp(lm) -> "THUMB"
            n == 0 -> "FIST"
            else -> "OTHER"
        }
    }

    /**
     * Above this hand size (wrist to middle knuckle, share of the picture) the hand is holding or typing
     * on the phone, so it is ignored. A first guess: not measured yet (each record line logs the size).
     */
    const val TOO_CLOSE = 0.45f

    /** Below this size it is not the user's pointing hand (that measured 0.08-0.19 in v0.4); stray Backs fired at 0.04-0.07. */
    const val TOO_SMALL = 0.08f

    fun handSize(lm: List<P>): Float = hypot(lm[9].x - lm[0].x, lm[9].y - lm[0].y)

    /** Thumb stretched upward (tip above its middle joint, above its base, and well above the index knuckle). In a fist it rests across the fingers. */
    fun thumbUp(lm: List<P>): Boolean {
        val hand = handSize(lm)
        return lm[4].y < lm[3].y && lm[3].y < lm[2].y && lm[5].y - lm[4].y > 0.5f * hand
    }

    /** Pinch measures. In a fist the thumb also nears the index, but the index tip is curled back (reach < 1). */
    fun pinch(lm: List<P>): Pinch = Pinch(
        d(lm[4], lm[8]) / max(1e-6f, d(lm[0], lm[9])),
        d(lm[0], lm[8]) / max(1e-6f, d(lm[0], lm[5])),
        P((lm[4].x + lm[8].x) / 2, (lm[4].y + lm[8].y) / 2))

    /**
     * The screen's top and bottom edges match these heights in the camera picture. Kept high so that
     * reaching the bottom of the screen doesn't push the wrist out of the picture (v0.4 used 0.2-0.8
     * and drags in the lower half of the screen failed).
     */
    const val TOP = 0.08f
    const val BOTTOM = 0.68f

    /**
     * Camera point -> screen point (0..1). The middle of the picture covers the whole screen
     * (so the dot reaches the edges without the hand leaving the picture), and left/right is
     * mirrored so the dot moves the way the hand moves when the front camera faces the person.
     */
    fun toScreen(p: P, margin: Float = 0.2f, top: Float = TOP, bottom: Float = BOTTOM): P {
        val x = (p.x - margin) / (1 - 2 * margin); val y = (p.y - top) / (bottom - top)
        return P(min(1f, max(0f, 1 - x)), min(1f, max(0f, y)))
    }
}


/**
 * One Euro filter (Casiez et al.): heavy smoothing when the hand is nearly still (kills the jitter),
 * light smoothing when it moves fast (no lag). One per axis.
 */
class OneEuro(private val minCutoff: Float = 0.6f, private val beta: Float = 4f, private val dCutoff: Float = 1f) {
    private var prev = 0f; private var dPrev = 0f; private var tPrev = -1L

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * Math.PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }

    fun filter(v: Float, tMs: Long): Float {
        if (tPrev < 0) { prev = v; dPrev = 0f; tPrev = tMs; return v }
        val dt = max(1L, tMs - tPrev) / 1000f
        val d = (v - prev) / dt
        dPrev += alpha(dCutoff, dt) * (d - dPrev)
        prev += alpha(minCutoff + beta * kotlin.math.abs(dPrev), dt) * (v - prev)
        tPrev = tMs
        return prev
    }

    fun reset() { tPrev = -1L }
}

/**
 * Turns hand frames into a dot, taps and phone buttons.
 * - POINT: the dot follows the index fingertip (One Euro filter, and it ignores moves smaller than [deadZone]).
 * - PEACE held for [holdMs]: one tap where the dot was just BEFORE the second finger rose
 *   (raising it nudges the index tip). The next tap needs the sign dropped first.
 * - PINCH (thumb tip on index tip) and MOVE: the finger goes down where the dot is only once the hand starts
 *   moving, so the app can't take it for a press-and-hold; the drag follows the hand's movement (not the pinch
 *   point itself, so closing the pinch doesn't jump); opening the pinch lifts the finger. A still pinch does nothing.
 * - OPEN hand held for [signMs] = Back, THUMB (thumbs-up) held for [signMs] = Home. Once each; change sign to repeat.
 *   A fist does nothing: it is what a resting hand does (it fired Home by accident in v0.2).
 * - For [quietMs] after any tap, Back, Home or drag, no tap, Back, Home or new pinch fires (the hand relaxing after
 *   a sign: in v0.3 a victory sign closing into a pinch made extra taps).
 * - A pinch must stay closed [pinchHoldMs] before the finger goes down, and not within [pinchGapMs] after the last
 *   drag ended (a pinch flickering open and shut at the end of a scroll made stray taps).
 * - Drags stay off the screen edges (top edge = notification shade, sides and bottom = phone gestures).
 * - After Back or Home, neither fires again until you point or make the victory sign (a relaxed open hand fired
 *   Back over and over in v0.3).
 * - Anything else: the dot stays put. No hand for [hideMs]: the dot hides.
 */
class Pointer(
    private val holdMs: Long = 200, private val rearmMs: Long = 200, private val hideMs: Long = 600,
    private val lookBackMs: Long = 150, private val signMs: Long = 500, private val deadZone: Float = 0.004f,
    private val dragLostMs: Long = 250, private val quietMs: Long = 1500,
    private val pinchHoldMs: Long = 150, private val pinchGapMs: Long = 400,
) {
    companion object {
        /** Pinch closes below PINCH_ON (and the index reaches out past REACH), opens above PINCH_OFF. */
        const val PINCH_ON = 0.25f
        const val PINCH_OFF = 0.40f
        const val REACH = 1.05f
        /** Drags are kept inside these screen shares, away from the edges. */
        const val EDGE_X = 0.02f
        const val EDGE_Y = 0.04f
        /** How far (share of the screen) the pinched hand moves before the finger goes down. */
        const val START_MOVE = 0.01f
    }
    enum class Look { HIDDEN, POINTING, WAITING, ARMED, TAPPED, DRAGGING }
    enum class Touch { DOWN, MOVE, UP }
    data class Drag(val touch: Touch, val at: P)
    data class Out(val x: Float, val y: Float, val look: Look, val tap: P?, val action: String? = null, val drag: Drag? = null)

    private var x = 0.5f; private var y = 0.5f
    private var hasDot = false
    private val fx = OneEuro(); private val fy = OneEuro()
    private val recent = ArrayDeque<Triple<Long, Float, Float>>()
    private var peaceSince = -1L
    private var notPeaceSince = -1L
    private var armed = true
    private var lastHand = -1L
    private var sign: String? = null
    private var signSince = -1L
    private var signDone = false
    private var dragging = false
    private var quietUntil = -1L
    private var dragAnchor = P(0f, 0f)
    private var dragStart = P(0f, 0f)
    private var pinchSince = -1L
    private var pinchGapUntil = -1L
    private var actionLock = false
    private var touched = false

    /** gesture = null when no hand is seen. tip = index fingertip, pinch.point in screen units (0..1). */
    fun frame(rawGesture: String?, tip: P?, now: Long, pinch: Pinch? = null): Out {
        val closed = rawGesture != null && pinch != null &&
            (if (dragging) pinch.ratio < PINCH_OFF else pinch.ratio < PINCH_ON && pinch.reach > REACH)
        if (!closed) pinchSince = -1 else if (pinchSince < 0) pinchSince = now
        val pinched = closed && (dragging ||
            (now - pinchSince >= pinchHoldMs && now >= quietUntil && now >= pinchGapUntil))
        val gesture = if (pinched) "PINCH" else rawGesture

        if (pinched && pinch != null) {
            sign = gesture; lastHand = now
            peaceSince = -1
            if (!dragging) {
                dragging = true
                // Start where the dot was just before the fingers closed (closing nudges the tip).
                val before = recent.lastOrNull { it.first <= pinchSince - lookBackMs } ?: recent.firstOrNull()
                if (before != null) { x = before.second; y = before.third }
                if (!hasDot) { x = pinch.point.x; y = pinch.point.y; hasDot = true }
                x = x.coerceIn(EDGE_X, 1 - EDGE_X); y = y.coerceIn(EDGE_Y, 1 - EDGE_Y)
                dragAnchor = P(x, y); dragStart = pinch.point
                fx.reset(); fy.reset(); fx.filter(x, now); fy.filter(y, now)
                touched = false
                return Out(x, y, Look.DRAGGING, null)
            }
            val tx = (dragAnchor.x + pinch.point.x - dragStart.x).coerceIn(EDGE_X, 1 - EDGE_X)
            val ty = (dragAnchor.y + pinch.point.y - dragStart.y).coerceIn(EDGE_Y, 1 - EDGE_Y)
            val sx = fx.filter(tx, now); val sy = fy.filter(ty, now)
            if (!touched) {
                if (hypot(tx - dragAnchor.x, ty - dragAnchor.y) < START_MOVE) return Out(x, y, Look.DRAGGING, null)
                touched = true
                return Out(x, y, Look.DRAGGING, null, null, Drag(Touch.DOWN, dragAnchor))
            }
            x = sx; y = sy
            return Out(x, y, Look.DRAGGING, null, null, Drag(Touch.MOVE, P(x, y)))
        }
        if (dragging && (rawGesture != null || now - lastHand > dragLostMs)) {
            dragging = false
            recent.clear(); recent.addLast(Triple(now, x, y))
            pinchGapUntil = now + pinchGapMs
            if (!touched) return Out(x, y, Look.WAITING, null) // a still pinch: nothing touched
            quietUntil = now + quietMs
            return Out(x, y, Look.WAITING, null, null, Drag(Touch.UP, P(x, y)))
        }
        if (dragging) return Out(x, y, Look.DRAGGING, null) // hand lost a moment: keep the finger down

        // Back / Home: the same sign held for signMs fires once.
        var action: String? = null
        if (gesture == "POINT" || gesture == "PEACE") actionLock = false
        if (gesture != sign) { sign = gesture; signSince = now; signDone = false }
        else if (!signDone && !actionLock && now - max(signSince, quietUntil) >= signMs && (gesture == "OPEN" || gesture == "THUMB")) {
            signDone = true; actionLock = true
            action = if (gesture == "OPEN") "BACK" else "HOME"
            quietUntil = now + quietMs
        }

        if (gesture == null || tip == null) {
            peaceSince = -1
            if (notPeaceSince < 0) notPeaceSince = now
            if (now - notPeaceSince >= rearmMs) armed = true
            if (lastHand >= 0 && now - lastHand > hideMs) { fx.reset(); fy.reset() }
            val look = if (!hasDot || lastHand < 0 || now - lastHand > hideMs) Look.HIDDEN else Look.WAITING
            return Out(x, y, look, null)
        }
        lastHand = now
        if (gesture == "PEACE") {
            notPeaceSince = -1
            if (peaceSince < 0) {
                peaceSince = now
                // Where the dot was just before the second finger started rising.
                val before = recent.lastOrNull { it.first <= now - lookBackMs } ?: recent.firstOrNull()
                if (before != null) { x = before.second; y = before.third }
            }
            if (armed && hasDot && now - max(peaceSince, quietUntil) >= holdMs) {
                armed = false
                quietUntil = now + quietMs
                return Out(x, y, Look.TAPPED, P(x, y))
            }
            return Out(x, y, if (armed) Look.ARMED else Look.WAITING, null)
        }
        peaceSince = -1
        if (notPeaceSince < 0) notPeaceSince = now
        if (now - notPeaceSince >= rearmMs) armed = true
        if (gesture == "POINT") {
            val sx = fx.filter(tip.x, now); val sy = fy.filter(tip.y, now)
            if (!hasDot) { x = sx; y = sy; hasDot = true }
            else if (hypot(sx - x, sy - y) >= deadZone) { x = sx; y = sy }
            recent.addLast(Triple(now, x, y))
            while (recent.size > 2 && now - recent.first().first > 1000) recent.removeFirst()
            return Out(x, y, Look.POINTING, null)
        }
        return Out(x, y, if (hasDot) Look.WAITING else Look.HIDDEN, null, action)
    }
}
