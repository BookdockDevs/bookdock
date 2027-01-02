package app.bookdock.android.ui.settings

import app.bookdock.android.ui.components.BookdockDelayedLoading
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.data.device.DictionaryServerGateway
import app.bookdock.android.data.device.DictionaryStore
import app.bookdock.android.model.DictionaryExport
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryItem
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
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
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.BookdockToastBanner
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.components.ResourceDragHandle
import app.bookdock.android.ui.components.ResourceOrderEditButton
import app.bookdock.android.ui.reader.DictionaryErrorFormatter
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DictImportDestination { RULES, DEVICE_MDX, INSTANCE_MDX }

private data class EditorDraft(val item: DictionaryItem?)

/**
 * Dictionary management screen mirroring iOS `DictionariesSettingsView.swift`.
 * Works both as a Settings subpage and as a sheet launched from `ReaderDictionarySheet`.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DictionariesSettingsScreen(
    store: DictionaryStore,
    exportTempRoot: File,
    modifier: Modifier = Modifier,
    serverGateway: DictionaryServerGateway? = null,
    backLabel: String? = stringResource(R.string.tab_settings),
    onBack: () -> Unit,
) {
    val offlineBannerText = stringResource(R.string.dict_offline_banner)
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var version by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var draftOrder by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var showAddMenu by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<EditorDraft?>(null) }
    var deleting by remember { mutableStateOf<DictionaryItem?>(null) }
    var contextItem by remember { mutableStateOf<DictionaryItem?>(null) }
    var importDestination by remember { mutableStateOf(DictImportDestination.RULES) }

    val rawItems = remember(store, version) { store.allItems }
    val items = remember(rawItems, draftOrder) {
        val order = draftOrder ?: return@remember rawItems
        val rank = order.withIndex().associate { (index, id) -> id to index }
        rawItems.withIndex()
            .sortedBy { (offset, item) -> rank[item.id] ?: (order.size + offset) }
            .map { it.value }
    }
    val exportableRules = remember(store, version) { store.library.items.filter { it.mine && !it.isMdx } }
    val hasExportableAccountMdx = remember(store, version) { store.library.items.any { it.isMdx && it.mine } }
    val hasBundles = remember(store, version) { store.bundles.items.isNotEmpty() }
    val isOffline = remember(store, version) { store.offline }
    val canUpload = remember(store, version) { store.canUpload }
    val isReady = remember(store, version) { store.ready }
    val loadError = remember(store, version) { store.loadError }
    val restoreAvailable = remember(store, version) { store.library.restoreAvailable == true }
    val hasMoreMenuItems = exportableRules.isNotEmpty() ||
        hasExportableAccountMdx ||
        hasBundles ||
        (!isOffline && restoreAvailable)
    val isSignedIn = store.account != null

    fun bump() { version += 1 }

    fun canDelete(item: DictionaryItem): Boolean =
        item.mine || (store.isOwner && item.scope == "instance")

    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
                bump()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = DictionaryErrorFormatter.message(context, e, null)
            } finally {
                busy = false
            }
        }
    }

    fun shareExport(targets: List<DictionaryItem>) {
        perform {
            val export = store.exportItems(targets, exportTempRoot)
            shareFiles(context, export, exportTempRoot)
        }
    }

    fun commitOrder() {
        val orderedIds = draftOrder ?: return
        val currentIds = rawItems.map { it.id }
        val filteredOrder = orderedIds.filter { it in currentIds }
        if (filteredOrder != currentIds) {
            val rank = filteredOrder.withIndex().associate { (index, id) -> id to index }
            val reordered = rawItems.withIndex()
                .sortedBy { (offset, item) -> rank[item.id] ?: (filteredOrder.size + offset) }
                .map { it.value }
            draftOrder = reordered.map { it.id }
            perform { store.reorderAll(reordered) }
        }
    }

    fun finishEditing() {
        commitOrder()
        draftOrder = null
        isEditing = false
    }

    LaunchedEffect(items.size) {
        if (isEditing && items.isEmpty()) {
            isEditing = false
            draftOrder = null
        }
    }

    BackHandler(enabled = isEditing) {
        if (!busy) finishEditing()
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val dest = importDestination
        perform {
            if (dest == DictImportDestination.RULES) {
                val payloads = withContext(Dispatchers.IO) {
                    uris.map { uri -> readBytesCapped(context, uri, DictionaryStore.MAX_RULE_FILE_BYTES) }
                }
                store.importRuleFiles(payloads)
            } else {
                val stagingDir = File(exportTempRoot, "import-${UUID.randomUUID()}")
                try {
                    val staged = withContext(Dispatchers.IO) {
                        if (!stagingDir.mkdirs()) throw DictionaryFailure.Invalid("mkdir failed")
                        uris.map { uri -> copyUriToStaging(context, uri, stagingDir) }
                    }
                    store.importBundleFiles(staged, upload = dest == DictImportDestination.INSTANCE_MDX)
                } finally {
                    stagingDir.deleteRecursively()
                }
            }
        }
    }

    LaunchedEffect(store) {
        try {
            store.load()
            bump()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = DictionaryErrorFormatter.message(context, e, null)
            bump()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars)
            .navigationBarsPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar matching TocRulesSettingsScreen / ReplacementsSettingsScreen (centered title + Edit/Done).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            if (isEditing) {
                                if (!busy) finishEditing()
                            } else {
                                onBack()
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.action_back),
                        tint = colors.ink,
                        modifier = Modifier.size(22.dp),
                    )
                    if (!backLabel.isNullOrBlank()) {
                        Text(
                            text = backLabel,
                            fontSize = 15.sp,
                            color = colors.ink,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.dict_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
                            color = colors.inkSecondary,
                        )
                    }
                    val canEditList = items.size > 1 || items.any { (it.isBundle || !isOffline) && canDelete(it) }
                    if (isEditing) {
                        ResourceOrderEditButton(
                            isEditing = true,
                            enabled = !busy,
                            onToggle = { finishEditing() },
                        )
                    } else {
                        Box {
                            BookdockIconButton(
                                icon = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.dict_add),
                                enabled = !busy,
                                onClick = { showAddMenu = true },
                            )
                            BookdockPopupMenu(
                                expanded = showAddMenu,
                                onDismissRequest = { showAddMenu = false },
                            ) {
                                if (!isOffline) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.dict_new_online),
                                        onClick = {
                                            showAddMenu = false
                                            draft = EditorDraft(null)
                                        },
                                    )
                                    BookdockMenuItem(
                                        text = stringResource(
                                            if (isSignedIn) R.string.dict_import_rules_account
                                            else R.string.dict_import_rules_device,
                                        ),
                                        onClick = {
                                            showAddMenu = false
                                            importDestination = DictImportDestination.RULES
                                            filePicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                                        },
                                    )
                                }
                                BookdockMenuItem(
                                    text = stringResource(R.string.dict_import_mdx_device),
                                    onClick = {
                                        showAddMenu = false
                                        importDestination = DictImportDestination.DEVICE_MDX
                                        filePicker.launch(arrayOf("*/*"))
                                    },
                                )
                                if (!isOffline && canUpload) {
                                    BookdockMenuDivider()
                                    BookdockMenuItem(
                                        text = stringResource(R.string.dict_upload_mdx_instance),
                                        onClick = {
                                            showAddMenu = false
                                            importDestination = DictImportDestination.INSTANCE_MDX
                                            filePicker.launch(arrayOf("*/*"))
                                        },
                                    )
                                }
                            }
                        }
                        if (hasMoreMenuItems || canEditList) {
                            Box {
                                BookdockIconButton(
                                    icon = Icons.Outlined.MoreHoriz,
                                    contentDescription = stringResource(R.string.dict_more_actions),
                                    enabled = !busy,
                                    onClick = { showMoreMenu = true },
                                )
                                BookdockPopupMenu(
                                    expanded = showMoreMenu,
                                    onDismissRequest = { showMoreMenu = false },
                                ) {
                                    if (canEditList) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.resource_edit),
                                            leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                            onClick = {
                                                showMoreMenu = false
                                                draftOrder = rawItems.map { it.id }
                                                isEditing = true
                                            },
                                        )
                                        if (hasMoreMenuItems) {
                                            BookdockMenuDivider()
                                        }
                                    }
                                    if (exportableRules.isNotEmpty()) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.dict_export_rules),
                                            leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                            onClick = {
                                                showMoreMenu = false
                                                shareExport(exportableRules)
                                            },
                                        )
                                    }
                                    if (hasExportableAccountMdx) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.dict_export_all_account),
                                            leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                            onClick = {
                                                showMoreMenu = false
                                                shareExport(store.library.items.filter { it.mine })
                                            },
                                        )
                                    }
                                    if (hasBundles) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.dict_export_local_files),
                                            leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                            onClick = {
                                                showMoreMenu = false
                                                shareExport(store.bundles.items)
                                            },
                                        )
                                    }
                                    if (!isOffline && restoreAvailable) {
                                        BookdockMenuDivider()
                                        BookdockMenuItem(
                                            text = stringResource(R.string.dict_restore_presets),
                                            leadingIcon = { Icon(Icons.Outlined.Restore, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                            onClick = {
                                                showMoreMenu = false
                                                perform { store.restore() }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    if (refreshing || busy) return@PullToRefreshBox
                    refreshing = true
                    scope.launch {
                        try {
                            store.load()
                            bump()
                            if (store.allItems.isNotEmpty()) {
                                val msg = store.loadError
                                if (!msg.isNullOrBlank()) {
                                    toast = msg
                                } else if (store.offline) {
                                    toast = offlineBannerText
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            if (store.allItems.isNotEmpty()) {
                                toast = DictionaryErrorFormatter.message(context, e, null)
                            } else {
                                error = DictionaryErrorFormatter.message(context, e, null)
                            }
                        } finally {
                            refreshing = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when {
                        !isReady && error == null && loadError == null -> {
                            BookdockDelayedLoading {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }
                        }
                        items.isEmpty() && loadError != null -> {
                            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.WarningAmber,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Text(
                                            text = loadError,
                                            fontSize = 14.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.action_retry),
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) { perform { store.load() } }
                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                    )
                                }
                            }
                        }
                        items.isEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 56.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoStories,
                                    contentDescription = null,
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(36.dp),
                                )
                                Text(
                                    text = stringResource(R.string.dict_empty_title),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                )
                                Text(
                                    text = stringResource(R.string.dict_empty_desc),
                                    fontSize = 13.5.sp,
                                    color = colors.inkSecondary,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        else -> {
                            if (isEditing) {
                                ReorderableResourceCard(
                                    items = items,
                                    keyOf = { it.id },
                                    scrollState = scrollState,
                                    dividerStartIndent = 14.dp,
                                    onMove = { from, to ->
                                        if (!busy) {
                                            val currentIds = items.map { it.id }.toMutableList()
                                            if (from in currentIds.indices && to in currentIds.indices) {
                                                val moved = currentIds.removeAt(from)
                                                currentIds.add(to, moved)
                                                draftOrder = currentIds
                                            }
                                        }
                                    },
                                    onDragEnd = {
                                        if (!busy) commitOrder()
                                    },
                                ) { item, _, dragHandleModifier ->
                                    val locked = !item.isBundle && isOffline
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 50.dp)
                                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = item.name,
                                                fontSize = 15.sp,
                                                color = if (locked) colors.inkSecondary else colors.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (item.scope == "instance") {
                                                Text(
                                                    text = stringResource(R.string.dict_instance_shared),
                                                    fontSize = 11.sp,
                                                    color = colors.inkSecondary,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(colors.surfaceMuted)
                                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                        val toggleDesc = item.name
                                        BookdockSwitch(
                                            checked = item.enabled,
                                            enabled = !locked && !busy,
                                            onCheckedChange = { perform { store.toggle(item) } },
                                            modifier = Modifier.semantics { contentDescription = toggleDesc },
                                        )
                                        if (!locked && canDelete(item)) {
                                            BookdockIconButton(
                                                icon = Icons.Outlined.Delete,
                                                contentDescription = stringResource(R.string.action_delete),
                                                onClick = { deleting = item },
                                                enabled = !busy,
                                                tint = colors.destructive,
                                                iconSize = 18.dp,
                                            )
                                        }
                                        if (!locked && items.size > 1) {
                                            ResourceDragHandle(modifier = dragHandleModifier)
                                        } else {
                                            Spacer(Modifier.width(36.dp))
                                        }
                                    }
                                }
                            } else {
                                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        items.forEachIndexed { index, item ->
                                            if (index > 0) BookdockInsetDivider(startIndent = 14.dp)
                                            val locked = !item.isBundle && isOffline
                                            val deletable = !locked && canDelete(item)
                                            val anchorKey = "dict:${item.id}"
                                            val rowBounds = remember(item.id) { ContextMenuAnchorBounds() }
                                            val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                                            val dictRowBody: @Composable () -> Unit = {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(min = 50.dp)
                                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
                                                    Row(
                                                        modifier = Modifier.weight(1f),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    ) {
                                                        Text(
                                                            text = item.name,
                                                            fontSize = 15.sp,
                                                            color = if (locked) colors.inkSecondary else colors.ink,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f, fill = false),
                                                        )
                                                        if (item.scope == "instance") {
                                                            Text(
                                                                text = stringResource(R.string.dict_instance_shared),
                                                                fontSize = 11.sp,
                                                                color = colors.inkSecondary,
                                                                modifier = Modifier
                                                                    .clip(CircleShape)
                                                                    .background(colors.surfaceMuted)
                                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                                            )
                                                        }
                                                    }
                                                    val toggleDesc = item.name
                                                    BookdockSwitch(
                                                        checked = item.enabled,
                                                        enabled = !locked && !busy,
                                                        onCheckedChange = { perform { store.toggle(item) } },
                                                        modifier = Modifier.semantics { contentDescription = toggleDesc },
                                                    )
                                                }
                                            }
                                            val rowContent: @Composable () -> Unit = {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .alpha(if (isLifted) 0f else 1f)
                                                        .contextMenuAnchor(rowBounds)
                                                        .combinedClickable(
                                                            enabled = !busy,
                                                            onClick = { if (!locked) draft = EditorDraft(item) },
                                                            onLongClick = {
                                                                if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                    contextMenu.show(
                                                                        BookdockContextMenuRequest(
                                                                            anchorKey = anchorKey,
                                                                            anchorBounds = rowBounds.rect,
                                                                            previewScale = 1.03f,
                                                                            previewShadowShape = BookdockShapeTokens.card,
                                                                            preview = {
                                                                                Box(Modifier.background(colors.surface, BookdockShapeTokens.card)) {
                                                                                    dictRowBody()
                                                                                }
                                                                            },
                                                                            menuContent = { _, runAfterDismiss ->
                                                                                if (!locked) {
                                                                                    BookdockMenuItem(
                                                                                        text = stringResource(R.string.dict_edit),
                                                                                        leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                                                                        onClick = { runAfterDismiss { draft = EditorDraft(item) } },
                                                                                    )
                                                                                }
                                                                                if (item.mine) {
                                                                                    BookdockMenuItem(
                                                                                        text = stringResource(R.string.dict_export),
                                                                                        leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                                                                        onClick = { runAfterDismiss { shareExport(listOf(item)) } },
                                                                                    )
                                                                                }
                                                                                if (deletable) {
                                                                                    BookdockMenuDivider()
                                                                                    BookdockMenuItem(
                                                                                        text = stringResource(R.string.action_delete),
                                                                                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = colors.destructive, modifier = Modifier.size(18.dp)) },
                                                                                        destructive = true,
                                                                                        onClick = { runAfterDismiss { deleting = item } },
                                                                                    )
                                                                                }
                                                                            },
                                                                        ),
                                                                    )
                                                                } else {
                                                                    contextItem = item
                                                                }
                                                            },
                                                        ),
                                                ) {
                                                    dictRowBody()
                                                    BookdockPopupMenu(
                                                        expanded = contextItem?.id == item.id,
                                                        onDismissRequest = { contextItem = null },
                                                    ) {
                                                        if (!locked) {
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.dict_edit),
                                                                leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                                                onClick = {
                                                                    contextItem = null
                                                                    draft = EditorDraft(item)
                                                                },
                                                            )
                                                        }
                                                        if (item.mine) {
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.dict_export),
                                                                leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                                                onClick = {
                                                                    contextItem = null
                                                                    shareExport(listOf(item))
                                                                },
                                                            )
                                                        }
                                                        if (deletable) {
                                                            BookdockMenuDivider()
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_delete),
                                                                leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = colors.destructive, modifier = Modifier.size(18.dp)) },
                                                                destructive = true,
                                                                onClick = {
                                                                    contextItem = null
                                                                    deleting = item
                                                                },
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            if (deletable) {
                                                BookdockSwipeActionRow(
                                                    trailingAction = BookdockSwipeAction(
                                                        label = stringResource(R.string.action_delete),
                                                        icon = Icons.Outlined.Delete,
                                                        background = colors.destructive,
                                                        onClick = { deleting = item },
                                                    ),
                                                    content = rowContent,
                                                )
                                            } else {
                                                rowContent()
                                            }
                                        }
                                    }
                                }
                            }
                            if (isOffline) {
                                Text(
                                    text = stringResource(R.string.dict_err_offline),
                                    fontSize = 12.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                            }
                            if (!loadError.isNullOrBlank()) {
                                Text(
                                    text = loadError,
                                    fontSize = 12.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }

        toast?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 60.dp, start = 20.dp, end = 20.dp),
            ) {
                BookdockToastBanner(message = message, onDismiss = { toast = null })
            }
        }
    }

    draft?.let { current ->
        DictionaryRuleEditorSheet(
            store = store,
            serverGateway = serverGateway,
            item = current.item,
            onSaved = {
                draft = null
                bump()
            },
            onDismiss = { draft = null },
        )
    }

    deleting?.let { target ->
        BookdockDialog(
            onDismissRequest = { deleting = null },
            title = stringResource(R.string.dict_delete_title),
            message = target.name,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { deleting = null },
                trailingText = stringResource(R.string.action_delete),
                onTrailingClick = {
                    deleting = null
                    perform { store.remove(target) }
                },
                trailingDestructive = true,
            )
        }
    }

    error?.let { message ->
        BookdockDialog(
            onDismissRequest = { error = null },
            title = stringResource(R.string.dict_action_failed),
            message = message,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { error = null },
                trailingText = stringResource(R.string.action_retry),
                onTrailingClick = {
                    error = null
                    perform { store.load() }
                },
            )
        }
    }
}

private fun readBytesCapped(context: Context, uri: Uri, maxBytes: Int): ByteArray {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(maxBytes + 1)
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n <= 0) break
            total += n
        }
        if (total > maxBytes) throw DictionaryFailure.TooLarge()
        return buffer.copyOf(total)
    } ?: throw DictionaryFailure.Invalid("cannot open file")
}

private fun copyUriToStaging(context: Context, uri: Uri, stagingDir: File): File {
    var displayName: String? = null
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            displayName = cursor.getString(0)
        }
    }
    val safeName = displayName?.takeIf { it.isNotBlank() } ?: throw DictionaryFailure.Invalid("missing filename")
    val target = File(stagingDir, safeName)
    if (target.parentFile?.canonicalPath != stagingDir.canonicalPath) {
        throw DictionaryFailure.Invalid("invalid filename")
    }
    context.contentResolver.openInputStream(uri)?.use { input ->
        target.outputStream().use { out ->
            input.copyTo(out)
        }
    } ?: throw DictionaryFailure.Invalid("cannot open file")
    return target
}

private fun shareFiles(context: Context, export: DictionaryExport, exportTempRoot: File) {
    if (export.files.isEmpty()) return
    val authority = "${context.packageName}.note-exports"
    val uris = ArrayList<Uri>(export.files.size)
    export.files.forEach { file ->
        val shareable = if (file.canonicalPath.startsWith(exportTempRoot.canonicalPath)) {
            file
        } else {
            val copyDir = File(exportTempRoot, "share-${UUID.randomUUID()}").apply { mkdirs() }
            file.copyTo(File(copyDir, file.name), overwrite = true)
        }
        uris += FileProvider.getUriForFile(context, authority, shareable)
    }
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uris[0])
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    val chooser = Intent.createChooser(intent, context.getString(R.string.dict_export)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}
