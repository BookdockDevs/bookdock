import SwiftUI

struct LibraryDiscoverySheet: View {
    @Bindable var model: AppModel
    var onEnterLibrary: (ServerLibrary) -> Void
    private let isPreview: Bool

    @Environment(\.dismiss) private var dismiss

    @State private var search = ""
    @State private var libraries: [ServerLibrary] = []
    @State private var loading = true
    @State private var loadError: String?
    @State private var loaded = false
    @State private var joiningID: String?
    @State private var passwordTarget: ServerLibrary?

    @State private var inviteInput = ""
    @State private var invitePreview: LibraryInvitePreview?
    @State private var previewedToken: String?
    @State private var previewingInvite = false
    @State private var joiningInvite = false
    @State private var inviteError: String?

    init(model: AppModel, previewLibraries: [ServerLibrary]? = nil, onEnterLibrary: @escaping (ServerLibrary) -> Void) {
        self.model = model
        self.onEnterLibrary = onEnterLibrary
        isPreview = previewLibraries != nil
        _libraries = State(initialValue: previewLibraries ?? [])
        _loading = State(initialValue: previewLibraries == nil)
    }

    private var discoverableLibraries: [ServerLibrary] {
        libraries.filter { $0.type == "shared" && $0.visibility != "private" }
    }

    private var filteredLibraries: [ServerLibrary] {
        let q = search.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return discoverableLibraries }
        return discoverableLibraries.filter { lib in
            lib.name.lowercased().contains(q)
                || (lib.description?.lowercased().contains(q) == true)
        }
    }

    private var parsedInviteToken: String? {
        Self.extractInviteToken(from: inviteInput, instance: model.server?.baseURL)
    }

    var body: some View {
        NavigationStack {
            List {
                inviteSection
                discoverSection
            }
            .listStyle(.insetGrouped)
            .searchable(text: $search, placement: .navigationBarDrawer(displayMode: .always), prompt: bookDockText("搜索共享书库"))
            .navigationTitle(bookDockText("探索共享书库"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("关闭")) { dismiss() }
                }
            }
            .refreshable {
                await loadLibraries(userInitiated: true)
            }
            .task(id: model.server?.account) {
                guard !isPreview else { return }
                libraries = []
                loaded = false
                inviteInput = ""
                invitePreview = nil
                previewedToken = nil
                await loadLibraries()
            }
            .sheet(item: $passwordTarget) { library in
                JoinLibraryPasswordSheet(
                    library: library,
                    model: model
                ) { joined, server, account in
                    await handleJoined(joined, server: server, account: account, enterImmediately: false)
                }
            }
        }
    }

    private var inviteSection: some View {
        Section {
            HStack(spacing: 10) {
                Image(systemName: "link")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                TextField(bookDockText("粘贴邀请链接或 16 位邀请码"), text: $inviteInput)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .submitLabel(.search)
                    .onChange(of: inviteInput) {
                        inviteError = nil
                        invitePreview = nil
                        previewedToken = nil
                    }
                    .onSubmit {
                        Task { await lookupInvite() }
                    }

                Button {
                    Task { await lookupInvite() }
                } label: {
                    if previewingInvite {
                        ProgressView()
                            .controlSize(.small)
                    } else {
                        Text(bookDockText("查找"))
                            .fontWeight(.medium)
                    }
                }
                .buttonStyle(.borderless)
                .tint(.blue)
                .disabled(previewingInvite || parsedInviteToken == nil)
            }

            if let inviteError {
                Text(inviteError)
                    .font(.footnote)
                    .foregroundStyle(.red)
            } else if inviteInput.contains("://"), parsedInviteToken == nil {
                Text(bookDockText("请使用当前实例的邀请链接或输入邀请码。"))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            if let preview = invitePreview {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(preview.name)
                            .font(.subheadline.weight(.semibold))
                        Spacer()
                        Text(bookDockText("\(preview.workCount) 本书 · \(preview.memberCount) 位成员"))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    if !preview.description.isEmpty {
                        Text(preview.description)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                    HStack {
                        Spacer()
                        if preview.isJoined {
                            Button(bookDockText("进入书库")) {
                                if let existing = libraries.first(where: { $0.id == preview.libraryId })
                                    ?? model.sharedLibraries.first(where: { $0.id == preview.libraryId }) {
                                    onEnterLibrary(existing)
                                } else {
                                    onEnterLibrary(invitedLibrary(preview, relation: preview.relation))
                                }
                                dismiss()
                            }
                            .buttonStyle(.bordered)
                        } else {
                            Button {
                                Task { await joinByInvite() }
                            } label: {
                                if joiningInvite {
                                    ProgressView()
                                        .controlSize(.small)
                                } else {
                                    Text(bookDockText("加入书库"))
                                }
                            }
                            .buttonStyle(.borderedProminent)
                            .disabled(joiningInvite)
                        }
                    }
                }
                .padding(.vertical, 4)
            }
        } header: {
            Text(bookDockText("通过邀请链接或邀请码加入"))
        }
    }

    @ViewBuilder
    private var discoverSection: some View {
        Section(bookDockText("公开书库")) {
            if loading {
                HStack {
                    Spacer()
                    ProgressView()
                    Spacer()
                }
                .padding(.vertical, 8)
            } else if let loadError {
                VStack(alignment: .leading, spacing: 8) {
                    Text(loadError)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button(bookDockText("重试")) {
                        Task { await loadLibraries() }
                    }
                }
            } else if filteredLibraries.isEmpty {
                Text(search.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                     ? bookDockText("暂无可探索的公开书库")
                     : bookDockText("未找到匹配的共享书库"))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            } else {
                ForEach(filteredLibraries) { library in
                    libraryRow(library)
                }
            }
        }
    }

    private func libraryRow(_ library: ServerLibrary) -> some View {
        let isPassword = library.visibility == "password"
        return HStack(alignment: .center, spacing: 12) {
            ZStack {
                Color(.tertiarySystemFill)
                Image(systemName: isPassword ? "lock.doc" : "books.vertical")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(.secondary)
            }
            .frame(width: 36, height: 36)
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

            VStack(alignment: .leading, spacing: 4) {
                Text(library.name)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if let desc = library.description?.trimmingCharacters(in: .whitespacesAndNewlines), !desc.isEmpty {
                    Text(desc)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }

                HStack(spacing: 6) {
                    HStack(spacing: 3) {
                        Image(systemName: isPassword ? "lock.fill" : "globe")
                            .font(.system(size: 9, weight: .semibold))
                        Text(bookDockText(isPassword ? "需密码" : "公开"))
                            .font(.caption2.weight(.medium))
                    }
                    .foregroundStyle(isPassword ? .orange : .green)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background((isPassword ? Color.orange : Color.green).opacity(0.12), in: Capsule())

                    let counts = [
                        library.workCount.map { bookDockText("\($0) 本书") },
                        library.memberCount.map { bookDockText("\($0) 位成员") },
                    ].compactMap { $0 }.joined(separator: " · ")
                    if !counts.isEmpty {
                        Text(counts)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Spacer(minLength: 8)

            if library.isJoined {
                Button(bookDockText("进入")) {
                    onEnterLibrary(library)
                    dismiss()
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
            } else {
                Button {
                    if isPassword {
                        passwordTarget = library
                    } else {
                        Task { await directJoin(library) }
                    }
                } label: {
                    if joiningID == library.id {
                        ProgressView()
                            .controlSize(.small)
                    } else {
                        Text(bookDockText("加入"))
                    }
                }
                .buttonStyle(.borderedProminent)
                .tint(.blue)
                .controlSize(.small)
                .disabled(joiningID != nil)
            }
        }
        .padding(.vertical, 2)
    }

    private func loadLibraries(userInitiated: Bool = false) async {
        guard !isPreview else { return }
        guard let server = model.server, let account = server.account else {
            loading = false
            loadError = bookDockText("未连接到服务器。")
            return
        }
        loading = !loaded
        loadError = nil
        defer { loading = false }
        do {
            let fetched = try await server.libraries()
            guard server === model.server, server.account == account, !Task.isCancelled else { return }
            libraries = fetched
            loaded = true
        } catch {
            guard !Task.isCancelled, !BookDockServer.isCancellation(error),
                  server === model.server, server.account == account else { return }
            if (error as? ServerError)?.deniesAccess == true {
                libraries = []
                loaded = false
            }
            if !loaded { loadError = BookDockServer.userFacingMessage(for: error) }
            else if userInitiated { model.showError(error) }
        }
    }

    private func directJoin(_ library: ServerLibrary) async {
        guard let server = model.server, let account = server.account, joiningID == nil else { return }
        joiningID = library.id
        defer { joiningID = nil }
        do {
            let receipt = try await server.joinLibrary(library.id)
            var joined = library
            joined.relation = receipt.relation
            await handleJoined(joined, server: server, account: account, enterImmediately: false)
        } catch {
            guard !BookDockServer.isCancellation(error) else { return }
            model.showError(error)
        }
    }

    private func lookupInvite() async {
        guard let server = model.server, let account = server.account, let token = parsedInviteToken,
              !previewingInvite, !joiningInvite else { return }
        previewingInvite = true
        inviteError = nil
        defer { previewingInvite = false }
        do {
            let preview = try await server.previewLibraryInvite(token: token)
            guard server === model.server, server.account == account, parsedInviteToken == token else { return }
            invitePreview = preview
            previewedToken = token
        } catch {
            guard !BookDockServer.isCancellation(error), server === model.server,
                  server.account == account, parsedInviteToken == token else { return }
            invitePreview = nil
            inviteError = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func joinByInvite() async {
        guard let server = model.server, let account = server.account,
              let token = parsedInviteToken, token == previewedToken,
              let preview = invitePreview, !joiningInvite else { return }
        joiningInvite = true
        inviteError = nil
        defer { joiningInvite = false }
        do {
            let receipt = try await server.joinLibraryByInvite(token: token)
            guard server === model.server, server.account == account else { return }
            guard receipt.libraryId == preview.libraryId else { throw ServerError.invalidResponse }
            inviteInput = ""
            invitePreview = nil
            let joined = invitedLibrary(preview, relation: receipt.relation)
            await handleJoined(joined, server: server, account: account, enterImmediately: true)
        } catch {
            guard !BookDockServer.isCancellation(error) else { return }
            inviteError = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func invitedLibrary(_ preview: LibraryInvitePreview, relation: String) -> ServerLibrary {
        ServerLibrary(id: preview.libraryId, name: preview.name, type: "shared",
                      description: preview.description, visibility: "private", workCount: preview.workCount,
                      memberCount: preview.memberCount, relation: relation)
    }

    private func handleJoined(
        _ joined: ServerLibrary, server: BookDockServer, account: ServerAccount, enterImmediately: Bool
    ) async {
        guard server === model.server, server.account == account else { return }
        model.showToast(.success, bookDockText("已加入共享书库"))
        model.updateSharedLibraries(allShared: nil, joinedFallback: joined)
        if let index = libraries.firstIndex(where: { $0.id == joined.id }) {
            libraries[index] = joined
        } else {
            libraries.append(joined)
        }
        let all = try? await server.libraries()
        guard server === model.server, server.account == account else { return }
        if let all {
            model.updateSharedLibraries(allShared: all, joinedFallback: joined)
            libraries = model.sharedLibraries
        }
        if enterImmediately {
            onEnterLibrary(libraries.first(where: { $0.id == joined.id }) ?? joined)
            dismiss()
        }
    }

    /// Extracts the 16-character Crockford base32 invite token from either a
    /// full `/library/+<token>` URL or a pasted `+<token>` / `<token>` string.
    static func extractInviteToken(from raw: String, instance: URL?) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if let url = URL(string: trimmed), url.scheme != nil {
            guard let instance, url.user == nil, url.password == nil,
                  url.scheme?.lowercased() == instance.scheme?.lowercased(),
                  url.host?.lowercased() == instance.host?.lowercased(),
                  effectivePort(url) == effectivePort(instance) else { return nil }
            let parts = url.pathComponents
            if parts.dropLast().last == "library", let last = parts.last, last.hasPrefix("+") {
                let candidate = String(last.dropFirst()).uppercased()
                if isValidToken(candidate) { return candidate }
            }
            return nil
        }
        let cleaned = trimmed.hasPrefix("+") ? String(trimmed.dropFirst()) : trimmed
        let upper = cleaned.uppercased()
        return isValidToken(upper) ? upper : nil
    }

    private static func effectivePort(_ url: URL) -> Int {
        url.port ?? (url.scheme?.lowercased() == "https" ? 443 : 80)
    }

    private static func isValidToken(_ token: String) -> Bool {
        token.count == 16 && token.range(of: #"^[0-9ABCDEFGHJKMNPQRSTVWXYZ]{16}$"#, options: .regularExpression) != nil
    }
}

#if DEBUG
#Preview("共享书库 · 公开与密码") {
    LibraryDiscoverySheet(model: .preview(empty: true), previewLibraries: [
        ServerLibrary(id: "public", name: "科幻共读", type: "shared", visibility: "public", workCount: 18, relation: "member"),
        ServerLibrary(id: "password", name: "城市史书库", type: "shared", visibility: "password", workCount: 9, relation: "non-member"),
    ]) { _ in }
}
#endif

private struct JoinLibraryPasswordSheet: View {
    let library: ServerLibrary
    let model: AppModel
    let onJoined: (ServerLibrary, BookDockServer, ServerAccount) async -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var password = ""
    @State private var error: String?
    @State private var joining = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField(bookDockText("输入书库访问密码"), text: $password)
                        .submitLabel(.join)
                        .onChange(of: password) { error = nil }
                        .onSubmit { Task { await submit() } }
                } header: {
                    Text(library.name)
                } footer: {
                    if let error {
                        Text(error)
                            .foregroundStyle(.red)
                    }
                }

                Section {
                    Button {
                        Task { await submit() }
                    } label: {
                        HStack {
                            Spacer()
                            if joining {
                                ProgressView()
                            } else {
                                Text(bookDockText("加入书库"))
                            }
                            Spacer()
                        }
                    }
                    .disabled(joining || password.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .navigationTitle(bookDockText("加入共享书库"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(joining)
                }
            }
        }
        .presentationDetents([.medium])
    }

    private func submit() async {
        let trimmed = password.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !joining, !trimmed.isEmpty, let server = model.server, let account = server.account else { return }
        joining = true
        error = nil
        defer { joining = false }
        do {
            let receipt = try await server.joinLibrary(library.id, accessPassword: trimmed)
            guard server === model.server, server.account == account else { return }
            var joined = library
            joined.relation = receipt.relation
            await onJoined(joined, server, account)
            dismiss()
        } catch {
            guard !BookDockServer.isCancellation(error) else { return }
            self.error = BookDockServer.userFacingMessage(for: error)
        }
    }
}
