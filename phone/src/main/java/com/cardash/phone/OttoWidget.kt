package com.cardash.phone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.cardash.link.WidgetRules

/*
 * The home-screen widget: the picked vehicle's summary as the phone last had it, with how old it is. It shows only
 * what the Today tab shows, is redrawn whenever a summary arrives and about every half hour so the age stays true,
 * and opens the app when tapped.
 */
class OttoWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = draw(ctx, mgr, ids)

    companion object {
        fun refresh(ctx: Context) {
            runCatching {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, OttoWidget::class.java))
                if (ids.isNotEmpty()) draw(ctx, mgr, ids)
            }
        }

        private fun draw(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val t = WidgetRules.of(Store.snap, Store.snapAt, System.currentTimeMillis(), Store.paired, Store.guest)
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            v.setTextViewText(R.id.w_title, t.title)
            v.setTextViewText(R.id.w_headline, t.headline)
            v.setTextColor(R.id.w_headline, when (t.level) { 2 -> 0xFFFF6B6B.toInt(); 1 -> 0xFFFFB648.toInt(); else -> 0xFFE8ECF3.toInt() })
            v.setTextViewText(R.id.w_detail, t.detail)
            v.setTextViewText(R.id.w_foot, t.foot)
            v.setViewVisibility(R.id.w_foot, if (t.foot.isEmpty()) View.GONE else View.VISIBLE)
            v.setOnClickPendingIntent(R.id.w_root, PendingIntent.getActivity(ctx, 5, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            ids.forEach { mgr.updateAppWidget(it, v) }
        }
    }
}
