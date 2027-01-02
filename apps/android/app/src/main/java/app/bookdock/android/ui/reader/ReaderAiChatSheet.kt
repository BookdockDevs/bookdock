package app.bookdock.android.ui.reader

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.data.server.deleteAiThread
import app.bookdock.android.data.server.fetchAiConfiguration
import app.bookdock.android.data.server.fetchReaderAiStatus
import app.bookdock.android.data.server.updateAiAssistantModes
import app.bookdock.android.data.server.updateAiConversationSettings
import app.bookdock.android.data.server.updateAiThreadSettings
import app.bookdock.android.data.server.updateAiThreadTitle
import app.bookdock.android.model.InstanceAiCitation
import app.bookdock.android.model.InstanceAiConversationSettings
import app.bookdock.android.model.InstanceAiJob
import app.bookdock.android.model.InstanceAiMessageRevision
import app.bookdock.android.model.InstanceAiToolEvent
import app.bookdock.android.model.InstanceAiFullStatus
import app.bookdock.android.model.ReaderAiCommandChoice
import app.bookdock.android.model.ReaderAiConstants
import app.bookdock.android.model.ReaderAiContext
import app.bookdock.android.model.ReaderAiConversation
import app.bookdock.android.model.ReaderAiDestination
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderAiOption
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.ui.components.AIBrandIcon
import app.bookdock.android.ui.components.AiMarkdownView
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDetentSheet
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockDialogTextField
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockLocalContextMenuHost
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuGroupDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSpinner
import app.bookdock.android.ui.components.BookdockTextField
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.settings.AiSettingsScreen
import app.bookdock.android.ui.settings.formatAiError
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface HistoryFollowUp {
    data class Rename(val conversation: ReaderAiConversation) : HistoryFollowUp
    data class Delete(val conversation: ReaderAiConversation) : HistoryFollowUp
}

/**
 * Full-featured reader AI assistant sheet mirroring iOS `ReaderAIChatSheet.swift`.
 * Supports dual `.medium` ↔ `.large` detents, auto-expand when the composer is focused,
 * bottom-anchored streaming with "Back to latest / New reply" pill, slash commands,
 * chapter/selection attachments, citations jumping, save-as-idea, regenerate, edit & ask again,
 * and assistant mode/model/history/tools/export subsheets.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderAiChatSheet(
    store: ReaderAiChatStore,
    generationScope: kotlinx.coroutines.CoroutineScope,
    chapters: List<ReaderChapter>,
    currentChapterIndex: Int?,
    onJumpToCitation: (InstanceAiCitation) -> Unit,
    onSaveAsIdea: (text: String, sourceContext: ReaderAiContext?, onSaved: () -> Unit) -> Unit,
    onSend: suspend (
        conversationId: String,
        prompt: String,
        selection: AttachedAiSelection?,
        includeChapter: Boolean,
        chapterIndices: List<Int>,
        command: ReaderAiCommandChoice?,
        readingScope: String,
        enabledTools: List<String>,
        assistantModeId: String?,
        assistantModePrompt: String?,
        onUpdate: (InstanceAiJob) -> Unit,
    ) -> ReaderAiConversation,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val resources = LocalResources.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val listState = rememberLazyListState()
    val composerFocusRequester = remember { FocusRequester() }

    val toolCatalog = remember(resources) {
        listOf(
            ReaderAiToolMeta("get_chapter_content", resources.getString(R.string.ai_tool_chapter_title), resources.getString(R.string.ai_tool_chapter_detail)),
            ReaderAiToolMeta("search_book", resources.getString(R.string.ai_tool_search_title), resources.getString(R.string.ai_tool_search_detail)),
            ReaderAiToolMeta("get_book_toc", resources.getString(R.string.ai_tool_toc_title), resources.getString(R.string.ai_tool_toc_detail)),
            ReaderAiToolMeta("list_annotations", resources.getString(R.string.ai_tool_list_notes_title), resources.getString(R.string.ai_tool_list_notes_detail)),
            ReaderAiToolMeta("search_annotations", resources.getString(R.string.ai_tool_search_notes_title), resources.getString(R.string.ai_tool_search_notes_detail)),
        )
    }

    var modeMenuOpen by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showChapterPicker by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showModeManager by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var exportText by remember { mutableStateOf<String?>(null) }
    var pendingModelSwitch by remember { mutableStateOf<ReaderAiOption?>(null) }
    var pendingDeleteConversation by remember { mutableStateOf<ReaderAiConversation?>(null) }
    var pendingRenameConversation by remember { mutableStateOf<ReaderAiConversation?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var queuedFollowUp by remember { mutableStateOf<HistoryFollowUp?>(null) }
    var editingMessageId by remember { mutableStateOf<String?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var hasPendingLatest by remember { mutableStateOf(false) }

    val destination = store.activeConversation?.destination ?: store.selectedOption?.destination
    val activeOption = store.options.firstOrNull { it.destination == destination }
    val availableTools = remember(store.isDeviceBook, activeOption, toolCatalog) {
        if (store.isDeviceBook || activeOption?.destination?.source == ReaderAiDestination.Source.DEVICE) {
            toolCatalog.filter { it.id in ReaderAiConstants.localToolNames }
        } else toolCatalog
    }
    val enabledToolCount = availableTools.count { it.id in store.enabledTools }
    val canSend = !store.accessDenied && activeOption != null && store.activeConversation?.pending == null &&
        !store.loadingCapabilities && !store.isSending
    val currentModelLabel = activeOption?.name
        ?: store.activeConversation?.let { it.modelName ?: stringResource(R.string.ai_original_model) }
        ?: stringResource(R.string.ai_select_model)
    val currentModeLabel = store.assistantModes.firstOrNull { it.id == store.assistantModeId }?.name
        ?: stringResource(R.string.ai_mode_default)
    val trimmedDraft = store.inputText.trim()
    val slashQuery = if (store.inputText.startsWith('/')) {
        store.inputText.drop(1).trim().lowercase()
    } else null
    val slashCommands = remember(slashQuery, store.commands) {
        if (slashQuery == null) emptyList()
        else store.commands
            .filter { it.command.enabled }
            .sortedBy { it.command.order ?: 0 }
            .filter {
                slashQuery.isEmpty() ||
                    it.command.name.lowercase().contains(slashQuery) ||
                    it.command.prompt.lowercase().contains(slashQuery)
            }
    }
    val timeline = store.timeline
    val isAtLatest by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) true
            else !listState.canScrollForward || (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 1
        }
    }
    LaunchedEffect(isAtLatest) {
        if (isAtLatest) hasPendingLatest = false
    }

    fun showToast(msg: String) {
        toastMessage = msg
        scope.launch {
            delay(1600L)
            if (toastMessage == msg) toastMessage = null
        }
    }

    fun toolStatusLabel(tool: InstanceAiToolEvent?): String? {
        if (tool == null || tool.phase != "start") return null
        return when (tool.name) {
            "get_book_toc" -> resources.getString(R.string.ai_tool_status_toc)
            "get_chapter_content" -> tool.chapterIndex?.takeIf { it >= 0 }
                ?.let { resources.getString(R.string.ai_tool_status_chapter_fmt, it + 1) }
                ?: resources.getString(R.string.ai_tool_status_chapter)
            "search_book" -> resources.getString(R.string.ai_tool_status_search)
            "list_annotations" -> resources.getString(R.string.ai_tool_status_list_notes)
            "search_annotations" -> resources.getString(R.string.ai_tool_status_search_notes)
            else -> resources.getString(R.string.ai_tool_status_generic)
        }
    }

    fun applyCapabilities(
        deviceOpts: List<ReaderAiOption>,
        status: InstanceAiFullStatus?,
        account: ServerAccount?,
        deferDefaultSelection: Boolean = false,
    ) {
        val instanceOpts: List<ReaderAiOption>
        val loadedCommands: List<ReaderAiCommandChoiceItem>
        var lastModelId: String? = null
        if (account != null && status != null) {
            instanceOpts = store.aiStore.instanceOptions(status.toBasicStatus(), account)
            lastModelId = status.lastUsedModelId
            store.assistantModes = status.modes
            if (store.activeConversation == null && !store.hasHydratedDefaultSettings) {
                store.suppressSettingsPersist = true
                store.readingScope = status.lastUsedConversationSettings.readingScope
                store.enabledTools = status.lastUsedConversationSettings.enabledTools
                store.assistantModeId = status.lastUsedConversationSettings.assistantModeId
                store.hasHydratedDefaultSettings = true
                store.suppressSettingsPersist = false
            }
            loadedCommands = status.prompts.map {
                ReaderAiCommandChoiceItem("instance:${it.id}", it, ReaderAiCommandChoice.Instance(account, it.id))
            }
        } else {
            instanceOpts = emptyList()
            loadedCommands = runCatching { store.aiStore.effectiveDeviceCommands() }.getOrDefault(emptyList()).map {
                ReaderAiCommandChoiceItem("device:${it.id}", it, ReaderAiCommandChoice.Device(it.id))
            }
        }
        if (status == null) {
            store.assistantModes = runCatching { store.aiStore.effectiveDeviceAssistantModes() }
                .getOrDefault(ReaderAiConstants.builtInAssistantModes)
            if (store.assistantModes.none { it.id == store.assistantModeId }) {
                store.assistantModeId = store.assistantModes.firstOrNull()?.id ?: "assistant"
            }
        }
        val merged = if (store.isDeviceBook) {
            val devKeys = deviceOpts.map { "${it.connectionName}|${it.name}" }.toSet()
            deviceOpts + instanceOpts.filter { "${it.connectionName}|${it.name}" !in devKeys }
        } else {
            val instKeys = instanceOpts.map { "${it.connectionName}|${it.name}" }.toSet()
            instanceOpts + deviceOpts.filter { "${it.connectionName}|${it.name}" !in instKeys }
        }
        store.options = merged
        store.commands = loadedCommands
        if (!store.explicitlySelected && !deferDefaultSelection) {
            store.selectedOption = store.aiStore.defaultOption(store.isDeviceBook, deviceOpts, instanceOpts, lastModelId)
        }
    }

    suspend fun reloadCapabilities(force: Boolean = false) {
        val account = store.server?.account
        val initialDevice = runCatching { store.aiStore.deviceOptions(account) }.getOrElse {
            store.errorMessage = formatAiError(context, it)
            emptyList()
        }
        val cachedStatus = store.server?.cachedAiFullStatus
        val waitingForInstance = !store.isDeviceBook && store.server != null && account != null &&
            cachedStatus == null && store.aiStore.preferredSource() != ReaderAiDestination.Source.DEVICE
        applyCapabilities(initialDevice, cachedStatus, account, deferDefaultSelection = waitingForInstance)
        store.loadingCapabilities = (store.options.isEmpty() || (waitingForInstance && store.selectedOption == null)) &&
            store.activeConversation == null
        try {
            val server = store.server ?: return
            if (account == null) return
            val configDeferred = scope.async { runCatching { server.fetchAiConfiguration(force = force) }.getOrNull() }
            try {
                val status = server.fetchReaderAiStatus(force = force)
                if (server.account != account) return
                store.instanceStatusFailed = false
                store.accessDenied = false
                val currentDevice = runCatching { store.aiStore.deviceOptions(account) }.getOrDefault(initialDevice)
                applyCapabilities(currentDevice, status, account, deferDefaultSelection = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (server.account != account) return
                store.instanceStatusFailed = true
                if (e is ServerException.Api && (e.httpStatus == 401 || e.httpStatus == 403)) {
                    store.accessDenied = true
                }
                applyCapabilities(initialDevice, null, account, deferDefaultSelection = false)
            }
            configDeferred.await()?.let { cfg ->
                try {
                    store.aiStore.syncPersonalConnections(cfg, account, server)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    store.errorMessage = formatAiError(context, e)
                    return
                }
                if (server.account != account) return
                val syncedDevice = runCatching { store.aiStore.deviceOptions(account) }.getOrDefault(initialDevice)
                applyCapabilities(syncedDevice, server.cachedAiFullStatus, account, deferDefaultSelection = false)
            }
        } finally {
            store.loadingCapabilities = false
        }
    }

    fun reloadConversations() {
        val local = runCatching { store.aiStore.conversations(store.positionKey, store.server?.account) }.getOrDefault(emptyList())
        val remote = store.conversations.filter { it.serverBacked }.toMutableList()
        val active = store.activeConversation
        if (active != null && active.serverBacked) {
            val idx = remote.indexOfFirst { it.id == active.id }
            if (idx >= 0) {
                if (remote[idx].messages.isEmpty() && active.messages.isNotEmpty()) remote[idx] = active
            } else remote.add(active)
        }
        val remoteIds = remote.mapNotNull { it.serverThreadId }.toSet()
        val localFiltered = local.filter { it.serverThreadId == null || it.serverThreadId !in remoteIds || it.pending != null }
        val activeId = active?.id
        val merged = (localFiltered + remote).sortedByDescending { it.updatedAt ?: 0L }
        store.conversations = merged
        if (activeId != null) {
            merged.firstOrNull { it.id == activeId }?.let { updated ->
                if (updated.messages.isNotEmpty() || active.messages.isEmpty()) store.activeConversation = updated
            }
        }
    }

    fun applyConversationSettings(item: ReaderAiConversation) {
        store.suppressSettingsPersist = true
        try {
            item.settings?.let {
                store.readingScope = it.readingScope
                store.enabledTools = it.enabledTools
                if (store.assistantModes.isEmpty() || store.assistantModes.any { m -> m.id == it.assistantModeId }) {
                    store.assistantModeId = it.assistantModeId
                }
                store.hydratedSettingsThreadId = item.id
            }
        } finally {
            store.suppressSettingsPersist = false
        }
    }

    suspend fun loadLatestRevisionsIfNeeded(conversation: ReaderAiConversation) {
        val last = conversation.messages.lastOrNull { it.role == ReaderAiMessage.Role.ASSISTANT }
        val groupId = last?.revisionGroupId
        if (last == null || groupId == null) {
            store.latestRevisions = emptyList()
            return
        }
        if (!conversation.serverBacked) {
            val group = conversation.messages.filter { it.role == ReaderAiMessage.Role.ASSISTANT && it.revisionGroupId == groupId }
            val hasExplicit = group.any { it.selected == true }
            store.latestRevisions = group.mapNotNull { msg ->
                val id = msg.id ?: return@mapNotNull null
                val rev = msg.revision ?: return@mapNotNull null
                val sel = if (hasExplicit) msg.selected == true else id == group.lastOrNull()?.id
                InstanceAiMessageRevision(id, groupId, rev, msg.content, msg.citations, System.currentTimeMillis(), msg.aborted, sel)
            }
            return
        }
        val threadId = conversation.serverThreadId ?: return
        val server = store.server ?: return
        val msgId = last.id ?: return
        val revs = runCatching { store.aiStore.revisions(threadId, msgId, server) }.getOrNull() ?: return
        if (store.activeConversation?.id == conversation.id) store.latestRevisions = revs
    }

    suspend fun loadConversationIfNeeded(item: ReaderAiConversation, showLoading: Boolean = true) {
        val threadId = item.serverThreadId
        val server = store.server
        if (!item.serverBacked || threadId == null || server == null) {
            store.activeConversation = item
            return
        }
        if (showLoading && item.messages.isEmpty()) store.loadingConversationId = item.id
        try {
            val restored = store.aiStore.restoreServerThread(threadId, store.positionKey, server, store.options)
            val list = store.conversations.toMutableList()
            val idx = list.indexOfFirst { it.id == item.id }
            if (idx >= 0) list[idx] = restored
            store.conversations = list
            if (store.activeConversation?.id == item.id || store.activeConversation == null) {
                store.activeConversation = restored
                store.aiStore.setLastActiveConversationId(restored.id, store.positionKey, server.account)
                if (store.hydratedSettingsThreadId != restored.id) applyConversationSettings(restored)
            }
            loadLatestRevisionsIfNeeded(restored)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            store.errorMessage = formatAiError(context, e)
        } finally {
            if (store.loadingConversationId == item.id) store.loadingConversationId = null
        }
    }

    suspend fun reloadServerThreadsIfNeeded() {
        if (store.isDeviceBook) return
        val server = store.server ?: return
        val bookId = store.serverBookId ?: return
        val threads = runCatching { store.aiStore.serverThreads(store.positionKey, bookId, server, store.options) }.getOrNull() ?: return
        val local = runCatching { store.aiStore.conversations(store.positionKey, server.account) }.getOrDefault(emptyList())
        val existingById = store.conversations.associateBy { it.id }
        val hydrated = threads.map { summary ->
            val existing = (if (store.activeConversation?.id == summary.id) store.activeConversation else null) ?: existingById[summary.id]
            if (existing != null && (existing.messages.isNotEmpty() || existing.pending != null)) {
                summary.copy(
                    messages = existing.messages,
                    pending = existing.pending,
                    acknowledgement = existing.acknowledgement,
                    settings = existing.settings ?: summary.settings,
                )
            } else summary
        }
        val remoteIds = hydrated.mapNotNull { it.serverThreadId }.toSet()
        val localOnly = local.filter { it.serverThreadId == null || it.serverThreadId !in remoteIds || it.pending != null }
        val merged = (localOnly + hydrated).sortedByDescending { it.updatedAt ?: 0L }
        val currentId = store.activeConversation?.id
        store.conversations = merged
        if (currentId != null) merged.firstOrNull { it.id == currentId }?.let { store.activeConversation = it }
    }

    fun resumePending(conv: ReaderAiConversation) {
        if (store.isSending) return
        val streamKey = conv.id
        store.beginStream(ReaderAiStreamMode.Resume, streamKey)
        store.activeGenerationJob = generationScope.launch {
            try {
                val updated = store.aiStore.resume(
                    conv.id, store.positionKey, store.isDeviceBook, store.serverBookId, store.revisionId, store.server,
                ) { job -> store.updateStream(job.content, toolStatusLabel(job.tool), streamKey, completing = job.state != InstanceAiJob.State.RUNNING) }
                store.finishStream(updated, streamKey)
                loadLatestRevisionsIfNeeded(updated)
            } catch (_: CancellationException) {
                store.endStream(streamKey)
                reloadConversations()
            } catch (e: Exception) {
                store.endStream(streamKey)
                reloadConversations()
                store.errorMessage = formatAiError(context, e)
            }
        }
    }

    fun startNewConversation() {
        store.endStream()
        store.activeConversation = null
        store.aiStore.setLastActiveConversationId(null, store.positionKey, store.server?.account)
        store.latestRevisions = emptyList()
        store.errorMessage = null
        editingMessageId = null
    }

    fun applyModelSwitch(option: ReaderAiOption) {
        store.selectedOption = option
        store.explicitlySelected = true
        val active = store.activeConversation ?: return
        runCatching { store.aiStore.switchModel(active, option) }.onFailure {
            store.errorMessage = formatAiError(context, it)
            return
        }.onSuccess { switched ->
            store.activeConversation = switched
            val list = store.conversations.toMutableList()
            val idx = list.indexOfFirst { it.id == switched.id }
            if (idx >= 0) {
                list[idx] = switched
                store.conversations = list
            }
        }
        val dest = option.destination
        if (active.serverBacked && active.serverThreadId != null && store.server != null && dest is ReaderAiDestination.Instance) {
            scope.launch {
                runCatching {
                    store.server.updateAiThreadSettings(
                        active.serverThreadId,
                        InstanceAiConversationSettings(store.readingScope, store.enabledTools, store.assistantModeId),
                        modelId = dest.modelId,
                        destinationId = dest.destinationId,
                    )
                }
            }
        }
    }

    fun submitDraft() {
        val prompt = trimmedDraft
        val option = activeOption
        if (store.activeConversation?.let { it.destination != option?.destination } == true) return
        if (!canSend || option == null || prompt.isEmpty()) return
        val cmdChoice = store.draftedCommand?.takeIf { it.command.prompt.trim() == prompt }?.choice
        val selSnap = store.attachedSelection
        val chapSnap = store.selectedChapterIndices
        val includeCurrentChapter = currentChapterIndex != null && currentChapterIndex in chapSnap
        val prevInput = store.inputText
        val prevCmd = store.draftedCommand
        val prevSel = store.attachedSelection
        val prevChaps = store.selectedChapterIndices

        val streamKey = store.activeConversation?.id ?: "new-${System.nanoTime()}"
        val optimisticCtx = selSnap?.let {
            runCatching { ReaderAiContext.build(it.cfi, it.text, it.chapter, it.spineHref) }.getOrNull()
        }
        val optimisticUser = ReaderAiMessage(id = "opt-$streamKey", role = ReaderAiMessage.Role.USER, content = prompt, context = optimisticCtx)
        store.beginStream(ReaderAiStreamMode.Send(optimisticUser), streamKey)
        if (store.inputText.trim() == prompt) {
            store.inputText = ""
            store.draftedCommand = null
        }
        store.attachedSelection = null
        store.selectedChapterIndices = emptyList()
        store.schedulePanelMemorySave(scope)

        store.activeGenerationJob = generationScope.launch {
            try {
                val target = store.activeConversation?.let {
                    store.aiStore.ensureConversation(it, option)
                } ?: run {
                    val created = store.aiStore.createConversation(store.positionKey, option, store.explicitlySelected)
                    if (store.activeStreamConversationId == streamKey) store.activeConversation = created
                    if (store.conversations.none { it.id == created.id }) {
                        store.conversations = listOf(created) + store.conversations
                    }
                    created
                }
                val modePrompt = store.assistantModes.firstOrNull { it.id == store.assistantModeId }?.prompt
                val updated = onSend(
                    target.id, prompt, selSnap, includeCurrentChapter, chapSnap, cmdChoice,
                    store.readingScope, store.enabledTools, store.assistantModeId, modePrompt,
                ) { job -> store.updateStream(job.content, toolStatusLabel(job.tool), streamKey, completing = job.state != InstanceAiJob.State.RUNNING) }
                store.finishStream(updated, streamKey)
                store.aiStore.setLastActiveConversationId(updated.id, store.positionKey, store.server?.account)
                loadLatestRevisionsIfNeeded(updated)
            } catch (_: CancellationException) {
                store.endStream(streamKey)
                reloadConversations()
            } catch (e: Exception) {
                store.endStream(streamKey)
                reloadConversations()
                if (store.activeConversation?.pending?.message?.content?.trim() != prompt && store.inputText.isEmpty()) {
                    store.inputText = prevInput
                    store.draftedCommand = prevCmd
                    store.attachedSelection = prevSel
                    store.selectedChapterIndices = prevChaps
                }
                store.errorMessage = formatAiError(context, e)
            }
        }
    }

    fun regenerateLatest() {
        val conv = store.activeConversation ?: return
        if (store.isSending) return
        val streamKey = conv.id
        store.beginStream(ReaderAiStreamMode.Regenerate, streamKey)
        store.activeGenerationJob = generationScope.launch {
            try {
                val modePrompt = store.assistantModes.firstOrNull { it.id == store.assistantModeId }?.prompt
                val updated = if (conv.destination.source == ReaderAiDestination.Source.DEVICE || store.isDeviceBook) {
                    store.aiStore.regenerateLocal(conv, store.positionKey, store.isDeviceBook, store.revisionId, store.server, store.assistantModeId, modePrompt) { job ->
                        store.updateStream(job.content, toolStatusLabel(job.tool), streamKey, completing = job.state != InstanceAiJob.State.RUNNING)
                    }
                } else {
                    val server = store.server ?: return@launch
                    val bookId = store.serverBookId ?: return@launch
                    store.aiStore.regenerateServer(conv, store.positionKey, bookId, server) { job ->
                        store.updateStream(job.content, toolStatusLabel(job.tool), streamKey, completing = job.state != InstanceAiJob.State.RUNNING)
                    }
                }
                store.finishStream(updated, streamKey)
                loadLatestRevisionsIfNeeded(updated)
            } catch (_: CancellationException) {
                store.endStream(streamKey)
            } catch (e: Exception) {
                store.endStream(streamKey)
                store.errorMessage = formatAiError(context, e)
            }
        }
    }

    fun submitEditedMessage(message: ReaderAiMessage) {
        val prompt = editDraft.trim()
        val msgId = message.id
        val conv = store.activeConversation
        editingMessageId = null
        editDraft = ""
        if (prompt.isEmpty() || msgId == null || conv == null) return
        val streamKey = conv.id
        store.beginStream(ReaderAiStreamMode.Edit(msgId, message.copy(content = prompt)), streamKey)
        store.activeGenerationJob = generationScope.launch {
            try {
                val modePrompt = store.assistantModes.firstOrNull { it.id == store.assistantModeId }?.prompt
                val updated = if (conv.destination.source == ReaderAiDestination.Source.DEVICE || store.isDeviceBook) {
                    store.aiStore.editAndRegenerateLocal(conv, msgId, prompt, store.positionKey, store.isDeviceBook, store.revisionId, store.server, store.assistantModeId, modePrompt) { job ->
                        store.updateStream(job.content, toolStatusLabel(job.tool), streamKey, completing = job.state != InstanceAiJob.State.RUNNING)
                    }
                } else {
                    val server = store.server ?: return@launch
                    val bookId = store.serverBookId ?: return@launch
                    store.aiStore.editAndRegenerateServer(conv, msgId, prompt, store.positionKey, bookId, server) { job ->
                        store.updateStream(job.content, toolStatusLabel(job.tool), streamKey, completing = job.state != InstanceAiJob.State.RUNNING)
                    }
                }
                store.finishStream(updated, streamKey)
                loadLatestRevisionsIfNeeded(updated)
            } catch (_: CancellationException) {
                store.endStream(streamKey)
            } catch (e: Exception) {
                store.endStream(streamKey)
                store.errorMessage = formatAiError(context, e)
            }
        }
    }

    fun selectRevision(rev: InstanceAiMessageRevision) {
        val conv = store.activeConversation ?: return
        if (!conv.serverBacked) {
            runCatching { store.aiStore.selectLocalRevision(conv.id, rev.id) }.onSuccess { updated ->
                store.activeConversation = updated
                val list = store.conversations.toMutableList()
                val idx = list.indexOfFirst { it.id == updated.id }
                if (idx >= 0) {
                    list[idx] = updated
                    store.conversations = list
                }
                scope.launch { loadLatestRevisionsIfNeeded(updated) }
            }
            return
        }
        val threadId = conv.serverThreadId ?: return
        val server = store.server ?: return
        val prevConv = conv
        val prevRevs = store.latestRevisions
        val nextMessages = conv.messages.toMutableList()
        val lastA = nextMessages.indexOfLast { it.role == ReaderAiMessage.Role.ASSISTANT }
        if (lastA >= 0) {
            val old = nextMessages[lastA]
            nextMessages[lastA] = old.copy(
                id = rev.id,
                revisionGroupId = rev.revisionGroupId,
                revision = rev.revision,
                content = rev.content,
                citations = rev.citations,
                aborted = rev.aborted,
                selected = true,
            )
        }
        store.activeConversation = conv.copy(messages = nextMessages)
        store.latestRevisions = store.latestRevisions.map { it.copy(selected = it.id == rev.id) }
        store.revisionSyncJob?.cancel()
        store.revisionSyncJob = scope.launch {
            try {
                store.aiStore.selectRevision(threadId, rev.id, server)
                server.invalidateAiThreadCaches(threadId = threadId)
            } catch (_: CancellationException) {
                // Superseded.
            } catch (e: Exception) {
                store.activeConversation = prevConv
                store.latestRevisions = prevRevs
                store.errorMessage = formatAiError(context, e)
            }
        }
    }

    fun cancelGeneration() {
        store.activeGenerationJob?.cancel()
        store.activeGenerationJob = null
        val target = store.activeConversation
        store.endStream()
        if (target != null) {
            scope.launch {
                runCatching {
                    store.aiStore.cancel(target.id, store.positionKey, store.isDeviceBook, store.serverBookId, store.server)
                    reloadConversations()
                }.onFailure { e ->
                    if (e !is CancellationException) store.errorMessage = formatAiError(context, e)
                }
            }
        }
    }

    // Initial load
    LaunchedEffect(store.positionKey, store.server) {
        if (store.isSending) return@LaunchedEffect
        val alreadyLoaded = store.hasLoadedOnce
        reloadConversations()
        val rememberedId = store.aiStore.lastActiveConversationId(store.positionKey, store.server?.account)
        if (!alreadyLoaded && rememberedId != null && store.activeConversation == null && !store.isDeviceBook && store.server != null) {
            store.loadingInitialThreads = true
        }
        try {
            if (!alreadyLoaded && rememberedId != null && store.activeConversation == null) {
                store.conversations.firstOrNull { it.id == rememberedId }?.let { loadConversationIfNeeded(it) }
            }
            val capsJob = async { reloadCapabilities(force = false) }
            val threadsJob = async { reloadServerThreadsIfNeeded() }
            capsJob.await()
            threadsJob.await()
            if (!alreadyLoaded && store.activeConversation == null && rememberedId != null) {
                store.conversations.firstOrNull { it.id == rememberedId }?.let { loadConversationIfNeeded(it) }
            } else {
                store.activeConversation?.takeIf { it.serverBacked }?.let {
                    loadConversationIfNeeded(it, showLoading = it.messages.isEmpty())
                }
            }
            val active = store.activeConversation
            if (active != null && active.pending != null &&
                (activeOption != null || (active.pending.jobId != null && !store.instanceStatusFailed))
            ) {
                resumePending(active)
            }
        } finally {
            store.loadingInitialThreads = false
            store.hasLoadedOnce = true
        }
    }

    // Auto-scroll when timeline grows or streaming updates
    LaunchedEffect(timeline.size) {
        if (timeline.isEmpty()) return@LaunchedEffect
        if (isAtLatest || store.isSending || !listState.canScrollForward) {
            listState.animateScrollToItem(timeline.lastIndex)
            hasPendingLatest = false
        } else {
            hasPendingLatest = true
        }
    }
    LaunchedEffect(store.streamingText) {
        if (store.isSending && timeline.isNotEmpty()) {
            if (isAtLatest || !listState.canScrollForward) listState.scrollToItem(timeline.lastIndex)
            else hasPendingLatest = true
        }
    }
    // Re-anchor to bottom when switching sheet detent while at latest
    LaunchedEffect(sheetState.currentValue) {
        store.expandedDetent = sheetState.currentValue == SheetValue.Expanded
        if (isAtLatest && timeline.isNotEmpty()) {
            listState.scrollToItem(timeline.lastIndex)
        }
    }

    BookdockDetentSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.groupedCanvas,
    ) {
        BookdockLocalContextMenuHost {
            val contextMenu = LocalBookdockContextMenu.current
            Box(
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header: mode switcher (left) + new chat + more menu (right)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            Row(
                                modifier = Modifier
                                    .clip(BookdockShapeTokens.control)
                                    .clickable(role = Role.Button) { modeMenuOpen = true }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = currentModeLabel,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    imageVector = Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            BookdockPopupMenu(expanded = modeMenuOpen, onDismissRequest = { modeMenuOpen = false }) {
                                if (store.assistantModes.isEmpty()) {
                                    BookdockMenuItem(text = stringResource(R.string.ai_mode_default), selected = true, onClick = { modeMenuOpen = false })
                                } else {
                                    store.assistantModes.forEach { mode ->
                                        BookdockMenuItem(
                                            text = mode.name,
                                            selected = mode.id == store.assistantModeId,
                                            onClick = {
                                                modeMenuOpen = false
                                                store.assistantModeId = mode.id
                                                store.persistSettings(scope)
                                            },
                                        )
                                    }
                                }
                                BookdockMenuDivider()
                                BookdockMenuItem(
                                    text = stringResource(R.string.ai_manage_modes),
                                    leadingIcon = { Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        modeMenuOpen = false
                                        showModeManager = true
                                    },
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        BookdockIconButton(
                            icon = SquareAndPencilIcon,
                            contentDescription = stringResource(R.string.ai_new_conversation),
                            onClick = ::startNewConversation,
                        )

                        Box {
                            BookdockIconButton(
                                icon = Icons.Outlined.MoreHoriz,
                                contentDescription = stringResource(R.string.ai_more),
                                onClick = { moreMenuOpen = true },
                            )
                            BookdockPopupMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.ai_history_title),
                                    trailingIcon = { Icon(Icons.Outlined.History, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                    onClick = { moreMenuOpen = false; showHistory = true },
                                )
                                store.activeConversation?.let { active ->
                                    BookdockMenuDivider()
                                    BookdockMenuItem(
                                        text = stringResource(R.string.ai_rename_conversation),
                                        trailingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                        onClick = {
                                            moreMenuOpen = false
                                            renameDraft = active.title.orEmpty()
                                            pendingRenameConversation = active
                                        },
                                    )
                                }
                                BookdockMenuDivider()
                                BookdockMenuItem(
                                    text = stringResource(R.string.ai_export_conversation),
                                    trailingIcon = { Icon(Icons.Outlined.IosShare, contentDescription = null, tint = if (store.committedMessages.isNotEmpty()) colors.ink else colors.inkTertiary, modifier = Modifier.size(18.dp)) },
                                    enabled = store.committedMessages.isNotEmpty(),
                                    onClick = {
                                        moreMenuOpen = false
                                        val userRole = resources.getString(R.string.ai_export_role_user)
                                        val assistantRole = resources.getString(R.string.ai_export_role_assistant)
                                        exportText = store.committedMessages.joinToString("\n\n---\n\n") { m ->
                                            val role = if (m.role == ReaderAiMessage.Role.USER) userRole else assistantRole
                                            "## $role\n\n${m.content}"
                                        }
                                    },
                                )
                                BookdockMenuGroupDivider()
                                if (!store.isDeviceBook) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.ai_scope_to_here),
                                        leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                        selected = store.readingScope != "full_book",
                                        onClick = {
                                            moreMenuOpen = false
                                            store.readingScope = "to_here"
                                            store.persistSettings(scope)
                                        },
                                    )
                                    BookdockMenuDivider()
                                    BookdockMenuItem(
                                        text = stringResource(R.string.ai_scope_full_book),
                                        leadingIcon = { Icon(Icons.Outlined.MenuBook, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                        selected = store.readingScope == "full_book",
                                        onClick = {
                                            moreMenuOpen = false
                                            store.readingScope = "full_book"
                                            store.persistSettings(scope)
                                        },
                                    )
                                    BookdockMenuGroupDivider()
                                }
                                BookdockMenuItem(
                                    text = stringResource(R.string.ai_settings_title),
                                    trailingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                    onClick = { moreMenuOpen = false; showSettings = true },
                                )
                                store.activeConversation?.let { active ->
                                    BookdockMenuGroupDivider()
                                    BookdockMenuItem(
                                        text = stringResource(R.string.ai_delete_current_conversation),
                                        trailingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = colors.destructive, modifier = Modifier.size(18.dp)) },
                                        destructive = true,
                                        onClick = {
                                            moreMenuOpen = false
                                            pendingDeleteConversation = active
                                        },
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

                    // Main body: unconfigured empty state OR chat list
                    if (!store.loadingCapabilities && store.options.isEmpty() && store.activeConversation == null) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = colors.inkTertiary, modifier = Modifier.size(32.dp))
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = stringResource(if (store.instanceStatusFailed) R.string.ai_no_models_server_failed else R.string.ai_chat_no_models),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                            Spacer(Modifier.height(16.dp))
                            BookdockPrimaryButton(
                                onClick = {
                                    if (store.instanceStatusFailed) scope.launch { reloadCapabilities(force = true) }
                                    else showSettings = true
                                },
                            ) {
                                Text(stringResource(if (store.instanceStatusFailed) R.string.action_retry else R.string.ai_configure_models))
                            }
                        }
                    } else {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            if (timeline.isEmpty() && store.errorMessage == null) {
                                if (store.loadingInitialThreads || store.loadingConversationId != null) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        BookdockSpinner(size = 22.dp, strokeWidth = 2.dp, color = colors.inkSecondary)
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier.fillMaxSize(),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = colors.inkTertiary, modifier = Modifier.size(26.dp))
                                        Spacer(Modifier.height(8.dp))
                                        Text(stringResource(R.string.ai_empty_hint), fontSize = 14.sp, color = colors.inkSecondary)
                                    }
                                }
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom),
                                ) {
                                    items(timeline, key = { it.id }) { item ->
                                        when (item) {
                                            is ReaderAiTimelineItem.Message -> {
                                                AiMessageRow(
                                                    message = item.message,
                                                    messageKey = item.id,
                                                    isLatestAssistant = item.isLatestAssistant,
                                                    isLatestEditableUser = item.isLatestEditableUser,
                                                    precedingContext = item.precedingUserContext,
                                                    isEditing = editingMessageId == item.id,
                                                    editDraft = editDraft,
                                                    onEditDraftChange = { editDraft = it },
                                                    onStartEdit = {
                                                        editingMessageId = item.id
                                                        editDraft = item.message.content
                                                    },
                                                    onCancelEdit = {
                                                        editingMessageId = null
                                                        editDraft = ""
                                                    },
                                                    onSubmitEdit = { submitEditedMessage(item.message) },
                                                    basisExpanded = item.id in store.expandedBasisIds,
                                                    onToggleBasis = {
                                                        store.expandedBasisIds = if (item.id in store.expandedBasisIds) {
                                                            store.expandedBasisIds - item.id
                                                        } else store.expandedBasisIds + item.id
                                                    },
                                                    quotesExpanded = item.id in store.expandedQuoteIds,
                                                    onToggleQuotes = {
                                                        store.expandedQuoteIds = if (item.id in store.expandedQuoteIds) {
                                                            store.expandedQuoteIds - item.id
                                                        } else store.expandedQuoteIds + item.id
                                                    },
                                                    savedAsIdea = item.id in store.savedIdeaIds,
                                                    revisions = if (item.isLatestAssistant) store.latestRevisions else emptyList(),
                                                    selectingRevision = store.selectingRevision,
                                                    onSelectRevision = ::selectRevision,
                                                    canRegenerate = item.isLatestAssistant && !store.isSending &&
                                                        (store.activeConversation?.serverBacked == true ||
                                                            store.activeConversation?.destination?.source == ReaderAiDestination.Source.DEVICE ||
                                                            store.isDeviceBook) &&
                                                        store.committedMessages.lastOrNull { it.role == ReaderAiMessage.Role.USER }?.retry != null,
                                                    onRegenerate = ::regenerateLatest,
                                                    onCopy = {
                                                        clipboard.setText(AnnotatedString(item.message.content))
                                                        showToast(resources.getString(R.string.state_copied))
                                                    },
                                                    onSaveIdea = { ctx ->
                                                        runCatching {
                                                            onSaveAsIdea(item.message.content, ctx) {
                                                                store.savedIdeaIds = store.savedIdeaIds + item.id
                                                                showToast(resources.getString(R.string.ai_saved_as_idea))
                                                            }
                                                        }.onFailure { store.errorMessage = formatAiError(context, it) }
                                                    },
                                                    onCitationTap = onJumpToCitation,
                                                    contextMenu = contextMenu,
                                                )
                                            }
                                            is ReaderAiTimelineItem.Streaming -> {
                                                AiStreamingBubble(
                                                    text = item.text,
                                                    toolStatus = item.toolStatus,
                                                    completing = item.completing,
                                                )
                                            }
                                        }
                                    }
                                    store.errorMessage?.let { err ->
                                        item(key = "error-banner") {
                                            Text(
                                                text = err,
                                                fontSize = 12.5.sp,
                                                color = colors.destructive,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(BookdockShapeTokens.control)
                                                    .background(colors.destructive.copy(alpha = 0.08f))
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            // Floating "Back to latest / New reply" pill
                            androidx.compose.animation.AnimatedVisibility(
                                visible = timeline.isNotEmpty() && (!isAtLatest || hasPendingLatest),
                                enter = fadeIn(),
                                exit = fadeOut(),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 10.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surface)
                                        .border(0.5.dp, colors.cardBorder, CircleShape)
                                        .clickable(onClickLabel = stringResource(if (hasPendingLatest) R.string.ai_view_reply else R.string.ai_scroll_to_latest)) {
                                            scope.launch {
                                                if (timeline.isNotEmpty()) listState.animateScrollToItem(timeline.lastIndex)
                                                hasPendingLatest = false
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Outlined.ArrowDownward, contentDescription = null, tint = colors.ink, modifier = Modifier.size(13.dp))
                                    Text(
                                        text = stringResource(if (hasPendingLatest) R.string.ai_new_reply_pill else R.string.ai_scroll_to_latest),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                    )
                                }
                            }
                        }

                        // Recovery bar
                        if (!store.loadingCapabilities && !store.isSending) {
                            when {
                                store.accessDenied -> RecoveryBar(stringResource(R.string.ai_recovery_access_denied))
                                store.activeConversation != null && activeOption == null -> RecoveryBar(
                                    message = stringResource(R.string.ai_recovery_model_unavailable),
                                    actions = listOf(
                                        stringResource(R.string.ai_settings_title) to { showSettings = true },
                                        stringResource(R.string.ai_new_conversation) to ::startNewConversation,
                                    ),
                                )
                                store.activeConversation?.pending != null -> RecoveryBar(
                                    message = stringResource(R.string.ai_recovery_pending),
                                    actions = listOf(
                                        stringResource(R.string.action_retry) to {
                                            scope.launch {
                                                reloadCapabilities(force = true)
                                                store.activeConversation?.takeIf { it.pending != null }?.let { resumePending(it) }
                                            }
                                        },
                                        stringResource(R.string.ai_new_conversation) to ::startNewConversation,
                                    ),
                                )
                                store.instanceStatusFailed && store.activeConversation == null -> RecoveryBar(
                                    message = stringResource(R.string.ai_no_models_server_failed),
                                    actions = listOf(
                                        stringResource(R.string.action_retry) to { scope.launch { reloadCapabilities(force = true) } },
                                    ),
                                )
                            }
                        }

                        // Slash commands popup
                        if (!store.isSending && slashQuery != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .clip(ContinuousRoundedCornerShape(14.dp))
                                    .background(colors.surface)
                                    .border(0.5.dp, colors.cardBorder, ContinuousRoundedCornerShape(14.dp))
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                if (slashCommands.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.ai_no_matching_commands),
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    )
                                } else {
                                    slashCommands.forEach { item ->
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    store.inputText = item.command.prompt
                                                    store.draftedCommand = item
                                                    if ((item.command.scope == app.bookdock.android.model.ReaderAiCommand.Scope.READING ||
                                                            item.command.prompt.contains("{CHAPTER}")) &&
                                                        currentChapterIndex != null &&
                                                        currentChapterIndex !in store.selectedChapterIndices
                                                    ) {
                                                        store.selectedChapterIndices = store.selectedChapterIndices + currentChapterIndex
                                                    }
                                                    store.schedulePanelMemorySave(scope)
                                                    runCatching { composerFocusRequester.requestFocus() }
                                                }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                        ) {
                                            Text(item.command.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                                            Text(item.command.prompt, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }

                        // Composer
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surface)
                                .navigationBarsPadding(),
                        ) {
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

                            if (store.attachedSelection != null || store.selectedChapterIndices.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    store.attachedSelection?.let { sel ->
                                        AttachmentChip(
                                            title = sel.text,
                                            icon = Icons.Outlined.FormatQuote,
                                            highlighted = true,
                                            onRemove = {
                                                store.attachedSelection = null
                                                store.schedulePanelMemorySave(scope)
                                            },
                                        )
                                    }
                                    store.selectedChapterIndices.forEach { idx ->
                                        val title = chapters.getOrNull(idx)?.title
                                            ?: resources.getString(R.string.ai_chapter_fmt, idx + 1)
                                        AttachmentChip(
                                            title = title,
                                            icon = Icons.Outlined.Description,
                                            highlighted = false,
                                            onRemove = {
                                                store.selectedChapterIndices = store.selectedChapterIndices.filter { it != idx }
                                                store.schedulePanelMemorySave(scope)
                                            },
                                        )
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                                    .clip(ContinuousRoundedCornerShape(18.dp))
                                    .background(colors.surfaceMuted)
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    if (store.inputText.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.ai_composer_placeholder),
                                            fontSize = 14.5.sp,
                                            color = colors.inkTertiary,
                                            modifier = Modifier.padding(vertical = 4.dp),
                                        )
                                    }
                                    BasicTextField(
                                        value = store.inputText,
                                        onValueChange = {
                                            store.inputText = it
                                            store.schedulePanelMemorySave(scope)
                                        },
                                        enabled = !store.accessDenied,
                                        textStyle = TextStyle(color = colors.ink, fontSize = 14.5.sp, lineHeight = 20.sp),
                                        cursorBrush = SolidColor(colors.ink),
                                        maxLines = 4,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(composerFocusRequester)
                                            .onFocusChanged { state ->
                                                // Mirror iOS: auto-expand to full height when typing.
                                                if (state.isFocused && sheetState.currentValue != SheetValue.Expanded) {
                                                    scope.launch { runCatching { sheetState.expand() } }
                                                }
                                            }
                                            .padding(vertical = 4.dp),
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    BookdockIconButton(
                                        icon = Icons.Outlined.AttachFile,
                                        contentDescription = stringResource(R.string.ai_attach_chapters),
                                        enabled = chapters.isNotEmpty(),
                                        onClick = { showChapterPicker = true },
                                        tint = if (store.selectedChapterIndices.isEmpty()) colors.inkSecondary else colors.ink,
                                        iconSize = 18.5.dp,
                                    )
                                    BookdockIconButton(
                                        icon = Icons.Outlined.Build,
                                        contentDescription = stringResource(R.string.ai_tools_title),
                                        onClick = { showToolsSheet = true },
                                        tint = if (enabledToolCount == 0) colors.inkSecondary else colors.ink,
                                        iconSize = 18.dp,
                                    )
                                    Box(
                                        modifier = Modifier.weight(1f),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        if (store.loadingCapabilities && activeOption == null) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                BookdockSpinner(size = 12.dp, strokeWidth = 1.5.dp, color = colors.inkSecondary)
                                                Text(stringResource(R.string.ai_loading_models), fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1)
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .clickable(enabled = store.options.size > 1 && !store.loadingCapabilities) {
                                                        showModelPicker = true
                                                    }
                                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                AIBrandIcon(
                                                    name = activeOption?.name ?: currentModelLabel,
                                                    modelId = activeOption?.modelId,
                                                    provider = activeOption?.connectionName,
                                                    size = 18.dp,
                                                )
                                                Text(
                                                    text = currentModelLabel,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = if (store.options.size > 1) colors.ink else colors.inkSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (store.options.size > 1) {
                                                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    val composerHaptics = LocalHapticFeedback.current
                                    val actionInteraction = remember { MutableInteractionSource() }
                                    val actionPressed by actionInteraction.collectIsPressedAsState()
                                    val actionScale by animateFloatAsState(
                                        targetValue = if (actionPressed) 0.90f else 1f,
                                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 600f),
                                        label = "aiSendStopScale",
                                    )
                                    if (store.isSending) {
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .graphicsLayer { scaleX = actionScale; scaleY = actionScale }
                                                .clip(CircleShape)
                                                .background(colors.ink)
                                                .clickable(
                                                    interactionSource = actionInteraction,
                                                    indication = null,
                                                    onClick = {
                                                        composerHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        cancelGeneration()
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Stop,
                                                contentDescription = stringResource(R.string.ai_stop),
                                                tint = colors.surface,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        val sendEnabled = canSend && trimmedDraft.isNotEmpty()
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .graphicsLayer {
                                                    val s = if (sendEnabled) actionScale else 1f
                                                    scaleX = s
                                                    scaleY = s
                                                }
                                                .clip(CircleShape)
                                                .background(if (sendEnabled) colors.ink else colors.inkTertiary.copy(alpha = 0.3f))
                                                .clickable(
                                                    enabled = sendEnabled,
                                                    interactionSource = actionInteraction,
                                                    indication = null,
                                                    onClick = {
                                                        composerHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        submitDraft()
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.ArrowUpward,
                                                contentDescription = stringResource(R.string.ai_send),
                                                tint = colors.surface,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Inline toast
                if (toastMessage != null) {
                    Text(
                        text = toastMessage.orEmpty(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 58.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(0.5.dp, colors.cardBorder, CircleShape)
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }

    // Subsheets
    if (showSettings) {
        BookdockDetentSheet(
            onDismissRequest = {
                showSettings = false
                scope.launch { reloadCapabilities(force = true) }
            },
        ) {
            Box(Modifier.fillMaxSize()) {
                AiSettingsScreen(
                    server = store.server,
                    aiStore = store.aiStore,
                    inSheet = true,
                    onBack = {
                        showSettings = false
                        scope.launch { reloadCapabilities(force = true) }
                    },
                )
            }
        }
    }

    if (showHistory) {
        ReaderAiHistorySheet(
            conversations = store.conversations,
            activeId = store.activeConversation?.id,
            onDismiss = {
                showHistory = false
                val followUp = queuedFollowUp
                queuedFollowUp = null
                when (followUp) {
                    is HistoryFollowUp.Rename -> {
                        renameDraft = followUp.conversation.title.orEmpty()
                        pendingRenameConversation = followUp.conversation
                    }
                    is HistoryFollowUp.Delete -> pendingDeleteConversation = followUp.conversation
                    null -> Unit
                }
            },
            onSelect = { item ->
                showHistory = false
                store.endStream()
                store.hydratedSettingsThreadId = null
                store.activeConversation = item
                store.aiStore.setLastActiveConversationId(item.id, store.positionKey, store.server?.account)
                applyConversationSettings(item)
                store.latestRevisions = emptyList()
                store.errorMessage = null
                editingMessageId = null
                scope.launch {
                    if (item.serverBacked && item.messages.isEmpty()) loadConversationIfNeeded(item)
                    else {
                        loadLatestRevisionsIfNeeded(item)
                        if (item.pending != null && (activeOption != null || (item.pending.jobId != null && !store.instanceStatusFailed))) {
                            resumePending(item)
                        }
                    }
                }
            },
            onRename = { item ->
                queuedFollowUp = HistoryFollowUp.Rename(item)
                showHistory = false
            },
            onDelete = { item ->
                queuedFollowUp = HistoryFollowUp.Delete(item)
                showHistory = false
            },
            onNew = {
                showHistory = false
                startNewConversation()
            },
        )
    }

    if (showChapterPicker) {
        ReaderAiChapterPickerSheet(
            chapters = chapters,
            selectedIndices = store.selectedChapterIndices,
            currentChapterIndex = currentChapterIndex,
            showsFutureWarning = store.readingScope != "full_book",
            onSelectionChange = { next ->
                store.selectedChapterIndices = next
                store.schedulePanelMemorySave(scope)
            },
            onDismiss = { showChapterPicker = false },
        )
    }

    if (showToolsSheet) {
        ReaderAiToolsSheet(
            tools = availableTools,
            enabledTools = store.enabledTools,
            onToggle = { id, enabled ->
                store.enabledTools = if (enabled) {
                    if (id in store.enabledTools) store.enabledTools else store.enabledTools + id
                } else {
                    store.enabledTools.filter { it != id }
                }
                store.persistSettings(scope)
            },
            onDismiss = { showToolsSheet = false },
        )
    }

    if (showModeManager) {
        ReaderAiModeManagerSheet(
            initialModes = store.assistantModes,
            selectedModeId = store.assistantModeId,
            onSave = { custom, defaultMode, resetDefault ->
                val server = store.server
                val updated = if (server != null && server.account != null) {
                    server.updateAiAssistantModes(custom, defaultMode, resetDefault)
                } else {
                    store.aiStore.saveDeviceAssistantModes(custom, defaultMode, resetDefault)
                }
                store.assistantModes = updated
                if (updated.none { it.id == store.assistantModeId }) {
                    store.assistantModeId = updated.firstOrNull()?.id ?: "assistant"
                }
                updated
            },
            onDismiss = { showModeManager = false },
        )
    }

    exportText?.let { text ->
        ReaderAiExportSheet(text = text, onDismiss = { exportText = null })
    }

    if (showModelPicker) {
        ReaderAiModelPickerSheet(
            options = store.options,
            selectedDestination = activeOption?.destination,
            onSelect = { opt ->
                showModelPicker = false
                val active = store.activeConversation
                if (active != null && active.messages.isNotEmpty() && active.destination != opt.destination) {
                    pendingModelSwitch = opt
                } else {
                    applyModelSwitch(opt)
                }
            },
            onDismiss = { showModelPicker = false },
        )
    }

    pendingModelSwitch?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingModelSwitch = null },
            title = stringResource(R.string.ai_switch_model_title),
            message = stringResource(R.string.ai_switch_model_message_fmt, target.connectionName, target.name),
            actions = {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = { pendingModelSwitch = null },
                    trailingText = stringResource(R.string.ai_switch_model_action_fmt, target.name),
                    onTrailingClick = {
                        applyModelSwitch(target)
                        pendingModelSwitch = null
                    },
                )
            },
        )
    }

    pendingDeleteConversation?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingDeleteConversation = null },
            title = stringResource(R.string.ai_delete_conversation_title),
            message = stringResource(R.string.ai_delete_irreversible),
            actions = {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = { pendingDeleteConversation = null },
                    trailingText = stringResource(R.string.ai_delete_conversation_action),
                    trailingDestructive = true,
                    onTrailingClick = {
                        pendingDeleteConversation = null
                        scope.launch {
                            try {
                                if (target.serverBacked && target.serverThreadId != null && store.server != null) {
                                    store.server.deleteAiThread(target.serverThreadId)
                                } else {
                                    store.aiStore.deleteConversation(target.id)
                                }
                                store.conversations = store.conversations.filter { it.id != target.id }
                                if (store.activeConversation?.id == target.id) {
                                    store.activeConversation = null
                                    store.aiStore.setLastActiveConversationId(null, store.positionKey, store.server?.account)
                                    store.latestRevisions = emptyList()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                store.errorMessage = formatAiError(context, e)
                            }
                        }
                    },
                )
            },
        )
    }

    pendingRenameConversation?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingRenameConversation = null },
            title = stringResource(R.string.ai_rename_conversation),
            body = {
                BookdockDialogTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    placeholder = stringResource(R.string.ai_conversation_title_hint),
                    autoFocus = true,
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            },
            actions = {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = { pendingRenameConversation = null },
                    trailingText = stringResource(R.string.action_save),
                    trailingEnabled = renameDraft.trim().isNotEmpty(),
                    onTrailingClick = {
                        val trimmed = renameDraft.trim()
                        val prev = target.title
                        pendingRenameConversation = null
                        fun applyTitle(t: String?) {
                            store.conversations = store.conversations.map { if (it.id == target.id) it.copy(title = t) else it }
                            if (store.activeConversation?.id == target.id) {
                                store.activeConversation = store.activeConversation?.copy(title = t)
                            }
                        }
                        applyTitle(trimmed)
                        if (target.serverBacked && target.serverThreadId != null && store.server != null) {
                            scope.launch {
                                try {
                                    store.server.updateAiThreadTitle(target.serverThreadId, trimmed)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    applyTitle(prev)
                                    store.errorMessage = formatAiError(context, e)
                                }
                            }
                        } else {
                            runCatching { store.aiStore.renameLocalConversation(target.id, trimmed) }
                                .onFailure {
                                    applyTitle(prev)
                                    store.errorMessage = formatAiError(context, it)
                                }
                        }
                    },
                )
            },
        )
    }
}

@Composable
private fun RecoveryBar(message: String, actions: List<Pair<String, () -> Unit>> = emptyList()) {
    val colors = BookdockTheme.colors
    Column(modifier = Modifier.fillMaxWidth().background(colors.surface)) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(message, fontSize = 12.5.sp, color = colors.inkSecondary, modifier = Modifier.weight(1f))
            actions.forEach { (label, onClick) ->
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .clickable(onClick = onClick)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private val SquareAndPencilIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "SquareAndPencil",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(11f, 4f)
            horizontalLineTo(6f)
            curveTo(4.895f, 4f, 4f, 4.895f, 4f, 6f)
            verticalLineTo(18f)
            curveTo(4f, 19.105f, 4.895f, 20f, 6f, 20f)
            horizontalLineTo(18f)
            curveTo(19.105f, 20f, 20f, 19.105f, 20f, 18f)
            verticalLineTo(13f)
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(18.5f, 3.5f)
            curveTo(19.328f, 2.672f, 20.672f, 2.672f, 21.5f, 3.5f)
            curveTo(22.328f, 4.328f, 22.328f, 5.672f, 21.5f, 6.5f)
            lineTo(12f, 16f)
            lineTo(8.5f, 16.5f)
            lineTo(9f, 13f)
            close()
        }
    }.build()
}

@Composable
private fun AttachmentChip(title: String, icon: ImageVector, highlighted: Boolean, onRemove: () -> Unit) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (highlighted) colors.ink.copy(alpha = 0.12f) else colors.surfaceMuted)
            .clickable(onClick = onRemove)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.ink, modifier = Modifier.size(13.dp))
        Text(title, fontSize = 12.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ai_remove_attachment), tint = colors.inkSecondary, modifier = Modifier.size(12.dp))
    }
}

@Composable
private fun AiStreamingBubble(text: String, toolStatus: String?, completing: Boolean) {
    val colors = BookdockTheme.colors
    Row(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .clip(ContinuousRoundedCornerShape(18.dp))
                .background(colors.surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (text.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!completing) {
                        BookdockSpinner(size = 14.dp, strokeWidth = 1.8.dp, color = colors.inkSecondary)
                    }
                    Text(toolStatus ?: stringResource(R.string.ai_thinking), fontSize = 14.sp, color = colors.inkSecondary)
                }
            } else {
                AiMarkdownView(content = text)
                if (!completing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BookdockSpinner(size = 12.dp, strokeWidth = 1.5.dp, color = colors.inkSecondary)
                        if (toolStatus != null) Text(toolStatus, fontSize = 12.sp, color = colors.inkSecondary)
                    }
                }
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AiMessageRow(
    message: ReaderAiMessage,
    messageKey: String,
    isLatestAssistant: Boolean,
    isLatestEditableUser: Boolean,
    precedingContext: ReaderAiContext?,
    isEditing: Boolean,
    editDraft: String,
    onEditDraftChange: (String) -> Unit,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSubmitEdit: () -> Unit,
    basisExpanded: Boolean,
    onToggleBasis: () -> Unit,
    quotesExpanded: Boolean,
    onToggleQuotes: () -> Unit,
    savedAsIdea: Boolean,
    revisions: List<InstanceAiMessageRevision>,
    selectingRevision: Boolean,
    onSelectRevision: (InstanceAiMessageRevision) -> Unit,
    canRegenerate: Boolean,
    onRegenerate: () -> Unit,
    onCopy: () -> Unit,
    onSaveIdea: (ReaderAiContext?) -> Unit,
    onCitationTap: (InstanceAiCitation) -> Unit,
    contextMenu: app.bookdock.android.ui.components.BookdockContextMenuController?,
) {
    val colors = BookdockTheme.colors
    val resources = LocalResources.current
    val isUser = message.role == ReaderAiMessage.Role.USER
    val canSaveIdea = !isUser && message.content.isNotEmpty() && !message.aborted &&
        precedingContext?.cfiRange?.isNotEmpty() == true && precedingContext.cfiRange != "none"
    val anchor = remember(messageKey) { ContextMenuAnchorBounds() }

    Row(modifier = Modifier.fillMaxWidth()) {
        if (isUser) Spacer(Modifier.width(44.dp))
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isUser) {
                UserQuoteChips(
                    context = message.context,
                    expanded = quotesExpanded,
                    onToggle = onToggleQuotes,
                    onJump = onCitationTap,
                )
            }

            if (isEditing) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ContinuousRoundedCornerShape(16.dp))
                        .background(colors.surfaceMuted)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    BookdockTextField(
                        value = editDraft,
                        onValueChange = onEditDraftChange,
                        placeholder = stringResource(R.string.ai_edit_question_hint),
                        singleLine = false,
                        maxLines = 6,
                        bordered = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.action_cancel),
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.clickable(onClick = onCancelEdit).padding(4.dp),
                        )
                        Text(
                            text = stringResource(R.string.ai_regenerate),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (editDraft.trim().isNotEmpty()) colors.ink else colors.inkTertiary,
                            modifier = Modifier
                                .clickable(enabled = editDraft.trim().isNotEmpty(), onClick = onSubmitEdit)
                                .padding(4.dp),
                        )
                    }
                }
            } else if (isUser) {
                val promptAnnotated = remember(message.content, colors.ink) {
                    buildUserPromptAnnotated(message.content, colors.ink)
                }
                Box(
                    modifier = Modifier
                        .contextMenuAnchor(anchor)
                        .clip(ContinuousRoundedCornerShape(18.dp))
                        .background(colors.surfaceMuted)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                contextMenu?.show(
                                    BookdockContextMenuRequest(
                                        anchorBounds = anchor.rect,
                                        previewScale = 1.03f,
                                        preview = {
                                            Text(
                                                promptAnnotated,
                                                fontSize = 14.5.sp,
                                                color = colors.ink,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.background(colors.surfaceMuted).padding(horizontal = 14.dp, vertical = 10.dp),
                                            )
                                        },
                                        menuContent = { _, runAfterDismiss ->
                                            if (message.content.isNotEmpty()) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.action_copy),
                                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                    onClick = { runAfterDismiss(onCopy) },
                                                )
                                            }
                                            if (isLatestEditableUser) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.ai_edit_and_ask),
                                                    leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                    onClick = { runAfterDismiss(onStartEdit) },
                                                )
                                            }
                                        },
                                    ),
                                )
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(promptAnnotated, fontSize = 14.5.sp, lineHeight = 21.sp, color = colors.ink)
                }
            } else {
                Column(
                    modifier = Modifier
                        .contextMenuAnchor(anchor)
                        .clip(ContinuousRoundedCornerShape(18.dp))
                        .background(colors.surface)
                        .combinedClickable(
                            onClick = {},
                            onLongClick = {
                                contextMenu?.show(
                                    BookdockContextMenuRequest(
                                        anchorBounds = anchor.rect,
                                        previewScale = 1.03f,
                                        preview = {
                                            Text(
                                                message.content,
                                                fontSize = 14.sp,
                                                color = colors.ink,
                                                maxLines = 5,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.background(colors.surface).padding(horizontal = 14.dp, vertical = 10.dp),
                                            )
                                        },
                                        menuContent = { _, runAfterDismiss ->
                                            if (message.content.isNotEmpty()) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.action_copy),
                                                    leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                    onClick = { runAfterDismiss(onCopy) },
                                                )
                                            }
                                            if (canSaveIdea) {
                                                BookdockMenuItem(
                                                    text = stringResource(if (savedAsIdea) R.string.ai_saved_as_idea else R.string.ai_save_as_idea),
                                                    leadingIcon = { Icon(Icons.Outlined.Lightbulb, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                    enabled = !savedAsIdea,
                                                    onClick = { runAfterDismiss { onSaveIdea(precedingContext) } },
                                                )
                                            }
                                            if (canRegenerate) {
                                                BookdockMenuItem(
                                                    text = stringResource(R.string.ai_regenerate),
                                                    leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                    onClick = { runAfterDismiss(onRegenerate) },
                                                )
                                            }
                                        },
                                    ),
                                )
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AiMarkdownView(
                        content = message.content,
                        citations = message.citations,
                        onCitationTap = onCitationTap,
                    )
                    if (message.aborted) {
                        Text(stringResource(R.string.ai_stopped), fontSize = 11.sp, color = colors.inkSecondary)
                    }
                }
            }

            if (!isUser) {
                val hasBasis = message.citations.isNotEmpty()
                val showRevs = isLatestAssistant && revisions.size > 1
                if (hasBasis || showRevs) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (hasBasis) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceMuted)
                                    .clickable(onClick = onToggleBasis)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(stringResource(R.string.ai_basis_fmt, message.citations.size), fontSize = 11.5.sp, color = colors.inkSecondary)
                                Icon(
                                    imageVector = if (basisExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                        if (showRevs) {
                            val selectedIdx = revisions.indexOfFirst { it.selected || it.id == message.id }.coerceAtLeast(0)
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceMuted)
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                    contentDescription = stringResource(R.string.ai_prev_revision),
                                    tint = if (selectedIdx > 0 && !selectingRevision) colors.inkSecondary else colors.inkTertiary.copy(alpha = 0.4f),
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable(enabled = selectedIdx > 0 && !selectingRevision) { onSelectRevision(revisions[selectedIdx - 1]) },
                                )
                                Text("${selectedIdx + 1}/${revisions.size}", fontSize = 11.sp, color = colors.inkSecondary)
                                Icon(
                                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = stringResource(R.string.ai_next_revision),
                                    tint = if (selectedIdx < revisions.lastIndex && !selectingRevision) colors.inkSecondary else colors.inkTertiary.copy(alpha = 0.4f),
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable(enabled = selectedIdx < revisions.lastIndex && !selectingRevision) { onSelectRevision(revisions[selectedIdx + 1]) },
                                )
                            }
                        }
                    }
                    if (hasBasis && basisExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(ContinuousRoundedCornerShape(10.dp))
                                .background(colors.surfaceMuted)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            message.citations.forEachIndexed { idx, cite ->
                                val label = when {
                                    cite.sourceType == "annotation" -> cite.chapterTitle.ifEmpty { resources.getString(R.string.ai_note_label) }
                                    cite.chapterTitle.isNotEmpty() -> cite.chapterTitle
                                    else -> resources.getString(R.string.ai_chapter_fmt, cite.chapterIndex + 1)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onCitationTap(cite) },
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text("${idx + 1}", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(cite.excerpt, fontSize = 11.5.sp, color = colors.inkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!isUser) Spacer(Modifier.width(28.dp))
    }
}

@Composable
private fun UserQuoteChips(
    context: ReaderAiContext?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onJump: (InstanceAiCitation) -> Unit,
) {
    if (context == null) return
    val resources = LocalResources.current
    val selection = context.selection.trim()
    val refs = context.chapterReferences.orEmpty()
    val total = (if (selection.isNotEmpty()) 1 else 0) + refs.size
    if (total == 0) return
    val colors = BookdockTheme.colors

    fun jumpToSelection() {
        onJump(
            InstanceAiCitation(
                id = "ctx-sel",
                chapterIndex = context.chapterIndex,
                chapterId = "",
                chapterTitle = context.chapterTitle.orEmpty(),
                startOffset = 0,
                endOffset = 0,
                excerpt = selection,
                sourceType = "book",
                sourceCfi = context.cfiRange,
                quote = selection,
                chapterHref = context.chapterHref,
            ),
        )
    }

    if (total == 1) {
        if (selection.isNotEmpty()) {
            QuoteChip("「$selection」", Icons.Outlined.FormatQuote, ::jumpToSelection)
        } else {
            val ref = refs.first()
            QuoteChip(ref.chapterTitle ?: resources.getString(R.string.ai_chapter_fmt, ref.chapterIndex + 1), Icons.Outlined.Description) {
                onJump(
                    InstanceAiCitation(
                        id = "ctx-ch-${ref.chapterIndex}",
                        chapterIndex = ref.chapterIndex,
                        chapterId = "",
                        chapterTitle = ref.chapterTitle.orEmpty(),
                        startOffset = 0,
                        endOffset = 0,
                        excerpt = "",
                        sourceType = "book",
                        chapterHref = ref.chapterHref,
                    ),
                )
            }
        }
    } else {
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceMuted)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.ai_quotes_fmt, total), fontSize = 11.5.sp, color = colors.inkSecondary)
                Icon(
                    imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(13.dp),
                )
            }
            if (expanded) {
                if (selection.isNotEmpty()) QuoteChip("「$selection」", Icons.Outlined.FormatQuote, ::jumpToSelection)
                refs.forEach { ref ->
                    QuoteChip(ref.chapterTitle ?: resources.getString(R.string.ai_chapter_fmt, ref.chapterIndex + 1), Icons.Outlined.Description) {
                        onJump(
                            InstanceAiCitation(
                                id = "ctx-ch-${ref.chapterIndex}",
                                chapterIndex = ref.chapterIndex,
                                chapterId = "",
                                chapterTitle = ref.chapterTitle.orEmpty(),
                                startOffset = 0,
                                endOffset = 0,
                                excerpt = "",
                                sourceType = "book",
                                chapterHref = ref.chapterHref,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuoteChip(title: String, icon: ImageVector, onClick: () -> Unit) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .clip(ContinuousRoundedCornerShape(8.dp))
            .background(colors.surfaceMuted)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(12.dp))
        Text(title, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
    }
}

private val SLOT_PATTERN = Regex("""\{SELTEXT\}|\{SELPARA\}|\{CHAPTER\}""")

private fun buildUserPromptAnnotated(text: String, ink: Color): AnnotatedString {
    if (!text.contains('{')) return AnnotatedString(text)
    return buildAnnotatedString {
        var cursor = 0
        for (match in SLOT_PATTERN.findAll(text)) {
            if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
            withStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    background = ink.copy(alpha = 0.08f),
                ),
            ) {
                append(" ${match.value} ")
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}
