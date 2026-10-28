package com.metavitae.wethands

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/**
 * Paused (founder, Oct 27): the compass star's rays come out of the front camera's hole, the hole itself being the star's
 * middle ("not to go over it, as rays coming out of it"), so Handloft's eye shows it is still on whatever app is open.
 * Drawn centred in this square view; [hole] = the hole's radius in pixels. Long rays N/E/S/W, short ones between, each a
 * white and a sky half with the navy rim of the logo.
 */
class HoleRays(c: Context, private val hole: Float) : View(c) {
    private val navy = Color.rgb(11, 42, 74); private val sky = Color.rgb(91, 180, 229)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; color = navy }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r0 = hole * 1.15f                         // rays start just outside the hole
        val long = width / 2f * 0.92f; val short = r0 + (long - r0) * 0.55f
        val half = hole * 0.42f                       // half the width of a ray at its foot
        rim.strokeWidth = hole * 0.16f
        for (i in 0 until 8) {
            val a = Math.toRadians(-90.0 + i * 45.0)
            val tip = if (i % 2 == 0) long else short
            val ux = cos(a).toFloat(); val uy = sin(a).toFloat()   // along the ray
            val nx = -uy; val ny = ux                              // across it
            val fx = cx + ux * r0; val fy = cy + uy * r0; val tx = cx + ux * tip; val ty = cy + uy * tip
            val left = Path().apply { moveTo(fx, fy); lineTo(fx + nx * half, fy + ny * half); lineTo(tx, ty); close() }
            val right = Path().apply { moveTo(fx, fy); lineTo(fx - nx * half, fy - ny * half); lineTo(tx, ty); close() }
            val whole = Path().apply { moveTo(fx + nx * half, fy + ny * half); lineTo(tx, ty); lineTo(fx - nx * half, fy - ny * half); close() }
            canvas.drawPath(whole, rim)
            fill.color = Color.WHITE; canvas.drawPath(left, fill)
            fill.color = sky; canvas.drawPath(right, fill)
        }
    }
}
