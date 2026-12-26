package com.metavitae.wethands

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity
import org.json.JSONObject

/** FULL HANDLOFT (Play app, Dec 26): what is free, what the one payment opens, Get it / Not now (assets/full). */
class FullActivity : ComponentActivity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cream = Color.rgb(241, 230, 201)
        @Suppress("DEPRECATION") run { window.statusBarColor = cream; window.navigationBarColor = cream }
        val web = WebView(this).apply {
            setBackgroundColor(cream)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.textZoom = 100
            addJavascriptInterface(object {
                @JavascriptInterface fun state(): String = JSONObject().put("full", Full.bought(this@FullActivity)).put("days", Full.days(this@FullActivity))
                    .put("price", Shop.price ?: "").put("pending", Shop.pending).put("sign", intent.getBooleanExtra(SIGN, false)).toString()
                @JavascriptInterface fun buy() = runOnUiThread { Shop.buy(this@FullActivity) }
                @JavascriptInterface fun restore() = runOnUiThread { Shop.refresh(this@FullActivity) }
                @JavascriptInterface fun close() = runOnUiThread { finish() }
            }, "HL")
            loadUrl("file:///android_asset/full/index.html")
        }
        setContentView(web); clearOfBars(web)
        window.insetsController?.setSystemBarsAppearance(
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }
    override fun onResume() { super.onResume(); Shop.refresh(this) }
    companion object { const val SIGN = "sign" }
}
