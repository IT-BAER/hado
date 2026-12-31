package com.baer.hado.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState

class OpenSettingsAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val appWidgetId = parameters[PARAM_WIDGET_ID]?.toIntOrNull()
            ?: AppWidgetManager.INVALID_APPWIDGET_ID

        val intent = Intent(context, WidgetSettingsActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    companion object {
        val PARAM_WIDGET_ID = ActionParameters.Key<String>("settings_widget_id")
    }
}

class OpenAppAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return

        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

class AddItemAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        Log.d("HAdo", "AddItemAction triggered, params: $parameters")
        val entityId = parameters[PARAM_ENTITY_ID]
        val listName = parameters[PARAM_LIST_NAME] ?: ""
        val supportedFeatures = parameters[PARAM_SUPPORTED_FEATURES]?.toIntOrNull() ?: 0
        val autoFocus = parameters[PARAM_AUTO_FOCUS]?.toBooleanStrictOrNull() ?: false
        val appWidgetId = parameters[PARAM_WIDGET_ID]?.toIntOrNull()
            ?.takeIf { it != AppWidgetManager.INVALID_APPWIDGET_ID }
        Log.d("HAdo", "AddItemAction entityId=$entityId listName=$listName features=$supportedFeatures autoFocus=$autoFocus")

        if (entityId == null) {
            Log.e("HAdo", "AddItemAction: entityId is null, aborting")
            return
        }

        val intent = Intent(context, AddItemActivity::class.java).apply {
            putExtra("entity_id", entityId)
            putExtra("list_name", listName)
            putExtra("supported_features", supportedFeatures)
            putExtra("auto_focus_input", autoFocus)
            putExtra("app_widget_id", appWidgetId ?: AppWidgetManager.INVALID_APPWIDGET_ID)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        // Brief delay so the list selector press state is visible before activity covers widget
        kotlinx.coroutines.delay(80)
        context.startActivity(intent)
    }

    companion object {
        val PARAM_ENTITY_ID = ActionParameters.Key<String>("add_entity_id")
        val PARAM_LIST_NAME = ActionParameters.Key<String>("add_list_name")
        val PARAM_SUPPORTED_FEATURES = ActionParameters.Key<String>("add_supported_features")
        val PARAM_AUTO_FOCUS = ActionParameters.Key<String>("add_auto_focus")
        val PARAM_WIDGET_ID = ActionParameters.Key<String>("add_widget_id")
    }
}

class QuickAddAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val entityId = parameters[PARAM_ENTITY_ID] ?: return
        val intent = Intent(context, QuickAddActivity::class.java).apply {
            putExtra("entity_id", entityId)
            putExtra("list_name", parameters[PARAM_LIST_NAME] ?: "")
            putExtra("supported_features", parameters[PARAM_SUPPORTED_FEATURES]?.toIntOrNull() ?: 0)
            putExtra("start_voice", parameters[PARAM_START_VOICE]?.toBooleanStrictOrNull() ?: false)
            putExtra(
                "app_widget_id",
                parameters[PARAM_WIDGET_ID]?.toIntOrNull() ?: AppWidgetManager.INVALID_APPWIDGET_ID
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    companion object {
        val PARAM_ENTITY_ID = ActionParameters.Key<String>("quick_add_entity_id")
        val PARAM_LIST_NAME = ActionParameters.Key<String>("quick_add_list_name")
        val PARAM_SUPPORTED_FEATURES = ActionParameters.Key<String>("quick_add_supported_features")
        val PARAM_START_VOICE = ActionParameters.Key<String>("quick_add_start_voice")
        val PARAM_WIDGET_ID = ActionParameters.Key<String>("quick_add_widget_id")
    }
}

class ToggleItemAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val entityId = parameters[PARAM_ENTITY_ID] ?: return
        val itemUid = parameters[PARAM_ITEM_UID] ?: return
        val wasCompleted = parameters[PARAM_COMPLETED]?.toBooleanStrictOrNull() ?: return
        val accountId = WidgetSettingsManager.accountIdFor(context, GlanceAppWidgetManager(context).getAppWidgetId(glanceId))
        WidgetTicks.add(context, WidgetTicks.Target(accountId, entityId, itemUid), completed = !wasCompleted)
        TodoWidgetWorker.enqueueOneTime(context)
    }

    companion object {
        val PARAM_ENTITY_ID = ActionParameters.Key<String>("entity_id")
        val PARAM_ITEM_UID = ActionParameters.Key<String>("item_uid")
        val PARAM_COMPLETED = ActionParameters.Key<String>("completed")
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        TodoWidgetWorker.enqueueOneTime(context)
    }
}

/** Carousel widgets: remembers which list page is showing and redraws at once. */
class SelectListAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val entityId = parameters[PARAM_ENTITY_ID] ?: return
        updateAppWidgetState(context, glanceId) { prefs ->
            if (prefs[TodoWidgetKeys.CURRENT_LIST_KEY] != entityId) {
                prefs[TodoWidgetKeys.LIST_SLOT_KEY] = (prefs[TodoWidgetKeys.LIST_SLOT_KEY] ?: 0) + 1
            }
            prefs[TodoWidgetKeys.CURRENT_LIST_KEY] = entityId
        }
        TodoWidget().publish(context, glanceId)
    }

    companion object {
        val PARAM_ENTITY_ID = ActionParameters.Key<String>("select_list_entity_id")
    }
}

class ViewItemAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val entityId = parameters[PARAM_ENTITY_ID] ?: return
        val supportedFeatures = parameters[PARAM_SUPPORTED_FEATURES]?.toIntOrNull() ?: 0
        val itemJson = parameters[PARAM_ITEM_JSON] ?: return
        val appWidgetId = parameters[PARAM_WIDGET_ID]?.toIntOrNull()
            ?.takeIf { it != AppWidgetManager.INVALID_APPWIDGET_ID }

        // Float only the detail dialog over the home screen (translucent activity),
        // rather than opening the full list editor in the app.
        val intent = Intent(context, ItemDetailActivity::class.java).apply {
            putExtra("entity_id", entityId)
            putExtra("supported_features", supportedFeatures)
            putExtra("item_json", itemJson)
            putExtra("app_widget_id", appWidgetId ?: AppWidgetManager.INVALID_APPWIDGET_ID)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        context.startActivity(intent)
    }

    companion object {
        val PARAM_ENTITY_ID = ActionParameters.Key<String>("view_entity_id")
        val PARAM_LIST_NAME = ActionParameters.Key<String>("view_list_name")
        val PARAM_SUPPORTED_FEATURES = ActionParameters.Key<String>("view_supported_features")
        val PARAM_ITEM_UID = ActionParameters.Key<String>("view_item_uid")
        val PARAM_ITEM_JSON = ActionParameters.Key<String>("view_item_json")
        val PARAM_WIDGET_ID = ActionParameters.Key<String>("view_widget_id")
    }
}
