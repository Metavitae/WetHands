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
 * Tester build only: the invite code and the one-tap consent (assets/gate), before Handloft does anything. A code that
 * was already accepted (e.g. after "No thanks" and coming back) goes straight to the consent page.
 * "No thanks" and the back button close the app; nothing is sent after the code check.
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
            loadUrl("file:///android_asset/gate/index.html" + if (Tester.code(this@GateActivity).isNotEmpty()) "#consent" else "")
        }
        setContentView(web)
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    inner class Bridge {
        @JavascriptInterface fun claim(code: String) = runOnUiThread {
            Tester.claim(this@GateActivity, code) { r -> web?.evaluateJavascript("claimed(${JSONObject.quote(r)})", null) }
        }
        @JavascriptInterface fun agree() = runOnUiThread { Tester.agree(this@GateActivity); finish() }
        @JavascriptInterface fun noThanks() = runOnUiThread { finishAffinity() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { finishAffinity() }
}
