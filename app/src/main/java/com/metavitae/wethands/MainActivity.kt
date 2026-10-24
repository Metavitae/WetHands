package com.metavitae.wethands

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * Setup for a fresh start on any phone (founder, Oct 23: "set it all up for a fresh start on any device"):
 * each step shows whether it is done and has the button that does it. Then the sign list, casting, the self-test.
 */
class MainActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var camStep: TextView
    private lateinit var camBtn: Button
    private lateinit var accStep: TextView
    private lateinit var tileBtn: Button
    private lateinit var startBtn: Button
    private lateinit var castStep: TextView
    private lateinit var live: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 80, 40, 80) }
        fun text(s: String, size: Float = 16f) = TextView(this).apply { text = s; textSize = size; setTextColor(Color.WHITE); setPadding(0, 20, 0, 8) }
        fun head(s: String) = text(s, 19f).apply { setTextColor(Color.rgb(255, 220, 120)); setPadding(0, 40, 0, 4) }
        fun button(s: String, go: (View) -> Unit) = Button(this).apply { text = s; isAllCaps = false; setOnClickListener { go(it) } }

        col.addView(text("Handloft", 24f))
        col.addView(text("Use your phone from a distance with hand signs. The phone stands up, its front camera watches your hand, the star follows your finger.", 14f))
        col.addView(button("Safety card (how to use)") { startActivity(Intent(this, TutorialActivity::class.java)) })

        col.addView(head("Set up (once per phone)"))
        camStep = text(""); col.addView(camStep)
        camBtn = button("Allow camera and notifications") { requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS), 1) }
        col.addView(camBtn)

        accStep = text(""); col.addView(accStep)
        col.addView(button("Open Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        col.addView(text("If it says \"Restricted setting\": tap the button below, then the ⋮ menu at the top right, then \"Allow restricted settings\", and try again.", 13f))
        col.addView(button("Open Handloft app info") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })

        col.addView(text("Xiaomi and POCO phones close apps in the background, and then Android switches Accessibility off for safety. To keep Handloft on: tap the button below and choose Allow. Also: Handloft app info > Battery saver > No restrictions, and turn on Autostart.", 13f))
        col.addView(button("Let Handloft keep running") {
            runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
        })

        col.addView(text("3. The on/off button in the quick-settings pull-down (swipe down from the top). Tap it to switch between Watching and Paused.", 16f))
        tileBtn = button("Add the Handloft button to quick settings") { addTile() }
        col.addView(tileBtn)

        startBtn = button("Start") {
            val s = HandService.instance ?: return@button
            if (s.running) s.stopTracking() else s.startTracking()
            refresh()
        }
        col.addView(startBtn)
        live = text("", 13f).apply { setTextColor(Color.rgb(170, 190, 200)) }
        col.addView(live)

        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        fun calmLabel() = "Calm mode (no motion): " + (if (prefs.getBoolean("calm", false)) "ON" else "OFF")
        col.addView(button(calmLabel()) {
            prefs.edit().putBoolean("calm", !prefs.getBoolean("calm", false)).apply()
            (it as? Button)?.text = calmLabel()
        })
        col.addView(text("The star that follows your finger turns, leans and makes a small flourish for each sign. Calm mode keeps it still. It also follows the phone's \"Remove animations\" setting.", 13f))

        col.addView(head("Signs"))
        col.addView(text(
            "• Point with your index finger: the star follows.\n" +
            "• Victory sign, held a moment: tap under the centre of the star.\n" +
            "• OK ring (thumb and index tips touching, other three fingers up) and move up, down, left or right: one page that way. Open the ring before the next. The star stays where it was.\n" +
            "• Open hand held 1.5 s: Back.\n" +
            "• Thumbs-up held: Home.\n" +
            "• Three fingers (index, middle, ring) held 1.5 s: cast to the TV. Again: stop casting.\n" +
            "• Fist held 2 s: pause. Handloft sleeps (nothing happens) and the star dims. The same fist held 2 s wakes it.\n" +
            "• A quick fist does nothing. Keep your hand 30 to 60 cm from the phone.", 15f))

        col.addView(head("Cast to a TV (Roku, LG and most others)"))
        castStep = text(""); col.addView(castStep)
        col.addView(text("First time: on a Roku TV turn on Settings > System > Screen mirroring > Always allow (LG needs nothing). " +
            "Then tap the button below and pick your TV on the phone's Cast screen; if the list is empty, open the ⋮ menu there and turn on wireless display. " +
            "After that, three fingers does it for you.", 13f))
        col.addView(button("Open the phone's Cast screen") { runCatching { startActivity(Intent(Settings.ACTION_CAST_SETTINGS)) } })

        col.addView(head("Self-test"))
        col.addView(text("Using Handloft normally is NOT the test: the test only runs when you press the button below. " +
            "16 short steps, about 3 minutes a round, done alone: the screen says what to do and checks it. Nothing is really tapped while it runs. " +
            "Results are kept on the phone: afterwards tell Claude \"read the self-test\".", 14f))
        col.addView(button("Start the self-test") { startActivity(Intent(this, TestActivity::class.java)) })

        col.addView(head("Good to know"))
        col.addView(text("• Pause Handloft (quick-settings button) before using the phone with your fingers.\n" +
            "• YouTube may keep its buttons on the video while Handloft is on: in YouTube, profile picture > Settings (gear) > Accessibility > turn off Accessibility player.\n" +
            "• Handloft reads the screen only to find your TV on the Cast screen. The camera picture never leaves the phone.", 13f))

        setContentView(ScrollView(this).apply { setBackgroundColor(Color.rgb(16, 20, 24)); addView(col) })
        // First time on this phone: the how-to-use pictures open by themselves.
        if (savedInstanceState == null && !TutorialActivity.seen(this)) startActivity(Intent(this, TutorialActivity::class.java))
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) {
            tileBtn.text = "Swipe down twice, tap the pencil (edit), drag Handloft into your buttons"
            return
        }
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, ToggleTile::class.java), "Handloft", Icon.createWithResource(this, R.drawable.ic_tile_star), mainExecutor
        ) { result ->
            getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("tile", result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED).apply()
            refresh()
        }
    }

    override fun onResume() { super.onResume(); tick() }
    override fun onPause() { super.onPause(); ui.removeCallbacksAndMessages(null) }

    private fun tick() { refresh(); ui.postDelayed({ tick() }, 500) }

    private fun refresh() {
        val cam = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        camStep.text = if (cam) "1. Camera: allowed ✓" else "1. Camera: not allowed yet. Tap the button and choose \"While using the app\"."
        camBtn.isEnabled = !cam
        val s = HandService.instance
        val listed = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains("$packageName/")
        accStep.text = if (s != null) "2. Accessibility: Handloft is on ✓"
            else if (listed) "2. Accessibility: the phone switched Handloft off after closing it. Tap the button, then Handloft, turn it OFF and ON again. Then see the battery button below so it stays on."
            else "2. Accessibility: off. Tap the button, then \"Downloaded apps\" (or \"Installed apps\"), then Handloft, turn it on, then Allow."
        val tile = getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("tile", false)
        tileBtn.text = if (tile) "Quick-settings button added ✓" else tileBtn.text.toString().takeIf { it.startsWith("Swipe") } ?: "Add the Handloft button to quick settings"
        startBtn.isEnabled = cam && s != null
        startBtn.text = if (s?.running == true) "Pause (stop watching)" else "Start watching"
        val tv = getSharedPreferences("cast", Context.MODE_PRIVATE).getString("tv", null)
        castStep.text = if (tv != null) "TV remembered: $tv ✓" else "No TV remembered yet."
        live.text = if (s?.running == true) {
            val pct = if (s.frames == 0) 0 else 100 * s.handFrames / s.frames
            "Watching. Hand seen: $pct%   now: ${s.gesture}   size: ${"%.2f".format(s.lastSize)}   taps: ${s.taps}   (${s.delegate})" +
                if (s.lastError.isNotEmpty()) "\nProblem: ${s.lastError}" else ""
        } else ""
    }
}
