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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.UnfoldMore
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.ResourceOrderDraft
import app.bookdock.android.data.device.AccountReadingResourceRef
import app.bookdock.android.data.device.ReaderReplacementRule
import app.bookdock.android.data.device.ReadingRuleValidationException
import app.bookdock.android.data.device.ReadingRulesStore
import app.bookdock.android.data.device.RuleResource
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.ReaderSelectionEvent
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class ReplacementRuleScope {
    POINT,
    BOOK,
    GLOBAL,
}

data class ReplacementRuleDraft(
    val scope: ReplacementRuleScope,
    val name: String?,
    val group: String?,
    val pattern: String,
    val replacement: String?,
    val isRegex: Boolean,
    val applyTo: String,
    val enabled: Boolean,
    val availability: String?,
)

enum class ReplacementBadgeTone {
    NEUTRAL,
    EMPHASIS,
    DANGER,
}

@Composable
fun ReplacementRuleBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: ReplacementBadgeTone = ReplacementBadgeTone.NEUTRAL,
) {
    val colors = BookdockTheme.colors
    val fg = when (tone) {
        ReplacementBadgeTone.NEUTRAL -> colors.inkSecondary
        ReplacementBadgeTone.EMPHASIS -> colors.ink
        ReplacementBadgeTone.DANGER -> colors.destructive
    }
    val bg = when (tone) {
        ReplacementBadgeTone.NEUTRAL -> colors.surfaceMuted
        ReplacementBadgeTone.EMPHASIS -> colors.ink.copy(alpha = 0.12f)
        ReplacementBadgeTone.DANGER -> colors.destructive.copy(alpha = 0.14f)
    }
    Text(
        text = text,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        fontWeight = FontWeight.Medium,
        color = fg,
        maxLines = 1,
        style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
    )
}

@Composable
fun ReplacementRuleMatchPreview(
    original: String,
    replacement: String?,
    effective: Boolean,
    modifier: Modifier = Modifier,
    monospaced: Boolean = false,
) {
    val colors = BookdockTheme.colors
    val trimmed = replacement?.trim().orEmpty()
    val fontFamily = if (monospaced) FontFamily.Monospace else FontFamily.Default
    val pillShape = RoundedCornerShape(5.dp)
    val pillTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = original,
            fontSize = 11.5.sp,
            lineHeight = 14.sp,
            fontFamily = fontFamily,
            style = pillTextStyle,
            color = if (trimmed.isEmpty()) colors.inkSecondary else colors.ink,
            textDecoration = if (trimmed.isEmpty()) TextDecoration.LineThrough else TextDecoration.None,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(pillShape)
                .background(colors.surfaceMuted)
                .padding(horizontal = 5.dp, vertical = 1.5.dp),
        )
        if (trimmed.isNotEmpty()) {
            Text(
                text = "→",
                fontSize = 11.sp,
                lineHeight = 14.sp,
                style = pillTextStyle,
                color = colors.inkSecondary,
            )
            val green = Color(0xFF16A34A)
            Text(
                text = trimmed,
                fontSize = 11.5.sp,
                lineHeight = 14.sp,
                fontFamily = fontFamily,
                fontWeight = FontWeight.Medium,
                style = pillTextStyle,
                color = if (effective) green else colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(pillShape)
                    .background(if (effective) green.copy(alpha = 0.14f) else colors.surfaceMuted)
                    .padding(horizontal = 5.dp, vertical = 1.5.dp),
            )
        }
    }
}

private data class ReplacementDisplayItem(
    val rule: ReaderReplacementRule,
    val isDevice: Boolean,
) {
    val id: String get() = rule.id
    val mine: Boolean get() = rule.mine ?: true
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReplacementsSettingsScreen(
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
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val orderScope = account?.scopeKey ?: "device"
    val orderKey = remember(orderScope) { ReadingOrderSync.key(orderScope, RuleResource.REPLACEMENTS.wire) }
    val orderErrors by orderSync.errors.collectAsState()
    val orderDraft = remember { ResourceOrderDraft() }
    var orderDraftTick by remember { mutableIntStateOf(0) }

    var revision by remember { mutableIntStateOf(0) }
    val cachedRules = remember(account) { account?.let { store.cachedGlobalReplacements(it) } }
    var remoteRules by remember(account) { mutableStateOf(cachedRules.orEmpty()) }
    var resolved by remember(account) { mutableStateOf(account == null || cachedRules != null) }
    val errorContext = LocalContext.current
    var readError by remember(account) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<String>>(emptySet()) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showCreateEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<ReplacementDisplayItem?>(null) }
    var pendingDelete by remember { mutableStateOf<ReplacementDisplayItem?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val uploadedMsg = stringResource(R.string.toc_rule_uploaded)
    val importedMsg = stringResource(R.string.toc_rule_imported)
    val opFailedMsg = stringResource(R.string.toc_rule_operation_failed)
    val tooLargeMsg = stringResource(R.string.toc_rule_file_too_large)
    val invalidFileMsg = stringResource(R.string.toc_rule_file_invalid)
    val exportTitle = stringResource(R.string.toc_rule_export)

    fun shareFile(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, exportTitle))
    }

    suspend fun refreshRemote() {
        val server = serverProvider() ?: return
        val currentAccount = account ?: return
        readError = null
        try {
            val fetched = server.replacementRuleList(null)
            if (serverProvider() === server && server.account == currentAccount) {
                store.saveCatalogJson(
                    RuleResource.REPLACEMENTS,
                    currentAccount,
                    JSONArray().apply { fetched.forEach { put(it.toJson()) } },
                )
                resolved = true
                remoteRules = fetched.filter { it.matchType == "pattern" && it.bookId.isNullOrEmpty() }
            }
        } catch (e: ServerException) {
            if (serverProvider() !== server || server.account != currentAccount) return
            if (e.deniesAccess || e.isPermissionOrMissing) {
                resolved = false
                store.clearCatalogCache(RuleResource.REPLACEMENTS, currentAccount)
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
                    val updated = server.reorderReplacements(ids)
                    store.saveCatalogJson(
                        RuleResource.REPLACEMENTS,
                        account,
                        JSONArray().apply { updated.forEach { put(it.toJson()) } },
                    )
                }
            }
            refreshRemote()
        }
    }

    DisposableEffect(Unit) { onDispose { orderDraft.clear() } }

    val deviceSnapshot = remember(revision) { store.deviceRules() }
    val rawItems = remember(deviceSnapshot, remoteRules, account, orderDraftTick) {
        val localItems = deviceSnapshot.replacements
            .filter { it.matchType == "pattern" && it.bookId.isNullOrEmpty() }
            .map { ReplacementDisplayItem(it, isDevice = true) }
        val remoteItems = remoteRules.map { ReplacementDisplayItem(it, isDevice = false) }
        val merged = ReadingRulesStore.mergedRules(
            device = localItems,
            accountRules = remoteItems,
            uploads = deviceSnapshot.uploadedReplacements,
            account = account,
            idOf = { it.id },
        )
        store.orderedRules(merged, RuleResource.REPLACEMENTS, account, orderSync) { it.id }
    }
    val items = orderDraft.arranged(rawItems, orderScope) { it.id }
    val existingGroups = remember(items) {
        items.mapNotNull { it.rule.group?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .sorted()
    }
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
                    server.importReplacements(envelope)
                    refreshRemote()
                } else {
                    withContext(Dispatchers.IO) { store.importDeviceRules(RuleResource.REPLACEMENTS, envelope) }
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
                        current.copy(replacements = current.replacements.sortedBy { rank[it.id] ?: Int.MAX_VALUE })
                    }
                }
                revision += 1
            }
            return
        }
        val remoteIdSet = items.filterNot { it.isDevice }.map { it.id }.toSet()
        val hasDevice = items.any { it.isDevice }
        if (hasDevice) {
            store.saveOrder(nextIds, RuleResource.REPLACEMENTS, currentAccount)
        } else {
            store.saveOrder(null, RuleResource.REPLACEMENTS, currentAccount)
        }
        val remoteOrder = nextIds.filter { it in remoteIdSet }
        val server = serverProvider()
        if (server != null && remoteOrder.isNotEmpty()) {
            orderSync.enqueue(remoteOrder, orderKey) { ids ->
                val updated = server.reorderReplacements(ids)
                store.saveCatalogJson(
                    RuleResource.REPLACEMENTS,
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
                val target = items.filter { selectedIds == null || it.id in selectedIds }
                val file = withContext(Dispatchers.IO) {
                    if (target.all { it.isDevice }) {
                        store.exportDeviceRules(RuleResource.REPLACEMENTS, selectedIds)
                    } else {
                        val entries = JSONArray()
                        target.forEach { item ->
                            val r = item.rule
                            val pat = r.pattern ?: return@forEach
                            entries.put(
                                JSONObject()
                                    .put("pattern", pat)
                                    .put("replacement", r.replacement ?: JSONObject.NULL)
                                    .put("isRegex", r.isRegex)
                                    .put("applyTo", r.applyTo)
                                    .put("enabled", r.enabled)
                                    .put("name", r.name ?: JSONObject.NULL)
                                    .put("group", r.group ?: JSONObject.NULL),
                            )
                        }
                        val envelope = JSONObject()
                            .put("kind", ReadingRulesStore.REPLACEMENT_TRANSFER_KIND)
                            .put("formatVersion", ReadingRulesStore.TRANSFER_FORMAT_VERSION)
                            .put("rules", entries)
                        val outDir = File(context.cacheDir, "rule-exports").apply { mkdirs() }
                        File(outDir, "replacements.json").also { it.writeText(envelope.toString(2), Charsets.UTF_8) }
                    }
                }
                shareFile(file)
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
                            current.copy(replacements = current.replacements.filterNot { it.id in deviceIds })
                        }
                    }
                    revision += 1
                }
                val server = serverProvider()
                if (server != null && remoteIds.isNotEmpty()) {
                    if (remoteIds.size == 1) server.deleteReplacementRule(remoteIds.first())
                    else server.batchDeleteReplacements(remoteIds)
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

    fun toggleRule(item: ReplacementDisplayItem, enabled: Boolean) {
        if (!item.mine) return
        scope.launch {
            busy = true
            errorMessage = null
            try {
                if (item.isDevice) {
                    withContext(Dispatchers.IO) {
                        store.editDeviceRules { current ->
                            current.copy(
                                replacements = current.replacements.map {
                                    if (it.id == item.id) it.copy(enabled = enabled) else it
                                },
                            )
                        }
                    }
                    revision += 1
                } else {
                    val server = serverProvider() ?: return@launch
                    server.updateReplacementRule(item.id, JSONObject().put("enabled", enabled))
                    refreshRemote()
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    fun uploadDeviceRule(item: ReplacementDisplayItem) {
        val server = serverProvider() ?: return
        val currentAccount = account ?: return
        val r = item.rule
        scope.launch {
            busy = true
            errorMessage = null
            try {
                val fields = JSONObject()
                    .put("matchType", "pattern")
                    .put("pattern", r.pattern.orEmpty())
                    .put("replacement", r.replacement ?: JSONObject.NULL)
                    .put("isRegex", r.isRegex)
                    .put("applyTo", r.applyTo)
                    .put("enabled", r.enabled)
                    .put("name", r.name ?: JSONObject.NULL)
                    .put("group", r.group ?: JSONObject.NULL)
                    .put("deviceRuleId", r.id)
                val created = server.createReplacementRule(fields)
                withContext(Dispatchers.IO) {
                    store.rememberUpload(
                        localId = r.id,
                        reference = AccountReadingResourceRef(currentAccount.instanceUrl, currentAccount.userId, created.id),
                        resource = RuleResource.REPLACEMENTS,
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, stringResource(R.string.action_back), tint = colors.ink, modifier = Modifier.size(22.dp))
                    Text(stringResource(R.string.tab_settings), fontSize = 15.sp, color = colors.ink)
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(stringResource(R.string.replacements_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                Spacer(modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp).padding(end = 4.dp), strokeWidth = 2.dp, color = colors.inkSecondary)
                    }
                    if (items.isNotEmpty() || isEditing) {
                        ResourceOrderEditButton(
                            isEditing = isEditing,
                            enabled = !busy,
                            onToggle = {
                                if (isEditing) {
                                    finishOrdering()
                                    selection = emptySet()
                                    isEditing = false
                                } else {
                                    isEditing = true
                                }
                            },
                        )
                    }
                    if (!isEditing) {
                        BookdockIconButton(
                            icon = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.replacement_new),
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
                            BookdockPopupMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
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
                                    val updated = server.reorderReplacements(ids)
                                    store.saveCatalogJson(
                                        RuleResource.REPLACEMENTS,
                                        account,
                                        JSONArray().apply { updated.forEach { put(it.toJson()) } },
                                    )
                                }
                            },
                        )
                    }
                }

                if (errorMessage != null) {
                    Text(errorMessage ?: "", fontSize = 13.sp, color = colors.destructive, modifier = Modifier.padding(horizontal = 4.dp))
                }

                if (readError != null && !resolved) {
                    BookdockLoadFailure(readError.orEmpty()) { scope.launch { refreshRemote() } }
                }
                if (!resolved && items.isEmpty()) {
                    if (readError == null) BookdockDelayedLoading {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.inkSecondary)
                        }
                    }
                } else if (items.isEmpty()) {
                    BookdockGroupedCard {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(stringResource(R.string.replacements_empty), fontSize = 14.5.sp, color = colors.inkSecondary)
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
                                .heightIn(min = 54.dp)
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
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = item.rule.name?.takeIf(String::isNotBlank) ?: item.rule.pattern.orEmpty(),
                                    fontSize = 14.5.sp,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ReplacementRuleMatchPreview(
                                    original = item.rule.pattern.orEmpty(),
                                    replacement = item.rule.replacement,
                                    effective = item.rule.enabled,
                                    monospaced = item.rule.isRegex,
                                )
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
                                val r = item.rule
                                val isShared = r.availability == "instance" || !item.mine
                                val title = r.name?.trim()?.takeIf(String::isNotEmpty)
                                val groupName = r.group?.trim()?.takeIf(String::isNotEmpty)
                                var rowMenuExpanded by remember(item.id) { mutableStateOf(false) }
                                val canUpload = item.isDevice && account != null
                                val hasRowMenu = item.mine || canUpload
                                val anchorKey = "repl:${item.id}"
                                val rowBounds = remember(item.id) { ContextMenuAnchorBounds() }
                                val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                                val replacementRowBody: @Composable () -> Unit = {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 58.dp)
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f).alpha(if (r.enabled) 1f else 0.55f),
                                            verticalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            if (title != null) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Text(
                                                        text = title,
                                                        fontSize = 14.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = colors.ink,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false),
                                                    )
                                                    if (isShared) {
                                                        ReplacementRuleBadge(stringResource(R.string.reader_font_instance_shared))
                                                    }
                                                    if (groupName != null) {
                                                        ReplacementRuleBadge(groupName)
                                                    }
                                                }
                                                ReplacementRuleMatchPreview(
                                                    original = r.pattern.orEmpty(),
                                                    replacement = r.replacement,
                                                    effective = r.enabled,
                                                    monospaced = true,
                                                )
                                            } else {
                                                ReplacementRuleMatchPreview(
                                                    original = r.pattern.orEmpty(),
                                                    replacement = r.replacement,
                                                    effective = r.enabled,
                                                    monospaced = true,
                                                )
                                                if (isShared || groupName != null) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                        if (isShared) {
                                                            ReplacementRuleBadge(stringResource(R.string.reader_font_instance_shared))
                                                        }
                                                        if (groupName != null) {
                                                            ReplacementRuleBadge(groupName)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        BookdockSwitch(
                                            checked = r.enabled,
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
                                                                        replacementRowBody()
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
                                        replacementRowBody()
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
                delay(2400L)
                message = null
            }
            Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 60.dp)) {
                BookdockToastBanner(message = text, onDismiss = { message = null })
            }
        }
    }

    pendingDelete?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.replacement_delete_title),
            message = target.rule.name?.takeIf(String::isNotBlank) ?: target.rule.pattern.orEmpty(),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    val id = target.id
                    pendingDelete = null
                    deleteRules(setOf(id))
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), onClick = { pendingDelete = null })
        }
    }

    if (showCreateEditor) {
        ReplacementRuleEditorSheet(
            initial = null,
            bookId = null,
            existingGroups = existingGroups,
            canPublishToInstance = account != null && isOwner,
            onDismiss = { showCreateEditor = false },
            onSave = { draft ->
                val server = serverProvider()
                if (server != null && account != null) {
                    val fields = JSONObject()
                        .put("matchType", "pattern")
                        .put("pattern", draft.pattern)
                        .put("replacement", draft.replacement ?: JSONObject.NULL)
                        .put("isRegex", draft.isRegex)
                        .put("applyTo", draft.applyTo)
                        .put("enabled", draft.enabled)
                        .put("name", draft.name ?: JSONObject.NULL)
                        .put("group", draft.group ?: JSONObject.NULL)
                        .apply { if (draft.availability != null) put("availability", draft.availability) }
                    server.createReplacementRule(fields)
                    refreshRemote()
                } else {
                    withContext(Dispatchers.IO) {
                        store.editDeviceRules { current ->
                            current.copy(
                                replacements = current.replacements + ReaderReplacementRule(
                                    id = UUID.randomUUID().toString(),
                                    matchType = "pattern",
                                    pattern = draft.pattern,
                                    replacement = draft.replacement,
                                    isRegex = draft.isRegex,
                                    applyTo = draft.applyTo,
                                    enabled = draft.enabled,
                                    name = draft.name,
                                    group = draft.group,
                                    createdAt = System.currentTimeMillis(),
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
        ReplacementRuleEditorSheet(
            initial = target.rule,
            bookId = null,
            existingGroups = existingGroups,
            canPublishToInstance = !target.isDevice && isOwner,
            onDismiss = { editingRule = null },
            onSave = { draft ->
                if (target.isDevice) {
                    withContext(Dispatchers.IO) {
                        store.editDeviceRules { current ->
                            current.copy(
                                replacements = current.replacements.map {
                                    if (it.id == target.id) {
                                        it.copy(
                                            pattern = draft.pattern,
                                            replacement = draft.replacement,
                                            isRegex = draft.isRegex,
                                            applyTo = draft.applyTo,
                                            name = draft.name,
                                            group = draft.group,
                                        )
                                    } else it
                                },
                            )
                        }
                    }
                    revision += 1
                } else {
                    val server = serverProvider() ?: throw ReadingRuleValidationException.Unavailable()
                    val fields = JSONObject()
                        .put("pattern", draft.pattern)
                        .put("replacement", draft.replacement ?: JSONObject.NULL)
                        .put("isRegex", draft.isRegex)
                        .put("applyTo", draft.applyTo)
                        .put("name", draft.name ?: JSONObject.NULL)
                        .put("group", draft.group ?: JSONObject.NULL)
                        .apply { if (draft.availability != null) put("availability", draft.availability) }
                    server.updateReplacementRule(target.id, fields)
                    refreshRemote()
                }
            },
        )
    }
}

/**
 * Reusable replacement rule editor sheet mirroring iOS `ReplacementRuleEditorSheet`.
 * Supports point / book / global scopes, regex toggle, applyTo target, group presets, and owner sharing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplacementRuleEditorSheet(
    initial: ReaderReplacementRule?,
    bookId: String?,
    selection: ReaderSelectionEvent? = null,
    existingGroups: List<String> = emptyList(),
    canPublishToInstance: Boolean = false,
    onDismiss: () -> Unit,
    onSave: suspend (ReplacementRuleDraft) -> Unit,
) {
    val colors = BookdockTheme.colors
    val scopeCoroutine = rememberCoroutineScope()
    val invalidRegexMsg = stringResource(R.string.replacement_invalid_regex)
    val opFailedMsg = stringResource(R.string.toc_rule_operation_failed)

    val selectionText = selection?.text?.trim().orEmpty()
    val pointAvailable = remember(selection, initial) {
        if (selection != null) {
            !selection.spineHref.isNullOrBlank() && (selection.textOffset ?: -1) >= 0 && selectionText.isNotEmpty()
        } else {
            initial?.matchType == "point"
        }
    }
    val availableScopes = remember(pointAvailable, bookId, initial) {
        buildList {
            if (pointAvailable) add(ReplacementRuleScope.POINT)
            if (bookId != null || initial?.bookId != null) add(ReplacementRuleScope.BOOK)
            add(ReplacementRuleScope.GLOBAL)
        }
    }
    val defaultScope = remember(selection, initial, pointAvailable, bookId) {
        when {
            selection != null -> if (pointAvailable) ReplacementRuleScope.POINT else ReplacementRuleScope.BOOK
            initial != null -> when {
                initial.matchType == "point" -> ReplacementRuleScope.POINT
                !initial.bookId.isNullOrEmpty() -> ReplacementRuleScope.BOOK
                else -> ReplacementRuleScope.GLOBAL
            }
            bookId != null -> ReplacementRuleScope.BOOK
            else -> ReplacementRuleScope.GLOBAL
        }
    }

    var scope by remember { mutableStateOf(defaultScope) }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var group by remember { mutableStateOf(initial?.group.orEmpty()) }
    var pattern by remember {
        mutableStateOf(selectionText.ifEmpty { initial?.pattern ?: initial?.originalText.orEmpty() })
    }
    var replacement by remember { mutableStateOf(initial?.replacement.orEmpty()) }
    var isRegex by remember { mutableStateOf(initial?.isRegex ?: false) }
    var applyTo by remember { mutableStateOf(initial?.applyTo ?: "content") }
    var availability by remember { mutableStateOf(initial?.availability ?: "user") }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val isPoint = scope == ReplacementRuleScope.POINT
    val canSave = pattern.trim().isNotEmpty() && !saving

    BookdockSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding(),
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = if (saving) colors.inkTertiary else colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(CircleShape)
                        .clickable(enabled = !saving, role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Text(
                    text = stringResource(if (initial == null) R.string.replacement_new else R.string.replacement_edit),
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
                            val trimmedPattern = pattern.trim()
                            if (!isPoint && isRegex && !ReadingRulesStore.isValidRegex(trimmedPattern)) {
                                errorMessage = invalidRegexMsg
                                return@clickable
                            }
                            val draft = ReplacementRuleDraft(
                                scope = scope,
                                name = if (isPoint) null else name.trim().ifEmpty { null },
                                group = if (scope == ReplacementRuleScope.GLOBAL) group.trim().ifEmpty { null } else null,
                                pattern = trimmedPattern,
                                replacement = replacement.ifEmpty { null },
                                isRegex = if (isPoint) false else isRegex,
                                applyTo = if (isPoint) "content" else applyTo,
                                enabled = initial?.enabled ?: true,
                                availability = if (scope == ReplacementRuleScope.GLOBAL && canPublishToInstance) availability else null,
                            )
                            scopeCoroutine.launch {
                                saving = true
                                try {
                                    onSave(draft)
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
                if ((bookId != null || selection != null || initial?.matchType == "point") && availableScopes.size > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val scopeLabels = availableScopes.map {
                            stringResource(
                                when (it) {
                                    ReplacementRuleScope.POINT -> R.string.replacement_scope_point
                                    ReplacementRuleScope.BOOK -> R.string.replacement_scope_book
                                    ReplacementRuleScope.GLOBAL -> R.string.replacement_scope_global
                                },
                            )
                        }
                        BookdockSegmentedControl(
                            options = scopeLabels,
                            selectedIndex = availableScopes.indexOf(scope).coerceAtLeast(0),
                            onSelect = { idx -> scope = availableScopes[idx] },
                        )
                        if (selection != null && !pointAvailable) {
                            Text(
                                text = stringResource(R.string.replacement_point_unavailable_hint),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                        }
                    }
                }

                // Exact iOS field order:
                // 1) Scope picker (when applicable)
                // 2) Name & Group (hidden for .point) with dropdown chevron for existing groups
                // 3) Match pattern + Replace with (captioned) + Regex toggle + Match Location picker menu
                // 4) Sharing toggle (global + owner)
                if (!isPoint) {
                    var groupMenuExpanded by remember { mutableStateOf(false) }
                    BookdockGroupedCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            BookdockTextField(
                                value = name,
                                onValueChange = { name = it },
                                placeholder = stringResource(R.string.replacement_name_optional),
                                singleLine = true,
                                enabled = !saving,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                            if (scope == ReplacementRuleScope.GLOBAL) {
                                BookdockInsetDivider(startIndent = 12.dp)
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(end = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BookdockTextField(
                                        value = group,
                                        onValueChange = { group = it },
                                        placeholder = stringResource(R.string.replacement_group_optional),
                                        singleLine = true,
                                        enabled = !saving,
                                        modifier = Modifier.weight(1f).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    )
                                    if (existingGroups.isNotEmpty()) {
                                        Box {
                                            BookdockIconButton(
                                                icon = Icons.Outlined.UnfoldMore,
                                                contentDescription = stringResource(R.string.replacement_choose_group),
                                                onClick = { groupMenuExpanded = true },
                                            )
                                            BookdockPopupMenu(
                                                expanded = groupMenuExpanded,
                                                onDismissRequest = { groupMenuExpanded = false },
                                            ) {
                                                existingGroups.forEach { existing ->
                                                    BookdockMenuItem(
                                                        text = existing,
                                                        onClick = {
                                                            group = existing
                                                            groupMenuExpanded = false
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
                }

                BookdockGroupedCard {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.replacement_pattern),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            BookdockTextField(
                                value = pattern,
                                onValueChange = { pattern = it },
                                placeholder = stringResource(
                                    if (!isPoint && isRegex) R.string.replacement_pattern_regex else R.string.replacement_pattern,
                                ),
                                textStyle = TextStyle(
                                    fontFamily = if (!isPoint && isRegex) FontFamily.Monospace else FontFamily.Default,
                                    fontSize = 14.5.sp,
                                ),
                                singleLine = false,
                                enabled = !saving,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        BookdockInsetDivider(startIndent = 12.dp)
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.replacement_replace_label),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            BookdockTextField(
                                value = replacement,
                                onValueChange = { replacement = it },
                                placeholder = stringResource(R.string.replacement_replace_with),
                                singleLine = false,
                                enabled = !saving,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (!isPoint) {
                            BookdockInsetDivider(startIndent = 12.dp)
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.replacement_use_regex), fontSize = 15.sp, color = colors.ink)
                                BookdockSwitch(checked = isRegex, onCheckedChange = { isRegex = it }, enabled = !saving)
                            }
                            BookdockInsetDivider(startIndent = 12.dp)
                            var applyMenuExpanded by remember { mutableStateOf(false) }
                            val applyLabel = stringResource(
                                when (applyTo) {
                                    "title" -> R.string.replacement_apply_title
                                    "both" -> R.string.replacement_apply_both
                                    else -> R.string.replacement_apply_content
                                },
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(enabled = !saving, role = Role.Button) { applyMenuExpanded = true }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.replacement_apply_to), fontSize = 15.sp, color = colors.ink)
                                Box {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(applyLabel, fontSize = 14.5.sp, color = colors.inkSecondary)
                                        Icon(
                                            imageVector = Icons.Outlined.UnfoldMore,
                                            contentDescription = null,
                                            tint = colors.inkTertiary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    BookdockPopupMenu(
                                        expanded = applyMenuExpanded,
                                        onDismissRequest = { applyMenuExpanded = false },
                                    ) {
                                        listOf(
                                            "content" to R.string.replacement_apply_content,
                                            "title" to R.string.replacement_apply_title,
                                            "both" to R.string.replacement_apply_both,
                                        ).forEach { (value, labelRes) ->
                                            BookdockMenuItem(
                                                text = stringResource(labelRes),
                                                selected = applyTo == value,
                                                onClick = {
                                                    applyTo = value
                                                    applyMenuExpanded = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (scope == ReplacementRuleScope.GLOBAL && canPublishToInstance) {
                    ResourceSharingSection(
                        isShared = availability == "instance",
                        onCheckedChange = { shared -> availability = if (shared) "instance" else "user" },
                    )
                }

                if (errorMessage != null) {
                    Text(errorMessage ?: "", fontSize = 13.sp, color = colors.destructive, modifier = Modifier.padding(horizontal = 6.dp))
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
