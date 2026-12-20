package com.metavitae.wethands

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * The Handloft tile in the pull-down Quick Settings panel (Dec 20, "quick way back"). It is tied to Handloft's
 * Accessibility service (hand_service.xml, android:tileService, Android 13+), so the phone can offer it as an
 * Accessibility shortcut. Lit while Handloft is switched on. A tap while it is off opens Accessibility settings (when the
 * phone does not switch it on by itself); while on, a tap starts or pauses watching, like the star widget.
 */
class AccTile : TileService() {
    override fun onStartListening() {
        val on = HandService.instance != null
        qsTile?.apply {
            state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        val s = HandService.instance
        if (s != null) {
            startActivityAndCollapseCompat(Intent(this, StartActivity::class.java).putExtra(StartActivity.TOGGLE, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            startActivityAndCollapseCompat(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun startActivityAndCollapseCompat(i: Intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }
}
