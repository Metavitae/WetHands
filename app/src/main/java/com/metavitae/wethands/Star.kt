package com.metavitae.wethands

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min

/**
 * The Handloft star pointer, drawn over every app (Chat's design, board "The star pointer" v14, Oct 24 2026).
 * Geometry in the design's own units: a 400 x 400 box, centre (200, 200); [size] is the real size on screen.
 * - SEARCHING (no hand): points turn slowly, dotted ring turns the other way, centre stays still and breathes.
 * - LOCKED (hand found): steady, leans the way the hand moves, a short contrail behind it.
 * - SIGN MADE: one short flourish per sign (victory, pinch, open hand, thumbs-up, three fingers); point has none.
 * - SLEEPING (paused with the fist): the star dims and its points fold in, only a small orange centre, no motion
 *   (Chat's description; the board's own drawing is still to come). Waking = one short brighten.
 * - Out of the way (founder, Oct 24: "it should go away, not block the view"): with no hand for [awayMs], or [sleepShowMs]
 *   after falling asleep, the star fades out; it comes back as soon as a hand (or the wake fist) is seen.
 * - VOLUME (the lone little finger, Chat Oct 25): the star holds still in its LOCKED look with two small orange chevrons
 *   above and below; the one on the side of each notch brightens for 150 ms. Calm mode: the chevrons just show.
 * - Calm mode: no motion at all; each state keeps its own look and a sign made just brightens once.
 * The centre never moves off the tap spot.
 */
class StarView(c: Context) : View(c) {
    enum class Sign { VICTORY, PINCH, OPEN, THUMB, THREE, WAKE, BIG, SMALL }

    private val size = 56f * resources.displayMetrics.density
    private val k = size / 400f                          // design units -> pixels

    private val NAVY = Color.parseColor("#0B2A4A"); private val SKY = Color.parseColor("#5BB4E5")
    private val ORANGE = Color.parseColor("#FF8A3D")
    private val lightPath = Path(); private val darkPath = Path(); private val allPath = Path()
    init {
        val p = listOf(200f to 30f, 182.4f to 157.5f, 126.5f to 126.5f, 157.5f to 182.4f, 30f to 200f, 157.5f to 217.6f,
            126.5f to 273.5f, 182.4f to 242.5f, 200f to 370f, 217.6f to 242.5f, 273.5f to 273.5f, 242.5f to 217.6f,
            370f to 200f, 242.5f to 182.4f, 273.5f to 126.5f, 217.6f to 157.5f)
        fun tri(path: Path, a: Pair<Float, Float>, b: Pair<Float, Float>) {
            path.moveTo(0f, 0f); path.lineTo(a.first - 200, a.second - 200); path.lineTo(b.first - 200, b.second - 200); path.close()
        }
        for (i in 0 until 16 step 2) {               // each point: a light facet and a dark facet
            tri(lightPath, p[i], p[(i + 15) % 16]); tri(darkPath, p[i], p[(i + 1) % 16])
        }
        allPath.addPath(lightPath); allPath.addPath(darkPath)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimOut = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND; color = Color.WHITE; strokeWidth = 68f }
    private val rimIn = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND; color = NAVY; strokeWidth = 38f }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dots = DashPathEffect(floatArrayOf(2f, 26f), 0f)
    private val tail = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tailPath = Path()

    // where the star is drawn (pixels) and where the hand says it should be
    private var x = -1f; private var y = -1f
    private var tx = -1f; private var ty = -1f
    private var vx = 0f; private var vy = 0f
    private var lean = 0f
    private var locked = false
    private var visible = false
    private var lastHandAt = 0L
    private var sign: Sign? = null
    private var signAt = 0L
    private var lastFrame = 0L
    private var asleep = false
    private var sleptAt = 0L
    private var seenAt = 0L
    private var away = false
    private var volume = false
    private var tickUp = false
    private var tickAt = 0L
    private val awayMs = 4000L
    private val sleepShowMs = 1600L

    /** Told when the star fades out because no hand is seen (true) or comes back over a hand (false); not when asleep or just woken. */
    var onAway: ((Boolean) -> Unit)? = null
    private var handSeen = false

    /** Fade out of the way, or back in. */
    private fun goAway(go: Boolean) {
        if (go == away) return
        away = go
        // quiet until a hand has been seen once since watching started (founder, Oct 25: no "lost" note on an empty start)
        if (handSeen && !asleep && !(sign == Sign.WAKE && SystemClock.uptimeMillis() - signAt < 1500)) onAway?.invoke(go)
        animate().cancel()
        if (calm) alpha = if (go) 0f else 1f else animate().alpha(if (go) 0f else 1f).setDuration(if (go) 500 else 150).start()
    }
    /** Frames drawn while moving and the time they took: the stop line in taps.csv reports the star's frame rate. */
    var animFrames = 0; private set
    var animMs = 0L; private set

    /** Frames per second while moving since the last call, or null if it hardly moved; then starts counting again. */
    fun takeFps(): Float? {
        val r = if (animMs >= 2000) animFrames * 1000f / animMs else null
        animFrames = 0; animMs = 0; return r
    }

    private val calm: Boolean get() =
        context.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("calm", false) ||
            runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE) == 0f }.getOrDefault(false)

    fun show(o: Pointer.Out) {
        val now = SystemClock.uptimeMillis()
        val w = width.coerceAtLeast(1); val h = height.coerceAtLeast(1)
        val loc = IntArray(2).also { getLocationOnScreen(it) }
        val px = o.x * w - loc[0]; val py = o.y * h - loc[1]
        if (o.look == Pointer.Look.ASLEEP) {           // asleep: stays where it is, whatever the hand does
            if (!asleep) { asleep = true; sleptAt = now; sign = null }
            if (x < 0) { x = w / 2f; y = h / 2f }
            goAway(now - sleptAt > sleepShowMs)
            tx = x; ty = y; visible = true
            postInvalidateOnAnimation(); return
        }
        // Woken, or a hand back after the star had gone away: the star comes back in the MIDDLE of the screen and glides to
        // the finger from there (founder, Oct 27: "the star needs to appear always at center screen"; it came back wherever
        // it had faded out, at an edge or over a video, and he couldn't find it).
        val wasAway = away
        if (asleep) { asleep = false; sign = Sign.WAKE; signAt = now; seenAt = now; x = w / 2f; y = h / 2f; vx = 0f; vy = 0f }
        if (o.look != Pointer.Look.HIDDEN) { seenAt = now; handSeen = true }
        else if (seenAt == 0L) seenAt = now                      // no hand yet: start counting from now
        goAway(now - seenAt > awayMs)
        if (wasAway && !away) { x = w / 2f; y = h / 2f; vx = 0f; vy = 0f }
        if (o.look == Pointer.Look.HIDDEN) {
            locked = false
            if (x < 0) { x = w / 2f; y = h / 2f; tx = x; ty = y }   // no hand yet: search from the middle
        } else {
            if (!visible || x < 0) { x = w / 2f; y = h / 2f }   // first hand: from the middle too
            tx = px; ty = py
            locked = o.look != Pointer.Look.WAITING || now - lastHandAt < 300
            if (o.look != Pointer.Look.WAITING) lastHandAt = now
        }
        visible = true
        volume = o.look == Pointer.Look.VOLUME
        if (o.action == "VOL_UP" || o.action == "VOL_DOWN") { tickUp = o.action == "VOL_UP"; tickAt = now }
        when {
            o.tap != null -> { sign = Sign.VICTORY; signAt = now; x = px; y = py }   // the flourish lands exactly on the tap spot
            o.flick != null -> { sign = Sign.PINCH; signAt = now }
            o.action == "BACK" -> { sign = Sign.OPEN; signAt = now }
            o.action == "HOME" -> { sign = Sign.THUMB; signAt = now }
            o.action == "CAST" -> { sign = Sign.THREE; signAt = now }
            o.action == "ZOOM_BIG" -> { sign = Sign.BIG; signAt = now }
            o.action == "ZOOM_SMALL" -> { sign = Sign.SMALL; signAt = now }
            o.action?.startsWith("APP:") == true || o.action == "MAPS" -> { sign = Sign.THREE; signAt = now }   // an app opens: the star departs and returns
        }
        postInvalidateOnAnimation()
    }

    fun hide() { visible = false; invalidate() }

    /**
     * Another app took the camera, so no picture will come to say the hand is gone: fade out now (founder, Dec 26: the star
     * stayed over the Camera app when a wink had opened it). It comes back from the middle with the next hand, as always.
     */
    fun cameraGone() {
        if (!visible) return
        locked = false; sign = null
        seenAt = SystemClock.uptimeMillis() - awayMs - 1   // an empty first picture afterwards doesn't bring it back
        goAway(true)
    }

    override fun onDraw(canvas: Canvas) {
        if (!visible || x < 0) return
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16f else min(100f, (now - lastFrame).toFloat()); lastFrame = now
        val still = calm
        // follow the hand smoothly between camera pictures; quick enough that the centre stays on the tap spot
        val f = if (still) 1f else 1f - exp(-dt / 45f)
        val nx = x + (tx - x) * f; val ny = y + (ty - y) * f
        val ivx = (nx - x) / dt * 1000f; val ivy = (ny - y) / dt * 1000f   // px per second
        val g = 1f - exp(-dt / 90f)
        vx += (ivx - vx) * g; vy += (ivy - vy) * g
        x = nx; y = ny
        val t = now / 1000f
        val sAge = if (sign == null) 99f else (now - signAt) / 1000f
        if (sAge > 0.95f) sign = null

        canvas.save()
        canvas.translate(x, y)
        canvas.scale(k, k)
        val speed = hypot(vx, vy)
        if (asleep) { sleeping(canvas, if (still) 1f else ease((now - sleptAt) / 400f)); canvas.restore(); if (!still && now - sleptAt < 450) postInvalidateOnAnimation(); return }
        if (sign == Sign.WAKE) {                          // waking: one short brighten (calm mode too)
            lockedStar(canvas, true, 0f)
            fill.color = Color.argb((150 * (1 - sAge / 0.95f)).toInt().coerceIn(0, 255), 255, 255, 255); canvas.drawCircle(0f, 0f, 150f, fill)
        }
        else if (sign != null && !still) flourish(canvas, sign!!, sAge)
        else if (!locked) searching(canvas, t, still)
        else lockedStar(canvas, still, speed)
        if (volume && sign == null) chevrons(canvas, now, still)
        if (sign != null && sign != Sign.WAKE && still) { // calm: a sign made just brightens once
            fill.color = Color.argb((140 * (1 - sAge / 0.95f)).toInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawCircle(0f, 0f, 120f, fill)
        }
        canvas.restore()

        val moving = volume && !still && now - tickAt < 200 || sign == Sign.WAKE || !still && (sign != null || !locked || speed > 20f || abs(tx - x) + abs(ty - y) > 0.5f || abs(lean) > 0.2f)
        if (moving) { animFrames++; animMs += dt.toLong(); postInvalidateOnAnimation() }
    }

    /** Volume mode: an up chevron above and a down chevron below, at 1.3 star-radii (the points reach 170 units). */
    private fun chevrons(canvas: Canvas, now: Long, still: Boolean) {
        val lit = !still && now - tickAt < 150
        for (up in listOf(true, false)) {
            val cy = if (up) -221f else 221f; val dir = if (up) -1f else 1f
            tailPath.reset(); tailPath.moveTo(-46f, cy - dir * 20f); tailPath.lineTo(0f, cy + dir * 20f); tailPath.lineTo(46f, cy - dir * 20f)
            line.strokeJoin = Paint.Join.ROUND
            line.color = NAVY; line.alpha = 200; line.strokeWidth = 34f; canvas.drawPath(tailPath, line)
            line.color = ORANGE; line.alpha = if (lit && up == tickUp) 255 else 110; line.strokeWidth = 20f; canvas.drawPath(tailPath, line)
        }
    }

    private fun star(canvas: Canvas, alpha: Int = 255) {
        rimOut.alpha = alpha; canvas.drawPath(allPath, rimOut)
        rimIn.alpha = alpha; canvas.drawPath(allPath, rimIn)
        fill.style = Paint.Style.FILL
        fill.color = Color.WHITE; fill.alpha = alpha; canvas.drawPath(lightPath, fill)
        fill.color = SKY; fill.alpha = alpha; canvas.drawPath(darkPath, fill)
    }

    private fun core(canvas: Canvas, scale: Float = 1f, alpha: Int = 255) {
        fill.style = Paint.Style.FILL
        fill.color = Color.WHITE; fill.alpha = alpha; canvas.drawCircle(0f, 0f, 42f * scale, fill)
        fill.color = NAVY; fill.alpha = alpha; canvas.drawCircle(0f, 0f, 34f * scale, fill)
        fill.color = ORANGE; fill.alpha = alpha; canvas.drawCircle(0f, 0f, 22f * scale, fill)
    }

    private fun wave(t: Float, period: Float) = (1 - kotlin.math.cos(2 * PI.toFloat() * t / period)) / 2   // 0..1..0

    /** SEARCHING: points turn slowly (9 s a turn), dotted ring the other way (16 s), the star breathes. */
    private fun searching(canvas: Canvas, t: Float, still: Boolean) {
        lean = 0f
        val breathe = if (still) 0.85f else 0.7f + 0.3f * wave(t, 2.4f)
        val a = (255 * breathe).toInt()
        canvas.save(); canvas.scale(0.86f, 0.86f)
        canvas.save(); if (!still) canvas.rotate(360f * (t % 9f) / 9f); star(canvas, a); canvas.restore()
        canvas.restore()
        canvas.save(); if (!still) canvas.rotate(-360f * (t % 16f) / 16f)
        line.pathEffect = dots
        line.color = Color.WHITE; line.alpha = (230 * breathe).toInt(); line.strokeWidth = 9f; canvas.drawCircle(0f, 0f, 196f, line)
        line.color = NAVY; line.alpha = (204 * breathe).toInt(); line.strokeWidth = 3f; canvas.drawCircle(0f, 0f, 196f, line)
        line.pathEffect = null
        canvas.restore()
        core(canvas, if (still) 1f else 1f + 0.18f * wave(t, 2.4f), a)
    }

    /** LOCKED: steady, leans up to 12 degrees the way the hand moves, a contrail behind while it moves. */
    private fun lockedStar(canvas: Canvas, still: Boolean, speed: Float) {
        val target = if (still) 0f else (vx / (size * 6f) * 12f).coerceIn(-12f, 12f)
        lean += (target - lean) * 0.2f
        if (!still && speed > size * 0.8f) {
            // contrail: a tapered wedge pointing back along the movement, orange at the star, fading to sky
            val len = min(410f, speed / k * 0.12f)
            val ang = Math.toDegrees(kotlin.math.atan2(vy.toDouble(), vx.toDouble())).toFloat()
            canvas.save(); canvas.rotate(ang)
            tailPath.reset(); tailPath.moveTo(0f, 0f); tailPath.lineTo(-len, -32f * len / 410f); tailPath.lineTo(-len, 32f * len / 410f); tailPath.close()
            tail.shader = LinearGradient(0f, 0f, -len, 0f, intArrayOf(Color.argb(242, 255, 138, 61), Color.argb(191, 91, 180, 229), Color.argb(0, 91, 180, 229)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            canvas.drawPath(tailPath, tail)
            canvas.restore()
        }
        canvas.save(); canvas.rotate(lean); star(canvas); canvas.restore()
        core(canvas)
    }

    /** SLEEPING: [p] 0..1 = how far it has folded (0.4 s); dim, points drawn in, a small orange centre. */
    private fun sleeping(canvas: Canvas, p: Float) {
        lean = 0f
        val sc = 1f - 0.45f * p
        canvas.save(); canvas.scale(sc, sc); star(canvas, (255 - 150 * p).toInt()); canvas.restore()
        fill.style = Paint.Style.FILL
        fill.color = NAVY; fill.alpha = (255 - 100 * p).toInt(); canvas.drawCircle(0f, 0f, 34f - 10f * p, fill)
        fill.color = ORANGE; fill.alpha = 255; canvas.drawCircle(0f, 0f, 22f - 8f * p, fill)
    }

    private fun ease(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)

    /** SIGN MADE: one short flourish (under a second), timings from the board squeezed to 0.95 s. */
    private fun flourish(canvas: Canvas, s: Sign, a: Float) {
        lean = 0f
        when (s) {
            Sign.VICTORY -> {          // a ripple (orange, then sky) and an orange flash at the tap spot
                fun ring(p: Float, col: Int, w: Float) { if (p in 0f..1f) { line.color = col; line.alpha = (242 * (1 - p)).toInt(); line.strokeWidth = w; canvas.drawCircle(0f, 0f, 150f * (0.3f + 1.6f * p), line) } }
                ring(a / 0.8f, ORANGE, 14f); ring((a - 0.15f) / 0.8f, SKY, 10f)
                val hit = if (a < 0.15f) 1 + 0.22f * ease(a / 0.15f) else 1.22f - 0.22f * ease((a - 0.15f) / 0.4f)
                canvas.save(); canvas.scale(hit, hit); star(canvas); canvas.restore()
                core(canvas, if (a < 0.17f) 1 + 0.7f * ease(a / 0.17f) else 1.7f - 0.7f * ease((a - 0.17f) / 0.5f))
            }
            Sign.PINCH -> {            // two orange pincers close, the star shrinks tight, then rises with short ticks
                val close = ease(seg(a, 0f, 0.28f))
                val rise = ease(seg(a, 0.28f, 0.75f))
                val fade = 1 - seg(a, 0.8f, 0.95f)
                canvas.save(); canvas.translate(0f, -150f * rise)
                val ticks = (seg(a, 0.32f, 0.45f) * (1 - seg(a, 0.66f, 0.8f)))
                if (ticks > 0) for ((x0, y0, y1) in listOf(Triple(-50f, 155f, 195f), Triple(0f, 162f, 208f), Triple(50f, 155f, 195f))) {
                    line.color = NAVY; line.alpha = (255 * ticks).toInt(); line.strokeWidth = 20f; canvas.drawLine(x0, y0, x0, y1, line)
                    line.color = ORANGE; line.alpha = (255 * ticks).toInt(); line.strokeWidth = 11f; canvas.drawLine(x0, y0, x0, y1, line)
                }
                val sc = 1 - 0.26f * close
                canvas.save(); canvas.scale(sc, sc); star(canvas, (255 * fade).toInt()); core(canvas, 1f, (255 * fade).toInt()); canvas.restore()
                val arc = 1.5f - 0.72f * close
                canvas.save(); canvas.scale(arc, arc)
                for ((col, w) in listOf(Color.WHITE to 30f, NAVY to 22f, ORANGE to 12f)) {
                    line.color = col; line.alpha = (255 * min(1f, a / 0.08f) * fade).toInt(); line.strokeWidth = w
                    canvas.drawArc(-190f, -190f, 190f, 190f, 150f, 60f, false, line)
                    canvas.drawArc(-190f, -190f, 190f, 190f, -30f, 60f, false, line)
                }
                canvas.restore(); canvas.restore()
                // the centre (tap spot) stays marked while the star rises away from it
                core(canvas, 0.6f, (255 * (1 - fade * 0.6f)).toInt())
            }
            Sign.OPEN -> {             // the points draw in, then spring back; a dashed ring closes
                val p = a / 0.95f
                val sc = when { p < 0.3f -> 1 - 0.45f * ease(p / 0.3f); p < 0.55f -> 0.55f + 0.57f * ease((p - 0.3f) / 0.25f); else -> 1.12f - 0.12f * ease((p - 0.55f) / 0.2f) }
                val r = 1.9f - 1.3f * ease(p)
                line.color = SKY; line.alpha = (230 * min(1f, p / 0.25f) * (1 - seg(p, 0.7f, 1f))).toInt(); line.strokeWidth = 12f
                line.pathEffect = DashPathEffect(floatArrayOf(6f, 14f), 0f); canvas.drawCircle(0f, 0f, 150f * r, line); line.pathEffect = null
                canvas.save(); canvas.scale(sc, sc); star(canvas); canvas.restore(); core(canvas)
            }
            Sign.THUMB -> {            // the star drops onto a small orange pad and settles
                val p = a / 0.95f
                val dy = when { p < 0.45f -> -130f + 190f * ease(p / 0.45f); p < 0.6f -> 60f - 18f * ease((p - 0.45f) / 0.15f); else -> 42f + 18f * ease((p - 0.6f) / 0.2f) } - 60f
                val pad = if (p < 0.45f) 0.25f else if (p < 0.6f) 0.25f + 0.75f * ease((p - 0.45f) / 0.15f) else 1f - 0.6f * seg(p, 0.6f, 1f)
                fill.style = Paint.Style.FILL; fill.color = ORANGE; fill.alpha = (255 * pad).toInt()
                canvas.drawRoundRect(-110f, 172f * 0.7f + 60f, 110f, 186f * 0.7f + 60f, 7f, 7f, fill)
                canvas.save(); canvas.translate(0f, dy); canvas.scale(0.7f, 0.7f); star(canvas); core(canvas); canvas.restore()
            }
            Sign.THREE -> {            // three beads light one after another, then the star departs to the right
                val p = a / 0.95f
                for ((i, bx) in listOf(-90f, 0f, 90f).withIndex()) {
                    val b = seg(p, 0.05f + i * 0.08f, 0.2f + i * 0.08f) * (1 - seg(p, 0.7f, 1f))
                    fill.style = Paint.Style.FILL; fill.color = ORANGE; fill.alpha = (60 + 195 * b).toInt()
                    val r = 26f * (0.4f + 0.85f * b)
                    canvas.drawCircle(bx, 200f, r, fill)
                    line.color = NAVY; line.alpha = fill.alpha; line.strokeWidth = 8f; canvas.drawCircle(bx, 200f, r, line)
                }
                val go = ease(seg(p, 0.35f, 0.75f)); val back = ease(seg(p, 0.8f, 1f))
                val dx = if (p < 0.78f) 260f * go else -260f * (1 - back)
                canvas.save(); canvas.translate(dx, 0f)
                if (go in 0.05f..0.99f) {
                    tailPath.reset(); tailPath.moveTo(-50f, 0f); tailPath.lineTo(-290f, -50f); tailPath.lineTo(-290f, 50f); tailPath.close()
                    tail.shader = LinearGradient(-50f, 0f, -290f, 0f, intArrayOf(Color.argb(242, 255, 138, 61), Color.argb(191, 91, 180, 229), Color.argb(0, 91, 180, 229)), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
                    canvas.drawPath(tailPath, tail)
                }
                star(canvas); core(canvas); canvas.restore()
                if (p in 0.4f..0.95f) core(canvas, 0.6f, 160)     // keep the tap spot marked while the star is away
            }
            Sign.BIG, Sign.SMALL -> {  // the L (Chat, Oct 26): grows to 1.4 (big) or shrinks to 0.7 (small), eight ticks fly out or in, settles in 0.4 s
                val big = s == Sign.BIG
                val p = (a / 0.4f).coerceIn(0f, 1f)
                val peak = if (big) 0.4f else -0.3f
                val sc = 1 + peak * (if (p < 0.5f) ease(p / 0.5f) else 1 - ease((p - 0.5f) / 0.5f))
                val tk = (if (big) p else 1 - p)
                val r0 = 190f + 150f * tk; val alpha = (255 * (1 - seg(p, 0.6f, 1f))).toInt()
                if (alpha > 0) for (i in 0 until 8) {
                    val ang = Math.toRadians(i * 45.0 + 22.5); val cx = kotlin.math.cos(ang).toFloat(); val cy = kotlin.math.sin(ang).toFloat()
                    for ((col, w) in listOf(NAVY to 20f, ORANGE to 11f)) {
                        line.color = col; line.alpha = alpha; line.strokeWidth = w
                        canvas.drawLine(cx * r0, cy * r0, cx * (r0 + 40f), cy * (r0 + 40f), line)
                    }
                }
                canvas.save(); canvas.scale(sc, sc); star(canvas); canvas.restore(); core(canvas)
            }
            Sign.WAKE -> { lockedStar(canvas, true, 0f) }   // drawn in onDraw; never reaches here
        }
    }
}
