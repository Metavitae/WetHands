package com.metavitae.wethands

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * The star's sounds (Chat's "Handloft Star Sounds", cleared by the founder Oct 25 2026): eleven short vibraphone and
 * marimba notes in C major pentatonic, the same family as the opening tune. Made inside the phone from notes when
 * watching starts (no sound files), kept ready in memory, each under a second and quiet, with a soft room echo.
 * Plus the volume tick (G5 up, E5 down), dry and short.
 * They follow the media volume (the same one the little-finger sign changes; the ring volume was near zero on the POCO).
 * Silent or vibrate-only phone = no sound; the "Sounds" switch on Home (on by default) and Calm mode turn them off.
 */
class Sounds(private val ctx: Context) {
    enum class S { FOUND, LOST, TAP, PAGE_UP, PAGE_DOWN, BACK, HOME, CAST, SLEEP, WAKE, OPEN, TICK_UP, TICK_DOWN }

    private class Note(val t: Double, val f: Double, val g: Double, val d: Double, val vibes: Boolean)
    private class Glide(val t: Double, val dur: Double, val f0: Double, val f1: Double)

    private val tracks = HashMap<S, AudioTrack>()
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var ready = false
    /** Last sound: name, ms from asking to playing (taps.csv). */
    var last = ""; private set

    fun prepare() = worker.execute {
        val t0 = SystemClock.uptimeMillis()
        runCatching {
            for (s in S.values()) {
                val pcm = if (s in TICKS) tick(TICKS.getValue(s)) else render(SEQ.getValue(s), GLIDES[s])
                tracks[s] = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size * 2).build()
                    .also { it.write(pcm, 0, pcm.size) }
            }
            ready = true
        }.onFailure { Log.w("Handloft", "sounds not made: ${it.message}") }
        Log.i("Handloft", "sounds made in ${SystemClock.uptimeMillis() - t0} ms")
    }

    fun play(s: S) {
        if (!ready || !allowed()) return
        val asked = SystemClock.uptimeMillis()
        worker.execute {
            val tr = tracks[s] ?: return@execute
            runCatching { tr.stop(); tr.reloadStaticData(); tr.play() }
            last = "${s.name.lowercase()} ${SystemClock.uptimeMillis() - asked} ms"
            Log.i("Handloft", "sound $last")
        }
    }

    fun release() = worker.execute { ready = false; tracks.values.forEach { runCatching { it.release() } }; tracks.clear() }

    private fun allowed(): Boolean {
        val p = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)
        if (!p.getBoolean("sounds", true) || p.getBoolean("calm", false)) return false
        if (runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE) == 0f }.getOrDefault(false)) return false
        if (OpeningActivity.showing) return false
        return ctx.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL
    }

    /** Chat's recipe: each note = sine with a 6 ms rise and an exponential fall over its length + 0.25 s; vibraphone =
     *  5 Hz shimmer (0.88 +- 0.12) and a 4x bell overtone (0.2, 0.18 s); marimba = a 4x knock (0.25, 0.07 s). */
    private fun render(seq: List<Note>, glide: Glide?): ShortArray {
        val end = maxOf(seq.maxOf { it.t + it.d + 0.25 }, glide?.let { it.t + it.dur } ?: 0.0) + TAIL
        val n = (end * RATE).toInt()
        val dry = DoubleArray(n)
        for (nt in seq) {
            val dur = nt.d + 0.25
            add(dry, nt.t, nt.f, dur, nt.g, 0.006, if (nt.vibes) 0.12 else 0.0)
            if (nt.vibes) add(dry, nt.t, nt.f * 4, 0.18, nt.g * 0.2, 0.004, 0.0)
            else add(dry, nt.t, nt.f * 4, 0.07, nt.g * 0.25, 0.003, 0.0)
        }
        glide?.let { whoosh(dry, it) }
        val wet = room(dry)
        return ShortArray(n) { i -> ((dry[i] + 0.2 * wet[i]) * LEVEL * 32767).coerceIn(-32767.0, 32767.0).toInt().toShort() }
    }

    /** Chat's volume tick (Oct 25): one soft vibraphone note, 0.12 s in all, loudness 0.16, dry (no room echo). */
    private fun tick(f: Double): ShortArray {
        val n = (0.12 * RATE).toInt()
        val dry = DoubleArray(n)
        add(dry, 0.0, f, 0.12, 0.16, 0.006, 0.12)
        add(dry, 0.0, f * 4, 0.12, 0.16 * 0.2, 0.004, 0.0)
        return ShortArray(n) { i -> (dry[i] * LEVEL * 32767).coerceIn(-32767.0, 32767.0).toInt().toShort() }
    }

    /** One sine with an exponential rise to [g] in [att] s and an exponential fall to silence at [dur] s (Web Audio's ramps). */
    private fun add(out: DoubleArray, t: Double, f: Double, dur: Double, g: Double, att: Double, shimmer: Double) {
        val i0 = (t * RATE).toInt(); val len = (dur * RATE).toInt()
        val lo = 0.0001
        for (k in 0 until len) {
            val i = i0 + k; if (i >= out.size) break
            val s = k.toDouble() / RATE
            val env = if (s < att) lo * (g / lo).pow(s / att) else g * (lo / g).pow((s - att) / (dur - att))
            val trem = if (shimmer > 0) 1 - shimmer + shimmer * sin(2 * PI * 5 * s) else 1.0
            out[i] += sin(2 * PI * f * s) * env * trem
        }
    }

    /** Cast's rising glide: noise through a band-pass sweeping f0 to f1, swelling to 0.07 at 60% and gone at the end. */
    private fun whoosh(out: DoubleArray, gl: Glide) {
        val rnd = java.util.Random(7)
        val i0 = (gl.t * RATE).toInt(); val len = (gl.dur * RATE).toInt()
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (k in 0 until len) {
            val i = i0 + k; if (i >= out.size) break
            val p = k.toDouble() / len
            val f = gl.f0 * exp(ln(gl.f1 / gl.f0) * p)
            val w = 2 * PI * f / RATE; val al = sin(w) / (2 * 1.2)
            val a0 = 1 + al; val b0 = al / a0; val b2 = -al / a0; val a1 = -2 * cos(w) / a0; val a2 = (1 - al) / a0
            val x = rnd.nextDouble() * 2 - 1
            val y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            val g = if (p < 0.6) 0.07 * p / 0.6 else 0.07 * (1 - p) / 0.4
            out[i] += y * g
        }
    }

    /** A soft room echo standing in for Chat's 1.4 s decaying-noise reverb: four combs and two all-passes (Schroeder). */
    private fun room(x: DoubleArray): DoubleArray {
        val out = DoubleArray(x.size)
        for ((ms, fb) in listOf(29.7 to 0.80, 37.1 to 0.78, 41.1 to 0.76, 43.7 to 0.74)) {
            val d = (ms * RATE / 1000).toInt(); val buf = DoubleArray(x.size)
            for (i in x.indices) { buf[i] = x[i] + (if (i >= d) buf[i - d] * fb else 0.0); out[i] += buf[i] * 0.25 }
        }
        var y = out
        for ((ms, g) in listOf(5.0 to 0.7, 1.7 to 0.7)) {
            val d = (ms * RATE / 1000).toInt(); val z = DoubleArray(y.size)
            for (i in y.indices) z[i] = -g * y[i] + (if (i >= d) y[i - d] + g * z[i - d] else 0.0)
            y = z
        }
        return y
    }

    companion object {
        private const val RATE = 44100
        private const val TAIL = 0.6                    // room echo after the last note
        private const val LEVEL = 0.51                  // Chat's page at its default volume (70): 0.7^1.6 x 0.9
        private val N = mapOf("G3" to 196.0, "C4" to 261.63, "E4" to 329.63, "G4" to 392.0, "A4" to 440.0, "C5" to 523.25,
            "D5" to 587.33, "E5" to 659.25, "G5" to 783.99, "A5" to 880.0, "C6" to 1046.5, "E6" to 1318.51, "G6" to 1567.98)
        private fun v(t: Double, n: String, g: Double, d: Double) = Note(t, N.getValue(n), g, d, true)
        private fun m(t: Double, n: String, g: Double, d: Double) = Note(t, N.getValue(n), g, d, false)
        private val SEQ = mapOf(
            S.FOUND to listOf(m(0.0, "G4", .30, .7), v(.09, "C5", .30, .8)),
            S.LOST to listOf(v(0.0, "C5", .20, .7), v(.12, "G4", .16, .9)),
            S.TAP to listOf(v(0.0, "C6", .34, .6), v(.06, "E6", .16, .4)),
            S.PAGE_UP to listOf(m(0.0, "E5", .28, .45), v(.1, "A5", .30, .6)),
            S.PAGE_DOWN to listOf(m(0.0, "A5", .28, .45), v(.1, "E5", .30, .6)),
            S.BACK to listOf(v(0.0, "C5", .28, .5), m(.14, "G4", .30, .7)),
            S.HOME to listOf(m(0.0, "C4", .42, .7), v(.07, "G4", .20, .7), v(.07, "C5", .24, .8)),
            S.CAST to listOf(v(0.0, "C5", .26, .35), v(.12, "E5", .26, .35), v(.24, "G5", .28, .4)),
            S.SLEEP to listOf(v(0.0, "E5", .22, .6), v(.2, "C5", .20, .7), v(.4, "G4", .18, 1.0)),
            S.WAKE to listOf(v(0.0, "G4", .2, .5), v(.12, "C5", .22, .5), v(.24, "E5", .24, .5), v(.38, "C6", .34, 1.0)),
            S.OPEN to listOf(v(0.0, "C5", .22, .4), v(.07, "E5", .24, .4), v(.14, "G5", .26, .4), v(.21, "C6", .30, .7)))
        private val TICKS = mapOf(S.TICK_UP to 783.99, S.TICK_DOWN to 659.25)   // G5 up, E5 down
        private val GLIDES = mapOf(S.CAST to Glide(.4, 1.0, 600.0, 2400.0))
    }
}
