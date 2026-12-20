package com.metavitae.wethands

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** One hand point, 0..1 across the camera picture (z = rough depth). */
data class P(val x: Float, val y: Float, val z: Float = 0f)

/**
 * Thumb tip to index tip, as a share of the hand (wrist to middle knuckle); how far the index tip reaches; the pinch point
 * (0..1 picture); ok = the OK sign (middle, ring and little finger up), the clear way to pinch.
 */
data class Pinch(val ratio: Float, val reach: Float, val point: P, val ok: Boolean = false)

/** Point vs victory sign. Same finger test as Finger Paint Lab (copied, theirs unchanged). */
object Gestures {
    /**
     * A real victory sign has the two fingers apart in a clear V; fingers holding a cigarette lie together (founder, Oct 24:
     * it tapped). Angle between the index and middle fingers, in degrees, below which PEACE is not a victory sign.
     * A first guess: each tap and each refused V writes its angle to taps.csv, to be set from real hands.
     */
    const val V_MIN = 14f

    /** Angle (degrees) between index (knuckle to tip) and middle finger, on the picture; [aspect] = picture width / height. */
    fun spread(lm: List<P>, aspect: Float = 1f): Float {
        val ax = (lm[8].x - lm[5].x) * aspect; val ay = lm[8].y - lm[5].y
        val bx = (lm[12].x - lm[9].x) * aspect; val by = lm[12].y - lm[9].y
        val c = (ax * bx + ay * by) / max(1e-6f, hypot(ax, ay) * hypot(bx, by))
        return Math.toDegrees(kotlin.math.acos(c.coerceIn(-1f, 1f).toDouble())).toFloat()
    }

    /**
     * The Vulcan salute: an open hand with a wide gap between the middle and ring fingers and the pairs on each side
     * kept together. Angles (degrees) between neighbouring fingers on the picture: index-middle, middle-ring, ring-little.
     */
    fun gaps(lm: List<P>, aspect: Float = 1f): Triple<Float, Float, Float> {
        fun ang(a: Int, b: Int, c: Int, e: Int): Float {
            val ax = (lm[b].x - lm[a].x) * aspect; val ay = lm[b].y - lm[a].y
            val bx = (lm[e].x - lm[c].x) * aspect; val by = lm[e].y - lm[c].y
            val cs = (ax * bx + ay * by) / max(1e-6f, hypot(ax, ay) * hypot(bx, by))
            return Math.toDegrees(kotlin.math.acos(cs.coerceIn(-1f, 1f).toDouble())).toFloat()
        }
        return Triple(ang(5, 8, 9, 12), ang(9, 12, 13, 16), ang(13, 16, 17, 20))
    }
    const val VULCAN_GAP = 16f
    fun vulcan(g: Triple<Float, Float, Float>): Boolean = g.second >= VULCAN_GAP && g.second >= 2f * max(g.first, g.third)

    /** Tip-to-wrist vs knuckle-to-wrist above this = finger straight. */
    const val EXTEND_RATIO = 1.35f
    private val FINGERS = listOf(5 to 8, 9 to 12, 13 to 16, 17 to 20) // index, middle, ring, pinky

    private fun d(a: P, b: P): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** [aspect] = picture width / height, so the thumb's angle is measured in true proportion. */
    /** [mic] = false reads the MIC pose as a plain fist (kept for the checks). */
    fun classify(lm: List<P>, aspect: Float = 1f, mic: Boolean = true): String {
        val e = FINGERS.map { (knuckle, tip) -> d(lm[0], lm[tip]) / max(1e-6f, d(lm[0], lm[knuckle])) > EXTEND_RATIO }
        val n = e.count { it }
        return when {
            e[0] && !e[1] && !e[2] && !e[3] && lShape(lm, aspect) -> "L"   // big/small screen (founder, Oct 26): the star still follows it
            e[0] && !e[1] && !e[2] && !e[3] -> "POINT"
            e[0] && !e[1] && !e[2] && e[3] -> "HORNS"          // personal sign (index and little finger up)
            !e[0] && e[1] && !e[2] && !e[3] -> "BIRD"          // personal sign (middle finger up)
            !e[0] && !e[1] && !e[2] && e[3] && thumbOut(lm) -> "LOOSE"   // hang loose = CALL, for everyone (founder, Oct 26)
            !e[0] && !e[1] && !e[2] && e[3] -> "PINKY"         // volume (founder, Oct 25): only the little finger up
            e[0] && e[1] && !e[2] && !e[3] && loneMiddle(lm) -> "BIRD"   // index half straight but the middle much taller (Oct 25 log: 1.63/2.41)
            e[0] && e[1] && !e[2] && !e[3] -> "PEACE"
            e[0] && e[1] && e[2] && !e[3] -> "THREE"
            n == 4 -> "OPEN"
            // Hitchhiker (for everyone since v0.40, founder Oct 25: opens the maps app) vs thumbs-up (Home): by the thumb's angle (Chat's rule). Sideways within
            // HITCH_DEG of level = hitchhiker; within THUMB_DEG of straight up = thumbs-up; in between = neither.
            // hang loose with the little finger only half straight (Oct 26 logs: 9 of his misses read as the hitchhiker); checked first
            n == 0 && thumbOut(lm) && halfLittle(lm) -> "LOOSE"
            n == 0 && thumbOut(lm) && thumbNear(lm).first >= HITCH_NEAR && thumbAngle(lm, aspect) <= HITCH_DEG -> "HITCH"
            n == 0 && thumbUp(lm) && thumbAngle(lm, aspect) >= THUMB_DEG -> "THUMB"
            // after the thumbs-up, so Home reads exactly as before; a thumb far out stays THUMB or HITCH
            mic && n == 0 && micShape(lm) -> "MIC"
            n == 0 && thumbOut(lm) && thumbAngle(lm, aspect) > HITCH_DEG -> "OTHER"
            n == 0 -> "FIST"
            loneLittle(lm) && thumbOut(lm) -> "LOOSE"
            loneLittle(lm) -> "PINKY"   // the ring finger half up too (founder, Oct 25: "doesn't recognize the pinky")
            loneMiddle(lm) -> "BIRD"   // index and ring only half bent (founder, Oct 25: the middle finger was missed most times)
            else -> "OTHER"
        }
    }

    /** Each finger's tip-to-wrist over knuckle-to-wrist (straight above 1.35), for the log. */
    /** Back needs a clearly stretched hand (founder, Oct 29: loose fingers curled over his crossed arms fired Back while
     *  resting). Every finger past [EXTEND_RATIO] is only "not curled"; a hand held up for Back has them all longer than this
     *  on average, and none just barely straight. First guess, every refusal is logged ("back loose") to tune it. */
    const val OPEN_AVG = 1.60f
    const val OPEN_MIN = 1.45f
    fun openStrong(lm: List<P>): Boolean {
        val r = FINGERS.map { (k, t) -> d(lm[0], lm[t]) / max(1e-6f, d(lm[0], lm[k])) }
        return r.average() >= OPEN_AVG && r.min() >= OPEN_MIN
    }
    fun fingerReport(lm: List<P>): String =FINGERS.joinToString(" ") { (k, t) -> "%.2f".format(java.util.Locale.US, d(lm[0], lm[t]) / max(1e-6f, d(lm[0], lm[k]))) } +
        "  thumb %.2f".format(java.util.Locale.US, thumbGap(lm))

    /** Thumb tip to the middle knuckle, as a share of the hand (wrist to middle knuckle). Tucked across the fingers ~0.5,
     *  stretched out to the side (hang loose) ~1 or more. */
    fun thumbGap(lm: List<P>): Float = d(lm[4], lm[9]) / max(1e-6f, d(lm[0], lm[9]))
    /** A first guess (Oct 25): every "loose missed" and "pinky missed" line logs thumbGap, to be set from real hands. */
    const val THUMB_OUT = 0.8f
    fun thumbOut(lm: List<P>): Boolean = thumbGap(lm) >= THUMB_OUT

    /** The thumb's direction (its base joint to its tip) above level, in degrees: 0 = sideways, 90 = straight up or down. */
    fun thumbAngle(lm: List<P>, aspect: Float = 1f): Float =
        Math.toDegrees(kotlin.math.atan2(abs(lm[4].y - lm[2].y).toDouble(), (abs(lm[4].x - lm[2].x) * aspect).toDouble())).toFloat()
    /** The angle between the thumb (base joint to tip) and the index (knuckle to tip), on the true-proportion picture. */
    fun thumbIndexAngle(lm: List<P>, aspect: Float = 1f): Float {
        val tx = (lm[4].x - lm[2].x) * aspect; val ty = lm[4].y - lm[2].y
        val ix = (lm[8].x - lm[5].x) * aspect; val iy = lm[8].y - lm[5].y
        val c = (tx * ix + ty * iy) / max(1e-6f, hypot(tx, ty) * hypot(ix, iy))
        return Math.toDegrees(kotlin.math.acos(c.coerceIn(-1f, 1f).toDouble())).toFloat()
    }
    /** The L (Chat, Oct 26): index up, thumb stretched well out (tip 0.8 hand from the middle knuckle) at 55-110° from the index.
     *  A relaxed point with the thumb loosely out sits nearer the index (or less far out) and stays POINT. */
    fun lShape(lm: List<P>, aspect: Float = 1f): Boolean =
        thumbOut(lm) && thumbIndexAngle(lm, aspect) in L_MIN_DEG..L_MAX_DEG
    /** How much the thumb bends at its middle joint, degrees (0 = straight). */
    fun thumbBend(lm: List<P>): Float {
        val ax = lm[3].x - lm[2].x; val ay = lm[3].y - lm[2].y; val bx = lm[4].x - lm[3].x; val by = lm[4].y - lm[3].y
        val c = (ax * bx + ay * by) / max(1e-6f, hypot(ax, ay) * hypot(bx, by))
        return Math.toDegrees(kotlin.math.acos(c.coerceIn(-1f, 1f).toDouble())).toFloat()
    }
    /** Thumb tip above the index knuckle, in hand-lengths (negative = below it, as in a fist with the thumb across). */
    fun thumbLift(lm: List<P>): Float = (lm[5].y - lm[4].y) / max(1e-6f, handSize(lm))
    /** Fist held upright like a microphone handle: the index knuckle well above the little-finger knuckle (in hand-lengths). */
    fun upright(lm: List<P>): Float = (lm[17].y - lm[5].y) / max(1e-6f, handSize(lm))
    /** The thumb tip's distance to the nearest finger joint (middle joints, end joints and tips of the four fingers), in
     *  hand-lengths, and which joint that is. Founder's photos (Oct 26): MIC 0.32 (on the index end joint), thumbs-up 0.96,
     *  hitchhiker 1.29, hang loose 1.38. The old "thumb out" test (tip to the middle knuckle) said 2.05 for the MIC seen from
     *  the finger side, which is why it opened Maps. */
    fun thumbNear(lm: List<P>): Pair<Float, Int> {
        val j = NEAR_JOINTS.minBy { hypot(lm[4].x - lm[it].x, lm[4].y - lm[it].y) }
        return hypot(lm[4].x - lm[j].x, lm[4].y - lm[j].y) / max(1e-6f, handSize(lm)) to j
    }
    private val NEAR_JOINTS = listOf(6, 7, 8, 10, 11, 12, 14, 15, 16, 18, 19, 20)
    /** The MIC (founder's photo + phone log, Oct 26): a closed fist held UPRIGHT like a microphone handle (knuckles stacked
     *  vertically), nothing sticking out: the thumb tip rests on the index or middle finger. Phone log v0.45: his mic tries had
     *  the tip 0.12-0.30 from the index middle joint or middle finger (not the end joint the photo showed) and upright
     *  0.88-1.40; his pause/wake fists were upright -0.14 / -0.19 (knuckles to the camera). So upright tells them apart. */
    fun micShape(lm: List<P>): Boolean {
        val (near, j) = thumbNear(lm)
        return near <= MIC_NEAR && j in MIC_JOINTS && upright(lm) >= (if (handSize(lm) < FAR_SIZE) MIC_UPRIGHT_FAR else MIC_UPRIGHT)
    }
    private val MIC_JOINTS = setOf(6, 7, 8, 10, 11, 12)
    const val MIC_NEAR = 0.5f
    const val MIC_UPRIGHT = 0.5f
    /** Far away his mic measured upright 0.21-0.43 (Oct 30 POCO); pause fists stay below 0 (-0.14/-0.19). */
    const val MIC_UPRIGHT_FAR = 0.2f
    /** Hitchhiker: the thumb must really stick out past the fist (photo: 1.29; the MIC 0.32). */
    const val HITCH_NEAR = 0.7f
    fun thumbNumbers(lm: List<P>, aspect: Float = 1f) = thumbNear(lm).let { (near, j) ->
        "thumb near %.2f (joint %d) bend %.0f° lift %.2f angle %.0f° upright %.2f".format(
            java.util.Locale.US, near, j, thumbBend(lm), thumbLift(lm), thumbAngle(lm, aspect), upright(lm)) }
    const val L_MIN_DEG = 55f   // 70 until v0.47: his real L on the POCO measured 58-70° (log Oct 26), so it almost never counted
    const val L_MAX_DEG = 110f
    const val HITCH_DEG = 35f
    const val THUMB_DEG = 55f

    /** Little finger at least half straight (1.1) and clearly the straightest finger (0.25 more than any other). Photos: hang
     *  loose 1.78 vs others under 0.9; hitchhiker 0.58 (curled). */
    fun halfLittle(lm: List<P>): Boolean {
        val r = FINGERS.map { (k, t) -> d(lm[0], lm[t]) / max(1e-6f, d(lm[0], lm[k])) }
        return r[3] >= 1.1f && r[3] >= maxOf(r[0], r[1], r[2]) + 0.25f
    }

    /** Little finger fairly straight (1.3) and clearly straighter than the others, index and middle curled. */
    fun loneLittle(lm: List<P>): Boolean {
        val r = FINGERS.map { (k, t) -> d(lm[0], lm[t]) / max(1e-6f, d(lm[0], lm[k])) }
        return r[3] >= 1.3f && r[0] < 1.3f && r[1] < 1.3f && r[3] >= r[2] + 0.15f
    }

    /** Middle finger straight and clearly the tallest: its tip at least 1.25 times as far from the wrist as any other finger's. */
    fun loneMiddle(lm: List<P>): Boolean {
        val t = listOf(8, 12, 16, 20).map { d(lm[0], lm[it]) }
        val straight = d(lm[0], lm[12]) / max(1e-6f, d(lm[0], lm[9])) > EXTEND_RATIO
        return straight && t[1] >= 1.2f * maxOf(t[0], t[2], t[3])
    }

    /**
     * Above this hand size (wrist to middle knuckle, share of the picture) the hand is holding or typing
     * on the phone, so it is ignored. A first guess: not measured yet (each record line logs the size).
     */
    const val TOO_CLOSE = 0.45f

    /** Below this size it is not the user's pointing hand. 0.08 until v0.31 (stray Backs fired at 0.04-0.07 in v0.4), but that
     *  was the founder's hand at under 1 m (Oct 25). Since v0.31 a hand must point 0.5 s to take charge, so strays can't act: 0.04 ~ 2 m. */
    const val TOO_SMALL = 0.04f

    fun handSize(lm: List<P>): Float = hypot(lm[9].x - lm[0].x, lm[9].y - lm[0].y)

    /** The arm (founder, Oct 30: a hand lying on the crossed arms fired Back, Maps, YouTube Music and pause). The camera sees
     *  only the hand, but the wrist-to-middle-knuckle line carries on from the forearm: 0° = straight up, 90° = lying
     *  sideways, 180° = hanging down. A raised arm keeps it up in every sign, even the mic, hitchhiker and hang loose. */
    fun armAngle(lm: List<P>, aspect: Float = 1f): Float =
        Math.toDegrees(kotlin.math.atan2(abs(lm[9].x - lm[0].x).toDouble() * aspect, (lm[0].y - lm[9].y).toDouble())).toFloat()
    /** Beyond this the arm is resting: its signs are nothing (pointing and the victory tap are not checked). First guess;
     *  every refusal is logged ("arm down") and every log line ends with the arm angle, to set it from real hands. */
    const val ARM_MAX_DEG = 60f
    /** The pause fist must be UPRIGHT (founder, Dec 20: "upright, not downwards; a relaxed hand or a downward fist shouldn't
     *  be able to pause anything"). His real pauses on the POCO, Dec 8-20: arm 13-35°. A fist tilted past this, lying sideways
     *  or hanging down never pauses or wakes. */
    const val PAUSE_ARM_MAX_DEG = 45f
    val ARM_SIGNS = setOf("OPEN", "THUMB", "HITCH", "LOOSE", "MIC", "HORNS", "BIRD", "VULCAN", "PINKY", "L", "FIST", "THREE")
    /** A small (far) hand, about 1.3 m and more: its thumbs-up and mic are read more loosely (Oct 30 self-tests at 1.5-2.3 m). */
    const val FAR_SIZE = 0.07f

    /**
     * The hand's size as an open palm facing the camera would show it, whatever its tilt (founder's distance measuring,
     * Oct 27: a fist facing the camera points the wrist-to-knuckle line at it and read far too small). The palm's rigid
     * lines are measured in the picture (in lengths of its long side) and each is scaled by its true 3D length ([world], metres)
     * to the wrist-to-middle-knuckle line; the line seen most flat-on gives the largest value, which is the answer.
     * Open palm facing the camera: the same as [handSize], so the distances measured that way still hold.
     */
    fun steadySize(lm: List<P>, world: List<P>, aspect: Float): Float {
        fun w(a: Int, b: Int) = kotlin.math.sqrt((world[a].x - world[b].x).let { it * it } + (world[a].y - world[b].y).let { it * it } + (world[a].z - world[b].z).let { it * it })
        // in lengths of the picture's long side, so turning the phone sideways doesn't change it (measured upright)
        fun img(a: Int, b: Int) = hypot((lm[a].x - lm[b].x) * aspect, lm[a].y - lm[b].y) / max(aspect, 1f)
        val ref = w(0, 9).takeIf { it > 1e-4f } ?: return handSize(lm)
        return PALM_LINES.maxOf { (a, b) -> w(a, b).takeIf { it > 1e-4f }?.let { img(a, b) * ref / it } ?: 0f }
    }
    private val PALM_LINES = listOf(0 to 9, 0 to 5, 0 to 13, 0 to 17, 5 to 17, 5 to 13, 9 to 17)

    /** Thumb stretched upward (tip above its middle joint, above its base, and well above the index knuckle). In a fist it rests across the fingers. */
    fun thumbUp(lm: List<P>): Boolean {
        val hand = handSize(lm)
        // far away the thumb's tip rose only -0.28 to 0.15 hand above the index knuckle though it pointed up (63-85°, Oct 30
        // POCO): there a thumb clearly out of the fist and pointing up is enough
        if (hand < FAR_SIZE) return lm[4].y < lm[3].y && lm[3].y < lm[2].y && thumbOut(lm)
        return lm[4].y < lm[3].y && lm[3].y < lm[2].y && lm[5].y - lm[4].y > 0.5f * hand
    }

    /** Pinch measures. In a fist the thumb also nears the index, but the index tip is curled back (reach < 1). */
    fun pinch(lm: List<P>): Pinch = Pinch(
        d(lm[4], lm[8]) / max(1e-6f, d(lm[0], lm[9])),
        d(lm[0], lm[8]) / max(1e-6f, d(lm[0], lm[5])),
        P((lm[4].x + lm[8].x) / 2, (lm[4].y + lm[8].y) / 2),
        okSign(lm))

    /**
     * The OK sign: middle, ring and little finger straight up. With the other three fingers curled, a pinch looks almost like a
     * fist to the camera and was hard to read (founder, Oct 24); with them up the ring of thumb and index is clear.
     */
    fun okSign(lm: List<P>): Boolean = FINGERS.drop(1).all { (knuckle, tip) -> d(lm[0], lm[tip]) / max(1e-6f, d(lm[0], lm[knuckle])) > EXTEND_RATIO }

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
    fun toScreen(p: P, margin: Float = 0.2f, top: Float = TOP, bottom: Float = BOTTOM, clamp: Boolean = true, gain: Float = 1f): P {
        // gain > 1 shrinks the part of the picture that covers the screen, around its middle (see [reach])
        val mid = (top + bottom) / 2
        val x = 0.5f + (p.x - 0.5f) * gain / (1 - 2 * margin); val y = 0.5f + (p.y - mid) * gain / (bottom - top)
        if (!clamp) return P(1 - x, y)
        return P(min(1f, max(0f, 1 - x)), min(1f, max(0f, y)))
    }

    /** Hand size (wrist to middle knuckle) at which the whole mapping above is used; a smaller (farther) hand gets more reach. */
    // 0.20 and 2.5 until v0.31: the founder hit the ceiling at under 1 m (Oct 25). Now the boost starts sooner and goes higher.
    const val REACH_SIZE = 0.26f
    const val REACH_MAX = 4.0f

    /**
     * Automatic reach (founder, Oct 24: from a metre away he had to move his whole arm): the farther the hand (the smaller it
     * looks), the less it has to move to cross the screen, so a wrist-sized movement does it at any distance. Never less than
     * today's mapping (close up nothing changes), at most [REACH_MAX] times.
     */
    fun reach(smoothedSize: Float): Float = (REACH_SIZE / max(1e-3f, smoothedSize)).coerceIn(1f, REACH_MAX)


    /**
     * Two hands in view: which one to follow. The one nearest where the followed hand last was (wrist, picture
     * units), so a second hand coming in doesn't take the dot (v0.9 looked for one hand only and the other hand
     * stole it). With no recent hand: one making a sign over one doing nothing, then the bigger (nearer) one.
     */
    fun pickHand(hands: List<List<P>>, last: P?): Int {
        if (hands.size < 2) return 0
        if (last != null) return hands.indices.minBy { hypot(hands[it][0].x - last.x, hands[it][0].y - last.y) }
        return hands.indices.maxBy { (if (classify(hands[it]) in SIGNS) 10f else 0f) + handSize(hands[it]) }
    }
    /**
     * The chosen hand (by the tracker's label). Two hands: the one with the chosen label; if both carry it (a label
     * flicker), the one nearest where the followed hand was. One hand: taken if it has the chosen label, or if it is
     * where the followed hand just was (its label flickered for a moment). Otherwise nothing: the other hand is ignored.
     */
    fun pickChosen(hands: List<List<P>>, labels: List<String>, chosen: String, last: P?): Int? {
        fun near(i: Int) = last != null && hypot(hands[i][0].x - last.x, hands[i][0].y - last.y) < 0.12f
        val mine = hands.indices.filter { labels.getOrNull(it) == chosen }
        return when {
            mine.size == 1 -> mine[0]
            mine.size > 1 && last != null -> mine.minBy { hypot(hands[it][0].x - last.x, hands[it][0].y - last.y) }
            mine.size > 1 -> mine[0]
            else -> hands.indices.firstOrNull { near(it) }
        }
    }

    /** Palm shape from the tracker's 3D points: palm width (index to little-finger knuckle) and the two wrist-to-knuckle
     *  sides, each divided by the palm's length (wrist to middle knuckle). Palm bones don't bend, so it holds in every sign. */
    fun palmShape(w: List<P>): FloatArray {
        fun d(a: Int, b: Int) = sqrt((w[a].x - w[b].x).pow(2) + (w[a].y - w[b].y).pow(2) + (w[a].z - w[b].z).pow(2))
        val len = max(1e-6f, d(0, 9))
        return floatArrayOf(d(5, 17) / len, d(0, 5) / len, d(0, 17) / len)
    }

    /** Distance between the two wrists, as a share of the picture's width (for the swap-hands test poses). */
    fun wristGap(a: List<P>, b: List<P>, aspect: Float): Float = hypot((a[0].x - b[0].x) * aspect, a[0].y - b[0].y)

    private val SIGNS = setOf("POINT", "PEACE", "THREE", "THUMB", "OPEN", "HORNS", "BIRD", "VULCAN", "PINKY", "LOOSE", "HITCH", "L", "MIC")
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

    /** [gain] = how much the hand's moves are magnified (far away up to 4x, see [Gestures.reach]): the shake is magnified too,
     *  so the smoothing grows with it (founder, Oct 29: "jagged and jumpy from afar"); 1 = close up, unchanged. */
    fun filter(v: Float, tMs: Long, gain: Float = 1f): Float {
        if (tPrev < 0) { prev = v; dPrev = 0f; tPrev = tMs; return v }
        val dt = max(1L, tMs - tPrev) / 1000f
        val d = (v - prev) / dt
        dPrev += alpha(dCutoff, dt) * (d - dPrev)
        val g = max(1f, gain)
        prev += alpha(minCutoff / kotlin.math.sqrt(g) + beta / g * kotlin.math.abs(dPrev), dt) * (v - prev)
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
 * - PINCH (thumb tip on index tip) and MOVE clearly up, down, left or right: one page that way (founder, v0.6:
 *   "it only advances one page or screen at a time"; the live drag of v0.3-v0.5 crept and made stray taps).
 *   One page per pinch: open it and pinch again for the next. A still pinch does nothing.
 * - OPEN hand held for [backMs] = Back (1.5 s: at 0.5 s a relaxing hand closed full-screen videos), THUMB (thumbs-up)
 *   held for [signMs] = Home. THREE fingers (index, middle, ring) held for [castMs] = cast to the TV, or stop casting. Once each; change sign to repeat.
 *   A quick fist does nothing: it is what a resting hand does (it fired Home by accident in v0.2).
 * - FIST held for [sleepMs] = PAUSE (founder, Oct 24; 3 s -> 1.5 s Dec 20): Handloft sleeps, nothing fires and the star stays put; the same fist
 *   held again wakes it. Once per fist: open the hand (or take it away) before the next.
 * - For [quietMs] after any tap, Back, Home or drag, no tap, Back, Home or new pinch fires (the hand relaxing after
 *   a sign: in v0.3 a victory sign closing into a pinch made extra taps).
 * - A pinch must stay closed [pinchHoldMs] before the finger goes down, and not within [pinchGapMs] after the last
 *   drag ended (a pinch flickering open and shut at the end of a scroll made stray taps).
 * - After Back or Home, neither fires again until you point or make the victory sign (a relaxed open hand fired
 *   Back over and over in v0.3).
 * - Anything else: the dot stays put. No hand for [hideMs]: the dot hides.
 */
class Pointer(
    private val holdMs: Long = 200, private val rearmMs: Long = 200, private val hideMs: Long = 600,
    private val lookBackMs: Long = 150, private val signMs: Long = 500, private val backMs: Long = 1500, private val castMs: Long = 1500, private val deadZone: Float = 0.004f,
    private val dragLostMs: Long = 250, private val quietMs: Long = 1500,
    private val pinchHoldMs: Long = 150, private val zoomMs: Long = 1500, private val pinchGapMs: Long = 400, private val sleepMs: Long = 1500, private val personalMs: Long = 2000,
) {
    /** Founder's personal signs (his phones only; HandService passes them only when switched on). Held [personalMs] (2 s, founder): action APP:<sign>. */
    private val personal = setOf("HORNS", "BIRD", "VULCAN", "LOOSE")   // held 2 s; LOOSE (Call) is public since Oct 26, the 2 s hold stays
    companion object {
        /** The steady star after a tap: YouTube keeps its buttons up about 3 s; wiggles under STICK_REACH (share of the screen) don't move it. */
        const val STICK_MS = 3000L
        const val STICK_REACH = 0.05f
        /** Pinch closes below PINCH_ON (and the index reaches out past REACH), opens above PINCH_OFF. 0.25 in v0.9: pages were hard. */
        const val PINCH_ON = 0.30f
        const val PINCH_OFF = 0.40f
        const val REACH = 1.05f
        /** The OK-sign ring closes below OK_ON and opens above OK_OFF: easier than the curled pinch, it can't be mistaken for a fist. */
        const val OK_ON = 0.40f
        const val OK_OFF = 0.50f
        /** When the ring closes, the star goes back to where it was this long before (the index moves as it curls in). */
        const val PINCH_LOOK_BACK_MS = 300L
        /** How far (share of the screen) the pinched hand must move for a page. */
        const val FLICK_MOVE = 0.10f
        /** Volume mode: the lone little finger held this long, then each move of VOL_STEP up or down = one notch. */
        const val VOL_HOLD_MS = 1000L
        /** The L counts only while the star stays within this (screen share) for the whole 1.5 s hold. */
        const val ZOOM_STILL = 0.03f
        /** One notch = this share of the hand (wrist to middle knuckle), measured on the raw picture (Oct 26: the old
         *  height was the curled index tip on the screen scale, boosted by reach up to 4x and stopped at the bottom edge,
         *  so a low hand could not go down and small shakes ran up). The same real move at any distance. */
        const val VOL_STEP_HAND = 0.35f
        /** The hand held still this long: the zero point moves to where it is, so the next notch either way is the same move. */
        const val VOL_REZERO_MS = 300L
        // 0.06 and no limit in v0.32: up to 9 notches in 1.5 s and up-down flicker on their own (founder, Oct 25: "jumpy").
        const val VOL_STEP = 0.08f
        // 120 until v0.37; 250 = at most 4 notches a second, the cap Chat set for the volume tick (Oct 25).
        const val VOL_GAP_MS = 250L
        /** Extra share of a step to pass before a notch (0.25 each side: turning back takes 1.5 steps). */
        const val VOL_HYST = 0.25f
    }
    enum class Look { HIDDEN, POINTING, WAITING, ARMED, TAPPED, DRAGGING, ASLEEP, VOLUME }
    /** flick = UP, DOWN, LEFT or RIGHT: one page that way. action = BACK, HOME, CAST, SLEEP, WAKE, VOL_UP, VOL_DOWN, ZOOM (the L) or MIC. */
    data class Out(val x: Float, val y: Float, val look: Look, val tap: P?, val action: String? = null, val flick: String? = null)

    private var x = 0.5f; private var y = 0.5f
    private var hasDot = false
    /** After a tap the star stays on that spot for [STICK_MS] unless the hand clearly moves away (founder, Oct 29: folding
     *  the middle finger back after a victory nudged the star off the button before the second tap). */
    private var stickUntil = 0L; private var stickX = 0f; private var stickY = 0f
    // smoother when slow or still (founder, Oct 27: "the movements were jumpy" on the screen recordings): was 0.6 / 4
    private val fx = OneEuro(minCutoff = 0.35f, beta = 3f); private val fy = OneEuro(minCutoff = 0.35f, beta = 3f)
    private val recent = ArrayDeque<Triple<Long, Float, Float>>()
    private var peaceSince = -1L
    private var notPeaceSince = -1L
    private var armed = true
    private var lastHand = -1L
    private var sign: String? = null
    private var signSince = -1L
    private var signDone = false
    var dragging = false; private set
    private var quietUntil = -1L
    private var dragStart = P(0f, 0f)
    private var pinchSince = -1L
    private var pinchGapUntil = -1L
    private var actionLock = false
    private var lockedBy: String? = null
    private var flicked = false
    var asleep = false; private set
    private var fistSince = -1L
    private var fistSeen = -1L
    private var fistDone = false
    private var volSince = -1L
    private var volSeen = -1L
    private var volOn = false
    private var volAnchor = 0f
    private var volLast = 0L
    private var volY = 0f
    private var volLevel = 0
    private var volStep = VOL_STEP
    private var volStillY = 0f
    private var volStillSince = 0L
    private var lX = 0f; private var lY = 0f

    /** Awake again (watching was switched off and on). */
    fun wake() { asleep = false; fistSince = -1; fistDone = false }

    /** gesture = null when no hand is seen. tip = index fingertip, pinch.point in screen units (0..1).
     *  knuckleY = the middle knuckle's height on the raw picture and hand = the hand's size there (for volume); without them
     *  volume falls back to the tip and VOL_STEP. */
    fun frame(rawGesture: String?, tip: P?, now: Long, pinch: Pinch? = null, knuckleY: Float? = null, hand: Float = 0f, gain: Float = 1f): Out {
        val closed = rawGesture != null && pinch != null && when {
            pinch.ok -> pinch.ratio < (if (dragging) OK_OFF else OK_ON)
            dragging -> pinch.ratio < PINCH_OFF
            else -> pinch.ratio < PINCH_ON && pinch.reach > REACH
        }
        // The pause sign. A hand lost for a moment keeps the count; a new fist after the hand was away starts again.
        // A closed pinch is never the fist (Oct 24: a pinch read as a fist slept the app and paged at the same moment).
        // asleep, an upright fist (read as the mic) also wakes it, so the pause can never trap the hand
        if ((rawGesture == "FIST" || asleep && rawGesture == "MIC") && !closed) {
            if (fistSince < 0 || now - fistSeen > dragLostMs) { fistSince = now; fistDone = false }
            fistSeen = now
            if (!fistDone && now - fistSince >= sleepMs) {
                fistDone = true; asleep = !asleep
                dragging = false; peaceSince = -1; sign = null; armed = !asleep
                quietUntil = now + quietMs
                return Out(x, y, if (asleep) Look.ASLEEP else Look.WAITING, null, if (asleep) "SLEEP" else "WAKE")
            }
        } else if (rawGesture != null || closed) { fistSince = -1; fistDone = false }
        if (asleep) return Out(x, y, Look.ASLEEP, null)

        if (!closed) pinchSince = -1 else if (pinchSince < 0) pinchSince = now
        val pinched = closed && (dragging ||
            (now - pinchSince >= pinchHoldMs && now >= quietUntil && now >= pinchGapUntil))
        val gesture = if (pinched) "PINCH" else rawGesture

        if (pinched && pinch != null) {
            sign = gesture; lastHand = now
            peaceSince = -1
            if (!dragging) {
                dragging = true; flicked = false; dragStart = pinch.point
                // The star goes back to where it was before the index curled in to make the ring.
                recent.lastOrNull { it.first <= pinchSince - PINCH_LOOK_BACK_MS }?.let { x = it.second; y = it.third }
                return Out(x, y, Look.DRAGGING, null)
            }
            val dx = pinch.point.x - dragStart.x; val dy = pinch.point.y - dragStart.y
            if (!flicked && max(abs(dx), abs(dy)) >= FLICK_MOVE) {
                flicked = true
                quietUntil = now + quietMs
                val dir = if (abs(dy) >= abs(dx)) (if (dy < 0) "UP" else "DOWN") else (if (dx < 0) "LEFT" else "RIGHT")
                return Out(x, y, Look.TAPPED, null, null, dir)
            }
            return Out(x, y, Look.DRAGGING, null)
        }
        if (dragging && (rawGesture != null || now - lastHand > dragLostMs)) {
            dragging = false
            pinchGapUntil = now + pinchGapMs
            return Out(x, y, Look.WAITING, null)
        }
        if (dragging) return Out(x, y, Look.DRAGGING, null) // hand lost a moment: keep the finger down

        // Volume (founder's idea, Oct 25): a lone little finger held VOL_HOLD_MS starts it; then the hand moving up or
        // down by VOL_STEP gives one notch each time. Dropping the finger ends it. The star stays where it was.
        if (gesture == "PINKY" && tip != null) {
            lastHand = now; volSeen = now
            if (volSince < 0) volSince = now
            // Smoothed height (the raw one made it choppy: the hand's own shake counted, Oct 25), and a notch only when the
            // height passes the next step by VOL_HYST, so turning back needs a real move, not a wobble.
            val h = knuckleY ?: tip.y
            volY = if (volSince == now) h else volY + (h - volY) * 0.3f
            if (!volOn && now - max(volSince, quietUntil) >= VOL_HOLD_MS) {
                volOn = true; volAnchor = volY; volLevel = 0; volStillY = volY; volStillSince = now
                volStep = if (knuckleY != null && hand > 0f) VOL_STEP_HAND * hand else VOL_STEP
            }
            if (!volOn) return Out(x, y, Look.WAITING, null)
            // held still: re-zero around the current notch, so any leftover part-step (a dead zone on one side) is dropped
            if (abs(volY - volStillY) > 0.15f * volStep) { volStillY = volY; volStillSince = now }
            else if (now - volStillSince >= VOL_REZERO_MS) volAnchor = volY + volLevel * volStep
            val pos = (volAnchor - volY) / volStep
            if (pos > volLevel + 0.5f + VOL_HYST && now - volLast >= VOL_GAP_MS) { volLevel++; volLast = now; return Out(x, y, Look.VOLUME, null, "VOL_UP") }
            if (pos < volLevel - 0.5f - VOL_HYST && now - volLast >= VOL_GAP_MS) { volLevel--; volLast = now; return Out(x, y, Look.VOLUME, null, "VOL_DOWN") }
            return Out(x, y, Look.VOLUME, null)
        } else if (volSince >= 0 && (gesture != null || now - volSeen > dragLostMs)) {
            if (volOn) quietUntil = now + quietMs
            volSince = -1; volOn = false
        }

        // Back / Home: the same sign held for signMs fires once.
        var action: String? = null
        // After Back or Home: armed again by any other clear sign (a quick fist counts), not only pointing (founder, Oct 25:
        // "it keeps on waiting for an index first"). Holding the same sign, or a relaxed hand (OTHER), stays locked.
        if (gesture != null && gesture != "OTHER" && gesture != lockedBy) actionLock = false
        if (gesture != sign) { sign = gesture; signSince = now; signDone = false; lX = x; lY = y }
        // The L only counts while the star is quiet: a move restarts its count (pointing with the thumb out must never zoom)
        else if (gesture == "L" && hypot(x - lX, y - lY) > ZOOM_STILL) { signSince = now; lX = x; lY = y }
        else if (!signDone && !actionLock && now - max(signSince, quietUntil) >= (if (gesture == "OPEN") backMs else signMs) && (gesture == "OPEN" || gesture == "THUMB")) {
            signDone = true; actionLock = true; lockedBy = gesture
            action = if (gesture == "OPEN") "BACK" else "HOME"
            quietUntil = now + quietMs
        }
        else if (!signDone && gesture in personal && now - max(signSince, quietUntil) >= personalMs) {
            signDone = true
            action = "APP:$gesture"
            quietUntil = now + quietMs
        }
        else if (!signDone && gesture == "HITCH" && now - max(signSince, quietUntil) >= personalMs) {   // held 2 s like the personal signs
            signDone = true
            action = "MAPS"
            quietUntil = now + quietMs
        }
        else if (!signDone && gesture == "MIC" && now - max(signSince, quietUntil) >= zoomMs) {   // 1.5 s like the L
            signDone = true
            action = "MIC"
            quietUntil = now + quietMs
        }
        else if (!signDone && gesture == "L" && now - max(signSince, quietUntil) >= zoomMs) {
            signDone = true
            action = "ZOOM"
            quietUntil = now + quietMs
        }
        else if (!signDone && gesture == "THREE" && now - max(signSince, quietUntil) >= castMs) {
            signDone = true
            action = "CAST"
            quietUntil = now + quietMs
        }

        if (gesture == null || tip == null) {
            peaceSince = -1
            if (notPeaceSince < 0) notPeaceSince = now
            if (now - notPeaceSince >= rearmMs) armed = true
            if (lastHand >= 0 && now - lastHand > 500) actionLock = false   // hand taken away half a second: armed again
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
                stickUntil = now + STICK_MS; stickX = x; stickY = y
                return Out(x, y, Look.TAPPED, P(x, y))
            }
            return Out(x, y, if (armed) Look.ARMED else Look.WAITING, null)
        }
        peaceSince = -1
        // Armed again only by a clear other sign (pointing, a fist, an open hand...), never by a relaxed hand (OTHER): fingers
        // relaxing out of a victory sign pass through "nothing" and look like a victory again (founder's self-test, Oct 29: TAP TAP).
        if (gesture == "OTHER") notPeaceSince = -1
        else {
            if (notPeaceSince < 0) notPeaceSince = now
            if (now - notPeaceSince >= rearmMs) armed = true
        }
        if (gesture == "POINT" || gesture == "L") {
            val sx = fx.filter(tip.x, now, gain); val sy = fy.filter(tip.y, now, gain)
            if (!hasDot) { x = sx; y = sy; hasDot = true }
            // the 7 victories of Oct 29 21:21 on one button spread about 0.04 of the screen: smaller wiggles keep the star put
            else if (now < stickUntil && hypot(sx - stickX, sy - stickY) < STICK_REACH) { x = stickX; y = stickY }
            // lock help A (Oct 26): the reach boost (up to 4x far away) multiplies the hand's tremble too, so the still zone grows with it
            else if (hypot(sx - x, sy - y) >= deadZone * gain) { x = sx; y = sy }
            recent.addLast(Triple(now, x, y))
            while (recent.size > 2 && now - recent.first().first > 1000) recent.removeFirst()
            return Out(x, y, Look.POINTING, null, action)
        }
        return Out(x, y, if (hasDot) Look.WAITING else Look.HIDDEN, null, action)
    }
}
