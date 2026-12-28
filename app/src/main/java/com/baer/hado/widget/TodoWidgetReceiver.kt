package com.baer.hado.widget

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.state.updateAppWidgetState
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
     * SizeMode.Single widget. Store the new width in the widget state and redraw, so layout that depends on
     * the width (the carousel pager) fits. Going through the state also makes Glance's own session redraw.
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
                val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
                val minWidth = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                if (minWidth > 0) {
                    updateAppWidgetState(context, glanceId) { prefs ->
                        prefs[TodoWidgetKeys.MIN_WIDTH_KEY] = minWidth
                    }
                }
                TodoWidget().publish(context, glanceId)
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
