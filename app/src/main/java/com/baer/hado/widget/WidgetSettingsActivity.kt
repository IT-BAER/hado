package com.baer.hado.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.baer.hado.R
import com.baer.hado.data.local.LocalTodoStore
import com.baer.hado.data.local.TokenManager
import com.baer.hado.data.model.SimpleState
import com.baer.hado.ui.theme.HadoTheme
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WidgetSettingsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Default result = CANCELED (user backs out without saving)
        setResult(Activity.RESULT_CANCELED)

        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            HadoTheme {
                WidgetSettingsScreen(
                    appWidgetId = appWidgetId,
                    onSave = { settings ->
                        lifecycleScope.launch {
                            WidgetSettingsManager.save(this@WidgetSettingsActivity, appWidgetId, settings)
                            TodoWidgetWorker.applySettingsImmediately(this@WidgetSettingsActivity, appWidgetId, settings)
                            TodoWidgetWorker.enqueuePeriodic(this@WidgetSettingsActivity, appWidgetId, reschedule = true)
                            TodoWidgetWorker.enqueueOneTime(this@WidgetSettingsActivity, appWidgetId)

                            val resultIntent = Intent().putExtra(
                                AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId
                            )
                            setResult(Activity.RESULT_OK, resultIntent)
                            finish()
                        }
                    },
                    onCancel = { finish() }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WidgetSettingsScreen(
    appWidgetId: Int,
    onSave: (WidgetSettings) -> Unit,
    onCancel: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current

    // Load existing settings
    val existingSettings = remember { WidgetSettingsManager.load(context, appWidgetId) }
    val tokenManager = remember { TokenManager(context) }
    val servers = remember {
        if (tokenManager.isDemoMode) emptyList() else tokenManager.accounts.map { it.id to it.displayName }
    }

    var selectedListIds by remember { mutableStateOf(existingSettings.selectedListIds) }
    var showCompleted by remember { mutableStateOf(existingSettings.showCompleted) }
    var refreshMinutes by remember { mutableIntStateOf(existingSettings.refreshIntervalMinutes) }
    var fontSize by remember { mutableStateOf(existingSettings.fontSize) }
    var itemHeight by remember { mutableStateOf(existingSettings.itemHeight) }
    var backgroundOpacity by remember { mutableFloatStateOf(existingSettings.backgroundOpacity) }
    var compactMode by remember { mutableStateOf(existingSettings.compactMode) }
    var checkboxOnly by remember { mutableStateOf(existingSettings.checkboxOnly) }
    var showTitle by remember { mutableStateOf(existingSettings.showTitle) }
    var showCornerRefresh by remember { mutableStateOf(existingSettings.showCornerRefresh) }
    var showListIcons by remember { mutableStateOf(existingSettings.showListIcons) }
    var autoFocusOnOpen by remember { mutableStateOf(existingSettings.autoFocusOnOpen) }
    var listOrder by remember { mutableStateOf(existingSettings.listOrder) }
    var customTitle by remember { mutableStateOf(existingSettings.customTitle) }
    var hideSingleListName by remember { mutableStateOf(existingSettings.hideSingleListName) }
    var showWidgetMic by remember { mutableStateOf(existingSettings.showWidgetMic) }
    var carouselMode by remember { mutableStateOf(existingSettings.carouselMode) }
    var accountId by remember {
        mutableStateOf(
            // New widgets and widgets whose server was removed start on the app's active server.
            if (tokenManager.isDemoMode) null
            else tokenManager.resolveWidgetAccountId(existingSettings.accountId)
                ?: tokenManager.activeAccountId.takeIf { tokenManager.accountIds.isNotEmpty() }
        )
    }

    fun currentSettings() = WidgetSettings(
        selectedListIds = selectedListIds,
        showCompleted = showCompleted,
        refreshIntervalMinutes = refreshMinutes,
        fontSize = fontSize,
        itemHeight = itemHeight,
        backgroundOpacity = backgroundOpacity,
        compactMode = compactMode,
        checkboxOnly = checkboxOnly,
        showTitle = showTitle,
        showCornerRefresh = showCornerRefresh,
        showListIcons = showListIcons,
        autoFocusOnOpen = autoFocusOnOpen,
        listOrder = listOrder,
        customTitle = customTitle,
        accountId = accountId,
        hideSingleListName = hideSingleListName,
        showWidgetMic = showWidgetMic,
        carouselMode = carouselMode
    )

    // Back gesture/button saves settings instead of discarding
    BackHandler { onSave(currentSettings()) }

    // Available lists — fetched from HA (entityId, friendlyName, haIcon)
    var availableLists by remember { mutableStateOf<List<Triple<String, String, String?>>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    // Ordered lists for display (entity IDs in user-defined order)
    var orderedAvailableLists by remember { mutableStateOf<List<Triple<String, String, String?>>>(emptyList()) }

    // Runs in the effect so a server change cancels the previous server's fetch.
    LaunchedEffect(accountId) {
        isLoading = true
        val fetched = fetchAvailableLists(context, accountId)
        availableLists = fetched
        // Apply saved order, or fall back to API order
        orderedAvailableLists = if (listOrder.isEmpty()) {
            fetched
        } else {
            val orderMap = listOrder.withIndex().associate { (i, id) -> id to i }
            fetched.sortedBy { orderMap[it.first] ?: Int.MAX_VALUE }
        }
        isLoading = false
    }

    // How many lists the widget will show: all of them unless a selection narrows it down.
    // Null while that is unknown, because the lists are still loading or the server is unreachable.
    val shownListCount = when {
        availableLists.isEmpty() -> selectedListIds.size.takeIf { it > 0 }
        selectedListIds.isEmpty() -> availableLists.size
        else -> availableLists.count { it.first in selectedListIds }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.title_widget_settings)) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cd_cancel))
                    }
                },
                actions = {
                    IconButton(onClick = { onSave(currentSettings()) }) {
                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.cd_save))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // --- Server ---
            if (servers.size > 1) {
                SettingsSection(title = stringResource(R.string.section_server)) {
                    servers.forEach { (id, name) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (id != accountId) {
                                        // List ids belong to one server, so the selection starts empty.
                                        selectedListIds = emptySet()
                                        listOrder = emptyList()
                                        accountId = id
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = id == accountId,
                                onClick = null
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(text = name, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            // --- Lists selection ---
            SettingsSection(title = stringResource(R.string.section_lists_to_show)) {
                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                } else if (availableLists.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_no_lists),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(8.dp)
                    )
                } else {
                    // "All lists" toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { selectedListIds = emptySet() }
                            .padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedListIds.isEmpty(),
                            onClick = { selectedListIds = emptySet() }
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.settings_all_lists),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (selectedListIds.isEmpty()) FontWeight.Medium else FontWeight.Normal
                        )
                    }

                    // Individual list checkboxes with drag-to-reorder
                    val haptic = LocalHapticFeedback.current
                    val itemHeightPx = with(LocalDensity.current) { 56.dp.toPx() }
                    var draggedIndex by remember { mutableIntStateOf(-1) }
                    var dragTargetIndex by remember { mutableIntStateOf(-1) }
                    var dragOffsetY by remember { mutableFloatStateOf(0f) }

                    orderedAvailableLists.forEachIndexed { index, (entityId, name, _) ->
                        val isDragging = draggedIndex == index
                        // Compute visual shift for non-dragged items to show where dragged item will land
                        val visualShift = when {
                            draggedIndex < 0 -> 0f
                            isDragging -> dragOffsetY
                            draggedIndex < dragTargetIndex -> {
                                if (index in (draggedIndex + 1)..dragTargetIndex) -itemHeightPx else 0f
                            }
                            draggedIndex > dragTargetIndex -> {
                                if (index in dragTargetIndex until draggedIndex) itemHeightPx else 0f
                            }
                            else -> 0f
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationY = visualShift
                                    if (isDragging) {
                                        shadowElevation = 8f
                                        scaleX = 1.02f
                                        scaleY = 1.02f
                                    }
                                }
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (draggedIndex < 0) {
                                        selectedListIds = if (selectedListIds.contains(entityId)) {
                                            selectedListIds - entityId
                                        } else {
                                            selectedListIds + entityId
                                        }
                                    }
                                }
                                .padding(start = 0.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Drag handle
                            Icon(
                                Icons.Default.DragIndicator,
                                contentDescription = stringResource(R.string.cd_drag_reorder),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(48.dp)
                                    .padding(12.dp)
                                    .pointerInput(entityId) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                draggedIndex = index
                                                dragTargetIndex = index
                                                dragOffsetY = 0f
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                if (draggedIndex == index) {
                                                    dragOffsetY += dragAmount.y
                                                    val rawTarget = (index + dragOffsetY / itemHeightPx + 0.5f).toInt()
                                                    dragTargetIndex = rawTarget.coerceIn(0, orderedAvailableLists.lastIndex)
                                                }
                                            },
                                            onDragEnd = {
                                                val from = draggedIndex
                                                val to = dragTargetIndex
                                                if (from >= 0 && to != from) {
                                                    val mutable = orderedAvailableLists.toMutableList()
                                                    val item = mutable.removeAt(from)
                                                    mutable.add(to, item)
                                                    orderedAvailableLists = mutable
                                                    listOrder = mutable.map { it.first }
                                                }
                                                draggedIndex = -1
                                                dragTargetIndex = -1
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                draggedIndex = -1
                                                dragTargetIndex = -1
                                                dragOffsetY = 0f
                                            }
                                        )
                                    }
                            )
                            Checkbox(
                                checked = selectedListIds.isEmpty() || selectedListIds.contains(entityId),
                                onCheckedChange = { checked ->
                                    selectedListIds = if (checked) {
                                        selectedListIds + entityId
                                    } else {
                                        (selectedListIds.ifEmpty { availableLists.map { it.first }.toSet() }) - entityId
                                    }
                                },
                                enabled = selectedListIds.isNotEmpty()
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(text = name, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            // --- List icons ---
            if (availableLists.isNotEmpty()) {
                ListIconsSection(
                    availableLists = availableLists,
                    selectedListIds = selectedListIds,
                    accountId = accountId
                )
            }

            // --- Show completed ---
            SettingsSection(title = stringResource(R.string.section_completed_items)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showCompleted = !showCompleted }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.settings_show_completed),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = showCompleted,
                        onCheckedChange = { showCompleted = it }
                    )
                }
            }

            // --- Checkbox only toggle ---
            SettingsSection(title = stringResource(R.string.section_interaction)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { checkboxOnly = !checkboxOnly }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_checkbox_only),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(R.string.settings_checkbox_only_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = checkboxOnly,
                        onCheckedChange = { checkboxOnly = it }
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { autoFocusOnOpen = !autoFocusOnOpen }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_auto_focus_on_open),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(R.string.settings_auto_focus_on_open_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoFocusOnOpen,
                        onCheckedChange = { autoFocusOnOpen = it }
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showWidgetMic = !showWidgetMic }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_widget_mic),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(R.string.settings_widget_mic_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = showWidgetMic,
                        onCheckedChange = { showWidgetMic = it }
                    )
                }
            }

            // --- Show title ---
            SettingsSection(title = stringResource(R.string.section_appearance)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showTitle = !showTitle }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_show_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(R.string.settings_show_title_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = showTitle,
                        onCheckedChange = { showTitle = it }
                    )
                }

                OutlinedTextField(
                    value = customTitle,
                    onValueChange = { customTitle = it },
                    label = { Text(stringResource(R.string.settings_widget_title)) },
                    placeholder = { Text(stringResource(R.string.app_name)) },
                    singleLine = true,
                    enabled = showTitle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )

                HorizontalDivider()

                // The title bar carries its own refresh button, so the corner one only applies without it.
                val cornerRefreshEnabled = !showTitle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = cornerRefreshEnabled) { showCornerRefresh = !showCornerRefresh }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_corner_refresh),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (cornerRefreshEnabled) Color.Unspecified
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        )
                        Text(
                            text = stringResource(
                                if (cornerRefreshEnabled) R.string.settings_corner_refresh_desc
                                else R.string.settings_corner_refresh_disabled
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = showCornerRefresh,
                        onCheckedChange = { showCornerRefresh = it },
                        enabled = cornerRefreshEnabled
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showListIcons = !showListIcons }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.section_list_icons),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = showListIcons,
                        onCheckedChange = { showListIcons = it }
                    )
                }

                HorizontalDivider()

                // Only takes effect when exactly one list is shown.
                val hideNameEnabled = shownListCount == null || shownListCount == 1
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = hideNameEnabled) { hideSingleListName = !hideSingleListName }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_hide_single_list_name),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (hideNameEnabled) Color.Unspecified
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        )
                        Text(
                            text = stringResource(
                                if (hideNameEnabled) R.string.settings_hide_single_list_name_desc
                                else R.string.settings_hide_single_list_name_disabled
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = hideSingleListName,
                        onCheckedChange = { hideSingleListName = it },
                        enabled = hideNameEnabled
                    )
                }
            }

            // --- Font size ---
            SettingsSection(title = stringResource(R.string.section_font_size)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    WidgetSettings.FontSize.entries.forEachIndexed { index, size ->
                        SegmentedButton(
                            selected = fontSize == size,
                            onClick = { fontSize = size },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = WidgetSettings.FontSize.entries.size
                            )
                        ) {
                            Text(stringResource(size.labelResId))
                        }
                    }
                }
            }

            // --- Item height ---
            SettingsSection(title = stringResource(R.string.section_item_height)) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    WidgetSettings.ItemHeight.entries.forEachIndexed { index, height ->
                        SegmentedButton(
                            selected = itemHeight == height,
                            onClick = { itemHeight = height },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = WidgetSettings.ItemHeight.entries.size
                            )
                        ) {
                            Text(stringResource(height.labelResId))
                        }
                    }
                }
            }

            // --- Background opacity ---
            SettingsSection(title = stringResource(R.string.section_bg_opacity)) {
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Slider(
                        value = backgroundOpacity,
                        onValueChange = { backgroundOpacity = it },
                        valueRange = 0.0f..1.0f,
                        steps = 9
                    )
                    Text(
                        text = "${(backgroundOpacity * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // --- Compact mode ---
            SettingsSection(title = stringResource(R.string.section_layout)) {
                // Paging needs at least two lists to page between.
                val carouselEnabled = shownListCount == null || shownListCount > 1
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = carouselEnabled) { carouselMode = !carouselMode }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_carousel),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (carouselEnabled) Color.Unspecified
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        )
                        Text(
                            text = stringResource(
                                if (carouselEnabled) R.string.settings_carousel_desc
                                else R.string.settings_carousel_disabled
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = carouselMode,
                        onCheckedChange = { carouselMode = it },
                        enabled = carouselEnabled
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { compactMode = !compactMode }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_compact_mode),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(R.string.settings_compact_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = compactMode,
                        onCheckedChange = { compactMode = it }
                    )
                }
            }

            // --- Refresh interval (global) ---
            SettingsSection(title = stringResource(R.string.section_refresh_interval)) {
                Column(modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(
                        text = pluralStringResource(R.plurals.refresh_minutes_value, refreshMinutes, refreshMinutes),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Slider(
                        value = refreshMinutes.toFloat(),
                        onValueChange = { refreshMinutes = it.toInt() },
                        valueRange = 1f..60f,
                        steps = 58
                    )
                    if (refreshMinutes < 5) {
                        Text(
                            text = stringResource(R.string.refresh_frequent_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.refresh_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }

            SettingsSection(title = "\uD83D\uDC9C ${stringResource(R.string.section_support)}") {
                Text(
                    text = stringResource(R.string.support_optional_donation),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)
                )

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://www.buymeacoffee.com/itbaer")
                                )
                            )
                        }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.label_buy_me_a_coffee),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.settings_open_link),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://www.paypal.com/donate/?hosted_button_id=5XXRC7THMTRRS")
                                )
                            )
                        }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.label_donate_paypal),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = stringResource(R.string.settings_open_link),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun ListIconsSection(
    availableLists: List<Triple<String, String, String?>>,
    selectedListIds: Set<String>,
    accountId: String?
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var syncAvailability by remember {
        mutableStateOf(ListIconHaSyncManager.SyncAvailability.UNAVAILABLE)
    }
    var iconDialogEntityId by remember { mutableStateOf<String?>(null) }
    var iconDialogListName by remember { mutableStateOf("") }
    var iconDialogHaIcon by remember { mutableStateOf<String?>(null) }
    var iconDialogResolvedIcon by remember { mutableStateOf<ListIconManager.ResolvedIcon?>(null) }
    // Force recomposition after icon changes
    var iconVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(context, accountId) {
        syncAvailability = withContext(Dispatchers.IO) {
            ListIconHaSyncManager.getSyncAvailability(context, accountId)
        }
    }
    fun iconKey(entityId: String) = TokenManager.scopedKey(accountId, entityId)

    // Image picker launcher
    var pendingImageEntityId by remember { mutableStateOf<String?>(null) }
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val entityId = pendingImageEntityId
        if (uri != null && entityId != null) {
            val saved = ListIconManager.setImage(context, iconKey(entityId), uri)
            if (saved) {
                iconVersion++
                scope.launch(Dispatchers.IO) {
                    ListIconHaSyncManager.restoreOriginalIconIfNeeded(context, accountId, entityId)
                }
            }
            iconDialogEntityId = null
        }
        pendingImageEntityId = null
    }

    // Show only selected lists (or all if none selected)
    val listsToShow = if (selectedListIds.isEmpty()) {
        availableLists
    } else {
        availableLists.filter { it.first in selectedListIds }
    }

    SettingsSection(title = stringResource(R.string.section_list_icons)) {
        if (syncAvailability == ListIconHaSyncManager.SyncAvailability.REQUIRES_ADMIN) {
            Text(
                text = stringResource(R.string.list_icon_sync_requires_admin),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }

        listsToShow.forEach { (entityId, name, haIcon) ->
            val resolved = remember(entityId, iconVersion, accountId) {
                ListIconManager.resolveIcon(context, iconKey(entityId), haIcon)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        iconDialogEntityId = entityId
                        iconDialogListName = name
                        iconDialogHaIcon = haIcon
                        iconDialogResolvedIcon = resolved
                    }
                    .padding(horizontal = 8.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Current icon preview
                resolved?.let {
                    ListIconPreview(
                        resolvedIcon = it,
                        size = 32.dp,
                        emojiColor = MaterialTheme.colorScheme.onSurface,
                        backgroundColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                } ?: NoIconPlaceholder()
                Spacer(Modifier.width(12.dp))
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(R.string.label_tap_to_change),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    // Icon picker dialog
    if (iconDialogEntityId != null) {
        ListIconPickerDialog(
            listName = iconDialogListName,
            haIcon = iconDialogHaIcon,
            currentIcon = iconDialogResolvedIcon,
            onMdiPicked = { mdiIcon ->
                val entityId = iconDialogEntityId!!
                val currentHaIcon = iconDialogHaIcon
                ListIconManager.setMdi(context, iconKey(entityId), mdiIcon)
                iconVersion++
                scope.launch(Dispatchers.IO) {
                    ListIconHaSyncManager.syncMdiOverride(
                        context = context,
                        accountId = accountId,
                        entityId = entityId,
                        mdiIcon = mdiIcon,
                        currentHaIcon = currentHaIcon
                    )
                }
                iconDialogEntityId = null
            },
            onEmojiPicked = { emoji ->
                val entityId = iconDialogEntityId!!
                val currentHaIcon = iconDialogHaIcon
                ListIconManager.setEmoji(context, iconKey(entityId), emoji)
                iconVersion++
                scope.launch(Dispatchers.IO) {
                    ListIconHaSyncManager.syncEmojiOverride(
                        context = context,
                        accountId = accountId,
                        entityId = entityId,
                        emoji = emoji,
                        currentHaIcon = currentHaIcon
                    )
                }
                iconDialogEntityId = null
                iconDialogResolvedIcon = null
            },
            onImagePick = {
                pendingImageEntityId = iconDialogEntityId
                imagePickerLauncher.launch("image/*")
            },
            onClear = {
                val entityId = iconDialogEntityId!!
                ListIconManager.clearIcon(context, iconKey(entityId))
                iconVersion++
                scope.launch(Dispatchers.IO) {
                    ListIconHaSyncManager.restoreOriginalIconIfNeeded(context, accountId, entityId)
                }
                iconDialogEntityId = null
                iconDialogResolvedIcon = null
            },
            onDismiss = {
                iconDialogEntityId = null
                iconDialogResolvedIcon = null
            }
        )
    }
}

@Composable
private fun NoIconPlaceholder() {
    Surface(
        modifier = Modifier.size(32.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = "—",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 16.sp
            )
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            tonalElevation = 1.dp
        ) {
            Column(
                modifier = Modifier.padding(8.dp),
                content = content
            )
        }
    }
}

private suspend fun fetchAvailableLists(
    context: android.content.Context,
    accountId: String?
): List<Triple<String, String, String?>> {
    return withContext(Dispatchers.IO) {
        try {
            val tokenManager = TokenManager(context)
            if (tokenManager.isDemoMode) {
                val localStore = LocalTodoStore(context)
                return@withContext localStore.getLists().map { list ->
                    Triple(
                        list.entityId,
                        list.attributes.friendlyName ?: list.entityId,
                        null as String?
                    )
                }
            }

            val httpClient = WidgetHttpClient(context, accountId ?: return@withContext emptyList())
            if (!httpClient.isLoggedIn) return@withContext emptyList()

            val response = httpClient.get("api/states") ?: return@withContext emptyList()
            val json = response.use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                resp.body?.string() ?: return@withContext emptyList()
            }

            val type = object : TypeToken<List<SimpleState>>() {}.type
            val states: List<SimpleState> = Gson().fromJson(json, type)

            states
                .filter { it.entity_id.startsWith("todo.") }
                .map { state ->
                    val name = state.attributes?.get("friendly_name") as? String
                        ?: state.entity_id
                    val icon = state.attributes?.get("icon") as? String
                    Triple(state.entity_id, name, icon)
                }
                .sortedBy { it.second }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
