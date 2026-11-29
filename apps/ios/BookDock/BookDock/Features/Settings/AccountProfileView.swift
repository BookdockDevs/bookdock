import ImageIO
import PhotosUI
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct AccountProfileView: View {
    @Bindable var model: AppModel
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
    @State private var showChangePassword = false
    @State private var errorMessage: String?

    init(model: AppModel, previewProfile: AccountProfile.Author? = nil) {
        self.model = model
        self.previewProfile = previewProfile
        let initialName = previewProfile?.name ?? model.activeAccount?.username ?? ""
        let initialBio = previewProfile?.bio ?? model.activeAccount?.bio ?? ""
        _username = State(initialValue: initialName)
        _bio = State(initialValue: initialBio)
        _savedUsername = State(initialValue: initialName)
        _savedBio = State(initialValue: initialBio)
        _avatarKey = State(initialValue: previewProfile?.avatarKey ?? model.activeAccount?.avatarKey)
    }

    private var hasProfileChanges: Bool {
        username.trimmingCharacters(in: .whitespacesAndNewlines) != savedUsername.trimmingCharacters(in: .whitespacesAndNewlines)
            || bio.trimmingCharacters(in: .whitespacesAndNewlines) != savedBio.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var canSaveProfile: Bool {
        hasProfileChanges
            && !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !savingProfile
    }

    var body: some View {
        Form {
            avatarSection
            profileSection
            bioSection
            securitySection

            if let errorMessage {
                Section {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            }
        }
        .navigationTitle(bookDockText("账号资料"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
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
        .photosPicker(isPresented: $showingPhotoPicker, selection: $selectedPhoto, matching: .images)
        .onChange(of: selectedPhoto) { _, item in
            guard let item else { return }
            selectedPhoto = nil
            Task { await uploadPickedAvatar(item) }
        }
        .sheet(isPresented: $showChangePassword) {
            ChangePasswordSheet(model: model)
        }
        .task {
            guard previewProfile == nil else { return }
            await loadProfile()
        }
    }

    private var avatarSection: some View {
        Section {
            VStack(spacing: 12) {
                ZStack {
                    Group {
                        if let avatarImage {
                            Image(uiImage: avatarImage)
                                .resizable()
                                .scaledToFill()
                        } else {
                            Image(systemName: "person.crop.circle.fill")
                                .resizable()
                                .scaledToFit()
                                .foregroundStyle(.secondary.opacity(0.6))
                        }
                    }
                    .frame(width: 88, height: 88)
                    .clipShape(Circle())

                    if updatingAvatar {
                        Circle()
                            .fill(.ultraThinMaterial)
                            .frame(width: 88, height: 88)
                        ProgressView()
                    }
                }

                if avatarKey != nil {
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
            LabeledContent(bookDockText("用户名")) {
                TextField(bookDockText("用户名"), text: $username)
                    .multilineTextAlignment(.trailing)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
            }
        }
    }

    private var bioSection: some View {
        Section(bookDockText("个人简介")) {
            TextField(bookDockText("介绍一下自己"), text: $bio, axis: .vertical)
                .lineLimit(3...5)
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
        guard let server = model.server else { return }
        if let profile = try? await server.accountProfile() {
            username = profile.name
            bio = profile.bio ?? ""
            savedUsername = profile.name
            savedBio = profile.bio ?? ""
            avatarKey = profile.avatarKey
        }
        if let avatarKey, let data = try? await server.avatarData(key: avatarKey), let image = UIImage(data: data) {
            avatarImage = image
        }
    }

    private func saveProfile() {
        let trimmedName = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedBio = bio.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty, !savingProfile else { return }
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
                model.showToast(.success, bookDockText("个人资料已更新"))
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func uploadPickedAvatar(_ item: PhotosPickerItem) async {
        updatingAvatar = true
        defer { updatingAvatar = false }
        errorMessage = nil

        do {
            guard let rawData = try await item.loadTransferable(type: Data.self) else { return }
            let ext = Self.imageExtension(for: rawData)
            let outputData: Data
            let outputExt: String
            if let ext {
                outputData = rawData
                outputExt = ext
            } else if let uiImage = UIImage(data: rawData), let jpeg = uiImage.jpegData(compressionQuality: 0.88) {
                outputData = jpeg
                outputExt = "jpg"
            } else {
                throw ReaderServiceError.invalidInput
            }

            let tempURL = FileManager.default.temporaryDirectory.appending(component: "\(UUID().uuidString).\(outputExt)")
            try outputData.write(to: tempURL, options: .atomic)
            defer { try? FileManager.default.removeItem(at: tempURL) }

            let updated = try await model.uploadAccountAvatar(tempURL)
            avatarKey = updated.avatarKey
            avatarImage = UIImage(data: outputData)
            model.showToast(.success, bookDockText("头像已更新"))
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func removeAvatar() {
        updatingAvatar = true
        errorMessage = nil
        Task { @MainActor in
            defer { updatingAvatar = false }
            do {
                let updated = try await model.deleteAccountAvatar()
                avatarKey = updated.avatarKey
                avatarImage = nil
                model.showToast(.info, bookDockText("已移除头像"))
            } catch {
                errorMessage = error.localizedDescription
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
                        .disabled(!canSubmit)
                }
            }
        }
        .tint(.primary)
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
                errorMessage = error.localizedDescription
            }
        }
    }
}

#Preview("Account Profile") {
    NavigationStack {
        AccountProfileView(
            model: .preview(),
            previewProfile: AccountProfile.Author(
                id: "u1",
                name: "bookdock_reader",
                avatarKey: nil,
                bio: "夜读三体，昼写代码。"
            )
        )
    }
}
