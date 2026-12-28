package com.baer.hado.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.LocalContext
import androidx.glance.LocalGlanceId
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.currentState
import androidx.glance.Image
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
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
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import com.baer.hado.R
import com.baer.hado.data.local.TokenManager
import com.baer.hado.data.model.TodoItem
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
     * Draws [id] from its saved state at once, then lets Glance's session take over. update() alone
     * waits for a WorkManager job, which HyperOS and restricted standby buckets can hold back for hours.
     * Both paths share Glance's per-widget layout config, so each must always send a full update.
     */
    suspend fun publish(context: Context, id: GlanceId) {
        try {
            val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
            val manager = AppWidgetManager.getInstance(context)
            // One draw at a time: each reads the state inside the lock, so the last one shows the newest.
            drawLock.withLock {
                withTimeoutOrNull(DRAW_TIMEOUT_MS) {
                    manager.updateAppWidget(appWidgetId, compose(context, id, manager.getAppWidgetOptions(appWidgetId)))
                } ?: Log.w("HAdo", "Direct widget render timed out")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("HAdo", "Direct widget render failed", e)
        }
        update(context, id)
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            GlanceTheme {
                WidgetContent()
            }
        }
    }

    @Composable
    private fun WidgetContent() {
        val prefs = currentState<Preferences>()
        val listsJson = prefs[TodoWidgetKeys.ALL_LISTS_KEY] ?: "[]"
        val settingsJson = prefs[TodoWidgetKeys.SETTINGS_JSON_KEY]
        val appWidgetId = prefs[TodoWidgetKeys.APP_WIDGET_ID_KEY] ?: ""

        val allLists = try {
            val type = object : TypeToken<List<WidgetListData>>() {}.type
            Gson().fromJson<List<WidgetListData>>(listsJson, type)
        } catch (_: Exception) {
            emptyList()
        }

        val settings = try {
            if (settingsJson != null) Gson().fromJson(settingsJson, WidgetSettings::class.java)
            else WidgetSettings()
        } catch (_: Exception) {
            WidgetSettings()
        }

        val pendingToggleIds = TodoWidgetKeys.pendingToggleIds(prefs)
        val context = LocalContext.current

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

        val outerPadding = if (settings.compactMode) 6.dp else 12.dp
        val headerBottomPad = if (settings.compactMode) 4.dp else 8.dp
        val isDarkTheme = (LocalContext.current.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val bgModifier = if (settings.backgroundOpacity < 1.0f) {
            val baseColor = if (isDarkTheme) Color.Black else Color.White
            GlanceModifier.background(color = baseColor.copy(alpha = settings.backgroundOpacity))
        } else {
            GlanceModifier.background(colorProvider = GlanceTheme.colors.widgetBackground)
        }

        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .then(bgModifier)
                .cornerRadius(16.dp)
        ) {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .padding(vertical = outerPadding)
            ) {
                // Top bar
                if (settings.showTitle) {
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
                        if (hideListHeader) {
                            QuickAddButtons(lists.first(), appWidgetId, showMic)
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

                if (lists.isEmpty()) {
                    Box(
                        modifier = GlanceModifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = LocalContext.current.getString(
                                if (prefs[TodoWidgetKeys.SERVER_REMOVED_KEY] == true) R.string.widget_server_removed
                                else R.string.widget_no_lists
                            ),
                            style = TextStyle(
                                color = GlanceTheme.colors.onSurfaceVariant,
                                fontSize = settings.fontSize.itemSp.sp
                            )
                        )
                    }
                } else {
                    val rows = mutableListOf<WidgetRow>()
                    val anyListHasIcon = settings.showListIcons && visibleLists.any { list ->
                        (list.iconType != null && list.iconValue != null) ||
                            ListIconManager.resolveIcon(context, TokenManager.scopedKey(settings.accountId, list.entityId)) != null
                    }
                    visibleLists.forEachIndexed { index, list ->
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
                        rows.add(WidgetRow.AddRow(lists.first().entityId))
                    }
                    // Lets the last row scroll clear of the floating refresh button and page switcher.
                    if (showCornerRefresh || carouselActive) {
                        rows.add(WidgetRow.BottomSpace)
                    }

                    val rowList: @Composable () -> Unit = {
                        LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                            items(rows, itemId = { it.stableId }) { row ->
                                when (row) {
                                    is WidgetRow.Header -> ListHeader(row.entityId, row.name, row.iconType, row.iconValue, row.supportedFeatures, row.isFirstHeader, tightFirstHeader, settings, anyListHasIcon, appWidgetId, showMic)
                                    is WidgetRow.Item -> TodoItemRow(row.item, row.entityId, row.listName, row.supportedFeatures, settings, pendingToggleIds.contains(pendingToggleKey(row.entityId, row.item.uid)), appWidgetId)
                                    is WidgetRow.EmptyHint -> EmptyHintRow(settings)
                                    is WidgetRow.AddRow -> AddRow(lists.first(), settings, appWidgetId, showMic)
                                    is WidgetRow.BottomSpace -> Spacer(GlanceModifier.fillMaxWidth().height(CORNER_BUTTON_SPACE))
                                }
                            }
                        }
                    }
                    if (carouselActive) {
                        // Glance reuses a list's view between updates, so one shared list would open every page at the
                        // previous page's scroll offset. A slot per page gives each page a list of its own.
                        val activeSlot = pageIndex % MAX_PAGE_SLOTS
                        Box(modifier = GlanceModifier.fillMaxSize()) {
                            for (slot in 0 until minOf(lists.size, MAX_PAGE_SLOTS)) {
                                if (slot == activeSlot) rowList() else Spacer(GlanceModifier.size(0.dp))
                            }
                        }
                    } else {
                        rowList()
                    }
                }
            }

            if (carouselActive) {
                CarouselPager(lists, pageIndex, settings, besideCornerButton = showCornerRefresh, widgetWidth = widgetWidth())
            }
            if (showCornerRefresh) {
                CornerRefreshButton(settings)
            }
        }
    }

    @Composable
    private fun ListHeader(entityId: String, name: String, iconType: String?, iconValue: String?, supportedFeatures: Int?, isFirstHeader: Boolean, tightFirstHeader: Boolean, settings: WidgetSettings, anyListHasIcon: Boolean, appWidgetId: String, showMic: Boolean) {
        val topPad = when {
            isFirstHeader && tightFirstHeader -> if (settings.compactMode) 2.dp else 4.dp
            settings.compactMode && isFirstHeader -> 10.dp
            settings.compactMode -> 6.dp
            isFirstHeader -> 16.dp
            else -> 10.dp
        }
        val bottomPad = if (settings.compactMode) 6.dp else 8.dp
        val iconSize = (settings.fontSize.titleSp * 1.4f).dp
        val context = LocalContext.current
        val fallbackIcon = if (settings.showListIcons && (iconType == null || iconValue == null)) {
            ListIconManager.resolveIcon(context, TokenManager.scopedKey(settings.accountId, entityId))
        } else {
            null
        }
        val effectiveIconType = fallbackIcon?.type?.name?.lowercase() ?: iconType
        val effectiveIconValue = fallbackIcon?.value ?: iconValue

        val hzPad = if (settings.compactMode) 6.dp else 12.dp

        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(start = hzPad, end = hzPad - 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(
                        actionRunCallback<AddItemAction>(
                            actionParametersOf(
                                AddItemAction.PARAM_ENTITY_ID to entityId,
                                AddItemAction.PARAM_LIST_NAME to name,
                                AddItemAction.PARAM_SUPPORTED_FEATURES to (supportedFeatures ?: 0).toString(),
                                AddItemAction.PARAM_AUTO_FOCUS to settings.autoFocusOnOpen.toString(),
                                AddItemAction.PARAM_WIDGET_ID to appWidgetId
                            )
                        )
                    )
                    .padding(top = topPad, bottom = bottomPad),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Icon: emoji as text, image as bitmap, mdi as emoji fallback, or placeholder for alignment
                if (settings.showListIcons) {
                    if (effectiveIconType == "emoji" && effectiveIconValue != null) {
                        Text(
                            text = effectiveIconValue,
                            style = TextStyle(fontSize = settings.fontSize.titleSp.sp),
                            maxLines = 1
                        )
                        Spacer(GlanceModifier.width(6.dp))
                    } else if (effectiveIconType == "mdi" && effectiveIconValue != null) {
                        Text(
                            text = ListIconManager.mapMdiToEmoji(effectiveIconValue) ?: "📋",
                            style = TextStyle(fontSize = settings.fontSize.titleSp.sp),
                            maxLines = 1
                        )
                        Spacer(GlanceModifier.width(6.dp))
                    } else if (effectiveIconType == "image" && effectiveIconValue != null) {
                        val bitmap = BitmapFactory.decodeFile(effectiveIconValue)
                        if (bitmap != null) {
                            Image(
                                provider = ImageProvider(bitmap),
                                contentDescription = null,
                                modifier = GlanceModifier
                                    .size(iconSize)
                                    .cornerRadius(iconSize / 2)
                            )
                            Spacer(GlanceModifier.width(6.dp))
                        } else {
                            val defaultIcon = ListIconManager.resolveIcon(context, TokenManager.scopedKey(settings.accountId, entityId))
                            if (defaultIcon?.type == ListIconManager.IconType.EMOJI) {
                                Text(
                                    text = defaultIcon.value,
                                    style = TextStyle(fontSize = settings.fontSize.titleSp.sp),
                                    maxLines = 1
                                )
                                Spacer(GlanceModifier.width(6.dp))
                            } else if (anyListHasIcon) {
                                Spacer(GlanceModifier.width(iconSize + 6.dp))
                            }
                        }
                    } else if (anyListHasIcon) {
                        // Placeholder spacer to align with lists that have icons
                        Spacer(GlanceModifier.width(iconSize + 6.dp))
                    }
                }
                Text(
                    text = name,
                    style = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = settings.fontSize.titleSp.sp,
                        color = GlanceTheme.colors.onSurface
                    ),
                    maxLines = 1
                )
            }
            QuickAddButtons(entityId, name, supportedFeatures, appWidgetId, showMic)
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
     * The widget's portrait width, its narrowest. Read from AppWidgetManager on every composition rather than
     * from LocalAppWidgetOptions, which in SizeMode.Single keeps the options Glance started with; a resize
     * triggers that composition through TodoWidgetKeys.MIN_WIDTH_KEY.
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
        actionRunCallback<QuickAddAction>(
            actionParametersOf(
                QuickAddAction.PARAM_ENTITY_ID to entityId,
                QuickAddAction.PARAM_LIST_NAME to name,
                QuickAddAction.PARAM_SUPPORTED_FEATURES to (supportedFeatures ?: 0).toString(),
                QuickAddAction.PARAM_WIDGET_ID to appWidgetId,
                QuickAddAction.PARAM_START_VOICE to startVoice.toString()
            )
        )

    @Composable
    private fun AddRow(list: WidgetListData, settings: WidgetSettings, appWidgetId: String, showMic: Boolean) {
        val hzPad = if (settings.compactMode) 6.dp else 12.dp
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(start = if (hzPad > 8.dp) (hzPad - 8.dp) else 2.dp, end = hzPad - 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(quickAddAction(list.entityId, list.name, list.supportedFeatures, appWidgetId, startVoice = false)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = GlanceModifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_add),
                        contentDescription = null,
                        modifier = GlanceModifier.size(20.dp),
                        colorFilter = ColorFilter.tint(GlanceTheme.colors.primary)
                    )
                }
                Text(
                    text = LocalContext.current.getString(R.string.cd_add_item),
                    style = TextStyle(
                        fontSize = settings.fontSize.itemSp.sp,
                        color = GlanceTheme.colors.primary
                    ),
                    maxLines = 1
                )
            }
            if (showMic) {
                WidgetIconButton(
                    R.drawable.ic_widget_mic,
                    R.string.cd_voice_input,
                    quickAddAction(list.entityId, list.name, list.supportedFeatures, appWidgetId, startVoice = true)
                )
            }
        }
    }

    @Composable
    private fun TodoItemRow(item: TodoItem, entityId: String, listName: String, supportedFeatures: Int?, settings: WidgetSettings, isPending: Boolean, appWidgetId: String) {
        val vertPad = settings.itemHeight.rowVerticalPaddingDp.dp
        val hzPad = if (settings.compactMode) 6.dp else 12.dp
        val overdueModifier = if (item.isOverdue) {
            GlanceModifier.background(color = Color(0x18D32F2F))
        } else GlanceModifier

        val toggleAction = actionRunCallback<ToggleItemAction>(
            actionParametersOf(
                ToggleItemAction.PARAM_ENTITY_ID to entityId,
                ToggleItemAction.PARAM_ITEM_UID to item.uid,
                ToggleItemAction.PARAM_COMPLETED to item.isCompleted.toString()
            )
        )

        val viewAction = actionRunCallback<ViewItemAction>(
            actionParametersOf(
                ViewItemAction.PARAM_ENTITY_ID to entityId,
                ViewItemAction.PARAM_LIST_NAME to listName,
                ViewItemAction.PARAM_SUPPORTED_FEATURES to (supportedFeatures ?: 0).toString(),
                ViewItemAction.PARAM_ITEM_UID to item.uid,
                ViewItemAction.PARAM_ITEM_JSON to Gson().toJson(item),
                ViewItemAction.PARAM_WIDGET_ID to appWidgetId
            )
        )

        val startPad = if (hzPad > 8.dp) (hzPad - 8.dp) else 2.dp
        val rowModifier = GlanceModifier
            .fillMaxWidth()
            .then(overdueModifier)
            .padding(start = startPad, top = vertPad, end = hzPad, bottom = vertPad)
            .let { if (!settings.checkboxOnly && !isPending) it.clickable(toggleAction) else it }

        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = GlanceModifier
                    .size(40.dp)
                    .let { if (settings.checkboxOnly && !isPending) it.clickable(toggleAction) else it },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    provider = ImageProvider(
                        when {
                            isPending -> R.drawable.ic_widget_refresh
                            item.isCompleted -> R.drawable.ic_widget_checked
                            else -> R.drawable.ic_widget_unchecked
                        }
                    ),
                    contentDescription = null,
                    modifier = GlanceModifier.size(if (isPending) 18.dp else 20.dp),
                    colorFilter = ColorFilter.tint(
                        when {
                            isPending -> GlanceTheme.colors.onSurfaceVariant
                            item.isCompleted -> GlanceTheme.colors.outline
                            else -> GlanceTheme.colors.primary
                        }
                    )
                )
            }
            Column(modifier = GlanceModifier.defaultWeight()
                .let { if (settings.checkboxOnly && !isPending) it.clickable(viewAction) else it }
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.summary,
                        style = TextStyle(
                            fontSize = settings.fontSize.itemSp.sp,
                            color = if (item.isCompleted) GlanceTheme.colors.outline
                            else GlanceTheme.colors.onSurface,
                            textDecoration = if (item.isCompleted) TextDecoration.LineThrough
                            else TextDecoration.None
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight()
                    )
                    if (item.due != null && !item.isCompleted) {
                        val dueText = buildWidgetDueText(LocalContext.current, item)
                        Spacer(GlanceModifier.width(6.dp))
                        Text(
                            text = dueText,
                            style = TextStyle(
                                fontSize = (settings.fontSize.itemSp - 2).sp,
                                color = if (item.isOverdue) GlanceTheme.colors.error
                                else GlanceTheme.colors.onSurfaceVariant
                            ),
                            maxLines = 1
                        )
                    }
                }
                if (!item.description.isNullOrBlank() && !item.isCompleted) {
                    Text(
                        text = item.description!!.lines().first(),
                        style = TextStyle(
                            fontSize = (settings.fontSize.itemSp - 2).sp,
                            color = GlanceTheme.colors.onSurfaceVariant
                        ),
                        maxLines = 1
                    )
                }
            }
        }
    }

    private fun buildWidgetDueText(context: Context, item: TodoItem): String {
        val now = java.time.LocalDate.now()
        val icon = if (item.isOverdue) "⚠ " else "📅 "

        val dt = item.dueDateTime
        if (dt != null) {
            val dueDate = dt.toLocalDate()
            val daysDiff = java.time.temporal.ChronoUnit.DAYS.between(now, dueDate)
            val timeStr = dt.format(java.time.format.DateTimeFormatter.ofPattern(
                if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
            ))
            val relative = when {
                daysDiff < -1L -> context.getString(R.string.due_days_ago, -daysDiff)
                daysDiff == -1L -> context.getString(R.string.due_yesterday)
                daysDiff == 0L -> context.getString(R.string.due_today_time, timeStr)
                daysDiff == 1L -> context.getString(R.string.due_tomorrow_time, timeStr)
                daysDiff <= 7L -> context.getString(R.string.due_in_days, daysDiff)
                else -> dt.format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
            }
            return icon + relative
        }

        val d = item.dueDate
        if (d != null) {
            val daysDiff = java.time.temporal.ChronoUnit.DAYS.between(now, d)
            val relative = when {
                daysDiff < -1L -> context.getString(R.string.due_days_ago, -daysDiff)
                daysDiff == -1L -> context.getString(R.string.due_yesterday)
                daysDiff == 0L -> context.getString(R.string.due_today)
                daysDiff == 1L -> context.getString(R.string.due_tomorrow)
                daysDiff <= 7L -> context.getString(R.string.due_in_days, daysDiff)
                else -> d.format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
            }
            return icon + relative
        }

        return ""
    }

    @Composable
    private fun EmptyHintRow(settings: WidgetSettings) {
        Text(
            text = LocalContext.current.getString(R.string.widget_all_done),
            style = TextStyle(
                fontSize = (settings.fontSize.itemSp - 2).sp,
                color = GlanceTheme.colors.outline
            ),
            modifier = GlanceModifier.padding(start = 36.dp, top = 0.dp, bottom = 0.dp)
        )
    }
}

sealed class WidgetRow {
    abstract val stableId: Long

    data class Header(val entityId: String, val name: String, val iconType: String?, val iconValue: String?, val supportedFeatures: Int?, val isFirstHeader: Boolean) : WidgetRow() {
        override val stableId: Long get() = entityId.hashCode().toLong()
    }

    data class Item(val entityId: String, val item: TodoItem, val listName: String = "", val supportedFeatures: Int? = null) : WidgetRow() {
        override val stableId: Long get() = item.uid.hashCode().toLong()
    }

    data class EmptyHint(val entityId: String) : WidgetRow() {
        override val stableId: Long get() = (entityId + "_empty").hashCode().toLong()
    }

    data class AddRow(val entityId: String) : WidgetRow() {
        override val stableId: Long get() = (entityId + "_add").hashCode().toLong()
    }

    /** Empty row at the end of the list, so the corner refresh button never covers the last item. */
    data object BottomSpace : WidgetRow() {
        override val stableId: Long get() = "bottom_space".hashCode().toLong()
    }
}

private val drawLock = Mutex()
private const val DRAW_TIMEOUT_MS = 5_000L

private val CORNER_BUTTON_SIZE = 36.dp
// Button size plus its inset, so the last row ends just above the button.
private val CORNER_BUTTON_SPACE = 48.dp
// Most lists the carousel pager shows as dots; beyond this it shows a counter. Glance rows hold at most 10 children.
private const val MAX_PAGER_DOTS = 5
private val PAGER_ARROW_WIDTH = 32.dp
private val PAGER_MIN_ARROW_WIDTH = 24.dp
private val PAGER_DOT_WIDTH = 18.dp
private val PAGER_COUNTER_MIN_WIDTH = 40.dp
private val PAGER_COUNTER_DIGIT_WIDTH = 8.dp
// Glance boxes hold at most 10 children, so carousels beyond 10 lists start sharing page slots.
private const val MAX_PAGE_SLOTS = 10

object TodoWidgetKeys {
    val ALL_LISTS_KEY = stringPreferencesKey("widget_all_lists")
    private val PENDING_TOGGLE_IDS_KEY = stringPreferencesKey("widget_pending_toggle_ids")
    private val PENDING_TOGGLE_OWNER_KEY = stringPreferencesKey("widget_pending_toggle_owner")
    private val processId = UUID.randomUUID().toString()

    /** Items whose tick is being sent. Locks left by a process that ended mid-send don't count. */
    fun pendingToggleIds(prefs: Preferences): Set<String> {
        if (prefs[PENDING_TOGGLE_OWNER_KEY] != processId) return emptySet()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            Gson().fromJson<List<String>>(prefs[PENDING_TOGGLE_IDS_KEY] ?: "[]", type).toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun setPendingToggleIds(prefs: MutablePreferences, ids: Set<String>) {
        prefs[PENDING_TOGGLE_OWNER_KEY] = processId
        prefs[PENDING_TOGGLE_IDS_KEY] = Gson().toJson(ids.toList())
    }

    val SETTINGS_JSON_KEY = stringPreferencesKey("widget_settings_json")
    val APP_WIDGET_ID_KEY = stringPreferencesKey("widget_app_widget_id")
    val SERVER_REMOVED_KEY = booleanPreferencesKey("widget_server_removed")
    /** Entity id of the list page a carousel widget is showing. */
    val CURRENT_LIST_KEY = stringPreferencesKey("widget_current_list")
    /**
     * Portrait width in dp the launcher last reported. Written on resize only so that the state changes and
     * Glance redraws; the layout reads the current width from AppWidgetManager, so a stale value is harmless.
     */
    val MIN_WIDTH_KEY = intPreferencesKey("widget_min_width")
}

fun pendingToggleKey(entityId: String, itemUid: String): String = "$entityId|$itemUid"
