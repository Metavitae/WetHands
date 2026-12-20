package com.metavitae.wethands

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * See-through, opened by the quick-settings button or the star widget: starts tracking while on screen, then closes.
 * Its own task (taskAffinity ""), so closing it leaves you where you were, not on Handloft's Flight deck (founder, Oct 25).
 */
class StartActivity : ComponentActivity() {
    companion object { const val TOGGLE = "toggle" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = HandService.instance
        // Nov 20: Accessibility was switched off -> switch it back on and start watching as soon as the service connects
        if (s == null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED && SelfOn.ensure(this)) {
            HandService.startWhenConnected = true; finishAndRemoveTask(); return }
        // From the widget: a tap while watching pauses.
        if (intent.getBooleanExtra(TOGGLE, false) && s?.running == true) s.stopTracking()
        else if (s != null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) s.startTracking()
        else startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (s == null) StarWidget.refresh(this)   // a tap finds a stopped Handloft right away: the widget turns STOPPED (Dec 20)
        finishAndRemoveTask()
    }
}
