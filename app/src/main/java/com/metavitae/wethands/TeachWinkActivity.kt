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
        setContentView(web)
    }

    override fun onResume() {
        super.onResume()
        val s = HandService.instance
        if (s != null) {
            if (!s.running) s.startTracking()
            s.faceSink = { r, x, y -> val now = SystemClock.uptimeMillis(); lastReadAt = now; val was = teach.onTarget
                if (teach.feed(r, y, x, now)) { push(); if (teach.step == WinkTeach.Step.DONE) save() } else if (was != teach.onTarget) push() }
        }
        ui.post(tick)
    }
    override fun onPause() {
        super.onPause()
        HandService.instance?.faceSink = null
        ui.removeCallbacks(tick)
    }

    private val tick = object : Runnable { override fun run() { push(); ui.postDelayed(this, 700) } }

    private fun save() {
        if (saved) return
        val c = teach.result ?: return
        saved = true
        getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("winkCal", c.save()).putBoolean("winks", true).apply()
        HandService.instance?.let { it.loadWinks(); it.note("wink taught", "open top L %.3f R %.3f, bottom L %.3f R %.3f; wink L %.3f (other %.3f), wink R %.3f (other %.3f)".format(
            java.util.Locale.US, c.topL, c.topR, c.botL, c.botR, c.winkLL, c.winkLR, c.winkRR, c.winkRL)) }
    }

    private fun push() {
        val s = HandService.instance
        val noFace = SystemClock.uptimeMillis() - lastReadAt > 2500
        val st = teach.step
        val n = when (st) { WinkTeach.Step.TOP -> 1; WinkTeach.Step.BOTTOM -> 2; WinkTeach.Step.EYE_A -> 3; WinkTeach.Step.EYE_B -> 4; WinkTeach.Step.DONE -> 4 }
        val say = when (st) {
            WinkTeach.Step.TOP -> Lang.t("Point at the orange circle at the top. Eyes open.", "Apunta al círculo naranja de arriba. Ojos abiertos.")
            WinkTeach.Step.BOTTOM -> Lang.t("Now point at the circle at the bottom. Eyes open.", "Ahora apunta al círculo de abajo. Ojos abiertos.")
            WinkTeach.Step.EYE_A -> Lang.t("Keep pointing. Wink one eye, 3 times.", "Sigue apuntando. Guiña un ojo, 3 veces.")
            WinkTeach.Step.EYE_B -> Lang.t("Now the other eye, 3 times.", "Ahora el otro ojo, 3 veces.")
            WinkTeach.Step.DONE -> Lang.t("Winks are on.", "Los guiños están activados.")
        }
        val hint = when {
            st == WinkTeach.Step.DONE -> Lang.t("Point, then wink: it taps where the star is. Switch WINKS off on Home any time.", "Apunta y guiña: pica donde está la estrella. Apaga GUIÑOS en Inicio cuando quieras.")
            s == null -> Lang.t("Handloft isn't running. Turn it on in Accessibility first.", "Handloft no está activo. Actívalo primero en Accesibilidad.")
            noFace -> Lang.t("Point with your hand so the star shows. Your face is only read while you point.", "Apunta con la mano para que salga la estrella. Tu cara solo se lee mientras apuntas.")
            st == WinkTeach.Step.EYE_B && SystemClock.uptimeMillis() < teach.pauseUntil -> Lang.t("Good. Now the other eye.", "Bien. Ahora el otro ojo.")
            st == WinkTeach.Step.EYE_A || st == WinkTeach.Step.EYE_B -> Lang.t("Close one eye firmly, then open it. Keep the other eye open.", "Cierra bien un ojo y ábrelo. El otro, abierto.")
            SystemClock.uptimeMillis() < teach.pauseUntil -> Lang.t("Good.", "Bien.")
            teach.onTarget -> Lang.t("That's it. Hold the star there, looking at the circle.", "Eso es. Deja la estrella ahí, mirando el círculo.")
            else -> Lang.t("Move the star onto the circle and hold it there.", "Lleva la estrella al círculo y déjala ahí.")
        }
        val need = if (st == WinkTeach.Step.TOP || st == WinkTeach.Step.BOTTOM) 4 else WinkTeach.NEED_WINKS
        val count = if (st == WinkTeach.Step.TOP || st == WinkTeach.Step.BOTTOM) teach.count * 4 / WinkTeach.NEED_OPEN else teach.count
        // during the "Good." pause the circle stays where it was a moment longer
        val paused = SystemClock.uptimeMillis() < teach.pauseUntil
        val y = when (st) { WinkTeach.Step.TOP -> 0.12; WinkTeach.Step.BOTTOM -> if (paused) 0.12 else 0.88; WinkTeach.Step.DONE -> JSONObject.NULL; WinkTeach.Step.EYE_A -> if (paused) 0.88 else 0.62; else -> 0.62 }
        val j = JSONObject().put("title", Lang.t("TEACH YOUR WINK", "ENSEÑA TU GUIÑO")).put("cancel", Lang.t("CANCEL", "CANCELAR")).put("doneLabel", Lang.t("DONE", "LISTO"))
            .put("step", if (st == WinkTeach.Step.DONE) Lang.t("ALL SET", "LISTO") else Lang.t("STEP $n OF 4", "PASO $n DE 4"))
            .put("say", say).put("hint", hint).put("count", count).put("need", need).put("y", y).put("done", st == WinkTeach.Step.DONE).put("hit", teach.onTarget || paused)
        web.evaluateJavascript("show($j)", null)
    }

    inner class Bridge {
        @JavascriptInterface fun cancel() = runOnUiThread { finish() }
        @JavascriptInterface fun done() = runOnUiThread { finish() }
    }
}
