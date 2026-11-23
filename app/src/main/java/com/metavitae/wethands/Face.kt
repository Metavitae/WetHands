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
 * FACE SIGNS (founder, Nov 23: "no switch, use them as we need them"): WINK = a tap where the finger points, TILT the head
 * = scroll. Rules copied read-only from Eyes Lab build 15 (finger 7/8 boxes clicked by wink, tilt 6/6, no false clicks,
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
 * The wink and tilt rules, with no Android in them (so they can be unit-tested). Feed one face reading per picture.
 * Eyes Lab had a "head straight" and a "follow the dot" step to learn the open eyes and the straight head; Handloft has
 * neither, so both are learned on the go: the open eyes from moments when both look open, the straight head slowly
 * from small rolls only (a real tilt never moves it).
 */
class FaceSigns(private val log: (kind: String, text: String) -> Unit) {
    sealed class Ev { data class Wink(val at: P) : Ev(); data class Tilt(val dir: String) : Ev() }   // dir = "LEFT" / "RIGHT", the person's own

    companion object {
        const val SHUT = 0.55f; const val OPEN = 0.65f
        const val WINK_MS = 150L; const val SQUINT_MS = 300L; const val LATE_MS = 120L; const val LONGEST_MS = 1500L
        /** No wink while the head leans more than this from straight, or for TILT_GUARD_MS after (a tilted head makes one eye look smaller). */
        const val LEAN_DEG = 7f; const val TILT_GUARD_MS = 1000L
        /** TILT AND COME BACK (founder, Nov 23: "it gets triggered just by me tilting my head"; 8T 13:16-13:20 ~20 tilts at
         *  13-16°). A scroll = out past FLICK_DEG from where the head was resting, fast (within FAST_MS of leaving it), and
         *  back within BACK_DEG of it inside BACK_MS. Leaning and staying leaned does nothing; after ADOPT_MS a held lean
         *  becomes the new resting head. */
        const val NEAR_DEG = 4f; const val FLICK_DEG = 15f; const val BACK_DEG = 6f
        const val FAST_MS = 500L; const val BACK_MS = 1000L; const val ADOPT_MS = 1500L
        const val FLICK_GAP_MS = 600L; const val AFTER_WINK_MS = 700L
        const val WINK_GAP_MS = 700L
        /** The aim of a wink = where the star was this long before the eye started closing (Eyes Lab build 15). */
        const val AIM_BEFORE_MS = 100L
    }

    private var baseL = 0f; private var baseR = 0f
    /** where the head has been resting (roll, degrees); NaN until the first face */
    private var rest = Float.NaN
    private var nearAt = 0L                // last moment the head was near its resting roll
    private var outDir = 0; private var outAt = 0L; private var peak = 0f
    private var lastFlick = 0L; private var eyeAt = 0L; private var slowLogged = false
    private var tiltAt = 0L
    private var winkOn = false; private var winkFired = false; private var winkT0 = 0L; private var squint = false
    private var winkAim: P? = null; private var winkEye = ""; private var minL = 9f; private var minR = 9f
    private var lastWink = 0L
    private var blockLogged = false
    var readings = 0; private set

    fun reset() { winkOn = false; outDir = 0; tiltAt = 0L; rest = Float.NaN }

    /**
     * [pointing] = the hand in charge is pointing now (winks need it, at the start and when they fire), [handUp] = a hand
     * is up (tilts need it). [starAt] gives where the star was at a moment, for the wink's aim.
     */
    fun frame(r: Face.Reading, now: Long, pointing: Boolean, handUp: Boolean, starAt: (Long) -> P?): Ev? {
        readings++
        // the open eyes, learned while both look open (the model's blink scores low, the two lids alike)
        if (r.bL < 0.35f && r.bR < 0.35f) {
            if (baseL == 0f) { baseL = r.openL; baseR = r.openR }
            else if (abs(r.openL / baseL - r.openR / baseR) < 0.2f) { baseL += (r.openL - baseL) * 0.05f; baseR += (r.openR - baseR) * 0.05f }
        }
        if (baseL == 0f) return null
        val rl = r.openL / baseL; val rr = r.openR / baseR
        val shutL = rl < SHUT || (r.bL > 0.6f && rl < 0.75f); val shutR = rr < SHUT || (r.bR > 0.6f && rr < 0.75f)
        val openL = rl > OPEN && !shutL; val openR = rr > OPEN && !shutR
        val lo = minOf(rl, rr); val hi = maxOf(rl, rr)
        var st = when {
            (shutL && openR) || (shutR && openL) -> "wink"
            lo <= 0.35f && hi - lo >= 0.2f && hi >= 0.4f -> "squint"   // a wink where the other eye squints too (Eyes Lab build 10)
            shutL && shutR -> "shut"
            else -> "open"
        }
        // the resting head follows small moves; a lean held past ADOPT_MS becomes the new resting head
        if (rest.isNaN()) { rest = r.roll; nearAt = now }
        var d = r.roll - rest
        if (abs(d) < NEAR_DEG) { rest += d * 0.2f; nearAt = now; d = r.roll - rest }
        else if (now - nearAt > ADOPT_MS) { rest = r.roll; nearAt = now; d = 0f; outDir = 0 }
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
            log("wink", "%s eye, %d ms%s%s, lids L %.2f R %.2f".format(Locale.US, winkEye, now - winkT0, if (late) ", seen late" else "",
                if (squint) ", other eye squinting" else "", minL, minR))
            out = Ev.Wink(aim)
        }
        if (st == "wink" || st == "squint") eyeAt = now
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

        // ---- TILT AND COME BACK ---- (Eyes Lab: roll up = the person's LEFT, in the upright camera picture)
        if (outDir == 0 && abs(d) >= FLICK_DEG) {
            if (now - nearAt <= FAST_MS) { outDir = if (d > 0) 1 else -1; outAt = now; peak = abs(d); slowLogged = false }
            else if (!slowLogged) { slowLogged = true; log("tilt ignored", "slow lean %.0f° (took %d ms)".format(Locale.US, d, now - nearAt)) }
        } else if (outDir != 0) {
            peak = maxOf(peak, abs(d))
            if (abs(d) <= BACK_DEG) {
                val took = now - outAt; outDir.also { outDir = 0 }.let { od ->
                val dir = if (od > 0) "LEFT" else "RIGHT"
                when {
                    took > BACK_MS -> log("tilt ignored", "${dir.lowercase()}, came back after %.1f s".format(Locale.US, took / 1000f))
                    !handUp -> log("tilt ignored", "${dir.lowercase()}, no hand up")
                    winkOn || now - eyeAt < AFTER_WINK_MS -> log("tilt ignored", "${dir.lowercase()}, right after a wink")
                    now - lastFlick < FLICK_GAP_MS || out != null -> {}
                    else -> { lastFlick = now
                        log("tilt", "${dir.lowercase()}, out %.0f° and back in %.1f s".format(Locale.US, peak, took / 1000f))
                        out = Ev.Tilt(dir) }
                } }
            } else if (now - outAt > BACK_MS) {
                log("tilt ignored", "held %.0f°, not a tilt-and-back".format(Locale.US, d)); outDir = 0; slowLogged = true; nearAt = minOf(nearAt, now - ADOPT_MS + 300)
            }
        }
        return out
    }
}
