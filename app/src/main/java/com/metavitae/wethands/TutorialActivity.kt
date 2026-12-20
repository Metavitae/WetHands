package com.metavitae.wethands

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity

/**
 * The how-to-use safety card (assets/tutorial/index.html, the pop-up card: the painted hands stand up and paper tabs play each sign).
 * Opens by itself the first time Handloft is opened on a phone; afterwards from "How to use" on the main screen.
 */
class TutorialActivity : ComponentActivity() {
    companion object {
        fun seen(c: Context) = c.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("tutorial", false)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val web = WebView(this).apply {
            setBackgroundColor(Color.rgb(241, 230, 201))
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            addJavascriptInterface(object {
                @JavascriptInterface fun done() = runOnUiThread { finish() }
            }, "WH")
            loadUrl("file:///android_asset/tutorial/index.html")
        }
        setContentView(web); clearOfBars(web)
        getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("tutorial", true).apply()
    }
}
