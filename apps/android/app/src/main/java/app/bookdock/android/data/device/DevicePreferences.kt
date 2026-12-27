package app.bookdock.android.data.device

import android.content.Context
import androidx.core.content.edit
import app.bookdock.android.model.BookNoteSort
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.PageTurnStyle
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderHighlightMemory
import app.bookdock.android.model.ReaderThemePalette
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ThemeMode
import org.json.JSONObject

/**
 * Pure device preferences (Mode 1 in native settings ownership).
 * Persists the full canonical `deviceConfig` JSON and per-book `bookSettings` JSON
 * matching iOS `ReaderTheme.swift`, preserving any extra fields for future UI controls.
 */
class DevicePreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("bookdock_device_prefs", Context.MODE_PRIVATE)

    fun loadAppearance(): ReaderAppearanceConfig {
        val raw = prefs.getString(KEY_DEVICE_CONFIG, null)
        if (!raw.isNullOrBlank()) {
            try {
                val g = JSONObject(raw).optJSONObject("global")
                if (g != null) {
                    return ReaderAppearanceConfig.fromSettings(g)
                }
            } catch (_: Exception) {
                // Fall through to legacy keys or defaults.
            }
        }
        return ReaderAppearanceConfig(
            themeMode = ThemeMode.fromId(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.id)),
            lightThemeId = prefs.getString(KEY_LIGHT_THEME, ReaderThemePalette.PAPER.id) ?: ReaderThemePalette.PAPER.id,
            darkThemeId = prefs.getString(KEY_DARK_THEME, ReaderThemePalette.NIGHT.id) ?: ReaderThemePalette.NIGHT.id,
            fontSize = prefs.getInt(KEY_FONT_SIZE, 20).coerceIn(12, 48),
            lineHeight = prefs.getFloat(KEY_LINE_HEIGHT, 1.6f).toDouble().coerceIn(1.1, 2.5),
            horizontalPadding = prefs.getInt(KEY_HORIZONTAL_PADDING, 24).coerceIn(0, 120),
            scrollHorizontalPadding = prefs.getInt(KEY_HORIZONTAL_PADDING, 24).coerceIn(0, 120),
            pageTurnStyle = PageTurnStyle.fromId(prefs.getString(KEY_PAGE_TURN_STYLE, PageTurnStyle.SLIDE.id)),
        )
    }

    fun buildThemeSource(
        config: ReaderAppearanceConfig,
        bookKey: String,
        account: ServerAccount?,
        accountTheme: ReaderThemeSource?,
    ): ReaderThemeSource = (accountTheme ?: ReaderThemeSource()).copy(
        deviceConfig = config.toCanonicalDeviceConfigJson(prefs.getString(KEY_DEVICE_CONFIG, null)),
        bookSettings = prefs.getString("$bookKey.deviceSettings", null),
        activePresetId = prefs.getString("reader.activePreset.${account?.scopeKey ?: "device"}", null),
        deviceThemes = prefs.getString("reader.deviceThemes", null),
    )

    fun saveActivePreset(account: ServerAccount?, id: String?) {
        prefs.edit { putString("reader.activePreset.${account?.scopeKey ?: "device"}", id) }
    }

    fun saveBookSettings(bookKey: String, settings: JSONObject) {
        prefs.edit { putString("$bookKey.deviceSettings", settings.takeIf { it.length() > 0 }?.toString()) }
    }

    fun saveDeviceConfig(config: JSONObject) {
        prefs.edit { putString(KEY_DEVICE_CONFIG, config.toString()) }
    }

    fun loadAccountTheme(account: ServerAccount): ReaderThemeSource? =
        prefs.getString("reader.accountTheme.${account.scopeKey}", null)?.let {
            runCatching { ReaderThemeSource.fromJson(JSONObject(it)) }.getOrNull()
        }

    fun saveAccountTheme(account: ServerAccount, source: ReaderThemeSource?) {
        prefs.edit { putString("reader.accountTheme.${account.scopeKey}", source?.toJson()?.toString()) }
    }

    fun loadAppThemeMode(): ThemeMode =
        ThemeMode.fromId(prefs.getString(KEY_APP_THEME_MODE, ThemeMode.SYSTEM.id))

    fun saveAppThemeMode(mode: ThemeMode) {
        prefs.edit { putString(KEY_APP_THEME_MODE, mode.id) }
    }

    fun loadGridColumns(): GridColumnsMode =
        GridColumnsMode.fromId(prefs.getString(KEY_GRID_COLUMNS, GridColumnsMode.AUTO.id))

    fun saveGridColumns(mode: GridColumnsMode) {
        prefs.edit { putString(KEY_GRID_COLUMNS, mode.id) }
    }

    fun loadCoverDisplayMode(): CoverDisplayMode =
        CoverDisplayMode.fromId(prefs.getString(KEY_COVER_DISPLAY, CoverDisplayMode.FULL_BOTTOM.id))

    fun saveCoverDisplayMode(mode: CoverDisplayMode) {
        prefs.edit { putString(KEY_COVER_DISPLAY, mode.id) }
    }

    fun loadSourceFilter(): LibrarySourceFilter =
        LibrarySourceFilter.fromId(prefs.getString(KEY_SOURCE_FILTER, LibrarySourceFilter.ALL.id))

    fun saveSourceFilter(filter: LibrarySourceFilter) {
        prefs.edit { putString(KEY_SOURCE_FILTER, filter.id) }
    }

    fun loadSortField(): BookSortField =
        BookSortField.fromId(prefs.getString(KEY_SORT_FIELD, BookSortField.LAST_READ.id))

    fun saveSortField(field: BookSortField) {
        prefs.edit { putString(KEY_SORT_FIELD, field.id) }
    }

    fun loadSortOrder(): BookSortOrder =
        BookSortOrder.fromId(prefs.getString(KEY_SORT_ORDER, BookSortOrder.DESC.id))

    fun saveSortOrder(order: BookSortOrder) {
        prefs.edit { putString(KEY_SORT_ORDER, order.id) }
    }

    fun loadSharedSortField(): BookSortField =
        BookSortField.entries.firstOrNull {
            it.availableInSharedLibrary && it.id == prefs.getString(KEY_SHARED_SORT_FIELD, null)
        } ?: BookSortField.CREATED_AT

    fun loadSharedSortOrder(field: BookSortField): BookSortOrder =
        BookSortOrder.fromId(prefs.getString(KEY_SHARED_SORT_ORDER, field.defaultOrder.id))

    fun saveSharedSort(field: BookSortField, order: BookSortOrder) {
        prefs.edit {
            putString(KEY_SHARED_SORT_FIELD, field.id)
            putString(KEY_SHARED_SORT_ORDER, order.id)
        }
    }

    fun loadFullLibrarySearch(): Boolean = prefs.getBoolean("library_search_full", false)

    fun saveFullLibrarySearch(full: Boolean) {
        prefs.edit { putBoolean("library_search_full", full) }
    }

    fun loadLibrarySearchHistory(): List<String> {
        val data = prefs.getString("library_search_history", null) ?: return emptyList()
        return runCatching {
            val array = org.json.JSONArray(data)
            List(array.length()) { array.getString(it) }
        }.getOrDefault(emptyList())
    }

    fun saveLibrarySearchHistory(history: List<String>) {
        prefs.edit { putString("library_search_history", org.json.JSONArray(history).toString()) }
    }

    fun loadReaderSearchHistory(bookKey: String): List<String> {
        val data = prefs.getString("$bookKey.searchHistory", null) ?: return emptyList()
        return runCatching {
            val array = org.json.JSONArray(data)
            List(array.length()) { array.getString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun saveReaderSearchHistory(bookKey: String, history: List<String>) {
        val key = "$bookKey.searchHistory"
        prefs.edit {
            if (history.isEmpty()) remove(key)
            else putString(key, org.json.JSONArray(history).toString())
        }
    }

    fun loadSampleLocation(): String? = prefs.getString(KEY_SAMPLE_LOCATION, null)

    fun saveSampleLocation(cfi: String) {
        prefs.edit { putString(KEY_SAMPLE_LOCATION, cfi) }
    }

    fun loadRestoringPersonalLibraryName(): String? =
        prefs.getString(KEY_RESTORING_PERSONAL_LIBRARY_NAME, null)?.takeIf { it.isNotBlank() }

    fun saveRestoringPersonalLibraryName(name: String?) {
        val trimmed = name?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit {
            if (trimmed == null) remove(KEY_RESTORING_PERSONAL_LIBRARY_NAME)
            else putString(KEY_RESTORING_PERSONAL_LIBRARY_NAME, trimmed)
        }
    }

    fun loadHighlightMemory(): ReaderHighlightMemory =
        ReaderHighlightMemory.fromJson(prefs.getString(KEY_HIGHLIGHT_MEMORY, null))

    fun saveHighlightMemory(memory: ReaderHighlightMemory) {
        prefs.edit { putString(KEY_HIGHLIGHT_MEMORY, memory.toJson().toString()) }
    }

    fun loadNoteSort(): BookNoteSort =
        BookNoteSort.fromRaw(prefs.getString(KEY_NOTE_SORT, BookNoteSort.CHAPTER.rawValue))

    fun saveNoteSort(sort: BookNoteSort) {
        prefs.edit { putString(KEY_NOTE_SORT, sort.rawValue) }
    }

    private companion object {
        const val KEY_DEVICE_CONFIG = "bookdock.reader.deviceConfig"
        const val KEY_THEME_MODE = "reader_theme_mode"
        const val KEY_LIGHT_THEME = "reader_light_theme"
        const val KEY_DARK_THEME = "reader_dark_theme"
        const val KEY_FONT_SIZE = "reader_font_size"
        const val KEY_LINE_HEIGHT = "reader_line_height"
        const val KEY_HORIZONTAL_PADDING = "reader_horizontal_padding"
        const val KEY_PAGE_TURN_STYLE = "reader_page_turn_style"
        const val KEY_APP_THEME_MODE = "app_theme_mode"
        const val KEY_GRID_COLUMNS = "library_grid_columns"
        const val KEY_COVER_DISPLAY = "library_cover_display"
        const val KEY_SOURCE_FILTER = "library_source_filter"
        const val KEY_SORT_FIELD = "library_sort_field"
        const val KEY_SORT_ORDER = "library_sort_order"
        const val KEY_SHARED_SORT_FIELD = "shared_library_sort_field"
        const val KEY_SHARED_SORT_ORDER = "shared_library_sort_order"
        const val KEY_SAMPLE_LOCATION = "bookdock-ios-sample-v1"
        const val KEY_RESTORING_PERSONAL_LIBRARY_NAME = "library_restoring_personal_name"
        const val KEY_HIGHLIGHT_MEMORY = "bookdock.reader.highlightMemory"
        const val KEY_NOTE_SORT = "bookdock.notes.sort"
    }
}
