package com.metavitae.wethands

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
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
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.camera.core.CameraSelector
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
 * is an accessibility service (turned on once in Settings). Started from the Wet Hands screen,
 * so Android lets it keep the camera when you switch to another app.
 */
class HandService : AccessibilityService(), LifecycleOwner {
    companion object {
        const val TAG = "WetHands"
        private const val STOP = "com.metavitae.wethands.STOP"
        @Volatile var instance: HandService? = null
    }

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    @Volatile var running = false; private set
    @Volatile var frames = 0; private set
    @Volatile var handFrames = 0; private set
    @Volatile var taps = 0; private set
    @Volatile var buttons = 0; private set
    @Volatile var tooClose = 0; private set
    @Volatile var lastSize = 0f; private set
    @Volatile var gesture = "-"; private set
    @Volatile var lastError = ""; private set
    @Volatile var delegate = "?"; private set
    @Volatile private var topApp = "?"

    private val main = Handler(Looper.getMainLooper())
    private val exec = Executors.newSingleThreadExecutor()
    private var landmarker: HandLandmarker? = null
    private var lastTs = 0L
    private val pointer = Pointer()
    private var dot: DotView? = null
    private var screenW = 1; private var screenH = 1

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = stopTracking()
    }

    override fun onServiceConnected() {
        instance = this
        registry.currentState = Lifecycle.State.CREATED
        registerReceiver(stopReceiver, IntentFilter(STOP), Context.RECEIVER_NOT_EXPORTED)
        Log.i(TAG, "service connected")
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        // The notification shade also sends these; it is never where a tap lands, so it is skipped.
        if (e?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) e.packageName?.toString()
            ?.takeIf { it != "com.android.systemui" }?.let { topApp = it }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        stopTracking()
        runCatching { unregisterReceiver(stopReceiver) }
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) registry.currentState = Lifecycle.State.DESTROYED
        instance = null
        exec.shutdown()
        super.onDestroy()
    }

    fun startTracking() {
        if (running) return
        running = true; frames = 0; handFrames = 0; taps = 0; buttons = 0; tooClose = 0; lastError = ""
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)

        val wm = getSystemService(WindowManager::class.java)
        val b = wm.currentWindowMetrics.bounds
        screenW = b.width(); screenH = b.height()
        val v = DotView(this)
        wm.addView(v, WindowManager.LayoutParams(screenW, screenH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        })
        dot = v

        registry.currentState = Lifecycle.State.RESUMED
        exec.execute { landmarker?.close(); landmarker = makeLandmarker() }
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            val provider = fut.get()
            provider.unbindAll()
            @Suppress("DEPRECATION")
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(640, 480))
                .setTargetRotation(wm.defaultDisplay.rotation)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(exec) { proxy ->
                val lmk = landmarker
                if (lmk == null) { proxy.close(); return@setAnalyzer }
                val bmp = proxy.toBitmap()
                val rot = proxy.imageInfo.rotationDegrees
                proxy.close()
                val upright = if (rot == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot.toFloat()) }, false)
                val ts = maxOf(lastTs + 1, SystemClock.uptimeMillis()); lastTs = ts
                try { lmk.detectAsync(BitmapImageBuilder(upright).build(), ts) } catch (e: Exception) { error("tracker: ${e.message}") }
            }
            try { provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis) }
            catch (e: Exception) { error("camera: ${e.message}") }
        }, mainExecutor)
        Log.i(TAG, "tracking started, screen ${screenW}x$screenH")
        record("start", "", "", "${Build.MODEL} ${screenW}x$screenH v${packageManager.getPackageInfo(packageName, 0).versionName}")
        ToggleTile.refresh(this)
    }

    fun stopTracking() {
        if (!running) return
        running = false
        stroke = null; piecesBusy = false; rescueFrom = null
        registry.currentState = Lifecycle.State.CREATED // releases the camera
        runCatching { ProcessCameraProvider.getInstance(this).get().unbindAll() }
        exec.execute { landmarker?.close(); landmarker = null }
        dot?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        dot = null
        @Suppress("DEPRECATION") stopForeground(true)
        Log.i(TAG, "tracking stopped: $frames frames, $handFrames with a hand, $taps taps, $buttons back/home")
        record("stop", "", "", "$frames pictures, $handFrames with a hand, $tooClose too close, $taps taps, $buttons back/home")
        ToggleTile.refresh(this)
    }

    private fun makeLandmarker(): HandLandmarker {
        fun build(d: Delegate): HandLandmarker = HandLandmarker.createFromOptions(this,
            HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(d).build())
                .setNumHands(1)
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
        val seen = r.landmarks().firstOrNull()?.map { P(it.x(), it.y(), it.z()) }
        val size = seen?.let { Gestures.handSize(it) } ?: 0f
        if (seen != null) lastSize = size
        // A hand this big is holding or typing on the phone; this small is not the pointing hand (far away, or
        // something else read as a hand). Both ignored.
        val lm = seen?.takeIf { size <= Gestures.TOO_CLOSE && size >= Gestures.TOO_SMALL }
        if (seen != null && lm == null) tooClose++
        val g = lm?.let { Gestures.classify(it) }
        if (lm != null) handFrames++
        gesture = g ?: "-"
        val pin = lm?.let { Gestures.pinch(it) }?.let { it.copy(point = Gestures.toScreen(it.point)) }
        val out = pointer.frame(g, lm?.let { Gestures.toScreen(it[8]) }, now, pin)
        main.post {
            dot?.show(out)
            out.tap?.let { tap(it) }
            out.action?.let { button(it) }
            out.drag?.let { drag(it) }
        }
    }

    private fun tap(p: P) {
        val x = (p.x * screenW).coerceIn(1f, screenW - 1f)
        val y = (p.y * screenH).coerceIn(1f, screenH - 1f)
        val path = Path().apply { moveTo(x, y) }
        val app = topApp
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { record("tap", "${x.toInt()},${y.toInt()}", app, "done") }
                override fun onCancelled(g: GestureDescription?) { record("tap", "${x.toInt()},${y.toInt()}", app, "CANCELLED") }
            }, null)
        taps++
        buzz()
    }

    // A drag is one long finger-down, sent in short pieces: each piece starts where the last ended,
    // and the next is sent only when the last is done (sending early would cancel it).
    private var stroke: GestureDescription.StrokeDescription? = null
    private var strokeEnd = floatArrayOf(0f, 0f)
    private var dragTarget = floatArrayOf(0f, 0f)
    private var dragFrom = ""
    private var dragApp = ""
    private var piecesBusy = false
    private var lifting = false
    // If Android cancels a drag midway, the rest is sent as one quick swipe when the pinch opens.
    private var rescueFrom: FloatArray? = null

    private fun px(p: P) = floatArrayOf((p.x * screenW).coerceIn(1f, screenW - 1f), (p.y * screenH).coerceIn(1f, screenH - 1f))

    private fun drag(d: Pointer.Drag) {
        val at = px(d.at)
        when (d.touch) {
            Pointer.Touch.DOWN -> {
                if (stroke != null) return
                lifting = false; dragTarget = at; strokeEnd = at; rescueFrom = null
                dragFrom = "${at[0].toInt()},${at[1].toInt()}"; dragApp = topApp
                val s = GestureDescription.StrokeDescription(Path().apply { moveTo(at[0], at[1]) }, 0, 30, true)
                stroke = s
                send(s, false)
            }
            Pointer.Touch.MOVE -> { dragTarget = at; pump() }
            Pointer.Touch.UP -> { dragTarget = at; lifting = true; if (rescueFrom != null) rescue() else pump() }
        }
    }

    private fun pump() {
        val prev = stroke ?: return
        if (piecesBusy) return
        val moved = dragTarget[0] != strokeEnd[0] || dragTarget[1] != strokeEnd[1]
        if (!moved && !lifting) return
        val path = Path().apply { moveTo(strokeEnd[0], strokeEnd[1]); if (moved) lineTo(dragTarget[0], dragTarget[1]) }
        val next = prev.continueStroke(path, 0, 30, !lifting)
        strokeEnd = dragTarget
        stroke = next
        send(next, lifting)
    }

    private fun send(s: GestureDescription.StrokeDescription, last: Boolean) {
        piecesBusy = true
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(s).build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                piecesBusy = false
                if (last) { stroke = null; record("drag", "$dragFrom to ${strokeEnd[0].toInt()},${strokeEnd[1].toInt()}", dragApp, "done") }
                else pump()
            }
            override fun onCancelled(g: GestureDescription?) {
                piecesBusy = false; stroke = null
                record("drag", "$dragFrom to ${strokeEnd[0].toInt()},${strokeEnd[1].toInt()}", dragApp, "CANCELLED")
                if (last) rescueFrom = null else { rescueFrom = strokeEnd; if (lifting) rescue() }
            }
        }, null)
        if (!ok) { piecesBusy = false; stroke = null; record("drag", dragFrom, dragApp, "REFUSED") }
    }

    /** The rest of a cancelled drag, as one quick swipe from where it was cut to where the pinch opened. */
    private fun rescue() {
        val from = rescueFrom ?: return
        rescueFrom = null
        val to = dragTarget
        if (kotlin.math.hypot(to[0] - from[0], to[1] - from[1]) < 20f) return
        val path = Path().apply { moveTo(from[0], from[1]); lineTo(to[0], to[1]) }
        val where = "${from[0].toInt()},${from[1].toInt()} to ${to[0].toInt()},${to[1].toInt()}"
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 200)).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { record("rescue", where, dragApp, "done") }
                override fun onCancelled(g: GestureDescription?) { record("rescue", where, dragApp, "CANCELLED") }
            }, null)
    }

    /** BACK or HOME, as if the phone's own button was pressed. */
    private fun button(which: String) {
        val app = topApp
        val ok = performGlobalAction(if (which == "BACK") AccessibilityService.GLOBAL_ACTION_BACK else AccessibilityService.GLOBAL_ACTION_HOME)
        record(which.lowercase(), "", app, if (ok) "done" else "REFUSED")
        buttons++
        dot?.flash()
        buzz()
    }

    private fun buzz() = runCatching {
        getSystemService(VibratorManager::class.java).defaultVibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** One line per event in taps.csv on the phone (Android/data/com.metavitae.wethands/files); the phone's own log forgets fast. */
    private fun record(kind: String, where: String, app: String, result: String) {
        // Last column: hand size (wrist to middle knuckle, share of the picture), to tune what "too close" is.
        val line = "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())},$kind,\"$where\",$app,$result,${"%.2f".format(Locale.US, lastSize)}"
        Log.i(TAG, line)
        runCatching { File(getExternalFilesDir(null), "taps.csv").appendText(line + "\n") }
    }

    private fun error(msg: String) { lastError = msg; Log.e(TAG, msg) }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("hand", "Hand tracking", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(this, 1, Intent(STOP).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "hand")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Wet Hands is watching your hand")
            .setContentText("Point to move the dot, victory sign to tap.")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
    }

    /** The dot. White while pointing, yellow ring while the victory sign is held, green flash on a tap. */
    private class DotView(c: Context) : View(c) {
        private var out: Pointer.Out? = null
        private var flashUntil = 0L
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f; color = Color.BLACK }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 10f; color = Color.YELLOW }
        private val loc = IntArray(2)

        fun flash() { flashUntil = SystemClock.uptimeMillis() + 300; invalidate() }

        fun show(o: Pointer.Out) {
            out = o
            if (o.look == Pointer.Look.TAPPED) flashUntil = SystemClock.uptimeMillis() + 300
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val o = out ?: return
            if (o.look == Pointer.Look.HIDDEN) return
            getLocationOnScreen(loc)
            val x = o.x * width - loc[0]; val y = o.y * height - loc[1]
            val flashing = SystemClock.uptimeMillis() < flashUntil
            fill.color = when {
                flashing -> Color.GREEN
                o.look == Pointer.Look.DRAGGING -> Color.rgb(80, 170, 255)
                o.look == Pointer.Look.WAITING -> Color.argb(150, 255, 255, 255)
                else -> Color.WHITE
            }
            canvas.drawCircle(x, y, 22f, fill)
            canvas.drawCircle(x, y, 22f, edge)
            if (o.look == Pointer.Look.ARMED) canvas.drawCircle(x, y, 40f, ring)
            if (flashing) postInvalidateDelayed(300)
        }
    }
}
