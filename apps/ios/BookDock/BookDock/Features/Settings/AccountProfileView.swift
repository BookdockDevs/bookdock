import ImageIO
import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct AccountProfileView: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss
    private let previewProfile: AccountProfile.Author?

    @State private var username: String
    @State private var bio: String
    @State private var savedUsername: String
    @State private var savedBio: String
    @State private var avatarKey: String?
    @State private var avatarImage: UIImage?
    @State private var selectedPhoto: PhotosPickerItem?
    @State private var showingPhotoPicker = false
    @State private var savingProfile = false
    @State private var updatingAvatar = false
    @State private var updatingPrivacy = false
    @State private var showChangePassword = false
    @State private var confirmingDiscard = false
    @State private var errorMessage: String?

    private var isSignedIn: Bool {
        previewProfile != nil || model.server != nil
    }

    init(model: AppModel, previewProfile: AccountProfile.Author? = nil) {
        self.model = model
        self.previewProfile = previewProfile
        if let previewProfile {
            _username = State(initialValue: previewProfile.name)
            _bio = State(initialValue: previewProfile.bio ?? "")
            _savedUsername = State(initialValue: previewProfile.name)
            _savedBio = State(initialValue: previewProfile.bio ?? "")
            _avatarKey = State(initialValue: previewProfile.avatarKey)
            _avatarImage = State(initialValue: nil)
        } else if model.server != nil {
            let initialName = model.activeAccount?.username ?? ""
            let initialBio = model.activeAccount?.bio ?? ""
            _username = State(initialValue: initialName)
            _bio = State(initialValue: initialBio)
            _savedUsername = State(initialValue: initialName)
            _savedBio = State(initialValue: initialBio)
            _avatarKey = State(initialValue: model.activeAccount?.avatarKey)
            _avatarImage = State(initialValue: nil)
        } else {
            let initialName = model.localProfile.displayName
            let initialBio = model.localProfile.bio
            _username = State(initialValue: initialName)
            _bio = State(initialValue: initialBio)
            _savedUsername = State(initialValue: initialName)
            _savedBio = State(initialValue: initialBio)
            _avatarKey = State(initialValue: nil)
            _avatarImage = State(initialValue: model.localAvatarImage)
        }
    }

    private var hasProfileChanges: Bool {
        username.trimmingCharacters(in: .whitespacesAndNewlines) != savedUsername.trimmingCharacters(in: .whitespacesAndNewlines)
            || bio.trimmingCharacters(in: .whitespacesAndNewlines) != savedBio.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var canSaveProfile: Bool {
        guard hasProfileChanges, !savingProfile else { return false }
        let trimmedBio = bio.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmedBio.count <= 500 else { return false }
        if isSignedIn {
            return !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
        return true
    }

    private var hasCustomAvatar: Bool {
        isSignedIn ? (avatarKey != nil) : (avatarImage != nil)
    }

    private var isPublicProfile: Bool {
        model.profilePreferences.isPublic != false
    }

    private var showPublicStats: Bool {
        model.profilePreferences.showPublicStats ?? (model.profilePreferences.showStats != false)
    }

    private var showPublicShowcase: Bool {
        model.profilePreferences.showPublicShowcase ?? (model.profilePreferences.showShowcase != false)
    }

    private var showPublicActivity: Bool {
        model.profilePreferences.showPublicActivity == true
    }

    var body: some View {
        Form {
            avatarSection
            profileSection
            bioSection
            if isSignedIn {
                privacySection
                securitySection
            }

            if let errorMessage {
                Section {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            }
        }
        .navigationTitle(bookDockText("个人资料"))
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(hasProfileChanges)
        .toolbar {
            if hasProfileChanges {
                ToolbarItem(placement: .topBarLeading) {
                    Button(bookDockText("取消")) {
                        confirmingDiscard = true
                    }
                    .disabled(savingProfile)
                }
            }
            ToolbarItem(placement: .confirmationAction) {
                if savingProfile {
                    ProgressView()
                } else {
                    Button(bookDockText("保存")) {
                        saveProfile()
                    }
                    .fontWeight(.semibold)
                    .disabled(!canSaveProfile)
                }
            }
        }
        .confirmationDialog(
            bookDockText("放弃未保存的修改？"),
            isPresented: $confirmingDiscard,
            titleVisibility: .visible
        ) {
            Button(bookDockText("放弃修改"), role: .destructive) {
                dismiss()
            }
            Button(bookDockText("继续编辑"), role: .cancel) {}
        }
        .photosPicker(isPresented: $showingPhotoPicker, selection: $selectedPhoto, matching: .images)
        .onChange(of: selectedPhoto) { _, item in
            guard let item else { return }
            selectedPhoto = nil
            Task { await handlePickedAvatar(item) }
        }
        .sheet(isPresented: $showChangePassword) {
            ChangePasswordSheet(model: model)
        }
        .task {
            guard previewProfile == nil, isSignedIn else { return }
            await loadProfile()
        }
    }

    private var avatarSection: some View {
        Section {
            VStack(spacing: 12) {
                ZStack {
                    UserAvatarView(
                        avatarKey: isSignedIn ? avatarKey : nil,
                        name: username.isEmpty ? model.effectiveDisplayName : username,
                        server: model.server,
                        size: 88,
                        overrideImage: avatarImage
                    )

                    if updatingAvatar {
                        Circle()
                            .fill(.ultraThinMaterial)
                            .frame(width: 88, height: 88)
                        ProgressView()
                    }
                }

                if hasCustomAvatar {
                    Menu {
                        Button {
                            showingPhotoPicker = true
                        } label: {
                            Label(bookDockText("从相册选择"), systemImage: "photo")
                        }

                        Button(role: .destructive) {
                            removeAvatar()
                        } label: {
                            Label(bookDockText("移除头像"), systemImage: "trash")
                        }
                    } label: {
                        Text(bookDockText("更换头像"))
                            .font(.subheadline.weight(.medium))
                    }
                    .disabled(updatingAvatar)
                } else {
                    PhotosPicker(selection: $selectedPhoto, matching: .images) {
                        Text(bookDockText("更换头像"))
                            .font(.subheadline.weight(.medium))
                    }
                    .disabled(updatingAvatar)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 8)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
        }
    }

    private var profileSection: some View {
        Section {
            LabeledContent(isSignedIn ? bookDockText("用户名") : bookDockText("昵称")) {
                TextField(
                    isSignedIn ? bookDockText("用户名") : bookDockText("读者"),
                    text: $username
                )
                .multilineTextAlignment(.trailing)
                .textInputAutocapitalization(isSignedIn ? .never : .sentences)
                .autocorrectionDisabled(isSignedIn)
            }
        }
    }

    private var bioSection: some View {
        Section {
            TextField(bookDockText("介绍一下自己"), text: $bio, axis: .vertical)
                .lineLimit(3...5)
        } header: {
            Text(bookDockText("个人简介"))
        } footer: {
            HStack {
                Spacer()
                Text("\(bio.count) / 500")
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(bio.count > 500 ? .red : .secondary)
            }
        }
    }

    private var privacySection: some View {
        Section {
            Toggle(
                bookDockText("公开个人主页"),
                isOn: Binding(
                    get: { isPublicProfile },
                    set: { value in updatePrivacy(isPublic: value) }
                )
            )
            .disabled(updatingPrivacy)

            Toggle(
                bookDockText("展示阅读概览"),
                isOn: Binding(
                    get: { showPublicStats },
                    set: { value in updatePrivacy(showPublicStats: value) }
                )
            )
            .disabled(!isPublicProfile || updatingPrivacy)

            Toggle(
                bookDockText("展示正在读"),
                isOn: Binding(
                    get: { showPublicShowcase },
                    set: { value in updatePrivacy(showPublicShowcase: value) }
                )
            )
            .disabled(!isPublicProfile || updatingPrivacy)

            Toggle(
                bookDockText("展示公开动态"),
                isOn: Binding(
                    get: { showPublicActivity },
                    set: { value in updatePrivacy(showPublicActivity: value) }
                )
            )
            .disabled(!isPublicProfile || updatingPrivacy)
        } header: {
            Text(bookDockText("主页隐私"))
        } footer: {
            Text(bookDockText("关闭公开主页后，其他读者将无法查看你的统计、正在读和动态。"))
        }
    }

    private var securitySection: some View {
        Section(bookDockText("安全")) {
            Button(bookDockText("修改密码")) {
                showChangePassword = true
            }
        }
    }

    private func loadProfile() async {
        guard let server = model.server, let account = server.account else { return }
        if let profile = try? await server.accountProfile() {
            guard !Task.isCancelled, model.server === server, server.account == account else { return }
            username = profile.name
            bio = profile.bio ?? ""
            savedUsername = profile.name
            savedBio = profile.bio ?? ""
            avatarKey = profile.avatarKey
        }
    }

    private func saveProfile() {
        let trimmedName = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedBio = bio.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !savingProfile else { return }

        if !isSignedIn {
            model.updateLocalProfile(displayName: trimmedName, bio: trimmedBio)
            username = trimmedName
            bio = trimmedBio
            savedUsername = trimmedName
            savedBio = trimmedBio
            model.showToast(.success, bookDockText("已保存个人资料"))
            return
        }

        guard !trimmedName.isEmpty else { return }
        savingProfile = true
        errorMessage = nil

        Task { @MainActor in
            defer { savingProfile = false }
            do {
                let updated = try await model.updateAccountProfile(
                    username: trimmedName,
                    bio: trimmedBio.isEmpty ? "" : trimmedBio
                )
                let finalName = updated.username ?? trimmedName
                let finalBio = updated.bio ?? trimmedBio
                username = finalName
                bio = finalBio
                savedUsername = finalName
                savedBio = finalBio
                model.showToast(.success, bookDockText("已更新账号资料"))
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func updatePrivacy(
        isPublic: Bool? = nil,
        showPublicStats: Bool? = nil,
        showPublicShowcase: Bool? = nil,
        showPublicActivity: Bool? = nil
    ) {
        guard !updatingPrivacy else { return }
        updatingPrivacy = true
        errorMessage = nil
        Task { @MainActor in
            defer { updatingPrivacy = false }
            do {
                try await model.updateProfilePreferences(
                    isPublic: isPublic,
                    showPublicStats: showPublicStats,
                    showPublicShowcase: showPublicShowcase,
                    showPublicActivity: showPublicActivity
                )
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private func handlePickedAvatar(_ item: PhotosPickerItem) async {
        updatingAvatar = true
        defer { updatingAvatar = false }
        errorMessage = nil

        do {
            guard let rawData = try await item.loadTransferable(type: Data.self) else { return }
            if !isSignedIn {
                try model.saveLocalAvatar(rawData)
                avatarImage = model.localAvatarImage
                model.showToast(.success, bookDockText("已更新头像"))
                return
            }

            let ext = Self.imageExtension(for: rawData)
            let outputData: Data
            let outputExt: String
            if let ext {
                outputData = LocalProfile.compressToMaxSide(rawData, maxSide: 512)
                outputExt = ext == "png" || ext == "webp" ? "jpg" : ext
            } else if let uiImage = UIImage(data: rawData), let jpeg = uiImage.jpegData(compressionQuality: 0.88) {
                outputData = LocalProfile.compressToMaxSide(jpeg, maxSide: 512)
                outputExt = "jpg"
            } else {
                throw ReaderServiceError.invalidInput
            }

            let tempURL = FileManager.default.temporaryDirectory.appending(component: "\(UUID().uuidString).\(outputExt)")
            try outputData.write(to: tempURL, options: .atomic)
            defer { try? FileManager.default.removeItem(at: tempURL) }

            let updated = try await model.uploadAccountAvatar(tempURL)
            avatarKey = updated.avatarKey
            let decoded = UIImage(data: outputData)
            avatarImage = decoded
            if let key = updated.avatarKey, let decoded, let account = model.server?.account {
                let cacheKey = AccountAvatarCache.shared.cacheKey(for: key, account: account)
                AccountAvatarCache.shared.store(decoded, for: cacheKey)
            }
            model.showToast(.success, bookDockText("已更新头像"))
        } catch {
            errorMessage = BookDockServer.userFacingMessage(for: error)
        }
    }

    private func removeAvatar() {
        if !isSignedIn {
            model.removeLocalAvatar()
            avatarImage = nil
            model.showToast(.success, bookDockText("已移除头像"))
            return
        }

        updatingAvatar = true
        errorMessage = nil
        Task { @MainActor in
            defer { updatingAvatar = false }
            do {
                let previousKey = avatarKey
                let updated = try await model.deleteAccountAvatar()
                if let previousKey, let account = model.server?.account {
                    let cacheKey = AccountAvatarCache.shared.cacheKey(for: previousKey, account: account)
                    AccountAvatarCache.shared.remove(for: cacheKey)
                }
                avatarKey = updated.avatarKey
                avatarImage = nil
                model.showToast(.success, bookDockText("已移除头像"))
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }

    private static func imageExtension(for data: Data) -> String? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let typeID = CGImageSourceGetType(source),
              let type = UTType(typeID as String) else {
            return nil
        }
        if type == .jpeg { return "jpg" }
        if type == .png { return "png" }
        if type == .webP { return "webp" }
        return nil
    }
}

private struct ChangePasswordSheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var oldPassword = ""
    @State private var newPassword = ""
    @State private var confirmPassword = ""
    @State private var saving = false
    @State private var errorMessage: String?

    private var canSubmit: Bool {
        !oldPassword.isEmpty && !newPassword.isEmpty && newPassword == confirmPassword && !saving
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField(bookDockText("当前密码"), text: $oldPassword)
                    SecureField(bookDockText("新密码"), text: $newPassword)
                    SecureField(bookDockText("确认新密码"), text: $confirmPassword)
                }

                if !confirmPassword.isEmpty && newPassword != confirmPassword {
                    Section {
                        Text(bookDockText("两次输入的新密码不一致"))
                            .font(.footnote)
                            .foregroundStyle(.red)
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
            .navigationTitle(bookDockText("修改密码"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) { dismiss() }
                        .disabled(saving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("保存")) { submit() }
                        .fontWeight(.semibold)
                        .disabled(!canSubmit)
                }
            }
        }
    }

    private func submit() {
        saving = true
        errorMessage = nil
        Task { @MainActor in
            defer { saving = false }
            do {
                try await model.changeAccountPassword(old: oldPassword, new: newPassword)
                model.showToast(.success, bookDockText("密码已修改，请重新登录"))
                dismiss()
            } catch {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
    }
}

#if DEBUG
#Preview("Account Profile") {
    NavigationStack {
        AccountProfileView(
            model: .preview(),
            previewProfile: AccountProfile.Author(
                id: "u1",
                name: "bookdock_reader",
                avatarKey: nil,
                bio: "夜读三体，昼写代码。",
                createdAt: 1_700_000_000_000
            )
        )
    }
}

#Preview("Local Profile") {
    NavigationStack {
        AccountProfileView(model: .preview())
    }
}
#endif
