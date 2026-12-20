package com.metavitae.wethands

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity
import org.json.JSONObject

/**
 * Tester build only: the invite code (assets/gate), before Handloft does anything. Once the code is accepted the boarding
 * pass takes over: the permissions, then "what this test sends" with I AGREE / No thanks (founder, Oct 28).
 * The back button closes the app.
 */
class GateActivity : ComponentActivity() {
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cream = Color.rgb(241, 230, 201)
        @Suppress("DEPRECATION") run { window.statusBarColor = cream; window.navigationBarColor = cream }
        web = WebView(this).apply {
            setBackgroundColor(cream)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.textZoom = 100
            addJavascriptInterface(Bridge(), "HL")
            loadUrl("file:///android_asset/gate/index.html")
        }
        setContentView(web); web?.let { clearOfBars(it) }
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    inner class Bridge {
        @JavascriptInterface fun claim(code: String) = runOnUiThread {
            Tester.claim(this@GateActivity, code) { r -> web?.evaluateJavascript("claimed(${JSONObject.quote(r)})", null) }
        }
        @JavascriptInterface fun codeOk() = runOnUiThread { finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { finishAffinity() }
}
