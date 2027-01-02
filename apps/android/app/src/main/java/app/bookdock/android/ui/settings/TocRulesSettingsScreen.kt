package app.bookdock.android.ui.settings

import app.bookdock.android.ui.loadFailureMessage
import app.bookdock.android.ui.components.BookdockLoadFailure
import app.bookdock.android.ui.components.BookdockDelayedLoading
import android.content.ClipData
import android.content.Intent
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.ResourceOrderDraft
import app.bookdock.android.data.device.DeviceTocPattern
import app.bookdock.android.data.device.DeviceTocRule
import app.bookdock.android.data.device.DeviceTxtChapter
import app.bookdock.android.data.device.InstanceTocRule
import app.bookdock.android.data.device.ReadingRuleValidationException
import app.bookdock.android.data.device.ReadingRulesStore
import app.bookdock.android.data.device.RuleResource
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSecondaryButton
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwipeAction
import app.bookdock.android.ui.components.BookdockSwipeActionRow
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.BookdockTextField
import app.bookdock.android.ui.components.BookdockToastBanner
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
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private data class TocRuleDisplayItem(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val patterns: List<DeviceTocPattern>,
    val isDevice: Boolean,
    val mine: Boolean,
    val availability: String?,
    val builtIn: Boolean = false,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TocRulesSettingsScreen(
    store: ReadingRulesStore,
    orderSync: ReadingOrderSync,
    account: ServerAccount?,
    serverProvider: () -> BookDockServer?,
    isOwner: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val orderScope = account?.scopeKey ?: "device"
    val orderKey = remember(orderScope) { ReadingOrderSync.key(orderScope, RuleResource.TOC.wire) }
    val orderErrors by orderSync.errors.collectAsState()
    val orderDraft = remember { ResourceOrderDraft() }
    var orderDraftTick by remember { mutableIntStateOf(0) }

    var revision by remember { mutableIntStateOf(0) }
    val cachedRules = remember(account) { account?.let { store.cachedTocRules(it) } }
    var remoteRules by remember(account) { mutableStateOf(cachedRules.orEmpty()) }
    var resolved by remember(account) { mutableStateOf(account == null || cachedRules != null) }
    val errorContext = LocalContext.current
    var readError by remember(account) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var menuExpanded by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<TocRuleDisplayItem?>(null) }
    var showCreateEditor by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<TocRuleDisplayItem?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val uploadedMsg = stringResource(R.string.toc_rule_uploaded)
    val restoredMsg = stringResource(R.string.toc_rule_restored_fmt)
    val importedMsg = stringResource(R.string.toc_rule_imported)
    val opFailedMsg = stringResource(R.string.toc_rule_operation_failed)
    val tooLargeMsg = stringResource(R.string.toc_rule_file_too_large)
    val invalidFileMsg = stringResource(R.string.toc_rule_file_invalid)
    val shareExportTitle = stringResource(R.string.toc_rule_export)

    fun shareRuleFile(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, shareExportTitle))
    }

    suspend fun refreshRemote() {
        val server = serverProvider() ?: return
        val currentAccount = account ?: return
        readError = null
        try {
            val fetched = server.tocRules()
            if (serverProvider() === server && server.account == currentAccount) {
                store.saveCatalogJson(
                    RuleResource.TOC,
                    currentAccount,
                    JSONArray().apply { fetched.forEach { put(it.toJson()) } },
                )
                resolved = true
                remoteRules = fetched
            }
        } catch (e: ServerException) {
            if (serverProvider() !== server || server.account != currentAccount) return
            if (e.deniesAccess || e.isPermissionOrMissing) {
                resolved = false
                store.clearCatalogCache(RuleResource.TOC, currentAccount)
                remoteRules = emptyList()
            }
            if (!resolved) readError = errorContext.loadFailureMessage(e)
        } catch (e: Exception) {
            if (!resolved && serverProvider() === server && server.account == currentAccount) {
                readError = errorContext.loadFailureMessage(e)
            }
        }
    }

    LaunchedEffect(account) {
        orderDraft.clear()
        selection = emptySet()
        isEditing = false
        if (account != null) {
            val server = serverProvider()
            if (server != null) {
                orderSync.resumeIfDue(orderKey, immediately = false) { ids ->
                    val updated = server.reorderTocRules(ids)
                    store.saveCatalogJson(
                        RuleResource.TOC,
                        account,
                        JSONArray().apply { updated.forEach { put(it.toJson()) } },
                    )
                }
            }
            refreshRemote()
        }
    }

    DisposableEffect(Unit) {
        onDispose { orderDraft.clear() }
    }

    val deviceRulesSnapshot = remember(revision) { store.seededDeviceRules() }
    val rawItems = remember(deviceRulesSnapshot, remoteRules, account, orderDraftTick) {
        val localDeduped = ReadingRulesStore.deduplicatedLocalToc(deviceRulesSnapshot.toc, remoteRules)
        val localItems = localDeduped.map {
            TocRuleDisplayItem(
                id = it.id,
                name = it.name,
                enabled = it.enabled,
                patterns = it.patterns,
                isDevice = true,
                mine = true,
                availability = null,
                builtIn = it.seedKey != null,
            )
        }
        val remoteItems = remoteRules.map {
            TocRuleDisplayItem(
                id = it.id,
                name = it.name,
                enabled = it.enabled,
                patterns = it.patterns,
                isDevice = false,
                mine = it.mine,
                availability = if (it.builtIn) null else it.availability,
                builtIn = it.builtIn,
            )
        }
        val merged = ReadingRulesStore.mergedRules(
            device = localItems,
            accountRules = remoteItems,
            uploads = deviceRulesSnapshot.uploadedToc,
            account = account,
            idOf = { it.id },
        )
        store.orderedRules(merged, RuleResource.TOC, account, orderSync) { it.id }
    }
    val items = orderDraft.arranged(rawItems, orderScope) { it.id }

    val selectableIds = remember(items) { items.filter { it.mine }.map { it.id }.toSet() }
    val deletableIds = selectableIds

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            errorMessage = null
            try {
                val envelope = store.readRuleTransferFile(uri)
                val server = serverProvider()
                if (server != null && account != null) {
                    server.importTocRules(envelope)
                    refreshRemote()
                } else {
                    withContext(Dispatchers.IO) { store.importDeviceRules(RuleResource.TOC, envelope) }
                    revision += 1
                }
                message = importedMsg
            } catch (_: ReadingRuleValidationException.TooLarge) {
                errorMessage = tooLargeMsg
            } catch (_: ReadingRuleValidationException.InvalidInput) {
                errorMessage = invalidFileMsg
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    fun finishOrdering() {
        val nextIds = orderDraft.finish(rawItems.map { it.id }, orderScope) ?: return
        orderDraftTick += 1
        val currentAccount = account
        if (currentAccount == null) {
            val rank = nextIds.withIndex().associate { it.value to it.index }
            scope.launch {
                withContext(Dispatchers.IO) {
                    store.editDeviceRules { current ->
                        current.copy(toc = current.toc.sortedBy { rank[it.id] ?: Int.MAX_VALUE })
                    }
                }
                revision += 1
            }
            return
        }
        val remoteIdSet = items.filterNot { it.isDevice }.map { it.id }.toSet()
        val hasDevice = items.any { it.isDevice }
        if (hasDevice) {
            store.saveOrder(nextIds, RuleResource.TOC, currentAccount)
        } else {
            store.saveOrder(null, RuleResource.TOC, currentAccount)
        }
        val remoteOrder = nextIds.filter { it in remoteIdSet }
        val server = serverProvider()
        if (server != null && remoteOrder.isNotEmpty()) {
            orderSync.enqueue(remoteOrder, orderKey) { ids ->
                val updated = server.reorderTocRules(ids)
                store.saveCatalogJson(
                    RuleResource.TOC,
                    currentAccount,
                    JSONArray().apply { updated.forEach { put(it.toJson()) } },
                )
            }
        }
    }

    fun exportRules(selectedIds: Set<String>?) {
        scope.launch {
            busy = true
            errorMessage = null
            try {
                val targetItems = items.filter { selectedIds == null || it.id in selectedIds }
                val file = withContext(Dispatchers.IO) {
                    if (targetItems.all { it.isDevice }) {
                        store.exportDeviceRules(RuleResource.TOC, selectedIds)
                    } else {
                        val entries = JSONArray()
                        targetItems.forEach { rule ->
                            entries.put(
                                JSONObject()
                                    .put("name", rule.name)
                                    .put("enabled", rule.enabled)
                                    .put("patterns", JSONArray().apply { rule.patterns.forEach { put(it.toJson()) } }),
                            )
                        }
                        val envelope = JSONObject()
                            .put("kind", ReadingRulesStore.TOC_TRANSFER_KIND)
                            .put("formatVersion", ReadingRulesStore.TRANSFER_FORMAT_VERSION)
                            .put("rules", entries)
                        val outDir = File(context.cacheDir, "rule-exports").apply { mkdirs() }
                        val outFile = File(outDir, "toc-rules.json")
                        outFile.writeText(envelope.toString(2), Charsets.UTF_8)
                        outFile
                    }
                }
                shareRuleFile(file)
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    fun deleteRules(ids: Set<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            busy = true
            errorMessage = null
            try {
                val byId = items.associateBy { it.id }
                val deviceIds = ids.filter { byId[it]?.isDevice == true }.toSet()
                val remoteIds = ids.filter { byId[it]?.isDevice == false && byId[it]?.mine == true }
                if (deviceIds.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        store.editDeviceRules { current ->
                            current.copy(toc = current.toc.filterNot { it.id in deviceIds })
                        }
                    }
                    revision += 1
                }
                val server = serverProvider()
                if (server != null && remoteIds.isNotEmpty()) {
                    if (remoteIds.size == 1) server.deleteTocRule(remoteIds.first())
                    else server.batchDeleteTocRules(remoteIds)
                    refreshRemote()
                }
                selection = selection - ids
                if (isEditing && selection.isEmpty()) isEditing = false
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    fun toggleRule(item: TocRuleDisplayItem, enabled: Boolean) {
        if (!item.mine) return
        scope.launch {
            busy = true
            errorMessage = null
            try {
                if (item.isDevice) {
                    withContext(Dispatchers.IO) {
                        store.editDeviceRules { current ->
                            current.copy(
                                toc = current.toc.map {
                                    if (it.id == item.id) it.copy(enabled = enabled) else it
                                },
                            )
                        }
                    }
                    revision += 1
                } else {
                    val server = serverProvider() ?: return@launch
                    server.updateTocRule(item.id, JSONObject().put("enabled", enabled))
                    refreshRemote()
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    fun uploadDeviceRule(item: TocRuleDisplayItem) {
        val server = serverProvider() ?: return
        val currentAccount = account ?: return
        scope.launch {
            busy = true
            errorMessage = null
            try {
                val created = server.createTocRule(
                    name = item.name,
                    patterns = item.patterns,
                    enabled = item.enabled,
                    deviceRuleId = item.id,
                )
                withContext(Dispatchers.IO) {
                    store.rememberUpload(
                        localId = item.id,
                        reference = app.bookdock.android.data.device.AccountReadingResourceRef(
                            instance = currentAccount.instanceUrl,
                            userId = currentAccount.userId,
                            id = created.id,
                        ),
                        resource = RuleResource.TOC,
                        account = currentAccount,
                    )
                }
                revision += 1
                refreshRemote()
                message = uploadedMsg
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    fun restoreBuiltIn() {
        scope.launch {
            busy = true
            errorMessage = null
            try {
                val server = serverProvider()
                if (server != null && account != null) {
                    val before = remoteRules.size
                    val after = server.seedTocRules()
                    remoteRules = after
                    store.saveCatalogJson(
                        RuleResource.TOC,
                        account,
                        JSONArray().apply { after.forEach { put(it.toJson()) } },
                    )
                    val added = (after.size - before).coerceAtLeast(0)
                    message = restoredMsg.format(added)
                } else {
                    val added = withContext(Dispatchers.IO) { store.restoreBuiltInDeviceTocRules() }
                    revision += 1
                    message = restoredMsg.format(added)
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.action_back),
                        tint = colors.ink,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = stringResource(R.string.tab_settings),
                        fontSize = 15.sp,
                        color = colors.ink,
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.toc_rules_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Spacer(modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp).padding(end = 4.dp),
                            strokeWidth = 2.dp,
                            color = colors.inkSecondary,
                        )
                    }
                    if (isEditing) {
                        ResourceOrderEditButton(
                            isEditing = true,
                            enabled = !busy,
                            onToggle = {
                                finishOrdering()
                                selection = emptySet()
                                isEditing = false
                            },
                        )
                    } else {
                        BookdockIconButton(
                            icon = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.toc_rule_new),
                            enabled = !busy,
                            onClick = { showCreateEditor = true },
                        )
                        Box {
                            BookdockIconButton(
                                icon = Icons.Outlined.MoreHoriz,
                                contentDescription = stringResource(R.string.more_actions),
                                enabled = !busy,
                                onClick = { menuExpanded = true },
                            )
                            BookdockPopupMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                if (items.isNotEmpty()) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.resource_edit),
                                        leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                        onClick = {
                                            menuExpanded = false
                                            isEditing = true
                                        },
                                    )
                                    BookdockMenuDivider()
                                }
                                BookdockMenuItem(
                                    text = stringResource(R.string.toc_rule_import),
                                    leadingIcon = { Icon(Icons.Outlined.Download, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        importLauncher.launch(arrayOf("application/json", "*/*"))
                                    },
                                )
                                BookdockMenuItem(
                                    text = stringResource(R.string.toc_rule_export),
                                    enabled = items.isNotEmpty(),
                                    leadingIcon = { Icon(Icons.Outlined.IosShare, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        exportRules(null)
                                    },
                                )
                                BookdockMenuDivider()
                                BookdockMenuItem(
                                    text = stringResource(R.string.toc_rule_restore_builtin),
                                    leadingIcon = { Icon(Icons.Outlined.Restore, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        restoreBuiltIn()
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                orderErrors[orderKey]?.let { orderErr ->
                    val server = serverProvider()
                    if (server != null && account != null) {
                        ResourceOrderRetryBanner(
                            errorMessage = orderErr,
                            onRetry = {
                                orderSync.retry(orderKey) { ids ->
                                    val updated = server.reorderTocRules(ids)
                                    store.saveCatalogJson(
                                        RuleResource.TOC,
                                        account,
                                        JSONArray().apply { updated.forEach { put(it.toJson()) } },
                                    )
                                }
                            },
                        )
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage ?: "",
                        fontSize = 13.sp,
                        color = colors.destructive,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                if (readError != null && !resolved) {
                    BookdockLoadFailure(readError.orEmpty()) { scope.launch { refreshRemote() } }
                }
                if (!resolved && items.isEmpty()) {
                    if (readError == null) BookdockDelayedLoading {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.inkSecondary)
                        }
                    }
                } else if (items.isEmpty()) {
                    BookdockGroupedCard {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.toc_rules_empty),
                                fontSize = 14.5.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                } else if (isEditing) {
                    ReorderableResourceCard(
                        items = items,
                        keyOf = { it.id },
                        scrollState = scrollState,
                        onMove = { from, to ->
                            orderDraft.move(items.map { it.id }, from, to, orderScope)
                            orderDraftTick += 1
                        },
                    ) { item, _, dragHandleModifier ->
                        val isSelected = item.id in selection
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable(role = Role.Checkbox) {
                                    selection = if (isSelected) selection - item.id else selection + item.id
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.Circle,
                                contentDescription = null,
                                tint = if (isSelected) colors.ink else colors.inkTertiary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = item.name,
                                    fontSize = 15.sp,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = stringResource(R.string.toc_rule_levels_fmt, item.patterns.size),
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                    )
                                    if (!item.mine || item.availability == "instance") {
                                        Text(
                                            text = stringResource(R.string.reader_font_instance_shared),
                                            fontSize = 11.5.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                }
                            }
                            ResourceDragHandle(modifier = dragHandleModifier)
                        }
                    }
                } else {
                    val deleteLabel = stringResource(R.string.action_delete)
                    BookdockGroupedCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            items.forEachIndexed { index, item ->
                                if (index > 0) BookdockInsetDivider(startIndent = 16.dp)
                                var rowMenuExpanded by remember(item.id) { mutableStateOf(false) }
                                val canUpload = item.isDevice && account != null
                                val hasRowMenu = item.mine || canUpload
                                val anchorKey = "toc:${item.id}"
                                val rowBounds = remember(item.id) { ContextMenuAnchorBounds() }
                                val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                                val tocRowBody: @Composable () -> Unit = {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 54.dp)
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = item.name,
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = colors.ink,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (!item.mine || item.availability == "instance") {
                                                    Text(
                                                        text = stringResource(R.string.reader_font_instance_shared),
                                                        fontSize = 11.sp,
                                                        color = colors.inkSecondary,
                                                        modifier = Modifier
                                                            .clip(CircleShape)
                                                            .background(colors.surfaceMuted)
                                                            .padding(horizontal = 6.dp, vertical = 1.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = stringResource(R.string.toc_rule_levels_fmt, item.patterns.size),
                                                fontSize = 12.sp,
                                                color = colors.inkSecondary,
                                            )
                                        }
                                        BookdockSwitch(
                                            checked = item.enabled,
                                            onCheckedChange = { checked -> toggleRule(item, checked) },
                                            enabled = item.mine && !busy,
                                        )
                                    }
                                }
                                BookdockSwipeActionRow(
                                    leadingAction = if (canUpload) {
                                        BookdockSwipeAction(
                                            label = stringResource(R.string.upload_book_to_server),
                                            icon = Icons.Outlined.CloudUpload,
                                            background = colors.ink,
                                            contentColor = colors.surface,
                                            onClick = { uploadDeviceRule(item) },
                                        )
                                    } else null,
                                    trailingAction = if (item.mine) {
                                        BookdockSwipeAction(
                                            label = deleteLabel,
                                            background = colors.destructive,
                                            onClick = { pendingDelete = item },
                                        )
                                    } else null,
                                    enabled = !busy,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .alpha(if (isLifted) 0f else 1f)
                                            .contextMenuAnchor(rowBounds)
                                            .combinedClickable(
                                                enabled = hasRowMenu && !busy,
                                                role = Role.Button,
                                                onClick = { if (item.mine) editingRule = item },
                                                onLongClick = {
                                                    if (!hasRowMenu) return@combinedClickable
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
                                                                        tocRowBody()
                                                                    }
                                                                },
                                                                menuContent = { _, runAfterDismiss ->
                                                                    if (item.mine) {
                                                                        BookdockMenuItem(
                                                                            text = stringResource(R.string.resource_edit),
                                                                            onClick = { runAfterDismiss { editingRule = item } },
                                                                        )
                                                                    }
                                                                    if (canUpload) {
                                                                        BookdockMenuItem(
                                                                            text = stringResource(R.string.upload_book_to_server),
                                                                            leadingIcon = {
                                                                                Icon(Icons.Outlined.CloudUpload, null, tint = colors.ink, modifier = Modifier.size(18.dp))
                                                                            },
                                                                            onClick = { runAfterDismiss { uploadDeviceRule(item) } },
                                                                        )
                                                                    }
                                                                    if (item.mine) {
                                                                        if (canUpload) BookdockMenuDivider()
                                                                        BookdockMenuItem(
                                                                            text = deleteLabel,
                                                                            destructive = true,
                                                                            onClick = { runAfterDismiss { pendingDelete = item } },
                                                                        )
                                                                    }
                                                                },
                                                            ),
                                                        )
                                                    } else {
                                                        rowMenuExpanded = true
                                                    }
                                                },
                                            ),
                                    ) {
                                        tocRowBody()
                                        BookdockPopupMenu(
                                            expanded = rowMenuExpanded,
                                            onDismissRequest = { rowMenuExpanded = false },
                                        ) {
                                            if (item.mine) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.resource_edit),
                                                    onClick = {
                                                        rowMenuExpanded = false
                                                        editingRule = item
                                                    },
                                                )
                                            }
                                            if (canUpload) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.upload_book_to_server),
                                                    leadingIcon = {
                                                        Icon(Icons.Outlined.CloudUpload, null, tint = colors.ink, modifier = Modifier.size(18.dp))
                                                    },
                                                    onClick = {
                                                        rowMenuExpanded = false
                                                        uploadDeviceRule(item)
                                                    },
                                                )
                                            }
                                            if (item.mine) {
                                                if (canUpload) BookdockMenuDivider()
                                                BookdockMenuItem(
                                                    text = deleteLabel,
                                                    destructive = true,
                                                    onClick = {
                                                        rowMenuExpanded = false
                                                        pendingDelete = item
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }

            if (isEditing) {
                ResourceSelectionBar(
                    selection = selection,
                    onSelectionChange = { selection = it },
                    selectable = selectableIds,
                    deletable = deletableIds,
                    deleteMessage = { ids -> resources.getString(R.string.toc_rule_batch_delete_msg_fmt, ids.size) },
                    onExport = { ids -> exportRules(ids) },
                    onDelete = { ids -> deleteRules(ids) },
                    modifier = Modifier.navigationBarsPadding(),
                )
            }
        }

        message?.let { text ->
            LaunchedEffect(text) {
                kotlinx.coroutines.delay(2400L)
                message = null
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 60.dp),
            ) {
                BookdockToastBanner(message = text, onDismiss = { message = null })
            }
        }
    }

    pendingDelete?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.toc_rule_delete_title),
            message = target.name,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { pendingDelete = null },
                trailingText = stringResource(R.string.action_delete),
                onTrailingClick = {
                    val id = target.id
                    pendingDelete = null
                    deleteRules(setOf(id))
                },
                trailingDestructive = true,
            )
        }
    }

    if (showCreateEditor) {
        TocRuleEditorSheet(
            initialName = "",
            initialPatterns = listOf(DeviceTocPattern(level = 1, regex = "")),
            allowBookCustomOnly = false,
            initialAvailability = if (account != null && isOwner) "user" else null,
            onDismiss = { showCreateEditor = false },
            onSave = { name, patterns, _, availability ->
                val trimmed = name?.trim().orEmpty()
                val server = serverProvider()
                if (server != null && account != null) {
                    server.createTocRule(
                        name = trimmed,
                        patterns = patterns,
                        enabled = true,
                        availability = availability,
                    )
                    refreshRemote()
                } else {
                    withContext(Dispatchers.IO) {
                        store.editDeviceRules { current ->
                            current.copy(
                                toc = current.toc + DeviceTocRule(
                                    id = UUID.randomUUID().toString(),
                                    name = trimmed,
                                    enabled = true,
                                    patterns = patterns,
                                ),
                            )
                        }
                    }
                    revision += 1
                }
            },
        )
    }

    editingRule?.let { target ->
        TocRuleEditorSheet(
            initialName = target.name,
            initialPatterns = target.patterns,
            allowBookCustomOnly = false,
            initialAvailability = if (!target.isDevice && !target.builtIn && isOwner) target.availability else null,
            onDismiss = { editingRule = null },
            onSave = { name, patterns, _, availability ->
                val trimmed = name?.trim().orEmpty()
                if (target.isDevice) {
                    withContext(Dispatchers.IO) {
                        store.editDeviceRules { current ->
                            current.copy(
                                toc = current.toc.map {
                                    if (it.id == target.id) it.copy(name = trimmed, patterns = patterns, seedKey = null) else it
                                },
                            )
                        }
                    }
                    revision += 1
                } else {
                    val server = serverProvider() ?: throw ReadingRuleValidationException.Unavailable()
                    val fields = JSONObject()
                        .put("name", trimmed)
                        .put("patterns", JSONArray().apply { patterns.forEach { put(it.toJson()) } })
                        .apply { if (availability != null) put("availability", availability) }
                    server.updateTocRule(target.id, fields)
                    refreshRemote()
                }
            },
        )
    }
}

private data class TocPatternDraft(
    val regex: String,
    val replacement: String = "",
    val enabled: Boolean = true,
)

/**
 * Reusable multi-level TOC regex editor sheet mirroring iOS `TocRuleEditorSheet`.
 * Used by both [TocRulesSettingsScreen] and `BookTocRebuildSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TocRuleEditorSheet(
    initialName: String = "",
    initialPatterns: List<DeviceTocPattern>,
    allowBookCustomOnly: Boolean,
    reusableRuleTitle: String = stringResource(R.string.toc_rule_save_global),
    initialAvailability: String? = null,
    onDismiss: () -> Unit,
    onTestPatterns: (suspend (List<DeviceTocPattern>) -> List<DeviceTxtChapter>)? = null,
    onSave: suspend (name: String?, patterns: List<DeviceTocPattern>, saveAsGlobal: Boolean, availability: String?) -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val nameRequiredMsg = stringResource(R.string.toc_rule_name_required)
    val regexEmptyFmt = stringResource(R.string.toc_rule_regex_empty_fmt)
    val regexInvalidFmt = stringResource(R.string.toc_rule_regex_invalid_fmt)
    val opFailedMsg = stringResource(R.string.toc_rule_operation_failed)

    var name by remember { mutableStateOf(initialName) }
    var saveAsGlobal by remember { mutableStateOf(!allowBookCustomOnly) }
    var availability by remember { mutableStateOf(initialAvailability ?: "user") }
    var drafts by remember {
        val seeded = initialPatterns.ifEmpty { listOf(DeviceTocPattern(level = 1, regex = "")) }
        mutableStateOf(seeded.map { TocPatternDraft(it.regex, it.replacement.orEmpty(), it.enabled) })
    }
    var testing by remember { mutableStateOf(false) }
    var previewChapters by remember { mutableStateOf<List<DeviceTxtChapter>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val needsName = !allowBookCustomOnly || saveAsGlobal
    val canSave = (!needsName || name.trim().isNotEmpty()) && drafts.isNotEmpty() && !saving

    fun buildValidatedPatterns(): List<DeviceTocPattern>? {
        val result = mutableListOf<DeviceTocPattern>()
        drafts.forEachIndexed { index, draft ->
            val trimmed = draft.regex.trim()
            if (trimmed.isEmpty()) {
                errorMessage = regexEmptyFmt.format(index + 1)
                return null
            }
            if (!ReadingRulesStore.isValidRegex(trimmed)) {
                errorMessage = regexInvalidFmt.format(index + 1)
                return null
            }
            result.add(
                DeviceTocPattern(
                    level = index + 1,
                    regex = trimmed,
                    replacement = draft.replacement.trim().ifEmpty { null },
                    enabled = draft.enabled,
                ),
            )
        }
        return result
    }

    BookdockSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(CircleShape)
                        .clickable(enabled = !saving, role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Text(
                    text = stringResource(
                        when {
                            allowBookCustomOnly -> R.string.toc_rule_custom_label
                            initialName.isBlank() -> R.string.toc_rule_new
                            else -> R.string.toc_rule_edit
                        },
                    ),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSave) colors.ink else colors.inkTertiary,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(CircleShape)
                        .clickable(enabled = canSave, role = Role.Button) {
                            errorMessage = null
                            if (needsName && name.trim().isEmpty()) {
                                errorMessage = nameRequiredMsg
                                return@clickable
                            }
                            val patterns = buildValidatedPatterns() ?: return@clickable
                            scope.launch {
                                saving = true
                                try {
                                    onSave(
                                        if (needsName) name.trim() else null,
                                        patterns,
                                        saveAsGlobal,
                                        if (needsName && initialAvailability != null) availability else null,
                                    )
                                    onDismiss()
                                } catch (e: Exception) {
                                    errorMessage = e.message ?: opFailedMsg
                                } finally {
                                    saving = false
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (allowBookCustomOnly) {
                    BookdockSegmentedControl(
                        options = listOf(
                            stringResource(R.string.toc_rule_book_only),
                            reusableRuleTitle,
                        ),
                        selectedIndex = if (saveAsGlobal) 1 else 0,
                        onSelect = { saveAsGlobal = it == 1 },
                    )
                }

                if (needsName) {
                    BookdockGroupedCard {
                        BookdockTextField(
                            value = name,
                            onValueChange = { name = it },
                            placeholder = stringResource(R.string.toc_rule_name),
                            singleLine = true,
                            bordered = false,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }

                drafts.forEachIndexed { index, draft ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.toc_rule_level_fmt, index + 1),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                            )
                            if (drafts.size > 1) {
                                Text(
                                    text = stringResource(R.string.toc_rule_remove_level),
                                    fontSize = 12.5.sp,
                                    color = colors.destructive,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) {
                                            drafts = drafts.toMutableList().apply { removeAt(index) }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        BookdockGroupedCard {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                BookdockTextField(
                                    value = draft.regex,
                                    onValueChange = { next ->
                                        drafts = drafts.toMutableList().apply {
                                            this[index] = draft.copy(regex = next)
                                        }
                                    },
                                    placeholder = stringResource(R.string.toc_rule_regex),
                                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.5.sp, lineHeight = 20.sp),
                                    bordered = false,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                                BookdockInsetDivider(startIndent = 16.dp)
                                BookdockTextField(
                                    value = draft.replacement,
                                    onValueChange = { next ->
                                        drafts = drafts.toMutableList().apply {
                                            this[index] = draft.copy(replacement = next)
                                        }
                                    },
                                    placeholder = stringResource(R.string.toc_rule_replacement_template),
                                    singleLine = true,
                                    bordered = false,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                                BookdockInsetDivider(startIndent = 16.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 46.dp)
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.toc_rule_enable_level),
                                        fontSize = 15.sp,
                                        color = colors.ink,
                                    )
                                    BookdockSwitch(
                                        checked = draft.enabled,
                                        onCheckedChange = { checked ->
                                            drafts = drafts.toMutableList().apply {
                                                this[index] = draft.copy(enabled = checked)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                BookdockSecondaryButton(
                    onClick = { drafts = drafts + TocPatternDraft(regex = "") },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.toc_rule_add_level),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (onTestPatterns != null) {
                    BookdockSecondaryButton(
                        onClick = {
                            errorMessage = null
                            val patterns = buildValidatedPatterns() ?: return@BookdockSecondaryButton
                            scope.launch {
                                testing = true
                                try {
                                    previewChapters = onTestPatterns(patterns)
                                } catch (e: Exception) {
                                    errorMessage = e.message ?: opFailedMsg
                                } finally {
                                    testing = false
                                }
                            }
                        },
                        enabled = !testing,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(
                                text = stringResource(R.string.toc_rule_test_match),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    previewChapters?.let { chapters ->
                        BookdockGroupedCard {
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                if (chapters.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.toc_rule_no_preview_short),
                                        fontSize = 13.5.sp,
                                        color = colors.inkSecondary,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                } else {
                                    chapters.take(50).forEachIndexed { idx, ch ->
                                        if (idx > 0) BookdockInsetDivider(startIndent = 16.dp)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = ch.title,
                                                fontSize = 14.sp,
                                                color = colors.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(start = ((ch.level - 1).coerceAtLeast(0) * 14).dp),
                                            )
                                            ch.wordCount?.let { wc ->
                                                Text(
                                                    text = stringResource(R.string.toc_rebuild_word_count_fmt, wc),
                                                    fontSize = 12.sp,
                                                    color = colors.inkSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (needsName && initialAvailability != null) {
                    ResourceSharingSection(
                        isShared = availability == "instance",
                        onCheckedChange = { shared -> availability = if (shared) "instance" else "user" },
                    )
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage ?: "",
                        fontSize = 13.sp,
                        color = colors.destructive,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
