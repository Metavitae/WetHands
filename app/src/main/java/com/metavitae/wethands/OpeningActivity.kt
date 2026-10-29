package com.metavitae.wethands

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity

/**
 * The opening, "Kithe out of the cloud" (approved by the founder Oct 24): the 3D scene and its tune (assets/opening), about
 * 12.5 s, every time Handloft is opened (not when coming back from the background). One tap skips with a 0.3 s fade.
 * Calm mode (or the phone's "Remove animations") = a still frame without sound; a silent or vibrate-only phone = no sound.
 */
class OpeningActivity : ComponentActivity() {
    companion object {
        /** True while the opening plays: the star's sounds stay quiet (the tune has the stage). */
        @Volatile var showing = false
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showing = true
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        // founder, Oct 28: no blue before the opening. The window starts the colour of the first picture (white mist), and the
        // page is drawn under the top bar and the camera hole too, so no blue strip stays across the top.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.parseColor("#F7FAFD")))
        window.setDecorFitsSystemWindows(false)
        val calm = getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("calm", false) ||
            runCatching { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE) == 0f }.getOrDefault(false)
        val sound = getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL
        val web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#F7FAFD"))
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.mediaPlaybackRequiresUserGesture = false   // the tune starts with the picture, no tap needed
            addJavascriptInterface(object { @JavascriptInterface fun done() = runOnUiThread { close() } }, "HL")
            loadUrl("file:///android_asset/opening/index.html?calm=${if (calm) 1 else 0}&sound=${if (sound) 1 else 0}")
        }
        setContentView(web)
        window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun onDestroy() { showing = false; super.onDestroy() }

    private fun close() {
        showing = false
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, android.R.anim.fade_out)
    }

    @Deprecated("Back skips the opening, like a tap")
    override fun onBackPressed() = close()
}
