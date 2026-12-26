package com.metavitae.wethands

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity
import org.json.JSONObject

/**
 * TEACH YOUR WINK (Dec 1 2026, founder): WINKS on Home is off until this has run once. Four short steps, all while pointing
 * (the face is only ever read while the hand in charge points): eyes open pointing at the top, eyes open pointing at the
 * bottom, then one eye winks 3 times, then the other eye 3 times. The result is kept per phone ("winkCal") and WINKS turns on.
 * Nothing is tapped while this screen is open. The page is assets/teach/index.html; the rules are [WinkTeach] in Face.kt.
 */
class TeachWinkActivity : ComponentActivity() {
    private lateinit var web: WebView
    private val teach = WinkTeach()
    private val ui = Handler(Looper.getMainLooper())
    private var lastReadAt = 0L
    private var saved = false
    // Dec 1 (POCO 23:00, 3 minutes stuck, nothing in the log): each step and every 10 s of trying go to taps.csv
    private var lastMissAt = 0L; private var misses = 0; private var reads = 0; private var stepAt = SystemClock.uptimeMillis(); private var lastReport = SystemClock.uptimeMillis()
    private fun note(t: String) = HandService.instance?.note("wink teach", t)
    private fun logStep(was: WinkTeach.Step) {
        val now = SystemClock.uptimeMillis()
        note("step ${was.name.lowercase()} done in %.1f s, %d face pictures, %d with no face".format(java.util.Locale.US, (now - stepAt) / 1000f, reads, misses))
        stepAt = now; reads = 0; misses = 0
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val cream = Color.rgb(241, 230, 201)
        @Suppress("DEPRECATION") run { window.statusBarColor = cream; window.navigationBarColor = cream }
        web = WebView(this).apply {
            setBackgroundColor(cream)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.textZoom = 100
            addJavascriptInterface(Bridge(), "TW")
            loadUrl("file:///android_asset/teach/index.html")
        }
        setContentView(web); clearOfBars(web)
    }

    override fun onResume() {
        super.onResume()
        val s = HandService.instance
        note("opened on step ${teach.step.name.lowercase()}")
        // once taught, the face goes back to Handloft: a wink then taps DONE like any button (founder, Dec 20: DONE took no wink)
        if (s != null && teach.step != WinkTeach.Step.DONE) {
            if (!s.running) s.startTracking()
            s.faceSink = { r, x, y -> val now = SystemClock.uptimeMillis()
                if (r == null) { lastMissAt = now; misses++ }
                else { lastReadAt = now; reads++; val was = teach.onTarget; val stepWas = teach.step
                    if (teach.feed(r, y, x, now)) { push(); if (teach.step != stepWas) logStep(stepWas); if (teach.step == WinkTeach.Step.DONE) save() }
                    else if (was != teach.onTarget) push() } }
        }
        ui.post(tick)
    }
    override fun onPause() {
        super.onPause()
        HandService.instance?.faceSink = null
        ui.removeCallbacks(tick)
    }

    private val tick = object : Runnable { override fun run() {
        push()
        val now = SystemClock.uptimeMillis()
        if (!saved && now - lastReport > 10_000) { lastReport = now
            note("still on step ${teach.step.name.lowercase()} after %.0f s: %d face pictures, %d with no face, star on the circle: %s".format(java.util.Locale.US, (now - stepAt) / 1000f, reads, misses, teach.onTarget)) }
        ui.postDelayed(this, 700) } }

    private fun save() {
        if (saved) return
        val c = teach.result ?: return
        saved = true
        HandService.instance?.faceSink = null   // winks work right away, DONE included (Dec 20)
        getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("winkCal", c.save()).putBoolean("winks", true).apply()
        HandService.instance?.let { it.loadWinks(); it.note("wink taught", "open top L %.3f R %.3f, bottom L %.3f R %.3f; wink L %.3f (other %.3f), wink R %.3f (other %.3f)".format(
            java.util.Locale.US, c.topL, c.topR, c.botL, c.botR, c.winkLL, c.winkLR, c.winkRR, c.winkRL)) }
    }

    private fun push() {
        val s = HandService.instance
        val now0 = SystemClock.uptimeMillis()
        val noFace = now0 - lastReadAt > 2500
        // pointing (the face is being looked for) but the camera finds no face: the hand is probably in front of it
        val faceHidden = now0 - lastMissAt < 1500 && now0 - lastReadAt > 1500
        val st = teach.step
        val n = when (st) { WinkTeach.Step.TOP -> 1; WinkTeach.Step.BOTTOM -> 2; WinkTeach.Step.EYE_A -> 3; WinkTeach.Step.EYE_B -> 4; WinkTeach.Step.DONE -> 4 }
        val say = when (st) {
            WinkTeach.Step.TOP -> Lang.t("Point at the orange circle at the top and hold. Eyes open. No tapping.", "Apunta al círculo naranja de arriba y quédate. Ojos abiertos. Sin hacer clic.")
            WinkTeach.Step.BOTTOM -> Lang.t("Now point at the circle at the bottom and hold. Eyes open. No tapping.", "Ahora apunta al círculo de abajo y quédate. Ojos abiertos. Sin hacer clic.")
            WinkTeach.Step.EYE_A -> Lang.t("Keep pointing. Wink one eye, 3 times.", "Sigue apuntando. Guiña un ojo, 3 veces.")
            WinkTeach.Step.EYE_B -> Lang.t("Now the other eye, 3 times.", "Ahora el otro ojo, 3 veces.")
            WinkTeach.Step.DONE -> Lang.t("Winks are on.", "Los guiños están activados.")
        }
        val hint = when {
            st == WinkTeach.Step.DONE -> Lang.t("Point, then wink: it taps where the star is. Switch WINKS off on Home any time.", "Apunta y guiña: hace clic donde está la estrella. Apaga GUIÑOS en Inicio cuando quieras.")
            s == null -> Lang.t("Handloft isn't running. Turn it on in Accessibility first.", "Handloft no está activo. Actívalo primero en Accesibilidad.")
            faceHidden -> Lang.t("Hold your hand a bit further from the phone, so the camera sees your face.", "Aleja un poco la mano del teléfono, para que la cámara vea tu cara.")
            noFace -> Lang.t("Point with your hand so the star shows. Your face is only read while you point.", "Apunta con la mano para que salga la estrella. Tu cara solo se lee mientras apuntas.")
            st == WinkTeach.Step.EYE_B && SystemClock.uptimeMillis() < teach.pauseUntil -> Lang.t("Good. Now the other eye.", "Bien. Ahora el otro ojo.")
            st == WinkTeach.Step.EYE_A || st == WinkTeach.Step.EYE_B -> Lang.t("Close one eye firmly, then open it. Keep the other eye open.", "Cierra bien un ojo y ábrelo. El otro, abierto.")
            SystemClock.uptimeMillis() < teach.pauseUntil -> Lang.t("Good.", "Bien.")
            teach.onTarget -> Lang.t("That's it. Hold the star there, looking at the circle.", "Eso es. Deja la estrella ahí, mirando el círculo.")
            else -> Lang.t("Don't tap. Point at the circle and hold still.", "No piques. Apunta al círculo y quédate quieto.")
        }
        val need = if (st == WinkTeach.Step.TOP || st == WinkTeach.Step.BOTTOM) 4 else WinkTeach.NEED_WINKS
        val count = if (st == WinkTeach.Step.TOP || st == WinkTeach.Step.BOTTOM) teach.count * 4 / WinkTeach.NEED_OPEN else teach.count
        // during the "Good." pause the circle stays where it was a moment longer
        val paused = SystemClock.uptimeMillis() < teach.pauseUntil
        val sy = when (st) { WinkTeach.Step.TOP -> WinkTeach.TOP_Y; WinkTeach.Step.BOTTOM -> if (paused) WinkTeach.TOP_Y else WinkTeach.BOTTOM_Y; WinkTeach.Step.EYE_A -> if (paused) WinkTeach.BOTTOM_Y else 0.62f; else -> 0.62f }
        // the circle is drawn exactly where the step looks for the star: a share of the whole SCREEN, turned into the page's own height
        val loc = IntArray(2); web.getLocationOnScreen(loc)
        val scrH = (s?.screenH ?: 0).takeIf { it > 1 } ?: resources.displayMetrics.heightPixels
        val y: Any = if (st == WinkTeach.Step.DONE) JSONObject.NULL else ((sy * scrH - loc[1]) / web.height.coerceAtLeast(1)).toDouble().coerceIn(0.03, 0.97)
        val j = JSONObject().put("title", Lang.t("TEACH YOUR WINK", "ENSEÑA TU GUIÑO")).put("cancel", Lang.t("CANCEL", "CANCELAR")).put("doneLabel", Lang.t("DONE", "LISTO"))
            .put("step", if (st == WinkTeach.Step.DONE) Lang.t("ALL SET", "LISTO") else Lang.t("STEP $n OF 4", "PASO $n DE 4"))
            .put("say", say).put("hint", hint).put("count", count).put("need", need).put("y", y).put("done", st == WinkTeach.Step.DONE).put("hit", teach.onTarget || paused)
        web.evaluateJavascript("show($j)", null)
    }

    inner class Bridge {
        @JavascriptInterface fun cancel() = runOnUiThread { note("cancelled on step ${teach.step.name.lowercase()}"); finish() }
        @JavascriptInterface fun done() = runOnUiThread { finish() }
    }
}
