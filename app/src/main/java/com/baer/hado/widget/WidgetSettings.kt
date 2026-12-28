package com.baer.hado.widget

import android.content.Context
import androidx.annotation.StringRes
import com.baer.hado.R
import com.baer.hado.data.local.TokenManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Per-widget-instance settings stored in SharedPreferences.
 * Each widget instance gets its own settings keyed by appWidgetId.
 */
data class WidgetSettings(
    val selectedListIds: Set<String> = emptySet(), // empty = show all
    val showCompleted: Boolean = true,
    val refreshIntervalMinutes: Int = 30,
    val fontSize: FontSize = FontSize.MEDIUM,
    val itemHeight: ItemHeight = ItemHeight.MEDIUM,
    val backgroundOpacity: Float = 1.0f,
    val compactMode: Boolean = false,
    val checkboxOnly: Boolean = false,  // true = only checkbox toggles, false = entire row toggles
    val showTitle: Boolean = true,  // show HAdo icon + title bar
    val showCornerRefresh: Boolean = false, // floating refresh button, only used while the title bar is hidden
    val showListIcons: Boolean = true,
    val autoFocusOnOpen: Boolean = false,
    val listOrder: List<String> = emptyList(), // entity IDs in display order
    val customTitle: String = "", // blank = app name
    val accountId: String? = null, // HA server; null = primary server (widgets from before multi-server)
    val hideSingleListName: Boolean = false, // only applies when exactly one list is shown
    val showWidgetMic: Boolean = false,
    val carouselMode: Boolean = false // one list at a time with a page switcher; only applies when more than one list is shown
) {
    enum class FontSize(@StringRes val labelResId: Int, val titleSp: Float, val itemSp: Float, val headerSp: Float) {
        SMALL(R.string.font_small, 15f, 14f, 12f),
        MEDIUM(R.string.font_medium, 18f, 16f, 13f),
        LARGE(R.string.font_large, 20f, 18f, 15f)
    }

    enum class ItemHeight(@StringRes val labelResId: Int, val rowVerticalPaddingDp: Int) {
        SMALL(R.string.font_small, 2),
        MEDIUM(R.string.font_medium, 4),
        LARGE(R.string.font_large, 8)
    }

}

object WidgetSettingsManager {

    private const val PREFS_NAME = "hado_widget_settings"
    private const val KEY_SELECTED_LISTS = "selected_lists_"
    private const val KEY_SHOW_COMPLETED = "show_completed_"
    private const val KEY_REFRESH_INTERVAL_LEGACY = "refresh_interval_"
    private const val KEY_REFRESH_MINUTES = "refresh_minutes_"
    private const val KEY_FONT_SIZE = "font_size_"
    private const val KEY_ITEM_HEIGHT = "item_height_"
    private const val KEY_BG_OPACITY = "bg_opacity_"
    private const val KEY_COMPACT_MODE = "compact_mode_"
    private const val KEY_CHECKBOX_ONLY = "checkbox_only_"
    private const val KEY_SHOW_TITLE = "show_title_"
    private const val KEY_SHOW_CORNER_REFRESH = "show_corner_refresh_"
    private const val KEY_SHOW_LIST_ICONS = "show_list_icons_"
    private const val KEY_AUTO_FOCUS_ON_OPEN = "auto_focus_on_open_"
    private const val KEY_LIST_ORDER = "list_order_json_"
    private const val KEY_CUSTOM_TITLE = "custom_title_"
    private const val KEY_ACCOUNT_ID = "account_id_"
    private const val KEY_HIDE_SINGLE_LIST_NAME = "hide_single_list_name_"
    private const val KEY_SHOW_WIDGET_MIC = "show_widget_mic_"
    private const val KEY_CAROUSEL_MODE = "carousel_mode_"
    private const val LEGACY_GLOBAL_REFRESH_INTERVAL = "refresh_interval"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun mapLegacyInterval(name: String?): Int = when (name) {
        "MIN_15" -> 15
        "MIN_30" -> 30
        "HOUR_1", "HOUR_2", "HOUR_4" -> 60
        else -> 30
    }

    fun load(context: Context, appWidgetId: Int): WidgetSettings {
        val p = prefs(context)
        return WidgetSettings(
            selectedListIds = p.getStringSet("$KEY_SELECTED_LISTS$appWidgetId", emptySet()) ?: emptySet(),
            showCompleted = p.getBoolean("$KEY_SHOW_COMPLETED$appWidgetId", true),
            refreshIntervalMinutes = run {
                val minutesKey = "$KEY_REFRESH_MINUTES$appWidgetId"
                if (p.contains(minutesKey)) {
                    p.getInt(minutesKey, 30).coerceIn(1, 60)
                } else {
                    val legacyName = p.getString("$KEY_REFRESH_INTERVAL_LEGACY$appWidgetId", null)
                        ?: p.getString(LEGACY_GLOBAL_REFRESH_INTERVAL, null)
                    val minutes = mapLegacyInterval(legacyName)
                    p.edit()
                        .putInt(minutesKey, minutes)
                        .remove("$KEY_REFRESH_INTERVAL_LEGACY$appWidgetId")
                        .apply()
                    minutes
                }
            },
            fontSize = try {
                WidgetSettings.FontSize.valueOf(
                    p.getString("$KEY_FONT_SIZE$appWidgetId", "MEDIUM") ?: "MEDIUM"
                )
            } catch (_: Exception) {
                WidgetSettings.FontSize.MEDIUM
            },
            itemHeight = try {
                WidgetSettings.ItemHeight.valueOf(
                    p.getString("$KEY_ITEM_HEIGHT$appWidgetId", "MEDIUM") ?: "MEDIUM"
                )
            } catch (_: Exception) {
                WidgetSettings.ItemHeight.MEDIUM
            },
            backgroundOpacity = p.getFloat("$KEY_BG_OPACITY$appWidgetId", 1.0f),
            compactMode = p.getBoolean("$KEY_COMPACT_MODE$appWidgetId", false),
            checkboxOnly = p.getBoolean("$KEY_CHECKBOX_ONLY$appWidgetId", false),
            showTitle = p.getBoolean("$KEY_SHOW_TITLE$appWidgetId", true),
            showCornerRefresh = p.getBoolean("$KEY_SHOW_CORNER_REFRESH$appWidgetId", false),
            showListIcons = p.getBoolean("$KEY_SHOW_LIST_ICONS$appWidgetId", true),
            autoFocusOnOpen = p.getBoolean("$KEY_AUTO_FOCUS_ON_OPEN$appWidgetId", false),
            listOrder = try {
                val json = p.getString("$KEY_LIST_ORDER$appWidgetId", null)
                if (json.isNullOrEmpty()) emptyList()
                else Gson().fromJson(json, object : TypeToken<List<String>>() {}.type)
            } catch (_: Exception) { emptyList() },
            customTitle = p.getString("$KEY_CUSTOM_TITLE$appWidgetId", "") ?: "",
            accountId = p.getString("$KEY_ACCOUNT_ID$appWidgetId", null),
            hideSingleListName = p.getBoolean("$KEY_HIDE_SINGLE_LIST_NAME$appWidgetId", false),
            showWidgetMic = p.getBoolean("$KEY_SHOW_WIDGET_MIC$appWidgetId", false),
            carouselMode = p.getBoolean("$KEY_CAROUSEL_MODE$appWidgetId", false)
        )
    }

    fun save(context: Context, appWidgetId: Int, settings: WidgetSettings) {
        prefs(context).edit().apply {
            putStringSet("$KEY_SELECTED_LISTS$appWidgetId", settings.selectedListIds)
            putBoolean("$KEY_SHOW_COMPLETED$appWidgetId", settings.showCompleted)
            putInt("$KEY_REFRESH_MINUTES$appWidgetId", settings.refreshIntervalMinutes.coerceIn(1, 60))
            putString("$KEY_FONT_SIZE$appWidgetId", settings.fontSize.name)
            putString("$KEY_ITEM_HEIGHT$appWidgetId", settings.itemHeight.name)
            putFloat("$KEY_BG_OPACITY$appWidgetId", settings.backgroundOpacity)
            putBoolean("$KEY_COMPACT_MODE$appWidgetId", settings.compactMode)
            putBoolean("$KEY_CHECKBOX_ONLY$appWidgetId", settings.checkboxOnly)
            putBoolean("$KEY_SHOW_TITLE$appWidgetId", settings.showTitle)
            putBoolean("$KEY_SHOW_CORNER_REFRESH$appWidgetId", settings.showCornerRefresh)
            putBoolean("$KEY_SHOW_LIST_ICONS$appWidgetId", settings.showListIcons)
            putBoolean("$KEY_AUTO_FOCUS_ON_OPEN$appWidgetId", settings.autoFocusOnOpen)
            putString("$KEY_LIST_ORDER$appWidgetId", Gson().toJson(settings.listOrder))
            putString("$KEY_CUSTOM_TITLE$appWidgetId", settings.customTitle.trim())
            putString("$KEY_ACCOUNT_ID$appWidgetId", settings.accountId)
            putBoolean("$KEY_HIDE_SINGLE_LIST_NAME$appWidgetId", settings.hideSingleListName)
            putBoolean("$KEY_SHOW_WIDGET_MIC$appWidgetId", settings.showWidgetMic)
            putBoolean("$KEY_CAROUSEL_MODE$appWidgetId", settings.carouselMode)
            apply()
        }
    }

    /** The widget's HA server, or null when that server was removed or Local Mode is on. */
    fun accountIdFor(
        context: Context,
        appWidgetId: Int,
        tokenManager: TokenManager = TokenManager(context)
    ): String? = tokenManager.resolveWidgetAccountId(load(context, appWidgetId).accountId)

    fun delete(context: Context, appWidgetId: Int) {
        prefs(context).edit().apply {
            remove("$KEY_SELECTED_LISTS$appWidgetId")
            remove("$KEY_SHOW_COMPLETED$appWidgetId")
            remove("$KEY_REFRESH_MINUTES$appWidgetId")
            remove("$KEY_REFRESH_INTERVAL_LEGACY$appWidgetId")
            remove("$KEY_FONT_SIZE$appWidgetId")
            remove("$KEY_ITEM_HEIGHT$appWidgetId")
            remove("$KEY_BG_OPACITY$appWidgetId")
            remove("$KEY_COMPACT_MODE$appWidgetId")
            remove("$KEY_CHECKBOX_ONLY$appWidgetId")
            remove("$KEY_SHOW_TITLE$appWidgetId")
            remove("$KEY_SHOW_CORNER_REFRESH$appWidgetId")
            remove("$KEY_SHOW_LIST_ICONS$appWidgetId")
            remove("$KEY_AUTO_FOCUS_ON_OPEN$appWidgetId")
            remove("$KEY_LIST_ORDER$appWidgetId")
            remove("$KEY_CUSTOM_TITLE$appWidgetId")
            remove("$KEY_ACCOUNT_ID$appWidgetId")
            remove("$KEY_HIDE_SINGLE_LIST_NAME$appWidgetId")
            remove("$KEY_SHOW_WIDGET_MIC$appWidgetId")
            remove("$KEY_CAROUSEL_MODE$appWidgetId")
            apply()
        }
    }
}
