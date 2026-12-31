package com.baer.hado.widget

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import com.baer.hado.data.local.LocalTodoStore
import com.baer.hado.data.local.TokenManager
import com.baer.hado.data.model.TodoItemStatus
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Items ticked in a widget whose sync is not confirmed yet. Widgets show them in their new state at once, and an
 * item only falls back to its old state when the sync fails or gets no answer in time.
 * Saved on disk, so a tick survives the end of the process; the next tick or refresh sends it.
 */
internal object WidgetTicks {

    data class Target(val accountId: String?, val entityId: String, val itemUid: String) {
        /** A plain list, because release builds rename the fields. */
        fun toKey(): String = gson.toJson(listOf(accountId.orEmpty(), entityId, itemUid))

        companion object {
            fun fromKey(key: String): Target {
                val (accountId, entityId, itemUid) = gson.fromJson(key, Array<String>::class.java)
                return Target(accountId.ifEmpty { null }, entityId, itemUid)
            }
        }
    }

    private const val SYNC_TIMEOUT_MS = 15_000L
    /** Redrawing replaces the rows, which would cut off a row's animation or swallow the next tap. */
    private const val PAUSE_MS = 600L

    private val gson = Gson()
    private val listType = object : TypeToken<List<WidgetListData>>() {}.type

    /** Guards the saved ticks together with [sending] and [drawJob]. */
    private val lock = Any()
    private val sending = mutableMapOf<String, Job>()
    private var drawJob: Job? = null
    @Volatile private var lastTickAt = -PAUSE_MS

    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val drawScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun store(context: Context) = context.getSharedPreferences("widget_ticks", Context.MODE_PRIVATE)

    /** Shows [target] as [completed] and starts its sync. */
    fun add(context: Context, target: Target, completed: Boolean) {
        lastTickAt = SystemClock.elapsedRealtime()
        synchronized(lock) { store(context).edit().putBoolean(target.toKey(), completed).apply() }
        sendAll(context)
        drawAfterPause(context)
    }

    /** Forgets every tick that has not been synced. */
    fun clear(context: Context) = synchronized(lock) { store(context).edit().clear().apply() }

    /** New state by item. Read this before the saved lists: a synced tick moves from here into the lists. */
    fun unsynced(context: Context): Map<Target, Boolean> =
        store(context).all.entries.associate { (key, completed) -> Target.fromKey(key) to (completed as Boolean) }

    fun applyTo(lists: List<WidgetListData>, ticks: Map<Target, Boolean>, accountId: String?): List<WidgetListData> =
        ticks.entries.filter { it.key.accountId == accountId }
            .fold(lists) { result, (target, completed) -> result.withStatus(target, completed) }

    /** Sends what is left over from an ended process, then waits until every tick in [scope] has its answer. */
    suspend fun awaitSync(context: Context, scope: (Target) -> Boolean = { true }) {
        sendAll(context)
        synchronized(lock) { sending.filterKeys { scope(Target.fromKey(it)) }.values.toList() }.joinAll()
    }

    private fun remainingPause() = lastTickAt + PAUSE_MS - SystemClock.elapsedRealtime()

    val isTicking: Boolean get() = remainingPause() > 0

    /** Waits until the user has stopped ticking for a moment. */
    suspend fun awaitPause() {
        while (isTicking) delay(remainingPause())
    }

    private fun sendAll(context: Context) = synchronized(lock) {
        store(context).all.keys.filter { it !in sending }.forEach { key -> sending[key] = syncScope.launch { sync(context, key) } }
    }

    private suspend fun sync(context: Context, key: String) {
        val target = Target.fromKey(key)
        while (true) {
            val completed = store(context).getBoolean(key, false)
            val synced = try {
                send(context, target, completed).also { if (it) saveToLists(context, target, completed) }
            } catch (e: Exception) {
                Log.w("HAdo", "Widget tick sync failed", e)
                false
            }
            // Tapped again in the meantime: send the newer state as well.
            val isLatest = synchronized(lock) {
                (store(context).getBoolean(key, completed) == completed).also {
                    if (it) {
                        store(context).edit().remove(key).apply()
                        sending -= key
                    }
                }
            }
            if (isLatest) {
                if (!synced) {
                    Log.w("HAdo", "Widget tick was not synced, showing the item again")
                    drawAfterPause(context)
                }
                return
            }
        }
    }

    private fun send(context: Context, target: Target, completed: Boolean): Boolean {
        if (TokenManager(context).isDemoMode) {
            LocalTodoStore(context).updateItemStatus(target.entityId, target.itemUid, completed)
            return true
        }
        // Without an account id the client would talk to the active server instead of the removed one.
        val accountId = target.accountId ?: return false
        val payload = gson.toJson(
            mapOf(
                "entity_id" to target.entityId,
                "item" to target.itemUid,
                "status" to if (completed) "completed" else "needs_action"
            )
        )
        return WidgetHttpClient(context, accountId, SYNC_TIMEOUT_MS)
            .post("api/services/todo/update_item", payload)?.use { it.isSuccessful } ?: false
    }

    private suspend fun saveToLists(context: Context, target: Target, completed: Boolean) {
        val manager = GlanceAppWidgetManager(context)
        manager.getGlanceIds(TodoWidget::class.java).forEach { id ->
            val appWidgetId = manager.getAppWidgetId(id)
            // Same entity id on another server is a different list.
            if (WidgetSettingsManager.accountIdFor(context, appWidgetId) != target.accountId) return@forEach
            updateAppWidgetState(context, id) { prefs ->
                val lists: List<WidgetListData> = gson.fromJson(prefs[TodoWidgetKeys.ALL_LISTS_KEY] ?: "[]", listType)
                prefs[TodoWidgetKeys.ALL_LISTS_KEY] = gson.toJson(lists.withStatus(target, completed))
                TodoWidgetWorker.discardRunningFetches(appWidgetId)
            }
        }
    }

    private fun drawAfterPause(context: Context) = synchronized(lock) {
        drawJob?.cancel()
        drawJob = drawScope.launch {
            GlanceAppWidgetManager(context).getGlanceIds(TodoWidget::class.java).forEach { TodoWidget().publishAfterPause(context, it) }
        }
    }

    private fun List<WidgetListData>.withStatus(target: Target, completed: Boolean) = map { list ->
        if (list.entityId != target.entityId) return@map list
        val status = if (completed) TodoItemStatus.COMPLETED else TodoItemStatus.NEEDS_ACTION
        list.copy(items = list.items.map { if (it.uid == target.itemUid) it.copy(status = status) else it })
    }
}
