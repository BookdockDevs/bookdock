package app.bookdock.android.ui.reader

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.ResourceOrderDraft
import app.bookdock.android.model.ReaderCombination
import app.bookdock.android.model.ReaderCssCardDraft
import app.bookdock.android.model.ReaderCssMode
import app.bookdock.android.model.ReaderDefinition
import app.bookdock.android.model.ReaderFontOrdering
import app.bookdock.android.model.ReaderHighlightRule
import app.bookdock.android.model.ReaderPaletteDraft
import app.bookdock.android.model.ReaderResourceKey
import app.bookdock.android.model.ReaderRuleStyle
import app.bookdock.android.model.ReaderThemeCardItem
import app.bookdock.android.model.ReaderThemeLibraryHelper
import app.bookdock.android.model.ReaderThemeOption
import app.bookdock.android.model.ReaderThemePalette
import app.bookdock.android.model.ReaderThemeResourceScope
import app.bookdock.android.model.ReaderThemeSelectionIndex
import app.bookdock.android.model.ReaderTrial
import app.bookdock.android.model.ResolvedReaderThemeState
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSwipeAction
import app.bookdock.android.ui.components.BookdockSwipeActionRow
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.components.ResourceDragHandle
import app.bookdock.android.ui.components.ResourceOrderEditButton
import app.bookdock.android.ui.components.ResourceOrderRetryBanner
import app.bookdock.android.ui.components.ResourceSelectionBar
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class ThemeMenuOperation { EDIT, EXPORT, COPY, RESET, DELETE }

internal data class PendingThemeAction(
    val kind: String,
    val id: String,
    val name: String,
    val operation: ThemeMenuOperation,
)

private data class PendingThemeDelete(
    val kind: String,
    val id: String,
    val name: String,
    val scope: ReaderThemeResourceScope,
)

/**
 * Full 1:1 port of iOS `ReaderThemeSettingsView`:
 * 4 sections (Themes, Palettes, Custom CSS, Highlight Rules), drag-reorder,
 * multi-select export/delete with cascade impact notice, undo delete, ZIP import/export,
 * and trial-aware editors.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReaderThemeSubpage(
    themeState: ResolvedReaderThemeState,
    isBookOverride: Boolean,
    hasThemeSource: Boolean,
    controller: ReaderThemeController?,
    pendingAction: PendingThemeAction? = null,
    onConsumePendingAction: () -> Unit = {},
    onSelectTheme: (String) -> Unit,
    onSelectPalette: (String) -> Unit,
    onSetCss: (ReaderCssMode, String?) -> Unit,
    onToggleHighlight: (String) -> Unit,
    onToggleBookOverride: (Boolean) -> Unit,
    onStartTrial: ((ReaderTrial) -> Unit)? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resourcesCfg = androidx.compose.ui.platform.LocalResources.current
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var busy by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var orderRevision by remember { mutableIntStateOf(0) }
    var orderDraftTick by remember { mutableIntStateOf(0) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<ReaderResourceKey>>(emptySet()) }
    var editingPalette by remember { mutableStateOf<ReaderPaletteDraft?>(null) }
    var editingCss by remember { mutableStateOf<ReaderCssCardDraft?>(null) }
    var editingDefinition by remember { mutableStateOf<ReaderDefinition?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingThemeDelete?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val orderDrafts = remember { mutableStateMapOf<String, ResourceOrderDraft>() }

    val orderScope = controller?.orderScope ?: "device"
    val pendingOrders by (controller?.orderSync?.pendingOrders?.collectAsState() ?: remember { mutableStateOf(emptyMap()) })
    val orderErrors by (controller?.orderSync?.errors?.collectAsState() ?: remember { mutableStateOf(emptyMap()) })

    val resources = remember(
        controller?.deviceThemesRaw,
        controller?.accountThemesRaw,
        controller?.ownedInstanceThemes,
        controller?.canManageAccountThemes,
    ) {
        ReaderThemeSelectionIndex(
            device = controller?.deviceThemesRaw,
            account = if (controller?.canManageAccountThemes == true) controller.accountThemesRaw else null,
            ownedInstance = controller?.ownedInstanceThemes,
        )
    }

    val defaultScope = if (controller?.canManageAccountThemes == true) {
        ReaderThemeResourceScope.ACCOUNT
    } else {
        ReaderThemeResourceScope.DEVICE
    }

    fun orderedIds(current: List<String>, kind: String): List<String> {
        if (controller == null) return current
        val local = controller.prefs.loadThemeOrder(orderScope, kind)
        if (local.isEmpty()) return current
        val pending = pendingOrders[ReadingOrderSync.key(orderScope, kind)]
        val synced = pending ?: run {
            val lib = runCatching { ReaderThemeLibraryHelper.themeLibraryObject(controller.accountThemesRaw) }.getOrNull()
            val arr = lib?.optJSONArray(kind)
            if (arr != null) {
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
            } else {
                emptyList()
            }
        }
        return ReaderFontOrdering.orderedFontIds(current, local, synced)
    }

    fun <T> sorted(items: List<T>, kind: String, idOf: (T) -> String): List<T> {
        val ids = orderedIds(items.map(idOf), kind)
        val byId = items.associateBy(idOf)
        val base = ids.mapNotNull { byId[it] }
        return orderDrafts[kind]?.arranged(base, orderScope, idOf) ?: base
    }

    fun runAction(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message?.takeIf { it.isNotBlank() } ?: "Operation failed"
            } finally {
                busy = false
            }
        }
    }

    fun shareZipFile(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, resourcesCfg.getString(R.string.resource_export)))
    }

    fun exportPackage(keys: Set<ReaderResourceKey>? = null) {
        if (controller == null) return
        runAction {
            val file = controller.onExportPackage(keys)
            shareZipFile(file)
        }
    }

    fun isAccountOrderItem(kind: String, id: String): Boolean =
        resources.key(kind, id)?.scope == ReaderThemeResourceScope.ACCOUNT ||
            (kind in setOf("themes", "palettes") && id in ReaderThemeLibraryHelper.builtInPaletteIDs)

    fun finishOrdering() {
        selection = emptySet()
        if (controller != null) {
            val groups = listOf(
                "themes" to themeState.themes.map { it.id },
                "palettes" to themeState.palettes.map { it.id },
                "css" to themeState.cssCards.map { it.id },
                "highlights" to themeState.highlightCards.map { it.id },
            )
            for ((kind, ids) in groups) {
                val draft = orderDrafts[kind] ?: continue
                val current = orderedIds(ids, kind)
                val next = draft.finish(current, orderScope) ?: continue
                controller.prefs.saveThemeOrder(orderScope, kind, next)
                val personal = next.filter { isAccountOrderItem(kind, it) }
                if (controller.canManageAccountThemes && personal != current.filter { isAccountOrderItem(kind, it) }) {
                    val key = ReadingOrderSync.key(orderScope, kind)
                    controller.orderSync.enqueue(personal, key) { reordered ->
                        controller.onReorderAccountThemes(kind, reordered)
                    }
                }
            }
        }
        orderDrafts.clear()
        orderDraftTick++
        orderRevision++
    }

    fun rawFor(s: ReaderThemeResourceScope): String? = when (s) {
        ReaderThemeResourceScope.DEVICE -> controller?.deviceThemesRaw
        ReaderThemeResourceScope.INSTANCE -> controller?.ownedInstanceThemes
        ReaderThemeResourceScope.ACCOUNT -> controller?.accountThemesRaw
    }

    fun openEditor(kind: String, id: String? = null, name: String = "", operation: ThemeMenuOperation = ThemeMenuOperation.EDIT) {
        if (controller == null) return
        val source = id?.let { resources.editableScope(kind, it) }
        when (operation) {
            ThemeMenuOperation.RESET -> if (id != null) {
                runAction { controller.onResetBuiltin(kind, id, defaultScope) }
            }
            ThemeMenuOperation.EXPORT -> if (id != null) {
                exportPackage(setOf(ReaderResourceKey(kind, id, source ?: defaultScope)))
            }
            ThemeMenuOperation.DELETE -> if (id != null && source != null) {
                pendingDelete = PendingThemeDelete(kind, id, name, source)
            }
            ThemeMenuOperation.COPY -> if (id != null) {
                runAction { controller.onCopyResource(kind, id, source) }
            }
            ThemeMenuOperation.EDIT -> {
                val origin = source ?: defaultScope
                val raw = rawFor(origin)
                when (kind) {
                    "palettes" -> {
                        val base = if (id != null) {
                            ReaderThemeLibraryHelper.findPalette(id, raw)
                                ?: ReaderThemeLibraryHelper.findPalette(
                                    id,
                                    ReaderThemeLibraryHelper.builtInDefaultsLibrary().toString(),
                                )
                                ?: return
                        } else {
                            ReaderPaletteDraft(name = name, scope = origin)
                        }
                        editingPalette = base.copy(name = name, scope = origin)
                    }
                    "css" -> {
                        val base = if (id != null) {
                            ReaderThemeLibraryHelper.findCssCard(id, raw) ?: return
                        } else {
                            ReaderCssCardDraft(name = name, scope = origin)
                        }
                        editingCss = base.copy(name = name, scope = origin)
                    }
                    else -> {
                        val lib = runCatching { ReaderThemeLibraryHelper.themeLibraryObject(raw) }.getOrNull()
                        val item = id?.let { ReaderThemeLibraryHelper.findRecord(kind, it, lib) }
                        var def = ReaderDefinition(kind = kind, originalId = id, scope = origin)
                        if (item != null) {
                            def = if (kind == "themes") {
                                def.copy(cards = ReaderCombination.fromJson(item.optJSONObject("cards")))
                            } else {
                                def.copy(rule = ReaderHighlightRule.fromJson(item))
                            }
                        } else if (id != null && id in ReaderThemeLibraryHelper.builtInPaletteIDs) {
                            def = def.copy(cards = ReaderCombination(paletteId = id))
                        } else if (kind == "themes") {
                            def = def.copy(
                                cards = ReaderCombination(
                                    paletteId = themeState.effectivePaletteId,
                                    cssId = themeState.effectiveCssId,
                                    highlightIds = themeState.effectiveHighlightIds,
                                ),
                            )
                        }
                        editingDefinition = def.copy(rule = def.rule.copy(name = name))
                    }
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && controller != null) {
            runAction { controller.onImportPackage(uri) }
        }
    }

    fun deletionImpactMessage(keys: Set<ReaderResourceKey>): String {
        if (controller == null) return ""
        val lines = mutableListOf<String>()
        var affected = 0
        var removed = 0
        for ((s, group) in keys.groupBy { it.scope }) {
            if (s == ReaderThemeResourceScope.INSTANCE) {
                lines.add(resourcesCfg.getString(R.string.reader_theme_delete_instance_impact_fmt, group.size))
                continue
            }
            val raw = rawFor(s)
            val lib = runCatching { ReaderThemeLibraryHelper.themeLibraryObject(raw) }.getOrNull() ?: continue
            val (a, r) = ReaderThemeLibraryHelper.removeCards(group.toSet(), lib)
            affected += a
            removed += r
        }
        if (affected > 0) {
            lines.add(resourcesCfg.getString(R.string.reader_theme_delete_theme_impact_fmt, affected, removed))
        }
        return lines.joinToString("\n")
    }

    fun deleteCards(keys: Set<ReaderResourceKey>) {
        if (controller == null || keys.isEmpty()) return
        runAction {
            controller.onDeleteCards(keys)
            selection = selection - keys
        }
    }

    LaunchedEffect(orderScope) {
        orderDrafts.clear()
        selection = emptySet()
        pendingDelete = null
        isEditing = false
        if (controller?.canManageAccountThemes == true) {
            listOf("themes", "palettes", "css", "highlights").forEach { kind ->
                controller.orderSync.resumeIfDue(ReadingOrderSync.key(orderScope, kind)) { ids ->
                    controller.onReorderAccountThemes(kind, ids)
                }
            }
        }
    }

    LaunchedEffect(pendingAction) {
        val action = pendingAction ?: return@LaunchedEffect
        onConsumePendingAction()
        openEditor(action.kind, action.id, action.name, action.operation)
    }

    BackHandler(isEditing) {
        isEditing = false
        finishOrdering()
    }

    // Active editors
    editingPalette?.let { draft ->
        if (controller != null) {
            ReaderPaletteEditorSheet(
                initial = draft,
                controller = controller,
                onDismiss = { editingPalette = null },
                onStartTrial = onStartTrial,
                onSave = controller.onSavePalette,
            )
        }
    }
    editingCss?.let { draft ->
        if (controller != null) {
            ReaderCssEditorSheet(
                initial = draft,
                controller = controller,
                onDismiss = { editingCss = null },
                onStartTrial = onStartTrial,
                onSave = controller.onSaveCssCard,
            )
        }
    }
    editingDefinition?.let { draft ->
        if (controller != null) {
            ReaderDefinitionEditorSheet(
                initial = draft,
                themeState = themeState,
                controller = controller,
                onDismiss = { editingDefinition = null },
                onStartTrial = onStartTrial,
                onSave = controller.onSaveDefinition,
            )
        }
    }

    pendingDelete?.let { target ->
        val keys = setOf(ReaderResourceKey(target.kind, target.id, target.scope))
        val impact = deletionImpactMessage(keys)
        BookdockDialog(
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.reader_theme_confirm_delete),
            body = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(target.name, fontSize = 14.sp, color = colors.ink)
                    if (impact.isNotEmpty()) {
                        Text(impact, fontSize = 12.5.sp, color = colors.inkSecondary)
                    }
                }
            },
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { pendingDelete = null },
                trailingText = stringResource(R.string.resource_delete),
                onTrailingClick = {
                    pendingDelete = null
                    deleteCards(keys)
                },
                trailingDestructive = true,
            )
        }
    }

    errorMessage?.let { msg ->
        BookdockDialog(
            onDismissRequest = { errorMessage = null },
            title = stringResource(R.string.app_name),
            body = { Text(msg, fontSize = 14.sp, color = colors.inkSecondary) },
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.reader_ok),
                emphasized = true,
                onClick = { errorMessage = null },
            )
        }
    }

    val selectableKeys = remember(themeState, resources) {
        buildSet {
            themeState.themes.forEach { resources.key("themes", it.id)?.let(::add) }
            themeState.palettes.forEach { resources.key("palettes", it.id)?.let(::add) }
            themeState.cssCards.forEach { resources.key("css", it.id)?.let(::add) }
            themeState.highlightCards.forEach { resources.key("highlights", it.id)?.let(::add) }
        }
    }

    val sortedThemes = remember(themeState.themes, orderRevision, orderDraftTick, pendingOrders, controller?.accountThemesRaw) {
        sorted(themeState.themes, "themes") { it.id }
    }
    val sortedPalettes = remember(themeState.palettes, orderRevision, orderDraftTick, pendingOrders, controller?.accountThemesRaw) {
        sorted(themeState.palettes, "palettes") { it.id }
    }
    val sortedCss = remember(themeState.cssCards, orderRevision, orderDraftTick, pendingOrders, controller?.accountThemesRaw) {
        sorted(themeState.cssCards, "css") { it.id }
    }
    val sortedHighlights = remember(themeState.highlightCards, orderRevision, orderDraftTick, pendingOrders, controller?.accountThemesRaw) {
        sorted(themeState.highlightCards, "highlights") { it.id }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Header bar matching SubpageScaffold (centered title, 42dp height).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .padding(horizontal = 6.dp),
        ) {
            BookdockIconButton(
                icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.action_back),
                iconSize = 19.dp,
                onClick = {
                    if (isEditing) {
                        isEditing = false
                        finishOrdering()
                    }
                    onBack()
                },
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                text = stringResource(R.string.reader_override_theme),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.align(Alignment.Center),
            )
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 6.dp).size(16.dp),
                    strokeWidth = 2.dp,
                    color = colors.ink,
                )
            }
            if (controller?.hasUndoDeletion == true && !isEditing) {
                BookdockIconButton(
                    icon = Icons.AutoMirrored.Outlined.Undo,
                    contentDescription = stringResource(R.string.reader_theme_undo_delete),
                    enabled = !busy,
                    iconSize = 19.dp,
                    onClick = { runAction { controller.onUndoDeletion() } },
                )
            }
            if (controller != null) {
                ResourceOrderEditButton(
                    isEditing = isEditing,
                    enabled = !busy,
                    onToggle = {
                        if (isEditing) {
                            isEditing = false
                            finishOrdering()
                        } else {
                            isEditing = true
                        }
                    },
                )
                Box {
                    BookdockIconButton(
                        icon = Icons.Outlined.MoreHoriz,
                        contentDescription = stringResource(R.string.reader_theme_more_actions),
                        enabled = !busy,
                        iconSize = 20.dp,
                        onClick = { moreMenuOpen = true },
                    )
                    BookdockPopupMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                        BookdockMenuItem(
                            text = stringResource(R.string.reader_theme_import_package),
                            leadingIcon = { Icon(Icons.Outlined.FileDownload, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                moreMenuOpen = false
                                importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                            },
                        )
                        BookdockMenuItem(
                            text = stringResource(R.string.reader_theme_export_device_package),
                            leadingIcon = { Icon(Icons.Outlined.FileUpload, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                moreMenuOpen = false
                                exportPackage(null)
                            },
                        )
                    }
                }
            }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(scrollState)
                .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = if (isEditing) 12.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Section 1: Themes
            ThemeSectionHeader(
                title = stringResource(R.string.reader_theme_combinations),
                showAdd = controller != null && !isEditing,
                onAdd = { openEditor("themes") },
            )
            if (isEditing) {
                ReorderableCardSection(
                    kind = "themes",
                    items = sortedThemes.map { ReaderThemeCardItem(it.id, displayThemeName(it)) },
                    themeOptions = sortedThemes,
                    isPalette = false,
                    resources = resources,
                    controller = controller,
                    selection = selection,
                    busy = busy,
                    scrollState = scrollState,
                    ruleStyleOf = { null },
                    onToggleSelect = { key -> selection = if (key in selection) selection - key else selection + key },
                    onMove = { from, to ->
                        orderDrafts.getOrPut("themes") { ResourceOrderDraft() }
                            .move(sortedThemes.map { it.id }, from, to, orderScope)
                        orderDraftTick++
                    },
                )
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val spacing = 8.dp
                    val cardWidth = ((maxWidth - spacing * 3) / 4).coerceIn(70.dp, 104.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        sortedThemes.forEach { option ->
                            val label = displayThemeName(option)
                            var menuOpen by remember { mutableStateOf(false) }
                            val anchorKey = "theme-tile:${option.id}"
                            val tileBounds = remember(option.id) { ContextMenuAnchorBounds() }
                            val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                            Box(
                                modifier = Modifier
                                    .width(cardWidth)
                                    .alpha(if (isLifted) 0f else 1f)
                                    .contextMenuAnchor(tileBounds),
                            ) {
                            ThemeGalleryTile(
                                option = option,
                                label = label,
                                selected = themeState.selectedThemeId == option.id,
                                loadImage = controller?.loadImageBytes,
                                onClick = { onSelectTheme(option.id) },
                                onLongClick = if (controller != null) ({
                                    if (contextMenu != null && !tileBounds.rect.isEmpty) {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        contextMenu.show(
                                            BookdockContextMenuRequest(
                                                anchorKey = anchorKey,
                                                anchorBounds = tileBounds.rect,
                                                previewScale = 1.06f,
                                                previewShadowShape = BookdockShapeTokens.card,
                                                preview = {
                                                    ThemeGalleryTile(
                                                        option = option,
                                                        label = label,
                                                        selected = themeState.selectedThemeId == option.id,
                                                        loadImage = controller.loadImageBytes,
                                                        onClick = null,
                                                        modifier = Modifier.fillMaxWidth(),
                                                    )
                                                },
                                                menuContent = { _, runAfterDismiss ->
                                                    ThemeResourceMenuItems(
                                                        kind = "themes",
                                                        id = option.id,
                                                        resources = resources,
                                                        onOperation = { op -> runAfterDismiss { openEditor("themes", option.id, label, op) } },
                                                    )
                                                },
                                            ),
                                        )
                                    } else {
                                        menuOpen = true
                                    }
                                }) else null,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (controller != null) {
                                ThemeResourcePopupMenu(
                                    expanded = menuOpen,
                                    kind = "themes",
                                    id = option.id,
                                    resources = resources,
                                    onDismiss = { menuOpen = false },
                                    onOperation = { op -> openEditor("themes", option.id, label, op) },
                                )
                            }
                        }
                    }
                }
                }
            }
            ThemeOrderRetryIfNeeded("themes", controller, orderScope, orderErrors)

            // Section 2: Palettes
            ThemeSectionHeader(
                title = stringResource(R.string.reader_theme_palettes),
                showAdd = controller != null && !isEditing,
                onAdd = { openEditor("palettes") },
            )
            if (isEditing) {
                ReorderableCardSection(
                    kind = "palettes",
                    items = sortedPalettes.map { ReaderThemeCardItem(it.id, displayThemeName(it)) },
                    themeOptions = sortedPalettes,
                    isPalette = true,
                    resources = resources,
                    controller = controller,
                    selection = selection,
                    busy = busy,
                    scrollState = scrollState,
                    ruleStyleOf = { null },
                    onToggleSelect = { key -> selection = if (key in selection) selection - key else selection + key },
                    onMove = { from, to ->
                        orderDrafts.getOrPut("palettes") { ResourceOrderDraft() }
                            .move(sortedPalettes.map { it.id }, from, to, orderScope)
                        orderDraftTick++
                    },
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    sortedPalettes.forEach { option ->
                        val label = displayThemeName(option)
                        val selected = themeState.effectivePaletteId == option.id
                        var menuOpen by remember { mutableStateOf(false) }
                        val anchorKey = "palette-tile:${option.id}"
                        val tileBounds = remember(option.id) { ContextMenuAnchorBounds() }
                        val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                        val paletteBody: @Composable () -> Unit = {
                            Column(
                                modifier = Modifier.width(56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(modifier = Modifier.size(46.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(parseHexComposeColor(option.backgroundHex, colors.surface))
                                            .border(
                                                width = if (selected) 2.dp else 1.dp,
                                                color = if (selected) colors.ink else colors.ink.copy(alpha = 0.12f),
                                                shape = CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (option.wallpaperId != null && controller != null) {
                                            ReaderWallpaperImage(
                                                id = option.wallpaperId,
                                                loadImage = controller.loadImageBytes,
                                                maxPixelSize = 120,
                                                opacity = option.wallpaperOpacity.toFloat(),
                                                blurRadiusDp = option.wallpaperBlur.toFloat(),
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        Text("A", fontSize = 18.sp, color = parseHexComposeColor(option.foregroundHex, colors.ink))
                                    }
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(16.dp)
                                                .background(colors.surface, CircleShape),
                                        )
                                    }
                                }
                                Text(label, fontSize = 11.5.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .alpha(if (isLifted) 0f else 1f)
                                .contextMenuAnchor(tileBounds)
                                .clip(BookdockShapeTokens.control)
                                .combinedClickable(
                                    onClick = { if (!selected) onSelectPalette(option.id) },
                                    onLongClick = if (controller != null) ({
                                        if (contextMenu != null && !tileBounds.rect.isEmpty) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextMenu.show(
                                                BookdockContextMenuRequest(
                                                    anchorKey = anchorKey,
                                                    anchorBounds = tileBounds.rect,
                                                    previewScale = 1.08f,
                                                    preview = { paletteBody() },
                                                    menuContent = { _, runAfterDismiss ->
                                                        ThemeResourceMenuItems(
                                                            kind = "palettes",
                                                            id = option.id,
                                                            resources = resources,
                                                            onOperation = { op -> runAfterDismiss { openEditor("palettes", option.id, label, op) } },
                                                        )
                                                    },
                                                ),
                                            )
                                        } else {
                                            menuOpen = true
                                        }
                                    }) else null,
                                ),
                        ) {
                            paletteBody()
                            if (controller != null) {
                                ThemeResourcePopupMenu(
                                    expanded = menuOpen,
                                    kind = "palettes",
                                    id = option.id,
                                    resources = resources,
                                    onDismiss = { menuOpen = false },
                                    onOperation = { op -> openEditor("palettes", option.id, label, op) },
                                )
                            }
                        }
                    }
                }
            }
            ThemeOrderRetryIfNeeded("palettes", controller, orderScope, orderErrors)

            // Section 3: Custom CSS
            ThemeSectionHeader(
                title = stringResource(R.string.reader_theme_css_section),
                showAdd = controller != null && !isEditing,
                onAdd = { openEditor("css") },
            )
            if (sortedCss.isEmpty()) {
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    Text(
                        text = stringResource(R.string.reader_theme_css_empty),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            } else if (isEditing) {
                ReorderableCardSection(
                    kind = "css",
                    items = sortedCss,
                    themeOptions = emptyList(),
                    isPalette = false,
                    resources = resources,
                    controller = controller,
                    selection = selection,
                    busy = busy,
                    scrollState = scrollState,
                    ruleStyleOf = { null },
                    onToggleSelect = { key -> selection = if (key in selection) selection - key else selection + key },
                    onMove = { from, to ->
                        orderDrafts.getOrPut("css") { ResourceOrderDraft() }
                            .move(sortedCss.map { it.id }, from, to, orderScope)
                        orderDraftTick++
                    },
                )
            } else {
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    sortedCss.forEachIndexed { index, item ->
                        val selected = themeState.effectiveCssId == item.id && themeState.cssMode == ReaderCssMode.CARD
                        val editable = resources.editableScope("css", item.id) != null
                        var menuOpen by remember { mutableStateOf(false) }
                        val anchorKey = "css-row:${item.id}"
                        val rowBounds = remember(item.id) { ContextMenuAnchorBounds() }
                        val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                        val cssBody: @Composable () -> Unit = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .background(colors.surface)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(item.name, fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
                                if (selected) Icon(Icons.Outlined.Check, null, tint = colors.ink, modifier = Modifier.size(16.dp))
                            }
                        }
                        val rowContent: @Composable () -> Unit = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isLifted) 0f else 1f)
                                    .contextMenuAnchor(rowBounds)
                                    .combinedClickable(
                                        onClick = {
                                            if (selected) onSetCss(ReaderCssMode.OFF, null)
                                            else onSetCss(ReaderCssMode.CARD, item.id)
                                        },
                                        onLongClick = if (controller != null) ({
                                            if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextMenu.show(
                                                    BookdockContextMenuRequest(
                                                        anchorKey = anchorKey,
                                                        anchorBounds = rowBounds.rect,
                                                        previewScale = 1.03f,
                                                        previewShadowShape = BookdockShapeTokens.card,
                                                        preview = {
                                                            Box(Modifier.clip(BookdockShapeTokens.card)) { cssBody() }
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            ThemeResourceMenuItems(
                                                                kind = "css",
                                                                id = item.id,
                                                                resources = resources,
                                                                onOperation = { op -> runAfterDismiss { openEditor("css", item.id, item.name, op) } },
                                                            )
                                                        },
                                                    ),
                                                )
                                            } else {
                                                menuOpen = true
                                            }
                                        }) else null,
                                    ),
                            ) {
                                cssBody()
                                if (controller != null) {
                                    ThemeResourcePopupMenu(
                                        expanded = menuOpen,
                                        kind = "css",
                                        id = item.id,
                                        resources = resources,
                                        onDismiss = { menuOpen = false },
                                        onOperation = { op -> openEditor("css", item.id, item.name, op) },
                                    )
                                }
                            }
                        }
                        if (controller != null && editable) {
                            BookdockSwipeActionRow(
                                trailingAction = BookdockSwipeAction(
                                    label = stringResource(R.string.resource_delete),
                                    background = colors.destructive,
                                    onClick = { openEditor("css", item.id, item.name, ThemeMenuOperation.DELETE) },
                                ),
                                content = rowContent,
                            )
                        } else {
                            rowContent()
                        }
                        if (index < sortedCss.lastIndex) BookdockInsetDivider(startIndent = 14.dp)
                    }
                }
            }
            ThemeOrderRetryIfNeeded("css", controller, orderScope, orderErrors)

            // Section 4: Highlight Rules
            ThemeSectionHeader(
                title = stringResource(R.string.reader_theme_highlights_section),
                showAdd = controller != null && !isEditing,
                onAdd = { openEditor("highlights") },
            )
            val ruleStyleOf: (String) -> ReaderRuleStyle? = { id ->
                resources.editableScope("highlights", id)?.let { s ->
                    ReaderThemeLibraryHelper.findHighlight(id, rawFor(s))?.style
                }
            }
            if (sortedHighlights.isEmpty()) {
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    Text(
                        text = stringResource(R.string.reader_theme_highlights_empty),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            } else if (isEditing) {
                ReorderableCardSection(
                    kind = "highlights",
                    items = sortedHighlights,
                    themeOptions = emptyList(),
                    isPalette = false,
                    resources = resources,
                    controller = controller,
                    selection = selection,
                    busy = busy,
                    scrollState = scrollState,
                    ruleStyleOf = ruleStyleOf,
                    onToggleSelect = { key -> selection = if (key in selection) selection - key else selection + key },
                    onMove = { from, to ->
                        orderDrafts.getOrPut("highlights") { ResourceOrderDraft() }
                            .move(sortedHighlights.map { it.id }, from, to, orderScope)
                        orderDraftTick++
                    },
                )
            } else {
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    sortedHighlights.forEachIndexed { index, item ->
                        val selected = item.id in themeState.effectiveHighlightIds
                        val editable = resources.editableScope("highlights", item.id) != null
                        val style = remember(item.id, controller?.deviceThemesRaw, controller?.accountThemesRaw, controller?.ownedInstanceThemes) {
                            ruleStyleOf(item.id)
                        }
                        var menuOpen by remember { mutableStateOf(false) }
                        val anchorKey = "hl-row:${item.id}"
                        val rowBounds = remember(item.id) { ContextMenuAnchorBounds() }
                        val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                        val hlBody: @Composable () -> Unit = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .background(colors.surface)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ReaderRuleSample(style)
                                Text(item.name, fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
                                if (selected) Icon(Icons.Outlined.Check, null, tint = colors.ink, modifier = Modifier.size(16.dp))
                            }
                        }
                        val rowContent: @Composable () -> Unit = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isLifted) 0f else 1f)
                                    .contextMenuAnchor(rowBounds)
                                    .combinedClickable(
                                        onClick = { onToggleHighlight(item.id) },
                                        onLongClick = if (controller != null) ({
                                            if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextMenu.show(
                                                    BookdockContextMenuRequest(
                                                        anchorKey = anchorKey,
                                                        anchorBounds = rowBounds.rect,
                                                        previewScale = 1.03f,
                                                        previewShadowShape = BookdockShapeTokens.card,
                                                        preview = {
                                                            Box(Modifier.clip(BookdockShapeTokens.card)) { hlBody() }
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            ThemeResourceMenuItems(
                                                                kind = "highlights",
                                                                id = item.id,
                                                                resources = resources,
                                                                onOperation = { op -> runAfterDismiss { openEditor("highlights", item.id, item.name, op) } },
                                                            )
                                                        },
                                                    ),
                                                )
                                            } else {
                                                menuOpen = true
                                            }
                                        }) else null,
                                    ),
                            ) {
                                hlBody()
                                if (controller != null) {
                                    ThemeResourcePopupMenu(
                                        expanded = menuOpen,
                                        kind = "highlights",
                                        id = item.id,
                                        resources = resources,
                                        onDismiss = { menuOpen = false },
                                        onOperation = { op -> openEditor("highlights", item.id, item.name, op) },
                                    )
                                }
                            }
                        }
                        if (controller != null && editable) {
                            BookdockSwipeActionRow(
                                trailingAction = BookdockSwipeAction(
                                    label = stringResource(R.string.resource_delete),
                                    background = colors.destructive,
                                    onClick = { openEditor("highlights", item.id, item.name, ThemeMenuOperation.DELETE) },
                                ),
                                content = rowContent,
                            )
                        } else {
                            rowContent()
                        }
                        if (index < sortedHighlights.lastIndex) BookdockInsetDivider(startIndent = 14.dp)
                    }
                }
            }
            ThemeOrderRetryIfNeeded("highlights", controller, orderScope, orderErrors)

            if (hasThemeSource) {
                Spacer(modifier = Modifier.height(4.dp))
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    ToggleSettingRow(
                        title = stringResource(R.string.reader_book_override_theme),
                        checked = isBookOverride,
                        onCheckedChange = onToggleBookOverride,
                    )
                }
            }
        }

        if (isEditing && controller != null) {
            ResourceSelectionBar(
                selection = selection,
                selectable = selectableKeys,
                deletable = selectableKeys,
                enabled = !busy,
                onSelectionChange = { selection = it },
                deleteMessage = ::deletionImpactMessage,
                onExport = { keys -> exportPackage(keys) },
                onDelete = { keys -> deleteCards(keys) },
            )
        }
    }
}

@Composable
private fun displayThemeName(option: ReaderThemeOption): String {
    val builtInLabel = ReaderThemePalette.fromId(option.id)?.labelRes
    return if (builtInLabel != null) stringResource(builtInLabel) else option.name
}

@Composable
private fun ThemeSectionHeader(
    title: String,
    showAdd: Boolean,
    onAdd: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val desc = stringResource(R.string.reader_theme_new_fmt, title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 28.dp)
            .padding(start = 4.dp, end = 0.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        if (showAdd) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = desc,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ThemeOrderRetryIfNeeded(
    kind: String,
    controller: ReaderThemeController?,
    orderScope: String,
    orderErrors: Map<String, String>,
) {
    if (controller?.canManageAccountThemes != true) return
    val key = ReadingOrderSync.key(orderScope, kind)
    orderErrors[key]?.let { msg ->
        ResourceOrderRetryBanner(
            errorMessage = msg,
            onRetry = {
                controller.orderSync.retry(key) { ids ->
                    controller.onReorderAccountThemes(kind, ids)
                }
            },
        )
    }
}

@Composable
private fun ReorderableCardSection(
    kind: String,
    items: List<ReaderThemeCardItem>,
    themeOptions: List<ReaderThemeOption>,
    isPalette: Boolean,
    resources: ReaderThemeSelectionIndex,
    controller: ReaderThemeController?,
    selection: Set<ReaderResourceKey>,
    busy: Boolean,
    scrollState: androidx.compose.foundation.ScrollState,
    ruleStyleOf: (String) -> ReaderRuleStyle?,
    onToggleSelect: (ReaderResourceKey) -> Unit,
    onMove: (Int, Int) -> Unit,
) {
    val colors = BookdockTheme.colors
    ReorderableResourceCard(
        items = items,
        keyOf = { it.id },
        scrollState = scrollState,
        onMove = onMove,
        dividerStartIndent = 44.dp,
    ) { item, isDragging, dragHandleModifier ->
        val key = resources.key(kind, item.id)
        val canSelect = key != null && !busy
        val selected = key != null && key in selection
        val sample = themeOptions.firstOrNull { it.id == item.id }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .background(colors.surface)
                .clickable(enabled = canSelect && !isDragging, role = Role.Checkbox) {
                    if (key != null) onToggleSelect(key)
                }
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = null,
                tint = when {
                    !canSelect -> colors.inkTertiary.copy(alpha = 0.35f)
                    selected -> colors.ink
                    else -> colors.inkTertiary
                },
                modifier = Modifier.size(19.dp),
            )
            if (sample != null) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(if (isPalette) CircleShape else BookdockShapeTokens.control)
                        .background(parseHexComposeColor(sample.backgroundHex, colors.surface))
                        .border(
                            0.5.dp,
                            colors.ink.copy(alpha = 0.14f),
                            if (isPalette) CircleShape else BookdockShapeTokens.control,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (sample.wallpaperId != null && controller != null) {
                        ReaderWallpaperImage(
                            id = sample.wallpaperId,
                            loadImage = controller.loadImageBytes,
                            maxPixelSize = 100,
                            opacity = sample.wallpaperOpacity.toFloat(),
                            blurRadiusDp = sample.wallpaperBlur.toFloat(),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Text(
                        text = if (isPalette) "A" else "Aa",
                        fontSize = 12.sp,
                        color = parseHexComposeColor(sample.foregroundHex, colors.ink),
                    )
                }
            } else if (kind == "highlights") {
                ReaderRuleSample(ruleStyleOf(item.id))
            }
            Text(
                text = item.name,
                fontSize = 14.5.sp,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (key?.scope == ReaderThemeResourceScope.INSTANCE) {
                Text(
                    text = stringResource(R.string.reader_theme_instance_shared),
                    fontSize = 11.5.sp,
                    color = colors.inkSecondary,
                )
            }
            ResourceDragHandle(
                modifier = dragHandleModifier,
                contentDescription = stringResource(R.string.resource_drag_to_reorder),
            )
        }
    }
}

@Composable
internal fun ThemeResourceMenuItems(
    kind: String,
    id: String,
    resources: ReaderThemeSelectionIndex,
    onOperation: (ThemeMenuOperation) -> Unit,
) {
    val builtin = kind in setOf("themes", "palettes") && id in ReaderThemeLibraryHelper.builtInPaletteIDs
    val editable = resources.editableScope(kind, id) != null || builtin
    if (editable) {
        BookdockMenuItem(
            text = stringResource(R.string.resource_edit),
            leadingIcon = { Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(16.dp)) },
            onClick = { onOperation(ThemeMenuOperation.EDIT) },
        )
        BookdockMenuItem(
            text = stringResource(R.string.resource_export),
            leadingIcon = { Icon(Icons.Outlined.IosShare, null, modifier = Modifier.size(16.dp)) },
            onClick = { onOperation(ThemeMenuOperation.EXPORT) },
        )
    }
    BookdockMenuItem(
        text = stringResource(R.string.reader_theme_copy),
        leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp)) },
        onClick = { onOperation(ThemeMenuOperation.COPY) },
    )
    if (builtin) {
        BookdockMenuDivider()
        BookdockMenuItem(
            text = stringResource(R.string.reader_theme_reset_default),
            leadingIcon = { Icon(Icons.Outlined.RestartAlt, null, modifier = Modifier.size(16.dp)) },
            onClick = { onOperation(ThemeMenuOperation.RESET) },
        )
    } else if (editable) {
        BookdockMenuDivider()
        BookdockMenuItem(
            text = stringResource(R.string.resource_delete),
            destructive = true,
            leadingIcon = { Icon(Icons.Outlined.Delete, null, modifier = Modifier.size(16.dp)) },
            onClick = { onOperation(ThemeMenuOperation.DELETE) },
        )
    }
}

@Composable
internal fun ThemeResourcePopupMenu(
    expanded: Boolean,
    kind: String,
    id: String,
    resources: ReaderThemeSelectionIndex,
    onDismiss: () -> Unit,
    onOperation: (ThemeMenuOperation) -> Unit,
) {
    BookdockPopupMenu(expanded = expanded, onDismissRequest = onDismiss) {
        ThemeResourceMenuItems(
            kind = kind,
            id = id,
            resources = resources,
            onOperation = { op ->
                onDismiss()
                onOperation(op)
            },
        )
    }
}
