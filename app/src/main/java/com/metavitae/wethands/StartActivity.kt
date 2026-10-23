package com.metavitae.wethands

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity

/** See-through, opened by the quick-settings button: starts tracking while on screen, then closes. */
class StartActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = HandService.instance
        if (s != null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) s.startTracking()
        else startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
