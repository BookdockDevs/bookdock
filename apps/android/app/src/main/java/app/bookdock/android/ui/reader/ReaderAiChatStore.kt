package app.bookdock.android.ui.reader

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.bookdock.android.data.device.ReaderAiPanelMemory
import app.bookdock.android.data.device.ReaderAiPanelSettings
import app.bookdock.android.data.device.ReaderAiStore
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.updateAiConversationSettings
import app.bookdock.android.data.server.updateAiThreadSettings
import app.bookdock.android.model.InstanceAiConversationSettings
import app.bookdock.android.model.InstanceAiMessageRevision
import app.bookdock.android.model.InstanceAiMode
import app.bookdock.android.model.ReaderAiCommand
import app.bookdock.android.model.ReaderAiCommandChoice
import app.bookdock.android.model.ReaderAiConstants
import app.bookdock.android.model.ReaderAiContext
import app.bookdock.android.model.ReaderAiConversation
import app.bookdock.android.model.ReaderAiDestination
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderAiOption
import app.bookdock.android.model.ServerAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class ReaderAiCommandChoiceItem(
    val id: String,
    val command: ReaderAiCommand,
    val choice: ReaderAiCommandChoice,
)

data class AttachedAiSelection(
    val cfi: String,
    val text: String,
    val chapter: String? = null,
    val spineHref: String? = null,
)

sealed interface ReaderAiStreamMode {
    data class Send(val userMessage: ReaderAiMessage) : ReaderAiStreamMode
    data object Regenerate : ReaderAiStreamMode
    data class Edit(val messageId: String, val editedUserMessage: ReaderAiMessage) : ReaderAiStreamMode
    data object Resume : ReaderAiStreamMode
}

data class ReaderAiChatStreamState(
    val mode: ReaderAiStreamMode,
    val streamedText: String = "",
    val toolStatus: String? = null,
    val completing: Boolean = false,
)

sealed interface ReaderAiTimelineItem {
    val id: String

    data class Message(
        override val id: String,
        val message: ReaderAiMessage,
        val isLatestAssistant: Boolean,
        val isLatestEditableUser: Boolean,
        val precedingUserContext: ReaderAiContext?,
    ) : ReaderAiTimelineItem

    data class Streaming(
        val text: String,
        val toolStatus: String?,
        val completing: Boolean,
    ) : ReaderAiTimelineItem {
        override val id: String = "streaming-assistant"
    }
}

/**
 * Session-scoped state for the reader AI assistant, mirroring iOS `ReaderAIChatStore.swift`.
 * Owned by `ReaderScreen` so closing and reopening the sheet preserves messages and drafts.
 */
@Stable
class ReaderAiChatStore(
    val positionKey: String,
    val isDeviceBook: Boolean,
    val serverBookId: String?,
    val revisionId: String,
    val server: BookDockServer?,
    val aiStore: ReaderAiStore,
    initialSelection: AttachedAiSelection? = null,
) {
    val account: ServerAccount? = server?.account

    var options by mutableStateOf<List<ReaderAiOption>>(emptyList())
    var selectedOption by mutableStateOf<ReaderAiOption?>(null)
    var explicitlySelected by mutableStateOf(false)
    var loadingCapabilities by mutableStateOf(true)
    var instanceStatusFailed by mutableStateOf(false)
    var accessDenied by mutableStateOf(false)
    var commands by mutableStateOf<List<ReaderAiCommandChoiceItem>>(emptyList())
    var conversations by mutableStateOf<List<ReaderAiConversation>>(emptyList())
    var activeConversation by mutableStateOf<ReaderAiConversation?>(null)
    var attachedSelection by mutableStateOf<AttachedAiSelection?>(null)
    var selectedChapterIndices by mutableStateOf<List<Int>>(emptyList())
    var readingScope by mutableStateOf("to_here")
    var enabledTools by mutableStateOf<List<String>>(ReaderAiConstants.serverToolNames)
    var assistantModes by mutableStateOf<List<InstanceAiMode>>(emptyList())
    var assistantModeId by mutableStateOf("assistant")
    var inputText by mutableStateOf("")
    var draftedCommand by mutableStateOf<ReaderAiCommandChoiceItem?>(null)
    var streamState by mutableStateOf<ReaderAiChatStreamState?>(null)
    var errorMessage by mutableStateOf<String?>(null)
    var loadingConversationId by mutableStateOf<String?>(null)
    var loadingInitialThreads by mutableStateOf(false)
    var expandedBasisIds by mutableStateOf<Set<String>>(emptySet())
    var expandedQuoteIds by mutableStateOf<Set<String>>(emptySet())
    var savedIdeaIds by mutableStateOf<Set<String>>(emptySet())
    var latestRevisions by mutableStateOf<List<InstanceAiMessageRevision>>(emptyList())
    var selectingRevision by mutableStateOf(false)
    var suppressSettingsPersist by mutableStateOf(false)
    var hasLoadedOnce by mutableStateOf(false)
    var hydratedSettingsThreadId by mutableStateOf<String?>(null)
    var hasHydratedDefaultSettings by mutableStateOf(false)
    var activeStreamConversationId by mutableStateOf<String?>(null)
    var expandedDetent by mutableStateOf(false)

    var panelMemorySaveJob: Job? = null
    var revisionSyncJob: Job? = null
    var activeGenerationJob: Job? = null
    var settingsPersistJob: Job? = null

    val isSending: Boolean get() = streamState != null
    val streamingText: String get() = streamState?.streamedText.orEmpty()

    val committedMessages: List<ReaderAiMessage>
        get() {
            val raw = activeConversation?.messages.orEmpty()
            val groupedSelected = mutableMapOf<String, String>()
            for (msg in raw) {
                if (msg.role != ReaderAiMessage.Role.ASSISTANT) continue
                val gid = msg.revisionGroupId ?: continue
                val id = msg.id ?: continue
                if (msg.selected == true) groupedSelected[gid] = id
                else if (gid !in groupedSelected) groupedSelected[gid] = id
            }
            return raw.filter { msg ->
                if (msg.role != ReaderAiMessage.Role.ASSISTANT) return@filter true
                val gid = msg.revisionGroupId ?: return@filter true
                val id = msg.id ?: return@filter true
                val chosen = groupedSelected[gid] ?: return@filter true
                id == chosen
            }
        }

    val timeline: List<ReaderAiTimelineItem>
        get() {
            data class Entry(val id: String, val message: ReaderAiMessage, val committed: Boolean)

            val visible = committedMessages.mapIndexed { idx, msg ->
                Entry(msg.id ?: "msg-$idx", msg, true)
            }.toMutableList()

            val stream = streamState
            if (stream != null) {
                when (val mode = stream.mode) {
                    is ReaderAiStreamMode.Send -> {
                        visible.add(Entry(mode.userMessage.id ?: "optimistic-user", mode.userMessage, false))
                    }
                    ReaderAiStreamMode.Regenerate -> {
                        val lastUserIdx = visible.indexOfLast { it.message.role == ReaderAiMessage.Role.USER }
                        if (lastUserIdx >= 0) {
                            visible.subList(lastUserIdx + 1, visible.size).clear()
                        }
                    }
                    is ReaderAiStreamMode.Edit -> {
                        val idx = visible.indexOfFirst { it.message.id == mode.messageId }
                        if (idx >= 0) {
                            visible[idx] = Entry(mode.messageId, mode.editedUserMessage, false)
                            visible.subList(idx + 1, visible.size).clear()
                        }
                    }
                    ReaderAiStreamMode.Resume -> {
                        activeConversation?.pending?.message?.let { pending ->
                            visible.add(Entry(pending.id ?: "pending-user", pending, false))
                        }
                    }
                }
            } else {
                activeConversation?.pending?.message?.let { pending ->
                    visible.add(Entry(pending.id ?: "pending-user", pending, false))
                }
            }

            val lastUserIdx = visible.indexOfLast { it.message.role == ReaderAiMessage.Role.USER }
            val out = ArrayList<ReaderAiTimelineItem>(visible.size + if (stream != null) 1 else 0)
            visible.forEachIndexed { idx, entry ->
                val isUser = entry.message.role == ReaderAiMessage.Role.USER
                val isLatestAssistant = !isUser && stream == null && idx == visible.lastIndex
                val isLatestEditableUser = isUser && entry.committed && !isSending &&
                    idx == lastUserIdx && entry.message.id != null && entry.message.retry != null
                val precedingContext = if (isUser) null else {
                    visible.subList(0, idx).lastOrNull { it.message.role == ReaderAiMessage.Role.USER }?.message?.context
                }
                out.add(
                    ReaderAiTimelineItem.Message(
                        id = entry.id,
                        message = entry.message,
                        isLatestAssistant = isLatestAssistant,
                        isLatestEditableUser = isLatestEditableUser,
                        precedingUserContext = precedingContext,
                    ),
                )
            }
            if (stream != null) {
                out.add(ReaderAiTimelineItem.Streaming(stream.streamedText, stream.toolStatus, stream.completing))
            }
            return out
        }

    init {
        val memory = aiStore.panelMemory(positionKey, account)
        val settings = aiStore.panelSettings(account)
        attachedSelection = initialSelection ?: memory.attachedSelectionCfi?.let { cfi ->
            AttachedAiSelection(
                cfi = cfi,
                text = memory.attachedSelectionText.orEmpty(),
                chapter = memory.attachedSelectionChapter,
                spineHref = memory.attachedSelectionHref,
            )
        }
        inputText = memory.inputText
        selectedChapterIndices = memory.selectedChapterIndices
        readingScope = settings.readingScope
        enabledTools = settings.enabledTools
        assistantModeId = settings.assistantModeId

        val deviceOpts = runCatching { aiStore.deviceOptions(account) }.getOrDefault(emptyList())
        val cachedStatus = server?.cachedAiFullStatus
        val instanceOpts = if (account != null && cachedStatus != null) {
            aiStore.instanceOptions(cachedStatus.toBasicStatus(), account)
        } else emptyList()
        val seededOptions = if (isDeviceBook) {
            val devKeys = deviceOpts.map { "${it.connectionName}|${it.name}" }.toSet()
            deviceOpts + instanceOpts.filter { "${it.connectionName}|${it.name}" !in devKeys }
        } else {
            val instKeys = instanceOpts.map { "${it.connectionName}|${it.name}" }.toSet()
            instanceOpts + deviceOpts.filter { "${it.connectionName}|${it.name}" !in instKeys }
        }
        if (account != null && cachedStatus != null) {
            assistantModes = cachedStatus.modes
            readingScope = cachedStatus.lastUsedConversationSettings.readingScope
            enabledTools = cachedStatus.lastUsedConversationSettings.enabledTools
            assistantModeId = cachedStatus.lastUsedConversationSettings.assistantModeId
        }
        val canResolveDefaultImmediately = isDeviceBook || cachedStatus != null ||
            server == null || account == null || aiStore.preferredSource() == ReaderAiDestination.Source.DEVICE
        if (seededOptions.isNotEmpty()) {
            options = seededOptions
            if (canResolveDefaultImmediately) {
                selectedOption = aiStore.defaultOption(
                    isDeviceBook,
                    deviceOpts,
                    instanceOpts,
                    cachedStatus?.lastUsedModelId,
                )
                loadingCapabilities = false
            }
        }

        val localConvs = runCatching { aiStore.conversations(positionKey, account) }.getOrDefault(emptyList())
        val remoteThreads = if (server != null && !serverBookId.isNullOrBlank()) {
            aiStore.cachedServerThreads(positionKey, serverBookId, server, seededOptions).orEmpty().map { thread ->
                val tid = thread.serverThreadId ?: return@map thread
                aiStore.cachedServerThread(tid, positionKey, server, seededOptions) ?: thread
            }
        } else emptyList()
        val remoteIds = remoteThreads.mapNotNull { it.serverThreadId }.toSet()
        val localOnly = localConvs.filter { it.serverThreadId == null || it.serverThreadId !in remoteIds || it.pending != null }
        val merged = (localOnly + remoteThreads).sortedByDescending { it.updatedAt ?: 0L }.toMutableList()

        val rememberedId = aiStore.lastActiveConversationId(positionKey, account)
        if (rememberedId != null) {
            var candidate = merged.firstOrNull { it.id == rememberedId }
            if (candidate == null && server != null) {
                val cachedDetail = aiStore.cachedServerThread(rememberedId, positionKey, server, seededOptions)
                if (cachedDetail != null) {
                    merged.add(0, cachedDetail)
                    candidate = cachedDetail
                }
            }
            if (candidate != null) {
                if (candidate.serverBacked && candidate.serverThreadId != null && server != null) {
                    val cachedDetail = aiStore.cachedServerThread(candidate.serverThreadId, positionKey, server, seededOptions)
                    if (cachedDetail != null) {
                        val idx = merged.indexOfFirst { it.id == cachedDetail.id }
                        if (idx >= 0) merged[idx] = cachedDetail
                        activeConversation = cachedDetail
                        cachedDetail.settings?.let {
                            readingScope = it.readingScope
                            enabledTools = it.enabledTools
                            assistantModeId = it.assistantModeId
                            hydratedSettingsThreadId = cachedDetail.id
                        }
                    } else if (candidate.messages.isNotEmpty()) {
                        activeConversation = candidate
                    } else if (!isDeviceBook) {
                        loadingInitialThreads = true
                    }
                } else if (candidate.messages.isNotEmpty() || !candidate.serverBacked) {
                    activeConversation = candidate
                    candidate.settings?.let {
                        readingScope = it.readingScope
                        enabledTools = it.enabledTools
                        assistantModeId = it.assistantModeId
                        hydratedSettingsThreadId = candidate.id
                    }
                }
            } else if (!isDeviceBook && server != null && !serverBookId.isNullOrBlank()) {
                loadingInitialThreads = true
            }
        }
        conversations = merged
    }

    fun matches(positionKey: String, server: BookDockServer?): Boolean =
        this.positionKey == positionKey && this.server === server && this.account == server?.account

    fun attachSelection(selection: AttachedAiSelection?) {
        if (selection != null) attachedSelection = selection
    }

    fun beginStream(mode: ReaderAiStreamMode, conversationId: String?) {
        errorMessage = null
        activeStreamConversationId = conversationId
        streamState = ReaderAiChatStreamState(mode = mode)
    }

    fun updateStream(text: String, toolStatus: String?, conversationId: String?, completing: Boolean = false) {
        val current = streamState ?: return
        if (activeStreamConversationId != conversationId) return
        streamState = current.copy(streamedText = text, toolStatus = toolStatus, completing = completing)
    }

    fun finishStream(updated: ReaderAiConversation, expectedConversationId: String?) {
        val list = conversations.toMutableList()
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx >= 0) list[idx] = updated else list.add(0, updated)
        conversations = list
        if (activeStreamConversationId != expectedConversationId) return
        activeConversation = updated
        streamState = null
        activeStreamConversationId = null
    }

    fun endStream(conversationId: String? = null) {
        if (conversationId != null && activeStreamConversationId != conversationId) return
        streamState = null
        activeStreamConversationId = null
    }

    fun schedulePanelMemorySave(scope: CoroutineScope) {
        panelMemorySaveJob?.cancel()
        val snapshot = ReaderAiPanelMemory(
            inputText = inputText,
            selectedChapterIndices = selectedChapterIndices,
            attachedSelectionCfi = attachedSelection?.cfi,
            attachedSelectionText = attachedSelection?.text,
            attachedSelectionChapter = attachedSelection?.chapter,
            attachedSelectionHref = attachedSelection?.spineHref,
        )
        panelMemorySaveJob = scope.launch {
            delay(250L)
            aiStore.savePanelMemory(snapshot, positionKey, account)
        }
    }

    fun persistSettings(scope: CoroutineScope) {
        if (suppressSettingsPersist) return
        hasHydratedDefaultSettings = true
        val settings = InstanceAiConversationSettings(
            readingScope = readingScope,
            enabledTools = enabledTools,
            assistantModeId = assistantModeId,
        ).normalized()
        aiStore.savePanelSettings(
            ReaderAiPanelSettings(settings.readingScope, settings.enabledTools, settings.assistantModeId),
            account,
        )
        activeConversation?.let { current ->
            val updated = current.copy(settings = settings)
            activeConversation = updated
            hydratedSettingsThreadId = updated.id
            val list = conversations.toMutableList()
            val idx = list.indexOfFirst { it.id == updated.id }
            if (idx >= 0) {
                list[idx] = updated
                conversations = list
            }
        }
        val target = activeConversation
        val canSaveGlobal = server != null && (assistantModes.isEmpty() || assistantModes.any { it.id == assistantModeId })
        settingsPersistJob?.cancel()
        settingsPersistJob = scope.launch {
            delay(150L)
            if (canSaveGlobal && server != null) {
                try {
                    server.updateAiConversationSettings(settings)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errorMessage = e.localizedMessage
                }
            }
            if (target == null) return@launch
            if (target.serverBacked && target.serverThreadId != null && server != null) {
                val modelId = (target.destination as? ReaderAiDestination.Instance)?.modelId?.takeIf { it.isNotEmpty() }
                try {
                    server.updateAiThreadSettings(
                        target.serverThreadId,
                        settings,
                        modelId = modelId,
                        destinationId = target.destination.destinationId,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errorMessage = e.localizedMessage
                }
            } else {
                runCatching { aiStore.updateLocalConversationSettings(target.id, settings) }
            }
        }
    }
}
