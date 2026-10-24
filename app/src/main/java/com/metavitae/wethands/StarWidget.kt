package com.metavitae.wethands

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home-screen widget (founder's pick, Oct 24): the star; one tap starts or pauses watching. Glows while watching, dim when paused. */
class StarWidget : AppWidgetProvider() {
    companion object {
        fun refresh(c: Context) = runCatching {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, StarWidget::class.java))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(c))
        }

        private fun views(c: Context): RemoteViews {
            val on = HandService.instance?.running == true
            // Starting the camera needs Handloft on screen for an instant (Android's rule): the see-through screen toggles and closes.
            val tap = PendingIntent.getActivity(c, 2, Intent(c, StartActivity::class.java).putExtra(StartActivity.TOGGLE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return RemoteViews(c.packageName, R.layout.widget_star).apply {
                setOnClickPendingIntent(R.id.widget_root, tap)
                setInt(R.id.widget_root, "setBackgroundResource", if (on) R.drawable.widget_bg_on else R.drawable.widget_bg_off)
                setInt(R.id.widget_star, "setImageAlpha", if (on) 255 else 110)
                setContentDescription(R.id.widget_root, if (on) "Handloft: watching. Tap to pause." else "Handloft: paused. Tap to start.")
            }
        }
    }

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = m.updateAppWidget(ids, views(c))
}
