package com.metavitae.wethands

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.WindowInsets

/**
 * Android 15+ apps that target API 35 or newer are drawn edge to edge, under the clock and the navigation bar, with no way
 * out (Dec 20: the Play build targets API 36, Google's rule). This keeps a screen's content clear of those bars.
 * The padding goes on the screen's frame around the view, not on the view: a web view ignores its own padding and drew
 * under both bars (POCO, Play 0.90). The frame takes the page's colour (the pages' cream, or the view's own colour).
 * Builds that still target 34 are not drawn edge to edge, so nothing changes for them.
 */
fun Activity.clearOfBars(v: View) {
    if (applicationInfo.targetSdkVersion < 35) return
    val frame = (v.parent as? View) ?: v
    frame.setBackgroundColor((v.background as? ColorDrawable)?.color ?: CREAM)
    frame.setOnApplyWindowInsetsListener { f, ins ->
        val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        f.setPadding(b.left, b.top, b.right, b.bottom)
        ins
    }
    frame.requestApplyInsets()
}

private val CREAM = Color.rgb(0xF1, 0xE6, 0xC9)
