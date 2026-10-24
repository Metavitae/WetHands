package com.metavitae.wethands

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.activity.ComponentActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The self-test screen. Pick the distance with a finger, put the phone in its stand (10 s countdown), then
 * the steps of [TestPlan] run one after another with spoken-style prompts on screen. A finger tap pauses or
 * carries on. Where it got to is kept, so leaving and coming back carries on at the same step.
 * Results: Android/data/com.metavitae.wethands/files/tests.csv (one line per step).
 */
class TestActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("test", Context.MODE_PRIVATE) }
    private lateinit var view: TestView

    private enum class Phase { CHOOSE, COUNTDOWN, RUNNING, BETWEEN, PAUSED, DONE }
    private var phase = Phase.CHOOSE
    private var count = 0
    private var judge: TestPlan.Judge? = null
    private var lastDot: P? = null
    private var note = ""

    private var index: Int
        get() = prefs.getInt("i", 0)
        set(v) { prefs.edit().putInt("i", v).apply() }
    private var distance: String
        get() = prefs.getString("distance", "") ?: ""
        set(v) { prefs.edit().putString("distance", v).apply() }
    private var run: String
        get() = prefs.getString("run", "") ?: ""
        set(v) { prefs.edit().putString("run", v).apply() }

    private val distances = listOf("CLOSE about 30 cm (1 ft)", "ARM'S LENGTH about 60 cm (2 ft)", "FAR about 1 m (3 ft)")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        view = TestView(this)
        setContentView(view)
        window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun onResume() {
        super.onResume()
        phase = Phase.CHOOSE
        tick()
    }

    override fun onPause() {
        super.onPause()
        HandService.instance?.testSink = null // the current step runs again next time
        ui.removeCallbacksAndMessages(null)
        judge = null
    }

    override fun onConfigurationChanged(newConfig: Configuration) { super.onConfigurationChanged(newConfig); view.invalidate() }

    private fun tick() { view.invalidate(); stepTimer(); ui.postDelayed({ tick() }, 100) }

    /** Time-based steps (rest) need judging even when nothing is seen. */
    private fun stepTimer() {
        if (phase != Phase.RUNNING) return
        judge?.see(TestPlan.Seen(SystemClock.uptimeMillis(), lastDot))?.let { finish(it) }
    }

    /** A finger tap: choose distance, cancel the countdown, pause or carry on. */
    private fun fingerTap(x: Float, y: Float) {
        when (phase) {
            Phase.CHOOSE -> {
                val svc = HandService.instance ?: return
                val row = view.choiceAt(y) ?: return
                if (row == 3) { index = 0; return }               // "start over"
                if (distance != distances[row] || index >= TestPlan.STEPS.size) { index = 0 }
                distance = distances[row]
                if (index == 0) run = SimpleDateFormat("MMdd-HHmm", Locale.US).format(Date())
                if (!svc.running) svc.startTracking()
                count = 10; phase = Phase.COUNTDOWN; countdown()
            }
            Phase.COUNTDOWN -> { ui.removeCallbacksAndMessages(null); phase = Phase.CHOOSE; tick() }
            Phase.RUNNING, Phase.BETWEEN -> { HandService.instance?.testSink = null; judge = null; phase = Phase.PAUSED }
            Phase.PAUSED -> startStep()
            Phase.DONE -> { index = 0; phase = Phase.CHOOSE }
        }
        view.invalidate()
    }

    private fun countdown() {
        if (phase != Phase.COUNTDOWN) return
        if (count <= 0) { startStep(); return }
        view.invalidate(); count--
        ui.postDelayed({ countdown() }, 1000)
    }

    private fun startStep() {
        val svc = HandService.instance
        if (svc == null || index >= TestPlan.STEPS.size) { phase = Phase.DONE; return }
        if (!svc.running) svc.startTracking()
        val step = TestPlan.STEPS[index]
        val w = svc.screenW; val h = svc.screenH
        judge = TestPlan.Judge(step, SystemClock.uptimeMillis(), w, h.toFloat() / w)
        note = ""
        phase = Phase.RUNNING
        svc.testSink = { seen -> lastDot = seen.dot; if (phase == Phase.RUNNING) judge?.see(seen)?.let { finish(it) } }
        buzz(20)
        view.invalidate()
    }

    private fun finish(r: TestPlan.Result) {
        val step = TestPlan.STEPS[index]
        judge = null
        record(step, r)
        note = (if (r.pass) "✓ " else "✗ ") + step.code + ": " + r.got + (if (r.missPx >= 0) " (" + r.missPx + " px from the centre)" else "")
        buzz(if (r.pass) 40 else 200)
        index += 1
        phase = Phase.BETWEEN
        ui.postDelayed({ if (phase == Phase.BETWEEN) { if (index >= TestPlan.STEPS.size) done() else startStep() } }, 3000)
        view.invalidate()
    }

    private fun done() {
        HandService.instance?.testSink = null
        phase = Phase.DONE
        view.invalidate()
    }

    private fun record(step: TestPlan.Step, r: TestPlan.Result) {
        val svc = HandService.instance
        val turn = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait"
        val ver = packageManager.getPackageInfo(packageName, 0).versionName
        val f = File(getExternalFilesDir(null), "tests.csv")
        val head = if (f.exists()) "" else "time,run,phone,version,distance,turn,code,expected,got,pass,seconds,miss_px,strays,hand_size\n"
        val line = listOf(
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()), run, Build.MODEL, ver,
            "\"$distance\"", turn, step.code, step.expect.ifEmpty { step.kind.name }, "\"${r.got}\"",
            if (r.pass) "PASS" else "FAIL", "%.1f".format(Locale.US, r.ms / 1000f), r.missPx, r.strays,
            "%.2f".format(Locale.US, svc?.lastSize ?: 0f)).joinToString(",")
        runCatching { f.appendText(head + line + "\n") }
    }

    /** Pass/fail counts of this run, read back from the file. */
    private fun summary(): String {
        val f = File(getExternalFilesDir(null), "tests.csv")
        val mine = runCatching { f.readLines().filter { it.split(",").getOrNull(1) == run } }.getOrDefault(emptyList())
        val pass = mine.count { it.contains(",PASS,") }
        val failed = mine.filter { it.contains(",FAIL,") }.map { it.split(",")[6] }
        return "$pass of ${mine.size} passed" + if (failed.isEmpty()) "." else ". Not passed: " + failed.joinToString(" ")
    }

    private fun buzz(ms: Long) = runCatching {
        getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private inner class TestView(c: Context) : View(c) {
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 54f }
        private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(170, 190, 200); textSize = 38f }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 10f; color = Color.YELLOW }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 220, 0) }
        private val box = Paint().apply { color = Color.rgb(40, 48, 56) }
        private val loc = IntArray(2)
        private val rowTop = 0.30f; private val rowH = 0.13f

        init { setBackgroundColor(Color.rgb(16, 20, 24)) }

        /** Which choice row a finger tapped on the CHOOSE screen (0-2 = distances, 3 = start over). */
        fun choiceAt(y: Float): Int? { val r = ((y / height - rowTop) / rowH).toInt(); return if (y / height >= rowTop && r in 0..3) r else null }

        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_UP) fingerTap(e.x, e.y); return true }

        private fun para(c: Canvas, s: String, y: Float, p: TextPaint = text) {
            val l = StaticLayout.Builder.obtain(s, 0, s.length, p, width - 80).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            c.save(); c.translate(40f, y); l.draw(c); c.restore()
        }

        override fun onDraw(c: Canvas) {
            val svc = HandService.instance
            when (phase) {
                Phase.CHOOSE -> {
                    para(c, "Wet Hands self-test", height * 0.06f)
                    para(c, if (svc == null) "Turn Wet Hands on in Accessibility first (see the main screen)."
                        else "Tap with your FINGER how far your hand will be from the phone. " +
                            (if (index in 1 until TestPlan.STEPS.size) "It carries on at " + TestPlan.STEPS[index].code + "." else "It starts at P1."),
                        height * 0.14f, small)
                    (distances + "START OVER FROM P1").forEachIndexed { i, s ->
                        val top = height * (rowTop + i * rowH)
                        c.drawRect(40f, top + 10, width - 40f, top + height * rowH - 10, box)
                        para(c, s, top + height * rowH / 2 - 30)
                    }
                }
                Phase.COUNTDOWN -> {
                    para(c, "Put the phone in its stand.", height * 0.3f)
                    para(c, "Starts in $count s. Tap to cancel.", height * 0.45f, small)
                }
                Phase.PAUSED -> para(c, "Paused at " + TestPlan.STEPS.getOrNull(index)?.code + ". Tap to carry on.", height * 0.4f)
                Phase.DONE -> {
                    para(c, "Self-test done.", height * 0.3f)
                    para(c, summary(), height * 0.42f, small)
                    para(c, "Saved. Tell Claude \"read the self-test\". Tap to go back to the start.", height * 0.6f, small)
                }
                Phase.RUNNING, Phase.BETWEEN -> {
                    val step = TestPlan.STEPS.getOrNull(if (phase == Phase.BETWEEN) index - 1 else index) ?: return
                    getLocationOnScreen(loc)
                    val sw = (svc?.screenW ?: width).toFloat(); val sh = (svc?.screenH ?: height).toFloat()
                    step.at?.let {
                        val x = it.x * sw - loc[0]; val y = it.y * sh - loc[1]; val r = TestPlan.RADIUS * sw
                        c.drawCircle(x, y, r, fill); c.drawCircle(x, y, r, ring)
                    }
                    val textY = if ((step.at?.y ?: 1f) < 0.5f) height * 0.6f else height * 0.15f
                    para(c, step.code + ". " + step.say, textY)
                    para(c, if (phase == Phase.BETWEEN) note else "Tap with your finger to pause.", textY + 220, small)
                }
            }
        }
    }
}
