package com.metavitae.wethands

import android.Manifest
import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.view.View
import android.webkit.WebView
import androidx.activity.ComponentActivity
import org.json.JSONObject

/**
 * Home and setup (the Oct 24 makeover): Chat's board "Home and setup" drawn as it is on the board (assets/home/index.html,
 * the board's own layout and values, Jost bundled, offline) and wired to the app through "HL": the boarding pass with the
 * three gates, then the flight deck with the compass dial (resting, in flight, asleep). The old Lab screen was removed Dec 20 (founder: no longer needed).
 */
class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    private val setup by lazy { getSharedPreferences("setup", MODE_PRIVATE) }
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cream = Color.rgb(241, 230, 201)
        @Suppress("DEPRECATION") run { window.statusBarColor = cream; window.navigationBarColor = cream }
        val web = WebView(this).also { this@MainActivity.web = it }.apply {
            setBackgroundColor(cream)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            // the board's sizes exactly, whatever the phone's font size (the POCO's 1.17 made every line bigger than the board)
            settings.textZoom = 100
            isVerticalScrollBarEnabled = false
            addJavascriptInterface(Bridge(), "HL")
            loadUrl("file:///android_asset/home/index.html")
        }
        setContentView(web); web?.let { clearOfBars(it) }
        // dark icons on the cream bars (only once the window has its view: before that it crashed, v0.17)
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        if (savedInstanceState == null) {
            // Order (founder, Oct 28): opening > invite code (tester build) > boarding pass > safety card > in flight.
            // The safety card opens from START WATCHING the first time, once the boarding pass is done.
            if (BuildConfig.TESTER && Tester.code(this).isEmpty()) startActivity(Intent(this, GateActivity::class.java))
            // The opening plays every time Handloft is opened (not when it only comes back from the background).
            startActivity(Intent(this, OpeningActivity::class.java))
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }

    /** What the Home page reads (every half second) and the buttons it presses. */
    inner class Bridge {
        @JavascriptInterface fun state(): String {
            val s = HandService.instance
            val listed = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains("$packageName/")
            return JSONObject()
                .put("cam", checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                .put("acc", s != null)
                .put("accListed", listed)
                .put("boarded", setup.getBoolean("boarded", false))
                // Gate 2 disclosure (Dec 20, Play): I AGREE before OPEN SETTINGS; anyone with Accessibility already on is past it
                .put("accAgreed", setup.getBoolean("accAgreed", false) || s != null || listed)
                .put("play", BuildConfig.PLAY)
                .put("full", Full.bought(this@MainActivity)).put("fullDays", Full.days(this@MainActivity)).put("price", Shop.price ?: "")
                // Play app: phones differ in what they report here, so having opened App info counts too (never a dead end)
                .put("keep", getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) || BuildConfig.PLAY && setup.getBoolean("keepOpened", false))
                .put("callSeen", setup.getBoolean("callSeen", false))
                // QUICK WAY BACK (Dec 20): set up = Handloft named in a shortcut setting Android lets us read, or its OPEN SETTINGS tapped
                .put("quickBack", shortcutSet())   // only the real volume-key shortcut clears Gate 6 (Dec 20: the on-screen icon had cleared it)
                .put("widget", AppWidgetManager.getInstance(this@MainActivity).getAppWidgetIds(ComponentName(this@MainActivity, StarWidget::class.java)).isNotEmpty())
                .put("consented", Tester.consented(this@MainActivity))
                .put("appName", getString(R.string.app_name))
                .put("running", s?.running == true)
                .put("asleep", s?.asleep == true)
                .put("calm", prefs.getBoolean("calm", false))
                .put("sounds", prefs.getBoolean("sounds", true))
                .put("winks", prefs.getBoolean("winks", false) && prefs.getString("winkCal", null) != null)
                .put("winkTaught", prefs.getString("winkCal", null) != null)
                .put("hand", prefs.getString("hand", "") ?: "")
                .put("callName", callName())
                .put("choosing", (s?.choosingUntil ?: 0L) > android.os.SystemClock.uptimeMillis())
                // a generic name saved before v0.10 ("Cast Receiver") is not a TV: shown as none
                // tester build (VIP Circle): no self-test or lab; report buttons; a newer version waiting; code switched off
                .put("tester", BuildConfig.TESTER)
                .put("newer", BuildConfig.TESTER && Tester.newer(this@MainActivity))
                .put("off", BuildConfig.TESTER && Tester.off(this@MainActivity))
                .put("lastReport", Tester.lastSentAt(this@MainActivity))
                .put("days", Tester.testDays(this@MainActivity)).put("dealDays", Tester.DEAL_DAYS)
                .put("daysLeft", Tester.daysLeft(this@MainActivity)).put("testedToday", Tester.testedToday(this@MainActivity))
                .put("thoughts", Tester.thoughtsSent(this@MainActivity))
                .put("practiced", PracticeActivity.done(this@MainActivity).size).put("practiceBasics", PracticeActivity.BASICS).put("practiceAll", PracticeActivity.ALL)
                .put("tv", getSharedPreferences("cast", Context.MODE_PRIVATE).getString("tv", null)
                    ?.takeIf { n -> Caster.GENERIC.none { n.equals(it, ignoreCase = true) } } ?: JSONObject.NULL)
                .toString()
        }
        @JavascriptInterface fun allowCamera() = runOnUiThread {
            requestPermissions(arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Opening an app's own Accessibility switch is reserved for system apps, so: the list, with this app's row
        // highlighted where the phone supports it (Pixel-style settings), so a tester is less likely to pick the wrong app.
        @JavascriptInterface fun openAccessibility() = runOnUiThread {
            val key = ComponentName(this@MainActivity, HandService::class.java).flattenToString()
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", key)
                .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })) }
        }
        @JavascriptInterface fun appInfo() = go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        @JavascriptInterface fun keepRunning() = if (BuildConfig.PLAY) { setup.edit().putBoolean("keepOpened", true).apply(); appInfo() }
            else go(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        @JavascriptInterface fun boarded() { setup.edit().putBoolean("boarded", true).apply() }
        @JavascriptInterface fun accAgree() { setup.edit().putBoolean("accAgreed", true).apply() }
        @JavascriptInterface fun quickBack() { setup.edit().putBoolean("quickBack", true).apply(); openAccessibility() }
        /** START WATCHING the first time: the safety card first (it marks itself seen), then the star waits on the flight deck. */
        @JavascriptInterface fun firstFlight(): Boolean {
            if (TutorialActivity.seen(this@MainActivity)) return false
            go(Intent(this@MainActivity, TutorialActivity::class.java)); return true
        }
        /** PAUSE BUTTON: Android's own "add widget" box puts the star on the home screen (where the launcher allows it). */
        @JavascriptInterface fun addWidget() = runOnUiThread {
            val m = AppWidgetManager.getInstance(this@MainActivity)
            if (m.isRequestPinAppWidgetSupported) m.requestPinAppWidget(ComponentName(this@MainActivity, StarWidget::class.java), null, null)
        }
        /** REPORTS (tester build): I AGREE / No thanks, now on the boarding pass. No thanks closes the app, nothing sent. */
        @JavascriptInterface fun agree() { Tester.agree(this@MainActivity) }
        /** UPDATE on NEW VERSION (tester build): download the new Handloft Test and open Android's installer. */
        @JavascriptInterface fun update() = runOnUiThread { if (BuildConfig.TESTER) Updater.start(this@MainActivity) { say -> web?.evaluateJavascript("updateSaid(" + JSONObject.quote(say) + ")", null) } }
        @JavascriptInterface fun noThanks() = runOnUiThread { finishAffinity() }
        @JavascriptInterface fun toggle() = runOnUiThread {
            val s = HandService.instance ?: return@runOnUiThread
            if (s.running) s.stopTracking() else if (Tester.allowed(this@MainActivity)) s.startTracking()
        }
        @JavascriptInterface fun setCalm(on: Boolean) { prefs.edit().putBoolean("calm", on).apply() }
        @JavascriptInterface fun setSounds(on: Boolean) { prefs.edit().putBoolean("sounds", on).apply() }
        /** WINKS (Dec 1, founder): off until taught; turning it on the first time opens the teach step, which turns it on */
        @JavascriptInterface fun setWinks(on: Boolean) {
            if (on && prefs.getString("winkCal", null) == null) { teachWink(); return }
            prefs.edit().putBoolean("winks", on).apply(); HandService.instance?.loadWinks()
        }
        @JavascriptInterface fun teachWink() = go(Intent(this@MainActivity, TeachWinkActivity::class.java))
        /** Your hand: watching starts if it was off, then the next hand held up alone becomes the chosen one (10 s to do it). */
        @JavascriptInterface fun chooseHand() = runOnUiThread { val s = HandService.instance ?: return@runOnUiThread; if (!s.running) s.startTracking(); s.chooseHand() }
        @JavascriptInterface fun swapHands() { HandService.instance?.swapHands() }
        @JavascriptInterface fun safetyCard() = go(Intent(this@MainActivity, TutorialActivity::class.java))
        @JavascriptInterface fun cast() = go(Intent(Settings.ACTION_CAST_SETTINGS))
        // since v0.74 testers have it too: their daily test (founder, Oct 30)
        @JavascriptInterface fun selfTest() = go(Intent(this@MainActivity, TestActivity::class.java))
        @JavascriptInterface fun practice() = go(Intent(this@MainActivity, PracticeActivity::class.java))
        /** MY SIGNS is in the paid part: after the free days it opens FULL HANDLOFT instead. */
        @JavascriptInterface fun mySigns() = go(Intent(this@MainActivity, if (Full.open(this@MainActivity)) MySignsActivity::class.java else FullActivity::class.java))
        @JavascriptInterface fun full() = go(Intent(this@MainActivity, FullActivity::class.java))
        /** CALL APP (founder, Oct 27: chosen in Settings, not MY SIGNS): the same "Which app?" list, opened on its own. */
        @JavascriptInterface fun callApp() {
            setup.edit().putBoolean("callSeen", true).apply()
            go(Intent(this@MainActivity, MySignsActivity::class.java).putExtra(MySignsActivity.CALL_ONLY, true))
        }
        /** TELL US WHAT YOU THINK (tester build): the page hears back through reportDone(true/false). */
        @JavascriptInterface fun feedback(text: String) = runOnUiThread { Tester.send(this@MainActivity, "feedback", text) { ok -> answer(ok) } }
        private fun go(i: Intent) = runOnUiThread { runCatching { startActivity(i) } }
    }

    private fun answer(ok: Boolean) { web?.evaluateJavascript("reportDone($ok)", null) }

    /** Handloft named in the volume-key shortcut, the Accessibility button or the Quick Settings shortcuts. Some phones
     *  refuse to let apps read these settings: then only the tapped OPEN SETTINGS counts. */
    // the volume-key shortcut only: the "Accessibility button" puts an icon on screen instead (founder, POCO, Dec 20)
    private fun shortcutSet(): Boolean = listOf("accessibility_shortcut_target_service")
        .any { k -> runCatching { Settings.Secure.getString(contentResolver, k) ?: "" }.getOrDefault("").contains("$packageName/") }

    private fun callName(): String = when (val c = Signs.of(this).call()) {
        Signs.CALL_PHONE -> Lang.t("Phone", "Teléfono"); Signs.CALL_CONTACTS -> Lang.t("Contacts", "Contactos"); Signs.CALL_RULE -> Lang.t("WhatsApp, or contacts", "WhatsApp, o contactos")
        else -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(c, 0)).toString() }.getOrDefault(c)
    }

    /**
     * POCO, Oct 27: back from the safety card (READY FOR DEPARTURE), Home stayed a blank grey: its page was loaded but
     * still thought it was hidden, so it never drew. Coming to the front, the page is told again that it is on screen.
     */
    override fun onResume() {
        super.onResume()
        SelfOn.ensure(this)   // Nov 20: opening Handloft puts its Accessibility back on (only after the one-time adb grant)
        web?.let { w -> w.onResume(); w.visibility = View.INVISIBLE; w.post { w.visibility = View.VISIBLE; w.invalidate() } }
        Shop.refresh(this)    // Play app: the price, and a purchase made on another phone
        Tester.maybeDaily(this)
        Tester.checkLatest(this)
        Tester.countDays(this)
    }
}
