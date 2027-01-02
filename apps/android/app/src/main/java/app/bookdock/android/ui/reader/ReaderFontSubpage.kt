package app.bookdock.android.ui.reader

import app.bookdock.android.ui.*

import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.ResourceOrderDraft
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.data.device.FontImportException
import app.bookdock.android.data.device.FontPreviewRegistry
import app.bookdock.android.data.device.ReadingResourcesStore
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderFontOption
import app.bookdock.android.model.ReaderFontOrdering
import app.bookdock.android.model.ReaderThemeSource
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
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.BookdockTextField
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.components.ResourceDragHandle
import app.bookdock.android.ui.components.ResourceOrderEditButton
import app.bookdock.android.ui.components.ResourceOrderRetryBanner
import app.bookdock.android.ui.components.ResourceSelectionBar
import app.bookdock.android.ui.components.ResourceSharingSection
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Host callbacks backing [ReaderFontSubpage]. Keeps `ReaderAppearanceSheet`
 * decoupled from `AppViewModel`.
 */
class ReaderFontController(
    val store: ReadingResourcesStore,
    val prefs: DevicePreferences,
    val orderSync: ReadingOrderSync,
    val orderScope: String,
    val canManageServerResources: Boolean,
    val canUploadServerResources: Boolean,
    val isOwner: Boolean,
    val unavailableFontIds: Set<String> = emptySet(),
    val onImportDeviceFont: suspend (Uri) -> Unit,
    val onUploadDeviceFont: suspend (String) -> Unit,
    val onDeleteFonts: suspend (List<ReaderFontOption>) -> Unit,
    val onExportFonts: suspend (List<ReaderFontOption>) -> File,
    val onUpdateAccountFontPreference: suspend (id: String, name: String?, enabled: Boolean?, scope: String?) -> Unit,
    val onReorderAccountFonts: suspend (List<String>) -> Unit,
    val onLocalFontsChanged: () -> Unit = {},
    val onRetryFont: () -> Unit = {},
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReaderFontSubpage(
    config: ReaderAppearanceConfig,
    isReflowableEpub: Boolean,
    isBookOverride: Boolean,
    themeSource: ReaderThemeSource?,
    onUpdateConfig: ((ReaderAppearanceConfig) -> ReaderAppearanceConfig) -> Unit,
    onToggleBookOverride: (Boolean) -> Unit,
    onBack: () -> Unit,
    controller: ReaderFontController? = null,
    unavailableFontIds: Set<String> = controller?.unavailableFontIds.orEmpty(),
    onRetryFont: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    val scope = rememberCoroutineScope()
    val systemLabel = stringResource(R.string.reader_font_system)
    val errSizeLimit = stringResource(R.string.reader_font_import_size_limit)
    val errUnsupported = stringResource(R.string.reader_font_import_unsupported)
    val errImportFailed = stringResource(R.string.reader_font_import_failed)
    val errDownloadFailed = stringResource(R.string.reader_font_download_failed)
    val exportTitle = stringResource(R.string.reader_font_export)
    val resources = androidx.compose.ui.platform.LocalResources.current

    var revision by remember { mutableIntStateOf(0) }
    var isEditing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var renaming by remember { mutableStateOf<ReaderFontOption?>(null) }
    var proposedName by remember { mutableStateOf("") }
    var proposedShared by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ReaderFontOption?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val orderDraft = remember { ResourceOrderDraft() }
    val listScrollState = rememberScrollState()
    var orderDraftTick by remember { mutableIntStateOf(0) }
    val downloadJobs = remember { mutableStateMapOf<String, Job>() }
    val downloadProgress = remember { mutableStateMapOf<String, Float>() }
    val savingPrefs = remember { mutableStateMapOf<String, Boolean>() }
    val previewFamilies = remember { mutableStateMapOf<String, FontFamily?>() }

    val orderScope = controller?.orderScope ?: "device"
    val orderKey = remember(orderScope) { ReadingOrderSync.key(orderScope, "fonts") }
    val orderErrors by (controller?.orderSync?.errors?.collectAsState() ?: remember { mutableStateOf(emptyMap()) })

    LaunchedEffect(orderScope) {
        orderDraft.clear()
        selection = emptySet()
        renaming = null
        pendingDelete = null
        isEditing = false
        if (controller?.canManageServerResources == true) {
            controller.orderSync.resumeIfDue(orderKey, immediately = false) { ids ->
                controller.onReorderAccountFonts(ids)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            downloadJobs.values.forEach { it.cancel() }
            downloadJobs.clear()
            orderDraft.clear()
        }
    }

    val deviceEntries = remember(controller, revision) {
        controller?.store?.deviceFonts().orEmpty()
    }
    val deviceMimeMap = remember(deviceEntries) {
        deviceEntries.associate { it.id to it.mime }
    }
    val builtinCatalog = remember(controller) {
        controller?.store?.builtinCatalog().orEmpty()
    }

    val allFonts = remember(themeSource, systemLabel, deviceEntries, builtinCatalog, revision, orderScope) {
        val options = mutableListOf(
            ReaderFontOption(
                id = ReaderFontOption.SYSTEM_FONT_ID,
                name = systemLabel,
                isServer = false,
            ),
        )
        deviceEntries.forEach { entry ->
            options.add(
                ReaderFontOption(
                    id = entry.id,
                    name = entry.name,
                    isServer = false,
                    isDevice = true,
                    canDelete = true,
                ),
            )
        }
        builtinCatalog.forEach { builtin ->
            val downloaded = controller?.store?.isBuiltinDownloaded(builtin) == true
            options.add(
                ReaderFontOption(
                    id = builtin.id,
                    name = builtin.name,
                    isServer = false,
                    builtin = builtin,
                    isDownloaded = downloaded,
                ),
            )
        }
        val names = themeSource?.availableFontNames.orEmpty()
        val prefs = themeSource?.fontPreferences.orEmpty()
        val owned = themeSource?.ownedAccountFontIDs.orEmpty()
        val instance = themeSource?.instanceFontIDs.orEmpty()
        val hidden = themeSource?.hiddenFontIDs.orEmpty()
        themeSource?.availableFonts.orEmpty().forEach { id ->
            if (themeSource?.fontAliases?.containsKey(id) == true) return@forEach
            if (options.none { it.id == id }) {
                val pref = prefs[id] ?: if (id in hidden) {
                    app.bookdock.android.model.FontPreference(enabled = false)
                } else {
                    null
                }
                val isInstance = id in instance
                val canDelete = id in owned || (isInstance && controller?.isOwner == true)
                options.add(
                    ReaderFontOption(
                        id = id,
                        name = names[id] ?: id,
                        isServer = true,
                        isInstance = isInstance,
                        canDelete = canDelete,
                        preference = pref,
                    ),
                )
            }
        }
        val byId = options.associateBy { it.id }
        val localOrder = controller?.prefs?.loadDeviceFontOrder().orEmpty()
        val syncedOrder = themeSource?.accountFontOrder.orEmpty()
        ReaderFontOrdering.orderedFontIds(options.map { it.id }, localOrder, syncedOrder)
            .mapNotNull { byId[it] }
    }

    // Pre-seed bundled tiny preview subsets synchronously on frame 0 via process-wide cache,
    // matching iOS `FontPreviewRegistry.customFontName(for:)` to eliminate default->real font flash.
    LaunchedEffect(allFonts, revision, isEditing) {
        val store = controller?.store ?: return@LaunchedEffect
        val loadedBatch = mutableMapOf<String, FontFamily?>()
        for (option in allFonts) {
            if (option.id == ReaderFontOption.SYSTEM_FONT_ID) continue
            if (!isEditing) {
                val localHidden = if (!option.isServer) {
                    controller.prefs.isFontHidden(orderScope, option.id, isServer = false)
                } else {
                    false
                }
                if (option.isHidden(localHidden)) continue
            }
            val cacheKey = "${option.id}:${option.isDownloaded}"
            if (cacheKey in previewFamilies) continue
            val cached = FontPreviewRegistry.peek(option.id, option.isDownloaded)
            if (cached != null && (!option.isDownloaded || option.builtin == null)) {
                loadedBatch[cacheKey] = cached
                continue
            }
            val mime = deviceMimeMap[option.id]
            val family = withContext(Dispatchers.IO) {
                FontPreviewRegistry.getOrLoad(context, store, option.id, mime, option.builtin)
            }
            loadedBatch[cacheKey] = family
        }
        if (loadedBatch.isNotEmpty()) {
            previewFamilies.putAll(loadedBatch)
        }
    }

    fun displayNameOf(option: ReaderFontOption): String {
        val alias = if (controller != null && !option.isServer) {
            controller.prefs.loadFontDisplayName(orderScope, option.id, isServer = false)
        } else {
            null
        }
        return option.displayName(alias)
    }

    fun isHidden(option: ReaderFontOption): Boolean {
        val localHidden = if (controller != null && !option.isServer) {
            controller.prefs.isFontHidden(orderScope, option.id, isServer = false)
        } else {
            false
        }
        return option.isHidden(localHidden)
    }

    fun runAction(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: FontImportException.TooLarge) {
                errorMessage = errSizeLimit
            } catch (e: FontImportException.UnsupportedFormat) {
                errorMessage = errUnsupported
            } catch (e: Exception) {
                errorMessage = e.message?.takeIf { it.isNotBlank() } ?: errImportFailed
            } finally {
                busy = false
            }
        }
    }

    fun finishOrdering() {
        selection = emptySet()
        val current = allFonts.map { it.id }
        val reordered = orderDraft.finish(current, orderScope)
        orderDraftTick++
        if (reordered == null || controller == null) return
        controller.prefs.saveDeviceFontOrder(reordered)
        val remoteIds = reordered.filter { id -> allFonts.firstOrNull { it.id == id }?.isServer == true }
        val prevRemote = current.filter { id -> allFonts.firstOrNull { it.id == id }?.isServer == true }
        if (controller.canManageServerResources && remoteIds != prevRemote) {
            controller.orderSync.enqueue(remoteIds, orderKey) { ids ->
                controller.onReorderAccountFonts(ids)
            }
        }
        revision++
    }

    fun shareExportFile(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
        val ext = file.extension.lowercase(Locale.ROOT)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, exportTitle))
    }

    fun selectFont(option: ReaderFontOption) {
        val activeJob = downloadJobs[option.id]
        if (activeJob != null) {
            activeJob.cancel()
            downloadJobs.remove(option.id)
            downloadProgress.remove(option.id)
            return
        }
        val builtin = option.builtin
        if (builtin == null || option.isDownloaded || controller == null) {
            onUpdateConfig { it.copy(fontFamily = option.id) }
            return
        }
        downloadProgress[option.id] = 0f
        downloadJobs[option.id] = scope.launch {
            try {
                controller.store.downloadBuiltinFont(builtin) { p ->
                    downloadProgress[option.id] = p
                }
                controller.onLocalFontsChanged()
                revision++
                onUpdateConfig { it.copy(fontFamily = option.id) }
            } catch (_: CancellationException) {
                // User cancelled download by tapping again.
            } catch (_: Exception) {
                errorMessage = errDownloadFailed
            } finally {
                downloadJobs.remove(option.id)
                downloadProgress.remove(option.id)
            }
        }
    }

    fun deleteFonts(targets: List<ReaderFontOption>) {
        if (targets.isEmpty() || controller == null) return
        runAction {
            controller.onDeleteFonts(targets)
            val removedIds = targets.map { it.id }.toSet()
            selection = selection - removedIds
            if (config.fontFamily in removedIds) {
                onUpdateConfig { it.copy(fontFamily = ReaderFontOption.SYSTEM_FONT_ID) }
            }
            revision++
        }
    }

    fun exportFonts(targets: List<ReaderFontOption>) {
        if (targets.isEmpty() || controller == null) return
        runAction {
            val file = controller.onExportFonts(targets)
            shareExportFile(file)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && controller != null) {
            runAction {
                controller.onImportDeviceFont(uri)
                revision++
            }
        }
    }

    BackHandler(isEditing) {
        isEditing = false
        finishOrdering()
    }

    val resolvedConfigFont = ReaderFontOption.resolvedId(config.fontFamily)
    val selectedFont = themeSource?.fontAliases?.get(resolvedConfigFont) ?: resolvedConfigFont
    val arrangedFonts = remember(allFonts, orderDraftTick, orderScope) {
        orderDraft.arranged(allFonts, orderScope) { it.id }
    }
    val visibleFonts = remember(arrangedFonts, revision, orderScope) {
        arrangedFonts.filterNot(::isHidden)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isEditing) Modifier else Modifier.padding(bottom = 16.dp)),
    ) {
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
                onClick = {
                    if (isEditing) {
                        isEditing = false
                        finishOrdering()
                    }
                    onBack()
                },
                iconSize = 19.dp,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                text = stringResource(R.string.reader_override_font),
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
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .size(16.dp),
                    strokeWidth = 2.dp,
                    color = colors.ink,
                )
            }
            if (controller != null && (allFonts.size > 1 || isEditing)) {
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
            }
            if (controller != null && !isEditing) {
                BookdockIconButton(
                    icon = Icons.Outlined.Add,
                    contentDescription = stringResource(R.string.reader_font_import),
                    enabled = !busy,
                    onClick = {
                        importLauncher.launch(
                            arrayOf(
                                "font/ttf",
                                "font/otf",
                                "font/woff",
                                "font/woff2",
                                "application/x-font-ttf",
                                "application/x-font-opentype",
                                "application/font-woff",
                                "application/font-woff2",
                                "application/octet-stream",
                            ),
                        )
                    },
                    iconSize = 20.dp,
                )
            }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(listScrollState)
                .padding(start = 14.dp, end = 14.dp, bottom = if (isEditing) 12.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (controller?.canManageServerResources == true) {
                orderErrors[orderKey]?.let { message ->
                    ResourceOrderRetryBanner(
                        errorMessage = message,
                        onRetry = {
                            controller.orderSync.retry(orderKey) { ids ->
                                controller.onReorderAccountFonts(ids)
                            }
                        },
                    )
                }
            }

            if (isEditing) {
                ReorderableResourceCard(
                    items = arrangedFonts,
                    keyOf = { it.id },
                    scrollState = listScrollState,
                    onMove = { fromIndex, toIndex ->
                        orderDraft.move(arrangedFonts.map { it.id }, fromIndex, toIndex, orderScope)
                        orderDraftTick++
                    },
                    dividerStartIndent = 42.dp,
                ) { option, isDragging, dragHandleModifier ->
                    val selectable = (option.isServer || option.isDevice) && !busy
                    val isSelected = option.id in selection
                    val hidden = isHidden(option)
                    val saving = savingPrefs[option.id] == true
                    val label = displayNameOf(option)
                    val previewFamily = previewFamilies["${option.id}:${option.isDownloaded}"]
                        ?: FontPreviewRegistry.peek(option.id, option.isDownloaded)
                        ?: if (option.builtin != null) {
                            remember(option.id) {
                                FontPreviewRegistry.getOrLoadBundledPreview(context, option.id)
                            }
                        } else {
                            null
                        }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .background(colors.surface)
                            .clickable(enabled = selectable && !isDragging, role = Role.Checkbox) {
                                selection = if (isSelected) selection - option.id else selection + option.id
                            }
                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = when {
                                !selectable -> colors.inkTertiary.copy(alpha = 0.35f)
                                isSelected -> colors.ink
                                else -> colors.inkTertiary
                            },
                            modifier = Modifier.size(19.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = label,
                                    fontFamily = previewFamily,
                                    fontSize = 14.5.sp,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (option.isInstance) {
                                    Text(
                                        text = stringResource(R.string.reader_font_instance_shared),
                                        fontSize = 11.5.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }
                        }
                        if (saving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.inkSecondary,
                            )
                        }
                        if (option.id != ReaderFontOption.SYSTEM_FONT_ID) {
                            BookdockSwitch(
                                checked = !hidden,
                                enabled = !saving && controller != null,
                                onCheckedChange = { enabled ->
                                    if (controller == null) return@BookdockSwitch
                                    if (controller.canManageServerResources && option.isServer) {
                                        savingPrefs[option.id] = true
                                        scope.launch {
                                            try {
                                                controller.onUpdateAccountFontPreference(option.id, null, enabled, null)
                                                revision++
                                            } catch (e: Exception) {
                                                errorMessage = e.message ?: errImportFailed
                                            } finally {
                                                savingPrefs.remove(option.id)
                                            }
                                        }
                                    } else {
                                        controller.prefs.setFontHidden(orderScope, option.id, isServer = false, !enabled)
                                        controller.onLocalFontsChanged()
                                        revision++
                                    }
                                },
                            )
                        }
                        ResourceDragHandle(
                            modifier = dragHandleModifier,
                            contentDescription = stringResource(R.string.resource_drag_to_reorder),
                        )
                    }
                }
            } else {
                // 2-column font grid matching iOS 44pt height and Android AppearanceDetailGrid 8dp spacing.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    visibleFonts.chunked(2).forEach { rowFonts ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowFonts.forEach { option ->
                                val selected = selectedFont == option.id
                                val isUnavailable = selected && option.id in unavailableFontIds
                                val isDownloading = option.id in downloadJobs
                                val progress = downloadProgress[option.id] ?: 0f
                                val label = displayNameOf(option)
                                val previewFamily = previewFamilies["${option.id}:${option.isDownloaded}"]
                                    ?: FontPreviewRegistry.peek(option.id, option.isDownloaded)
                                    ?: if (option.builtin != null) {
                                        remember(option.id) {
                                            FontPreviewRegistry.getOrLoadBundledPreview(context, option.id)
                                        }
                                    } else {
                                        null
                                    }
                                var menuExpanded by remember { mutableStateOf(false) }
                                val fontAnchorKey = "font:${option.id}"
                                val fontBounds = remember(option.id) { ContextMenuAnchorBounds() }
                                val isFontLifted = contextMenu?.activeRequest?.anchorKey == fontAnchorKey
                                val fontChipBody: @Composable () -> Unit = {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
                                        shape = BookdockShapeTokens.card,
                                        color = if (selected) colors.ink.copy(alpha = 0.06f) else colors.surface,
                                        border = BorderStroke(
                                            width = if (selected) 1.5.dp else 0.5.dp,
                                            color = if (selected) colors.ink else colors.cardBorder,
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = label,
                                                fontFamily = previewFamily,
                                                fontSize = 14.sp,
                                                fontWeight = if (selected && previewFamily == null) FontWeight.Medium else FontWeight.Normal,
                                                color = colors.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            val builtin = option.builtin
                                            when {
                                                builtin != null && !option.isDownloaded && isDownloading -> {
                                                    Box(
                                                        modifier = Modifier.size(20.dp),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        CircularProgressIndicator(
                                                            progress = { progress.coerceIn(0.06f, 1f) },
                                                            modifier = Modifier.size(20.dp),
                                                            strokeWidth = 2.dp,
                                                            color = colors.ink,
                                                            trackColor = colors.inkTertiary.copy(alpha = 0.25f),
                                                        )
                                                        Icon(
                                                            imageVector = Icons.Outlined.Close,
                                                            contentDescription = stringResource(R.string.reader_font_download_cancel),
                                                            tint = colors.inkSecondary,
                                                            modifier = Modifier.size(10.dp),
                                                        )
                                                    }
                                                }
                                                builtin != null && !option.isDownloaded -> {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                    ) {
                                                        Text(
                                                            text = "${builtin.approximatelyMB}M",
                                                            fontSize = 11.sp,
                                                            color = colors.inkSecondary,
                                                        )
                                                        Icon(
                                                            imageVector = Icons.Outlined.DownloadForOffline,
                                                            contentDescription = stringResource(R.string.reader_font_download_to_device),
                                                            tint = colors.inkSecondary,
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                    }
                                                }
                                                isUnavailable -> {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Refresh,
                                                        contentDescription = stringResource(R.string.reader_font_retry),
                                                        tint = colors.inkSecondary,
                                                        modifier = Modifier.size(15.dp),
                                                    )
                                                }
                                                selected -> {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Check,
                                                        contentDescription = null,
                                                        tint = colors.ink,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .alpha(if (isFontLifted) 0f else 1f)
                                        .contextMenuAnchor(fontBounds)
                                        .clip(BookdockShapeTokens.card)
                                        .combinedClickable(
                                            role = Role.RadioButton,
                                            onClick = { selectFont(option) },
                                            onLongClick = if (controller != null) {
                                                {
                                                    if (contextMenu != null && !fontBounds.rect.isEmpty) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        contextMenu.show(
                                                            BookdockContextMenuRequest(
                                                                anchorKey = fontAnchorKey,
                                                                anchorBounds = fontBounds.rect,
                                                                previewScale = 1.04f,
                                                                previewShadowShape = BookdockShapeTokens.card,
                                                                preview = { fontChipBody() },
                                                                menuContent = { _, runAfterDismiss ->
                                                                    BookdockMenuItem(
                                                                        text = stringResource(R.string.resource_edit),
                                                                        leadingIcon = { Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(16.dp)) },
                                                                        onClick = {
                                                                            runAfterDismiss {
                                                                                proposedName = displayNameOf(option)
                                                                                proposedShared = option.isInstance
                                                                                renaming = option
                                                                            }
                                                                        },
                                                                    )
                                                                    if (isUnavailable) {
                                                                        BookdockMenuItem(
                                                                            text = stringResource(R.string.reader_font_retry),
                                                                            leadingIcon = { Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(16.dp)) },
                                                                            onClick = { runAfterDismiss { (onRetryFont ?: controller.onRetryFont)() } },
                                                                        )
                                                                    }
                                                                    if (option.builtin != null && option.isDownloaded) {
                                                                        BookdockMenuItem(
                                                                            text = stringResource(R.string.reader_font_remove_download),
                                                                            destructive = true,
                                                                            leadingIcon = { Icon(Icons.Outlined.Delete, null, modifier = Modifier.size(16.dp)) },
                                                                            onClick = {
                                                                                runAfterDismiss {
                                                                                    controller.store.removeBuiltinDownload(option.builtin)
                                                                                    controller.onLocalFontsChanged()
                                                                                    if (selected) {
                                                                                        onUpdateConfig { it.copy(fontFamily = ReaderFontOption.SYSTEM_FONT_ID) }
                                                                                    }
                                                                                    revision++
                                                                                }
                                                                            },
                                                                        )
                                                                    }
                                                                    if (option.isDevice && controller.canManageServerResources && controller.canUploadServerResources) {
                                                                        BookdockMenuItem(
                                                                            text = stringResource(R.string.reader_font_upload_to_server),
                                                                            leadingIcon = { Icon(Icons.Outlined.CloudUpload, null, modifier = Modifier.size(16.dp)) },
                                                                            onClick = {
                                                                                runAfterDismiss {
                                                                                    runAction {
                                                                                        controller.onUploadDeviceFont(option.id)
                                                                                        revision++
                                                                                    }
                                                                                }
                                                                            },
                                                                        )
                                                                    }
                                                                    if (option.isDevice || option.isServer) {
                                                                        BookdockMenuItem(
                                                                            text = stringResource(R.string.reader_font_export),
                                                                            leadingIcon = { Icon(Icons.Outlined.IosShare, null, modifier = Modifier.size(16.dp)) },
                                                                            onClick = { runAfterDismiss { exportFonts(listOf(option)) } },
                                                                        )
                                                                    }
                                                                    if (option.isDevice || option.canDelete) {
                                                                        BookdockMenuDivider()
                                                                        BookdockMenuItem(
                                                                            text = stringResource(R.string.reader_font_delete),
                                                                            destructive = true,
                                                                            leadingIcon = { Icon(Icons.Outlined.Delete, null, modifier = Modifier.size(16.dp)) },
                                                                            onClick = { runAfterDismiss { pendingDelete = option } },
                                                                        )
                                                                    }
                                                                },
                                                            ),
                                                        )
                                                    } else {
                                                        menuExpanded = true
                                                    }
                                                }
                                            } else {
                                                null
                                            },
                                        ),
                                ) {
                                    fontChipBody()

                                    if (controller != null) {
                                        BookdockPopupMenu(
                                            expanded = menuExpanded,
                                            onDismissRequest = { menuExpanded = false },
                                        ) {
                                            BookdockMenuItem(
                                                text = stringResource(R.string.resource_edit),
                                                leadingIcon = {
                                                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                                },
                                                onClick = {
                                                    menuExpanded = false
                                                    proposedName = displayNameOf(option)
                                                    proposedShared = option.isInstance
                                                    renaming = option
                                                },
                                            )
                                            if (isUnavailable) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.reader_font_retry),
                                                    leadingIcon = {
                                                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        (onRetryFont ?: controller.onRetryFont)()
                                                    },
                                                )
                                            }
                                            if (option.builtin != null && option.isDownloaded) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.reader_font_remove_download),
                                                    destructive = true,
                                                    leadingIcon = {
                                                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        controller.store.removeBuiltinDownload(option.builtin)
                                                        controller.onLocalFontsChanged()
                                                        if (selected) {
                                                            onUpdateConfig { it.copy(fontFamily = ReaderFontOption.SYSTEM_FONT_ID) }
                                                        }
                                                        revision++
                                                    },
                                                )
                                            }
                                            if (option.isDevice && controller.canManageServerResources && controller.canUploadServerResources) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.reader_font_upload_to_server),
                                                    leadingIcon = {
                                                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        runAction {
                                                            controller.onUploadDeviceFont(option.id)
                                                            revision++
                                                        }
                                                    },
                                                )
                                            }
                                            if (option.isDevice || option.isServer) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.reader_font_export),
                                                    leadingIcon = {
                                                        Icon(Icons.Outlined.IosShare, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        exportFonts(listOf(option))
                                                    },
                                                )
                                            }
                                            if (option.isDevice || option.canDelete) {
                                                BookdockMenuDivider()
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.reader_font_delete),
                                                    destructive = true,
                                                    leadingIcon = {
                                                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    },
                                                    onClick = {
                                                        menuExpanded = false
                                                        pendingDelete = option
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (rowFonts.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (!isEditing) {
                BookdockGroupedCard {
                    ToggleSettingRow(
                        title = stringResource(R.string.reader_font_bold),
                        checked = config.fontWeight >= 550,
                        onCheckedChange = { bold ->
                            onUpdateConfig { it.copy(fontWeight = if (bold) 600 else 400) }
                        },
                    )
                    if (isReflowableEpub) {
                        BookdockInsetDivider(startIndent = 16.dp)
                        ToggleSettingRow(
                            title = stringResource(R.string.reader_override_book_font),
                            checked = config.overrideBookFont,
                            onCheckedChange = { enabled ->
                                onUpdateConfig { it.copy(overrideBookFont = enabled) }
                            },
                        )
                    }
                }

                if (themeSource != null) {
                    BookdockGroupedCard {
                        ToggleSettingRow(
                            title = stringResource(R.string.reader_book_override_font),
                            checked = isBookOverride,
                            onCheckedChange = onToggleBookOverride,
                        )
                    }
                }
            }
        }

        if (isEditing && controller != null) {
            val manageable = allFonts.filter { it.isServer || it.isDevice }
            val selectableIds = manageable.map { it.id }.toSet()
            val deletableIds = manageable.filter { it.isDevice || it.canDelete }.map { it.id }.toSet()
            ResourceSelectionBar(
                selection = selection,
                onSelectionChange = { selection = it },
                selectable = selectableIds,
                deletable = deletableIds,
                enabled = !busy,
                deleteMessage = { ids ->
                    val sharedCount = manageable.count { it.id in ids && it.isInstance }
                    if (sharedCount == 0) "" else resources.getString(R.string.reader_font_delete_shared_batch_fmt, sharedCount)
                },
                onExport = { ids -> exportFonts(manageable.filter { it.id in ids }) },
                onDelete = { ids -> deleteFonts(manageable.filter { it.id in ids }) },
            )
        }
    }

    // Rename / Share edit dialog
    renaming?.let { target ->
        val trimmed = proposedName.trim()
        val canSave = trimmed.isNotEmpty() && trimmed.length <= 100
        BookdockDialog(
            onDismissRequest = { renaming = null },
            title = stringResource(R.string.reader_font_edit),
            body = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BookdockTextField(
                        value = proposedName,
                        onValueChange = { proposedName = it },
                        placeholder = stringResource(R.string.reader_font_name),
                        singleLine = true,
                    )
                    if (controller?.isOwner == true && target.isServer) {
                        ResourceSharingSection(
                            isShared = proposedShared,
                            onCheckedChange = { proposedShared = it },
                        )
                    }
                }
            },
        ) {
            app.bookdock.android.ui.components.BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { renaming = null },
                trailingText = stringResource(R.string.action_save),
                trailingEnabled = canSave,
                onTrailingClick = {
                    val currentCtrl = controller
                    renaming = null
                    if (currentCtrl == null) return@BookdockDialogActionRow
                    val changedName = trimmed.takeIf { it != displayNameOf(target) }
                    val changedScope = if (currentCtrl.isOwner && target.isServer && proposedShared != target.isInstance) {
                        if (proposedShared) "instance" else "user"
                    } else {
                        null
                    }
                    if (changedName == null && changedScope == null) return@BookdockDialogActionRow
                    if (currentCtrl.canManageServerResources && target.isServer) {
                        savingPrefs[target.id] = true
                        scope.launch {
                            try {
                                currentCtrl.onUpdateAccountFontPreference(target.id, changedName, null, changedScope)
                                revision++
                            } catch (e: Exception) {
                                errorMessage = e.message ?: errImportFailed
                            } finally {
                                savingPrefs.remove(target.id)
                            }
                        }
                    } else if (changedName != null) {
                        currentCtrl.prefs.saveFontDisplayName(orderScope, target.id, isServer = false, target.name, changedName)
                        currentCtrl.onLocalFontsChanged()
                        revision++
                    }
                },
            )
        }
    }

    // Delete single font dialog
    pendingDelete?.let { target ->
        val message = buildString {
            append(displayNameOf(target))
            if (target.isInstance) {
                append('\n')
                append(stringResource(R.string.reader_font_delete_shared_warning))
            }
        }
        BookdockDialog(
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.reader_font_delete_confirm_title),
            message = message,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { pendingDelete = null },
                trailingText = stringResource(R.string.reader_font_delete),
                onTrailingClick = {
                    val toDelete = target
                    pendingDelete = null
                    deleteFonts(listOf(toDelete))
                },
                trailingDestructive = true,
            )
        }
    }

    // Error alert dialog
    errorMessage?.let { message ->
        BookdockDialog(
            onDismissRequest = { errorMessage = null },
            title = stringResource(R.string.app_name),
            message = message,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_done),
                emphasized = true,
                onClick = { errorMessage = null },
            )
        }
    }
}
