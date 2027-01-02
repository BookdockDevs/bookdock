package app.bookdock.android.data.device

import android.content.Context
import androidx.core.content.edit
import app.bookdock.android.model.BookImportDestination
import app.bookdock.android.model.BookNoteSort
import app.bookdock.android.model.BookSortField
import app.bookdock.android.model.BookSortOrder
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.DirectorySortDirection
import app.bookdock.android.model.DirectorySortMode
import app.bookdock.android.model.DirectorySortPreference
import app.bookdock.android.model.GridColumnsMode
import app.bookdock.android.model.LibraryListDensity
import app.bookdock.android.model.LibrarySourceFilter
import app.bookdock.android.model.LibraryViewMode
import app.bookdock.android.model.PageTurnStyle
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderHighlightMemory
import app.bookdock.android.model.ReaderThemePalette
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.reader.ManualTimerDraft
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
        deviceThemesOverride: String? = null,
    ): ReaderThemeSource = (accountTheme ?: ReaderThemeSource()).copy(
        deviceConfig = config.toCanonicalDeviceConfigJson(prefs.getString(KEY_DEVICE_CONFIG, null)),
        bookSettings = prefs.getString("$bookKey.deviceSettings", null),
        activePresetId = prefs.getString("reader.activePreset.${account?.scopeKey ?: "device"}", null),
        deviceThemes = deviceThemesOverride ?: prefs.getString("reader.deviceThemes", null),
    )

    fun loadThemeOrder(scope: String, kind: String): List<String> {
        val raw = prefs.getString("reader.order.$scope.$kind", null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun saveThemeOrder(scope: String, kind: String, ids: List<String>) {
        prefs.edit { putString("reader.order.$scope.$kind", org.json.JSONArray(ids).toString()) }
    }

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

    fun loadLibraryViewMode(): LibraryViewMode =
        LibraryViewMode.fromId(prefs.getString(KEY_LIBRARY_VIEW_MODE, LibraryViewMode.GRID.id))

    fun saveLibraryViewMode(mode: LibraryViewMode) {
        prefs.edit { putString(KEY_LIBRARY_VIEW_MODE, mode.id) }
    }

    fun loadLibraryListDensity(): LibraryListDensity =
        LibraryListDensity.fromId(prefs.getString(KEY_LIBRARY_LIST_DENSITY, LibraryListDensity.COMPACT.id))

    fun saveLibraryListDensity(density: LibraryListDensity) {
        prefs.edit { putString(KEY_LIBRARY_LIST_DENSITY, density.id) }
    }

    fun loadGalleryMotionEnabled(): Boolean =
        prefs.getBoolean(KEY_GALLERY_MOTION_ENABLED, true)

    fun saveGalleryMotionEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_GALLERY_MOTION_ENABLED, enabled) }
    }

    fun loadDefaultImportDestination(): BookImportDestination =
        BookImportDestination.fromId(prefs.getString(KEY_DEFAULT_IMPORT_DEST, BookImportDestination.DEVICE.id))

    fun saveDefaultImportDestination(destination: BookImportDestination) {
        prefs.edit { putString(KEY_DEFAULT_IMPORT_DEST, destination.id) }
    }

    fun cacheLibrarySettings(scope: String, normalize: Boolean, days: Int) {
        prefs.edit {
            putBoolean("$KEY_NORMALIZE_TITLE.$scope", normalize)
            putInt("$KEY_TRASH_AUTO_CLEAN_DAYS.$scope", days)
        }
    }

    fun cachedNormalizeTitle(scope: String) = prefs.getBoolean("$KEY_NORMALIZE_TITLE.$scope", true)

    fun cachedRetention(scope: String) = prefs.getInt("$KEY_TRASH_AUTO_CLEAN_DAYS.$scope", 30)

    fun loadNormalizeTitle(): Boolean =
        prefs.getBoolean(KEY_NORMALIZE_TITLE, true)

    fun saveNormalizeTitle(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_NORMALIZE_TITLE, enabled) }
    }

    fun loadTrashAutoCleanDays(): Int =
        prefs.getInt(KEY_TRASH_AUTO_CLEAN_DAYS, 30)

    fun saveTrashAutoCleanDays(days: Int) {
        prefs.edit { putInt(KEY_TRASH_AUTO_CLEAN_DAYS, days) }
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

    fun loadDevicePersonalLibraryName(): String? =
        prefs.getString(KEY_DEVICE_PERSONAL_LIBRARY_NAME, null)?.takeIf { it.isNotBlank() }

    fun saveDevicePersonalLibraryName(name: String?) {
        val trimmed = name?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit {
            if (trimmed == null) remove(KEY_DEVICE_PERSONAL_LIBRARY_NAME)
            else putString(KEY_DEVICE_PERSONAL_LIBRARY_NAME, trimmed)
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

    fun loadDeviceFontOrder(): List<String> {
        val raw = prefs.getString(KEY_DEVICE_FONT_ORDER, null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun saveDeviceFontOrder(ids: List<String>) {
        val previous = loadDeviceFontOrder()
        val merged = app.bookdock.android.model.ReaderFontOrdering.mergeSavedOrder(previous, ids)
        prefs.edit { putString(KEY_DEVICE_FONT_ORDER, org.json.JSONArray(merged).toString()) }
    }

    fun replaceFontInOrder(localId: String, accountId: String) {
        val next = app.bookdock.android.model.ReaderFontOrdering.replaceFontInOrder(
            loadDeviceFontOrder(),
            localId,
            accountId,
        )
        prefs.edit { putString(KEY_DEVICE_FONT_ORDER, org.json.JSONArray(next).toString()) }
    }

    fun loadFontDisplayName(scope: String, id: String, isServer: Boolean): String? =
        prefs.getString("${fontPrefKey(scope, id, isServer)}.name", null)?.takeIf { it.isNotBlank() }

    fun saveFontDisplayName(scope: String, id: String, isServer: Boolean, defaultName: String, name: String) {
        val key = "${fontPrefKey(scope, id, isServer)}.name"
        prefs.edit {
            if (name == defaultName) remove(key) else putString(key, name)
        }
    }

    fun isFontHidden(scope: String, id: String, isServer: Boolean): Boolean =
        if (id == app.bookdock.android.model.ReaderFontOption.SYSTEM_FONT_ID) {
            false
        } else {
            prefs.getBoolean("${fontPrefKey(scope, id, isServer)}.hidden", false)
        }

    fun setFontHidden(scope: String, id: String, isServer: Boolean, hidden: Boolean) {
        prefs.edit { putBoolean("${fontPrefKey(scope, id, isServer)}.hidden", hidden) }
    }

    fun clearDeviceFontPreferences(id: String) {
        val base = "reader.font.device.$id"
        prefs.edit {
            remove("$base.name")
            remove("$base.hidden")
        }
    }

    fun loadEnabledDirectoryModules(): Set<DirectoryKind> {
        val raw = prefs.getStringSet(KEY_DIRECTORY_MODULES, null) ?: return DirectoryKind.entries.toSet()
        val parsed = raw.mapNotNull { DirectoryKind.fromId(it) }.toSet()
        return parsed.ifEmpty { DirectoryKind.entries.toSet() }
    }

    fun saveEnabledDirectoryModules(modules: Set<DirectoryKind>) {
        val normalized = modules.ifEmpty { DirectoryKind.entries.toSet() }
        prefs.edit { putStringSet(KEY_DIRECTORY_MODULES, normalized.map { it.id }.toSet()) }
    }

    fun loadDirectorySort(kind: DirectoryKind): DirectorySortPreference {
        val mode = DirectorySortMode.fromId(prefs.getString("$KEY_DIRECTORY_SORT_PREFIX.${kind.id}.mode", null))
        val dir = DirectorySortDirection.fromId(prefs.getString("$KEY_DIRECTORY_SORT_PREFIX.${kind.id}.dir", null))
        return DirectorySortPreference(mode = mode, dir = dir)
    }

    fun saveDirectorySort(kind: DirectoryKind, pref: DirectorySortPreference) {
        prefs.edit {
            putString("$KEY_DIRECTORY_SORT_PREFIX.${kind.id}.mode", pref.mode.id)
            if (pref.dir == null) {
                remove("$KEY_DIRECTORY_SORT_PREFIX.${kind.id}.dir")
            } else {
                putString("$KEY_DIRECTORY_SORT_PREFIX.${kind.id}.dir", pref.dir.id)
            }
        }
    }

    fun loadLookupProvider(): String? = prefs.getString(KEY_LOOKUP_PROVIDER, null)

    fun saveLookupProvider(provider: String) {
        prefs.edit { putString(KEY_LOOKUP_PROVIDER, provider) }
    }

    fun loadLookupWeReadScope(): String = prefs.getString(KEY_LOOKUP_WEREAD_SCOPE, "all") ?: "all"

    fun saveLookupWeReadScope(scope: String) {
        prefs.edit { putString(KEY_LOOKUP_WEREAD_SCOPE, scope) }
    }

    fun loadLookupReplaceExisting(): Boolean = prefs.getBoolean(KEY_LOOKUP_REPLACE_EXISTING, false)

    fun saveLookupReplaceExisting(value: Boolean) {
        prefs.edit { putBoolean(KEY_LOOKUP_REPLACE_EXISTING, value) }
    }

    fun loadLookupApplyCover(defaultValue: Boolean): Boolean =
        if (prefs.contains(KEY_LOOKUP_APPLY_COVER)) prefs.getBoolean(KEY_LOOKUP_APPLY_COVER, defaultValue) else defaultValue

    fun saveLookupApplyCover(value: Boolean) {
        prefs.edit { putBoolean(KEY_LOOKUP_APPLY_COVER, value) }
    }

    fun loadMetadataAuthorityPrefersAccount(key: String): Boolean = prefs.getBoolean(key, false)

    fun saveMetadataAuthorityPrefersAccount(key: String, prefersAccount: Boolean) {
        prefs.edit {
            if (prefersAccount) putBoolean(key, true) else remove(key)
        }
    }

    fun loadBatchExportChoice(owner: String): Pair<String, Boolean> =
        (prefs.getString("batch_export_format.$owner", null) ?: "keep") to
            prefs.getBoolean("batch_export_edited.$owner", false)

    fun saveBatchExportChoice(owner: String, format: String, edited: Boolean) {
        prefs.edit {
            putString("batch_export_format.$owner", format)
            putBoolean("batch_export_edited.$owner", edited)
        }
    }

    fun loadExportFormat(sourceFormat: String): String? =
        prefs.getString("$KEY_EXPORT_FORMAT_PREFIX.${sourceFormat.lowercase()}", null)

    fun saveExportFormat(sourceFormat: String, targetFormat: String) {
        prefs.edit { putString("$KEY_EXPORT_FORMAT_PREFIX.${sourceFormat.lowercase()}", targetFormat.lowercase()) }
    }

    fun loadExportApplyReplacements(): Boolean = prefs.getBoolean(KEY_EXPORT_APPLY_REPLACEMENTS, false)

    fun saveExportApplyReplacements(value: Boolean) {
        prefs.edit { putBoolean(KEY_EXPORT_APPLY_REPLACEMENTS, value) }
    }

    val timerDeviceId: String by lazy {
        prefs.getString("reading_timer_device_id", null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit { putString("reading_timer_device_id", it) }
        }
    }

    fun loadAutomaticReadingTimer(): Boolean = prefs.getBoolean(KEY_AUTOMATIC_READING_TIMER, true)

    fun saveAutomaticReadingTimer(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTOMATIC_READING_TIMER, enabled) }
    }

    fun loadReaderSingleHandMode(): Boolean = prefs.getBoolean(KEY_READER_SINGLE_HAND_MODE, false)

    fun saveReaderSingleHandMode(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_SINGLE_HAND_MODE, enabled) }
    }

    fun loadReaderPortraitLock(): Boolean = prefs.getBoolean(KEY_READER_PORTRAIT_LOCK, false)

    fun saveReaderPortraitLock(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_READER_PORTRAIT_LOCK, enabled) }
    }

    fun loadReaderShowTimerPill(): Boolean = loadReaderChromePreferences().showTimerPill

    fun saveReaderShowTimerPill(enabled: Boolean) {
        saveReaderChromePreferences(loadReaderChromePreferences().copy(showTimerPill = enabled))
    }

    fun loadReaderChromePreferences(): app.bookdock.android.model.ReaderChromePreferences {
        val legacyShowPill = prefs.getBoolean(KEY_READER_SHOW_TIMER_PILL, true)
        val raw = prefs.getString(KEY_READER_CHROME_PREFS, null)
            ?: return app.bookdock.android.model.ReaderChromePreferences(showTimerPill = legacyShowPill)
        return runCatching {
            app.bookdock.android.model.ReaderChromePreferences.fromJson(JSONObject(raw), fallbackShowTimerPill = legacyShowPill)
        }.getOrDefault(app.bookdock.android.model.ReaderChromePreferences(showTimerPill = legacyShowPill))
    }

    fun saveReaderChromePreferences(value: app.bookdock.android.model.ReaderChromePreferences) {
        val normalized = value.normalized()
        prefs.edit {
            putString(KEY_READER_CHROME_PREFS, normalized.toJson().toString())
            putBoolean(KEY_READER_SHOW_TIMER_PILL, normalized.showTimerPill)
        }
    }

    fun loadSelectionToolbarPreferences(): app.bookdock.android.model.ReaderSelectionToolbarPreferences {
        val raw = prefs.getString(KEY_READER_SELECTION_TOOLBAR_PREFS, null)
            ?: return app.bookdock.android.model.ReaderSelectionToolbarPreferences()
        return runCatching {
            app.bookdock.android.model.ReaderSelectionToolbarPreferences.fromJson(JSONObject(raw))
        }.getOrDefault(app.bookdock.android.model.ReaderSelectionToolbarPreferences())
    }

    fun saveSelectionToolbarPreferences(value: app.bookdock.android.model.ReaderSelectionToolbarPreferences) {
        prefs.edit {
            putString(KEY_READER_SELECTION_TOOLBAR_PREFS, value.normalized().toJson().toString())
        }
    }

    fun loadAutoReadingPreferences(): app.bookdock.android.reader.AutoReadingPreferences {
        val raw = prefs.getString(KEY_AUTO_READING_PREFS, null)
            ?: return app.bookdock.android.reader.AutoReadingPreferences()
        return runCatching {
            val obj = JSONObject(raw)
            app.bookdock.android.reader.AutoReadingPreferences(
                mode = app.bookdock.android.reader.AutoReadingMode.fromWire(obj.optString("mode")),
                speed = obj.optInt("speed", 50).coerceIn(1, 100),
                showProgressBar = obj.optBoolean("showProgressBar", true),
            )
        }.getOrDefault(app.bookdock.android.reader.AutoReadingPreferences())
    }

    fun saveAutoReadingPreferences(value: app.bookdock.android.reader.AutoReadingPreferences) {
        val obj = JSONObject()
            .put("mode", value.mode.wire)
            .put("speed", value.speed.coerceIn(1, 100))
            .put("showProgressBar", value.showProgressBar)
        prefs.edit { putString(KEY_AUTO_READING_PREFS, obj.toString()) }
    }

    // Device-local runtime state (checkpoints & retry queue), separate from SQLite domain tables.
    var manualGraceMinutes: Int
        get() = prefs.getInt("manualGraceMinutes", 5).takeIf { it in listOf(1, 5, 10, 30) } ?: 5
        set(value) = prefs.edit { putInt("manualGraceMinutes", value) }

    fun manualDrafts(): List<ManualTimerDraft> = prefs.getStringSet("manualTimerIds", emptySet()).orEmpty().mapNotNull { id ->
        val raw = prefs.getString("manualTimer.$id", null) ?: return@mapNotNull null
        // Preserve unreadable entries without blocking recovery of other books.
        runCatching { ManualTimerDraft.fromJson(JSONObject(raw)) }.getOrNull()
    }

    fun saveManualDraft(draft: ManualTimerDraft) {
        val id = draft.timer.id
        prefs.edit {
            putStringSet("manualTimerIds", prefs.getStringSet("manualTimerIds", emptySet()).orEmpty() + id)
            putString("manualTimer.$id", draft.toJson().toString())
        }
    }

    fun removeManualDraft(id: String) {
        prefs.edit {
            putStringSet("manualTimerIds", prefs.getStringSet("manualTimerIds", emptySet()).orEmpty() - id)
            remove("manualTimer.$id")
        }
    }

    fun loadTimerDraftsJson(): String? = prefs.getString(KEY_TIMER_DRAFTS_JSON, null)

    fun saveTimerDraftsJson(raw: String?) {
        prefs.edit { putString(KEY_TIMER_DRAFTS_JSON, raw) }
    }

    fun loadPendingSessionUploadsJson(): String? = prefs.getString(KEY_PENDING_SESSION_UPLOADS_JSON, null)

    fun savePendingSessionUploadsJson(raw: String?) {
        prefs.edit { putString(KEY_PENDING_SESSION_UPLOADS_JSON, raw) }
    }

    fun loadReadingGoals(scopeKey: String? = null): app.bookdock.android.model.ReadingGoals {
        val key = if (scopeKey.isNullOrBlank()) KEY_DEVICE_READING_GOALS else "${KEY_DEVICE_READING_GOALS}_$scopeKey"
        val raw = prefs.getString(key, null) ?: return app.bookdock.android.model.ReadingGoals()
        return runCatching {
            app.bookdock.android.model.ReadingGoals.fromJson(org.json.JSONObject(raw))
        }.getOrDefault(app.bookdock.android.model.ReadingGoals())
    }

    fun saveReadingGoals(goals: app.bookdock.android.model.ReadingGoals, scopeKey: String? = null) {
        val key = if (scopeKey.isNullOrBlank()) KEY_DEVICE_READING_GOALS else "${KEY_DEVICE_READING_GOALS}_$scopeKey"
        prefs.edit { putString(key, goals.toJson().toString()) }
    }

    fun loadArchiveStatsRange(): app.bookdock.android.model.ArchiveStatsRange =
        app.bookdock.android.model.ArchiveStatsRange.fromValue(prefs.getString(KEY_ARCHIVE_STATS_RANGE, null))

    fun saveArchiveStatsRange(range: app.bookdock.android.model.ArchiveStatsRange) {
        prefs.edit { putString(KEY_ARCHIVE_STATS_RANGE, range.value) }
    }

    fun loadArchiveModuleOrder(): List<app.bookdock.android.model.ArchiveModule> {
        val raw = prefs.getString(KEY_ARCHIVE_MODULE_ORDER, null)
            ?: return app.bookdock.android.model.ArchiveModule.defaultOrder
        val parsed = raw.split(',').mapNotNull { app.bookdock.android.model.ArchiveModule.fromValue(it.trim()) }
        val missing = app.bookdock.android.model.ArchiveModule.defaultOrder.filterNot { it in parsed }
        return (parsed + missing).distinct()
    }

    fun saveArchiveModuleOrder(order: List<app.bookdock.android.model.ArchiveModule>) {
        prefs.edit { putString(KEY_ARCHIVE_MODULE_ORDER, order.joinToString(",") { it.value }) }
    }

    fun loadHiddenArchiveModules(): Set<app.bookdock.android.model.ArchiveModule> {
        val raw = prefs.getString(KEY_ARCHIVE_HIDDEN_MODULES, null) ?: return emptySet()
        return raw.split(',').mapNotNull { app.bookdock.android.model.ArchiveModule.fromValue(it.trim()) }.toSet()
    }

    fun saveHiddenArchiveModules(hidden: Set<app.bookdock.android.model.ArchiveModule>) {
        prefs.edit { putString(KEY_ARCHIVE_HIDDEN_MODULES, hidden.joinToString(",") { it.value }) }
    }

    fun loadArchiveSummaryCardOrder(): List<app.bookdock.android.model.ArchiveSummaryCard> {
        val defaults = app.bookdock.android.model.ArchiveSummaryCard.DEFAULT_ORDER
        val raw = prefs.getString(KEY_ARCHIVE_SUMMARY_CARD_ORDER, null) ?: return defaults
        val parsed = raw.split(',').mapNotNull { app.bookdock.android.model.ArchiveSummaryCard.fromWire(it.trim()) }
        return (parsed + defaults).distinct()
    }

    fun saveArchiveSummaryCardOrder(order: List<app.bookdock.android.model.ArchiveSummaryCard>) {
        prefs.edit { putString(KEY_ARCHIVE_SUMMARY_CARD_ORDER, order.joinToString(",") { it.wire }) }
    }

    fun loadEnabledArchiveSummaryCards(): Set<app.bookdock.android.model.ArchiveSummaryCard> {
        val defaults = app.bookdock.android.model.ArchiveSummaryCard.DEFAULTS
        val raw = prefs.getString(KEY_ARCHIVE_ENABLED_SUMMARY_CARDS, null) ?: return defaults
        val parsed = raw.split(',').mapNotNull { app.bookdock.android.model.ArchiveSummaryCard.fromWire(it.trim()) }.toSet()
        return if (parsed.isEmpty()) defaults else parsed
    }

    fun saveEnabledArchiveSummaryCards(enabled: Set<app.bookdock.android.model.ArchiveSummaryCard>) {
        prefs.edit { putString(KEY_ARCHIVE_ENABLED_SUMMARY_CARDS, enabled.joinToString(",") { it.wire }) }
    }

    fun loadArchiveSummaryComparison(): Boolean = prefs.getBoolean(KEY_ARCHIVE_SUMMARY_COMPARISON, false)

    fun saveArchiveSummaryComparison(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_ARCHIVE_SUMMARY_COMPARISON, enabled) }
    }

    fun loadBookSummaryCardOrder(): List<app.bookdock.android.model.BookSummaryCard> {
        val defaults = app.bookdock.android.model.BookSummaryCard.DEFAULT_ORDER
        val raw = prefs.getString(KEY_BOOK_SUMMARY_CARD_ORDER, null) ?: return defaults
        val parsed = raw.split(',').mapNotNull { app.bookdock.android.model.BookSummaryCard.fromWire(it.trim()) }
        return (parsed + defaults).distinct()
    }

    fun saveBookSummaryCardOrder(order: List<app.bookdock.android.model.BookSummaryCard>) {
        prefs.edit { putString(KEY_BOOK_SUMMARY_CARD_ORDER, order.joinToString(",") { it.wire }) }
    }

    fun loadEnabledBookSummaryCards(): Set<app.bookdock.android.model.BookSummaryCard> {
        val defaults = app.bookdock.android.model.BookSummaryCard.DEFAULTS
        val raw = prefs.getString(KEY_BOOK_ENABLED_SUMMARY_CARDS, null) ?: return defaults
        val parsed = raw.split(',').mapNotNull { app.bookdock.android.model.BookSummaryCard.fromWire(it.trim()) }.toSet()
        return if (parsed.isEmpty()) defaults else parsed
    }

    fun saveEnabledBookSummaryCards(enabled: Set<app.bookdock.android.model.BookSummaryCard>) {
        prefs.edit { putString(KEY_BOOK_ENABLED_SUMMARY_CARDS, enabled.joinToString(",") { it.wire }) }
    }

    // All non-account fonts (both device-imported and built-in downloads) use device-global keys
    // so renames and visibility survive sign-out and account switches, matching iOS.
    private fun fontPrefKey(scope: String, id: String, isServer: Boolean): String =
        if (isServer) "reader.font.$scope.$id" else "reader.font.device.$id"

    fun readingImportSource(): String =
        prefs.getString(KEY_READING_IMPORT_SOURCE, "weread") ?: "weread"

    fun setReadingImportSource(raw: String) {
        prefs.edit().putString(KEY_READING_IMPORT_SOURCE, raw).apply()
    }

    fun readingImportWeReadChannel(): String =
        prefs.getString(KEY_READING_IMPORT_WEREAD_CHANNEL, "skill") ?: "skill"

    fun setReadingImportWeReadChannel(raw: String) {
        prefs.edit().putString(KEY_READING_IMPORT_WEREAD_CHANNEL, raw).apply()
    }

    fun readingImportScope(): String =
        prefs.getString(KEY_READING_IMPORT_SCOPE, "all") ?: "all"

    fun setReadingImportScope(raw: String) {
        prefs.edit().putString(KEY_READING_IMPORT_SCOPE, raw).apply()
    }

    fun readingImportSort(channel: String): Pair<String, Boolean> {
        val raw = prefs.getString("${KEY_READING_IMPORT_SORT_PREFIX}_$channel", null) ?: return "lastReadAt" to false
        return runCatching {
            val obj = JSONObject(raw)
            val field = obj.optString("field", "lastReadAt").ifBlank { "lastReadAt" }
            val asc = obj.optString("direction", "desc") == "asc"
            field to asc
        }.getOrElse { "lastReadAt" to false }
    }

    fun setReadingImportSort(channel: String, field: String, ascending: Boolean) {
        val obj = JSONObject()
            .put("field", field)
            .put("direction", if (ascending) "asc" else "desc")
        prefs.edit().putString("${KEY_READING_IMPORT_SORT_PREFIX}_$channel", obj.toString()).apply()
    }

    fun loadDictionaryLast(key: String): String? =
        prefs.getString("dictionary.last.$key", null)

    fun saveDictionaryLast(key: String, id: String?) {
        prefs.edit { putString("dictionary.last.$key", id) }
    }

    fun loadDictionaryOrder(key: String): List<String> {
        val raw = prefs.getString("dictionary.order.$key", null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotEmpty() } }
        }.getOrDefault(emptyList())
    }

    fun saveDictionaryOrder(key: String, ids: List<String>) {
        prefs.edit { putString("dictionary.order.$key", org.json.JSONArray(ids).toString()) }
    }

    fun loadDictionaryProxyRevision(key: String, itemId: String): String? =
        prefs.getString("dictionary.proxy.$key.$itemId", null)

    fun saveDictionaryProxyRevision(key: String, itemId: String, revision: String?) {
        prefs.edit { putString("dictionary.proxy.$key.$itemId", revision) }
    }

    fun loadTranslationEngineId(): String =
        prefs.getString(KEY_TRANSLATION_ENGINE_ID, "system") ?: "system"

    fun saveTranslationEngineId(id: String) {
        prefs.edit { putString(KEY_TRANSLATION_ENGINE_ID, id) }
    }

    fun loadTranslationTargetLang(): String =
        prefs.getString(KEY_TRANSLATION_TARGET_LANG, "zh-Hans") ?: "zh-Hans"

    fun saveTranslationTargetLang(lang: String) {
        prefs.edit { putString(KEY_TRANSLATION_TARGET_LANG, lang) }
    }

    fun loadSpeechPreferences(): app.bookdock.android.model.ReaderSpeechPreferences {
        val raw = prefs.getString(KEY_SPEECH_PREFS, null) ?: return app.bookdock.android.model.ReaderSpeechPreferences()
        return runCatching {
            app.bookdock.android.model.ReaderSpeechPreferences.fromJson(JSONObject(raw))
        }.getOrDefault(app.bookdock.android.model.ReaderSpeechPreferences())
    }

    fun saveSpeechPreferences(preferences: app.bookdock.android.model.ReaderSpeechPreferences) {
        prefs.edit { putString(KEY_SPEECH_PREFS, preferences.clamped().toJson().toString()) }
    }

    fun loadManualProgressMode(): String =
        prefs.getString(KEY_MANUAL_PROGRESS_MODE, "percent") ?: "percent"

    fun saveManualProgressMode(mode: String) {
        prefs.edit { putString(KEY_MANUAL_PROGRESS_MODE, mode) }
    }

    fun loadManualRecordStartTime(): Boolean =
        prefs.getBoolean(KEY_MANUAL_RECORD_START_TIME, false)

    fun saveManualRecordStartTime(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_MANUAL_RECORD_START_TIME, enabled) }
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
        const val KEY_LIBRARY_VIEW_MODE = "library_view_mode"
        const val KEY_LIBRARY_LIST_DENSITY = "library_list_density"
        const val KEY_GALLERY_MOTION_ENABLED = "library_gallery_motion_enabled"
        const val KEY_DEFAULT_IMPORT_DEST = "library_default_import_destination"
        const val KEY_NORMALIZE_TITLE = "library_normalize_title"
        const val KEY_TRASH_AUTO_CLEAN_DAYS = "library_trash_auto_clean_days"
        const val KEY_SOURCE_FILTER = "library_source_filter"
        const val KEY_SORT_FIELD = "library_sort_field"
        const val KEY_SORT_ORDER = "library_sort_order"
        const val KEY_SHARED_SORT_FIELD = "shared_library_sort_field"
        const val KEY_SHARED_SORT_ORDER = "shared_library_sort_order"
        const val KEY_SAMPLE_LOCATION = "bookdock-ios-sample-v1"
        const val KEY_RESTORING_PERSONAL_LIBRARY_NAME = "library_restoring_personal_name"
        const val KEY_DEVICE_PERSONAL_LIBRARY_NAME = "library_device_personal_name"
        const val KEY_HIGHLIGHT_MEMORY = "bookdock.reader.highlightMemory"
        const val KEY_NOTE_SORT = "bookdock.notes.sort"
        const val KEY_DEVICE_FONT_ORDER = "bookdock.reader.deviceFontOrder"
        const val KEY_DIRECTORY_MODULES = "library_directory_modules"
        const val KEY_DIRECTORY_SORT_PREFIX = "library_directory_sort"
        const val KEY_LOOKUP_PROVIDER = "metadata_lookup_provider"
        const val KEY_LOOKUP_WEREAD_SCOPE = "metadata_lookup_weread_scope"
        const val KEY_LOOKUP_REPLACE_EXISTING = "metadata_lookup_replace_existing"
        const val KEY_LOOKUP_APPLY_COVER = "metadata_lookup_apply_cover"
        const val KEY_EXPORT_FORMAT_PREFIX = "book_export_format"
        const val KEY_EXPORT_APPLY_REPLACEMENTS = "book_export_apply_replacements"
        const val KEY_AUTOMATIC_READING_TIMER = "automatic_reading_timer"
        const val KEY_READER_SINGLE_HAND_MODE = "reader_single_hand_mode"
        const val KEY_READER_PORTRAIT_LOCK = "reader_portrait_lock"
        const val KEY_READER_SHOW_TIMER_PILL = "reader_show_timer_pill"
        const val KEY_READER_CHROME_PREFS = "bookdock.reader.chromePreferences"
        const val KEY_READER_SELECTION_TOOLBAR_PREFS = "bookdock.reader.selectionToolbarPreferences"
        const val KEY_AUTO_READING_PREFS = "bookdock.reader.autoReadingPreferences"
        const val KEY_TIMER_DRAFTS_JSON = "reading_timer_drafts_json"
        const val KEY_PENDING_SESSION_UPLOADS_JSON = "reading_pending_session_uploads_json"
        const val KEY_DEVICE_READING_GOALS = "reading_goals"
        const val KEY_ARCHIVE_STATS_RANGE = "archive_stats_range"
        const val KEY_ARCHIVE_MODULE_ORDER = "archive_module_order"
        const val KEY_ARCHIVE_HIDDEN_MODULES = "archive_hidden_modules"
        const val KEY_ARCHIVE_SUMMARY_CARD_ORDER = "archive_summary_card_order"
        const val KEY_ARCHIVE_ENABLED_SUMMARY_CARDS = "archive_enabled_summary_cards"
        const val KEY_ARCHIVE_SUMMARY_COMPARISON = "archive_summary_comparison"
        const val KEY_BOOK_SUMMARY_CARD_ORDER = "book_summary_card_order"
        const val KEY_BOOK_ENABLED_SUMMARY_CARDS = "book_enabled_summary_cards"
        const val KEY_READING_IMPORT_SOURCE = "bd-reading-import-source"
        const val KEY_READING_IMPORT_WEREAD_CHANNEL = "bd-reading-import-weread-channel"
        const val KEY_READING_IMPORT_SCOPE = "bd-reading-import-scope"
        const val KEY_READING_IMPORT_SORT_PREFIX = "bd-reading-import-sort"
        const val KEY_TRANSLATION_ENGINE_ID = "bookdock.reader.translationEngineID"
        const val KEY_TRANSLATION_TARGET_LANG = "bookdock.reader.translationTargetLang"
        const val KEY_SPEECH_PREFS = "bookdock.reader.speechPreferences"
        const val KEY_MANUAL_PROGRESS_MODE = "archive_manual_progress_mode"
        const val KEY_MANUAL_RECORD_START_TIME = "archive_manual_record_start_time"
    }
}
