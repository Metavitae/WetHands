package com.metavitae.wethands

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity

/** Three steps (camera, accessibility, start) and three practice targets to tap with the victory sign. */
class MainActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var camStep: TextView
    private lateinit var camBtn: Button
    private lateinit var accStep: TextView
    private lateinit var startBtn: Button
    private lateinit var live: TextView
    private val hits = IntArray(3)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 80, 40, 40); setBackgroundColor(Color.rgb(16, 20, 24)) }
        fun text(s: String, size: Float = 16f) = TextView(this).apply { text = s; textSize = size; setTextColor(Color.WHITE); setPadding(0, 16, 0, 8) }
        fun button(s: String, go: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { go() } }

        col.addView(text("Wet Hands: app control test", 22f))
        col.addView(text("Point with your index finger to move the dot. Make the victory sign and hold it a moment to tap where the dot is. Pause or resume from the Wet Hands button in the quick-settings pull-down. Pinch (thumb on index tip) and move up, down or sideways = one page that way; open the pinch before the next. Open hand held 1.5 s = Back, thumbs-up held = Home, three fingers held 1.5 s = cast to the TV (again = stop). Works over other apps too.", 14f))

        camStep = text(""); col.addView(camStep)
        camBtn = button("Allow camera") { requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS), 1) }
        col.addView(camBtn)

        accStep = text(""); col.addView(accStep)
        col.addView(button("Open Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })

        startBtn = button("Start") {
            val s = HandService.instance ?: return@button
            if (s.running) s.stopTracking() else s.startTracking()
            refresh()
        }
        col.addView(startBtn)

        live = text("", 13f).apply { setTextColor(Color.rgb(170, 190, 200)) }
        col.addView(live)

        col.addView(text("Practice: tap these with the victory sign", 14f))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("A", "B", "C").forEachIndexed { i, name ->
            row.addView(Button(this).apply {
                text = name; textSize = 28f
                setOnClickListener { hits[i]++; text = "$name ${hits[i]}"; setBackgroundColor(Color.rgb(40, 160, 90)) }
            }, LinearLayout.LayoutParams(0, 260, 1f).apply { setMargins(12, 12, 12, 12) })
        }
        col.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(col)
    }

    override fun onResume() { super.onResume(); tick() }
    override fun onPause() { super.onPause(); ui.removeCallbacksAndMessages(null) }

    private fun tick() { refresh(); ui.postDelayed({ tick() }, 300) }

    private fun refresh() {
        val cam = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        camStep.text = if (cam) "1. Camera: allowed ✓" else "1. Camera: not allowed yet"
        camBtn.isEnabled = !cam
        val s = HandService.instance
        accStep.text = if (s != null) "2. Accessibility: Wet Hands is on ✓"
            else "2. Accessibility: off. Open the settings, find Wet Hands (under Installed or Downloaded apps) and turn it on."
        startBtn.isEnabled = cam && s != null
        startBtn.text = if (s?.running == true) "Stop" else "3. Start"
        live.text = if (s?.running == true) {
            val pct = if (s.frames == 0) 0 else 100 * s.handFrames / s.frames
            "Pictures: ${s.frames}   hand seen: $pct%   too close: ${s.tooClose}   size: ${"%.2f".format(s.lastSize)}   now: ${s.gesture}   taps: ${s.taps}   back/home: ${s.buttons}   (${s.delegate})" +
                if (s.lastError.isNotEmpty()) "\nProblem: ${s.lastError}" else ""
        } else ""
    }
}
