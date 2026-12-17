import SwiftUI

struct ServerConnectSheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var address = ""
    @State private var username = ""
    @State private var password = ""
    @State private var submitting = false
    @State private var errorMessage: String?

    private var canSubmit: Bool {
        !submitting
            && !address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !password.isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(bookDockText("服务器地址")) {
                    TextField(bookDockText("服务器地址"), text: $address, prompt: Text(verbatim: "https://bookdock.example.com"))
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }

                Section(bookDockText("账号")) {
                    TextField(bookDockText("用户名"), text: $username)
                        .textContentType(.username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField(bookDockText("密码"), text: $password)
                        .textContentType(.password)
                }

                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }

                Section {
                    Button {
                        submitLogin()
                    } label: {
                        HStack(spacing: 8) {
                            Spacer()
                            if submitting {
                                ProgressView()
                                    .controlSize(.small)
                            }
                            Text(submitting ? bookDockText("正在登录…") : bookDockText("登录"))
                                .fontWeight(.semibold)
                            Spacer()
                        }
                    }
                    .tint(.blue)
                    .disabled(!canSubmit)
                }
            }
            .disabled(submitting)
            .navigationTitle(bookDockText("登录服务器"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        password = ""
                        dismiss()
                    }
                    .disabled(submitting)
                }
            }
        }
        .tint(.primary)
    }

    private func submitLogin() {
        errorMessage = nil
        submitting = true
        let addr = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let user = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let pass = password
        Task {
            await model.login(address: addr, username: user, password: pass)
            submitting = false
            if model.isConnected {
                password = ""
                dismiss()
            } else if let alert = model.alertMessage {
                errorMessage = alert
                model.alertMessage = nil
            } else {
                errorMessage = bookDockText("登录失败，请检查服务器地址和账号密码")
            }
        }
    }
}

#if DEBUG
#Preview("连接实例") {
    ServerConnectSheet(model: .preview())
}
#endif
