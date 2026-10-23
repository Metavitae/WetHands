package com.metavitae.wethands

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One hand point, 0..1 across the camera picture (z = rough depth). */
data class P(val x: Float, val y: Float, val z: Float = 0f)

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
            n == 0 -> "FIST"
            else -> "OTHER"
        }
    }

    /**
     * Camera point -> screen point (0..1). The middle of the picture covers the whole screen
     * (so the dot reaches the edges without the hand leaving the picture), and left/right is
     * mirrored so the dot moves the way the hand moves when the front camera faces the person.
     */
    fun toScreen(p: P, margin: Float = 0.2f): P {
        val x = (p.x - margin) / (1 - 2 * margin); val y = (p.y - margin) / (1 - 2 * margin)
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
 * - OPEN hand held for [signMs] = Back, FIST held for [signMs] = Home. Once each; change sign to repeat.
 * - Anything else: the dot stays put. No hand for [hideMs]: the dot hides.
 */
class Pointer(
    private val holdMs: Long = 200, private val rearmMs: Long = 200, private val hideMs: Long = 600,
    private val lookBackMs: Long = 150, private val signMs: Long = 500, private val deadZone: Float = 0.004f,
) {
    enum class Look { HIDDEN, POINTING, WAITING, ARMED, TAPPED }
    data class Out(val x: Float, val y: Float, val look: Look, val tap: P?, val action: String? = null)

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

    /** gesture = null when no hand is seen. tip = index fingertip in screen units (0..1). */
    fun frame(gesture: String?, tip: P?, now: Long): Out {
        // Back / Home: the same sign held for signMs fires once.
        var action: String? = null
        if (gesture != sign) { sign = gesture; signSince = now; signDone = false }
        else if (!signDone && now - signSince >= signMs && (gesture == "OPEN" || gesture == "FIST")) {
            signDone = true
            action = if (gesture == "OPEN") "BACK" else "HOME"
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
            if (armed && hasDot && now - peaceSince >= holdMs) {
                armed = false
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
