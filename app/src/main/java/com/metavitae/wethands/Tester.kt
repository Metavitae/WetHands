package com.metavitae.wethands

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Tester build only (Kithe's VIP Circle, founder's decisions Oct 28): the invite code, the consent, and the report.
 * Everything goes to the Circle's own Supabase project through two small functions (claim_code, send_report); the app
 * can never read anything back except "ok / off / latest version". The key below is the public kind, safe in an app.
 *
 * The report is built from taps.csv (real use, never the self-test): how many times each sign fired or was missed, the
 * hand's usual distance, minutes watching, star speed, battery. Never sent: which apps, where on the screen, typed or
 * spoken words, pictures. About once a day on Wi-Fi, plus "Tell us what you think" on Home.
 */
object Tester {
    private const val API = "https://divgldlowyrootqthwnb.supabase.co/rest/v1/rpc/"
    private const val KEY = "sb_publishable_dYayObHWmIMX4uN_OPsT7g_SaMwn6xi"
    private const val DAY_MS = 20L * 60 * 60 * 1000 // "about daily": once 20 hours have passed, at the next chance
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var sending = false

    /** The testers' deal (founder, Oct 29): use Handloft on at least 15 different days (a month is better) and send your
     *  thoughts once; the thank-you is the finished app, free. A day counts when the star did something real that day. */
    const val DEAL_DAYS = 15
    val USE = Regex("tap|back|home|big|small|(page|volume|jump) \\w+")

    private fun prefs(c: Context) = c.getSharedPreferences("tester", Context.MODE_PRIVATE)
    fun daysUsed(c: Context) = prefs(c).getInt("daysUsed", 0)
    fun thoughtsSent(c: Context) = prefs(c).getBoolean("thoughtsSent", false)

    /** Counts the days of real use in taps.csv (in the background, when the app opens) for the "Your thank-you" card. */
    fun countDays(c: Context) {
        if (!BuildConfig.TESTER) return
        val app = c.applicationContext
        thread {
            val days = HashSet<String>()
            runCatching { File(app.getExternalFilesDir(null), "taps.csv").takeIf { it.exists() }?.useLines { all ->
                for (line in all) { val ts = line.substringBefore(','); if (ts.length < 19) continue
                    if (USE.matches(line.substring(ts.length + 1).substringBefore(','))) days.add(ts.take(10)) }
            } }
            prefs(app).edit().putInt("daysUsed", days.size).apply()
        }
    }
    fun code(c: Context): String = prefs(c).getString("code", "") ?: ""
    fun consented(c: Context) = prefs(c).getBoolean("consented", false)
    fun off(c: Context) = prefs(c).getBoolean("off", false)
    /** May Handloft watch? Always in the founder build; in the tester build only with a code, consent, and not switched off. */
    fun allowed(c: Context) = !BuildConfig.TESTER || (code(c).isNotEmpty() && consented(c) && !off(c))
    fun lastSentAt(c: Context) = prefs(c).getLong("lastAt", 0L)
    fun latest(c: Context): String = prefs(c).getString("latest", "") ?: ""
    fun newer(c: Context): Boolean = newer(latest(c), BuildConfig.VERSION_NAME)

    fun newer(a: String, b: String): Boolean {
        val x = a.split(".").map { it.toIntOrNull() ?: 0 }; val y = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
        return false
    }

    private fun phoneId(c: Context): String = prefs(c).getString("phone", null) ?: UUID.randomUUID().toString().also { prefs(c).edit().putString("phone", it).apply() }

    private fun call(fn: String, body: JSONObject): String {
        val conn = URL(API + fn).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"; conn.connectTimeout = 15000; conn.readTimeout = 15000; conn.doOutput = true
            conn.setRequestProperty("apikey", KEY); conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().readText()
        } finally { conn.disconnect() }
    }

    /** Checks the code once: "ok", "unknown", "off", "full" (already on another phone) or "net" (no internet). */
    fun claim(c: Context, typed: String, done: (String) -> Unit) {
        // "HL-" shows only as a hint in the box, so a typed "SHT4K" (no HL) counts too
        val code = typed.trim().uppercase(Locale.US).replace(" ", "").removePrefix("HL").removePrefix("-").let { "HL-$it" }
        thread {
            val r = runCatching {
                call("claim_code", JSONObject().put("p_code", code).put("p_phone", phoneId(c)).put("p_model", "${Build.MANUFACTURER} ${Build.MODEL}")).trim('"', ' ', '\n')
            }.getOrDefault("net")
            if (r == "ok") prefs(c).edit().putString("code", code).putBoolean("off", false).apply()
            main.post { done(r) }
        }
    }

    fun agree(c: Context) = prefs(c).edit().putBoolean("consented", true).apply()

    /** At the next chance after about a day (Home opened, watching started or stopped). */
    /** The latest version, asked when the app opens (at most every 30 minutes), so NEW VERSION / UPDATE shows the same day. */
    fun checkLatest(c: Context) {
        if (!BuildConfig.TESTER) return
        val p = prefs(c); val now = System.currentTimeMillis()
        if (now - p.getLong("latestAskedAt", 0L) < 30L * 60 * 1000) return
        p.edit().putLong("latestAskedAt", now).apply()
        val app = c.applicationContext
        Thread {
            runCatching { call("latest_version", JSONObject().put("p_app", "handloft")).trim('"', ' ', '\n') }
                .getOrNull()?.takeIf { it.isNotEmpty() && it != "null" }?.let { prefs(app).edit().putString("latest", it).apply() }
        }.start()
    }

    fun maybeDaily(c: Context) {
        if (!BuildConfig.TESTER || code(c).isEmpty() || !consented(c)) return
        val since = System.currentTimeMillis() - lastSentAt(c)
        if (since < DAY_MS) return
        // on Wi-Fi only; on mobile data only after 3 days without Wi-Fi (a report is 1-2 KB). A failed send tries again next time.
        val net = c.getSystemService(ConnectivityManager::class.java)?.let { it.getNetworkCapabilities(it.activeNetwork) }
        if (net?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true && since < 3 * 24 * 60 * 60 * 1000L) return
        send(c, "daily", "") {}
    }

    /** Sends a report now. done(true) when it arrived. */
    fun send(c: Context, kind: String, note: String, done: (Boolean) -> Unit) {
        if (!BuildConfig.TESTER || code(c).isEmpty() || sending) { done(false); return }
        sending = true
        val app = c.applicationContext
        thread {
            val ok = runCatching {
                val since = prefs(app).getString("lastLine", "") ?: ""
                val (body, newest) = summary(app, since)
                val r = JSONObject(call("send_report", JSONObject().put("p_code", code(app)).put("p_phone", phoneId(app)).put("p_app", "handloft")
                    .put("p_version", BuildConfig.VERSION_NAME).put("p_kind", kind).put("p_body", body).put("p_note", note.take(3900))))
                val e = prefs(app).edit().putString("latest", r.optString("latest", ""))
                if (!r.optBoolean("active", true)) e.putBoolean("off", true)
                if (r.optBoolean("ok")) e.putLong("lastAt", System.currentTimeMillis()).putString("lastLine", newest.ifEmpty { since })
                if (r.optBoolean("ok") && kind == "feedback") e.putBoolean("thoughtsSent", true)
                e.apply()
                r.optBoolean("ok")
            }.getOrDefault(false)
            sending = false
            main.post { done(ok) }
        }
    }

    /** The report from the log lines newer than [since]: counts and numbers only. Returns it and the newest line's time. */
    fun summary(c: Context, since: String): Pair<JSONObject, String> {
        val counts = sortedMapOf<String, Int>(); val readAs = sortedMapOf<String, Int>()
        val cms = ArrayList<Int>(); val fps = ArrayList<Double>()
        var newest = ""; var startAt = -1L; var watchMs = 0L; var lines = 0
        val days = sortedSetOf<String>()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val f = File(c.getExternalFilesDir(null), "taps.csv")
        if (f.exists()) f.useLines { all ->
            for (line in all) {
                val ts = line.substringBefore(',')
                if (ts.length < 19 || ts <= since) continue
                val rest = line.substring(ts.length + 1)
                val kind = rest.substringBefore(',').take(24)
                if (kind.isEmpty() || !kind.all { it.isLetter() || it == ' ' }) continue
                lines++; newest = ts
                counts[kind] = (counts[kind] ?: 0) + 1
                if (USE.matches(kind)) days.add(ts.take(10))
                // the last three columns are always numbers: hand size, light, distance in cm
                val tail = line.split(',').takeLast(3)
                tail.getOrNull(2)?.toIntOrNull()?.takeIf { it in 5..400 }?.let { cms.add(it) }
                Regex("read as ([A-Z_]+)").find(line)?.let { m -> if (kind.endsWith("missed")) "${kind.removeSuffix(" missed")} as ${m.groupValues[1]}".let { readAs[it] = (readAs[it] ?: 0) + 1 } }
                if (kind == "star") Regex("([0-9.]+) fps").find(line)?.groupValues?.get(1)?.toDoubleOrNull()?.let { fps.add(it) }
                val t = runCatching { fmt.parse(ts)?.time }.getOrNull() ?: continue
                if (kind == "start") startAt = t
                if (kind == "stop" && startAt > 0 && t > startAt) { watchMs += t - startAt; startAt = -1 }
            }
        }
        val bat = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val body = JSONObject()
            .put("phone", "${Build.MANUFACTURER} ${Build.MODEL}").put("android", Build.VERSION.RELEASE)
            .put("language", Locale.getDefault().language)
            .put("events", lines).put("signs", JSONObject(counts as Map<*, *>)).put("missed_read_as", JSONObject(readAs as Map<*, *>))
            .put("hand_cm_median", cms.sorted().let { if (it.isEmpty()) JSONObject.NULL else it[it.size / 2] })
            .put("watching_minutes", watchMs / 60000)
            .put("star_fps_avg", if (fps.isEmpty()) JSONObject.NULL else "%.1f".format(Locale.US, fps.average()))
            .put("battery_pct", bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1)
            .put("battery_c", (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0)
            .put("days_used", org.json.JSONArray(days.toList()))
            .put("from", since.ifEmpty { "install" }).put("to", newest)
        return body to newest
    }
}
