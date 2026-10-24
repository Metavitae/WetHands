package com.metavitae.wethands

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity

/** See-through, opened by the quick-settings button or the star widget: starts tracking while on screen, then closes. */
class StartActivity : ComponentActivity() {
    companion object { const val TOGGLE = "toggle" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = HandService.instance
        // From the widget: a tap while watching pauses.
        if (intent.getBooleanExtra(TOGGLE, false) && s?.running == true) s.stopTracking()
        else if (s != null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) s.startTracking()
        else startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
