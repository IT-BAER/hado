package com.baer.hado.widget

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TodoWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodoWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        TodoWidgetWorker.enqueuePeriodic(context, appWidgetIds)
    }

    /**
     * Glance's own handler only re-renders for SizeMode.Exact/Responsive, so a resize never reaches this
     * SizeMode.Single widget. Redraw, so layout that depends on the width (the carousel pager) fits.
     * Skips super on purpose: it calls goAsync() too, and only the first call per broadcast gets a result.
     */
    @SuppressLint("MissingSuperCall")
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                TodoWidget().publish(context, GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId))
            } catch (e: Exception) {
                Log.w("HAdo", "Widget redraw after resize failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (id in appWidgetIds) {
            TodoWidgetWorker.cancelPeriodic(context, id)
            WidgetSettingsManager.delete(context, id)
        }
    }
}
