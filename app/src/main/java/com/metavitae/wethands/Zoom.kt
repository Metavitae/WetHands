package com.metavitae.wethands

/**
 * SHARP ZOOM (founder, Nov 2): far away (1.5-2.3 m) the hand is only about 13-32 pixels across in a 640 x 480 picture,
 * so Home's thumb and the mic fist are read from too few pixels. With sharp zoom the camera gives 1280 x 960; the whole
 * picture is shrunk back to 640 x 480 for the tracker (same as before), and only for a FAR hand a square around it is cut
 * from the sharp picture, so the hand has about twice as many pixels across.
 * Unlike the old follow zoom (Oct 27, missed opened hands at 1.5 m), the square is wide (3x the hand, at least 0.3 of the
 * picture), stays put while the hand is well inside it, and is used only while the hand is small.
 */
object Zoom {
    /** Hand box (all 21 points) under this share of the picture's short side = far enough for sharp zoom. */
    const val FAR_BOX = 0.15f
    const val MARGIN = 3f
    const val MIN_SIDE = 0.3f

    /**
     * Square (left, top, side) in raw camera pixels for a square given in upright pixels. The upright picture is the raw one
     * turned [rot] degrees clockwise; [rawW] x [rawH] is the raw size.
     */
    fun rawSquare(rot: Int, rawW: Int, rawH: Int, l: Int, t: Int, side: Int): IntArray {
        val upW = if (rot % 180 == 0) rawW else rawH; val upH = if (rot % 180 == 0) rawH else rawW
        fun toRaw(ux: Float, uy: Float): Pair<Float, Float> = when (rot) {
            90 -> uy to 1 - ux; 180 -> 1 - ux to 1 - uy; 270 -> 1 - uy to ux; else -> ux to uy }
        val a = toRaw(l.toFloat() / upW, t.toFloat() / upH)
        val b = toRaw((l + side).toFloat() / upW, (t + side).toFloat() / upH)
        val s = side.coerceAtMost(minOf(rawW, rawH))
        val x = (minOf(a.first, b.first) * rawW).toInt().coerceIn(0, rawW - s)
        val y = (minOf(a.second, b.second) * rawH).toInt().coerceIn(0, rawH - s)
        return intArrayOf(x, y, s)
    }

    /**
     * The square to read around a far hand (upright pixels: left, top, side), or null for the whole picture.
     * [box] = hand box (min x, min y, max x, max y, 0..1 of the upright picture); [last] = the square used last time, kept
     * while the hand stays in its middle part and still fits it well.
     */
    fun farSquare(w: Int, h: Int, box: FloatArray, last: IntArray?): IntArray? {
        val short = minOf(w, h)
        val bw = (box[2] - box[0]) * w; val bh = (box[3] - box[1]) * h
        val size = maxOf(bw, bh)
        if (size > FAR_BOX * short) return null
        val side = (size * MARGIN).coerceAtLeast(MIN_SIDE * short).toInt().coerceAtMost(short)
        if (last != null) {
            val inner = last[2] * 0.2f
            val inside = box[0] * w >= last[0] + inner && box[2] * w <= last[0] + last[2] - inner &&
                box[1] * h >= last[1] + inner && box[3] * h <= last[1] + last[2] - inner
            if (inside && size * MARGIN <= last[2] * 1.3f) return last
        }
        val cx = (box[0] + box[2]) / 2 * w; val cy = (box[1] + box[3]) / 2 * h
        return intArrayOf((cx - side / 2).toInt().coerceIn(0, w - side), (cy - side / 2).toInt().coerceIn(0, h - side), side)
    }
}
