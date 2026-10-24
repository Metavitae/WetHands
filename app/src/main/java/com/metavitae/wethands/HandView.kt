package com.metavitae.wethands

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * Test-phone only (app setting "handview", off by default, switched over adb): a small corner picture of the hand as
 * the tracker sees it (the 21 points joined up, mirrored like a mirror), with the sign it read and the victory angle.
 * The screen recording then shows the hand, so a false command can be traced to the shape that caused it.
 * No camera picture is shown or kept.
 */
class HandView(c: Context) : View(c) {
    private val bones = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 4, 0 to 5, 5 to 6, 6 to 7, 7 to 8, 5 to 9, 9 to 10, 10 to 11, 11 to 12,
        9 to 13, 13 to 14, 14 to 15, 15 to 16, 13 to 17, 0 to 17, 17 to 18, 18 to 19, 19 to 20)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF8A3D") }
    private val bg = Paint().apply { color = Color.argb(150, 11, 42, 74) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13f * resources.displayMetrics.density }
    @Volatile private var hand: List<P>? = null
    @Volatile private var label = ""

    fun set(lm: List<P>?, what: String) { hand = lm; label = what; postInvalidate() }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        canvas.drawText(label, 8f, height - 10f, text)
        val lm = hand ?: return
        val w = width.toFloat(); val h = height - text.textSize - 14f
        fun px(p: P) = (1 - p.x) * w
        fun py(p: P) = p.y * h
        for ((a, b) in bones) canvas.drawLine(px(lm[a]), py(lm[a]), px(lm[b]), py(lm[b]), line)
        for (p in lm) canvas.drawCircle(px(p), py(p), 5f, dot)
    }
}
