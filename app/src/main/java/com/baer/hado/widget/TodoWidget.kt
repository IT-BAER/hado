package com.baer.hado.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalGlanceId
import androidx.glance.LocalSize
import androidx.glance.R as GlanceR
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.baer.hado.R
import com.baer.hado.data.local.TokenManager
import com.baer.hado.data.model.TodoItem
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class WidgetListData(
    val entityId: String,
    val name: String,
    val items: List<TodoItem>,
    val iconType: String? = null,  // "emoji" or "image"
    val iconValue: String? = null,  // emoji chars or absolute file path
    val supportedFeatures: Int? = null
)

class TodoWidget : GlanceAppWidget() {

    /**
     * Draws [id] from its saved state. Draws directly instead of through update(), which waits for a
     * WorkManager job that HyperOS and restricted standby buckets can hold back for hours.
     */
    suspend fun publish(context: Context, id: GlanceId) {
        draw(context, id) { true }
    }

    /** Like [publish], but not while the user is ticking items: a redraw replaces the rows under the finger. */
    suspend fun publishAfterPause(context: Context, id: GlanceId) {
        do {
            WidgetTicks.awaitPause()
            // An item ticked while drawing is missing from that draw, so start over.
            val isCurrent = draw(context, id) { !WidgetTicks.isTicking }
        } while (!isCurrent)
    }

    /** Returns false when [isCurrent] turned the finished drawing down. */
    private suspend fun draw(context: Context, id: GlanceId, isCurrent: () -> Boolean): Boolean {
        try {
            val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
            val manager = AppWidgetManager.getInstance(context)
            // One draw at a time: each reads the state inside the lock, so the last one shows the newest.
            val done = drawLock.withLock {
                withTimeoutOrNull(DRAW_TIMEOUT_MS) {
                    val (views, rowOrder) = withContext(drawDispatcher) {
                        render(context, id, appWidgetId, manager.getAppWidgetOptions(appWidgetId))
                    }
                    isCurrent().also {
                        if (it) {
                            manager.updateAppWidget(appWidgetId, views)
                            updateAppWidgetState(context, id) { prefs -> prefs[TodoWidgetKeys.ROW_ORDER_KEY] = rowOrder }
                        }
                    }
                }
            }
            if (done == null) Log.w("HAdo", "Widget render timed out")
            return done ?: true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("HAdo", "Widget render failed", e)
            return true
        }
    }

    /**
     * Glance starts this for a system widget update. It must not provide content: Glance would publish it with
     * the list nested in its own layout, and Android 17 QPR2 rebuilds nested views on every update, which
     * scrolls the list back to the top.
     */
    override suspend fun provideGlance(context: Context, id: GlanceId) = publish(context, id)

    /** Returns the drawing and its value for [TodoWidgetKeys.ROW_ORDER_KEY]. */
    private suspend fun render(context: Context, id: GlanceId, appWidgetId: Int, options: Bundle): Pair<RemoteViews, String> {
        val ticks = WidgetTicks.unsynced(context)
        val prefs = getAppWidgetState<Preferences>(context, id)
        val listsJson = prefs[TodoWidgetKeys.ALL_LISTS_KEY] ?: "[]"
        val settingsJson = prefs[TodoWidgetKeys.SETTINGS_JSON_KEY]
        val appWidgetIdParam = prefs[TodoWidgetKeys.APP_WIDGET_ID_KEY] ?: ""

        val savedLists = try {
            val type = object : TypeToken<List<WidgetListData>>() {}.type
            Gson().fromJson<List<WidgetListData>>(listsJson, type)
        } catch (_: Exception) {
            emptyList()
        }
        val allLists = if (ticks.isEmpty()) savedLists
        else WidgetTicks.applyTo(savedLists, ticks, WidgetSettingsManager.accountIdFor(context, appWidgetId))

        val settings = try {
            if (settingsJson != null) Gson().fromJson(settingsJson, WidgetSettings::class.java)
            else WidgetSettings()
        } catch (_: Exception) {
            WidgetSettings()
        }

        // Apply display filters
        val lists = allLists.let { raw ->
            val selectedLists = if (settings.selectedListIds.isNotEmpty()) {
                raw.filter { it.entityId in settings.selectedListIds }
            } else {
                raw
            }
            val orderedLists = if (settings.listOrder.isNotEmpty()) {
                val orderMap = settings.listOrder.withIndex().associate { (i, id) -> id to i }
                selectedLists.sortedBy { orderMap[it.entityId] ?: Int.MAX_VALUE }
            } else {
                selectedLists
            }
            if (!settings.showCompleted) {
                orderedLists.map { list -> list.copy(items = list.items.filter { !it.isCompleted }) }
            } else {
                orderedLists
            }
        }

        val hideListHeader = settings.hideSingleListName && lists.size == 1
        val showMic = settings.showWidgetMic && VoiceInput.isAvailable(context)
        // The title bar has its own refresh button; the corner one stands in for it when the bar is hidden.
        val showCornerRefresh = !settings.showTitle && settings.showCornerRefresh

        // Carousel: one list per page, picked with the pager. A lone list has nothing to page through.
        val carouselActive = settings.carouselMode && lists.size > 1
        val pageIndex = if (carouselActive) {
            val current = prefs[TodoWidgetKeys.CURRENT_LIST_KEY]
            lists.indexOfFirst { it.entityId == current }.coerceAtLeast(0)
        } else {
            0
        }
        val visibleLists = if (carouselActive) listOf(lists[pageIndex]) else lists
        // Without the title bar nothing sits above the first header. Only tighten it for the new options,
        // so widgets that use neither keep their current look.
        val tightFirstHeader = !settings.showTitle && (showCornerRefresh || carouselActive)

        val views = RemoteViews(context.packageName, R.layout.widget_root)
        views.setViewOutlinePreferredRadius(R.id.widget_root, 16f, TypedValue.COMPLEX_UNIT_DIP)
        if (settings.backgroundOpacity < 1.0f) {
            val isDarkTheme = (context.resources.configuration.uiMode and
                    Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val baseColor = if (isDarkTheme) Color.Black else Color.White
            views.setInt(R.id.widget_root, "setBackgroundColor", baseColor.copy(alpha = settings.backgroundOpacity).toArgb())
        } else {
            views.setColor(R.id.widget_root, "setBackgroundColor", GlanceR.color.glance_colorWidgetBackground)
        }
        val outerPadding = ((if (settings.compactMode) 6 else 12) * context.resources.displayMetrics.density).toInt()
        views.setViewPadding(R.id.widget_column, 0, outerPadding, 0, outerPadding)

        views.removeAllViews(R.id.widget_title_bar)
        if (settings.showTitle) {
            val quickAddList = if (hideListHeader) lists.first() else null
            views.addStableView(R.id.widget_title_bar, GlancePart(SizeMode.Responsive(setOf(TITLE_BAR_SIZE))) { TitleBar(settings, quickAddList, appWidgetIdParam, showMic) }.compose(context, id, options), 0)
        }
        views.removeAllViews(R.id.widget_overlay)
        if (carouselActive || showCornerRefresh) {
            val overlay = GlancePart {
                Box(modifier = GlanceModifier.fillMaxSize()) {
                    if (carouselActive) {
                        CarouselPager(lists, pageIndex, settings, besideCornerButton = showCornerRefresh, widgetWidth = widgetWidth())
                    }
                    if (showCornerRefresh) {
                        CornerRefreshButton(settings)
                    }
                }
            }
            views.addStableView(R.id.widget_overlay, overlay.compose(context, id, options), 0)
        }

        views.setViewVisibility(R.id.widget_message, if (lists.isEmpty()) View.VISIBLE else View.GONE)
        views.setTextViewTextSize(R.id.widget_message, TypedValue.COMPLEX_UNIT_SP, settings.fontSize.itemSp)
        views.setTextViewText(
            R.id.widget_message,
            context.getString(
                if (prefs[TodoWidgetKeys.SERVER_REMOVED_KEY] == true) R.string.widget_server_removed
                else R.string.widget_no_lists
            )
        )

        // Lists keep their scroll offset between updates, so SelectListAction moves on to another list for each page.
        // The others are emptied and only invisible, not gone: that way they are still laid out and open at the top.
        val activeSlot = (prefs[TodoWidgetKeys.LIST_SLOT_KEY] ?: 0) % LIST_VIEW_IDS.size
        val lastOrder = prefs[TodoWidgetKeys.ROW_ORDER_KEY].orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            .takeIf { it.firstOrNull() == activeSlot.toLong() }.orEmpty().drop(1)

        val rows = mutableListOf<WidgetRow>()
        val anyListHasIcon = settings.showListIcons && visibleLists.any { list ->
            (list.iconType != null && list.iconValue != null) ||
                ListIconManager.resolveIcon(context, TokenManager.scopedKey(settings.accountId, list.entityId)) != null
        }
        visibleLists.forEachIndexed { index, list ->
            // Spare gaps take up rows that are added to the lists above.
            if (index > 0 && lastOrder.isEmpty()) repeat(SPARE_GAPS) { rows.add(WidgetRow.Gap) }
            if (!hideListHeader) {
                rows.add(WidgetRow.Header(list.entityId, list.name, list.iconType, list.iconValue, list.supportedFeatures, isFirstHeader = index == 0))
            }
            val activeItems = list.items.filter { !it.isCompleted }
            val completedItems = list.items.filter { it.isCompleted }
            if (activeItems.isEmpty() && completedItems.isEmpty()) {
                rows.add(WidgetRow.EmptyHint(list.entityId))
            }
            for (item in activeItems) {
                rows.add(WidgetRow.Item(list.entityId, item, list.name, list.supportedFeatures))
            }
            for (item in completedItems) {
                rows.add(WidgetRow.Item(list.entityId, item, list.name, list.supportedFeatures))
            }
        }
        // Without header and top bar the widget has no other add entry point.
        if (hideListHeader && !settings.showTitle) {
            val list = lists.first()
            rows.add(WidgetRow.AddRow(list.entityId, list.name, list.supportedFeatures))
        }
        // Lets the last row scroll clear of the floating refresh button and page switcher.
        if (lists.isNotEmpty() && (showCornerRefresh || carouselActive)) {
            rows.add(WidgetRow.BottomSpace)
        }
        val rowViews = WidgetRowViews(context, settings, appWidgetIdParam, showMic, tightFirstHeader, anyListHasIcon)
        val placedRows = rows.keepingPlaces(lastOrder)

        LIST_VIEW_IDS.forEachIndexed { slot, listViewId ->
            val slotRows = if (slot == activeSlot) placedRows else emptyList()
            val items = RemoteViews.RemoteCollectionItems.Builder()
                .setHasStableIds(true)
                .setViewTypeCount(WidgetRowViews.LAYOUT_COUNT)
            slotRows.forEach { items.addItem(it.stableId, rowViews.create(it)) }
            views.setRemoteAdapter(listViewId, items.build())
            views.setPendingIntentTemplate(listViewId, WidgetRowTapReceiver.pendingIntentTemplate(context, appWidgetId))
            views.setViewVisibility(listViewId, if (slot == activeSlot) View.VISIBLE else View.INVISIBLE)
        }
        return views to (listOf(activeSlot.toLong()) + placedRows.map { it.placeKey }).joinToString(",")
    }

    /**
     * After an update a list shows the same row number at the top again, whatever row that is now. Gaps in place of
     * rows that disappeared since [lastOrder] let the rows below keep their numbers.
     */
    private fun List<WidgetRow>.keepingPlaces(lastOrder: List<Long>): List<WidgetRow> {
        val lastPlaces = lastOrder.withIndex().associate { (place, key) -> key to place }
        val places = map { lastPlaces[it.placeKey] ?: -1 }
        val keptRows = longestRise(places)
        val result = mutableListOf<WidgetRow>()
        var gaps = 0
        forEachIndexed { index, row ->
            while (index in keptRows && result.size < places[index] && gaps < MAX_GAPS) {
                result.add(WidgetRow.Gap)
                gaps++
            }
            result.add(row)
        }
        return result
    }

    /** Indexes of the longest series of rows still in their old order. Leaves out new rows (-1) and rows that moved. */
    private fun longestRise(places: List<Int>): Set<Int> {
        val lengths = IntArray(places.size)
        val previous = IntArray(places.size) { -1 }
        var last = -1
        for (i in places.indices) {
            if (places[i] < 0) continue
            lengths[i] = 1
            for (j in 0 until i) {
                if (places[j] in 0 until places[i] && lengths[j] >= lengths[i]) {
                    lengths[i] = lengths[j] + 1
                    previous[i] = j
                }
            }
            if (last < 0 || lengths[i] > lengths[last]) last = i
        }
        return generateSequence(last) { previous[it] }.takeWhile { it >= 0 }.toSet()
    }

    @Composable
    private fun TitleBar(settings: WidgetSettings, quickAddList: WidgetListData?, appWidgetId: String, showMic: Boolean) {
        val outerPadding = if (settings.compactMode) 6.dp else 12.dp
        val headerBottomPad = if (settings.compactMode) 4.dp else 8.dp
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(bottom = headerBottomPad, start = outerPadding, end = outerPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(actionRunCallback<OpenAppAction>()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    provider = ImageProvider(R.mipmap.ic_launcher_monochrome),
                    contentDescription = null,
                    modifier = GlanceModifier.size(48.dp),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.primary)
                )
                Spacer(GlanceModifier.width(6.dp))
                Text(
                    text = settings.customTitle.ifBlank { LocalContext.current.getString(R.string.app_name) },
                    style = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = settings.fontSize.titleSp.sp,
                        color = GlanceTheme.colors.onSurface
                    ),
                    maxLines = 1
                )
            }
            if (quickAddList != null) {
                QuickAddButtons(quickAddList, appWidgetId, showMic)
                Spacer(GlanceModifier.width(4.dp))
            }
            Image(
                provider = ImageProvider(R.drawable.ic_widget_refresh),
                contentDescription = LocalContext.current.getString(R.string.cd_refresh),
                modifier = GlanceModifier
                    .size(22.dp)
                    .clickable(actionRunCallback<RefreshAction>()),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurfaceVariant)
            )
        }
    }

    /** Small round refresh button floating in the bottom-right corner, for widgets without a title bar. */
    @Composable
    private fun CornerRefreshButton(settings: WidgetSettings) {
        val inset = if (settings.compactMode) 4.dp else 8.dp
        Box(
            modifier = GlanceModifier.fillMaxSize().padding(end = inset, bottom = inset),
            contentAlignment = Alignment.BottomEnd
        ) {
            Box(
                modifier = GlanceModifier
                    .size(CORNER_BUTTON_SIZE)
                    .cornerRadius(CORNER_BUTTON_SIZE / 2)
                    .background(colorProvider = GlanceTheme.colors.secondaryContainer)
                    .clickable(actionRunCallback<RefreshAction>()),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_refresh),
                    contentDescription = LocalContext.current.getString(R.string.cd_refresh),
                    modifier = GlanceModifier.size(20.dp),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer)
                )
            }
        }
    }

    /**
     * Page switcher for carousel widgets, floating at the bottom: previous arrow, a dot per list and
     * next arrow. Home screen widgets can't swipe, so paging is by tap; the arrows wrap around.
     * The middle shows dots when they fit the widget's width, else a "2/7" counter, else nothing.
     * It stays centred, keeping clear of the corner refresh button; on widgets too narrow for that it
     * moves left just far enough to clear the button.
     */
    @Composable
    private fun CarouselPager(lists: List<WidgetListData>, pageIndex: Int, settings: WidgetSettings, besideCornerButton: Boolean, widgetWidth: Dp) {
        val context = LocalContext.current
        val inset = if (settings.compactMode) 4.dp else 8.dp
        val endRoom = if (besideCornerButton) CORNER_BUTTON_SPACE else inset
        val room = widgetWidth - inset - endRoom
        val showDots = lists.size <= MAX_PAGER_DOTS && PAGER_ARROW_WIDTH * 2 + PAGER_DOT_WIDTH * lists.size <= room
        // Sized for the widest page number at the system font size, so it never clips.
        val counterWidth = (PAGER_COUNTER_DIGIT_WIDTH * "${lists.size}/${lists.size}".length)
            .coerceAtLeast(PAGER_COUNTER_MIN_WIDTH) * context.resources.configuration.fontScale.coerceAtLeast(1f)
        val showCounter = !showDots && PAGER_ARROW_WIDTH * 2 + counterWidth <= room
        // On the narrowest widgets even the arrows get squeezed, down to a still tappable width.
        val arrowWidth = if (showDots || showCounter) PAGER_ARROW_WIDTH
        else (room / 2).coerceIn(PAGER_MIN_ARROW_WIDTH, PAGER_ARROW_WIDTH)
        val pagerWidth = arrowWidth * 2 + when {
            showDots -> PAGER_DOT_WIDTH * lists.size
            showCounter -> counterWidth
            else -> 0.dp
        }
        // Centred between equal margins that clear the corner button, which also keeps it centred in landscape.
        // When that doesn't fit, start it where it ends just before the button, as near the centre as it gets.
        val centred = pagerWidth <= widgetWidth - endRoom * 2
        val start = ((widgetWidth - pagerWidth) / 2).coerceAtMost(widgetWidth - endRoom - pagerWidth).coerceAtLeast(inset)
        val previous = lists[(pageIndex - 1 + lists.size) % lists.size]
        val next = lists[(pageIndex + 1) % lists.size]
        Box(
            modifier = GlanceModifier.fillMaxSize().padding(
                start = if (centred) endRoom else start,
                end = if (centred) endRoom else 0.dp,
                bottom = inset
            ),
            contentAlignment = if (centred) Alignment.BottomCenter else Alignment.BottomStart
        ) {
            Row(
                modifier = GlanceModifier
                    .height(CORNER_BUTTON_SIZE)
                    .cornerRadius(CORNER_BUTTON_SIZE / 2)
                    .background(colorProvider = GlanceTheme.colors.secondaryContainer),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PagerArrow(R.drawable.ic_widget_chevron_left, context.getString(R.string.cd_previous_list), previous.entityId, arrowWidth)
                if (showDots) {
                    lists.forEachIndexed { index, list ->
                        PagerDot(list, active = index == pageIndex)
                    }
                } else if (showCounter) {
                    Text(
                        text = "${pageIndex + 1}/${lists.size}",
                        style = TextStyle(
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = GlanceTheme.colors.onSecondaryContainer,
                            textAlign = TextAlign.Center
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.width(counterWidth)
                    )
                }
                PagerArrow(R.drawable.ic_widget_chevron_right, context.getString(R.string.cd_next_list), next.entityId, arrowWidth)
            }
        }
    }

    @Composable
    private fun PagerArrow(@DrawableRes icon: Int, description: String, targetEntityId: String, width: Dp) {
        Box(
            modifier = GlanceModifier
                .size(width = width, height = CORNER_BUTTON_SIZE)
                .clickable(selectListAction(targetEntityId)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(icon),
                contentDescription = description,
                modifier = GlanceModifier.size(22.dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSecondaryContainer)
            )
        }
    }

    @Composable
    private fun PagerDot(list: WidgetListData, active: Boolean) {
        Box(
            modifier = GlanceModifier
                .size(width = PAGER_DOT_WIDTH, height = CORNER_BUTTON_SIZE)
                .clickable(selectListAction(list.entityId)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_dot),
                contentDescription = LocalContext.current.getString(R.string.cd_show_list, list.name),
                modifier = GlanceModifier.size(if (active) 9.dp else 7.dp),
                colorFilter = ColorFilter.tint(
                    if (active) GlanceTheme.colors.onSecondaryContainer else GlanceTheme.colors.outline
                )
            )
        }
    }

    /**
     * The widget's portrait width, its narrowest.
     * Before the launcher reports a size, fall back to the minimum size from the widget info.
     */
    @Composable
    private fun widgetWidth(): Dp {
        val context = LocalContext.current
        val glanceId = LocalGlanceId.current
        val minWidth = try {
            val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
            AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
                .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        } catch (_: Exception) {
            0
        }
        return if (minWidth > 0) minWidth.dp else LocalSize.current.width
    }

    private fun selectListAction(entityId: String): Action =
        actionRunCallback<SelectListAction>(actionParametersOf(SelectListAction.PARAM_ENTITY_ID to entityId))

    @Composable
    private fun QuickAddButtons(list: WidgetListData, appWidgetId: String, showMic: Boolean) {
        QuickAddButtons(list.entityId, list.name, list.supportedFeatures, appWidgetId, showMic)
    }

    @Composable
    private fun QuickAddButtons(entityId: String, name: String, supportedFeatures: Int?, appWidgetId: String, showMic: Boolean) {
        if (showMic) {
            WidgetIconButton(
                R.drawable.ic_widget_mic,
                R.string.cd_voice_input,
                quickAddAction(entityId, name, supportedFeatures, appWidgetId, startVoice = true)
            )
        }
        WidgetIconButton(
            R.drawable.ic_widget_add,
            R.string.cd_add_item,
            quickAddAction(entityId, name, supportedFeatures, appWidgetId, startVoice = false)
        )
    }

    @Composable
    private fun WidgetIconButton(@DrawableRes icon: Int, @StringRes description: Int, action: Action) {
        Box(
            modifier = GlanceModifier.size(36.dp).cornerRadius(18.dp).clickable(action),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(icon),
                contentDescription = LocalContext.current.getString(description),
                modifier = GlanceModifier.size(22.dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary)
            )
        }
    }

    private fun quickAddAction(entityId: String, name: String, supportedFeatures: Int?, appWidgetId: String, startVoice: Boolean): Action =
        actionRunCallback<QuickAddAction>(quickAddParameters(entityId, name, supportedFeatures, appWidgetId, startVoice))
}

/**
 * A part of the widget that Glance lays out, to be placed into the root layout.
 * Glance tells taps apart by view number and size only, and numbers each part from the start. Two parts of one
 * widget therefore need different sizes, or a button of one part would run the action of the other.
 */
private class GlancePart(
    override val sizeMode: SizeMode = SizeMode.Single,
    private val content: @Composable () -> Unit
) : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { GlanceTheme { content() } }
    }
}

sealed class WidgetRow {
    abstract val stableId: Long

    /** Finds the row in the previous drawing. An item gets a new place when its status changes. */
    open val placeKey: Long get() = stableId

    data class Header(val entityId: String, val name: String, val iconType: String?, val iconValue: String?, val supportedFeatures: Int?, val isFirstHeader: Boolean) : WidgetRow() {
        override val stableId: Long get() = entityId.hashCode().toLong()
    }

    data class Item(val entityId: String, val item: TodoItem, val listName: String = "", val supportedFeatures: Int? = null) : WidgetRow() {
        override val stableId: Long get() = item.uid.hashCode().toLong()
        override val placeKey: Long get() = if (item.isCompleted) stableId + Int.MAX_VALUE.toLong() * 4 else stableId
    }

    data class EmptyHint(val entityId: String) : WidgetRow() {
        override val stableId: Long get() = (entityId + "_empty").hashCode().toLong()
    }

    data class AddRow(val entityId: String, val name: String, val supportedFeatures: Int?) : WidgetRow() {
        override val stableId: Long get() = (entityId + "_add").hashCode().toLong()
    }

    /** Empty row at the end of the list, so the corner refresh button never covers the last item. */
    data object BottomSpace : WidgetRow() {
        override val stableId: Long get() = "bottom_space".hashCode().toLong()
    }

    /** Invisible row that only takes up a row number, see TodoWidget.keepingPlaces. */
    data object Gap : WidgetRow() {
        override val stableId: Long get() = "gap".hashCode().toLong()
    }
}

private val drawLock = Mutex()
/** Glance builds and copies a layout in separate coroutines without a lock, so they must not run in parallel. */
@OptIn(ExperimentalCoroutinesApi::class)
private val drawDispatcher = Dispatchers.Default.limitedParallelism(1)
private const val DRAW_TIMEOUT_MS = 5_000L
private const val SPARE_GAPS = 10
/** Keeps the update small. Where no gap is left, a scrolled list moves by one row. */
private const val MAX_GAPS = 100
// Only an identity, see GlancePart: smaller than any widget, and the title bar does not read its size.
private val TITLE_BAR_SIZE = DpSize(1.dp, 1.dp)

private val CORNER_BUTTON_SIZE = 36.dp
// Button size plus its inset. widget_row_space.xml has the same height, so the last row ends just above the button.
private val CORNER_BUTTON_SPACE = 48.dp
// Most lists the carousel pager shows as dots; beyond this it shows a counter. Glance rows hold at most 10 children.
private const val MAX_PAGER_DOTS = 5
private val PAGER_ARROW_WIDTH = 32.dp
private val PAGER_MIN_ARROW_WIDTH = 24.dp
private val PAGER_DOT_WIDTH = 18.dp
private val PAGER_COUNTER_MIN_WIDTH = 40.dp
private val PAGER_COUNTER_DIGIT_WIDTH = 8.dp
private val LIST_VIEW_IDS = intArrayOf(
    R.id.widget_list_0, R.id.widget_list_1, R.id.widget_list_2, R.id.widget_list_3, R.id.widget_list_4,
    R.id.widget_list_5, R.id.widget_list_6, R.id.widget_list_7, R.id.widget_list_8, R.id.widget_list_9
)

object TodoWidgetKeys {
    /** List slot and [WidgetRow.placeKey] of each row in the last drawing, separated by commas. */
    val ROW_ORDER_KEY = stringPreferencesKey("widget_row_order")
    val ALL_LISTS_KEY = stringPreferencesKey("widget_all_lists")
    val SETTINGS_JSON_KEY = stringPreferencesKey("widget_settings_json")
    val APP_WIDGET_ID_KEY = stringPreferencesKey("widget_app_widget_id")
    val SERVER_REMOVED_KEY = booleanPreferencesKey("widget_server_removed")
    /** Entity id of the list page a carousel widget is showing. */
    val CURRENT_LIST_KEY = stringPreferencesKey("widget_current_list")
    /** Counts page changes; picks the ListView that shows the page. */
    val LIST_SLOT_KEY = intPreferencesKey("widget_list_slot")
}
