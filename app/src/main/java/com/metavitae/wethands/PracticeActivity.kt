package com.metavitae.wethands

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity
import org.json.JSONObject
import java.util.Locale

/**
 * PRACTICE (founder, Oct 30): a teacher walks through the signs one at a time, each with its painted hand, and every sign
 * makes something happen on the page (balloons pop, pages turn, a house lights up...). Basics first (point, tap, pages,
 * Back, Home, sleep, rest), then "More signs" when they feel like it. Like the self-test nothing really happens on the
 * phone; every try is written to taps.csv ("practice" lines) and goes out with the reports, but practice days never count
 * toward the testers' 15 days. The page is assets/practice/index.html; this side gives it the live signs and the voice.
 */
class PracticeActivity : ComponentActivity() {
    companion object {
        private fun prefs(c: Context) = c.getSharedPreferences("practice", Context.MODE_PRIVATE)
        /** Lessons passed, by id. */
        fun done(c: Context): Set<String> = prefs(c).getStringSet("done", emptySet()) ?: emptySet()
        const val BASICS = 7
        const val ALL = 14
    }

    private lateinit var web: WebView
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var speaking = false
    private var said = 0
    private var lastSent = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = if (Lang.es()) Locale("es", "MX") else Locale.US
                tts?.setSpeechRate(0.95f)
                ttsReady = true
            }
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { speaking = false }
                @Deprecated("old API") override fun onError(id: String?) { speaking = false }
                override fun onError(id: String?, code: Int) { speaking = false }
            })
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web = WebView(this).apply {
            setBackgroundColor(Color.rgb(241, 230, 201))
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(Bridge(), "PR")
            loadUrl("file:///android_asset/practice/index.html")
        }
        setContentView(web); clearOfBars(web)
    }

    inner class Bridge {
        /** The teacher's voice (the phone's own, in its language). CALM MODE = no voice, as in the self-test. */
        @JavascriptInterface fun say(text: String) {
            val t = tts ?: return
            if (!ttsReady || getSharedPreferences("app", MODE_PRIVATE).getBoolean("calm", false)) return
            speaking = true
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "p${++said}")
        }
        @JavascriptInterface fun speaking(): Boolean = speaking
        /** Starts watching for the lesson; false when Handloft isn't switched on in Accessibility. */
        @JavascriptInterface fun start(): Boolean {
            val svc = HandService.instance ?: return false
            runOnUiThread {
                if (!svc.running) svc.startTracking()
                svc.practicing = true
                svc.testSink = { seen -> send(svc, seen) }
            }
            return true
        }
        @JavascriptInterface fun stop() = runOnUiThread { stopWatching() }
        @JavascriptInterface fun log(lesson: String, result: String) { HandService.instance?.note("practice", lesson, result.take(300)) }
        @JavascriptInterface fun passed(lesson: String) {
            prefs(this@PracticeActivity).edit().putStringSet("done", done(this@PracticeActivity) + lesson).apply()
        }
        @JavascriptInterface fun progress(): String = JSONObject().put("done", org.json.JSONArray(done(this@PracticeActivity).toList()))
            .put("tester", BuildConfig.TESTER).toString()
        @JavascriptInterface fun close() = runOnUiThread { finish() }
    }

    /** What the hand did, to the page: every action at once, and the star, sign, arm and distance about 10 times a second. */
    private fun send(svc: HandService, seen: TestPlan.Seen) {
        val now = SystemClock.uptimeMillis()
        if (seen.action == null && seen.tapAt == null && now - lastSent < 100) return
        lastSent = now
        val o = JSONObject()
            .put("x", seen.dot?.x ?: -1f).put("y", seen.dot?.y ?: -1f)
            .put("action", seen.action ?: "").put("hands", seen.hands)
            .put("sign", svc.gesture).put("arm", svc.armNow.toInt()).put("cm", svc.lastCm.toInt())
        seen.tapAt?.let { o.put("tx", it.x).put("ty", it.y) }
        web.evaluateJavascript("window.seen&&seen($o)", null)
    }

    private fun stopWatching() {
        HandService.instance?.let { if (it.testSink != null) it.testSink = null; it.practicing = false; it.wakeQuietly() }
    }

    override fun onPause() { super.onPause(); stopWatching(); web.evaluateJavascript("window.paused&&paused()", null) }
    override fun onDestroy() { stopWatching(); tts?.shutdown(); super.onDestroy() }
}
