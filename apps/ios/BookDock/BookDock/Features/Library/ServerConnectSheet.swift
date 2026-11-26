import SwiftUI

struct ServerConnectSheet: View {
    @Bindable var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var address = ""
    @State private var username = ""
    @State private var password = ""

    var body: some View {
        NavigationStack {
            Form {
                Section(bookDockText("服务器")) {
                    TextField(bookDockText("实例地址"), text: $address)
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

                Section {
                    Button {
                        let creds = (address, username, password)
                        password = ""
                        dismiss()
                        Task {
                            await model.login(address: creds.0, username: creds.1, password: creds.2)
                        }
                    } label: {
                        Text(bookDockText("登录"))
                            .frame(maxWidth: .infinity)
                            .fontWeight(.semibold)
                    }
                    .disabled(address.trimmingCharacters(in: .whitespaces).isEmpty
                              || username.trimmingCharacters(in: .whitespaces).isEmpty
                              || password.isEmpty)
                }
            }
            .navigationTitle(bookDockText("连接实例"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(bookDockText("取消")) {
                        password = ""
                        dismiss()
                    }
                }
            }
        }
    }
}

#if DEBUG
#Preview("连接实例") {
    ServerConnectSheet(model: .preview())
}
#endif
