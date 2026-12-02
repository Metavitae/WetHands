package com.metavitae.wethands

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * FACE SIGN (founder, Nov 23: "no switch, use them as we need them"): WINK = a tap where the finger points. TILT the head
 * = scroll was tried in 0.81 / 0.82 and REMOVED (founder, Nov 23: "Head tilting is out of the app": 4 tilts in 2.5 min,
 * and tilting set off ~10 unwanted winks). Rules copied read-only from Eyes Lab build 15 (finger 7/8 boxes clicked by wink, tilt 6/6, no false clicks,
 * no eye model). The face is only read while the hand in charge is up (see HandService), so blinks and head movements
 * while watching or reading do nothing, and the face reader costs nothing while no hand is up.
 */
class Face(ctx: Context) {
    /** One face reading: lid openness per eye (lid gap / eye width), the face model's own blink scores, head roll in degrees. */
    data class Reading(val openL: Float, val openR: Float, val bL: Float, val bR: Float, val roll: Float)

    var engine = "GPU"; private set
    private val lmk: FaceLandmarker
    private var lastTs = 0L

    init {
        fun opts(d: Delegate) = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").setDelegate(d).build())
            .setRunningMode(RunningMode.VIDEO).setNumFaces(1).setOutputFaceBlendshapes(true).build()
        lmk = try { FaceLandmarker.createFromOptions(ctx, opts(Delegate.GPU)) }
              catch (e: Exception) { engine = "CPU"; FaceLandmarker.createFromOptions(ctx, opts(Delegate.CPU)) }
    }

    /** An upright picture in (the same one the hand reader gets), null when no face is found. */
    fun read(img: Bitmap, ts: Long): Reading? {
        val t = maxOf(lastTs + 1, ts); lastTs = t
        val res = lmk.detectForVideo(BitmapImageBuilder(img).build(), t)
        val lm = res.faceLandmarks().firstOrNull() ?: return null
        val W = img.width.toFloat(); val H = img.height.toFloat()
        fun x(i: Int) = lm[i].x() * W
        fun y(i: Int) = lm[i].y() * H
        fun lid(u: Int, d: Int, a: Int, b: Int) = hypot(x(u) - x(d), y(u) - y(d)) / maxOf(1e-3f, hypot(x(a) - x(b), y(a) - y(b)))
        val bs = HashMap<String, Float>()
        res.faceBlendshapes().ifPresent { l -> l.firstOrNull()?.forEach { c -> bs[c.categoryName()] = c.score() } }
        // 33 / 263 = the outer corners of the person's right / left eye; level eyes = 0 degrees
        val roll = Math.toDegrees(atan2((y(263) - y(33)).toDouble(), (x(263) - x(33)).toDouble())).toFloat()
        return Reading(lid(386, 374, 362, 263), lid(159, 145, 33, 133), bs["eyeBlinkLeft"] ?: 0f, bs["eyeBlinkRight"] ?: 0f, roll)
    }

    fun close() = runCatching { lmk.close() }
}

/**
 * The wink rules, with no Android in them (so they can be unit-tested). Feed one face reading per picture.
 * Eyes Lab had a "head straight" and a "follow the dot" step to learn the open eyes and the straight head; Handloft has
 * neither, so both are learned on the go: the open eyes from moments when both look open, the straight head slowly
 * from small rolls only (a real tilt never moves it).
 */
class FaceSigns(private val log: (kind: String, text: String) -> Unit) {
    sealed class Ev { data class Wink(val at: P) : Ev() }

    /**
     * Dec 1 (POCO 0.85: 14 winks in 3 minutes the founder never made, 13 "left", most taps low on the screen): looking DOWN
     * at the phone lowers both lids, the left more, and that read as a left wink. His real winks (Nov 23) and these false
     * ones overlap in lid sizes, so no fixed rule can tell them apart. Founder's choice: TEACH IT ONCE. The teach step
     * measures his open eyes while he points at the top and at the bottom of the screen, and each eye's wink (and how
     * open the other eye stays meanwhile). Raw lid openness values (lid gap / eye width). No teaching = no winks.
     */
    data class Calib(val topL: Float, val topR: Float, val botL: Float, val botR: Float,
                     /** eye A shut in its wink, and eye B meanwhile; then the other way round */
                     val winkLL: Float, val winkLR: Float, val winkRR: Float, val winkRL: Float) {
        fun save() = listOf(topL, topR, botL, botR, winkLL, winkLR, winkRR, winkRL).joinToString(",")
        /** the open eye at this height on the screen (0 top .. 1 bottom): the eyes look down more toward the bottom */
        fun openL(y: Float) = topL + (botL - topL) * ((y - 0.2f) / 0.6f).coerceIn(0f, 1f)
        fun openR(y: Float) = topR + (botR - topR) * ((y - 0.2f) / 0.6f).coerceIn(0f, 1f)
        companion object {
            fun load(s: String?): Calib? = s?.split(",")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 8 && it.all { v -> v > 0f } }
                ?.let { Calib(it[0], it[1], it[2], it[3], it[4], it[5], it[6], it[7]) }
        }
    }
    /** null = not taught: no winks at all */
    @Volatile var calib: Calib? = null

    companion object {
        const val SHUT = 0.55f; const val OPEN = 0.65f
        const val WINK_MS = 150L; const val SQUINT_MS = 300L; const val LATE_MS = 120L; const val LONGEST_MS = 1500L
        /** No wink while the head leans more than this from straight, or for TILT_GUARD_MS after (a tilted head makes one eye look smaller). */
        const val LEAN_DEG = 7f; const val TILT_GUARD_MS = 1000L
        const val WINK_GAP_MS = 700L
        /** The aim of a wink = where the star was this long before the eye started closing (Eyes Lab build 15). */
        const val AIM_BEFORE_MS = 100L
    }

    /** the slow light/distance correction per eye (1 = as taught) */
    private var gL = 1f; private var gR = 1f; private var learned = 0
    /** the straight head (roll, degrees): learned slowly from small rolls only and kept within 10° of level, so a LEAN is
     *  always seen as a lean (0.82 let a held lean become "straight", and leaning heads then winked by mistake: POCO, Nov 23) */
    private var roll0 = 0f
    private var tiltAt = 0L
    private var winkOn = false; private var winkFired = false; private var winkT0 = 0L; private var squint = false
    private var winkAim: P? = null; private var winkEye = ""; private var minL = 9f; private var minR = 9f
    private var lastWink = 0L
    private var blockLogged = false
    var readings = 0; private set

    fun reset() { winkOn = false; tiltAt = 0L }

    /**
     * [pointing] = the hand in charge is pointing now (winks need it, at the start and when they fire), [handUp] = a hand
     * is up (kept for the caller; the wink only needs pointing). [starAt] gives where the star was at a moment, for the wink's aim.
     */
    fun frame(r: Face.Reading, now: Long, pointing: Boolean, handUp: Boolean, starAt: (Long) -> P?, starY: Float = 0.5f): Ev? {
        readings++
        val c = calib ?: return null
        // where the star is (0 top .. 1 bottom): the open eyes expected there, from the teach step
        val y = starY.coerceIn(0f, 1f)
        val eL = c.openL(y); val eR = c.openR(y)
        // light and distance change the lid sizes a little over a session: a slow correction, learned while both look open
        if (r.bL < 0.35f && r.bR < 0.35f) {
            val qL = r.openL / eL; val qR = r.openR / eR
            if (qL in 0.6f..1.6f && qR in 0.6f..1.6f && abs(qL - qR) < 0.25f) {
                val k = if (learned < 8) 0.3f else 0.04f
                gL += (qL - gL) * k; gR += (qR - gR) * k; learned++
            }
        }
        val rl = r.openL / (eL * gL); val rr = r.openR / (eR * gR)
        // each eye's own wink, from the teach step (as a share of its open size in the middle of the screen)
        val midL = c.openL(0.5f); val midR = c.openR(0.5f)
        val wL = c.winkLL / midL; val wR = c.winkRR / midR
        val otherWhileL = c.winkLR / midR; val otherWhileR = c.winkRL / midL
        val shutL = rl < minOf(0.6f, (wL + 1f) / 2f); val shutR = rr < minOf(0.6f, (wR + 1f) / 2f)
        // the other eye stays about as open as it did in the teach step's wink (some people squint it a little)
        val openForL = rr > maxOf(0.55f, minOf(0.85f, otherWhileL * 0.85f)); val openForR = rl > maxOf(0.55f, minOf(0.85f, otherWhileR * 0.85f))
        var st = when {
            shutL && openForL -> "wink"
            shutR && openForR -> "wink"
            shutL && shutR -> "shut"
            else -> "open"
        }
        val d = r.roll - roll0
        if (abs(d) < 5f) roll0 = (roll0 + d * 0.03f).coerceIn(-10f, 10f)
        if (abs(d) > LEAN_DEG) tiltAt = now
        val leaning = tiltAt > 0 && now - tiltAt < TILT_GUARD_MS
        var out: Ev? = null

        // ---- WINK ----
        if ((st == "wink" || st == "squint") && leaning && !winkOn) {
            if (!blockLogged) { blockLogged = true; log("wink refused", "head leaning %.0f°".format(Locale.US, d)) }
            st = "open"
        }
        if (!leaning) blockLogged = false
        fun fire(late: Boolean) {
            winkFired = true
            val aim = winkAim ?: return
            if (!pointing) { log("wink refused", "hand stopped pointing"); return }
            if (now - lastWink < WINK_GAP_MS) return
            lastWink = now
            log("wink", "%s eye, %d ms%s, lids L %.2f R %.2f of taught open, star at %.2f height".format(Locale.US, winkEye, now - winkT0, if (late) ", seen late" else "",
                minL, minR, y))
            out = Ev.Wink(aim)
        }
        if (st == "wink" || st == "squint") {
            if (!winkOn) {
                winkOn = true; winkFired = false; winkT0 = now; squint = st == "squint"; minL = rl; minR = rr
                winkEye = if (rl < rr) "left" else "right"
                winkAim = if (pointing) starAt(now - AIM_BEFORE_MS) else null
            } else if (st == "squint") squint = true
            minL = minOf(minL, rl); minR = minOf(minR, rr)
            if (!winkFired && winkAim != null && now - winkT0 >= (if (squint) SQUINT_MS else WINK_MS)) fire(false)
        } else if (winkOn) {
            winkOn = false
            val dur = now - winkT0
            // at a few pictures a second the eye is often open again by the next one: a wink that lasted long enough still counts
            if (!winkFired && winkAim != null && dur >= (if (squint) SQUINT_MS else LATE_MS) && dur <= LONGEST_MS) fire(true)
            else if (!winkFired && winkAim != null) log("wink dropped", "$dur ms, lids L %.2f R %.2f".format(Locale.US, minL, minR))
        }

        return out
    }
}


/**
 * The teach step's rules (Dec 1, founder: "teach it once"), with no Android in them. Feed every face reading with the star's
 * height (0 top .. 1 bottom). Steps: eyes open pointing at the TOP, eyes open pointing at the BOTTOM, then one eye winks
 * 3 times, then the other eye 3 times. Either eye may go first (the camera's left and the person's left can differ).
 */
class WinkTeach {
    enum class Step { TOP, BOTTOM, EYE_A, EYE_B, DONE }
    companion object {
        const val NEED_OPEN = 12; const val NEED_WINKS = 3
        /** Dec 1 (founder: "I'm barely adjusting my pointer when it goes onto the next point"): a picture counts only once the
         *  star is ON the circle and has stayed there SETTLE_MS; after each step a short pause before the circle moves */
        const val SETTLE_MS = 500L; const val PAUSE_MS = 900L
        const val TOP_Y = 0.12f; const val BOTTOM_Y = 0.88f
    }
    /** the star is on the circle now (the page lights it) */
    var onTarget = false; private set
    private var onSince = 0L
    /** a step just finished: nothing counts until then ("Good") */
    var pauseUntil = 0L; private set
    var step = Step.TOP; private set
    private val top = ArrayList<Face.Reading>(); private val bot = ArrayList<Face.Reading>()
    private val dipsA = ArrayList<FloatArray>(); private val dipsB = ArrayList<FloatArray>()   // eye (0 L, 1 R), shut eye's size, other eye's size
    private var eyeA = -1
    private var inDip = false; private var dipEye = -1; private var dipMin = 9f; private var dipOther = 0f
    var result: FaceSigns.Calib? = null; private set
    /** how far the current step is: open pictures (of NEED_OPEN) or winks (of NEED_WINKS) */
    val count get() = when (step) { Step.TOP -> top.size; Step.BOTTOM -> bot.size; Step.EYE_A -> dipsA.size; Step.EYE_B -> dipsB.size; Step.DONE -> NEED_WINKS }

    private fun med(v: List<Float>) = v.sorted()[v.size / 2]
    private fun openL() = (med(top.map { it.openL }) + med(bot.map { it.openL })) / 2f
    private fun openR() = (med(top.map { it.openR }) + med(bot.map { it.openR })) / 2f

    /** true when the step's count went up (or the step changed) */
    fun feed(r: Face.Reading, y: Float, x: Float = 0.5f, now: Long = 0L): Boolean {
        val calm = r.bL < 0.35f && r.bR < 0.35f
        if (now < pauseUntil) return false
        if (step == Step.TOP || step == Step.BOTTOM) {
            val ty = if (step == Step.TOP) TOP_Y else BOTTOM_Y
            val on = kotlin.math.abs(x - 0.5f) < 0.16f && kotlin.math.abs(y - ty) < 0.08f
            if (on && !onTarget) onSince = now
            onTarget = on
            if (!on || now - onSince < SETTLE_MS) return false
        } else onTarget = false
        when (step) {
            Step.TOP -> if (calm) { top += r; if (top.size >= NEED_OPEN) { step = Step.BOTTOM; onTarget = false; pauseUntil = now + PAUSE_MS }; return true }
            Step.BOTTOM -> if (calm) { bot += r; if (bot.size >= NEED_OPEN) { step = Step.EYE_A; onTarget = false; pauseUntil = now + PAUSE_MS }; return true }
            Step.EYE_A, Step.EYE_B -> {
                val oL = openL(); val oR = openR(); val rl = r.openL / oL; val rr = r.openR / oR
                val shut = when { rl < 0.6f && rr > rl + 0.25f -> 0; rr < 0.6f && rl > rr + 0.25f -> 1; else -> -1 }
                val wanted = if (step == Step.EYE_A) (eyeA < 0 || shut == eyeA) else shut != eyeA
                if (shut >= 0 && wanted) {
                    if (!inDip) { inDip = true; dipEye = shut; dipMin = 9f }
                    val sz = if (shut == 0) r.openL else r.openR; val other = if (shut == 0) r.openR else r.openL
                    if (sz < dipMin) { dipMin = sz; dipOther = other }
                } else if (inDip && rl > 0.75f && rr > 0.75f) {
                    // both eyes open again: one wink
                    inDip = false
                    if (step == Step.EYE_A) { dipsA += floatArrayOf(dipEye.toFloat(), dipMin, dipOther); eyeA = dipEye; if (dipsA.size >= NEED_WINKS) { step = Step.EYE_B; pauseUntil = now + PAUSE_MS } }
                    else { dipsB += floatArrayOf(dipEye.toFloat(), dipMin, dipOther); if (dipsB.size >= NEED_WINKS) finish() }
                    return true
                }
            }
            Step.DONE -> {}
        }
        return false
    }
    private fun finish() {
        val l = if (eyeA == 0) dipsA else dipsB; val rr = if (eyeA == 0) dipsB else dipsA
        result = FaceSigns.Calib(med(top.map { it.openL }), med(top.map { it.openR }), med(bot.map { it.openL }), med(bot.map { it.openR }),
            med(l.map { it[1] }), med(l.map { it[2] }), med(rr.map { it[1] }), med(rr.map { it[2] }))
        step = Step.DONE
    }
}
