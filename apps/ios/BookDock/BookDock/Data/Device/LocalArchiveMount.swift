import Foundation
import JavaScriptCore
import OSLog

nonisolated enum LocalArchiveMountError: LocalizedError {
    case archiveNotFound
    case targetUnavailable
    case targetChanged
    case locatorUnavailable
    case archiveChanged
    case positionsChanged

    var errorDescription: String? {
        switch self {
        case .archiveNotFound: return bookDockText("未找到要关联的历史档案。")
        case .targetUnavailable: return bookDockText("所选书籍不可用或已移除。")
        case .targetChanged: return bookDockText("目标书籍内容已变化，请重新定位后再试。")
        case .locatorUnavailable: return bookDockText("本地定位服务当前不可用。")
        case .archiveChanged, .positionsChanged: return bookDockText("关联预览已变化，请重新匹配。")
        }
    }
}

nonisolated struct LocalArchiveLocatorItem: Decodable, Sendable {
    let recordId: String
    let text: String
    let state: String
    let chapter: String?
    let sourceChapter: String?
    let cfiRange: String?
    let fallbackCfiRange: String?
    let chapterIndex: Int?
    let chapterHref: String?
}

nonisolated struct LocalArchiveLocatorResult: Decodable, Sendable {
    let targetBookVersionId: String
    let targetRevisionId: String
    let chapters: Int
    let items: [LocalArchiveLocatorItem]
}

nonisolated struct LocalArchiveMountResult: Sendable {
    let targetBookVersionId: String
    let migrated: Int
    let positioned: Int
    let durationSeconds: Int
}

enum LocalArchiveMount {
    struct Preview {
        let entry: DeviceHistoryImport.Entry
        let targetBookID: UUID
        let occupied: Set<String>
        let report: LocalArchiveLocatorResult
    }

    static func report(entryID: String, targetBookID: UUID) async throws -> Preview {
        guard let entry = try DeviceHistoryImport.entries().first(where: { $0.id == entryID }) else {
            throw LocalArchiveMountError.archiveNotFound
        }
        guard let target = try? DeviceLibrary.book(targetBookID),
              target.deletedAt == nil, target.catalogRemoved != true,
              ["epub", "txt"].contains(target.format) else {
            throw LocalArchiveMountError.targetUnavailable
        }
        let records = try DeviceReadingRecords(content: target.content).load()
        let occupied = occupiedRanges(records, excluding: Set(entry.marks.map(\.id)))
        let report = try await computeReport(entry: entry, target: target, occupied: occupied.sorted())
        try Task.checkCancellation()
        return Preview(entry: entry, targetBookID: targetBookID, occupied: occupied, report: report)
    }

    static func mount(_ preview: Preview) throws -> LocalArchiveMountResult {
        try Task.checkCancellation()
        let entryID = preview.entry.id
        let report = preview.report
        guard let freshEntry = try DeviceHistoryImport.entries().first(where: { $0.id == entryID }),
              freshEntry == preview.entry else {
            throw LocalArchiveMountError.archiveChanged
        }
        guard let freshTarget = try? DeviceLibrary.book(preview.targetBookID),
              freshTarget.deletedAt == nil, freshTarget.catalogRemoved != true,
              freshTarget.content.revisionID == report.targetRevisionId else {
            throw LocalArchiveMountError.targetChanged
        }
        let records = try DeviceReadingRecords(content: freshTarget.content).load()
        let batchIDs = Set(freshEntry.marks.map(\.id))
        let occupied = occupiedRanges(records, excluding: batchIDs)
        guard occupied == preview.occupied else { throw LocalArchiveMountError.positionsChanged }
        let itemsByID = Dictionary(uniqueKeysWithValues: report.items.map { ($0.recordId, $0) })
        let now = Int(Date().timeIntervalSince1970 * 1000)
        var used = Set<String>()
        var merged: [ReaderMark] = []
        merged.reserveCapacity(freshEntry.marks.count)
        for mark in freshEntry.marks {
            let item = itemsByID[mark.id]
            let freshItem = item.flatMap { $0.text == mark.text ? $0 : nil }
            var cfi: String? = nil
            if let freshItem, let candidate = freshItem.cfiRange ?? freshItem.fallbackCfiRange,
               candidate.hasPrefix("epubcfi("), !occupied.contains(candidate), !used.contains(candidate) {
                cfi = candidate
                used.insert(candidate)
            }
            let targetChapter = freshItem?.chapter?.trimmingCharacters(in: .whitespacesAndNewlines)
            let chapter = (targetChapter?.isEmpty == false) ? targetChapter : mark.chapter
            let targetHref = freshItem?.chapterHref?.trimmingCharacters(in: .whitespacesAndNewlines)
            let chapterHref = (targetHref?.isEmpty == false) ? targetHref : mark.chapterHref
            merged.append(ReaderMark(
                id: mark.id,
                type: mark.type,
                cfiRange: cfi,
                cfiAnchor: nil,
                text: mark.text,
                note: mark.note,
                chapter: chapter,
                style: mark.style,
                color: mark.color,
                revisionId: cfi != nil ? report.targetRevisionId : nil,
                locationAvailable: cfi != nil,
                createdAt: mark.createdAt,
                updatedAt: now,
                visibility: mark.visibility,
                images: mark.images,
                contextText: mark.contextText,
                chapterHref: chapterHref,
                importChapterIndex: mark.importChapterIndex
            ))
        }
        let applied = try DeviceReadingRecords(content: freshTarget.content)
            .applyImportedArchive(entryID: entryID, marks: merged, durationSeconds: freshEntry.durationSeconds)
        // Only remove the source archive after the target write succeeded. A
        // failed removal leaves the archive intact; retrying the mount is
        // idempotent because marks dedupe by id and duration by entry id.
        _ = try DeviceHistoryImport.removeEntry(entryID)
        return LocalArchiveMountResult(
            targetBookVersionId: freshTarget.id.uuidString,
            migrated: applied.inserted,
            positioned: applied.positioned,
            durationSeconds: freshEntry.durationSeconds
        )
    }

    private static func computeReport(entry: DeviceHistoryImport.Entry, target: DeviceBook, occupied: [String]) async throws -> LocalArchiveLocatorResult {
        let notes = locatorNotes(entry)
        guard !notes.isEmpty else {
            return LocalArchiveLocatorResult(
                targetBookVersionId: target.id.uuidString,
                targetRevisionId: target.content.revisionID,
                chapters: 0,
                items: []
            )
        }
        let notesData = try JSONSerialization.data(withJSONObject: notes)
        let targetID = target.id
        let revisionID = target.content.revisionID
        let worker = Task.detached(priority: .userInitiated) {
            try computeReportOffMain(target: target, notesData: notesData, occupied: occupied)
        }
        let result = try await withTaskCancellationHandler {
            try await worker.value
        } onCancel: { worker.cancel() }
        try Task.checkCancellation()
        guard result.targetBookVersionId == targetID.uuidString else {
            throw LocalArchiveMountError.locatorUnavailable
        }
        guard let fresh = try? DeviceLibrary.book(targetID),
              fresh.deletedAt == nil, fresh.catalogRemoved != true,
              fresh.content.revisionID == revisionID else {
            throw LocalArchiveMountError.targetChanged
        }
        return result
    }

    nonisolated private static func computeReportOffMain(target: DeviceBook, notesData: Data, occupied: [String]) throws -> LocalArchiveLocatorResult {
        try Task.checkCancellation()
        let chapters = try LocalPublicationReader.chapters(for: target, includeMarkup: true)
        try Task.checkCancellation()
        let entries: [[String: Any]] = chapters.map { chapter in
            [
                "spineIndex": chapter.index,
                "href": chapter.href,
                "markup": chapter.markup ?? ""
            ]
        }
        let notes = (try JSONSerialization.jsonObject(with: notesData)) as? [[String: Any]] ?? []
        let input: [String: Any] = [
            "targetBookVersionId": target.id.uuidString,
            "targetRevisionId": target.content.revisionID,
            "entries": entries,
            "notes": notes,
            "occupied": occupied
        ]
        let data = try JSONSerialization.data(withJSONObject: input)
        let inputJSON = String(decoding: data, as: UTF8.self)
        return try runLocate(inputJSON: inputJSON)
    }

    private static func locatorNotes(_ entry: DeviceHistoryImport.Entry) -> [[String: Any]] {
        let marks = entry.marks
            .filter { $0.type == .highlight || $0.type == .note }
            .sorted { lhs, rhs in
                if let a = lhs.importChapterIndex, let b = rhs.importChapterIndex, a != b { return a < b }
                let aCreated = lhs.createdAt ?? 0
                let bCreated = rhs.createdAt ?? 0
                if aCreated != bCreated { return aCreated < bCreated }
                let order = lhs.id.localizedStandardCompare(rhs.id)
                if order != .orderedSame { return order == .orderedAscending }
                return lhs.id < rhs.id
            }
        return marks.map { mark in
            var item: [String: Any] = [
                "recordId": mark.id,
                "kind": mark.type == .note ? "idea" : "highlight",
                "text": mark.text,
                "color": mark.color,
                "style": mark.style
            ]
            if let chapter = mark.chapter {
                item["chapter"] = chapter
            } else {
                item["chapter"] = NSNull()
            }
            return item
        }
    }

    private static func occupiedRanges(_ records: ReaderDeviceRecords, excluding excludedIDs: Set<String>) -> Set<String> {
        var occupied = Set<String>()
        for mark in records.marks where !excludedIDs.contains(mark.id) {
            if let cfi = mark.cfiRange, !cfi.isEmpty { occupied.insert(cfi) }
        }
        for (_, deleted) in records.deletedMarks ?? [:] where !excludedIDs.contains(deleted.mark.id) {
            if let cfi = deleted.mark.cfiRange, !cfi.isEmpty { occupied.insert(cfi) }
        }
        return occupied
    }

    nonisolated private static func runLocate(inputJSON: String) throws -> LocalArchiveLocatorResult {
        guard let url = Bundle.main.url(forResource: "native-reading-import", withExtension: "js"),
              let script = try? String(contentsOf: url, encoding: .utf8),
              let context = JSContext() else {
            throw LocalArchiveMountError.locatorUnavailable
        }
        context.exception = nil
        context.evaluateScript(script)
        if context.exception != nil {
            context.exception = nil
            throw LocalArchiveMountError.locatorUnavailable
        }
        guard let module = context.objectForKeyedSubscript("BookDockReadingImport"), module.isObject else {
            throw LocalArchiveMountError.locatorUnavailable
        }
        let value = module.invokeMethod("locate", withArguments: [inputJSON])
        if context.exception != nil {
            context.exception = nil
            throw failedLocator("JavaScript exception")
        }
        guard let value, value.isString, let text = value.toString() else {
            throw failedLocator("invalid result type")
        }
        do {
            return try JSONDecoder().decode(LocalArchiveLocatorResult.self, from: Data(text.utf8))
        } catch {
            throw failedLocator("result decoding failed")
        }
    }

    nonisolated private static func failedLocator(_ reason: String) -> LocalArchiveMountError {
        BookDockLog.storage.error("LocalArchiveMount locator error: \(reason, privacy: .public)")
        return LocalArchiveMountError.locatorUnavailable
    }
}
