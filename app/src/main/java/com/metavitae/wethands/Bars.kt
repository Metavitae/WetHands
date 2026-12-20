package com.metavitae.wethands

import android.app.Activity
import android.view.View
import android.view.WindowInsets

/**
 * Android 15+ apps that target API 35 or newer are drawn edge to edge, under the clock and the navigation bar, with no way
 * out (Dec 20: the Play build targets API 36, Google's rule). This keeps a screen's content clear of those bars by padding
 * it. Builds that still target 34 are not drawn edge to edge, so nothing changes for them.
 */
fun Activity.clearOfBars(v: View) {
    if (applicationInfo.targetSdkVersion < 35) return
    v.setOnApplyWindowInsetsListener { view, ins ->
        val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        view.setPadding(b.left, b.top, b.right, b.bottom)
        ins
    }
    v.requestApplyInsets()
}
