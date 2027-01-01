import Foundation
import Observation
import SwiftUI

struct ReaderAICommandChoiceItem: Identifiable {
    let id: String
    let command: ReaderAICommand
    let choice: ReaderAICommandChoice
}

struct ReaderAIChatStreamState {
    enum Mode {
        case send(userMessage: ReaderAIMessage)
        case regenerate
        case edit(messageID: String, editedUserMessage: ReaderAIMessage)
        case resume
    }

    let mode: Mode
    var streamedText: String = ""
    var toolStatus: String? = nil
    var completing = false
}

enum ReaderAIChatTimelineItem: Identifiable {
    case message(
        id: String,
        message: ReaderAIMessage,
        isLatestAssistant: Bool,
        isLatestEditableUser: Bool,
        precedingUserContext: ReaderAIContext?
    )
    case streaming(text: String, toolStatus: String?, completing: Bool)

    var id: String {
        switch self {
        case .message(let id, _, _, _, _): return id
        case .streaming: return "streaming-assistant"
        }
    }
}

/// Session-scoped state for the reader AI assistant, owned by `ReadingScreen`
/// so dismissing and reopening the sheet preserves messages, drafts, and UI
/// state without flickering, and closing the book releases memory automatically.
@Observable
@MainActor
final class ReaderAIChatStore {
    let content: ReadingContent
    let server: BookDockServer?
    let account: ServerAccount?
    let isPreview: Bool

    var options: [ReaderAIOption] = []
    var selectedOption: ReaderAIOption?
    var explicitlySelected = false
    var loadingCapabilities = true
    var instanceStatusFailed = false
    var accessDenied = false
    var commands: [ReaderAICommandChoiceItem] = []
    var conversations: [ReaderAIConversation] = []
    var activeConversation: ReaderAIConversation?
    var attachedSelection: ReaderAnchor?
    var selectedChapterIndices: [Int] = []
    var readingScope = "to_here"
    var enabledTools = ReaderAI.serverToolNames
    var assistantModes: [InstanceAIMode] = []
    var assistantModeID = "assistant"
    var inputText = ""
    var draftedCommand: ReaderAICommandChoiceItem?
    var streamState: ReaderAIChatStreamState?
    var errorMessage: String?
    var loadingConversationID: String?
    var loadingInitialThreads = false
    var expandedBasisIDs: Set<String> = []
    var expandedQuoteIDs: Set<String> = []
    var savedIdeaIDs: Set<String> = []
    var latestRevisions: [InstanceAIMessageRevision] = []
    var selectingRevision = false
    var suppressSettingsPersist = false
    var hasLoadedOnce = false
    var selectedDetent: PresentationDetent = .medium
    var hydratedSettingsThreadID: String?
    var hasHydratedDefaultSettings = false
    var activeStreamConversationID: String?

    @ObservationIgnored
    var panelMemorySaveTask: Task<Void, Never>?
    @ObservationIgnored
    var revisionSyncTask: Task<Void, Never>?
    @ObservationIgnored
    var activeGenerationTask: Task<Void, Never>?
    @ObservationIgnored
    var settingsPersistTask: Task<Void, Never>?

    var isSending: Bool { streamState != nil }
    var streamingText: String { streamState?.streamedText ?? "" }

    /// Deduplicated committed messages for the active conversation.
    var committedMessages: [ReaderAIMessage] {
        let raw = activeConversation?.messages ?? []
        var groupedSelected: [String: String] = [:]
        for message in raw where message.role == .assistant {
            guard let groupID = message.revisionGroupId, let id = message.id else { continue }
            if message.selected == true {
                groupedSelected[groupID] = id
            } else if groupedSelected[groupID] == nil {
                groupedSelected[groupID] = id
            }
        }
        return raw.filter { message in
            guard message.role == .assistant,
                  let groupID = message.revisionGroupId,
                  let id = message.id,
                  let chosen = groupedSelected[groupID] else { return true }
            return id == chosen
        }
    }

    /// Single source of truth for the chat list. Combines committed messages and
    /// any active generation state so optimistic/streaming bubbles can never
    /// duplicate committed messages or leave stale spinners behind.
    var timeline: [ReaderAIChatTimelineItem] {
        let base = committedMessages
        var visible: [(id: String, message: ReaderAIMessage, committed: Bool)] = base.enumerated().map { idx, msg in
            (msg.id ?? "msg-\(idx)", msg, true)
        }

        if let stream = streamState {
            switch stream.mode {
            case .send(let userMessage):
                visible.append((userMessage.id ?? "optimistic-user", userMessage, false))
            case .regenerate:
                if let lastUserIdx = visible.lastIndex(where: { $0.message.role == .user }) {
                    visible = Array(visible.prefix(lastUserIdx + 1))
                }
            case .edit(let messageID, let editedUserMessage):
                if let idx = visible.firstIndex(where: { $0.message.id == messageID }) {
                    visible[idx] = (messageID, editedUserMessage, false)
                    visible = Array(visible.prefix(idx + 1))
                }
            case .resume:
                if let pendingMessage = activeConversation?.pending?.message {
                    visible.append((pendingMessage.id ?? "pending-user", pendingMessage, false))
                }
            }
        } else if let pendingMessage = activeConversation?.pending?.message {
            visible.append((pendingMessage.id ?? "pending-user", pendingMessage, false))
        }

        let lastUserIndex = visible.lastIndex { $0.message.role == .user }
        var items: [ReaderAIChatTimelineItem] = []
        items.reserveCapacity(visible.count + (streamState != nil ? 1 : 0))

        for (index, entry) in visible.enumerated() {
            let isUser = entry.message.role == .user
            let isLatestAssistant = !isUser && streamState == nil && index == visible.count - 1
            let isLatestEditableUser = isUser && entry.committed && !isSending
                && index == lastUserIndex
                && entry.message.id != nil && entry.message.retry != nil
            let precedingContext = isUser
                ? nil
                : visible.prefix(index).last(where: { $0.message.role == .user })?.message.context
            items.append(.message(
                id: entry.id,
                message: entry.message,
                isLatestAssistant: isLatestAssistant,
                isLatestEditableUser: isLatestEditableUser,
                precedingUserContext: precedingContext
            ))
        }

        if let stream = streamState, !stream.completing || !stream.streamedText.isEmpty {
            items.append(.streaming(text: stream.streamedText, toolStatus: stream.toolStatus, completing: stream.completing))
        }
        return items
    }

    init(
        content: ReadingContent,
        server: BookDockServer?,
        initialSelection: ReaderAnchor? = nil,
        previewSeed: ReaderAIChatPreviewSeed? = nil
    ) {
        self.content = content
        self.server = server
        self.account = server?.account
        self.isPreview = previewSeed != nil

        if let previewSeed {
            self.loadingCapabilities = false
            self.options = previewSeed.options
            self.selectedOption = previewSeed.selectedOption ?? previewSeed.options.first
            self.commands = previewSeed.commands.map {
                ReaderAICommandChoiceItem(id: "preview:\($0.id)", command: $0, choice: .device($0.id))
            }
            self.conversations = previewSeed.conversations
            self.activeConversation = previewSeed.activeConversation
            self.attachedSelection = previewSeed.attachedSelection ?? initialSelection
            self.selectedChapterIndices = previewSeed.selectedChapterIndices
            self.inputText = previewSeed.inputText
            self.assistantModes = previewSeed.assistantModes
            self.readingScope = previewSeed.readingScope
            self.enabledTools = previewSeed.enabledTools
            return
        }

        let memory = ReaderAI.shared.panelMemory(content: content, account: account)
        let panelSettings = ReaderAI.shared.panelSettings(account: account)
        self.attachedSelection = initialSelection ?? memory.attachedSelection
        self.inputText = memory.inputText
        self.selectedChapterIndices = memory.selectedChapterIndices
        self.readingScope = panelSettings.readingScope
        self.enabledTools = panelSettings.enabledTools
        self.assistantModeID = panelSettings.assistantModeID

        let deviceOpts = (try? ReaderAI.shared.deviceOptions(account: account)) ?? []
        let status = server?.cachedAIStatus
        var instanceOpts: [ReaderAIOption] = []
        if let account, let status {
            instanceOpts = ReaderAI.shared.instanceOptions(status: status, account: account)
            self.assistantModes = status.modes
            self.readingScope = status.lastUsedConversationSettings.readingScope
            self.enabledTools = status.lastUsedConversationSettings.enabledTools
            self.assistantModeID = status.lastUsedConversationSettings.assistantModeId
        }
        let seededOptions = deviceOpts + instanceOpts
        self.options = seededOptions
        self.selectedOption = try? ReaderAI.shared.defaultOption(content: content, device: deviceOpts,
            instance: instanceOpts, lastInstanceModel: status?.lastUsedModelId,
            awaitingInstance: account != nil && status == nil)

        let localConversations = (try? ReaderAI.shared.conversations(content: content, account: account)) ?? []
        let remoteThreads = (server.flatMap { ReaderAI.shared.cachedServerThreads(content: content, server: $0, options: seededOptions) } ?? []).map { thread -> ReaderAIConversation in
            guard thread.serverBacked, let threadID = thread.serverThreadID, let server,
                  let cachedDetail = ReaderAI.shared.cachedServerThread(threadID: threadID, content: content, server: server, options: seededOptions) else {
                return thread
            }
            return cachedDetail
        }
        let remoteIDs = Set(remoteThreads.compactMap(\.serverThreadID))
        let localOnly = localConversations.filter { conv in
            guard let threadID = conv.serverThreadID else { return true }
            return !remoteIDs.contains(threadID) || conv.pending != nil
        }
        var merged = (localOnly + remoteThreads).sorted { ($0.updatedAt ?? 0) > ($1.updatedAt ?? 0) }

        let rememberedID = ReaderAI.shared.lastActiveConversationID(content: content, account: account)
        if let rememberedID {
            var candidate = merged.first { $0.id == rememberedID }
            if candidate == nil, let server,
               let cachedDetail = ReaderAI.shared.cachedServerThread(threadID: rememberedID, content: content, server: server, options: seededOptions) {
                merged.insert(cachedDetail, at: 0)
                candidate = cachedDetail
            }
            if let candidate {
                if candidate.serverBacked, let threadID = candidate.serverThreadID, let server,
                   let cachedDetail = ReaderAI.shared.cachedServerThread(threadID: threadID, content: content, server: server, options: seededOptions) {
                    if let idx = merged.firstIndex(where: { $0.id == cachedDetail.id }) {
                        merged[idx] = cachedDetail
                    }
                    self.activeConversation = cachedDetail
                    if let settings = cachedDetail.settings {
                        self.readingScope = settings.readingScope
                        self.enabledTools = settings.enabledTools
                        self.assistantModeID = settings.assistantModeId
                        self.hydratedSettingsThreadID = cachedDetail.id
                    }
                } else if !candidate.messages.isEmpty || !candidate.serverBacked {
                    self.activeConversation = candidate
                    if let settings = candidate.settings {
                        self.readingScope = settings.readingScope
                        self.enabledTools = settings.enabledTools
                        self.assistantModeID = settings.assistantModeId
                        self.hydratedSettingsThreadID = candidate.id
                    }
                } else if case .server = content, server != nil {
                    self.loadingInitialThreads = true
                }
            } else if case .server = content, let server, server.cachedAIThreads(content: content) == nil {
                self.loadingInitialThreads = true
            }
        }
        self.conversations = merged
        self.loadingCapabilities = account != nil && status == nil && (
            activeConversation.map { conversation in
                !seededOptions.contains { $0.destination == conversation.destination }
            } ?? (selectedOption == nil)
        )
    }

    func matches(content: ReadingContent, server: BookDockServer?) -> Bool {
        self.content.positionKey == content.positionKey
            && self.server === server
            && self.account == server?.account
    }

    func attachSelection(_ selection: ReaderAnchor?) {
        guard let selection else { return }
        attachedSelection = selection
    }

    func beginStream(_ mode: ReaderAIChatStreamState.Mode, conversationID: String?) {
        errorMessage = nil
        activeStreamConversationID = conversationID
        streamState = ReaderAIChatStreamState(mode: mode)
    }

    func updateStream(job: InstanceAIJob, toolStatus: String?, conversationID: String?) {
        guard var current = streamState, activeStreamConversationID == conversationID else { return }
        current.streamedText = job.content
        current.toolStatus = toolStatus
        current.completing = job.state == .completed
        streamState = current
    }

    func finishStream(with updated: ReaderAIConversation, expectedConversationID: String?) {
        if let index = conversations.firstIndex(where: { $0.id == updated.id }) {
            conversations[index] = updated
        } else {
            conversations.insert(updated, at: 0)
        }
        guard activeStreamConversationID == expectedConversationID else { return }
        activeConversation = updated
        streamState = nil
        activeStreamConversationID = nil
    }

    func endStream(for conversationID: String? = nil) {
        if let conversationID, activeStreamConversationID != conversationID { return }
        streamState = nil
        activeStreamConversationID = nil
    }

    func persistSettings() {
        guard !isPreview, !suppressSettingsPersist else { return }
        hasHydratedDefaultSettings = true
        let settings = InstanceAIConversationSettings(
            readingScope: readingScope,
            enabledTools: enabledTools,
            assistantModeId: assistantModeID
        )
        ReaderAI.shared.savePanelSettings(
            .init(readingScope: readingScope, enabledTools: enabledTools, assistantModeID: assistantModeID),
            account: account
        )
        if var current = activeConversation {
            current.settings = settings
            activeConversation = current
            hydratedSettingsThreadID = current.id
            if let idx = conversations.firstIndex(where: { $0.id == current.id }) {
                conversations[idx] = current
            }
        }
        let targetConversation = activeConversation
        let canSaveGlobal = server != nil && (assistantModes.isEmpty || assistantModes.contains(where: { $0.id == assistantModeID }))

        settingsPersistTask?.cancel()
        settingsPersistTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(150))
            guard let self, !Task.isCancelled else { return }
            if canSaveGlobal, let server = self.server {
                do {
                    try await server.updateAIConversationSettings(settings)
                } catch {
                    if !BookDockServer.isCancellation(error) {
                        self.errorMessage = BookDockServer.userFacingMessage(for: error)
                    }
                }
            }
            guard !Task.isCancelled, let current = targetConversation else { return }
            if current.serverBacked, let threadID = current.serverThreadID, let server = self.server {
                let modelID: String?
                if case let .instance(_, id, _) = current.destination, !id.isEmpty { modelID = id }
                else { modelID = nil }
                do {
                    _ = try await server.updateAIThread(threadID, settings: settings, modelID: modelID, destinationID: current.destination.destinationID)
                } catch {
                    if !BookDockServer.isCancellation(error) {
                        self.errorMessage = BookDockServer.userFacingMessage(for: error)
                    }
                }
            } else {
                do {
                    try ReaderAI.shared.updateLocalConversationSettings(conversationID: current.id, settings: settings)
                } catch {
                    if !BookDockServer.isCancellation(error) {
                        self.errorMessage = BookDockServer.userFacingMessage(for: error)
                    }
                }
            }
        }
    }
}
