package com.metavitae.wethands

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.RemoteViews

/**
 * Home-screen widget (founder's pick, Oct 24): the star; one tap starts or pauses watching. Glows while watching, dim when paused.
 * Drawn as one square picture shown "fit centre", so it is a perfect circle on every launcher, as big as the smaller side of the
 * box it gets (Oct 24: an oval on the 8T, icon-sized on the POCO).
 *
 * STOPPED (founder's pick, Dec 20): when the phone kills Handloft (clear all), Android keeps its Accessibility switch on but
 * nothing runs. The widget then turns grey with "Stopped: tap, then turn Handloft off and on", and a tap opens Accessibility
 * settings. The volume keys can't help here: for a stopped-but-on service Android's shortcut only "switches on" (no change)
 * (POCO log Dec 20: 6 holds, still stopped).
 * Nothing of Handloft runs at the kill itself, so a tap checks right away (founder: no timed check, Dec 20).
 */
class StarWidget : AppWidgetProvider() {
    companion object {
        private const val PX = 384

        fun refresh(c: Context) = runCatching {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, StarWidget::class.java))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(c))
        }

        /** Switched on in Accessibility, yet not running: the phone killed it. Android lists only running (bound) services. */
        fun stopped(c: Context): Boolean {
            if (HandService.instance != null) return false
            val listed = (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains("${c.packageName}/")
            if (!listed) return false
            val am = c.getSystemService(AccessibilityManager::class.java) ?: return false
            return am.getEnabledAccessibilityServiceList(-1).none { it.resolveInfo?.serviceInfo?.packageName == c.packageName }
        }

        /** The round button: ocean disc, a sky ring while watching (faint when paused), the compass star. Grey when stopped. */
        private fun picture(c: Context, on: Boolean, dead: Boolean = false): Bitmap {
            val b = Bitmap.createBitmap(PX, PX, Bitmap.Config.ARGB_8888)
            val cv = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val r = PX / 2f
            p.color = Color.parseColor(if (dead) "#5E6B78" else "#0B2A4A"); cv.drawCircle(r, r, r - 2, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = PX * (if (on) 0.035f else 0.022f)
            p.color = if (on) Color.parseColor("#5BB4E5") else Color.parseColor("#4D6A85")
            cv.drawCircle(r, r, r - 2 - p.strokeWidth / 2, p)
            c.getDrawable(R.drawable.ic_launcher_foreground)?.let { d ->
                d.setBounds(0, 0, PX, PX); d.alpha = if (on) 255 else if (dead) 70 else 110; d.draw(cv)
            }
            return b
        }

        private fun views(c: Context): RemoteViews {
            val dead = stopped(c)
            val on = !dead && HandService.instance?.running == true
            if (dead) {
                val key = ComponentName(c, HandService::class.java).flattenToString()
                val open = PendingIntent.getActivity(c, 3, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(":settings:fragment_args_key", key)
                    .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) }),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val say = Lang.t("Stopped: tap, then turn Handloft off and on", "Detenido: toca, luego apaga y enciende Handloft")
                return RemoteViews(c.packageName, R.layout.widget_star).apply {
                    setOnClickPendingIntent(R.id.widget_root, open)
                    setImageViewBitmap(R.id.widget_star, picture(c, false, true))
                    setTextViewText(R.id.widget_note, say); setViewVisibility(R.id.widget_note, View.VISIBLE)
                    setContentDescription(R.id.widget_root, Lang.t("Handloft stopped by the phone. Tap to open settings, then turn Handloft off and on.",
                        "El teléfono detuvo Handloft. Toca para abrir ajustes, luego apaga y enciende Handloft."))
                }
            }
            // Starting the camera needs Handloft on screen for an instant (Android's rule): the see-through screen toggles and closes.
            val tap = PendingIntent.getActivity(c, 2, Intent(c, StartActivity::class.java).putExtra(StartActivity.TOGGLE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return RemoteViews(c.packageName, R.layout.widget_star).apply {
                setOnClickPendingIntent(R.id.widget_root, tap)
                setImageViewBitmap(R.id.widget_star, picture(c, on))
                setViewVisibility(R.id.widget_note, View.GONE)
                setContentDescription(R.id.widget_root, if (on) "Handloft: watching. Tap to pause." else "Handloft: paused. Tap to start.")
            }
        }
    }

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = m.updateAppWidget(ids, views(c))

    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle?) = m.updateAppWidget(id, views(c))
}
