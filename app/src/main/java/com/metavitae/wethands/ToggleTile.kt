package com.metavitae.wethands

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick-settings button: pauses or resumes hand tracking in one swipe and tap. */
class ToggleTile : TileService() {
    companion object {
        fun refresh(c: Context) = runCatching { TileService.requestListeningState(c, ComponentName(c, ToggleTile::class.java)) }
    }

    override fun onStartListening() = show()

    override fun onClick() {
        val s = HandService.instance
        if (s?.running == true) { s.stopTracking(); show(); return }
        // Starting the camera needs Wet Hands on screen for an instant (Android's rule), so a
        // see-through screen opens, starts tracking and closes; with Accessibility off it shows the setup screen.
        val i = Intent(this, if (s == null) MainActivity::class.java else StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }

    private fun show() {
        val t = qsTile ?: return
        val on = HandService.instance?.running == true
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) "Watching" else "Paused"
        t.updateTile()
    }
}
