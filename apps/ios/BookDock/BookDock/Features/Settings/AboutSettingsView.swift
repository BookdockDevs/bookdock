import OSLog
import SwiftUI
import UIKit

struct AboutSettingsView: View {
    @Bindable var model: AppModel
    private let previewInfo: AppBuildInformation?

    @State private var copiedVersion = false
    @State private var copiedDiagnostics = false
    @State private var exportingLogs = false
    @State private var exportedLogFile: DiagnosticLogFile?
    @State private var pendingCleanupLogURL: URL?

    init(model: AppModel, previewInfo: AppBuildInformation? = nil) {
        self.model = model
        self.previewInfo = previewInfo
    }

    private var info: AppBuildInformation {
        previewInfo ?? model.buildInformation
    }

    private var versionDisplay: String {
        let trimmed = info.version.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        let base = trimmed.hasPrefix("v") ? trimmed : "v\(trimmed)"
        return info.build.isEmpty ? base : "\(base) (\(info.build))"
    }

    var body: some View {
        List {
            heroSection

            if let instanceVersion = info.instanceVersion, !instanceVersion.isEmpty {
                Section {
                    LabeledContent(bookDockText("服务器版本")) {
                        let normalized = instanceVersion.hasPrefix("v") ? instanceVersion : "v\(instanceVersion)"
                        Text(normalized)
                            .font(.subheadline.monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                }
            }

            Section {
                if let repositoryURL = info.repositoryURL {
                    Link(destination: repositoryURL) {
                        HStack {
                            Text(bookDockText("GitHub 仓库"))
                                .foregroundStyle(.primary)
                            Spacer()
                            Image(systemName: "arrow.up.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                    }
                }

                if let feedbackURL = info.feedbackURL {
                    Link(destination: feedbackURL) {
                        HStack {
                            Text(bookDockText("问题反馈"))
                                .foregroundStyle(.primary)
                            Spacer()
                            Image(systemName: "arrow.up.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                    }
                }

                if !info.licenses.isEmpty {
                    NavigationLink {
                        LicensesView(licenses: info.licenses)
                    } label: {
                        Text(bookDockText("开源许可"))
                    }
                }
            }

            Section {
                Button {
                    copyDiagnostics()
                } label: {
                    HStack {
                        Text(bookDockText("复制诊断信息"))
                            .foregroundStyle(.primary)
                        Spacer()
                        if copiedDiagnostics {
                            Label(bookDockText("已复制"), systemImage: "checkmark")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                Button {
                    exportDiagnosticLogs()
                } label: {
                    HStack {
                        Text(bookDockText("导出诊断日志"))
                            .foregroundStyle(.primary)
                        Spacer()
                        if exportingLogs {
                            ProgressView()
                                .controlSize(.small)
                        }
                    }
                }
                .disabled(exportingLogs)
            } footer: {
                Text(bookDockText("基于 MIT 协议开源"))
                    .frame(maxWidth: .infinity, alignment: .center)
                    .padding(.top, 12)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("关于书坞"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $exportedLogFile, onDismiss: {
            if let url = pendingCleanupLogURL {
                try? FileManager.default.removeItem(at: url)
                pendingCleanupLogURL = nil
            }
        }) { item in
            DiagnosticLogShareSheet(url: item.url)
        }
    }

    private var heroSection: some View {
        Section {
            VStack(spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .fill(Color(.secondarySystemGroupedBackground))
                        .frame(width: 68, height: 68)
                        .overlay {
                            RoundedRectangle(cornerRadius: 18, style: .continuous)
                                .strokeBorder(Color(.separator).opacity(0.35), lineWidth: 0.5)
                        }

                    Image("LaunchLogo")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 36, height: 36)
                }

                Text(bookDockText("书坞"))
                    .font(.system(.title2, design: .serif, weight: .bold))
                    .foregroundStyle(.primary)

                Text(bookDockText("轻量、现代的自托管电子书库与阅读器"))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                if !versionDisplay.isEmpty {
                    Button {
                        copyVersion()
                    } label: {
                        HStack(spacing: 5) {
                            if copiedVersion {
                                Image(systemName: "checkmark")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.green)
                                Text(bookDockText("已复制"))
                                    .font(.caption.weight(.medium))
                            } else {
                                Text(versionDisplay)
                                    .font(.caption.monospaced().weight(.medium))
                            }
                        }
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 5)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .padding(.top, 2)
                    .accessibilityLabel(bookDockText("复制版本号"))
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
            .listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 4, leading: 16, bottom: 4, trailing: 16))
        }
    }

    private func copyVersion() {
        guard !info.version.isEmpty else { return }
        UIPasteboard.general.string = versionDisplay
        copiedVersion = true
        model.showToast(.success, bookDockText("已复制版本号"))
        Task {
            try? await Task.sleep(for: .seconds(2))
            copiedVersion = false
        }
    }

    private func copyDiagnostics() {
        UIPasteboard.general.string = info.diagnostics
        copiedDiagnostics = true
        model.showToast(.success, bookDockText("已复制诊断信息"))
        Task {
            try? await Task.sleep(for: .seconds(2))
            copiedDiagnostics = false
        }
    }

    private func exportDiagnosticLogs() {
        guard !exportingLogs else { return }
        exportingLogs = true
        let header = info.diagnostics
        Task {
            defer { exportingLogs = false }
            do {
                let url = try await DiagnosticLogExporter.exportLogFile(header: header)
                pendingCleanupLogURL = url
                exportedLogFile = DiagnosticLogFile(url: url)
            } catch {
                BookDockLog.app.error("Diagnostic log export failed: \(error.localizedDescription, privacy: .public)")
                model.showToast(.error, bookDockText("导出诊断日志失败"))
            }
        }
    }
}

private struct DiagnosticLogFile: Identifiable {
    let id = UUID()
    let url: URL
}

private struct DiagnosticLogShareSheet: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

#if DEBUG
#Preview("关于书坞 – 已连接") {
    NavigationStack {
        AboutSettingsView(
            model: .preview(),
            previewInfo: AppBuildInformation(instanceVersion: "0.8.17")
        )
    }
}

#Preview("关于书坞 – 本机") {
    NavigationStack {
        AboutSettingsView(
            model: .preview(),
            previewInfo: AppBuildInformation(instanceVersion: nil)
        )
    }
}
#endif
