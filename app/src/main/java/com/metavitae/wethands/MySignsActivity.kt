package com.metavitae.wethands

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity
import org.json.JSONArray
import org.json.JSONObject

/**
 * MY SIGNS (Chat's board "My signs", Oct 26): the list, "What should it do?" and "Which app?", in the app's look (assets/mysigns).
 * The apps list comes from the launcher-apps query in the manifest (names only, no permission); choices stay on the phone.
 */
class MySignsActivity : ComponentActivity() {
    private val signs by lazy { Signs.of(this) }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        signs.migrate(getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("personal", false))
        val cream = Color.rgb(241, 230, 201)
        @Suppress("DEPRECATION") run { window.statusBarColor = cream; window.navigationBarColor = cream }
        val web = WebView(this).apply {
            setBackgroundColor(cream)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.textZoom = 100
            addJavascriptInterface(Bridge(), "HL")
            // from Home's CALL APP row: straight to "Which app opens for calls?", and back to Home after
            loadUrl("file:///android_asset/mysigns/index.html" + if (intent.getBooleanExtra(CALL_ONLY, false)) "#call" else "")
        }
        setContentView(web); clearOfBars(web)
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    companion object { const val CALL_ONLY = "callOnly" }

    private fun label(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    inner class Bridge {
        /** What each sign does now, with app names for the tickets. */
        @JavascriptInterface fun state(): String {
            val o = JSONObject()
            val call = signs.call()
            o.put("call", call)
            o.put("callName", when (call) { Signs.CALL_PHONE -> Lang.t("Phone", "Teléfono"); Signs.CALL_CONTACTS -> Lang.t("Contacts", "Contactos"); Signs.CALL_RULE -> Lang.t("WhatsApp, or contacts without wifi", "WhatsApp, o contactos sin wifi"); else -> label(call) })
            o.put("rule", call == Signs.CALL_RULE || getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("personal", false))
            for (s in Signs.OPTIONAL) { val a = signs.app(s); o.put(s, a); o.put(s + "Name", if (a.isEmpty()) "" else label(a)) }
            return o.toString()
        }
        /** The apps with a home-screen icon, by name (Handloft itself left out). */
        @JavascriptInterface fun apps(): String {
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val seen = HashSet<String>()
            val list = packageManager.queryIntentActivities(i, 0).mapNotNull { r ->
                val p = r.activityInfo.packageName
                if (p == packageName || !seen.add(p)) null else p to r.loadLabel(packageManager).toString()
            }.sortedBy { it.second.lowercase() }
            return JSONArray().apply { list.forEach { (p, n) -> put(JSONObject().put("pkg", p).put("name", n)) } }.toString()
        }
        /** CALL APP: only calling apps that are on this phone (names from the phone, the list in [Signs.CALL_APPS]). */
        @JavascriptInterface fun callApps(): String = JSONArray().apply {
            Signs.CALL_APPS.forEach { (p, n) ->
                if (packageManager.getLaunchIntentForPackage(p) != null) put(JSONObject().put("pkg", p).put("name", runCatching { label(p) }.getOrDefault(n)))
            }
        }.toString()
        @JavascriptInterface fun setApp(sign: String, pkg: String) { signs.setApp(sign, pkg) }
        @JavascriptInterface fun setCall(value: String) { signs.setCall(value) }
        @JavascriptInterface fun reset() { signs.reset() }
        @JavascriptInterface fun close() = runOnUiThread { finish() }
    }
}
