package com.metavitae.wethands

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import android.util.Size
import android.view.Gravity
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.OptIn
import android.hardware.camera2.CaptureRequest
import android.util.Range
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The whole proof: front camera -> MediaPipe hand (on the phone) -> a dot drawn over every app
 * -> a real tap where the dot is when the victory sign is held. Works over other apps because it
 * is an accessibility service (turned on once in Settings). Started from the Handloft screen,
 * so Android lets it keep the camera when you switch to another app.
 */
class HandService : AccessibilityService(), LifecycleOwner {
    companion object {
        const val TAG = "WetHands"
        private const val STOP = "com.metavitae.wethands.STOP"
        private const val TRY = "com.metavitae.wethands.TRY"
        private const val APP_SEARCH = "com.mi.appfinder"
        private const val YOUTUBE = "com.google.android.youtube"
        private val YOUTUBE_PLAYER_IDS = listOf("com.google.android.youtube:id/watch_player", "com.google.android.youtube:id/player_view")
        /** The hand in charge keeps control this long after it was last seen; then a hand must point [CLAIM_MS] to take over. */
        const val OWNER_HOLD_MS = 1500L
        const val CLAIM_MS = 500L
        /** One hand alone at least this big (wrist to middle knuckle, share of the picture) takes charge at once. */
        const val ALONE_SIZE = 0.045f
        /** Any clear sign held CLAIM_MS takes charge (not only pointing: founder, Oct 25). Not the fist, a resting hand (it wakes only). */
        /** Words of a full-screen / enlarge button and of its way back (Chat, Oct 26), English and Spanish, lower case. */
        val BIG_WORDS = listOf("full screen", "fullscreen", "enlarge", "maximize", "maximise", "pantalla completa", "ampliar", "agrandar", "maximizar")
        // never "minimize" or "collapse": in YouTube that shrinks the video into the mini player (POCO log Oct 26)
        val SMALL_WORDS = listOf("exit full", "exit fullscreen", "leave full", "salir de pantalla completa", "salir de la pantalla completa", "salir del modo de pantalla completa")
        /** Words of a keyboard's or app's microphone button (Chat, Oct 26), and words that mean something else (a call, a voice message). */
        val MIC_WORDS = listOf("voice typing", "voice input", "dictat", "microphone", "speak", "voice search", "escritura por voz", "dictado", "entrada de voz", "hablar", "micrófono", "microfono", "búsqueda por voz")
        /** A tap this close to a small Skip / Close button (share of the screen width from its edge) lands on it. */
        const val NEAR_BUTTON = 0.06f
        /** The middle of a YouTube video (share of its width / height either side of the centre): one sign there plays or pauses. */
        const val VIDEO_MIDDLE_X = 0.15f
        const val VIDEO_MIDDLE_Y = 0.25f
        /** Next / previous sit 88 dp either side of a full-width video's centre, upright and sideways alike (8T, Oct 29: 263 px
         *  at 3 px/dp both ways). The middle is 0.55 of that either side (pause), out to 1.6 of it presses next or previous. */
        const val SKIP_DP = 88f
        const val SKIP_MIDDLE = 0.55f
        const val SKIP_REACH = 1.6f
        val CLOSE_WORDS = listOf("skip", "omitir", "saltar", "close", "dismiss", "cerrar", "descartar", "no thanks", "no, gracias")
        val CLOSE_MARKS = setOf("x", "×", "✕", "✖")
        val CLOSE_NOT = listOf("caption", "subtítulo", "subtitulo", "closed")
        val MIC_NOT = listOf("call", "llamada", "message", "mensaje", "note", "nota", "record", "grabar", "speaker", "altavoz")
        val CLAIM_SIGNS = setOf("POINT", "PEACE", "OPEN", "THUMB", "THREE", "PINKY", "HORNS", "BIRD", "LOOSE", "HITCH", "L", "MIC")
        /** Rest after this long with no hand at all, then look at one picture every IDLE_GAP_MS. */
        const val IDLE_AFTER_MS = 3000L
        const val IDLE_GAP_MS = 100L
        const val CAMERA_GONE_MS = 1000L
        @Volatile var instance: HandService? = null
        /** set by [SelfOn] when it switched Accessibility back on from the widget/quick button: start watching once connected */
        @Volatile var startWhenConnected = false
    }

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    @Volatile var running = false; private set
    /** Paused with the fist (the camera still watches for the wake fist). */
    val asleep: Boolean get() = pointer.asleep
    @Volatile var frames = 0; private set
    @Volatile var handFrames = 0; private set
    @Volatile var taps = 0; private set
    @Volatile var buttons = 0; private set
    @Volatile var tooClose = 0; private set
    @Volatile var lastSize = 0f; private set
    /** The hand's distance from the phone in cm, from [Gestures.steadySize] and the founder's tape-measured hand (Oct 27). */
    @Volatile var lastCm = 0f; private set
    /**
     * FOLLOW ZOOM (founder's idea, Oct 27): the sign reader shrinks the whole picture, so a far hand (6% of the picture at
     * 1.5 m) became a few pixels. Once a hand is found, only a square around it is read (the hand fills it), following
     * the hand; the whole picture again when it's lost, and every 5th picture anyway (other hands, the wake fist).
     * OFF by default (founder, Oct 27: everything worked at 1.5 m without it; the tight square missed opened hands). The test door switches it (FOLLOWZOOM_ON / FOLLOWZOOM_OFF).
     */
    @Volatile var followZoom = false
    /** SHARP ZOOM ([Zoom], Nov 2): 1280 x 960 camera, far hands read from a square of the sharp picture. Saved setting, OFF by
     *  default until the founder's far test; the test door switches it (SHARPZOOM_ON / SHARPZOOM_OFF) and restarts the camera. */
    var sharpZoom: Boolean get() = getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("sharpZoom", false)
        set(v) { getSharedPreferences("app", Context.MODE_PRIVATE).edit().putBoolean("sharpZoom", v).apply() }
    @Volatile private var sharpOn = false
    @Volatile private var farSq: IntArray? = null
    @Volatile private var camSize = "?"
    private val crops = java.util.concurrent.ConcurrentHashMap<Long, FloatArray>()
    @Volatile private var handBox: FloatArray? = null
    @Volatile private var handBoxAt = 0L
    @Volatile private var cropMissed = false
    private var frameNo = 0; private var zoomFrames = 0
    @Volatile var gesture = "-"; private set
    @Volatile var lastError = ""; private set
    @Volatile var delegate = "?"; private set
    @Volatile private var topApp = "?"
    /** Camera picture width / height (for finger angles). */
    @Volatile private var aspect = 0.75f
    private var vMin = Gestures.V_MIN
    private var personal = false
    private val signs by lazy { Signs.of(this) }
    private var narrowSeen = false
    private var lastSpread = 0f
    /** Hand size smoothed over about a second, for the automatic reach (a pose change must not make the star jump). */
    private var sizeAvg = 0f

    private val main = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private var landmarker: HandLandmarker? = null
    private var lastTs = 0L
    private var followed: P? = null
    private var followedAt = 0L
    private val pointer = Pointer()
    // FACE SIGNS (Nov 23, Nov 30): the face is read on its own thread, only while the hand in charge points; never a picture queue
    private val faceExec = Executors.newSingleThreadExecutor()
    private var face: Face? = null
    @Volatile private var faceBusy = false
    private val faceSigns = FaceSigns { kind, text -> main.post { record(kind, "", topApp, text) } }
    /** Dec 1 (founder): WINKS is a switch on Home, off until taught. Off = the face is not read at all. */
    @Volatile var winksOn = false; private set
    /** the teach screen, while it runs: it gets every face reading and the star's height; no wink taps meanwhile */
    @Volatile var faceSink: ((Face.Reading?, Float, Float) -> Unit)? = null
    fun loadWinks() {
        val p = getSharedPreferences("app", Context.MODE_PRIVATE)
        faceSigns.calib = FaceSigns.Calib.load(p.getString("winkCal", null))
        winksOn = p.getBoolean("winks", false) && faceSigns.calib != null
    }
    @Volatile private var handUpAt = 0L
    @Volatile private var pointingAt = 0L
    private val starHist = ArrayDeque<Triple<Long, Float, Float>>()
    private fun starAt(t: Long): P? = synchronized(starHist) {
        starHist.lastOrNull { it.first <= t }?.let { P(it.second, it.third) } ?: starHist.firstOrNull()?.let { P(it.second, it.third) } }
    private var dot: StarView? = null
    private var handView: HandView? = null
    var screenW = 1; private set
    var screenH = 1; private set
    /** Set by the self-test screen while it runs; the hand view shows only then (founder, Oct 24), or when "handview" is on. */
    @Volatile var testSink: ((TestPlan.Seen) -> Unit)? = null
        set(v) { field = v; main.post { showHandView(v != null || handViewPref()) } }
    /** PRACTICE running (since v0.75): like the self-test nothing really happens, and the volume isn't really changed either. */
    @Volatile var practicing = false
    /** For PRACTICE's tips: the arm angle now (see [Gestures.armAngle], -1 = no hand). */
    val armNow: Float get() = lastArm
    /** PRACTICE writes each try into taps.csv, with the hand's size, light, distance and arm like every other line. */
    fun note(kind: String, where: String, result: String) = record(kind, where, topApp, result)
    /** Leaving PRACTICE or the self-test asleep (the fist lesson) would leave the star asleep: wake it quietly. */
    fun wakeQuietly() { if (pointer.asleep) pointer.wake() }
    private var imageAnalysis: ImageAnalysis? = null
    private var camera: Camera? = null
    @Volatile private var rawRot = 0

    /** How bright the camera's picture is (0 dark - 255 white), smoothed; written to taps.csv so light tests show where the hand gets lost. */
    @Volatile var light = 0f; private set

    /**
     * The chosen hand (founder, Oct 25): the tracker's own label ("Left"/"Right") for the hand the person held up when
     * choosing. Stored as the tracker sees it, so the front camera's mirror never matters. Empty = any hand (as before).
     * The other hand is ignored: it can't move the star, make signs or stop the star.
     */
    var handLabel: String get() = getSharedPreferences("app", Context.MODE_PRIVATE).getString("hand", "") ?: ""
        set(v) { getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("hand", v).apply() }
    /** Choosing: the next hand held up alone and steady (12 pictures with the same label) becomes the chosen one. */
    @Volatile var choosingUntil = 0L
    private var chooseLabel = ""; private var chooseCount = 0
    fun chooseHand() { choosingUntil = SystemClock.uptimeMillis() + 10_000; chooseLabel = ""; chooseCount = 0; chooseShapes.clear() }
    fun swapHands() { handLabel = when (handLabel) { "Left" -> "Right"; "Right" -> "Left"; else -> "" }; record("hand", "", topApp, "swapped to $handLabel") }

    /**
     * The hand in charge keeps control (founder, Oct 25: his wife's hands interrupted a demo). While the followed hand
     * was seen in the last [OWNER_HOLD_MS], only a hand right where it was counts; any other hand is ignored. After that,
     * a hand takes charge only by pointing steadily for [CLAIM_MS] (or the wake fist while asleep). With a chosen hand,
     * only that side can take charge.
     */
    private fun owner(hands: List<List<P>>, labels: List<String>, now: Long): Int? {
        val chosen = handLabel
        fun ok(i: Int) = chosen.isEmpty() || labels.getOrNull(i) == chosen
        val f = followed
        // Asleep: any hand's fist may wake it, even with the first hand still resting in view (founder, Oct 25: the swap
        // only worked when the first hand had left the picture). The 1.5 s fist hold is the safety; the fist nearest the
        // hand in charge wins if both make one.
        if (pointer.asleep) {
            // only the chosen hand wakes it (founder, Oct 30: "keep the right hand at all times"; a fist resting on the
            // crossed arms woke it with the other hand and swapped hands, so the 8T ran on the left hand Oct 28-30)
            val fists = hands.indices.filter { ok(it) && Gestures.classify(hands[it]) == "FIST" }
            if (fists.isNotEmpty()) {
                val i = fists.minBy { i -> f?.let { kotlin.math.hypot(hands[i][0].x - it.x, hands[i][0].y - it.y) } ?: 0f }
                return i
            }
        }
        if (f != null && now - followedAt < OWNER_HOLD_MS) {
            fun d(i: Int) = kotlin.math.hypot(hands[i][0].x - f.x, hands[i][0].y - f.y)
            // where the followed hand was: kept even if its left/right label flickers for a moment, but only while it is the
            // only hand in view (founder, Oct 29: arms crossed, the free hand right beside it took over through this)
            return hands.indices.filter { ok(it) || (hands.size == 1 && d(it) < 0.12f) }.minByOrNull { d(it) }?.takeIf { d(it) < 0.25f }
        }
        // Waking with the other hand no longer swaps hands (founder, Oct 30); the hand is changed only on Home.
        // One hand alone and not tiny: it takes charge at once, whatever sign it makes (founder, Oct 25: signs worked
        // better after pointing first, and they shouldn't need that). Pointing for CLAIM_MS is only for two hands, or a far one.
        // 0.06 until v0.67 (about 1.5 m on the POCO): farther away the star was lost and slow to come back (founder, Oct 29); now about 2 m
        if (hands.size == 1 && ok(0) && Gestures.handSize(hands[0]) >= ALONE_SIZE) { claimAt = null; return 0 }
        val c = hands.indices.filter { ok(it) }.filter { val g = Gestures.classify(hands[it]); g in CLAIM_SIGNS || (pointer.asleep && (g == "FIST" || g == "MIC")) }
            .minByOrNull { i -> claimAt?.let { kotlin.math.hypot(hands[i][0].x - it.x, hands[i][0].y - it.y) } ?: 0f }
        if (c == null) { claimAt = null; return null }
        val at = claimAt
        if (at == null || kotlin.math.hypot(hands[c][0].x - at.x, hands[c][0].y - at.y) > 0.2f) { claimAt = hands[c][0]; claimSince = now; return null }
        claimAt = hands[c][0]
        if (now - claimSince < CLAIM_MS) return null
        claimAt = null
        return c
    }
    private var claimAt: P? = null; private var claimSince = 0L
    private var lostAt = 0L; private var notTaken = 0

    /**
     * Which way is really up (founder, Oct 29: a full-screen video turned the screen sideways on an upright phone, and the
     * volume had to be moved sideways). The camera picture is turned the way the PHONE stands ([physRot], from the motion
     * sensor), so signs, the volume and the thumb angles read real up; the star and pages are then turned into the
     * screen's way ([toDisp]) so the star still follows the finger on the glass. Both the same = nothing changes.
     */
    @Volatile private var physRot = -1
    @Volatile private var dispRot = Surface.ROTATION_0
    private var orient: OrientationEventListener? = null
    private fun camRot() = if (physRot >= 0) physRot else dispRot
    /** A point of the picture (turned as the phone stands) -> the same point in the picture turned as the screen is. The front
     *  camera's picture turns clockwise by (screen turn - phone turn), as CameraX turns it for a front camera. */
    private fun toDisp(p: P): P = when (((dispRot - camRot()) % 4 + 4) % 4) {
        1 -> P(1 - p.y, p.x, p.z)
        2 -> P(1 - p.x, 1 - p.y, p.z)
        3 -> P(p.y, 1 - p.x, p.z)
        else -> p
    }
    @Volatile private var anyHandAt = 0L
    @Volatile private var lastLookAt = 0L
    private var rested = 0
    private var birdMissSeen = false
    private var pinkyMissSeen = false
    private var looseMissSeen = false
    private var thumbMissSeen = false
    private var armDownSeen = false
    private var fistTiltSeen = false
    /** The arm angle of the hand in charge (see [Gestures.armAngle]), -1 = no hand; the last column of every log line. */
    @Volatile private var lastArm = -1f
    private var lMissSeen = false
    private var micMissSeen = false
    private var looseOpenSeen = false
    /** The finger numbers of the last open hand, written with every Back (to tune [Gestures.openStrong]). */
    private var lastOpenNums = ""
    var lastThumbNums = ""; private set
    /** The thumb's angle when the last thumbs-up or hitchhiker was read (logged with Home and Maps, to tune the 35/55 rule). */
    var lastThumbAngle = -1f; private set
    var lastLAngle = -1f; private set

    /**
     * Measure only (founder, Oct 25): the palm's shape (width, and the two wrist-to-knuckle sides, each over the palm's
     * length, from the tracker's 3D points; palm bones don't bend, so it holds in every sign). The hand in charge and the
     * ignored hands are each summed and written to taps.csv when they leave, with how far each is from the shape saved at
     * YOUR HAND. Nothing is decided by it yet: the numbers show whether it can tell his hand from someone else's.
     */
    private fun shapeLog(idx: Int?, shapes: List<FloatArray>, now: Long) {
        if (idx != null) { shapes.getOrNull(idx)?.let { add(ownSum, it) }; ownSeen = now }
        shapes.forEachIndexed { i, s -> if (i != idx) { add(otherSum, s); otherSeen = now } }
        if (ownSum[3] > 0 && now - ownSeen > OWNER_HOLD_MS) flushShape("hand in charge left", ownSum)
        if (otherSum[3] > 0 && now - otherSeen > 1000) flushShape("other hand ignored", otherSum)
    }
    private val ownSum = FloatArray(4); private val otherSum = FloatArray(4)
    private var ownSeen = 0L; private var otherSeen = 0L
    private val chooseShapes = mutableListOf<FloatArray>()
    private fun add(acc: FloatArray, s: FloatArray) { for (k in 0..2) acc[k] += s[k]; acc[3] += 1f }
    private fun flushShape(what: String, acc: FloatArray) {
        val n = acc[3]; val avg = FloatArray(3) { acc[it] / n }
        for (k in 0..3) acc[k] = 0f
        val ref = getSharedPreferences("app", Context.MODE_PRIVATE).getString("shape", null)?.split("/")?.mapNotNull { it.toFloatOrNull() }
        val match = ref?.takeIf { it.size == 3 }?.let { r -> "%.3f".format(Locale.US, (0..2).map { kotlin.math.abs(avg[it] - r[it]) }.average()) } ?: "no saved shape"
        val line = "${n.toInt()} pictures, shape %.3f/%.3f/%.3f, differs from yours by $match".format(Locale.US, avg[0], avg[1], avg[2])
        main.post { record("shape", what, topApp, line) }
    }

    // Where the camera measures its light: on the hand (moved at most once a second), back to the whole picture without a hand.
    private var meterAt: P? = null; private var meterTime = 0L
    /** The star's sounds (Chat's design), made from notes once the service connects. */
    private val sounds by lazy { Sounds(this) }
    private val caster by lazy { Caster(this) { where, result -> record("cast", where, topApp, result) } }

    /** Every 30 s while watching: the star's frame rate while it moved (to check it stays light on the phone). */
    private val starStats: Runnable = object : Runnable {
        override fun run() {
            dot?.takeFps()?.let { record("star", "", "", "%.1f fps while moving".format(Locale.US, it)) }
            if (running) main.postDelayed(this, 30_000)
        }
    }

    /** Runs on its own clock, not on camera pictures: none for [CAMERA_GONE_MS] = another app has the camera. */
    private var cameraAway = false
    private val cameraWatch: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            val gone = lastLookAt > 0 && SystemClock.uptimeMillis() - lastLookAt > CAMERA_GONE_MS
            if (gone) dot?.cameraGone()
            if (gone != cameraAway) { cameraAway = gone; record(if (gone) "camera away" else "camera back", "", "", "") }
            main.postDelayed(this, 250)
        }
    }

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = stopTracking()
    }

    /**
     * Test door for CC over adb (Oct 27): `am broadcast -a com.metavitae.wethands.TRY --es sign ZOOM_BIG` fires a sign as if
     * the hand made it. Only the shell can send it (it holds DUMP, apps can't), so no other app can drive the phone.
     */
    private val tryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // paused, the turn of the phone isn't followed ([onConfigurationChanged]); running, the dot layer needs it to
            if (!running) getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.let { screenW = it.width(); screenH = it.height() }
            val sign = i.getStringExtra("sign") ?: return
            // "TAP:x,y" (0..1 of the screen): a victory tap there
            if (sign == "FOLLOWZOOM_ON" || sign == "FOLLOWZOOM_OFF") { followZoom = sign.endsWith("ON"); record("follow zoom", "", topApp, if (followZoom) "on" else "off"); return }
            if (sign == "SHARPZOOM_ON" || sign == "SHARPZOOM_OFF") {
                sharpZoom = sign.endsWith("ON"); record("sharp zoom", "", topApp, if (sharpZoom) "on" else "off")
                if (running) { stopTracking(); startTracking() }   // the camera size changes only on a new start
                return
            }
            // "HOLE:dx,dy": nudge the paused star onto the camera hole (px), shown again at once
            if (sign.startsWith("HOLE:")) {
                sign.removePrefix("HOLE:").split(",").mapNotNull { it.trim().toIntOrNull() }.takeIf { it.size == 2 }?.let {
                    getSharedPreferences("app", Context.MODE_PRIVATE).edit().putInt("holeDx", it[0]).putInt("holeDy", it[1]).apply()
                    if (badge != null) { sleepBadge(false); sleepBadge(true) }
                }
                return
            }
            if (sign.startsWith("TAP:")) sign.removePrefix("TAP:").split(",").mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 2 }?.let { tap(P(it[0], it[1])) }
            else button(sign)
        }
    }

    override fun onServiceConnected() {
        instance = this
        StarWidget.refresh(this)   // widget leaves its STOPPED look (Dec 20)
        registry.currentState = Lifecycle.State.CREATED
        registerReceiver(stopReceiver, IntentFilter(STOP), Context.RECEIVER_NOT_EXPORTED)
        if (!BuildConfig.PLAY) registerReceiver(tryReceiver, IntentFilter(TRY), android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        caster.start()
        sounds.prepare()
        Log.i(TAG, "service connected")
        if (startWhenConnected) { startWhenConnected = false
            if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) main.post { startTracking() } }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        // The notification shade also sends these; it is never where a tap lands, so it is skipped.
        if (e?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) e.packageName?.toString()
            ?.takeIf { it != "com.android.systemui" }?.let { topApp = it }
    }

    override fun onInterrupt() {}

    /** Landscape and back: the dot layer, the touch positions and the camera picture follow the screen. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!running) return
        val wm = getSystemService(WindowManager::class.java)
        val b = wm.currentWindowMetrics.bounds
        if (b.width() == screenW && b.height() == screenH) return
        screenW = b.width(); screenH = b.height()
        dot?.let { v -> (v.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            lp.width = screenW; lp.height = screenH; runCatching { wm.updateViewLayout(v, lp) }
        } }
        @Suppress("DEPRECATION")
        dispRot = wm.defaultDisplay.rotation
        imageAnalysis?.targetRotation = camRot()
        record("turn", "", "", "${screenW}x$screenH; screen turn ${dispRot * 90}°, phone turn " + (if (physRot >= 0) "${physRot * 90}°" else "unknown"))
        // the paused rays: the camera hole is on another edge of the screen now (founder, Oct 29)
        if (badge != null) main.postDelayed({ if (badge != null) { sleepBadge(false); sleepBadge(true) } }, 400)
    }

    override fun onDestroy() {
        stopTracking()
        runCatching { unregisterReceiver(stopReceiver) }
        runCatching { unregisterReceiver(tryReceiver) }
        caster.stop()
        sounds.release()
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) registry.currentState = Lifecycle.State.DESTROYED
        instance = null
        exec.shutdown()
        super.onDestroy()
    }

    fun startTracking() {
        loadWinks()
        if (running || !Tester.allowed(this)) return
        Full.begin(this)   // Play app: the 7 free days count from the first watching
        running = true; frames = 0; rested = 0; anyHandAt = SystemClock.uptimeMillis(); handFrames = 0; taps = 0; buttons = 0; tooClose = 0; lastError = ""
        pointer.wake()
        // The victory angle can be changed on the test phones without a new build (app setting "vmin").
        vMin = getSharedPreferences("app", Context.MODE_PRIVATE).getFloat("vmin", Gestures.V_MIN)
        personal = getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("personal", false)
        signs.migrate(personal)
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)

        val wm = getSystemService(WindowManager::class.java)
        @Suppress("DEPRECATION")
        dispRot = wm.defaultDisplay.rotation
        orient = orient ?: object : OrientationEventListener(this) {
            override fun onOrientationChanged(deg: Int) {
                if (deg == ORIENTATION_UNKNOWN) return   // lying flat: keep the last turn
                val q = ((deg + 45) / 90) % 4
                val off = kotlin.math.abs(deg - q * 90).let { minOf(it, 360 - it) }
                if (off > 35) return                      // between two turns: wait, so it doesn't flip back and forth
                val r = when (q) { 1 -> Surface.ROTATION_270; 2 -> Surface.ROTATION_180; 3 -> Surface.ROTATION_90; else -> Surface.ROTATION_0 }
                if (r == physRot) return
                physRot = r
                imageAnalysis?.targetRotation = camRot()
                if (running) record("turn", "", "", "phone turn ${r * 90}°, screen turn ${dispRot * 90}°")
            }
        }
        orient?.takeIf { it.canDetectOrientation() }?.enable()
        val b = wm.currentWindowMetrics.bounds
        screenW = b.width(); screenH = b.height()
        val v = StarView(this)
        v.onAway = { gone -> sounds.play(if (gone) Sounds.S.LOST else Sounds.S.FOUND) }
        wm.addView(v, WindowManager.LayoutParams(screenW, screenH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        })
        dot = v
        showHandView(testSink != null || handViewPref())
        main.postDelayed(starStats, 30_000)
        lastLookAt = 0L; cameraAway = false      // starting up isn't "away": counts from the first picture
        main.removeCallbacks(cameraWatch); main.postDelayed(cameraWatch, 250)

        registry.currentState = Lifecycle.State.RESUMED
        exec.execute { landmarker?.close(); landmarker = makeLandmarker() }
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            val provider = fut.get()
            provider.unbindAll()
            @Suppress("DEPRECATION")
            val builder = ImageAnalysis.Builder()
                .setTargetResolution(if (sharpZoom) Size(1280, 960) else Size(640, 480))
                .setTargetRotation(camRot())
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            dimLight(builder)
            sharpOn = sharpZoom; farSq = null; camSize = "?"
            val analysis = builder.build()
            analysis.setAnalyzer(exec) { proxy ->
                val lmk = landmarker
                if (lmk == null) { proxy.close(); return@setAnalyzer }
                // Resting (founder, Oct 25: the POCO warmed 2.7 °C in 10 min): no hand for IDLE_AFTER_MS, then only one picture
                // every IDLE_GAP_MS is looked at (about 10 a second); full speed again as soon as any hand is seen.
                val t = SystemClock.uptimeMillis()
                if (t - anyHandAt > IDLE_AFTER_MS && t - lastLookAt < IDLE_GAP_MS) { rested++; proxy.close(); return@setAnalyzer }
                lastLookAt = t
                val bmp = proxy.toBitmap()
                val rot = proxy.imageInfo.rotationDegrees
                rawRot = rot
                light += (brightness(bmp) - light) * if (light == 0f) 1f else 0.1f
                proxy.close()
                if (camSize == "?") camSize = "${bmp.width}x${bmp.height}"
                val upW = if (rot % 180 == 0) bmp.width else bmp.height; val upH = if (rot % 180 == 0) bmp.height else bmp.width
                aspect = upW.toFloat() / upH
                val ts = maxOf(lastTs + 1, SystemClock.uptimeMillis()); lastTs = ts
                val crop = zoomCrop(upW, upH, t)
                val turn = Matrix().apply { postRotate(rot.toFloat()) }
                // a square cut straight from the camera picture (sharp when sharp zoom is on), turned upright
                val input = if (crop != null) Zoom.rawSquare(rot, bmp.width, bmp.height, crop[0], crop[1], crop[2]).let { q ->
                        Bitmap.createBitmap(bmp, q[0], q[1], q[2], q[2], turn, true) }
                    // the whole sharp picture shrunk back to 640 x 480 for the tracker, as without sharp zoom
                    else if (bmp.width > 800) Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postScale(0.5f, 0.5f); postRotate(rot.toFloat()) }, true)
                    else if (rot == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, turn, false)
                if (crop != null) crops[ts] = floatArrayOf(crop[0].toFloat() / upW, crop[1].toFloat() / upH,
                    crop[2].toFloat() / upW, crop[2].toFloat() / upH)
                try { lmk.detectAsync(BitmapImageBuilder(input).build(), ts) } catch (e: Exception) { crops.remove(ts); error("tracker: ${e.message}") }
                // FACE SIGNS (founder, Nov 30, every version): the face is read ONLY while the hand in charge POINTS and the
                // star is awake. Any other sign, a resting hand or no hand = no face reading at all (it slowed the POCO).
                if (!faceBusy && t - pointingAt < 400 && !pointer.asleep && (winksOn || faceSink != null || (testSink != null && faceSigns.calib != null))) {
                    val full = if (crop == null) input else if (bmp.width > 800) Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height,
                        Matrix().apply { postScale(0.5f, 0.5f); postRotate(rot.toFloat()) }, true) else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, turn, false)
                    faceBusy = true
                    faceExec.execute { try { readFace(full, ts) } catch (e: Exception) { error("face: ${e.message}") } finally { faceBusy = false } }
                }
            }
            imageAnalysis = analysis
            try { camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis); meterAt = null }
            catch (e: Exception) { error("camera: ${e.message}") }
        }, mainExecutor)
        Log.i(TAG, "tracking started, screen ${screenW}x$screenH")
        record("start", "", "", "${Build.MODEL} ${screenW}x$screenH v${packageManager.getPackageInfo(packageName, 0).versionName}, follow zoom ${if (followZoom) "on" else "off"}, sharp zoom ${if (sharpZoom) "on" else "off"}")
        StarWidget.refresh(this)
    }

    fun stopTracking() {
        if (!running) return
        running = false
        orient?.disable()
        registry.currentState = Lifecycle.State.CREATED // releases the camera
        runCatching { ProcessCameraProvider.getInstance(this).get().unbindAll() }
        exec.execute { landmarker?.close(); landmarker = null }
        faceExec.execute { face?.close(); face = null; faceSigns.reset() }
        synchronized(starHist) { starHist.clear() }
        main.removeCallbacks(starStats); main.removeCallbacks(cameraWatch)
        Tester.maybeDaily(this)
        if (ownSum[3] > 0) flushShape("hand in charge left", ownSum)
        if (otherSum[3] > 0) flushShape("other hand ignored", otherSum)
        followed = null; claimAt = null
        val starFps = dot?.takeFps()?.let { "%.1f".format(Locale.US, it) } ?: "-"
        dot?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        dot = null
        sleepBadge(false)
        showHandView(false)
        @Suppress("DEPRECATION") stopForeground(true)
        Log.i(TAG, "tracking stopped: $frames frames, $handFrames with a hand, $taps taps, $buttons back/home")
        record("stop", "", "", "$frames pictures, $rested rested, $handFrames with a hand, $tooClose too close, $taps taps, $buttons back/home, star $starFps fps while moving, $zoomFrames zoomed, camera $camSize")
        StarWidget.refresh(this)
    }

    /**
     * Paused (founder, Oct 27): the star goes, and the compass star's rays come out of the front camera's hole ([HoleRays]),
     * so whatever app is open nobody forgets Handloft is still on. The hole comes from the phone's cutout: phones only give a
     * rough box around it, so the hole is taken as the box's middle, at most 60 px across (POCO box 56 wide = its hole; the
     * 8T's box is 165 x 103). No cutout: a little right of the middle of the top bar.
     */
    private var badge: View? = null
    private fun sleepBadge(on: Boolean) {
        val wm = getSystemService(WindowManager::class.java)
        if (on && running && badge == null) {
            val barId = resources.getIdentifier("status_bar_height", "dimen", "android")
            val bar = if (barId > 0) resources.getDimensionPixelSize(barId) else (24 * resources.displayMetrics.density).toInt()
            // The hole is on whichever edge the screen has turned it to (founder, Oct 29: on a full-screen video the rays
            // stayed where the hole had been): the cutout box touching an edge, and which edge it is.
            val (sw, sh) = screenNow()
            val box = runCatching { wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects?.firstOrNull {
                it.top <= 0 || it.left <= 0 || it.right >= sw || it.bottom >= sh } }.getOrNull()
            val edge = when { box == null || box.top <= 0 -> 0; box.left <= 0 -> 1; box.right >= sw -> 3; else -> 2 }  // top, left, bottom, right
            val hole = if (box != null) minOf(box.width(), box.height(), 60) / 2f else bar * 0.22f
            // The 8T's box is far bigger than its hole: on its middle the hole sat in the star's lower-right quarter (founder,
            // Oct 28), so it moves down and right (as the phone stands upright). Test phones can fine-tune it: adb prefs
            // "holeDx"/"holeDy" in px. On a turned screen the same nudge is turned with it.
            val p = getSharedPreferences("app", Context.MODE_PRIVATE)
            val is8T = Build.MODEL.startsWith("KB200")
            val ndx = p.getInt("holeDx", if (is8T) 17 else 0); val ndy = p.getInt("holeDy", if (is8T) 17 else 0)
            val (dx, dy) = when (edge) { 1 -> ndy to -ndx; 2 -> -ndx to -ndy; 3 -> -ndy to ndx; else -> ndx to ndy }
            // across the edge: no deeper than the middle of the bar's height (the 8T's box is deeper than its hole)
            val cx = when { box == null -> sw * 0.58f; edge == 1 -> minOf(box.exactCenterX(), bar / 2f); edge == 3 -> maxOf(box.exactCenterX(), sw - bar / 2f); else -> box.exactCenterX() } + dx
            val cy = when { box == null -> bar / 2f; edge == 0 -> minOf(box.exactCenterY(), bar / 2f); edge == 2 -> maxOf(box.exactCenterY(), sh - bar / 2f); else -> box.exactCenterY() } + dy
            val side = (hole * 5.6f).toInt()
            val v = HoleRays(this, hole)
            runCatching {
                wm.addView(v, WindowManager.LayoutParams(side, side, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = (cx - side / 2f).toInt(); y = (cy - side / 2f).toInt()
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                })
                badge = v
                record("paused rays", "${cx.toInt()},${cy.toInt()}", topApp, "hole ${(hole * 2).toInt()} px" + (box?.let { ", cutout box ${it.width()}x${it.height()} at ${it.left},${it.top}" } ?: ", no cutout"))
            }
        } else if (!on) {
            badge?.let { runCatching { wm.removeView(it) } }
            badge = null
        }
    }

    /** Test phones only: "handview" (adb) keeps the hand view on for recorded test sessions; off by default. */
    private fun handViewPref() = getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("handview", false)

    /** The small corner picture of the hand (HandView): added while watching and wanted, removed otherwise. */
    private fun showHandView(on: Boolean) {
        val wm = getSystemService(WindowManager::class.java)
        if (on && running && handView == null) {
            val d = resources.displayMetrics.density
            val hv = HandView(this)
            runCatching {
                wm.addView(hv, WindowManager.LayoutParams((120 * d).toInt(), (170 * d).toInt(),
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT).apply { gravity = Gravity.BOTTOM or Gravity.START; x = (8 * d).toInt(); y = (90 * d).toInt() })
                handView = hv
            }
        } else if (!on || !running) {
            handView?.let { runCatching { wm.removeView(it) } }
            handView = null
        }
    }

    /** The square to read around the followed hand (pixels: left, top, side), or null for the whole picture. */
    private fun zoomCrop(w: Int, h: Int, now: Long): IntArray? {
        if (!followZoom && !sharpOn) return null
        frameNo++
        val b = handBox ?: return null
        // sharp zoom: the whole picture every 10th (other hands, the wake fist), far hands only, a wide square that stays put
        if (!followZoom) {
            if (now - handBoxAt > 500 || cropMissed || frameNo % 10 == 0) { farSq = null; return null }
            return Zoom.farSquare(w, h, b, farSq).also { farSq = it }
        }
        if (now - handBoxAt > 500 || cropMissed || frameNo % 5 == 0) return null
        val short = minOf(w, h)
        val side = (maxOf((b[2] - b[0]) * w, (b[3] - b[1]) * h) * 2.4f).coerceAtLeast(0.2f * short).toInt()
        if (side >= 0.85f * short) return null   // a near hand already fills the picture
        val cx = (b[0] + b[2]) / 2 * w; val cy = (b[1] + b[3]) / 2 * h
        return intArrayOf((cx - side / 2).toInt().coerceIn(0, w - side), (cy - side / 2).toInt().coerceIn(0, h - side), side)
    }

    /**
     * Hand size (as an open palm facing the camera, [Gestures.steadySize]) to cm, from the founder's hand on a tape measure
     * (Oct 27, open palm at 30 cm and 1 m): POCO 0.285 and 0.09, 8T 0.33 and 0.11. Other phones: a middle guess. Another
     * person's hand can be ~15% bigger or smaller, so this is "about".
     */
    private fun cmFor(s: Float): Float {
        if (s <= 1e-3f) return 0f
        val cm = when (Build.MODEL) { "2312FPCA6G" -> 9.2f / s - 2f; "KB2007" -> 11.6f / s - 5f; else -> 10f / s }
        return cm.coerceIn(5f, 500f)
    }

    /** One face reading on the face thread; a wink is done on the main thread like any hand sign. */
    private fun readFace(img: Bitmap, ts: Long) {
        if (!running) return
        val f = face ?: Face(this).also { face = it; main.post { record("face reader", "", "", "ready (${it.engine})") } }
        val r = f.read(img, ts)
        // the teach screen also hears when the camera found NO face while pointing (a hand too close hides it: POCO, Dec 1)
        if (r == null) { faceSink?.let { sink -> main.post { sink(null, 0f, 0f) } }; return }
        val now = SystemClock.uptimeMillis()
        val sp = starAt(now)
        // the star's place is already a share of the screen (0..1); 0.86/0.87 divided it by the screen size again, so it was
        // always ~0: the teach step never saw the star on its circle (POCO, Dec 2: 95 s on the top step, "nothing happens")
        val y = sp?.y ?: 0.5f; val x = sp?.x ?: 0.5f
        faceSink?.let { sink -> main.post { sink(r, x, y) }; return }
        if (!winksOn && testSink == null) return
        val ev = faceSigns.frame(r, now, pointing = now - pointingAt < 300, handUp = now - handUpAt < 400, starAt = ::starAt, starY = y) ?: return
        main.post {
            if (!running || pointer.asleep) return@post
            val tapAt = (ev as FaceSigns.Ev.Wink).at
            testSink?.let { sink -> sink(TestPlan.Seen(now, starAt(now), "WINK", tapAt)); return@post }
            dot?.show(Pointer.Out(tapAt.x, tapAt.y, Pointer.Look.TAPPED, tapAt)); tap(tapAt, "wink")
        }
    }

    private fun makeLandmarker(): HandLandmarker {
        fun build(d: Delegate): HandLandmarker = HandLandmarker.createFromOptions(this,
            HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(d).build())
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.6f).setMinHandPresenceConfidence(0.6f).setMinTrackingConfidence(0.5f)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setResultListener { r, _ -> handle(r) }
                .setErrorListener { e -> error("tracker: ${e.message}") }
                .build())
        return try { build(Delegate.GPU).also { delegate = "GPU" } }
        catch (e: Exception) { delegate = "CPU"; build(Delegate.CPU) }
    }

    private fun handle(r: HandLandmarkerResult) {
        val now = SystemClock.uptimeMillis()
        frames++
        if (r.landmarks().isNotEmpty()) anyHandAt = now
        // a zoomed picture: its hand points put back where they are in the whole picture, so every rule below is unchanged
        val crop = crops.remove(r.timestampMs())
        if (crops.size > 40) crops.keys.filter { it < r.timestampMs() }.forEach { crops.remove(it) }
        val hands = r.landmarks().map { h -> h.map {
            if (crop == null) P(it.x(), it.y(), it.z()) else P(crop[0] + it.x() * crop[2], crop[1] + it.y() * crop[3], it.z() * crop[2]) } }
        if (crop != null) { zoomFrames++; cropMissed = hands.isEmpty() } else if (hands.isNotEmpty()) cropMissed = false
        val labels = r.handedness().map { it.firstOrNull()?.categoryName() ?: "" }
        if (now < choosingUntil) choosing(hands, labels, now)
        val shapes = r.worldLandmarks().map { h -> Gestures.palmShape(h.map { P(it.x(), it.y(), it.z()) }) }
        if (now < choosingUntil && hands.size == 1) shapes.getOrNull(0)?.let { chooseShapes += it }
        val idx = owner(hands, labels, now)
        val seen = idx?.let { hands[it] }
        shapeLog(idx, shapes, now)
        // hand lost / found (founder, Oct 29: far away the star was lost and slow to find the hand again)
        if (seen != null) {
            if (lostAt > 0 && now - lostAt > 1000) {
                val gap = (now - lostAt) / 1000f; val skipped = notTaken
                main.post { record("hand found", "", topApp, "after %.1f s; %d pictures had a hand not taken".format(Locale.US, gap, skipped)) }
            }
            lostAt = 0; notTaken = 0
        } else {
            if (hands.isNotEmpty()) notTaken++
            if (followedAt > 0 && lostAt == 0L && now - followedAt > 1000) {
                lostAt = followedAt; val cm = lastCm.toInt(); val others = hands.size
                main.post { record("hand lost", "", topApp, "last at about $cm cm; hands in view now $others") }
            }
        }
        seen?.let { followed = it[0]; followedAt = now }
        val size = seen?.let { Gestures.handSize(it) } ?: 0f
        if (seen != null) {
            lastSize = size
            handBox = floatArrayOf(seen.minOf { it.x }, seen.minOf { it.y }, seen.maxOf { it.x }, seen.maxOf { it.y }); handBoxAt = now
            val world = r.worldLandmarks().getOrNull(idx!!)?.map { P(it.x(), it.y(), it.z()) }
            val cm = cmFor(if (world != null && world.size == 21) Gestures.steadySize(seen, world, aspect) else size)
            lastCm = if (lastCm == 0f) cm else lastCm + (cm - lastCm) * 0.3f
        }
        // A hand this big is holding or typing on the phone; this small is not the pointing hand (far away, or
        // something else read as a hand). Both ignored.
        val lm = seen?.takeIf { size <= Gestures.TOO_CLOSE && size >= Gestures.TOO_SMALL }
        if (seen != null && lm == null) tooClose++
        val pinchNow = lm?.let { Gestures.pinch(it) }
        // Thumb on the index tip is a pinch with the middle finger up, not a victory sign (it made taps instead of pages).
        var g = lm?.let { Gestures.classify(it, aspect) }?.let { if (it == "PEACE" && pinchNow!!.ratio < Pointer.PINCH_OFF) "OTHER" else it }
        // The founder's personal signs count only on his phones (app setting "personal", switched on over adb); elsewhere
        // horns and the middle finger are nothing, and the Vulcan salute stays an open hand.
        if (g == "OPEN" && signs.app("VULCAN").isNotEmpty() && Gestures.vulcan(Gestures.gaps(lm!!, aspect))) g = "VULCAN"
        // An open hand that isn't clearly stretched is a relaxed hand, not Back: written once per pose, to tune it
        if (g == "OPEN" && !Gestures.openStrong(lm!!)) {
            g = "OTHER"
            if (!looseOpenSeen) { looseOpenSeen = true; lastOpenNums = Gestures.fingerReport(lm); main.post { record("back loose", "", topApp, Gestures.fingerReport(lm)) } }
        } else if (g == "OPEN") { looseOpenSeen = false; lastOpenNums = Gestures.fingerReport(lm!!) } else if (g != "OTHER") looseOpenSeen = false
        // a middle finger up that still wasn't read as one: written once per pose, to tune it
        if (personal && lm != null && g == "OTHER" && lm[12].y < minOf(lm[8].y, lm[16].y, lm[20].y) - 0.5f * Gestures.handSize(lm)) {
            if (!birdMissSeen) { birdMissSeen = true; main.post { record("bird missed", "", topApp, Gestures.fingerReport(lm)) } }
        } else birdMissSeen = false
        // a little finger up that still wasn't read as one: written once per pose, to tune it
        if (lm != null && g == "OTHER" && lm[20].y < minOf(lm[8].y, lm[12].y) - 0.2f * Gestures.handSize(lm)) {
            if (!pinkyMissSeen) { pinkyMissSeen = true; main.post { record("pinky missed", "", topApp, Gestures.fingerReport(lm)) } }
        } else pinkyMissSeen = false
        // thumb and little finger out, the rest curled, but not read as hang loose: written once per pose, to tune it
        if (lm != null && g != "LOOSE" && Gestures.thumbOut(lm) && lm[20].y < minOf(lm[8].y, lm[12].y) - 0.2f * Gestures.handSize(lm) &&
            lm[8].y > lm[5].y - 0.3f * Gestures.handSize(lm)) {
            if (!looseMissSeen) { looseMissSeen = true; main.post { record("loose missed", "", topApp, "read as $g; " + Gestures.fingerReport(lm)) } }
        } else looseMissSeen = false
        // MY SIGNS: an optional sign with no job is nothing; the middle finger counts only on the founder's phones
        if (g == "HORNS" && signs.app("HORNS").isEmpty() || g == "BIRD" && !personal) g = "OTHER"
        // the thumb numbers of every fist-like pose, for the Home, sleep and mic lines (to tell the three apart from real hands)
        if (lm != null && (g == "THUMB" || g == "FIST" || g == "MIC" || g == "HITCH")) lastThumbNums = Gestures.thumbNumbers(lm, aspect)
        // an upright fist with the thumb up a little that was not read as the mic: written once per pose, to tune it
        if (lm != null && (g == "FIST" || g == "OTHER" || g == "HITCH") && Gestures.thumbNear(lm).first < Gestures.HITCH_NEAR) {
            if (!micMissSeen) { micMissSeen = true; main.post { record("mic missed", "", topApp, "read as $g; " + Gestures.thumbNumbers(lm, aspect)) } }
        } else if (g != "FIST" && g != "OTHER") micMissSeen = false
        // a thumb out from a fist but between sideways and up (neither sign): written once per pose with its angle, to tune it
        if (lm != null && g == "OTHER" && Gestures.classify(lm, aspect) == "OTHER" && Gestures.thumbOut(lm) &&
            Gestures.fingerReport(lm).split(" ").take(4).all { (it.toFloatOrNull() ?: 9f) < Gestures.EXTEND_RATIO }) {
            if (!thumbMissSeen) { thumbMissSeen = true; main.post { record("thumb between", "", topApp, "angle %.0f°; ".format(Locale.US, Gestures.thumbAngle(lm, aspect)) + Gestures.fingerReport(lm)) } }
        } else thumbMissSeen = false
        if (lm != null && (g == "THUMB" || g == "HITCH")) lastThumbAngle = Gestures.thumbAngle(lm, aspect)
        // the L: its thumb-to-index angle kept for the log; a point with the thumb out that is not an L written once per pose
        if (lm != null && g == "L") lastLAngle = Gestures.thumbIndexAngle(lm, aspect)
        if (lm != null && g == "POINT" && Gestures.thumbGap(lm) >= 0.6f) {
            if (!lMissSeen) { lMissSeen = true; main.post { record("L missed", "", topApp, "thumb to index %.0f°; ".format(Locale.US, Gestures.thumbIndexAngle(lm, aspect)) + Gestures.fingerReport(lm)) } }
        } else if (g != "POINT") lMissSeen = false
        // Two fingers held together (a cigarette, combing hair) are not a victory sign: written once per pose.
        if (g == "PEACE") {
            lastSpread = Gestures.spread(lm!!, aspect)
            if (lastSpread < vMin) {
                g = "OTHER"
                if (!narrowSeen && !pointer.asleep) { narrowSeen = true; main.post { record("v refused", "", topApp, "fingers together %.0f°".format(Locale.US, lastSpread)) } }
            } else narrowSeen = false
        } else if (g != null) narrowSeen = false
        // A resting arm (the hand lying on the crossed arms or hanging down) makes no sign: written once per pose, to tune it
        lastArm = lm?.let { Gestures.armAngle(it, aspect) } ?: -1f
        if (lm != null && g in Gestures.ARM_SIGNS && lastArm > Gestures.ARM_MAX_DEG) {
            if (!armDownSeen) { armDownSeen = true; val was = g; main.post { record("arm down", "", topApp, "read as $was; " + Gestures.fingerReport(lm)) } }
            g = "OTHER"
        } else if (g != "OTHER") armDownSeen = false
        // The pause and wake fist only counts held upright: a tilted, relaxed or downward fist does nothing (written once per pose)
        if (lm != null && (g == "FIST" || pointer.asleep && g == "MIC") && lastArm > Gestures.PAUSE_ARM_MAX_DEG) {
            if (!fistTiltSeen) { fistTiltSeen = true; val was = g; main.post { record("pause refused", "", topApp, "fist not upright, read as $was; " + Gestures.fingerReport(lm)) } }
            g = "OTHER"
        } else if (g == "FIST" || g == "MIC") fistTiltSeen = false
        if (lm != null) handFrames++
        gesture = g ?: "-"
        // Not held to the screen's edges: a page started near an edge still measures the whole move.
        if (lm != null) sizeAvg = if (sizeAvg == 0f) size else sizeAvg + (size - sizeAvg) * 0.05f
        val gain = Gestures.reach(sizeAvg)
        // a page starts only from the OK ring (other three fingers up). A fist with the thumb on the index tip looked like the
        // curled pinch and paged on its own (POCO log Oct 26, ~15 times with "no fingers shown"); once a page drag runs it may continue.
        val pin = pinchNow?.takeIf { it.ok || pointer.dragging }?.let { it.copy(point = Gestures.toScreen(toDisp(it.point), clamp = false, gain = gain)) }
        lm?.let { main.post { meter(it[9], now) } } ?: if (now - followedAt > 3000 && meterAt != null) main.post { meter(null, now) } else Unit
        var out = pointer.frame(g, lm?.let { Gestures.toScreen(toDisp(it[8]), gain = gain) }, now, pin, lm?.get(9)?.y, lm?.let { Gestures.handSize(it) } ?: 0f, gain)
        if (out.action == "ZOOM") out = out.copy(action = if (zoomNextBig()) "ZOOM_BIG" else "ZOOM_SMALL")
        // FACE SIGN: only pointing lets the face be read and a wink tap (handUpAt is kept for the log only)
        if (lm != null && lastArm <= Gestures.ARM_MAX_DEG && !pointer.dragging) handUpAt = now
        if (g == "POINT") pointingAt = now
        if (out.look != Pointer.Look.HIDDEN && out.look != Pointer.Look.ASLEEP) synchronized(starHist) {
            starHist.addLast(Triple(now, out.x, out.y)); while (starHist.size > 40) starHist.removeFirst() }
        handView?.set(seen, if (seen == null) "no hand" else (g ?: "ignored") + (if (lm != null) "  V %.0f°".format(Locale.US, Gestures.spread(lm, aspect)) else "") +
            (if (lm != null && (g == "OPEN" || g == "VULCAN")) Gestures.gaps(lm, aspect).let { "  %.0f/%.0f/%.0f".format(Locale.US, it.first, it.second, it.third) } else "") +
            "  x%.1f".format(Locale.US, gain) + if (pointer.asleep) "  zz" else "")
        val shapeNow = if (testSink != null && lm != null && (out.action != null || out.tap != null || out.flick != null)) "$g ${Gestures.fingerReport(lm)}" else ""
        main.post {
            // no maps app on the phone: the star doesn't depart (Chat, Oct 25)
            // a sign of the paid part after the free days: the star doesn't depart either
            val closed = testSink == null && out.action?.let { shut(it) } == true
            dot?.show(if (closed || out.action == "MAPS" && mapsIntent() == null) out.copy(action = null) else out)
            // Self-test running: only report what was understood; nothing is really tapped, paged or pressed.
            testSink?.let { sink ->
                val action = when { out.tap != null -> "TAP"; out.flick != null -> out.flick; out.action?.startsWith("ZOOM") == true -> "ZOOM"; else -> out.action }
                // except the volume: it really changes, so the self-test can see that "down" goes down (Oct 26); the test puts it back
                if ((action == "VOL_UP" || action == "VOL_DOWN") && !practicing) button(action)
                sink(TestPlan.Seen(now, if (out.look == Pointer.Look.HIDDEN) null else P(out.x, out.y), action, out.tap,
                    hands.size, if (hands.size >= 2) Gestures.wristGap(hands[0], hands[1], aspect) else -1f, shapeNow))
                return@post
            }
            out.tap?.let { tap(it) }
            if (out.action == "SLEEP" || out.action == "WAKE") { sleep(out.action == "SLEEP"); return@post }
            out.action?.let { button(it) }
            out.flick?.let { page(it) }
        }
    }

    private fun tap(p: P, how: String = "V") {
        var x = (p.x * screenW).coerceIn(1f, screenW - 1f)
        var y = (p.y * screenH).coerceIn(1f, screenH - 1f)
        // a small Skip / Close / X button right beside the star takes the tap (founder, Oct 29: skipping ads and closing
        // small windows was "hellish")
        val near = smallButtonNear(x, y)
        if (near != null) { x = near.second; y = near.third }
        // On a YouTube video only the MIDDLE plays or pauses with one sign (v0.61). Until v0.68 the whole video did, so
        // "Skip ad", forward, rewind and the mini player's X could never be tapped (founder, Oct 29: "it gets paused anywhere I clicked").
        if (near == null && youtubeOnScreen()) videoBounds()?.takeIf { it.contains(x.toInt(), y.toInt()) }?.let { v ->
            val dx = x - v.exactCenterX(); val midRow = kotlin.math.abs(y - v.exactCenterY()) <= VIDEO_MIDDLE_Y * v.height()
            // a video as wide as the screen, upright or sideways (founder, Oct 29: next / previous never worked, the old middle
            // covered them sideways, and upright the second sign came too late or off the button)
            val wide = v.width() >= screenNow().first * 0.9f
            val skip = SKIP_DP * resources.displayMetrics.density
            if (midRow && kotlin.math.abs(dx) <= (if (wide) SKIP_MIDDLE * skip else VIDEO_MIDDLE_X * v.width())) { videoTap(v); return }
            if (wide && midRow && kotlin.math.abs(dx) <= SKIP_REACH * skip) { videoSkip(v, dx > 0); return }
            videoTouched = android.os.SystemClock.uptimeMillis()   // YouTube's buttons come up (or go) with this touch
        }
        val path = Path().apply { moveTo(x, y) }
        val app = topApp
        val v = (if (how == "V") "V %.0f°".format(Locale.US, lastSpread) else "by $how") + (near?.let { ", on the button \"${it.first}\"" } ?: "")
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { record("tap", "${x.toInt()},${y.toInt()}", app, "done, $v") }
                override fun onCancelled(g: GestureDescription?) { record("tap", "${x.toInt()},${y.toInt()}", app, "CANCELLED, $v") }
            }, null)
        taps++
        sounds.play(Sounds.S.TAP)
        buzz()
    }

    /**
     * The victory on a YouTube video plays or pauses it with ONE sign (founder, Oct 27: 8 victories never paused it; a
     * first touch only shows YouTube's buttons, which hide again ~3 s later). Buttons likely hidden: a touch to show them,
     * then the middle (play/pause). Buttons still up (a touch < 2.5 s ago) or paused by us (YouTube keeps them up while
     * paused): the middle only.
     */
    /** YouTube's own window on screen (the "app in front" can be the keyboard: POCO Oct 27, every test tap said latin). */
    private fun youtubeOnScreen(): Boolean = runCatching {
        windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName == YOUTUBE }
    }.getOrDefault(false)
    private var videoTouched = 0L
    private var videoPausedByUs = false
    private fun videoTap(v: android.graphics.Rect) {
        val app = YOUTUBE
        val cx = v.exactCenterX(); val cy = v.exactCenterY()
        val now = android.os.SystemClock.uptimeMillis()
        val showing = videoPausedByUs || now - videoTouched < 2500
        if (showing) tapAt(cx, cy) else { tapAt(cx, cy); main.postDelayed({ tapAt(cx, cy) }, 450) }
        videoPausedByUs = !videoPausedByUs
        videoTouched = now + if (showing) 0 else 450
        record("tap", "${cx.toInt()},${cy.toInt()}", app, "video " + (if (videoPausedByUs) "pause" else "play") +
            (if (showing) " (buttons up: the middle only)" else " (a touch for the buttons, then the middle)") + ", V %.0f°".format(Locale.US, lastSpread))
        taps++
        sounds.play(Sounds.S.TAP)
        buzz()
    }

    /** Next (right of the middle) or previous video with ONE sign: buttons likely hidden = a touch to show them, then the button. */
    private fun videoSkip(v: android.graphics.Rect, next: Boolean) {
        val bx = v.exactCenterX() + (if (next) 1 else -1) * SKIP_DP * resources.displayMetrics.density; val by = v.exactCenterY()
        val now = android.os.SystemClock.uptimeMillis()
        val showing = videoPausedByUs || now - videoTouched < 2500
        if (showing) tapAt(bx, by) else { tapAt(bx, by); main.postDelayed({ tapAt(bx, by) }, 450) }
        videoPausedByUs = false   // a new video starts playing
        videoTouched = now + if (showing) 0 else 450
        record("tap", "${bx.toInt()},${by.toInt()}", YOUTUBE, (if (next) "next video" else "previous video") +
            (if (showing) " (buttons up: the button only)" else " (a touch for the buttons, then the button)") + ", V %.0f°".format(Locale.US, lastSpread))
        taps++
        sounds.play(Sounds.S.TAP)
        buzz()
    }

    /**
     * About one page in [dir] (UP, DOWN, LEFT, RIGHT = the way the hand moved, like a finger swipe): the finger
     * slides 70% of the screen, then rests still for a moment before lifting so the app gets no fling and
     * stops after one page. Kept off the edges (top edge = notification shade, sides and bottom = phone gestures).
     */
    private fun page(dir: String) {
        // on a YouTube video (not the mini player) the hand to the right = forward 10 s, to the left = back 10 s: YouTube has
        // no such buttons on a full-screen video, only its double tap on either side (founder, Oct 29: route 2, the page signs)
        if ((dir == "LEFT" || dir == "RIGHT") && youtubeOnScreen()) videoBounds()?.takeIf { it.width() >= screenW / 2 }?.let { jump(it, dir == "RIGHT"); return }
        val w = screenW.toFloat(); val h = screenH.toFloat()
        val (from, to) = when (dir) {
            "UP" -> (w / 2 to h * 0.85f) to (w / 2 to h * 0.15f)
            "DOWN" -> (w / 2 to h * 0.15f) to (w / 2 to h * 0.85f)
            "LEFT" -> (w * 0.85f to h / 2) to (w * 0.15f to h / 2)
            else -> (w * 0.15f to h / 2) to (w * 0.85f to h / 2)
        }
        val app = topApp
        val slide = GestureDescription.StrokeDescription(Path().apply { moveTo(from.first, from.second); lineTo(to.first, to.second) }, 0, 450, true)
        fun done(result: String) = record("page ${dir.lowercase()}", "", app, result)
        dispatchGesture(GestureDescription.Builder().addStroke(slide).build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                val rest = slide.continueStroke(Path().apply { moveTo(to.first, to.second) }, 0, 150, false)
                dispatchGesture(GestureDescription.Builder().addStroke(rest).build(), object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) = done("done")
                    override fun onCancelled(g: GestureDescription?) = done("CANCELLED at the end")
                }, null)
            }
            override fun onCancelled(g: GestureDescription?) = done("CANCELLED")
        }, null)
        // the star rises for a page up or to the right, falls for down or to the left (Chat's two page sounds)
        sounds.play(if (dir == "UP" || dir == "RIGHT") Sounds.S.PAGE_UP else Sounds.S.PAGE_DOWN)
        buzz()
    }

    private var lockedToast: android.widget.Toast? = null
    private fun shut(action: String) = !Full.open(this) && Full.paid(action, caster.casting())

    /** BACK or HOME, as if the phone's own button was pressed; CAST = to the TV or stop. */
    private fun button(which: String) {
        if (shut(which)) {   // Play app, free days over: a soft note, and once a day the screen that says what the payment opens; else a short message
            sounds.play(Sounds.S.LOST)
            if (Full.askNow(this)) runCatching { startActivity(Intent(this, FullActivity::class.java).putExtra(FullActivity.SIGN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            else {
                lockedToast?.cancel()   // the newest sign's words, never a queue of old ones
                val (en, es) = Full.lockedText(which)
                lockedToast = android.widget.Toast.makeText(this, Lang.t(en, es), android.widget.Toast.LENGTH_SHORT).also { it.show() }
            }
            return
        }
        if (which == "CAST") { caster.toggle(); sounds.play(Sounds.S.CAST); buzz(); return }
        if (which.startsWith("APP:")) { personalApp(which.removePrefix("APP:")); return }
        if (which == "MAPS") { maps(); return }
        if (which.startsWith("ZOOM_")) { zoom(which == "ZOOM_BIG"); return }
        if (which == "MIC") { mic(); return }
        if (which.startsWith("VOL_")) {   // the lone little finger: media volume one notch, with the phone's own volume bar
            val up = which == "VOL_UP"
            getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_MUSIC,
                if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            sounds.play(if (up) Sounds.S.TICK_UP else Sounds.S.TICK_DOWN)
            record(if (up) "volume up" else "volume down", "", topApp, "done")
            return
        }
        val app = topApp
        if (which == "HOME") { home(app, 0, "thumb %.0f°; $lastThumbNums".format(Locale.US, lastThumbAngle)) }
        else {
            val ok = performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            record("back", "", app, (if (ok) "done" else "REFUSED") + if (lastOpenNums.isNotEmpty()) "; $lastOpenNums" else "")
        }
        buttons++
        sounds.play(if (which == "BACK") Sounds.S.BACK else Sounds.S.HOME)
        buzz()
    }

    /**
     * Home (founder, Oct 26: "sometimes it just takes me back one step"): sent, then 0.6 s later the app in front is checked;
     * not the home screen yet (an app or keyboard was still closing) = sent again, up to 2 more times. Logged as
     * "home ok" / "home retried N" / "home failed", with the app it started from.
     */
    private fun home(from: String, tries: Int, nums: String) {
        val ok = performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        main.postDelayed({
            val front = rootInActiveWindow?.packageName?.toString() ?: topApp
            val launcher = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
            when {
                front == launcher -> {
                    // the POCO launcher sends no window event of its own, so the old app stayed "in front" in the log
                    if (topApp == from) topApp = launcher
                    record("home", "", from, (if (tries == 0) "ok" else "retried $tries") + "; $nums")
                    appSearchWatch(from, System.currentTimeMillis() + 1400)
                }
                tries < 2 -> home(from, tries + 1, nums)
                else -> record("home", "", from, "failed" + (if (!ok) " (REFUSED)" else "") + ", in front: $front; $nums")
            }
        }, 600)
    }

    /**
     * POCO Oct 27: twice in ~9 Homes, Xiaomi's app search (com.mi.appfinder) came up ~0.9 s after a good Home, with no touch
     * from Handloft. Its window belongs to the launcher's package, so only the window event names it. Up to 2 s after the
     * Home: app search in front = Back (test door, POCO 16:34: a second Home within ~1 s of the first does nothing, Back
     * closes it), then Home if it is still there.
     */
    private fun appSearchWatch(from: String, until: Long) {
        main.postDelayed({
            if (topApp == APP_SEARCH) {
                // what it really is on screen (an activity of its own, or the launcher's overlay window): for the log
                val seen = runCatching { windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                    .joinToString(" + ") { "${it.title}/${it.root?.packageName}" } }.getOrDefault("?").replace(',', ';')
                fun front() = rootInActiveWindow?.packageName?.toString() ?: "?"
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                main.postDelayed({
                    if (front() != APP_SEARCH) { topApp = front(); record("home", "", from, "app search opened, closed by Back ($seen)"); return@postDelayed }
                    performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    main.postDelayed({
                        val f = front(); if (f != APP_SEARCH) topApp = f
                        record("home", "", from, (if (f == APP_SEARCH) "app search opened, Back and Home DID NOT CLOSE IT" else "app search opened, closed by Home") + " ($seen)")
                    }, 600)
                }, 600)
            } else if (System.currentTimeMillis() < until) appSearchWatch(from, until)
        }, 200)
    }

    /** The pause sign: asleep = nothing fires (two short buzzes), awake again = one. The camera keeps watching for the wake fist. */
    private fun sleep(asleep: Boolean) {
        sleepBadge(asleep)
        record(if (asleep) "sleep" else "wake", "", topApp, "fist held 1.5 s; $lastThumbNums")
        getSystemService(NotificationManager::class.java).notify(1, notification())
        sounds.play(if (asleep) Sounds.S.SLEEP else Sounds.S.WAKE)
        if (asleep) runCatching {
            getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 30, 90, 30), -1))
        } else buzz()
    }

    /** The founder's personal signs: horns = YouTube Music, Vulcan salute = Claude, middle finger = a choice of Meta's three apps,
     *  hang loose = WhatsApp or the contacts. (The hitchhiker is for everyone: [maps].) */
    private fun personalApp(sign: String) {
        val app = topApp
        var how = ""
        val i = when (sign) {
            "HORNS", "VULCAN" -> signs.app(sign).let { how = " $it"; packageManager.getLaunchIntentForPackage(it)
                // horns = the person's music app (founder, Dec 20: "any music app of choice"); if the chosen one isn't on this
                // phone, the phone's own music app
                ?: (if (sign == "HORNS") Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC).also { how += " (not installed: phone's music app)" } else null) }
            "BIRD" -> Intent(this, PickerActivity::class.java)
            // CALL (hang loose): the app chosen under CALL APP on Home. Default = the phone's own Phone app (no permission needed);
            // the founder's rule = WhatsApp's chats on wifi, the contacts without (only the network state is read).
            "LOOSE" -> when (val c = signs.call()) {
                Signs.CALL_PHONE -> { how = " phone app"; Intent(Intent.ACTION_DIAL) }
                Signs.CALL_CONTACTS -> { how = " contacts"; Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS) }
                Signs.CALL_RULE -> if (onWifi()) { how = " whatsapp (wifi)"; packageManager.getLaunchIntentForPackage("com.whatsapp") }
                    else { how = " contacts (no wifi)"; Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS) }
                else -> { how = " $c"; packageManager.getLaunchIntentForPackage(c) }
            }
            else -> null
        }
        val ok = i != null && runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        record(if (sign == "LOOSE") "call" else sign.lowercase(), "", app, (if (ok) "opened" else "NOT OPENED") + how)
        buttons++
        if (ok) sounds.play(Sounds.S.OPEN)
        buzz()
    }

    /** The hitchhiker (everyone): the phone's own maps app through a standard "geo:" link, so it is the user's choice
     *  (or Android asks once). No permission needed. Null when no app on the phone takes map links. */
    private fun mapsIntent(): Intent? = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q="))
        .takeIf { it.resolveActivity(packageManager) != null }

    private fun maps() {
        val app = topApp
        val i = mapsIntent()
        if (i == null) {
            record("hitchhiker", "", app, "NO MAPS APP, thumb %.0f°".format(Locale.US, lastThumbAngle))
            android.widget.Toast.makeText(this, Lang.t("No maps app found", "No hay app de mapas"), android.widget.Toast.LENGTH_SHORT).show()
            sounds.play(Sounds.S.LOST)
            return
        }
        // which app answers: the default maps app, or "android" when the phone asks which one
        val who = packageManager.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName ?: "?"
        val ok = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        record("hitchhiker", "", app, (if (ok) "opened maps ($who)" else "NOT OPENED") + ", thumb %.0f°; $lastThumbNums".format(Locale.US, lastThumbAngle))
        buttons++
        if (ok) sounds.play(Sounds.S.OPEN)
        buzz()
    }

    /** The L (founder, Oct 26): big or small, each L the opposite of the last one in the same app; a new app starts with big. */
    private var zoomApp = ""
    private var zoomBig = false
    private fun zoomNextBig(): Boolean = topApp != zoomApp || !zoomBig

    /**
     * The app's own full-screen / enlarge button (English and Spanish words, read from the screen like the Cast screen),
     * tapped; a video with no button: [videoZoom]; nothing of either (photos, maps, web pages): two fingers spread apart
     * (big) or pinch together (small) around the middle of the screen.
     */
    private fun zoom(bigHint: Boolean) {
        // YouTube hides its player buttons from accessibility (POCO Oct 27: only "Video player" and the time bar), and the
        // two-finger spread in the middle of the screen grew the comments instead. A video on screen: work on the video.
        if (labelled(SMALL_WORDS, emptyList()) == null && labelled(BIG_WORDS, SMALL_WORDS) == null) {
            // YouTube sideways with its video box not found (POCO Oct 29 20:19: "no video", so two fingers spread on the
            // full-screen video and YouTube zoomed it in to fill): the video IS the screen there, never spread on it
            val v = videoBounds() ?: screenNow().let { (sw, sh) -> if (sw > sh && youtubeOnScreen()) android.graphics.Rect(0, 0, sw, sh) else null }
            if (v != null) { videoZoom(v); return }
        }
        zoomNow(bigHint, "")
    }

    /** Full = 90% of one side and 60% of the other (a 16:9 video full on a 20:9 phone is only 80% wide, POCO Oct 27). */
    private fun isFull(v: android.graphics.Rect): Boolean {
        val (sw, sh) = screenNow()
        val w = v.width() / sw.toFloat(); val h = v.height() / sh.toFloat()
        return (w >= 0.9f && h >= 0.6f) || (h >= 0.9f && w >= 0.6f)
    }
    /** YouTube's own double tap, on the right quarter of the video (forward 10 s) or the left (back 10 s): two short touches 150 ms apart. */
    private fun jump(v: android.graphics.Rect, forward: Boolean) {
        val x = v.left + v.width() * (if (forward) 0.82f else 0.18f); val y = v.exactCenterY()
        fun touch(at: Long) = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, at, 50)
        val app = YOUTUBE
        val what = if (forward) "jump forward" else "jump back"
        dispatchGesture(GestureDescription.Builder().addStroke(touch(0)).addStroke(touch(150)).build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { record(what, "${x.toInt()},${y.toInt()}", app, "done, double tap on the video") }
            override fun onCancelled(g: GestureDescription?) { record(what, "${x.toInt()},${y.toInt()}", app, "CANCELLED") }
        }, null)
        sounds.play(if (forward) Sounds.S.PAGE_UP else Sounds.S.PAGE_DOWN)
        buzz()
    }

    private fun tapAt(x: Float, y: Float) = dispatchGesture(GestureDescription.Builder().addStroke(
        GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, 60)).build(), null, null)

    /**
     * Big or small by the video itself: a video filling the screen goes small, any other goes big. First the swipe YouTube
     * understands (up on the video = full screen, down = back; checked on the POCO Oct 27). If the video size has not
     * changed 1.5 s later: show the buttons and tap the full-screen corner (bottom right; POCO: 93%/86% of a small video,
     * 91%/74% of a full one). The line says whether the video really changed, not only that the touch was sent.
     */
    private fun videoZoom(v: android.graphics.Rect) {
        val app = topApp
        val vWhat = videoWhat
        val big = !isFull(v)
        val x = v.exactCenterX(); val h = v.height().toFloat()
        val (from, to) = if (big) v.top + h * 0.70f to v.top + h * 0.20f else v.top + h * 0.30f to v.top + h * 0.85f
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(
            Path().apply { moveTo(x, from); lineTo(x, to) }, 0, 250)).build(), null, null)
        zoomApp = app; zoomBig = big
        buttons++
        sounds.play(if (big) Sounds.S.PAGE_UP else Sounds.S.PAGE_DOWN)
        buzz()
        val angle = ", thumb to index %.0f°".format(Locale.US, lastLAngle)
        main.postDelayed({
            val now = videoBounds()
            if (now != null && isFull(now) == big) { record(if (big) "big" else "small", "", app, "swipe on the video, worked; ${sizeOf(v, vWhat)} -> ${sizeOf(now)}$angle"); return@postDelayed }
            val w = (now ?: v)
            tapAt(w.exactCenterX(), w.exactCenterY())
            main.postDelayed({
                val fx = if (big) 0.93f else 0.91f; val fy = if (big) 0.86f else 0.74f
                tapAt(w.left + w.width() * fx, w.top + w.height() * fy)
                main.postDelayed({
                    val after = videoBounds()
                    val ok = after != null && isFull(after) == big
                    record(if (big) "big" else "small", "", app, "swipe did nothing, corner tap " + (if (ok) "worked" else "DID NOT CHANGE THE VIDEO") + "; ${sizeOf(v, vWhat)} -> ${sizeOf(after)}" + angle)
                }, 1500)
            }, 600)
        }, 1500)
    }

    /** The button on screen decides the way: "exit full screen" showing = go small, a full-screen button = go big. */
    private fun zoomNow(bigHint: Boolean, note: String) {
        val app = topApp
        val exit = labelled(SMALL_WORDS, emptyList())
        val enter = if (exit == null) labelled(BIG_WORDS, SMALL_WORDS) else null
        val (big, how) = when {
            exit != null && exit.second.performAction(AccessibilityNodeInfo.ACTION_CLICK) -> false to "button \"${exit.first}\""
            enter != null && enter.second.performAction(AccessibilityNodeInfo.ACTION_CLICK) -> true to "button \"${enter.first}\""
            else -> { spread(bigHint); bigHint to "zoom gesture (${sizeOf(null)})" }
        }
        zoomApp = app; zoomBig = big
        record(if (big) "big" else "small", "", app, how + note + ", thumb to index %.0f°".format(Locale.US, lastLAngle))
        buttons++
        sounds.play(if (big) Sounds.S.PAGE_UP else Sounds.S.PAGE_DOWN)
        buzz()
    }

    /**
     * The video picture on screen: the biggest video surface, else the SMALLEST view whose id says player (at least a fifth
     * of the screen wide and a tenth high). Accessibility usually hides YouTube's real surface, and its
     * "slim_status_bar_player_container" covers the whole screen: taking the biggest "player" read every upright video as
     * 1080x2400, already full (POCO Oct 27). The real one is "watch_player" / "player_view" (0,111-1080,719, upright).
     * With the phone upright, anything exactly the whole screen is never the video (a 16:9 video full upright is a strip).
     * Every app window is searched, not only the active one (the keyboard can be the active window).
     */
    private fun videoBounds(): android.graphics.Rect? {
        val apps = runCatching { windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root } }.getOrDefault(emptyList())
        val todo = ArrayDeque(apps.ifEmpty { listOfNotNull(rootInActiveWindow) })
        var surface: android.graphics.Rect? = null; var named: android.graphics.Rect? = null; var looked = 0
        var surfaceWhat = ""; var namedWhat = ""
        val (sw, sh) = screenNow()
        val upright = sh > sw
        // YouTube's own video box, asked for by name: a long page (comments, next videos) ran past the 3000-node search
        // below before reaching it (POCO Oct 27 18:58, every L "no video", the hand's and the test door's alike)
        for (r in apps) for (id in YOUTUBE_PLAYER_IDS) {
            val box = runCatching { r.findAccessibilityNodeInfosByViewId(id) }.getOrNull()?.firstOrNull() ?: continue
            val rect = android.graphics.Rect().also { box.getBoundsInScreen(it) }
            if (rect.width() > sw / 5 && rect.height() > sh / 10) { videoWhat = id.substringAfterLast('/'); return rect }
        }
        fun usable(r: android.graphics.Rect) = r.width() > sw / 5 && r.height() > sh / 10 &&
            !(upright && r.width() >= sw && r.height() >= sh)
        fun area(r: android.graphics.Rect) = r.width() * r.height()
        while (todo.isNotEmpty() && looked < 8000) {
            val n = todo.removeFirst(); looked++
            val cls = n.className?.toString() ?: ""; val id = n.viewIdResourceName?.lowercase(Locale.ROOT) ?: ""
            val isSurface = cls.endsWith("SurfaceView") || cls.endsWith("TextureView") || cls.endsWith("VideoView")
            if (isSurface || "player" in id && "miniplayer" !in id) {
                val r = android.graphics.Rect().also { n.getBoundsInScreen(it) }
                if (usable(r)) {
                    if (isSurface) { if (surface == null || area(r) > area(surface!!)) { surface = r; surfaceWhat = cls.substringAfterLast('.') } }
                    else if (named == null || area(r) < area(named!!)) { named = r; namedWhat = id.substringAfterLast('/') }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { todo.addLast(it) }
        }
        videoWhat = if (surface != null) surfaceWhat else namedWhat
        return surface ?: named
    }
    private var videoWhat = ""

    /** The screen as it is this moment: the video turns the phone sideways by itself, quicker than [screenW] follows. */
    private fun screenNow(): Pair<Int, Int> =
        runCatching { getSystemService(WindowManager::class.java).currentWindowMetrics.bounds.let { it.width() to it.height() } }.getOrDefault(screenW to screenH)

    private fun sizeOf(r: android.graphics.Rect?, what: String = videoWhat) = if (r == null) "no video" else "video ${r.width()}x${r.height()} at ${r.left},${r.top} of ${screenNow().first}x${screenNow().second} ($what)"

    /**
     * The MIC (founder's sign, Oct 26): taps the keyboard's own microphone button (its window first, then the app's), so he
     * can talk instead of typing; again to stop. Handloft records nothing itself. No text box or no button: a calm line.
     */
    private fun mic() {
        val app = topApp
        val ime = runCatching { windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }.mapNotNull { it.root } }.getOrDefault(emptyList())
        val found = labelled(MIC_WORDS, MIC_NOT, ime) ?: labelled(MIC_WORDS, MIC_NOT)
        if (found != null && found.second.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            micOn = !(micOn && micApp == app); micApp = app
            record("mic", "", app, (if (micOn) "opened" else "stopped") + ", button \"${found.first}\"" + (if (ime.isNotEmpty()) " (keyboard)" else "") + "; $lastThumbNums")
            sounds.play(Sounds.S.OPEN)
        } else {
            record("mic", "", app, "NO MIC BUTTON" + (if (ime.isEmpty()) ", no keyboard open" else ", keyboard open") + "; $lastThumbNums")
            android.widget.Toast.makeText(this, Lang.t("No microphone here", "Aquí no hay micrófono"), android.widget.Toast.LENGTH_SHORT).show()
            sounds.play(Sounds.S.LOST)
        }
        buttons++
        buzz()
    }
    private var micOn = false
    private var micApp = ""

    /**
     * A small button saying Skip / Close (or an X) whose edge is within [NEAR_BUTTON] of the screen width from (x, y):
     * (its words, its middle). The nearest one wins; big things (a whole ad, a list row) never pull the tap.
     */
    private fun smallButtonNear(x: Float, y: Float): Triple<String, Float, Float>? = runCatching {
        val (sw, _) = screenNow()
        val reach = NEAR_BUTTON * sw; val small = 0.30f * sw
        val roots = windows.mapNotNull { it.root } + listOfNotNull(rootInActiveWindow)
        val todo = ArrayDeque(roots)
        var looked = 0
        var best: Triple<String, Float, Float>? = null; var bestD = Float.MAX_VALUE
        val r = android.graphics.Rect()
        while (todo.isNotEmpty() && looked < 3000) {
            val n = todo.removeFirst(); looked++
            val said = listOfNotNull(n.contentDescription, n.text).joinToString(" ").lowercase(Locale.ROOT).trim()
            if (said.isNotEmpty() && n.isVisibleToUser && (said in CLOSE_MARKS || CLOSE_WORDS.any { it in said }) && CLOSE_NOT.none { it in said }) {
                var c: AccessibilityNodeInfo? = n
                while (c != null && !c.isClickable) c = c.parent
                c?.getBoundsInScreen(r)
                if (c != null && r.width() in 1..small.toInt() && r.height() in 1..small.toInt()) {
                    val dx = maxOf(r.left - x, 0f, x - r.right); val dy = maxOf(r.top - y, 0f, y - r.bottom)
                    val d = kotlin.math.hypot(dx, dy)
                    if (d <= reach && d < bestD) { bestD = d; best = Triple(said.take(30), r.exactCenterX(), r.exactCenterY()) }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { todo.addLast(it) }
        }
        best
    }.getOrNull()

    /** The first clickable thing on screen whose words contain one of [words] and none of [not]: (its words, the node). */
    private fun labelled(words: List<String>, not: List<String>, only: List<AccessibilityNodeInfo>? = null): Pair<String, AccessibilityNodeInfo>? {
        val roots = only ?: (runCatching { windows.mapNotNull { it.root } }.getOrDefault(emptyList()) + listOfNotNull(rootInActiveWindow))
        val todo = ArrayDeque(roots)
        var looked = 0
        while (todo.isNotEmpty() && looked < 3000) {
            val n = todo.removeFirst(); looked++
            val said = listOfNotNull(n.contentDescription, n.text).joinToString(" ").lowercase(Locale.ROOT)
            if (said.isNotEmpty() && words.any { it in said } && not.none { it in said }) {
                var c: AccessibilityNodeInfo? = n
                while (c != null && !c.isClickable) c = c.parent
                if (c != null) return said.take(40) to c
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { todo.addLast(it) }
        }
        return null
    }

    /** Two fingers from near the middle out to 30% of the width each way (big), or the reverse (small), in 0.4 s. */
    private fun spread(big: Boolean) {
        // the screen as it is now: a stale size sent a finger off the screen and crashed (POCO Oct 27 15:50, "Path bounds must not be negative")
        val (sw, sh) = screenNow()
        val cx = sw / 2f; val cy = sh / 2f
        val near = sw * 0.06f; val far = sw * 0.30f
        fun finger(dir: Float): GestureDescription.StrokeDescription {
            val (a, b) = if (big) near to far else far to near
            fun p(v: Float) = v.coerceAtLeast(0f)
            return GestureDescription.StrokeDescription(Path().apply { moveTo(p(cx + dir * a), p(cy + dir * a)); lineTo(p(cx + dir * b), p(cy + dir * b)) }, 0, 400)
        }
        dispatchGesture(GestureDescription.Builder().addStroke(finger(-1f)).addStroke(finger(1f)).build(), null, null)
    }

    private fun onWifi(): Boolean = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    private fun buzz() = runCatching {
        getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** One line per event in taps.csv on the phone (Android/data/com.metavitae.wethands/files); the phone's own log forgets fast. */
    /** a line in taps.csv from another screen (the wink teach step) */
    fun note(kind: String, text: String) = main.post { record(kind, "", "", text) }
    private fun record(kind: String, where: String, app: String, result: String) {
        if (BuildConfig.PLAY) return   // Dec 26 (founder): the Play app keeps no usage log, not in a file and not in the phone's own log
        // Last column: hand size (wrist to middle knuckle, share of the picture), to tune what "too close" is.
        // Then the picture's brightness (0-255), to see which light loses the hand.
        // then (Oct 27): the hand's distance from the phone in cm, worked out from its size (see [cmFor])
        // last column (Oct 30): the arm angle, 0 = up, 90 = lying sideways (see [Gestures.armAngle])
        val line = "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())},$kind,\"$where\",$app,$result,${"%.2f".format(Locale.US, lastSize)},${light.toInt()},${lastCm.toInt()},${lastArm.toInt()}"
        Log.i(TAG, line)
        runCatching {
            val f = File(getExternalFilesDir(null), "taps.csv")
            f.appendText(line + "\n")
        }
    }

    /** Choosing the hand: one hand alone, the same label for 12 pictures in a row. */
    private fun choosing(hands: List<List<P>>, labels: List<String>, now: Long) {
        if (hands.size != 1 || labels[0].isEmpty()) { chooseCount = 0; return }
        if (labels[0] == chooseLabel) chooseCount++ else { chooseLabel = labels[0]; chooseCount = 1 }
        if (chooseCount >= 12) {
            choosingUntil = 0; handLabel = chooseLabel
            // the palm shape of this hand, saved to compare every hand against (measure only)
            chooseShapes.takeLast(12).takeIf { it.isNotEmpty() }?.let { l ->
                val s = FloatArray(3) { k -> l.map { it[k] }.average().toFloat() }
                getSharedPreferences("app", Context.MODE_PRIVATE).edit().putString("shape", "%.4f/%.4f/%.4f".format(Locale.US, s[0], s[1], s[2])).apply()
            }
            main.post { record("hand", "", topApp, "chosen: tracker says $chooseLabel"); sounds.play(Sounds.S.FOUND); buzz() }
        }
    }

    /** Average brightness of a few hundred pixels spread over the picture. */
    private fun brightness(b: Bitmap): Float {
        var sum = 0L; var n = 0
        for (y in 0 until b.height step b.height / 20) for (x in 0 until b.width step b.width / 28) {
            val c = b.getPixel(x, y); sum += (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000; n++
        }
        return if (n == 0) 0f else sum.toFloat() / n
    }

    /** In dim light the camera may slow to 15 pictures a second, so each picture gets more light (brighter, less grain). */
    @OptIn(ExperimentalCamera2Interop::class)
    private fun dimLight(b: ImageAnalysis.Builder) {
        Camera2Interop.Extender(b).setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(15, 30))
    }

    /**
     * The camera sets its brightness from the hand (palm centre) instead of the whole picture, so a bright window behind
     * doesn't leave the hand dark. Moved at most once a second, and only when the hand moved; back to the whole picture
     * 3 s after the hand is gone. The tracker's points are in the turned-upright picture; the camera wants them unturned.
     */
    private fun meter(palm: P?, now: Long) {
        val cam = camera ?: return; val an = imageAnalysis ?: return
        if (palm == null) { meterAt = null; runCatching { cam.cameraControl.cancelFocusAndMetering() }; return }
        val m = meterAt
        if (m != null && (now - meterTime < 1000 || kotlin.math.hypot(palm.x - m.x, palm.y - m.y) < 0.08f)) return
        meterAt = palm; meterTime = now
        val (rx, ry) = when (rawRot) { 90 -> palm.y to 1 - palm.x; 180 -> 1 - palm.x to 1 - palm.y; 270 -> 1 - palm.y to palm.x; else -> palm.x to palm.y }
        val pt = SurfaceOrientedMeteringPointFactory(1f, 1f, an).createPoint(rx.coerceIn(0f, 1f), ry.coerceIn(0f, 1f), 0.25f)
        runCatching { cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AE).disableAutoCancel().build()) }
    }

    private fun error(msg: String) { lastError = msg; Log.e(TAG, msg) }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("hand", Lang.t("Hand tracking", "Seguimiento de la mano"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(this, 1, Intent(STOP).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "hand")
            .setSmallIcon(R.drawable.ic_tile_star)
            .setContentTitle(if (pointer.asleep) Lang.t("Handloft is asleep", "Handloft está dormido") else Lang.t("Handloft is watching your hand", "Handloft está viendo tu mano"))
            .setContentText(if (pointer.asleep) Lang.t("Hold a fist for 1.5 seconds to wake it.", "Mantén el puño 1.5 segundos para despertarlo.")
                else Lang.t("Point to move the star, victory sign to tap, fist held 1.5 s to pause.", "Apunta para mover la estrella, haz la V para hacer clic, puño 1.5 s para pausar."))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, Lang.t("Stop", "Detener"), stop).build())
            .setOngoing(true)
            .build()
    }
}
