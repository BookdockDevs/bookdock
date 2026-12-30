package app.bookdock.android.ui.reader

import android.net.Uri
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.data.device.ReadingResourcesStore
import app.bookdock.android.model.ReaderDefinition
import app.bookdock.android.model.ReaderFontOption
import app.bookdock.android.model.ReaderPaletteDraft
import app.bookdock.android.model.ReaderCssCardDraft
import app.bookdock.android.model.ReaderResourceKey
import app.bookdock.android.model.ReaderThemeResourceScope
import app.bookdock.android.model.ReaderTrial
import app.bookdock.android.model.ThemeCatalogOps
import java.io.File

/**
 * Host callbacks backing the theme gallery, `ReaderThemeSubpage`, editors, and trial mode.
 * Mirrors the callback surface passed from `ReadingScreen+Theme.swift` to `ReaderAppearanceSheet`.
 */
class ReaderThemeController(
    val store: ReadingResourcesStore,
    val prefs: DevicePreferences,
    val orderSync: ReadingOrderSync,
    val catalogOps: ThemeCatalogOps,
    val orderScope: String,
    val canManageAccountThemes: Boolean,
    val canUploadServerResources: Boolean,
    val isOwner: Boolean,
    val deviceThemesRaw: String?,
    val accountThemesRaw: String?,
    // Strict owner gate matching iOS: `server?.accountInfo?.role == "owner"`.
    val ownedInstanceThemes: String?,
    val visibleFonts: List<ReaderFontOption>,
    val hasUndoDeletion: Boolean,
    val loadImageBytes: suspend (String) -> ByteArray?,
    val onSavePalette: suspend (ReaderPaletteDraft) -> Unit,
    val onSaveCssCard: suspend (ReaderCssCardDraft) -> Unit,
    val onSaveDefinition: suspend (ReaderDefinition) -> Unit,
    val onCopyResource: suspend (kind: String, id: String, preferred: ReaderThemeResourceScope?) -> Unit,
    val onResetBuiltin: suspend (kind: String, id: String, scope: ReaderThemeResourceScope) -> Unit,
    val onDeleteCards: suspend (Set<ReaderResourceKey>) -> Unit,
    val onUndoDeletion: suspend () -> Unit,
    val onImportPackage: suspend (Uri) -> Unit,
    val onExportPackage: suspend (Set<ReaderResourceKey>?) -> File,
    val onReorderAccountThemes: suspend (kind: String, ids: List<String>) -> Unit,
    val onStartTrial: suspend (ReaderTrial) -> Unit,
)
