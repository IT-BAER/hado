package com.baer.hado.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.glance.R as GlanceR
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.mutableActionParametersOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import com.baer.hado.R
import com.baer.hado.data.local.TokenManager
import com.baer.hado.data.model.TodoItem
import com.google.gson.Gson
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Builds the rows of the widget's list. ListViews reuse row views, so a row must set everything that
 * can differ between two rows of the same layout. Texts are set here and not in the layouts, because the launcher
 * loads those in the phone's language and not in the one chosen for the app.
 */
internal class WidgetRowViews(
    private val context: Context,
    private val settings: WidgetSettings,
    private val appWidgetId: String,
    private val showMic: Boolean,
    private val tightFirstHeader: Boolean,
    private val anyListHasIcon: Boolean
) {
    private val density = context.resources.displayMetrics.density
    private val isRtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val hzPad = if (settings.compactMode) 6 else 12
    // Lines the 40dp checkbox cell up with the list icons in the headers.
    private val cellStartPad = if (hzPad > 8) hzPad - 8 else 2

    fun create(row: WidgetRow): RemoteViews = when (row) {
        is WidgetRow.Header -> header(row)
        is WidgetRow.Item -> item(row)
        is WidgetRow.EmptyHint -> rowViews(R.layout.widget_row_hint).apply {
            setTextViewText(R.id.hint_text, context.getString(R.string.widget_all_done))
            setTextSize(R.id.hint_text, settings.fontSize.itemSp - 2)
        }
        is WidgetRow.AddRow -> addRow(row)
        is WidgetRow.BottomSpace -> rowViews(R.layout.widget_row_space)
        is WidgetRow.Gap -> rowViews(R.layout.widget_row_gap)
    }

    private fun header(row: WidgetRow.Header) = rowViews(R.layout.widget_row_header).apply {
        val topPad = when {
            row.isFirstHeader && tightFirstHeader -> if (settings.compactMode) 2 else 4
            settings.compactMode && row.isFirstHeader -> 10
            settings.compactMode -> 6
            row.isFirstHeader -> 16
            else -> 10
        }
        setPadding(R.id.row, start = hzPad, end = hzPad - 6)
        setPadding(R.id.row_main, top = topPad, bottom = if (settings.compactMode) 6 else 8)
        setHeaderIcon(row)
        setTextViewText(R.id.header_name, row.name)
        setTextSize(R.id.header_name, settings.fontSize.titleSp)
        setTap(
            R.id.row_main, RowAction.ADD_ITEM,
            actionParametersOf(
                AddItemAction.PARAM_ENTITY_ID to row.entityId,
                AddItemAction.PARAM_LIST_NAME to row.name,
                AddItemAction.PARAM_SUPPORTED_FEATURES to (row.supportedFeatures ?: 0).toString(),
                AddItemAction.PARAM_AUTO_FOCUS to settings.autoFocusOnOpen.toString(),
                AddItemAction.PARAM_WIDGET_ID to appWidgetId
            )
        )
        setContentDescription(R.id.row_add, context.getString(R.string.cd_add_item))
        setTap(R.id.row_add, RowAction.QUICK_ADD, quickAddParameters(row.entityId, row.name, row.supportedFeatures, appWidgetId, startVoice = false))
        setMic(row.entityId, row.name, row.supportedFeatures)
    }

    /** Icon: emoji as text, image as bitmap, mdi as emoji fallback, or blank space to align with lists that have icons. */
    private fun RemoteViews.setHeaderIcon(row: WidgetRow.Header) {
        fun resolveIcon() = ListIconManager.resolveIcon(context, TokenManager.scopedKey(settings.accountId, row.entityId))
        val fallbackIcon = if (settings.showListIcons && (row.iconType == null || row.iconValue == null)) resolveIcon() else null
        val type = fallbackIcon?.type?.name?.lowercase() ?: row.iconType
        val value = (fallbackIcon?.value ?: row.iconValue).takeIf { settings.showListIcons }

        val bitmap = if (type == "image" && value != null) BitmapFactory.decodeFile(value) else null
        val emoji = when {
            value == null || bitmap != null -> null
            type == "emoji" -> value
            type == "mdi" -> ListIconManager.mapMdiToEmoji(value) ?: "📋"
            type == "image" -> resolveIcon()?.takeIf { it.type == ListIconManager.IconType.EMOJI }?.value
            else -> null
        }

        setViewVisibility(R.id.header_emoji, if (emoji != null) View.VISIBLE else View.GONE)
        setTextViewText(R.id.header_emoji, emoji)
        setTextSize(R.id.header_emoji, settings.fontSize.titleSp)

        val iconSize = settings.fontSize.titleSp * 1.4f
        setViewVisibility(
            R.id.header_image,
            when {
                bitmap != null -> View.VISIBLE
                emoji == null && settings.showListIcons && anyListHasIcon -> View.INVISIBLE
                else -> View.GONE
            }
        )
        setImageViewBitmap(R.id.header_image, bitmap)
        setSize(R.id.header_image, iconSize)
        setViewOutlinePreferredRadius(R.id.header_image, iconSize / 2, TypedValue.COMPLEX_UNIT_DIP)
    }

    private fun item(row: WidgetRow.Item): RemoteViews {
        val item = row.item
        val layoutId = when {
            settings.checkboxOnly -> if (item.isCompleted) R.layout.widget_row_item_split_done else R.layout.widget_row_item_split
            else -> if (item.isCompleted) R.layout.widget_row_item_done else R.layout.widget_row_item
        }
        return rowViews(layoutId).apply {
            setInt(R.id.row, "setBackgroundColor", if (item.isOverdue) OVERDUE_BACKGROUND else Color.TRANSPARENT)
            setPadding(R.id.row, start = cellStartPad)
            setPadding(R.id.item_content, end = hzPad)

            val showDue = item.due != null && !item.isCompleted
            val due = if (showDue) buildWidgetDueText(item) else null
            val description = item.description?.takeIf { it.isNotBlank() && !item.isCompleted }?.lines()?.first()
            setTick(item, due, description)
            setOnCheckedChangeResponse(
                R.id.item_tick,
                RemoteViews.RemoteResponse.fromFillInIntent(
                    RowAction.TOGGLE.fillInIntent(
                        actionParametersOf(
                            ToggleItemAction.PARAM_ENTITY_ID to row.entityId,
                            ToggleItemAction.PARAM_ITEM_UID to item.uid,
                            ToggleItemAction.PARAM_COMPLETED to item.isCompleted.toString()
                        )
                    )
                )
            )
            if (settings.checkboxOnly) {
                setInt(R.id.item_body, "setBackgroundResource", R.drawable.widget_ripple)
                setTap(
                    R.id.item_body, RowAction.VIEW_ITEM,
                    actionParametersOf(
                        ViewItemAction.PARAM_ENTITY_ID to row.entityId,
                        ViewItemAction.PARAM_LIST_NAME to row.listName,
                        ViewItemAction.PARAM_SUPPORTED_FEATURES to (row.supportedFeatures ?: 0).toString(),
                        ViewItemAction.PARAM_ITEM_UID to item.uid,
                        ViewItemAction.PARAM_ITEM_JSON to Gson().toJson(item),
                        ViewItemAction.PARAM_WIDGET_ID to appWidgetId
                    )
                )
            }

            setTextViewText(R.id.item_summary, if (item.isCompleted) struckThrough(item.summary) else item.summary)
            setTextSize(R.id.item_summary, settings.fontSize.itemSp)
            setTextColorRes(
                R.id.item_summary,
                if (item.isCompleted) GlanceR.color.glance_colorOutline else GlanceR.color.glance_colorOnSurface
            )

            setViewVisibility(R.id.item_due, if (showDue) View.VISIBLE else View.GONE)
            setTextViewText(R.id.item_due, due)
            setTextSize(R.id.item_due, settings.fontSize.itemSp - 2)
            setTextColorRes(
                R.id.item_due,
                if (item.isOverdue) GlanceR.color.glance_colorError else GlanceR.color.glance_colorOnSurfaceVariant
            )

            setViewVisibility(R.id.item_description, if (description != null) View.VISIBLE else View.GONE)
            setTextViewText(R.id.item_description, description)
            setTextSize(R.id.item_description, settings.fontSize.itemSp - 2)
        }
    }

    /** The tick button shows the tapped state by itself until the next redraw, and gives the row its height. */
    private fun RemoteViews.setTick(item: TodoItem, due: String?, description: String?) {
        setCompoundButtonChecked(R.id.item_tick, item.isCompleted)
        setColorStateList(
            R.id.item_tick, "setButtonTintList",
            if (item.isCompleted) GlanceR.color.glance_colorOutline else GlanceR.color.glance_colorPrimary
        )
        val text = SpannableString(listOfNotNull(item.summary, due).joinToString(" "))
        val smallText = RelativeSizeSpan((settings.fontSize.itemSp - 2) / settings.fontSize.itemSp)
        text.setSpan(smallText, item.summary.length, text.length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        setTextViewText(R.id.item_tick, text)
        setTextSize(R.id.item_tick, settings.fontSize.itemSp)
        setContentDescription(R.id.item_tick, listOfNotNull(item.summary, due, description).joinToString(", "))

        val vertPad = settings.itemHeight.rowVerticalPaddingDp
        setPadding(R.id.item_tick, top = vertPad, bottom = vertPad)
        setInt(R.id.item_tick, "setMinimumHeight", ((TICK_CELL_DP + vertPad * 2) * density).toInt())
        // Undoes the closed height. The description only adds a line of space, because the text is a single line.
        setInt(R.id.item_tick, "setMaxHeight", Int.MAX_VALUE)
        setInt(R.id.item_tick, "setMinLines", if (description != null) 2 else 1)
    }

    private fun addRow(row: WidgetRow.AddRow) = rowViews(R.layout.widget_row_add).apply {
        setPadding(R.id.row, start = cellStartPad, end = hzPad - 6)
        setTextViewText(R.id.add_text, context.getString(R.string.cd_add_item))
        setTextSize(R.id.add_text, settings.fontSize.itemSp)
        setTap(R.id.row_main, RowAction.QUICK_ADD, quickAddParameters(row.entityId, row.name, row.supportedFeatures, appWidgetId, startVoice = false))
        setMic(row.entityId, row.name, row.supportedFeatures)
    }

    private fun RemoteViews.setMic(entityId: String, name: String, supportedFeatures: Int?) {
        setViewVisibility(R.id.row_mic, if (showMic) View.VISIBLE else View.GONE)
        setContentDescription(R.id.row_mic, context.getString(R.string.cd_voice_input))
        setTap(R.id.row_mic, RowAction.QUICK_ADD, quickAddParameters(entityId, name, supportedFeatures, appWidgetId, startVoice = true))
    }

    private fun rowViews(layoutId: Int) = RemoteViews(context.packageName, layoutId)

    private fun RemoteViews.setTap(viewId: Int, action: RowAction, parameters: ActionParameters) =
        setOnClickFillInIntent(viewId, action.fillInIntent(parameters))

    private fun RemoteViews.setPadding(viewId: Int, start: Int = 0, top: Int = 0, end: Int = 0, bottom: Int = 0) {
        fun px(dp: Int) = (dp * density).toInt()
        setViewPadding(viewId, px(if (isRtl) end else start), px(top), px(if (isRtl) start else end), px(bottom))
    }

    private fun RemoteViews.setSize(viewId: Int, dp: Float) {
        setViewLayoutWidth(viewId, dp, TypedValue.COMPLEX_UNIT_DIP)
        setViewLayoutHeight(viewId, dp, TypedValue.COMPLEX_UNIT_DIP)
    }

    private fun RemoteViews.setTextSize(viewId: Int, sp: Float) = setTextViewTextSize(viewId, TypedValue.COMPLEX_UNIT_SP, sp)

    private fun RemoteViews.setTextColorRes(viewId: Int, colorRes: Int) = setColor(viewId, "setTextColor", colorRes)

    private fun struckThrough(text: String) = SpannableString(text).apply {
        setSpan(StrikethroughSpan(), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
    }

    private fun buildWidgetDueText(item: TodoItem): String {
        val now = LocalDate.now()
        val icon = if (item.isOverdue) "⚠ " else "📅 "

        val dt = item.dueDateTime
        if (dt != null) {
            val dueDate = dt.toLocalDate()
            val daysDiff = ChronoUnit.DAYS.between(now, dueDate)
            val timeStr = dt.format(DateTimeFormatter.ofPattern(
                if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
            ))
            val relative = when {
                daysDiff < -1L -> context.getString(R.string.due_days_ago, -daysDiff)
                daysDiff == -1L -> context.getString(R.string.due_yesterday)
                daysDiff == 0L -> context.getString(R.string.due_today_time, timeStr)
                daysDiff == 1L -> context.getString(R.string.due_tomorrow_time, timeStr)
                daysDiff <= 7L -> context.getString(R.string.due_in_days, daysDiff)
                else -> dt.format(DateTimeFormatter.ofPattern("MMM d"))
            }
            return icon + relative
        }

        val d = item.dueDate
        if (d != null) {
            val daysDiff = ChronoUnit.DAYS.between(now, d)
            val relative = when {
                daysDiff < -1L -> context.getString(R.string.due_days_ago, -daysDiff)
                daysDiff == -1L -> context.getString(R.string.due_yesterday)
                daysDiff == 0L -> context.getString(R.string.due_today)
                daysDiff == 1L -> context.getString(R.string.due_tomorrow)
                daysDiff <= 7L -> context.getString(R.string.due_in_days, daysDiff)
                else -> d.format(DateTimeFormatter.ofPattern("MMM d"))
            }
            return icon + relative
        }

        return ""
    }

    companion object {
        /** Row layouts in use, counting all item variants. A list keeps its position only while this stays the same. */
        const val LAYOUT_COUNT = 9
        private const val OVERDUE_BACKGROUND = 0x18D32F2F
        private const val TICK_CELL_DP = 40
    }
}

internal fun quickAddParameters(entityId: String, name: String, supportedFeatures: Int?, appWidgetId: String, startVoice: Boolean): ActionParameters =
    actionParametersOf(
        QuickAddAction.PARAM_ENTITY_ID to entityId,
        QuickAddAction.PARAM_LIST_NAME to name,
        QuickAddAction.PARAM_SUPPORTED_FEATURES to (supportedFeatures ?: 0).toString(),
        QuickAddAction.PARAM_WIDGET_ID to appWidgetId,
        QuickAddAction.PARAM_START_VOICE to startVoice.toString()
    )

internal enum class RowAction(val callback: () -> ActionCallback) {
    ADD_ITEM(::AddItemAction),
    QUICK_ADD(::QuickAddAction),
    TOGGLE(::ToggleItemAction),
    VIEW_ITEM(::ViewItemAction);

    fun fillInIntent(parameters: ActionParameters): Intent {
        val bundle = Bundle()
        parameters.asMap().forEach { (key, value) -> bundle.putString(key.name, value as String) }
        return Intent().putExtra(WidgetRowTapReceiver.EXTRA_ACTION, name).putExtra(WidgetRowTapReceiver.EXTRA_PARAMETERS, bundle)
    }
}

/** Runs the action of a tapped list row. Platform lists only take one intent for all rows, plus extras per row. */
class WidgetRowTapReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = RowAction.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ACTION) } ?: return
        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val parameters = mutableActionParametersOf()
        intent.getBundleExtra(EXTRA_PARAMETERS)?.let { bundle ->
            bundle.keySet().forEach { parameters[ActionParameters.Key<String>(it)] = bundle.getString(it) }
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                action.callback().onAction(context, GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId), parameters)
            } catch (e: Exception) {
                Log.w("HAdo", "Widget row action $action failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        internal const val EXTRA_ACTION = "row_action"
        internal const val EXTRA_PARAMETERS = "row_parameters"

        /** The list's shared intent. Mutable, because the launcher adds the tapped row's extras to it. */
        fun pendingIntentTemplate(context: Context, appWidgetId: Int): PendingIntent = PendingIntent.getBroadcast(
            context,
            appWidgetId,
            Intent(context, WidgetRowTapReceiver::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }
}
