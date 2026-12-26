package com.metavitae.wethands

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A locked sign's card, over any app, big enough to read from away (founder, Dec 26: Android's own small message was
 * readable at arm's length only). Sizes in dp, so the phone's font size cannot break it. It never takes a touch.
 */
object LockedCard {
    private const val SHOW_MS = 2600L
    private var card: View? = null

    fun show(s: AccessibilityService, action: String) {
        val wm = s.getSystemService(WindowManager::class.java)
        hide(wm)   // the newest sign's card, never two
        val d = s.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun jost(w: Int) = runCatching {
            Typeface.Builder(s.assets, "home/jost.ttf").setFontVariationSettings("'wght' $w").build()
        }.getOrNull() ?: Typeface.SANS_SERIF
        fun line(text: String, max: Int, min: Int, high: Int, w: Int, col: Int) = TextView(s).apply {
            this.text = text; typeface = jost(w); setTextColor(col); gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = false
            setAutoSizeTextTypeUniformWithConfiguration(min, max, 1, TypedValue.COMPLEX_UNIT_DIP)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(high))
        }
        val (en, es) = Full.lockedText(action)
        val v = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(16), px(18), px(16))
            background = GradientDrawable().apply { setColor(Color.rgb(11, 42, 74)); cornerRadius = 22 * d; setStroke(px(3), Color.rgb(91, 180, 229)) }
            addView(line(Lang.t(en, es), 52, 24, 62, 700, Color.rgb(255, 138, 61)))
            addView(line(Lang.t("Part of full Handloft", "Parte de Handloft completo"), 28, 16, 38, 500, Color.rgb(241, 230, 201)))
        }
        val lp = WindowManager.LayoutParams(minOf(s.resources.displayMetrics.widthPixels - px(32), px(420)), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = px(96)
        }
        if (runCatching { wm.addView(v, lp) }.isFailure) return
        card = v
        v.postDelayed({ if (card === v) hide(wm) }, SHOW_MS)
    }

    private fun hide(wm: WindowManager) { card?.let { runCatching { wm.removeView(it) } }; card = null }
}
