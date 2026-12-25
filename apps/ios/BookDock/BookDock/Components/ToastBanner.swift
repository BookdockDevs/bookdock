import SwiftUI

struct BookDockToastAction {
    let perform: (ToastMessage.Style, String) -> Void

    func callAsFunction(_ style: ToastMessage.Style, _ text: String) {
        perform(style, text)
    }

    func error(_ error: Error) {
        perform(.error, BookDockServer.userFacingMessage(for: error))
    }
}

private struct BookDockToastActionKey: EnvironmentKey {
    static let defaultValue = BookDockToastAction { _, _ in }
}

extension EnvironmentValues {
    var showBookDockToast: BookDockToastAction {
        get { self[BookDockToastActionKey.self] }
        set { self[BookDockToastActionKey.self] = newValue }
    }
}

struct ToastBanner: View {
    let message: ToastMessage

    private var iconName: String {
        switch message.style {
        case .success: return "checkmark.circle.fill"
        case .info: return "info.circle.fill"
        case .warning: return "exclamationmark.triangle.fill"
        case .error: return "xmark.circle.fill"
        }
    }

    private var tint: Color {
        switch message.style {
        case .success: return .green
        case .info: return .blue
        case .warning: return .orange
        case .error: return .red
        }
    }

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: iconName)
                .foregroundStyle(tint)
            Text(message.text)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .lineLimit(2)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(.ultraThinMaterial, in: Capsule())
        .overlay(Capsule().strokeBorder(.primary.opacity(0.08), lineWidth: 0.5))
        .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
        .padding(.horizontal, 16)
    }
}

#Preview("Toast 提示") {
    VStack(spacing: 16) {
        ToastBanner(message: ToastMessage(style: .success, text: "已下载《三体》供离线阅读"))
        ToastBanner(message: ToastMessage(style: .info, text: "服务器已有相同文件：长安的荔枝"))
        ToastBanner(message: ToastMessage(style: .warning, text: "网络不可用，已保留离线内容"))
        ToastBanner(message: ToastMessage(style: .error, text: "同步失败，请稍后重试"))
    }
    .padding()
}

#Preview("Toast 提示（暗色）") {
    VStack(spacing: 16) {
        ToastBanner(message: ToastMessage(style: .success, text: "已下载《三体》供离线阅读"))
        ToastBanner(message: ToastMessage(style: .warning, text: "网络不可用，已保留离线内容"))
        ToastBanner(message: ToastMessage(style: .error, text: "同步失败，请稍后重试"))
    }
    .padding()
    .preferredColorScheme(.dark)
}
