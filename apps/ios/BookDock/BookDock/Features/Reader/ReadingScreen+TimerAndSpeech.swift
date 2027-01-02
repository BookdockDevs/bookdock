import AVKit
import OSLog
import SwiftUI

extension ReadingScreen {
    func setReplacementOverride(id: String, enabled: Bool?) async throws {
        guard !busy, readerVisible else { throw ReaderServiceError.busy }
        busy = true
        defer { busy = false }
        if isRemote {
            let server = try connection()
            let bookID = try server.readingScope(publication.content).book
            try await server.setReplacementOverride(id: id, bookID: bookID, enabled: enabled)
        } else {
            try ReadingRules.editDeviceRules { rules in
                let key = publication.content.bookKey
                var overrides = rules.overrides[key] ?? [:]
                overrides[id] = enabled
                rules.overrides[key] = overrides.isEmpty ? nil : overrides
            }
        }
        try await refreshReplacementRules()
    }

    var currentReplacementRules: [ReaderReplacementRule] {
        replacementRules ?? publication.replacements
    }

    var replacementExistingGroups: [String] {
        Array(Set(
            currentReplacementRules
                .filter { $0.matchType == "pattern" && $0.bookId == nil }
                .compactMap { $0.group?.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
        )).sorted { $0.localizedCompare($1) == .orderedAscending }
    }

    func toggleBookReplacementRule(_ rule: ReaderReplacementRule, enabled: Bool) async throws {
        if isRemote {
            let server = try connection()
            _ = try await server.editReadingRule(.replacements, method: "PUT", path: [rule.id], fields: ["enabled": .boolean(enabled)])
        } else {
            try ReadingRules.editDeviceRules { rules in
                if let idx = rules.replacements.firstIndex(where: { $0.id == rule.id }) {
                    rules.replacements[idx].enabled = enabled
                }
            }
        }
        try await refreshReplacementRules()
    }

    func replacementServer(for rule: ReaderReplacementRule) throws -> BookDockServer? {
        if isRemote {
            let server = try connection()
            _ = try server.readingScope(publication.content)
            return server
        }
        guard let account = rule.deviceBookAccount else { return nil }
        guard let server, server.account == account else { throw ServerError.status(403) }
        return server
    }

    func saveReplacementDraft(_ draft: ReplacementRuleDraft, selection: ReaderAnchor?) async throws {
        if let initial = draft.initial {
            if let server = try replacementServer(for: initial) {
                var fields: [String: ServiceJSON] = [
                    "name": draft.name.map(ServiceJSON.string) ?? .null,
                    "group": draft.group.map(ServiceJSON.string) ?? .null,
                    "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                    "enabled": .boolean(draft.enabled),
                ]
                if draft.scope == .point {
                    fields["originalText"] = .string(draft.pattern)
                } else {
                    fields["pattern"] = .string(draft.pattern)
                    fields["isRegex"] = .boolean(draft.isRegex)
                    fields["applyTo"] = .string(draft.applyTo)
                    if draft.scope == .global, let availability = draft.availability {
                        fields["availability"] = .string(availability)
                    }
                    if initial.matchType == "point" {
                        fields["matchType"] = .string("pattern")
                        if draft.scope == .global {
                            fields["bookId"] = .null
                        }
                    } else if draft.scope == .global && initial.bookId != nil {
                        fields["bookId"] = .null
                    } else if draft.scope == .book && initial.bookId == nil {
                        let bookID = try server.readingScope(publication.content).book
                        fields["bookId"] = .string(bookID)
                    }
                }
                _ = try await server.editReadingRule(.replacements, method: "PUT", path: [initial.id], fields: fields)
            } else {
                guard case .device(let deviceID, _) = publication.content else { throw ReaderServiceError.unavailable }
                try ReadingRules.editDeviceRules { rules in
                    guard let idx = rules.replacements.firstIndex(where: { $0.id == initial.id }) else {
                        throw ReaderServiceError.unavailable
                    }
                    if draft.scope == .point {
                        rules.replacements[idx].originalText = draft.pattern
                        rules.replacements[idx].replacement = draft.replacement
                        rules.replacements[idx].enabled = draft.enabled
                        rules.replacements[idx].name = nil
                        rules.replacements[idx].group = nil
                    } else {
                        rules.replacements[idx].matchType = "pattern"
                        rules.replacements[idx].pattern = draft.pattern
                        rules.replacements[idx].replacement = draft.replacement
                        rules.replacements[idx].isRegex = draft.isRegex
                        rules.replacements[idx].applyTo = draft.applyTo
                        rules.replacements[idx].enabled = draft.enabled
                        rules.replacements[idx].name = draft.name
                        rules.replacements[idx].group = draft.group
                        rules.replacements[idx].bookId = draft.scope == .book ? deviceID.uuidString : nil
                        rules.replacements[idx].spineHref = nil
                        rules.replacements[idx].textOffset = nil
                        rules.replacements[idx].originalText = nil
                        rules.replacements[idx].revisionId = nil
                        rules.replacements[idx].locationAvailable = nil
                    }
                }
            }
        } else {
            switch draft.scope {
            case .point:
                guard let selection,
                      let spineHref = selection.spineHref, !spineHref.isEmpty,
                      let textOffset = selection.textOffset, textOffset >= 0 else {
                    throw ReaderServiceError.invalidInput
                }
                if isRemote {
                    let server = try connection()
                    let bookID = try server.readingScope(publication.content).book
                    let fields: [String: ServiceJSON] = [
                        "matchType": .string("point"),
                        "bookId": .string(bookID),
                        "spineHref": .string(spineHref),
                        "textOffset": .number(Double(textOffset)),
                        "originalText": .string(draft.pattern),
                        "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                        "revisionId": .string(publication.content.revisionID),
                        "enabled": .boolean(draft.enabled),
                    ]
                    _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
                } else {
                    guard case .device(let deviceID, _) = publication.content else { throw ReaderServiceError.unavailable }
                    let rule = ReaderReplacementRule(
                        id: UUID().uuidString,
                        matchType: "point",
                        pattern: nil,
                        replacement: draft.replacement,
                        isRegex: false,
                        applyTo: "content",
                        enabled: draft.enabled,
                        spineHref: spineHref,
                        textOffset: textOffset,
                        originalText: draft.pattern,
                        revisionId: publication.content.revisionID,
                        bookId: deviceID.uuidString,
                        locationAvailable: true
                    )
                    try ReadingRules.editDeviceRules { rules in
                        rules.replacements.append(rule)
                    }
                }
            case .book:
                if isRemote {
                    let server = try connection()
                    let bookID = try server.readingScope(publication.content).book
                    let fields: [String: ServiceJSON] = [
                        "matchType": .string("pattern"),
                        "bookId": .string(bookID),
                        "pattern": .string(draft.pattern),
                        "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                        "isRegex": .boolean(draft.isRegex),
                        "applyTo": .string(draft.applyTo),
                        "enabled": .boolean(draft.enabled),
                        "name": draft.name.map(ServiceJSON.string) ?? .null,
                    ]
                    _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
                } else {
                    guard case .device(let deviceID, _) = publication.content else { throw ReaderServiceError.unavailable }
                    let rule = ReaderReplacementRule(
                        id: UUID().uuidString,
                        matchType: "pattern",
                        pattern: draft.pattern,
                        replacement: draft.replacement,
                        isRegex: draft.isRegex,
                        applyTo: draft.applyTo,
                        enabled: draft.enabled,
                        bookId: deviceID.uuidString,
                        name: draft.name
                    )
                    try ReadingRules.editDeviceRules { rules in
                        rules.replacements.append(rule)
                    }
                }
            case .global:
                if let server {
                    var fields: [String: ServiceJSON] = [
                        "matchType": .string("pattern"),
                        "pattern": .string(draft.pattern),
                        "replacement": draft.replacement.map(ServiceJSON.string) ?? .null,
                        "isRegex": .boolean(draft.isRegex),
                        "applyTo": .string(draft.applyTo),
                        "enabled": .boolean(draft.enabled),
                        "name": draft.name.map(ServiceJSON.string) ?? .null,
                        "group": draft.group.map(ServiceJSON.string) ?? .null,
                    ]
                    if let availability = draft.availability {
                        fields["availability"] = .string(availability)
                    }
                    _ = try await server.editReadingRule(.replacements, method: "POST", fields: fields)
                } else {
                    let rule = ReaderReplacementRule(
                        id: UUID().uuidString,
                        matchType: "pattern",
                        pattern: draft.pattern,
                        replacement: draft.replacement,
                        isRegex: draft.isRegex,
                        applyTo: draft.applyTo,
                        enabled: draft.enabled,
                        bookId: nil,
                        name: draft.name,
                        group: draft.group
                    )
                    try ReadingRules.editDeviceRules { rules in
                        rules.replacements.append(rule)
                    }
                }
            }
        }
        if selection != nil {
            controls.clearSelection()
        }
        try await refreshReplacementRules()
    }

    func deleteBookReplacementRule(_ rule: ReaderReplacementRule) async throws {
        if let server = try replacementServer(for: rule) {
            try await server.deleteReplacement(rule.id)
        } else {
            try ReadingRules.editDeviceRules { rules in
                rules.replacements.removeAll { $0.id == rule.id }
            }
        }
        try await refreshReplacementRules()
    }

    func loadReplacementMatchCounts() async {
        let patternRules = currentReplacementRules.filter {
            $0.matchType == "pattern" && !($0.pattern?.isEmpty ?? true)
        }
        let signature = ([publication.content.bookKey, publication.content.revisionID] + patternRules
            .map { "\($0.id)|\($0.pattern ?? "")|\($0.isRegex)|\($0.applyTo)" }
            .sorted())
            .joined(separator: "\n")
        if signature == replacementCountsKey { return }
        replacementCounts = [:]
        replacementCountsKey = nil
        guard !patternRules.isEmpty else {
            replacementCountsKey = signature
            return
        }
        let payloads: [[String: Any]] = patternRules.map { rule in
            [
                "id": rule.id,
                "pattern": rule.pattern ?? "",
                "isRegex": rule.isRegex,
                "applyTo": rule.applyTo,
            ]
        }
        if isRemote && !publication.usingDownload, let server {
            do {
                if let result = try await server.countReplacementMatches(content: publication.content, rules: payloads) {
                    guard !Task.isCancelled, readerVisible else { return }
                    if result.complete {
                        replacementCounts = result.counts
                        replacementCountsKey = signature
                    }
                    return
                }
            } catch {
                // Only a missing endpoint (nil result above) falls back to local scanning;
                // network/busy/cancellation errors stop here without pulling the book.
                return
            }
        }
        let localPayloads: [[String: Any]] = patternRules.map { rule in
            [
                "id": rule.id,
                "matchType": "pattern",
                "pattern": rule.pattern ?? "",
                "isRegex": rule.isRegex,
                "applyTo": rule.applyTo,
            ]
        }
        if let result = await controls.countReplacementMatches(rules: localPayloads),
           !Task.isCancelled, readerVisible, result.complete {
            replacementCounts = result.counts
            replacementCountsKey = signature
        }
    }

    func refreshReplacementRules() async throws {
        replacementRefreshID = UUID()
        let rules = await ReadingRules.replacements(for: publication.content, server: server)
        guard readerVisible, !Task.isCancelled else { throw CancellationError() }
        applyReplacementRules(rules)
    }

    func applyReplacementRules(_ rules: [ReaderReplacementRule]) {
        guard rules != (replacementRules ?? publication.replacements) else { return }
        pauseAutomatic()
        controls.speech.stop()
        controls.pauseAutoReading()
        controls.clearSelection()
        controls.preparePublicationReload()
        replacementRules = rules
        replacementVersion += 1
    }

    func toggleAutoReadingFromMenu() {
        if let status = controls.autoReadingState?.status, status == .running || status == .paused {
            controls.stopAutoReading()
        } else {
            beginAutoReading()
        }
    }

    func performAutoReadingAction() {
        if controls.autoReadingState?.status == .running {
            controls.pauseAutoReading()
        } else {
            beginAutoReading()
        }
    }

    func beginAutoReading() {
        guard controls.ready, !controls.atBookEnd else { return }
        let mode = resolvedScrolling ? autoReadingPrefs.mode : .timed
        controls.startAutoReading(mode: mode, speed: autoReadingPrefs.speed)
        panel = nil
        chromeVisible = false
    }

    func toggleSpeechFromMenu() {
        switch controls.speech.state {
        case .idle, .failed:
            beginSpeech()
        case .preparing, .playing, .paused:
            controls.speech.stop()
        }
    }

    func resolveSpeechEngine() -> ReaderSpeech.Engine? {
        switch speechPrefs.engine {
        case .system:
            return .system(voiceID: speechPrefs.voiceID)
        case .edge:
            return .edge(server: server, account: server?.account, voice: speechPrefs.voiceID)
        case .deviceService:
            guard let idString = speechPrefs.serviceID,
                  let uuid = UUID(uuidString: idString),
                  let service = DeviceTTSStore.shared.service(id: uuid),
                  service.enabled,
                  DeviceTTSStore.shared.hasCredentials(for: service) else {
                return nil
            }
            return .device(service: service, voice: speechPrefs.voiceID)
        case .service:
            guard let server, let account = server.account, let serviceID = speechPrefs.serviceID, !serviceID.isEmpty else {
                return nil
            }
            return .instance(server: server, account: account, serviceID: serviceID, voice: speechPrefs.voiceID)
        }
    }

    func reconfigureSpeechIfActive() {
        guard controls.speech.state == .preparing || controls.speech.state == .playing || controls.speech.state == .paused,
              let engine = resolveSpeechEngine() else { return }
        controls.speech.updateConfiguration(engine: engine, rate: speechPrefs.rate)
    }

    func beginSpeech() {
        if startSpeech() {
            panel = nil
            chromeVisible = false
        } else {
            panel = .speech
        }
    }

    func startSpeech(fromCFI: String? = nil) -> Bool {
        guard controls.ready, let engine = resolveSpeechEngine() else {
            controls.speech.fail(ReaderSpeech.PlaybackError.unavailable)
            return false
        }
        if case let .instance(server, account, serviceID, _) = engine {
            Task { @MainActor in
                if let services = try? await server.speechServices() {
                    await DeviceTTSStore.shared.syncPersonalServices(services: services, account: account, server: server)
                }
                _ = try? await server.speechVoices(serviceID: serviceID)
            }
        } else if case let .edge(server, account, _) = engine, let server, let account {
            Task { @MainActor in
                if let services = try? await server.speechServices() {
                    await DeviceTTSStore.shared.syncPersonalServices(services: services, account: account, server: server)
                }
            }
        }
        controls.stopAutoReading()
        controls.speech.start(
            engine: engine,
            rate: speechPrefs.rate,
            title: publication.title,
            author: publication.author,
            fromCFI: fromCFI
        )
        if controls.speech.state == .preparing {
            let content = publication.content
            let currentServer = server
            Task { @MainActor in
                let data: Data?
                switch content {
                case let .device(bookID, _):
                    data = try? DeviceLibrary.coverData(bookID)
                case let .server(_, _, bookVersionID, _):
                    data = await currentServer?.coverData(for: bookVersionID)
                }
                if let data, let image = await DiskImageCache.decodeThumbnailAsync(data: data, maxPixelSize: 600) {
                    controls.speech.updateArtwork(image)
        mediaOverlayPlayer.updateArtwork(image)
                }
            }
        }
        return controls.speech.state == .preparing
    }

    @MainActor
    func preparedAIChatStore(selection: ReaderAnchor?) -> ReaderAIChatStore {
        if let existing = aiChatStore, existing.matches(content: publication.content, server: server) {
            existing.attachSelection(selection)
            return existing
        }
        let created = ReaderAIChatStore(
            content: publication.content,
            server: server,
            initialSelection: selection
        )
        aiChatStore = created
        return created
    }

    @MainActor
    func sendAIMessage(conversationID: String, prompt: String, selection: ReaderAnchor?,
                       includeChapter: Bool, chapterIndices: [Int] = [],
                       command: ReaderAICommandChoice? = nil,
                       readingScope: String = "to_here", enabledTools: [String] = ReaderAI.serverToolNames,
                       assistantModeID: String? = nil, assistantModePrompt: String? = nil,
                       onUpdate: (InstanceAIJob) -> Void = { _ in }) async throws -> ReaderAIConversation {
        let local = try publication.content.isDeviceAIContent || (ReaderAI.shared.conversations(
            content: publication.content, account: server?.account
        ).first { $0.id == conversationID })?.destination.source == .device
        var context = try await controls.aiContext(selection: selection, includeChapter: includeChapter && !local && chapterIndices.count == 1)
        if !chapterIndices.isEmpty && context.chapterReferences?.isEmpty != false {
            guard chapterIndices.count <= 32 else { throw ReaderServiceError.invalidInput }
            var refs: [ReaderAIContext.ChapterReference] = []
            var size = context.selection.utf16.count + (context.paragraph?.utf16.count ?? 0)
            for index in chapterIndices {
                let reference = try await controls.aiAttachment(at: index)
                size += reference.text.utf16.count
                guard size <= 100_000 else { throw ReaderServiceError.invalidInput }
                refs.append(reference)
            }
            context = context.withChapterReferences(refs)
        }
        guard readerVisible, !Task.isCancelled else { throw CancellationError() }
        return try await ReaderAI.shared.send(conversationID: conversationID, content: publication.content,
            server: server, prompt: prompt, attachment: context, command: command,
            readingScope: readingScope, enabledTools: enabledTools, assistantModeID: assistantModeID,
            assistantModePrompt: assistantModePrompt) { update in
                if readerVisible { onUpdate(update) }
            }
    }

    @MainActor
    func jumpToAICitation(_ citation: InstanceAICitation) -> Bool {
        if let citationRevision = citation.revisionId,
           !citationRevision.isEmpty,
           citationRevision != publication.content.revisionID {
            return false
        }
        let cfi = citation.sourceCfi?.trimmingCharacters(in: .whitespacesAndNewlines)
        let href = citation.chapterHref?.trimmingCharacters(in: .whitespacesAndNewlines)
        let quote = citation.quote?.trimmingCharacters(in: .whitespacesAndNewlines) ?? citation.excerpt.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasCfi = (cfi?.isEmpty == false && cfi != "none")
        let hasHref = (href?.isEmpty == false && controls.chapters.contains { $0.href == href || $0.href.hasPrefix((href ?? "") + "#") })
        let hasIndex = controls.chapters.indices.contains(citation.chapterIndex)
        guard hasCfi || hasHref || hasIndex else { return false }
        controls.jumpToCitation(
            cfi: hasCfi ? cfi : nil,
            href: hasHref ? href : nil,
            chapterIndex: citation.chapterIndex,
            quote: quote.isEmpty ? nil : quote
        )
        panel = nil
        return true
    }

    @MainActor
    func saveAIMessageAsIdea(text: String, sourceContext: ReaderAIContext?) throws {
        guard let cfi = sourceContext?.cfiRange, !cfi.isEmpty, cfi != "none" else {
            throw ReaderServiceError.unavailable
        }
        let anchor = ReaderAnchor(
            cfi: cfi,
            text: sourceContext?.selection.isEmpty == false ? sourceContext?.selection : nil,
            chapter: sourceContext?.chapterTitle,
            spineHref: sourceContext?.chapterHref
        )
        _ = try addMark(.note, at: anchor, note: text)
    }

    func setReadStatus(_ status: ReaderReadStatus) {
        run {
            if isRemote {
                try queue(.status(status))
                return
            }
            records = try deviceRecords.apply(.status(status))
        }
    }

    func finishReading() {
        guard nearBookEnd, !busy else { return }
        controls.stopAutoReading()
        if timerStart != nil { stopTimer() }
        if pendingTime != nil {
            finishAfterSavingTime = true
            return
        }
        finishAfterSavingTime = false
        run { try await markReadingFinished() }
    }

    func openEndReviewEditor() {
        if isRemote {
            guard let server,
                  let context = completionReviewContext,
                  let versionID = context.composer.bookVersionId else { return }
            endReviewEditor = EndReviewEditorPresentation(
                mode: .server(bookVersionID: versionID, composer: context.composer, existing: context.own, server: server)
            )
            return
        }
        let existing = (try? deviceRecords.review()) ?? completionDeviceReview
        endReviewEditor = EndReviewEditorPresentation(
            mode: .device(content: publication.content, existing: existing)
        )
    }

    func markReadingFinished() async throws {
        guard settleAutomatic() else { throw CocoaError(.fileWriteUnknown) }
        if isRemote {
            guard let remoteStore else { throw ServerError.status(401) }
            try await remoteStore.finishReading(publication.content, using: connection())
            try loadRemoteSnapshot()
            await loadCompletionContext(force: true)
        } else {
            records = try deviceRecords.apply(.status(.finished))
            await loadCompletionContext(force: true)
        }
    }

    func loadCompletionContext(force: Bool = false) async {
        guard nearBookEnd else { return }
        let request = UUID()
        completionRequest = request

        if !isRemote {
            let review = try? deviceRecords.review()
            let finishedCount: Int = {
                guard let books = try? DeviceBook.list(includeRemoved: true) else {
                    return records.status == .finished ? 1 : 0
                }
                var count = 0
                for book in books where book.removeReadingData != true {
                    if let rec = try? DeviceReadingRecords(content: book.content).load(), rec.status == .finished {
                        count += 1
                    }
                }
                return count
            }()
            guard nearBookEnd, completionRequest == request, !Task.isCancelled else { return }
            completionDeviceReview = review
            completionFinishedBooksCount = finishedCount
            return
        }

        guard let server = try? connection() else { return }
        let versionID: String? = {
            if case let .server(_, _, id, _) = publication.content { return id }
            return nil
        }()
        let today = ReaderTime.dateString(Int(Date.now.timeIntervalSince1970 * 1000), in: .current)
        async let ledgerTask: BookDockServer.ReadingBookOverview.Ledger? = try? server.readingCompletionLedger(for: publication.content)
        async let summaryTask: BookDockServer.ReadingSummary? = try? server.readingSummary(today: today)
        async let reviewTask: InstanceReviewContext? = {
            guard let versionID else { return nil }
            return try? await server.cachedReviewContext(bookVersionID: versionID, force: force)
        }()

        let (ledger, summary, review) = await (ledgerTask, summaryTask, reviewTask)
        guard nearBookEnd, completionRequest == request, !Task.isCancelled else { return }
        if let ledger { completionLedger = ledger }
        if let finished = summary?.scope?.finishedBooks { completionFinishedBooksCount = finished }
        if let review { completionReviewContext = review }
    }

    func loadReadingWordsPerMinute() async {
        if case let .device(bookID, revisionID) = publication.content {
            guard let book = try? DeviceLibrary.book(bookID), book.content.revisionID == revisionID else { return }
            let wordCount = await DeviceReadingStatistics.cacheEpubWordCount(book)
            if !Task.isCancelled {
                readingWordsPerMinute = DeviceReadingStatistics.wordsPerMinute(
                    for: records.sessions,
                    revision: revisionID,
                    wordCount: wordCount
                )
            }
            return
        }
        guard let server = try? connection(),
              let scope = try? server.readingScope(publication.content),
              let overview = try? await server.readingBookOverview(bookID: scope.book),
              !Task.isCancelled else { return }
        bookOverview = overview
        completionLedger = overview.ledger
        readingWordsPerMinute = overview.stats.wordsPerMinute
    }

    private var liveActivityBookIdentity: (source: String, id: String) {
        switch publication.content {
        case .device(let bookID, _):
            return ("device", bookID.uuidString)
        case .server(_, _, let bookVersionID, _):
            return ("server", bookVersionID)
        }
    }

    private func currentManualElapsedSeconds() -> TimeInterval {
        var total = timerAccumulatedSeconds
        if !timerIsPaused, let uptime = timerUptime {
            total += max(0, ProcessInfo.processInfo.systemUptime - uptime)
        }
        return min(86_400, max(0, total))
    }

    func startTimer() {
        finishAfterSavingTime = false
        guard ReadingTimerFocus.acquire(timerFocusID, manual: true, pause: {}) else { return }
        refreshAutomaticDraft()
        guard settleAutomatic() else {
            ReadingTimerFocus.release(timerFocusID)
            return
        }
        guard ReadingTimerFocus.acquire(timerFocusID, manual: true, pause: {}) else { return }
        manualSessionID = UUID().uuidString
        manualFragments = []
        manualSegmentStart = AutomaticReadingTimer.now
        manualStartAnchor = controls.position
        timerStart = Date()
        timerUptime = ProcessInfo.processInfo.systemUptime
        timerAccumulatedSeconds = 0
        timerIsPaused = false
        timeZone = .current
        timerClaimAt = AutomaticReadingTimer.now
        renewTimerClaim(force: true, explicit: true)
        checkpointManualTimer()
        startManualActivity()
    }

    private func startManualActivity() {
        let identity = liveActivityBookIdentity
        let startedAt = Date().addingTimeInterval(-currentManualElapsedSeconds())
        ReadingLiveActivityController.shared.startManual(
            bookTitle: publication.title,
            bookAuthor: publication.author,
            bookSource: identity.source,
            bookID: identity.id,
            progress: controls.position?.fraction,
            startedAt: startedAt
        )
    }

    func toggleManualTimerPause() {
        guard timerStart != nil else { return }
        let nowUptime = ProcessInfo.processInfo.systemUptime
        if timerIsPaused {
            timerIsPaused = false
            manualSegmentStart = max(AutomaticReadingTimer.now, manualFragments.last?.endedAt ?? 0)
            timerUptime = nowUptime
            timerStart = Date().addingTimeInterval(-timerAccumulatedSeconds)
            timerClaimAt = AutomaticReadingTimer.now
            renewTimerClaim(force: true, explicit: true)
            if !ReadingLiveActivityController.shared.isActive { startManualActivity() }
        } else {
            let elapsed = currentManualElapsedSeconds()
            manualFragments = measuredManualFragments(elapsed)
            timerAccumulatedSeconds = elapsed
            timerIsPaused = true
            timerUptime = nil
            releaseTimerClaim()
        }
        checkpointManualTimer()
        ReadingLiveActivityController.shared.updateManual(
            accumulatedSeconds: Int(timerAccumulatedSeconds),
            isPaused: timerIsPaused,
            progress: controls.position?.fraction
        )
    }

    private func measuredManualFragments(_ elapsed: TimeInterval) -> [ReadingTimeFragment] {
        let delta = Int(elapsed * 1000) - Int(timerAccumulatedSeconds * 1000)
        guard delta > 0 else { return manualFragments }
        return manualFragments + [ReadingTimeFragment(startedAt: manualSegmentStart, endedAt: manualSegmentStart + delta)]
    }

    private func manualDraft(suspending: Bool) -> ManualReadingDraft? {
        guard timerStart != nil else { return nil }
        let elapsed = currentManualElapsedSeconds()
        let seconds = Int(elapsed)
        let fragments = measuredManualFragments(elapsed)
        let start = fragments.first?.startedAt ?? manualSegmentStart
        let from = manualStartAnchor
        let to = controls.position
        let ordered = from?.fraction.flatMap { low in to?.fraction.map { low <= $0 } } ?? false
        let time = ReaderTime(id: manualSessionID, startedAt: start, endedAt: fragments.last?.endedAt ?? start,
            durationSeconds: seconds, date: ReaderTime.dateString(start, in: timeZone), timezone: timeZone.identifier,
            source: "manual", revisionId: publication.content.revisionID, fragments: fragments,
            startCfi: ordered ? from?.cfi : nil, endCfi: ordered ? to?.cfi : nil,
            startFraction: ordered ? from?.fraction : nil, endFraction: ordered ? to?.fraction : nil)
        return ManualReadingDraft(owner: suspending || timerIsPaused ? nil : ManualReadingDraft.processID,
            deadline: timerIsPaused ? nil : AutomaticReadingTimer.now + ManualReadingDraft.graceMinutes * 60_000,
            elapsed: elapsed, startAnchor: from, time: time)
    }

    @discardableResult
    private func persistManualDraft(_ draft: ManualReadingDraft?) -> Bool {
        do {
            if isRemote {
                guard let remoteStore else { throw ServerError.status(401) }
                try remoteStore.saveManualDraft(draft, for: publication.content)
            } else {
                records = try deviceRecords.apply(.manualDraft(draft))
            }
            return true
        } catch {
            showToast(BookDockServer.userFacingMessage(for: error), style: .error)
            return false
        }
    }

    func checkpointManualTimer() {
        if let draft = manualDraft(suspending: false) { persistManualDraft(draft) }
    }

    func restoreManualTimer() {
        guard timerStart == nil, scenePhase == .active else { return }
        do {
            let saved: ManualReadingDraft?
            if isRemote {
                saved = try remoteStore?.manualDraft(for: publication.content)
            } else {
                saved = try deviceRecords.load().manualDraft
            }
            guard let saved, let start = saved.time.startedAt,
                  ReadingTimerFocus.acquire(timerFocusID, manual: true, pause: {}) else { return }
            manualSessionID = saved.time.id
            manualFragments = saved.time.fragments ?? []
            manualSegmentStart = max(AutomaticReadingTimer.now, manualFragments.last?.endedAt ?? 0)
            manualStartAnchor = saved.startAnchor
            timeZone = saved.time.timezone.flatMap { TimeZone(identifier: $0) } ?? .current
            timerAccumulatedSeconds = saved.elapsed
            timerIsPaused = saved.paused
            timerStart = Date(timeIntervalSince1970: Double(start) / 1000)
            guard !timerIsPaused else { return }
            timerStart = Date().addingTimeInterval(-saved.elapsed)
            timerUptime = ProcessInfo.processInfo.systemUptime
            timerClaimAt = AutomaticReadingTimer.now
            // Cancel expiry before a background scan can settle a resumed session.
            persistManualDraft(ManualReadingDraft(owner: ManualReadingDraft.processID,
                deadline: AutomaticReadingTimer.now + ManualReadingDraft.graceMinutes * 60_000,
                elapsed: saved.elapsed, startAnchor: saved.startAnchor, time: saved.time))
            renewTimerClaim(force: true)
            startManualActivity()
        } catch {
            showToast(BookDockServer.userFacingMessage(for: error), style: .error)
        }
    }

    func suspendManualTimer() {
        guard !timerIsPaused, let draft = manualDraft(suspending: true) else { return }
        if persistManualDraft(draft) {
            resetManualClock()
        } else {
            toggleManualTimerPause()
        }
    }

    private func resetManualClock() {
        timerStart = nil
        manualFragments = []
        timerUptime = nil
        timerAccumulatedSeconds = 0
        timerIsPaused = false
        manualStartAnchor = nil
        ReadingTimerFocus.release(timerFocusID)
        releaseTimerClaim()
        ReadingLiveActivityController.shared.endAllImmediately()
    }

    func clearManualTimer() {
        if persistManualDraft(nil) { resetManualClock() }
    }

    func stopTimer() {
        guard timerStart != nil else { return }
        if !timerIsPaused { toggleManualTimerPause() }
        ReadingLiveActivityController.shared.endAllImmediately()
        guard let time = manualDraft(suspending: false)?.time, time.durationSeconds > 0 else {
            clearManualTimer()
            return
        }
        pendingTime = time
    }

    func saveTime(_ time: ReaderTime) {
        guard let original = pendingTime else { return }
        let finish = finishAfterSavingTime
        run {
            try await commitManualTime(time, original: original)
            clearManualTimer()
            pendingTime = nil
            finishAfterSavingTime = false
            if finish { try await markReadingFinished() }
        }
    }

    func commitManualTime(_ time: ReaderTime, original: ReaderTime, replaceSessionIDs: [String] = []) async throws {
        let unchanged = time.date == original.date && time.startedAt == original.startedAt &&
            time.endedAt == original.endedAt && time.durationSeconds == original.durationSeconds && time.timezone == original.timezone
        let timezone = time.timezone ?? timeZone.identifier
        if unchanged {
            if isRemote {
                let server = try connection()
                do {
                    try await server.addReadingTime(original, timezone: timezone, content: publication.content,
                                                    replaceSessionIds: replaceSessionIDs)
                } catch where replaceSessionIDs.isEmpty && BookDockServer.isTransportFailure(error) {
                    try queue(.time(original, timezone))
                    return
                }
                try? await remoteStore?.refreshRecords(publication.content, from: server)
                try loadRemoteSnapshot()
            } else {
                records = try deviceRecords.apply(.archiveTime(original, replacing: Set(replaceSessionIDs)))
            }
        } else {
            let input = ArchiveTimeInput(date: time.date, durationSeconds: time.durationSeconds,
                startedAt: time.startedAt, timezone: timezone, replaceSessionIDs: replaceSessionIDs,
                startFraction: time.startFraction, endFraction: time.endFraction)
            _ = try await ArchiveCommands.addTime(input, requestID: time.id, content: publication.content, server: server)
            if isRemote, let server {
                try? await remoteStore?.refreshRecords(publication.content, from: server)
                try loadRemoteSnapshot()
            } else {
                records = try deviceRecords.load()
            }
        }
    }

    var automaticBodyVisible: Bool {
        automaticTimingEnabled && !speechPlaying && readerVisible && scenePhase == .active && controls.ready && failure == nil &&
            panel == nil && mediaPlayback == nil && viewingImage == nil && draft == nil && timerStart == nil && pendingTime == nil
    }

    func close() {
        suspendManualTimer()
        pauseAutomatic()
        releaseTimerClaim()
        ReadingLiveActivityController.shared.endAllImmediately()
        onClose()
    }

    func observeAutomatic(_ anchor: ReaderAnchor, activity: AutomaticReadingTimer.Activity) {
        guard automaticBodyVisible, anchor.fraction != nil else { return }
        let uptime = ProcessInfo.processInfo.systemUptime
        let now = AutomaticReadingTimer.now
        if automaticTimer.isRunning && activity != .passive {
            automaticTimer.pauseIfIdle(uptime: uptime)
            if !automaticTimer.isRunning { suspendAutomaticDraft() }
        }
        let wasRunning = automaticTimer.isRunning
        if !wasRunning {
            guard activity != .passive, ReadingTimerFocus.acquire(timerFocusID, manual: false, pause: pauseAutomatic) else { return }
            refreshAutomaticDraft()
        }
        automaticTimer.observe(anchor, activity: activity, revision: publication.content.revisionID, now: now, uptime: uptime)
        guard activity != .passive, automaticTimer.isRunning else { return }
        timerClaimAt = max(now, (timerClaimAt ?? 0) + 1)
        if !wasRunning { updateAutomaticTimer() }
        renewTimerClaim(force: !wasRunning)
    }

    func updateAutomaticTimer() {
        guard readerVisible, automaticTimer.draft != nil else { return }
        let uptime = ProcessInfo.processInfo.systemUptime
        let wasRunning = automaticTimer.isRunning
        automaticTimer.pauseIfIdle(uptime: uptime)
        if wasRunning && !automaticTimer.isRunning { suspendAutomaticDraft() }
        guard let snapshot = automaticTimer.snapshot(uptime: uptime) else { return }
        if !automaticTimer.isRunning {
            if snapshot.expiresAt <= AutomaticReadingTimer.now { refreshAutomaticDraft() }
        } else if snapshot.time.durationSeconds >= 86_400 ||
            (snapshot.time.fragments?.count ?? 0) >= 5_000 || (snapshot.time.coverage?.count ?? 0) >= 5_000 {
            _ = settleAutomatic()
        } else if wasRunning {
            do { try saveAutomatic(snapshot) }
            catch { timerLog.error("Unable to checkpoint automatic reading: \(error.localizedDescription, privacy: .public)") }
        }
    }

    func pauseAutomatic() {
        guard automaticTimer.isRunning else { return }
        automaticTimer.pause(uptime: ProcessInfo.processInfo.systemUptime)
        suspendAutomaticDraft()
    }

    func suspendAutomaticDraft() {
        ReadingTimerFocus.release(timerFocusID)
        releaseTimerClaim()
        do { try saveAutomatic(automaticTimer.draft) }
        catch { timerLog.error("Unable to suspend automatic reading: \(error.localizedDescription, privacy: .public)") }
    }

    func refreshAutomaticDraft() {
        guard !automaticTimer.isRunning else { return }
        do {
            if isRemote {
                automaticTimer.draft = try remoteStore?.automaticDraft(for: publication.content)
            } else {
                records = try deviceRecords.load()
                automaticTimer.draft = records.automaticDraft
            }
        } catch { timerLog.error("Unable to load automatic reading: \(error.localizedDescription, privacy: .public)") }
    }

    @discardableResult
    func settleAutomatic() -> Bool {
        pauseAutomatic()
        guard let draft = automaticTimer.draft else { return true }
        do {
            try saveAutomatic(nil, settling: draft)
            automaticTimer.draft = nil
            return true
        } catch {
            timerLog.error("Unable to settle automatic reading: \(error.localizedDescription, privacy: .public)")
            return false
        }
    }

    func saveAutomatic(_ draft: AutomaticReadingDraft?, settling: AutomaticReadingDraft? = nil) throws {
        if isRemote {
            guard let remoteStore else { throw ServerError.status(401) }
            try remoteStore.saveAutomaticDraft(draft, settling: settling, for: publication.content)
        } else {
            records = try deviceRecords.apply(.automaticDraft(draft, settling: settling?.settled))
        }
    }

    func renewTimerClaim(force: Bool = false, explicit: Bool = false) {
        guard isRemote, let server, let activityAt = timerClaimAt, timerStart != nil || automaticTimer.isRunning else { return }
        let now = AutomaticReadingTimer.now
        guard force || now - lastClaimRequestAt >= 10_000 else { return }
        lastClaimRequestAt = now
        leaseGeneration += 1
        let generation = leaseGeneration
        let manual = timerStart != nil
        let deviceID = RemoteReadingStore.timerDeviceID
        Task { @MainActor in
            do {
                let granted = try await server.claimReadingTimer(deviceID: deviceID, activityAt: activityAt, manual: manual, explicit: explicit)
                guard generation == leaseGeneration else {
                    if granted && timerClaimAt == nil { try? await server.releaseReadingTimer(deviceID: deviceID, activityAt: activityAt) }
                    return
                }
                if !granted {
                    if manual && !timerIsPaused { toggleManualTimerPause() }
                    else if !manual { pauseAutomatic() }
                }
            } catch let error as ServerError where !manual && generation == leaseGeneration && [401, 403].contains(error.httpStatus ?? 0) {
                pauseAutomatic()
            } catch {}
        }
    }

    func releaseTimerClaim() {
        guard let activityAt = timerClaimAt else { return }
        leaseGeneration += 1
        timerClaimAt = nil
        if isRemote, let server {
            let id = RemoteReadingStore.timerDeviceID
            Task { try? await server.releaseReadingTimer(deviceID: id, activityAt: activityAt) }
        }
    }

    func run(_ operation: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task { @MainActor in
            defer { busy = false }
            do { try await operation() }
            catch { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
        }
    }

    func showToast(_ text: String, style: ToastMessage.Style = .info) {
        toastState.show(text, style: style)
    }
}
