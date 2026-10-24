package com.metavitae.wethands

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity

/**
 * The how-to-use infographic (assets/tutorial/index.html, five pages: welcome, setup, signs, TV, habits).
 * Opens by itself the first time Wet Hands is opened on a phone; afterwards from "How to use" on the main screen.
 */
class TutorialActivity : ComponentActivity() {
    companion object {
        fun seen(c: Context) = c.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("tutorial", false)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val web = WebView(this).apply {
            setBackgroundColor(Color.rgb(16, 20, 24))
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            addJavascriptInterface(object {
                @JavascriptInterface fun done() = runOnUiThread { finish() }
            }, "WH")
            loadUrl("file:///android_asset/tutorial/index.html")
        }
        setContentView(web)
        getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("tutorial", true).apply()
    }
}
