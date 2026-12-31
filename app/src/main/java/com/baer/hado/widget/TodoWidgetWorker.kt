package com.baer.hado.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.baer.hado.data.local.LocalTodoStore
import com.baer.hado.data.local.TokenManager
import com.baer.hado.data.model.SimpleState
import com.baer.hado.data.model.TodoItem
import com.baer.hado.data.model.withRequiredFields
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@HiltWorker
class TodoWidgetWorker @AssistedInject constructor(
    @Assisted private val context: Context,
    @Assisted workerParams: WorkerParameters,
    private val tokenManager: TokenManager
) : CoroutineWorker(context, workerParams) {

    private val gson = Gson()

    override suspend fun doWork(): Result {
        if (!tokenManager.isLoggedIn) return Result.failure()
        val targetAppWidgetId = inputData
            .getInt(KEY_INPUT_APP_WIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            .takeIf { it != AppWidgetManager.INVALID_APPWIDGET_ID }
        val targetAccountId = inputData.getString(KEY_INPUT_ACCOUNT_ID)

        val isLocalMode = tokenManager.isDemoMode

        // Build GlanceId → appWidgetId mapping
        val manager = GlanceAppWidgetManager(context)
        val glanceIds = manager.getGlanceIds(TodoWidget::class.java)
        val glanceToWidgetId = glanceIds.associateWith { manager.getAppWidgetId(it) }
        val targetWidgets = if (targetAppWidgetId != null) {
            glanceToWidgetId.filterValues { it == targetAppWidgetId }
        } else {
            glanceToWidgetId
        }

        // Servers are independent of each other, so one that does not answer holds up no other server's widgets.
        // Local mode and widgets whose server was removed count as the null server.
        val anyFetchFailed = coroutineScope {
            targetWidgets.toList()
                .groupBy { (_, appWidgetId) -> WidgetSettingsManager.accountIdFor(context, appWidgetId, tokenManager) }
                .filterKeys { targetAccountId == null || it == targetAccountId }
                .map { (accountId, widgets) -> async(Dispatchers.IO) { !refresh(accountId, isLocalMode, widgets) } }
                .awaitAll()
                .any { it }
        }
        // Keeps the process and its network alive for ticks of servers that this job does not refresh.
        WidgetTicks.awaitSync(context)
        // Retry before re-chaining: a REPLACE enqueue under this work's own name would cancel the retry.
        if (anyFetchFailed) return Result.retry()

        if (inputData.getBoolean(KEY_INPUT_IS_CHAIN, false) &&
            targetAppWidgetId != null &&
            glanceToWidgetId.containsValue(targetAppWidgetId)
        ) {
            val minutes = WidgetSettingsManager.load(context, targetAppWidgetId).refreshIntervalMinutes
            if (minutes < 15) {
                val request = OneTimeWorkRequestBuilder<TodoWidgetWorker>()
                    .setInputData(
                        workDataOf(
                            KEY_INPUT_APP_WIDGET_ID to targetAppWidgetId,
                            KEY_INPUT_IS_CHAIN to true
                        )
                    )
                    .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    periodicWorkName(targetAppWidgetId),
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }
        }

        return Result.success()
    }

    /** Updates all [widgets] of one server with a single fetch; false when the server could not be read. */
    private suspend fun refresh(accountId: String?, isLocalMode: Boolean, widgets: List<Pair<GlanceId, Int>>): Boolean {
        // Fetch after the ticks have arrived, or the lists would still hold the old states.
        WidgetTicks.awaitSync(context) { it.accountId == accountId }
        val fetchStart = SystemClock.elapsedRealtimeNanos()
        val allLists = when {
            isLocalMode -> fetchLocalModeLists()
            // The widget's server was removed: show no lists instead of another server's data.
            accountId == null -> emptyList()
            else -> try {
                fetchHaLists(context, WidgetHttpClient(context, accountId))
            } catch (e: Exception) {
                Log.w("HAdo", "Widget refresh failed", e)
                null
            }
        }
        for ((glanceId, appWidgetId) in widgets) {
            if (allLists != null) {
                val settings = WidgetSettingsManager.load(context, appWidgetId).copy(accountId = accountId)
                updateAppWidgetState(context, glanceId) { prefs ->
                    // Refreshes can overlap; data from an older fetch must not replace newer data.
                    if (newestFetch.merge(appWidgetId, fetchStart, ::maxOf) == fetchStart) {
                        prefs[TodoWidgetKeys.ALL_LISTS_KEY] = gson.toJson(allLists)
                        prefs[TodoWidgetKeys.SETTINGS_JSON_KEY] = gson.toJson(settings)
                        prefs[TodoWidgetKeys.APP_WIDGET_ID_KEY] = appWidgetId.toString()
                        prefs[TodoWidgetKeys.SERVER_REMOVED_KEY] = !isLocalMode && accountId == null
                    }
                }
            }
            // Also after a failed fetch: due dates like "today" are relative to the current day.
            TodoWidget().publishAfterPause(context, glanceId)
        }
        return allLists != null
    }

    private fun fetchLocalModeLists(): List<WidgetListData> {
        val localStore = LocalTodoStore(context)
        return localStore.getLists().map { list ->
            val items = localStore.getItems(list.entityId)
            val resolved = ListIconManager.resolveIcon(context, list.entityId)
            WidgetListData(
                entityId = list.entityId,
                name = list.attributes.friendlyName ?: list.entityId,
                items = items,
                iconType = resolved?.type?.name?.lowercase(),
                iconValue = resolved?.value,
                supportedFeatures = list.attributes.supportedFeatures
            )
        }
    }

    companion object {
        /**
         * Fetches all to-do lists with items from [httpClient]'s server; null when the server is unreachable.
         * [strict] also returns null when one list's items fail, instead of showing that list empty.
         */
        fun fetchHaLists(context: Context, httpClient: WidgetHttpClient, strict: Boolean = false): List<WidgetListData>? {
            val gson = Gson()

            val statesResponse = httpClient.get("api/states") ?: return null
            val statesJson = statesResponse.use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string() ?: return null
            }

            val statesType = object : TypeToken<List<SimpleState>>() {}.type
            val states: List<SimpleState> = gson.fromJson(statesJson, statesType)
            val todoEntities = states.filter { it.entity_id.startsWith("todo.") }

            val allLists = mutableListOf<WidgetListData>()
            for (entity in todoEntities) {
                val friendlyName = entity.attributes?.get("friendly_name") as? String
                    ?: entity.entity_id
                val haIcon = entity.attributes?.get("icon") as? String
                val supportedFeatures = (entity.attributes?.get("supported_features") as? Number)?.toInt()

                val payload = gson.toJson(mapOf("entity_id" to entity.entity_id))
                val items = try {
                    val response = httpClient.post(
                        "api/services/todo/get_items?return_response", payload
                    )
                    response?.use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val body = resp.body?.string() ?: return@use null
                        parseItems(gson, body, entity.entity_id)
                    }
                } catch (_: Exception) {
                    null
                } ?: if (strict) return null else emptyList()

                val resolved = ListIconManager.resolveIcon(
                    context, TokenManager.scopedKey(httpClient.accountId, entity.entity_id), haIcon
                )
                allLists.add(
                    WidgetListData(
                        entityId = entity.entity_id,
                        name = friendlyName,
                        items = items,
                        iconType = resolved?.type?.name?.lowercase(),
                        iconValue = resolved?.value,
                        supportedFeatures = supportedFeatures
                    )
                )
            }
            return allLists
        }

        private fun parseItems(gson: Gson, json: String, entityId: String): List<TodoItem> {
            return try {
                val type = object : TypeToken<Map<String, Any>>() {}.type
                val root: Map<String, Any> = gson.fromJson(json, type)
                val serviceResponse = root["service_response"] as? Map<*, *> ?: root
                val entityData = serviceResponse[entityId] as? Map<*, *> ?: return emptyList()
                val itemsList = entityData["items"] ?: return emptyList()
                val itemsJson = gson.toJson(itemsList)
                val itemsType = object : TypeToken<List<TodoItem>>() {}.type
                gson.fromJson<List<TodoItem>>(itemsJson, itemsType).withRequiredFields()
            } catch (_: Exception) {
                emptyList()
            }
        }

        private const val LEGACY_WORK_NAME_PERIODIC = "todo_widget_sync"
        private const val WORK_NAME_PERIODIC_PREFIX = "todo_widget_sync_"
        private const val WORK_NAME_ONETIME = "todo_widget_refresh"
        private const val WORK_NAME_ONETIME_PREFIX = "todo_widget_refresh_"
        private const val KEY_INPUT_APP_WIDGET_ID = "input_app_widget_id"
        private const val KEY_INPUT_ACCOUNT_ID = "account_id"

        /** Start of the newest fetch written to each widget, by appWidgetId. */
        private val newestFetch = ConcurrentHashMap<Int, Long>()

        /** Keeps fetches that have already started from overwriting a change that has just been synced. */
        fun discardRunningFetches(appWidgetId: Int) {
            newestFetch.merge(appWidgetId, SystemClock.elapsedRealtimeNanos(), ::maxOf)
        }

        private const val KEY_INPUT_IS_CHAIN = "input_is_chain"

        /**
         * [reschedule] true replaces an existing schedule; false leaves a pending one alone.
         * Widget updates call this on every onUpdate, and replacing a sub-15-minute chain there
         * would restart its delay before it can ever fire.
         */
        fun enqueuePeriodic(context: Context, appWidgetId: Int, reschedule: Boolean = false) {
            cancelLegacyPeriodic(context)
            val minutes = WidgetSettingsManager.load(context, appWidgetId).refreshIntervalMinutes
            val workManager = WorkManager.getInstance(context)
            val uniqueName = periodicWorkName(appWidgetId)

            if (reschedule) {
                workManager.cancelUniqueWork(uniqueName)
            }

            if (minutes >= 15) {
                val request = PeriodicWorkRequestBuilder<TodoWidgetWorker>(
                    minutes.toLong(), TimeUnit.MINUTES
                ).setInputData(
                    workDataOf(KEY_INPUT_APP_WIDGET_ID to appWidgetId)
                ).build()

                workManager.enqueueUniquePeriodicWork(
                    uniqueName,
                    if (reschedule) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } else {
                val request = OneTimeWorkRequestBuilder<TodoWidgetWorker>()
                    .setInputData(
                        workDataOf(
                            KEY_INPUT_APP_WIDGET_ID to appWidgetId,
                            KEY_INPUT_IS_CHAIN to true
                        )
                    )
                    .setInitialDelay(minutes.toLong(), TimeUnit.MINUTES)
                    .build()

                workManager.enqueueUniqueWork(
                    uniqueName,
                    if (reschedule) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                    request
                )
            }
        }

        fun enqueuePeriodic(context: Context, appWidgetIds: IntArray) {
            cancelLegacyPeriodic(context)
            appWidgetIds.forEach { enqueuePeriodic(context, it) }
        }

        fun cancelPeriodic(context: Context, appWidgetId: Int) {
            WorkManager.getInstance(context).cancelUniqueWork(periodicWorkName(appWidgetId))
        }

        /** Refreshes one widget, or the widgets of one server ([accountId]), or all of them. */
        fun enqueueOneTime(context: Context, appWidgetId: Int? = null, accountId: String? = null) {
            // Expedited: a plain one-time job can wait for hours in a restricted standby bucket.
            val builder = OneTimeWorkRequestBuilder<TodoWidgetWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            if (appWidgetId != null) {
                builder.setInputData(workDataOf(KEY_INPUT_APP_WIDGET_ID to appWidgetId))
            } else if (accountId != null) {
                builder.setInputData(workDataOf(KEY_INPUT_ACCOUNT_ID to accountId))
            }
            val request = builder.build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                oneTimeWorkName(appWidgetId, accountId),
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        suspend fun applySettingsImmediately(context: Context, appWidgetId: Int, settings: WidgetSettings) {
            val manager = GlanceAppWidgetManager(context)
            val glanceId = manager.getGlanceIds(TodoWidget::class.java)
                .firstOrNull { manager.getAppWidgetId(it) == appWidgetId }
                ?: return

            updateAppWidgetState(context, glanceId) { prefs ->
                prefs[TodoWidgetKeys.SETTINGS_JSON_KEY] = Gson().toJson(settings)
                prefs[TodoWidgetKeys.APP_WIDGET_ID_KEY] = appWidgetId.toString()
            }
            TodoWidget().publish(context, glanceId)
        }

        private fun periodicWorkName(appWidgetId: Int): String = "$WORK_NAME_PERIODIC_PREFIX$appWidgetId"

        private fun oneTimeWorkName(appWidgetId: Int?, accountId: String?): String = when {
            appWidgetId != null -> "$WORK_NAME_ONETIME_PREFIX$appWidgetId"
            accountId != null -> "${WORK_NAME_ONETIME_PREFIX}account_$accountId"
            else -> WORK_NAME_ONETIME
        }

        private fun cancelLegacyPeriodic(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(LEGACY_WORK_NAME_PERIODIC)
        }
    }
}
