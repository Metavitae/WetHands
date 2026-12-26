package com.metavitae.wethands

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
 * The prompts are also SPOKEN (founder, Oct 28: "I can barely see the instructions" from 1 m): each step is read out with
 * where its circle is, its counting starts only once the voice is done, then "now", and "got it" / "missed" after it.
 * Results: Android/data/com.metavitae.wethands/files/tests.csv (one line per step).
 */
class TestActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("test", Context.MODE_PRIVATE) }
    /** The steps for this phone: the founder's personal-sign steps only where those signs are switched on. */
    private val steps by lazy { TestPlan.steps(getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("personal", false)) }
    private lateinit var view: TestView

    private enum class Phase { CHOOSE, COUNTDOWN, READY, RUNNING, BETWEEN, PAUSED, DONE }
    /** Seconds to read each step before it counts (founder, Oct 25: steps left before he could read them, and the sign
     *  still held from the step before failed the next one at once). Nothing the hand does while getting ready counts. */
    private val readySeconds = 4
    private var readyLeft = 0
    private var readyRun = 0   // a pause and carry-on starts a new countdown; the old one's leftover tick is ignored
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

    /** Written in the distance column since v0.68; the hand_cm column says where the hand really was. */
    private val MEASURED = "measured by Handloft"

    /** The phone's own voice. While it speaks, the step's "get ready" seconds wait. No voice on the phone = as before. */
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var speaking = false
    private var said = 0

    private fun speak(text: String) {
        val t = tts ?: return
        if (!ttsReady) return
        // CALM MODE = no voice: the steps show as text only (founder's plan, Oct 28)
        if (getSharedPreferences("app", MODE_PRIVATE).getBoolean("calm", false)) return
        speaking = true
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "s${++said}")
    }

    /** What a step says out loud: its words without the bracketed asides, plus where its circle is. */
    private fun spoken(step: TestPlan.Step): String {
        val words = step.words().replace(Regex("\\s*\\([^)]*\\)"), "")
        val at = step.at ?: return words
        val row = if (at.y < 0.35f) "top" else if (at.y > 0.65f) "bottom" else "middle"
        val col = if (at.x < 0.35f) "left" else if (at.x > 0.65f) "right" else if (row == "middle") "" else "middle"
        if (Lang.es()) {
            val fila = mapOf("top" to "arriba", "bottom" to "abajo", "middle" to "en medio")[row]
            val donde = if (col.isEmpty()) "en medio" else fila + mapOf("left" to " a la izquierda", "right" to " a la derecha", "middle" to " en medio")[col]
            return "$words El círculo está $donde."
        }
        val where = if (row == "middle" && col.isEmpty()) "in the middle" else "$row $col".trim()
        return "$words The circle is $where."
    }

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
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        view = TestView(this)
        setContentView(view)
        window.insetsController?.hide(WindowInsets.Type.systemBars())
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.parseColor("#F1E6C9")))   // cream under the camera notch too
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
        volBefore = -1; volumeBack()
        tts?.stop(); speaking = false
    }

    override fun onDestroy() {
        tts?.shutdown(); tts = null
        super.onDestroy()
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
                if (row != 0) return
                // No distance to pick any more (founder, Oct 29: he can't measure distances at work): Handloft measures the hand itself
                if (index >= steps.size) index = 0
                distance = MEASURED
                if (index == 0) run = SimpleDateFormat("MMdd-HHmm", Locale.US).format(Date())
                if (!svc.running) svc.startTracking()
                speak(Lang.t("Put the phone in its stand and step back. Starting in ten seconds.", "Pon el teléfono en su soporte y aléjate. Empieza en diez segundos."))
                count = 10; phase = Phase.COUNTDOWN; countdown()
            }
            Phase.COUNTDOWN -> { ui.removeCallbacksAndMessages(null); phase = Phase.CHOOSE; tick() }
            Phase.READY, Phase.RUNNING, Phase.BETWEEN -> { HandService.instance?.testSink = null; judge = null; phase = Phase.PAUSED; speak(Lang.t("Paused. Tap the screen to carry on.", "En pausa. Toca la pantalla para seguir.")) }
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
        if (svc == null || index >= steps.size) { phase = Phase.DONE; return }
        if (!svc.running) svc.startTracking()
        note = ""; judge = null
        // spoken: the voice reads the step, then 2 s to get the hand ready (the 4 s were for reading it)
        phase = Phase.READY; readyLeft = if (ttsReady) 2 else readySeconds; readyRun++
        svc.testSink = { seen -> lastDot = seen.dot; if (phase == Phase.RUNNING) judge?.see(seen)?.let { finish(it) } }
        speak(spoken(steps[index]))
        ready(readyRun)
    }

    /** "Get ready" countdown with the step's words on screen, then the step starts counting. */
    private fun ready(run: Int) {
        if (phase != Phase.READY || run != readyRun) return
        if (speaking) { view.invalidate(); ui.postDelayed({ ready(run) }, 250); return }   // counts only after the voice
        if (readyLeft <= 0) {
            speak(Lang.t("Now.", "Ya."))
            val svc = HandService.instance ?: return
            val w = svc.screenW; val h = svc.screenH
            judge = TestPlan.Judge(steps[index], SystemClock.uptimeMillis(), w, h.toFloat() / w)
            if (steps[index].expect.startsWith("VOL_")) volumeStart(steps[index].expect == "VOL_UP")
            phase = Phase.RUNNING
            buzz(20); view.invalidate(); return
        }
        view.invalidate(); readyLeft--
        ui.postDelayed({ ready(run) }, 1000)
    }

    /** Media volume when a volume step began, and the user's own level to put back after it (-1 = none). */
    private var volBefore = -1
    private var volOwn = -1
    private val audio by lazy { getSystemService(AudioManager::class.java) }

    /** A volume step really changes the volume (Oct 26: a broken "down" must not pass). At the top or bottom it starts from the middle. */
    private fun volumeStart(up: Boolean) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        volOwn = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (up && volOwn >= max || !up && volOwn <= 0) audio.setStreamVolume(AudioManager.STREAM_MUSIC, max / 2, 0)
        volBefore = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    }

    private fun volumeBack() {
        if (volOwn >= 0) audio.setStreamVolume(AudioManager.STREAM_MUSIC, volOwn, 0)
        volOwn = -1
    }

    private fun finish(result: TestPlan.Result) {
        val step = steps[index]
        var r = result
        if (step.expect.startsWith("VOL_") && volBefore >= 0) {
            val after = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val moved = if (step.expect == "VOL_UP") after > volBefore else after < volBefore
            r = r.copy(pass = r.pass && moved, got = r.got + " (volume $volBefore to $after)")
            volBefore = -1; volumeBack()
        }
        judge = null
        record(step, r)
        note = (if (r.pass) "✓ " else "✗ ") + step.code + ": " + r.got + (if (r.missPx >= 0) " (" + r.missPx + " px from the centre)" else "")
        buzz(if (r.pass) 40 else 200)
        speak(if (r.pass) Lang.t("Got it.", "Bien.") else Lang.t("Missed.", "Fallado."))
        index += 1
        phase = Phase.BETWEEN
        ui.postDelayed({ if (phase == Phase.BETWEEN) { if (index >= steps.size) done() else startStep() } }, 3000)
        view.invalidate()
    }

    private var results: List<String> = emptyList()

    /** Where a self-test's steps are written. Play app (Dec 26, no logs kept): the cache, deleted as soon as the results
     *  are on screen. A test left halfway keeps its scores there, so it can go on later. */
    private val resultsDir: File? get() = if (BuildConfig.PLAY) cacheDir else getExternalFilesDir(null)
    private fun forget() { if (BuildConfig.PLAY) File(cacheDir, "tests.csv").delete() }

    private fun done() {
        HandService.instance?.testSink = null
        results = report()
        speak(Lang.t("Test finished. ", "Prueba terminada. ") + score() + ".")
        forget()
        // tester build: today's test is sent at once (it is what counts for the thank-you), with its results as the note
        if (BuildConfig.TESTER) { Tester.countDays(this); Tester.send(this, "selftest", results.joinToString("\n")) {} }
        phase = Phase.DONE
        view.invalidate()
    }

    private fun record(step: TestPlan.Step, r: TestPlan.Result) {
        val svc = HandService.instance
        val turn = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait"
        val ver = packageManager.getPackageInfo(packageName, 0).versionName
        val f = File(resultsDir, "tests.csv")
        val head = if (f.exists()) "" else "time,run,phone,version,distance,turn,code,expected,got,pass,seconds,miss_px,strays,hand_size,hand_cm\n"
        // the thumb's angle with Home and the hitchhiker, to tune the 35° rule from real hands
        val got = r.got + if (step.expect == "HOME" || step.expect == "MAPS") " (thumb %.0f°)".format(Locale.US, svc?.lastThumbAngle ?: -1f)
            else if (step.expect == "ZOOM") " (thumb to index %.0f°)".format(Locale.US, svc?.lastLAngle ?: -1f)
            else if (step.expect == "MIC") " (${svc?.lastThumbNums ?: ""})" else ""
        val line = listOf(
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()), run, Build.MODEL, ver,
            "\"$distance\"", turn, step.code, step.expect.ifEmpty { step.kind.name }, "\"$got\"",
            if (r.pass) "PASS" else "FAIL", "%.1f".format(Locale.US, r.ms / 1000f), r.missPx, r.strays,
            "%.2f".format(Locale.US, svc?.lastSize ?: 0f), (svc?.lastCm ?: 0f).toInt()).joinToString(",")
        runCatching { f.appendText(head + line + "\n") }
    }

    /**
     * The results page (Chat, Oct 25: the founder tests away from the computer): passed and missed, time per step, stray
     * actions during the rest steps, thumb angles, and what fired in normal use in the half hour before the test. Kept as
     * results-<run>.txt next to tests.csv, so it can be read later.
     */
    private fun report(): List<String> {
        val dir = resultsDir
        val mine = runCatching { File(dir, "tests.csv").readLines().filter { it.split(",").getOrNull(1) == run } }.getOrDefault(emptyList())
        // columns: time,run,phone,version,distance,turn,code,expected,got,pass,seconds,miss_px,strays,hand_size,hand_cm (got is
        // quoted; hand_cm since v0.62: files started before it keep the old header line, the extra cell is still there)
        val rows = mine.map { cells(it) }.filter { it.size >= 14 }
        val out = mutableListOf<String>()
        out += summary()
        if (rows.isNotEmpty()) {
            val v = rows[0][3]; val dist = rows[0][4]
            out += "Version $v, ${rows[0][2]}" + (if (dist.startsWith("measured")) "." else ", hand ${dist.lowercase()}.")
            // where the hand really was (v0.62): the middle of the measured distances, and the nearest and farthest
            val cms = rows.mapNotNull { it.getOrNull(14)?.toIntOrNull()?.takeIf { c -> c > 0 } }.sorted()
            if (cms.isNotEmpty()) out += "Hand measured at about ${cms[cms.size / 2]} cm (from ${cms.first()} to ${cms.last()} cm)."
            out += rows.joinToString("  ") { (if (it[9] == "PASS") "✓" else "✗") + it[6] + " " + it[10] + "s" }
            val strays = rows.filter { it[6].startsWith("R") }.sumOf { it[12].toIntOrNull() ?: 0 }
            out += "Stray actions while resting: $strays."
            rows.filter { it[9] == "FAIL" }.forEach { out += "${it[6]} wanted ${it[7]}, saw ${it[8]}." }
            rows.filter { it[8].contains("thumb") }.forEach { out += "${it[6]}: " + it[8].substringAfterLast("(").removeSuffix(")") }
            rows.filter { it[8].contains("(volume") }.forEach { out += "${it[6]}: " + it[8].substringAfterLast("(").removeSuffix(")") }
        }
        // normal use in the 30 minutes before the test: which signs fired (the founder says which he didn't mean)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val start = rows.firstOrNull()?.let { runCatching { fmt.parse(it[0])?.time }.getOrNull() }
        if (start != null && !BuildConfig.PLAY) {
            val acts = setOf("tap", "page up", "page down", "page left", "page right", "back", "home", "cast", "sleep", "wake",
                "volume up", "volume down", "hitchhiker", "horns", "bird", "vulcan", "call", "mic", "big", "small", "thumb between")
            val counts = runCatching { File(dir, "taps.csv").readLines() }.getOrDefault(emptyList()).mapNotNull { l ->
                val c = l.split(","); val t = runCatching { fmt.parse(c[0].take(19))?.time }.getOrNull() ?: return@mapNotNull null
                c.getOrNull(1)?.takeIf { t in (start - 30 * 60_000)..start && it in acts }
            }.groupingBy { it }.eachCount()
            out += "In the 30 minutes before: " + if (counts.isEmpty()) "nothing fired." else counts.entries.joinToString(", ") { "${it.key} ${it.value}" } + "."
        }
        if (!BuildConfig.PLAY) runCatching { File(dir, "results-$run.txt").writeText(out.joinToString("\n") + "\n") }
        return out
    }

    /** One tests.csv line into its cells; commas inside quotes stay in the cell. */
    private fun cells(line: String): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder(); var quoted = false
        for (ch in line) when {
            ch == '"' -> quoted = !quoted
            ch == ',' && !quoted -> { out += cur.toString(); cur.clear() }
            else -> cur.append(ch)
        }
        out += cur.toString(); return out
    }

    /** Pass/fail counts of this run, read back from the file. */
    /** "24 of 25", in the phone's language. */
    private fun score(): String {
        val mine = runCatching { File(resultsDir, "tests.csv").readLines().filter { it.split(",").getOrNull(1) == run } }.getOrDefault(emptyList())
        return Lang.t("${mine.count { it.contains(",PASS,") }} of ${mine.size}", "${mine.count { it.contains(",PASS,") }} de ${mine.size}")
    }

    private fun summary(): String {
        val f = File(resultsDir, "tests.csv")
        val mine = runCatching { f.readLines().filter { it.split(",").getOrNull(1) == run } }.getOrDefault(emptyList())
        val pass = mine.count { it.contains(",PASS,") }
        val failed = mine.filter { it.contains(",FAIL,") }.map { it.split(",")[6] }
        return "$pass of ${mine.size} passed" + if (failed.isEmpty()) "." else ". Not passed: " + failed.joinToString(" ")
    }

    private fun buzz(ms: Long) = runCatching {
        getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /**
     * The self-test drawn in Handloft's own look (founder, Oct 24: tests must look exactly like the app): cream paper, the
     * ocean / sky / orange band, Jost, boarding-pass tickets, split-flap tiles and the compass ring as the target.
     * Same values as the Home board (assets/home/index.html); only the sizes of the step words are bigger, to be read from
     * the stand.
     */
    private inner class TestView(c: Context) : View(c) {
        private val d = resources.displayMetrics.density
        private val OCEAN = Color.parseColor("#0B2A4A"); private val SKY = Color.parseColor("#5BB4E5")
        private val ORANGE = Color.parseColor("#FF8A3D"); private val CREAM = Color.parseColor("#F1E6C9")
        private val PAPER = Color.parseColor("#FBF6EA"); private val INK2 = Color.parseColor("#2F5A80")
        private fun jost(w: Int) = runCatching {
            android.graphics.Typeface.Builder(context.assets, "home/jost.ttf").setFontVariationSettings("'wght' $w").build()
        }.getOrDefault(android.graphics.Typeface.SANS_SERIF)
        private val j400 = jost(400); private val j600 = jost(600)
        private fun tp(size: Float, col: Int, face: android.graphics.Typeface, spacing: Float = 0f) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * d; color = col; typeface = face; letterSpacing = spacing }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val loc = IntArray(2)
        /** Ticket rows on the CHOOSE screen (top, bottom in px), filled while drawing: 0-2 distances, 3 = start over. */
        private val rows = Array(4) { FloatArray(2) }

        init { setBackgroundColor(CREAM) }

        fun choiceAt(y: Float): Int? = rows.indexOfFirst { y >= it[0] && y <= it[1] }.takeIf { it >= 0 }

        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_UP) fingerTap(e.x, e.y); return true }

        private fun para(c: Canvas, s: String, x: Float, y: Float, w: Float, p: TextPaint, center: Boolean = false): Float {
            val l = StaticLayout.Builder.obtain(s, 0, s.length, p, w.toInt()).setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.3f).build()
            c.save(); c.translate(x, y); l.draw(c); c.restore(); return l.height.toFloat()
        }

        /** The band and the brand row, as on Home; [label] on the right (SELF-TEST, STEP 3 OF 16 ...). Returns the y below. */
        private fun header(c: Canvas, label: String): Float {
            var y = 10 * d
            fill.color = OCEAN; c.drawRect(0f, y, width.toFloat(), y + 7 * d, fill); y += 10 * d
            fill.color = SKY; c.drawRect(0f, y, width.toFloat(), y + 4 * d, fill); y += 7 * d
            fill.color = ORANGE; c.drawRect(0f, y, width.toFloat(), y + 4 * d, fill); y += 4 * d + 14 * d
            val brand = tp(14f, OCEAN, j600, .22f)
            starMark(c, 32 * d, y + 9 * d, 12 * d)
            c.drawText("HANDLOFT", 53 * d, y + 14 * d, brand)
            val lab = tp(10.5f, INK2, j600, .2f)
            c.drawText(label, width - 20 * d - lab.measureText(label), y + 14 * d, lab)
            return y + 40 * d
        }

        /** The small compass star of the brand row (white and sky facets, ocean rim, orange centre). */
        private fun starMark(c: Canvas, cx: Float, cy: Float, r: Float) {
            val k = r / 170f
            val pts = listOf(200f to 30f, 182.4f to 157.5f, 126.5f to 126.5f, 157.5f to 182.4f, 30f to 200f, 157.5f to 217.6f, 126.5f to 273.5f, 182.4f to 242.5f,
                200f to 370f, 217.6f to 242.5f, 273.5f to 273.5f, 242.5f to 217.6f, 370f to 200f, 242.5f to 182.4f, 273.5f to 126.5f, 217.6f to 157.5f)
            fun pt(i: Int) = (cx + (pts[i % 16].first - 200) * k) to (cy + (pts[i % 16].second - 200) * k)
            for (i in 0 until 16 step 2) for ((a, col) in listOf((i + 15) to Color.WHITE, (i + 1) to SKY)) {
                val path = android.graphics.Path(); path.moveTo(cx, cy)
                val t = pt(i); val s2 = pt(a); path.lineTo(s2.first, s2.second); path.lineTo(t.first, t.second); path.close()
                fill.color = col; c.drawPath(path, fill)
                line.color = OCEAN; line.strokeWidth = 0.8f * d; c.drawPath(path, line)
            }
            fill.color = ORANGE; c.drawCircle(cx, cy, r * 0.13f, fill)
        }

        /** A boarding-pass ticket: paper, ocean outline (orange when [act]), side notches, a stub left of a dashed line. */
        private fun ticket(c: Canvas, top: Float, h: Float, stubTop: String, stubBig: String, title: String, sub: String, act: Boolean = false, stamp: Pair<String, Int>? = null, titleSize: Float = 15f) {
            val l = 20 * d; val r = width - 20 * d
            fill.color = PAPER; c.drawRoundRect(l, top, r, top + h, 14 * d, 14 * d, fill)
            line.color = if (act) ORANGE else OCEAN; line.strokeWidth = (if (act) 2.5f else 1.5f) * d
            c.drawRoundRect(l + line.strokeWidth / 2, top + line.strokeWidth / 2, r - line.strokeWidth / 2, top + h - line.strokeWidth / 2, 14 * d, 14 * d, line)
            for (x in listOf(l, r)) { fill.color = CREAM; c.drawCircle(x, top + h / 2, 7 * d, fill); line.color = OCEAN; line.strokeWidth = 1.5f * d; c.drawArc(x - 7 * d, top + h / 2 - 7 * d, x + 7 * d, top + h / 2 + 7 * d, if (x == l) -90f else 90f, 180f, false, line) }
            val stubW = 58 * d
            line.color = OCEAN; line.strokeWidth = 1.5f * d; line.pathEffect = android.graphics.DashPathEffect(floatArrayOf(4 * d, 3 * d), 0f)
            c.drawLine(l + stubW + 6 * d, top + 12 * d, l + stubW + 6 * d, top + h - 12 * d, line); line.pathEffect = null
            val small = tp(9.5f, INK2, j600, .18f); val big = tp(24f, OCEAN, j600)
            c.drawText(stubTop, l + 6 * d + (stubW - small.measureText(stubTop)) / 2, top + h / 2 - 8 * d, small)
            c.drawText(stubBig, l + 6 * d + (stubW - big.measureText(stubBig)) / 2, top + h / 2 + 16 * d, big)
            val tx = l + stubW + 18 * d; val tw = r - tx - 14 * d
            var y = top + 12 * d
            y += para(c, title, tx, y, tw, tp(titleSize, OCEAN, j600, if (titleSize > 15f) .02f else .08f))
            if (sub.isNotEmpty()) y += para(c, sub, tx, y + 2 * d, tw, tp(12f, INK2, j400)) + 2 * d
            stamp?.let { (txt, col) ->
                val sp = tp(10f, OCEAN, j600, .18f); val sw = sp.measureText(txt) + 18 * d
                fill.color = col; c.drawRoundRect(tx, y + 4 * d, tx + sw, y + 22 * d, 10 * d, 10 * d, fill)
                c.drawText(txt, tx + 9 * d, y + 17.5f * d, sp)
            }
        }

        /** Split-flap tiles, as on the Home departure board. */
        private fun flap(c: Canvas, word: String, cy: Float, orange: Boolean) {
            val tw = 23 * d; val th = 32 * d; val gap = 3 * d
            var x = (width - (word.length * tw + (word.length - 1) * gap)) / 2
            val f = tp(20f, if (orange) OCEAN else CREAM, j600)
            for (ch in word) {
                fill.color = if (orange) ORANGE else OCEAN; c.drawRoundRect(x, cy - th / 2, x + tw, cy + th / 2, 4 * d, 4 * d, fill)
                val s = ch.toString(); c.drawText(s, x + (tw - f.measureText(s)) / 2, cy + 7 * d, f)
                line.color = if (orange) OCEAN else CREAM; line.alpha = 90; line.strokeWidth = 1f; c.drawLine(x, cy, x + tw, cy, line); line.alpha = 255
                x += tw + gap
            }
        }

        /** The pill buttons of Home: filled ocean (main) or outlined. */
        private fun pill(c: Canvas, top: Float, label: String, filled: Boolean): FloatArray {
            val l = 20 * d; val r = width - 20 * d; val h = 54 * d
            if (filled) { fill.color = OCEAN; c.drawRoundRect(l, top, r, top + h, h / 2, h / 2, fill) }
            else { line.color = OCEAN; line.strokeWidth = 2.5f * d; c.drawRoundRect(l + 1.25f * d, top + 1.25f * d, r - 1.25f * d, top + h - 1.25f * d, h / 2, h / 2, line) }
            val t = tp(15f, if (filled) CREAM else OCEAN, j600, .16f)
            c.drawText(label, (width - t.measureText(label)) / 2, top + h / 2 + 5.5f * d, t)
            return floatArrayOf(top, top + h)
        }

        override fun onDraw(c: Canvas) {
            val svc = HandService.instance
            val total = steps.size
            when (phase) {
                Phase.CHOOSE -> {
                    var y = header(c, Lang.t("SELF-TEST", "AUTOPRUEBA"))
                    c.drawText(Lang.t("PRE-FLIGHT CHECK", "REVISIÓN ANTES DE VOLAR"), 20 * d, y + 8 * d, tp(11f, INK2, j600, .26f)); y += 16 * d
                    y += para(c, Lang.t("$total steps, about 5 minutes", "$total pasos, unos 5 minutos"), 20 * d, y, width - 40 * d, tp(27f, OCEAN, j600)) + 6 * d
                    y += para(c, if (svc == null) Lang.t("Gate 2 first: switch on Handloft in Accessibility (see Home).", "Primero la puerta 2: activa Handloft en Accesibilidad (mira Inicio).")
                        else Lang.t("The screen says what to do and checks it. Nothing is really tapped while it runs. Tap START with your finger, then stand wherever you like: Handloft measures how far your hand is.",
                            "La pantalla dice qué hacer y lo revisa. Mientras corre no se toca nada de verdad. Toca EMPEZAR con el dedo y ponte donde quieras: Handloft mide qué tan lejos está tu mano.") +
                            (if (index in 1 until total) Lang.t(" It carries on at ", " Sigue en ") + steps[index].code + "." else ""),
                        20 * d, y, width - 40 * d, tp(13f, INK2, j400)) + 16 * d
                    val h = 74 * d
                    val carry = index in 1 until total
                    ticket(c, y, h, "", Lang.t("GO", "YA"), Lang.t("START", "EMPEZAR"), Lang.t("Any distance. The results say how far your hand was.", "A cualquier distancia. Los resultados dicen qué tan lejos estaba tu mano."), act = carry, stamp = if (carry) Lang.t("CARRY ON", "SEGUIR") to ORANGE else null)
                    rows[0][0] = y; rows[0][1] = y + h
                    for (i in 1..2) { rows[i][0] = -1f; rows[i][1] = -1f }
                    val b = pill(c, height - 74 * d, Lang.t("START OVER FROM ", "EMPEZAR DE NUEVO DESDE ") + steps[0].code, false)
                    rows[3][0] = b[0]; rows[3][1] = b[1]
                }
                Phase.COUNTDOWN -> {
                    header(c, Lang.t("SELF-TEST", "AUTOPRUEBA"))
                    flap(c, "%02d".format(count + 1), height * 0.36f, true)
                    para(c, Lang.t("Put the phone in its stand.", "Pon el teléfono en su soporte."), 20 * d, height * 0.36f + 34 * d, width - 40 * d, tp(22f, OCEAN, j600), center = true)
                    para(c, Lang.t("Tap with your finger to cancel.", "Toca con el dedo para cancelar."), 20 * d, height * 0.36f + 74 * d, width - 40 * d, tp(14.5f, INK2, j400), center = true)
                }
                Phase.PAUSED -> {
                    header(c, Lang.t("STEP ", "PASO ") + (index + 1) + Lang.t(" OF ", " DE ") + total)
                    flap(c, Lang.t("PAUSED", "PAUSA"), height * 0.38f, false)
                    para(c, Lang.t("At ", "En ") + steps.getOrNull(index)?.code + Lang.t(". Tap with your finger to carry on.", ". Toca con el dedo para seguir."), 20 * d, height * 0.38f + 34 * d, width - 40 * d, tp(16f, INK2, j400), center = true)
                }
                Phase.DONE -> {
                    var y = header(c, Lang.t("SELF-TEST", "AUTOPRUEBA"))
                    flap(c, Lang.t("LANDED", "EN TIERRA"), y + 40 * d, false); y += 80 * d
                    y += para(c, Lang.t("Self-test done", "Autoprueba terminada"), 20 * d, y, width - 40 * d, tp(24f, OCEAN, j600), center = true) + 6 * d
                    // testers see their score and that today counts; the founder sees every line
                    val lines = if (BuildConfig.TESTER) listOf(score()) else results.ifEmpty { listOf(summary()) }
                    y += para(c, lines[0], 20 * d, y, width - 40 * d, tp(15f, OCEAN, j600), center = true) + 8 * d
                    for (l in lines.drop(1)) y += para(c, l, 20 * d, y, width - 40 * d, tp(12f, INK2, j400)) + 4 * d
                    para(c, if (BuildConfig.TESTER) Lang.t("Today's test counts. Thank you! Tap with your finger to go back.", "La prueba de hoy cuenta. ¡Gracias! Toca con el dedo para regresar.")
                        else "Saved on the phone. Tell Claude \"read the self-test\". Tap with your finger to go back to the start.", 20 * d, y + 8 * d, width - 40 * d, tp(12f, INK2, j400), center = true)
                }
                Phase.READY, Phase.RUNNING, Phase.BETWEEN -> {
                    val shown = if (phase == Phase.BETWEEN) index - 1 else index
                    val step = steps.getOrNull(shown) ?: return
                    header(c, Lang.t("STEP ", "PASO ") + (shown + 1) + Lang.t(" OF ", " DE ") + total)
                    getLocationOnScreen(loc)
                    val sw = (svc?.screenW ?: width).toFloat(); val sh = (svc?.screenH ?: height).toFloat()
                    // the target: a compass ring like the dial on Home (ocean ring, cream ticks, sky face, orange centre)
                    step.at?.let {
                        val x = it.x * sw - loc[0]; val y = it.y * sh - loc[1]; val r = TestPlan.RADIUS * sw
                        fill.color = SKY; fill.alpha = 110; c.drawCircle(x, y, r, fill); fill.alpha = 255
                        line.color = OCEAN; line.strokeWidth = 7 * d; c.drawCircle(x, y, r, line)
                        line.color = CREAM; line.strokeWidth = 1.5f * d
                        for (a in 0 until 360 step 30) { val rad = Math.toRadians(a.toDouble()); val cs = Math.cos(rad).toFloat(); val sn = Math.sin(rad).toFloat()
                            c.drawLine(x + cs * (r - 3 * d), y + sn * (r - 3 * d), x + cs * (r + 3 * d), y + sn * (r + 3 * d), line) }
                        fill.color = ORANGE; c.drawCircle(x, y, 5 * d, fill)
                    }
                    val result = if (phase == Phase.BETWEEN) note else ""
                    val pass = result.startsWith("✓")
                    // the ticket keeps clear of the target: at the top under the band when the target is low or in the
                    // middle, at the bottom when the target is high
                    val h = 160 * d
                    val ty = step.at?.y ?: 1f
                    val top = if (ty < 0.4f) height - h - 60 * d else 92 * d
                    val stamp = when (phase) {
                        Phase.BETWEEN -> if (pass) Lang.t("CLEARED", "LISTO") to SKY else Lang.t("MISSED", "FALLADO") to ORANGE
                        Phase.READY -> Lang.t("READY IN ", "LISTO EN ") + (readyLeft + 1) to SKY
                        else -> Lang.t("NOW BOARDING", "ABORDANDO") to ORANGE
                    }
                    ticket(c, top, h, Lang.t("STEP", "PASO"), step.code, step.words(), result.removePrefix("✓ ").removePrefix("✗ "), act = phase == Phase.RUNNING, stamp = stamp, titleSize = 19f)
                    if (phase == Phase.READY) para(c, Lang.t("Read it, get your hand ready. It starts after the countdown.", "Léelo y prepara la mano. Empieza después de la cuenta."), 20 * d, top + h + 12 * d, width - 40 * d, tp(13f, INK2, j400), center = true)
                    if (phase == Phase.RUNNING) para(c, Lang.t("Tap with your finger to pause.", "Toca con el dedo para pausar."), 20 * d, top + h + 12 * d, width - 40 * d, tp(13f, INK2, j400), center = true)
                }
            }
        }
    }
}
