import OSLog
import SwiftUI

extension ReadingScreen {
    func load() async {
        guard !initialized else { return }
        appearance.systemDark = effectiveSystemDark
        appearance.reduceMotion = reduceMotion
        do {
            if isRemote {
                try loadRemoteSnapshot()
                automaticTimer.draft = try remoteStore?.automaticDraft(for: publication.content)
            } else {
                records = try deviceRecords.load()
                automaticTimer.draft = records.automaticDraft
            }
        } catch {
            readerLog.debug("Initial records load fallback: \(error.localizedDescription, privacy: .public)")
        }
        if !isRemote {
            replacementRules = ReadingRules.cachedDeviceReplacements(for: publication.content, server: server)
        }
        theme = server?.cachedReaderTheme(for: publication.content) ?? ReaderTheme.device(for: publication.content)
        syncChineseConversionFromTheme(theme)
        initialized = true
        if let server {
            let initialTheme = theme
            async let refreshTheme = server.readerTheme(for: publication.content)
            if !isRemote {
                // Keep the device publication's text transforms stable while refreshing the account caches for its next open.
                async let refreshRules = try? server.globalReplacementRules()
                if let refreshed = await refreshTheme, !Task.isCancelled,
                   theme == initialTheme, refreshed.chineseConversion == controls.chineseConversion {
                    theme = refreshed
                }
                _ = await refreshRules
                return
            }
            async let refreshReplacements: Void = refreshOpeningReplacements(from: server)
            if !publication.usingDownload {
                do {
                    try await remoteStore?.refreshRecords(publication.content, from: server)
                } catch where BookDockServer.isTransportFailure(error) || error is CancellationError {
                } catch {
                    readerLog.debug("Background records refresh skipped: \(error.localizedDescription, privacy: .public)")
                }
            }
            if let refreshed = await refreshTheme, !Task.isCancelled, theme == initialTheme,
               refreshed.chineseConversion == controls.chineseConversion {
                theme = refreshed
            }
            await refreshReplacements
        }
    }

    private func refreshOpeningReplacements(from server: BookDockServer) async {
        guard let account = server.account else { return }
        let refreshID = replacementRefreshID
        let content = publication.content
        do {
            let rules = try await server.replacementRules(for: content)
            guard !Task.isCancelled, readerVisible, failure == nil, remoteStore?.isActive != false,
                  server.account == account, replacementRefreshID == refreshID else { return }
            ReadingRules.cacheReplacements(rules, for: content, account: account)
            // Apply automatically while the opening remains untouched; once the user has interacted,
            // keep the current text and interaction state stable until the next open.
            if (!hasPresentedPublication && !controls.ready) || canAutoApplyOpeningReplacements {
                applyReplacementRules(rules)
            }
        } catch where BookDockServer.isTransportFailure(error) || BookDockServer.isCancellation(error) {
        } catch {
            readerLog.debug("Background replacement refresh skipped: \(error.localizedDescription, privacy: .public)")
        }
    }

    private var canAutoApplyOpeningReplacements: Bool {
        !hasUserNavigated
            && controls.selection == nil
            && panel == nil
            && draft == nil
            && viewingIdea == nil
            && viewingIdeaList == nil
            && dictionaryDraft == nil
            && translationDraft == nil
            && shareDraft == nil
            && selectionReplacementDraft == nil
            && endReviewEditor == nil
            && pendingTime == nil
            && mediaPlayback == nil
            && viewingImage == nil
            && !chromeVisible
            && speechState == .idle
            && (controls.autoReadingState?.status ?? .idle) == .idle
    }

    func syncChineseConversionFromTheme(_ theme: ReaderTheme?) {
        controls.setChineseConversion(theme?.chineseConversion ?? .off)
        controls.setCleanReading(theme?.cleanReading ?? false)
    }

    func loadRemoteSnapshot() throws {
        guard let remoteStore else { return }
        let (snapshot, pending) = try remoteStore.snapshot(publication.content)
        let revisionID = publication.content.revisionID
        if !initialized {
            progress = if let latest = snapshot.progress, let revision = latest.progressRevisionId,
                          revision != revisionID, latest.fallbackCFI(for: revisionID) == nil {
                nil
            } else {
                snapshot.progress
            }
            pendingPosition = pending?.cfi
            displayedProgressVersion = snapshot.progress?.updatedAt
        } else if let latest = snapshot.progress, let version = latest.updatedAt,
                  version > (displayedProgressVersion ?? 0),
                  try ((latest.locationAvailable == false && latest.fallbackCFI(for: revisionID) == nil)
                       || remoteStore.isOwnProgress(latest, for: publication.content)) {
            displayedProgressVersion = version
        }
        if records.marks != snapshot.records.marks {
            records = snapshot.records
            showMarks()
        } else {
            records = snapshot.records
        }
        reconcileRemotePosition()
    }

    func refreshRemotePosition() async {
        guard isRemote, let server, let remoteStore, failure == nil else { return }
        attemptedProgressVersion = nil
        do {
            try await remoteStore.revalidateOpening(publication, from: server)
            try Task.checkCancellation()
            try loadRemoteSnapshot()
        } catch let error as ServerError where [401, 403, 404].contains(error.httpStatus ?? 0) {
            guard !Task.isCancelled, remoteStore.isActive else { return }
            controls.ready = false
            failure = error.localizedDescription
        } catch PublicationError.revision {
            guard !Task.isCancelled, remoteStore.isActive else { return }
            showToast(bookDockText("书籍已有新版本，下次打开时将使用新版本。"), style: .info)
        } catch where BookDockServer.isTransportFailure(error) || BookDockServer.isCancellation(error) {
        } catch {
            readerLog.debug("Background opening revalidation skipped: \(error.localizedDescription, privacy: .public)")
        }
    }

    func reconcileRemotePosition() {
        guard initialized, controls.ready, !controls.navigationActive, failure == nil, scenePhase == .active,
              syncedPositionTask == nil, let remoteStore, remoteStore.isActive,
              let (snapshot, _) = try? remoteStore.snapshot(publication.content), let latest = snapshot.progress,
              let version = latest.updatedAt, version > (displayedProgressVersion ?? 0),
              version != attemptedProgressVersion else { return }
        let revisionID = publication.content.revisionID
        let fallback = latest.fallbackCFI(for: revisionID)
        guard fallback != nil || (latest.locationAvailable != false && latest.progressRevisionId == revisionID) else { return }
        attemptedProgressVersion = version
        let requestedAt = remoteStore.progressRequestTime(latest, for: publication.content)
        syncedPositionTask = Task {
            let restored = await controls.restoreSyncedPosition(latest, revisionID: revisionID, requestedAt: requestedAt)
            syncedPositionTask = nil
            guard !Task.isCancelled, remoteStore.isActive else { return }
            if restored && version > (displayedProgressVersion ?? 0) { displayedProgressVersion = version }
            reconcileRemotePosition()
        }
    }

    func checkpointPosition(_ anchor: ReaderAnchor, activity: AutomaticReadingTimer.Activity) {
        guard anchor.fraction != nil else { return }
        defer { lastRecordedAnchor = anchor }
        guard let lastRecordedAnchor, lastRecordedAnchor.cfi != anchor.cfi,
              controls.ready, activity != .initial, activity != .sync else { return }
        hasUserNavigated = true
        do {
            if isRemote, let server, let remoteStore {
                try remoteStore.enqueue(.progress(anchor, expectedUpdatedAt: displayedProgressVersion), for: publication.content)
                remoteStore.scheduleProgressFlush(using: server)
            } else if !isRemote {
                records = try deviceRecords.apply(.position(anchor.fraction))
            }
        } catch {
            readerLog.debug("Position checkpoint skipped: \(error.localizedDescription, privacy: .public)")
        }
    }

    func queue(_ operation: RemoteReadingStore.Change) throws {
        guard let remoteStore else { throw ServerError.status(401) }
        try remoteStore.enqueue(operation, for: publication.content)
        try loadRemoteSnapshot()
    }

    func connection() throws -> BookDockServer {
        guard isRemote, let server else { throw ServerError.status(401) }
        return server
    }

    func openContents(_ tab: ReaderContentsSheet.Tab) {
        contentsTab = tab
        panel = .contents
    }

    func search(_ term: String) {
        guard controls.ready, !term.isEmpty,
              term != lastSubmittedQuery || (!controls.searching && controls.searchFailed) else { return }
        lastSubmittedQuery = term
        selectedSearchMatchID = nil
        searchResultScrollPosition = nil
        searchResultScrollOffset = nil
        searchNavigatorVisible = false
        controls.search(term)
    }

    func invalidateSearch() {
        lastSubmittedQuery = ""
        selectedSearchMatchID = nil
        searchResultScrollPosition = nil
        searchResultScrollOffset = nil
        searchNavigatorVisible = false
        controls.clearSearch()
    }

    func selectSearchMatch(_ match: ReaderControls.SearchMatch, opensNavigator: Bool = false) {
        guard !searchNavigationPending else { return }
        let recordHistory = !searchNavigatorVisible
        searchNavigationPending = true
        Task { @MainActor in
            defer { searchNavigationPending = false }
            if await controls.jumpToSearchMatch(match, recordHistory: recordHistory) {
                selectedSearchMatchID = match.id
                searchResultScrollPosition = match.id
                searchResultScrollOffset = nil
                if opensNavigator {
                    searchNavigatorVisible = true
                    chromeVisible = false
                }
            } else {
                showToast(bookDockText("无法定位到该搜索结果"))
            }
        }
    }

    func moveSearchMatch(from index: Int, by offset: Int) {
        let count = controls.matches.count
        guard count > 1 else { return }
        selectSearchMatch(controls.matches[(index + offset + count) % count])
    }

    var visibleFriendIdeas: [ReaderIdea] {
        guard isRemote, theme?.showFriendIdeas ?? true else { return [] }
        return remoteIdeas.filter { !$0.own && $0.locationAvailable }
    }

    func refreshRemoteIdeas() async {
        guard isRemote, let server else { return }
        var libraryID = publication.ideaLibraryID
        var listingID = publication.ideaListingID
        if (libraryID == nil || listingID == nil),
           case let .server(_, _, bookID, _) = publication.content,
           let detail = try? await server.detail(for: bookID) {
            libraryID = libraryID ?? detail.ideaLibraryID
            listingID = listingID ?? detail.ideaListingID
        }
        guard let libraryID, let listingID, !Task.isCancelled else { return }
        if let fetched = try? await server.readerIdeas(for: publication.content, libraryID: libraryID, listingID: listingID),
           !Task.isCancelled {
            remoteIdeas = fetched
            showMarks()
        }
    }

    func resolvedIdeaPopoverItems(for event: ReaderControls.IdeaHitEvent) -> [ReaderIdeaPopoverItem] {
        let remoteByID = Dictionary(uniqueKeysWithValues: remoteIdeas.map { ($0.annotation.id, $0) })
        let ownByID = Dictionary(uniqueKeysWithValues: records.marks.filter { $0.type == .note }.map { ($0.id, $0) })
        let showFriends = theme?.showFriendIdeas ?? true
        return event.ideas.compactMap { hit in
            let anchor = ReaderAnchor(
                cfi: hit.cfi,
                text: hit.text,
                chapter: event.chapter,
                spineHref: hit.spineHref,
                textOffset: hit.textOffset
            )
            if let ownMark = ownByID[hit.id] {
                let remoteMeta = remoteByID[hit.id]
                let likes = remoteMeta?.likeCount ?? 0
                let comments = remoteMeta?.commentCount ?? 0
                let shared = ownMark.visibility == .shared || likes > 0 || comments > 0
                return ReaderIdeaPopoverItem(
                    id: ownMark.id,
                    mark: ownMark,
                    cfi: hit.cfi,
                    rect: hit.rect,
                    own: true,
                    authorName: nil,
                    likeCount: likes,
                    commentCount: comments,
                    isShared: shared,
                    anchor: anchor
                )
            }
            if showFriends, let friendIdea = remoteByID[hit.id], !friendIdea.own {
                return ReaderIdeaPopoverItem(
                    id: friendIdea.annotation.id,
                    mark: friendIdea.annotation,
                    cfi: hit.cfi,
                    rect: hit.rect,
                    own: false,
                    authorName: friendIdea.author.name,
                    authorAvatarKey: friendIdea.author.avatarKey,
                    likeCount: friendIdea.likeCount,
                    commentCount: friendIdea.commentCount,
                    isShared: true,
                    anchor: anchor
                )
            }
            return nil
        }
    }

    func runQueuedPopoverActionIfNeeded() {
        guard let action = queuedPopoverAction else { return }
        queuedPopoverAction = nil
        guard readerVisible else { return }
        switch action {
        case let .draft(nextDraft):
            draft = nextDraft
        case let .share(nextShare):
            shareDraft = nextShare
        case let .delete(mark):
            requestDelete(mark)
        case let .detail(item):
            viewingIdea = item
        case let .list(items):
            viewingIdeaList = IdeaListPresentation(items: items)
        }
    }

    func resolvedOverlappingHighlight(for event: ReaderControls.IdeaHitEvent) -> ReaderIdeaPopoverHighlightShortcut? {
        for hit in event.highlights {
            if let mark = records.marks.first(where: { $0.id == hit.id && $0.type == .highlight }) {
                return ReaderIdeaPopoverHighlightShortcut(mark: mark, hit: hit)
            }
        }
        return nil
    }

    func showMarks() {
        controls.showMarks(records.marks, friendIdeas: visibleFriendIdeas, revision: publication.content.revisionID)
    }

    func toggleBookmark() {
        run {
            guard let action = try await controls.bookmarkAction(), readerVisible else { return }
            if let id = action.id {
                guard let mark = records.marks.first(where: { $0.id == id && $0.type == .bookmark }) else { return }
                try deleteMark(mark)
            } else if let cfi = action.cfi, let title = action.text {
                let mark = ReaderMark(id: UUID().uuidString, type: .bookmark, cfiRange: cfi, cfiAnchor: cfi,
                    text: title, note: nil, chapter: action.chapter, style: "underline", color: "yellow",
                    revisionId: publication.content.revisionID, locationAvailable: true,
                    contextText: action.contextText, chapterHref: action.chapterHref)
                try annotationCommands.saveMark(mark, creating: true)
                try refreshAnnotations()
            }
        }
    }

    @discardableResult
    func addMark(_ type: ReaderMarkType, at anchor: ReaderAnchor, note: String? = nil, style: String? = nil,
                 color: String? = nil, images: [ReaderContentImage]? = nil,
                 visibility: ReaderVisibility? = nil) throws -> String {
        let markID = UUID().uuidString
        let resolvedStyle = style ?? (type == .highlight ? "highlight" : "underline")
        let resolvedColor = color ?? "yellow"
        let initial = ReaderMark(id: markID, type: type, cfiRange: anchor.cfi,
            cfiAnchor: nil, text: anchor.text ?? "", note: note,
            chapter: anchor.chapter, style: resolvedStyle,
            color: resolvedColor, revisionId: publication.content.revisionID, locationAvailable: true,
            visibility: isRemote && type == .note ? visibility : nil)
        try persistMark(initial, creating: true, images: images)
        return markID
    }

    func restyleMark(_ mark: ReaderMark, style: String, color: String) {
        run {
            var edited = mark
            edited.style = style
            edited.color = color
            try annotationCommands.saveMark(edited, creating: false)
            try refreshAnnotations()
        }
    }

    func editMark(_ mark: ReaderMark, text: String, images: [ReaderContentImage]? = nil,
                  visibility: ReaderVisibility? = nil) throws {
        var edited = mark
        if mark.type == .note {
            edited.note = text
            if isRemote { edited.visibility = visibility ?? edited.visibility }
        } else { edited.text = text }
        try persistMark(edited, creating: false, images: images)
    }

    func persistMark(_ mark: ReaderMark, creating: Bool, images: [ReaderContentImage]?) throws {
        guard !busy, readerVisible else { throw ReaderServiceError.busy }
        try annotationCommands.saveMark(mark, creating: creating, images: images)
        // A refresh failure must not prompt a second write of an already saved mark.
        do { try refreshAnnotations() }
        catch { readerLog.debug("Annotation refresh skipped: \(error.localizedDescription, privacy: .public)") }
    }

    func requestDelete(_ mark: ReaderMark) {
        if annotationCommands.undoAvailability(for: mark) == .beforeSubmission {
            deletingIdeaConfirmation = mark
        } else {
            delete(mark)
        }
    }

    func delete(_ mark: ReaderMark) {
        run { try deleteMark(mark) }
    }

    func deleteMark(_ mark: ReaderMark) throws {
        let commands = annotationCommands
        let deletion = try commands.delete(mark.id)
        if commands.undoAvailability(for: mark) == .afterDeletion {
            undoManager?.registerUndo(withTarget: controls) { _ in
                MainActor.assumeIsolated {
                    do {
                        try commands.undo(deletion)
                        if readerVisible { try refreshAnnotations() }
                    } catch {
                        if readerVisible { showToast(BookDockServer.userFacingMessage(for: error), style: .error) }
                    }
                }
            }
        }
        try refreshAnnotations()
    }

    func refreshAnnotations() throws {
        if isRemote { try loadRemoteSnapshot() }
        else {
            records = try deviceRecords.load()
            showMarks()
        }
    }

}
