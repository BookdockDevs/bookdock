import SwiftUI
import UIKit

struct BookDownloadSheet: View {
    let model: AppModel
    let books: [BookExportTarget]
    var onFinished: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss

    private let isBatch: Bool
    private let preferenceOwner: String
    private let isPreview: Bool

    @State private var choice: BookExportChoice
    @State private var rulesByID: [String: [ReaderReplacementRule]] = [:]
    @State private var ruleErrors: Set<String> = []
    @State private var loadingRules = true
    @State private var preparing = false
    @State private var activity: BookExportProgress?
    @State private var waitingSeconds = 0
    @State private var waitingTimerTask: Task<Void, Never>?
    @State private var errorMessage: String?
    @State private var completedCount = 0
    @State private var failedIDs: [String] = []
    @State private var preparedFiles: [String: CatalogFile] = [:]
    @State private var activeTask: Task<Void, Never>?
    @State private var shareFile: ExportedShareItem?
    @State private var accountAtStart: ServerAccount?

    private struct ExportedShareItem: Identifiable {
        let id = UUID()
        let file: CatalogFile
    }

    init(model: AppModel, books: [BookExportTarget], previewRuleFailure: Bool = false, onFinished: (() -> Void)? = nil) {
        self.model = model
        self.books = books
        self.onFinished = onFinished
        isPreview = previewRuleFailure
        let batch = books.count > 1
        self.isBatch = batch
        let allDevice = books.allSatisfy(\.isDevice)
        let account = model.server?.account
        let accountOwner = account.map { ReadingContent.hash([$0.instance.absoluteString, $0.id]) }
        let owner = allDevice ? "device" : (accountOwner ?? "guest")
        self.preferenceOwner = owner
        if previewRuleFailure {
            _choice = State(initialValue: BookExportChoice(format: .txt, edited: true))
            _ruleErrors = State(initialValue: Set(books.map(\.id)))
            _failedIDs = State(initialValue: books.map(\.id))
            _loadingRules = State(initialValue: false)
        } else {
            _choice = State(initialValue: BookExportChoice.load(owner: owner, batch: batch))
        }
        _accountAtStart = State(initialValue: account)
    }

    private var supportsEdited: Bool {
        books.contains { book in
            guard let rules = rulesByID[book.id], BookExportService.hasActiveRules(rules) else { return false }
            return book.sourceFormat == "txt" || book.effectiveFormat(for: choice.format) == "txt"
        }
    }

    private var effectiveEdited: Bool {
        choice.edited && supportsEdited
    }

    private var hasRelevantRuleError: Bool {
        books.contains { book in
            ruleErrors.contains(book.id) && (book.sourceFormat == "txt" || book.effectiveFormat(for: choice.format) == "txt")
        }
    }

    private var idsToPrepare: [String] {
        if !failedIDs.isEmpty { return failedIDs }
        return books.filter { preparedFiles[$0.id] == nil }.map(\.id)
    }

    private var formatOptions: [BookExportFormatChoice] {
        isBatch ? [.keep, .epub, .txt] : [.epub, .txt]
    }

    private var navigationTitleText: String {
        bookDockText("下载")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HStack(spacing: 10) {
                        Text(isBatch
                             ? bookDockText("已选 \(books.count) 本书")
                             : (books.first?.title ?? ""))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        if !isBatch, let first = books.first {
                            let badge = [first.versionLabel, first.sourceFormat.uppercased()]
                                .compactMap { $0 }
                                .filter { !$0.isEmpty }
                                .joined(separator: " · ")
                            if !badge.isEmpty {
                                Text(badge)
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(Color(.tertiarySystemFill), in: Capsule())
                            }
                        }
                    }
                }

                Section(bookDockText("文件格式")) {
                    Picker(bookDockText("文件格式"), selection: Binding(
                        get: { choice.format },
                        set: { next in
                            guard next != choice.format else { return }
                            choice.format = next
                            resetPreparedState()
                        }
                    )) {
                        ForEach(formatOptions) { option in
                            Text(option.label).tag(option)
                        }
                    }
                    .pickerStyle(.segmented)
                    .disabled(preparing)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
                }

                if supportsEdited || hasRelevantRuleError {
                    Section {
                        Toggle(bookDockText("应用文本替换规则"), isOn: Binding(
                            get: { choice.edited },
                            set: { next in
                                choice.edited = next
                                resetPreparedState()
                            }
                        ))
                        .tint(.green)
                        .disabled(preparing)
                    } footer: {
                        if hasRelevantRuleError {
                            Text(bookDockText("部分书籍的替换规则未能加载。可重试加载，或关闭替换后下载原文。"))
                        } else if effectiveEdited && !isBatch {
                            Text(bookDockText("应用你为本书启用的文本替换规则。"))
                        }
                    }
                }

                if preparing, let activity {
                    Section(bookDockText("下载进度")) {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                Text(activityLabel(activity))
                                    .font(.subheadline)
                                Spacer()
                                if let detail = activityDetail(activity) {
                                    Text(detail)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .monospacedDigit()
                                }
                            }
                            if let fraction = activityFraction(activity) {
                                ProgressView(value: fraction)
                            } else {
                                ProgressView()
                            }
                        }
                        .padding(.vertical, 2)
                    }
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(navigationTitleText)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        cancelAndClose()
                    }
                }
            }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 0) {
                    Divider()
                    VStack(spacing: 8) {
                        if !failedIDs.isEmpty && !preparedFiles.isEmpty {
                            Button {
                                startDeliverSuccessful()
                            } label: {
                                Text(bookDockText("下载成功的 \(preparedFiles.count) 本"))
                                    .font(.subheadline.weight(.medium))
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.regular)
                            .disabled(preparing)
                        }

                        Button {
                            if failedIDs.isEmpty && preparedFiles.count == books.count && !preparedFiles.isEmpty {
                                startDeliverSuccessful()
                            } else {
                                startPrepare(ids: idsToPrepare)
                            }
                        } label: {
                            Group {
                                if preparing {
                                    HStack(spacing: 8) {
                                        ProgressView()
                                            .tint(.white)
                                        Text(isBatch
                                             ? bookDockText("正在准备 \(completedCount)/\(books.count)…")
                                             : bookDockText("正在准备…"))
                                    }
                                } else if !failedIDs.isEmpty {
                                    Text(bookDockText("重试失败的 \(failedIDs.count) 本"))
                                } else {
                                    Text(bookDockText("下载"))
                                }
                            }
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(.blue)
                        .controlSize(.regular)
                        .disabled(isPreview || preparing || (choice.edited && loadingRules))
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
                .background(.bar)
            }
        }
        .presentationDetents([.medium, .large])
        .interactiveDismissDisabled(preparing)
        .task {
            if !isPreview { await loadRules(for: books) }
        }
        .onChange(of: model.server?.account) { _, account in
            if account != accountAtStart { cancelAndClose() }
        }
        .onChange(of: activity) { _, newValue in
            updateWaitingTimer(for: newValue)
        }
        .onDisappear {
            activeTask?.cancel()
            waitingTimerTask?.cancel()
            cleanupPreparedFiles()
        }
        .sheet(item: $shareFile) { item in
            BookExportActivitySheet(url: item.file.url) {
                BookExportService.cleanup(item.file)
                shareFile = nil
                onFinished?()
                dismiss()
            }
        }
    }

    private func isAccountStillValid() -> Bool {
        return model.server?.account == accountAtStart
    }

    private func loadRules(for targets: [BookExportTarget]) async {
        loadingRules = true
        defer { loadingRules = false }
        var loaded = rulesByID
        var errors = ruleErrors
        let server = model.server
        for book in targets {
            guard !Task.isCancelled, isAccountStillValid() else { return }
            do {
                loaded[book.id] = try await BookExportService.loadRules(for: book, server: server)
                errors.remove(book.id)
            } catch {
                loaded.removeValue(forKey: book.id)
                errors.insert(book.id)
            }
        }
        guard !Task.isCancelled, isAccountStillValid() else { return }
        rulesByID = loaded
        ruleErrors = errors
    }

    private func resetPreparedState() {
        errorMessage = nil
        failedIDs = []
        cleanupPreparedFiles()
    }

    private func cleanupPreparedFiles() {
        for file in preparedFiles.values {
            BookExportService.cleanup(file)
        }
        preparedFiles = [:]
    }

    private func cancelAndClose() {
        activeTask?.cancel()
        activeTask = nil
        waitingTimerTask?.cancel()
        cleanupPreparedFiles()
        dismiss()
    }

    private func updateWaitingTimer(for current: BookExportProgress?) {
        waitingTimerTask?.cancel()
        waitingTimerTask = nil
        waitingSeconds = 0
        guard preparing, case .waiting = current else { return }
        waitingTimerTask = Task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
                guard !Task.isCancelled else { break }
                waitingSeconds += 1
            }
        }
    }

    private func startPrepare(ids: [String]) {
        guard !preparing, !ids.isEmpty, isAccountStillValid() else { return }
        preparing = true
        errorMessage = nil
        completedCount = 0
        let currentChoice = choice

        activeTask = Task {
            defer {
                preparing = false
                activity = nil
                activeTask = nil
            }
            if currentChoice.edited {
                let retryRules = books.filter { book in
                    ids.contains(book.id) && ruleErrors.contains(book.id)
                        && (book.sourceFormat == "txt" || book.effectiveFormat(for: currentChoice.format) == "txt")
                }
                if !retryRules.isEmpty { await loadRules(for: retryRules) }
            }
            let useEdited = currentChoice.edited && supportsEdited
            var failed: [String] = []
            var done = 0
            for id in ids {
                guard !Task.isCancelled, isAccountStillValid() else { return }
                guard let book = books.first(where: { $0.id == id }) else { continue }
                let targetFormat = book.effectiveFormat(for: currentChoice.format)
                let needsRule = book.sourceFormat == "txt" || targetFormat == "txt"
                if currentChoice.edited && needsRule && ruleErrors.contains(id) {
                    failed.append(id)
                    errorMessage = BookExportError.rulesUnavailable.localizedDescription
                    done += 1
                    completedCount = done
                    continue
                }
                let bookRules = rulesByID[id] ?? []
                let applyEdited = useEdited && needsRule && BookExportService.hasActiveRules(bookRules)
                do {
                    let prepared = try await BookExportService.prepareBookFile(
                        target: book,
                        targetFormat: targetFormat,
                        edited: applyEdited,
                        rules: bookRules,
                        server: model.server
                    ) { progress in
                        Task { @MainActor in
                            self.activity = progress
                        }
                    }
                    guard !Task.isCancelled, isAccountStillValid() else {
                        BookExportService.cleanup(prepared)
                        return
                    }
                    if let previous = preparedFiles[id] {
                        BookExportService.cleanup(previous)
                    }
                    preparedFiles[id] = prepared
                } catch {
                    guard !Task.isCancelled, !BookDockServer.isCancellation(error) else { return }
                    failed.append(id)
                    errorMessage = BookDockServer.userFacingMessage(for: error)
                }
                done += 1
                completedCount = done
            }
            guard !Task.isCancelled, isAccountStillValid() else { return }
            failedIDs = failed
            if failed.isEmpty {
                await deliver(files: preparedFiles, choiceToSave: BookExportChoice(format: currentChoice.format, edited: useEdited))
            }
        }
    }

    private func startDeliverSuccessful() {
        guard !preparing, !preparedFiles.isEmpty, isAccountStillValid() else { return }
        preparing = true
        errorMessage = nil
        let snapshot = preparedFiles
        let choiceToSave = BookExportChoice(format: choice.format, edited: effectiveEdited)
        activeTask = Task {
            defer {
                preparing = false
                activity = nil
                activeTask = nil
            }
            await deliver(files: snapshot, choiceToSave: choiceToSave)
        }
    }

    private func deliver(files: [String: CatalogFile], choiceToSave: BookExportChoice) async {
        guard isAccountStillValid() else { return }
        let ordered = books.compactMap { files[$0.id] }
        guard !ordered.isEmpty else { return }
        do {
            let output: CatalogFile
            if isBatch {
                activity = .archiving(completed: 0, total: ordered.count)
                output = try await BookExportService.createBooksArchive(files: ordered) { completed, total in
                    Task { @MainActor in
                        self.activity = .archiving(completed: completed, total: total)
                    }
                }
                cleanupPreparedFiles()
            } else {
                output = ordered[0]
                preparedFiles = [:]
            }
            guard !Task.isCancelled, isAccountStillValid() else {
                BookExportService.cleanup(output)
                return
            }
            choiceToSave.save(owner: preferenceOwner, batch: isBatch)
            shareFile = ExportedShareItem(file: output)
        } catch {
            guard !Task.isCancelled else { return }
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func activityLabel(_ progress: BookExportProgress) -> String {
        switch progress {
        case .waiting:
            if waitingSeconds >= 2 {
                return bookDockText("正在生成（\(waitingSeconds) 秒）…")
            }
            return bookDockText("正在生成…")
        case .downloading:
            if isBatch {
                return bookDockText("正在下载 \(min(completedCount + 1, books.count))/\(books.count)…")
            }
            return bookDockText("正在下载…")
        case .archiving:
            return bookDockText("正在打包 ZIP…")
        }
    }

    private func activityDetail(_ progress: BookExportProgress) -> String? {
        switch progress {
        case .waiting:
            return nil
        case .downloading(let loaded, let total):
            let formatter = ByteCountFormatter()
            formatter.countStyle = .file
            if let total, total > 0 {
                let percent = min(100, Int((Double(loaded) / Double(total) * 100).rounded()))
                return "\(formatter.string(fromByteCount: loaded)) / \(formatter.string(fromByteCount: total)) · \(percent)%"
            }
            return loaded > 0 ? formatter.string(fromByteCount: loaded) : nil
        case .archiving(let completed, let total):
            return "\(completed)/\(total)"
        }
    }

    private func activityFraction(_ progress: BookExportProgress) -> Double? {
        switch progress {
        case .waiting:
            return nil
        case .downloading(let loaded, let total):
            guard let total, total > 0 else { return nil }
            return min(1, max(0, Double(loaded) / Double(total)))
        case .archiving(let completed, let total):
            guard total > 0 else { return nil }
            return min(1, max(0, Double(completed) / Double(total)))
        }
    }
}

private struct BookExportActivitySheet: UIViewControllerRepresentable {
    let url: URL
    let onDismiss: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onDismiss()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

#if DEBUG
#Preview("下载 · 替换规则加载失败") {
    let book = DeviceBook(id: UUID(), title: "示例书籍", fileName: "sample.txt", format: "txt")
    let target = BookExportTarget(item: .device(book, readStatus: .idle))
    BookDownloadSheet(model: .preview(empty: true), books: [target], previewRuleFailure: true)
}
#endif
