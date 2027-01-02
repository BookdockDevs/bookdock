import SwiftUI

enum UploadProgressDisplay {
    static func fraction(for progress: UploadTransferProgress) -> Double? {
        guard case .uploading(let sent, let total) = progress.phase, total > 0 else { return nil }
        return min(1, max(0, Double(sent) / Double(total)))
    }

    static func percentText(for progress: UploadTransferProgress) -> String? {
        guard let fraction = fraction(for: progress) else { return nil }
        return "\(Int((fraction * 100).rounded(.down)))%"
    }

    static func byteSummary(for progress: UploadTransferProgress) -> String? {
        guard case .uploading(let sent, let total) = progress.phase, total > 0 else { return nil }
        let sentText = ByteCountFormatter.string(fromByteCount: sent, countStyle: .file)
        let totalText = ByteCountFormatter.string(fromByteCount: total, countStyle: .file)
        return "\(sentText) / \(totalText)"
    }

    static func phaseText(for progress: UploadTransferProgress, compact: Bool = false) -> String {
        switch progress.phase {
        case .preparing:
            return bookDockText(compact ? "校验中…" : "正在准备…")
        case .uploading:
            if let percent = percentText(for: progress) {
                return compact ? percent : bookDockText("上传中 · \(percent)")
            }
            return bookDockText("上传中…")
        case .processing:
            return bookDockText(compact ? "处理中…" : "服务器处理中…")
        case .completed:
            return bookDockText("已完成")
        }
    }
}

struct UploadProgressRing: View {
    let progress: UploadTransferProgress
    var size: CGFloat = 18
    var lineWidth: CGFloat = 2.2
    var tint: Color = .primary

    var body: some View {
        switch progress.phase {
        case .completed:
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: size))
                .foregroundStyle(.green)
                .contentTransition(.symbolEffect(.replace))
        case .uploading:
            let fraction = UploadProgressDisplay.fraction(for: progress) ?? 0
            ZStack {
                Circle()
                    .stroke(tint.opacity(0.22), lineWidth: lineWidth)
                Circle()
                    .trim(from: 0, to: max(0.04, fraction))
                    .stroke(tint, style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                    .animation(.easeOut(duration: 0.16), value: fraction)
            }
            .frame(width: size, height: size)
        case .preparing, .processing:
            ProgressView()
                .controlSize(size >= 22 ? .regular : .small)
                .tint(tint)
                .frame(width: size, height: size)
        }
    }
}

struct UploadActivityBanner: View {
    let uploads: [AppModel.ActiveUpload]
    let onCancel: (String) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var primaryUpload: AppModel.ActiveUpload? {
        uploads.first
    }

    private var titleText: String {
        guard let primaryUpload else { return "" }
        if uploads.count > 1 {
            if case .uploading = primaryUpload.progress.phase,
               let percent = UploadProgressDisplay.percentText(for: primaryUpload.progress) {
                return bookDockText("正在上传 \(uploads.count) 本书 · \(percent)")
            }
            return bookDockText("正在上传 \(uploads.count) 本书…")
        }
        return UploadProgressDisplay.phaseText(for: primaryUpload.progress)
    }

    private var canCancel: Bool {
        uploads.count == 1 && (primaryUpload?.canCancel ?? false)
    }

    var body: some View {
        if let primaryUpload {
            HStack(spacing: 10) {
                UploadProgressRing(progress: primaryUpload.progress, size: 18)

                HStack(spacing: 6) {
                    Text(titleText)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .monospacedDigit()
                        .contentTransition(.numericText())
                        .lineLimit(1)

                    if uploads.count == 1, let bytes = UploadProgressDisplay.byteSummary(for: primaryUpload.progress) {
                        Text(bytes)
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }

                Spacer(minLength: 4)

                if canCancel {
                    Button {
                        onCancel(primaryUpload.id)
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 18))
                            .foregroundStyle(.secondary.opacity(0.8))
                            .frame(width: 24, height: 24)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("取消上传"))
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(.ultraThinMaterial, in: Capsule())
            .overlay(Capsule().strokeBorder(.primary.opacity(0.08), lineWidth: 0.5))
            .shadow(color: .black.opacity(0.08), radius: 8, y: 3)
            .padding(.horizontal, 16)
            .padding(.vertical, 6)
            .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
            .accessibilityElement(children: .combine)
        }
    }
}

struct UploadCoverOverlay: View {
    let progress: UploadTransferProgress

    var body: some View {
        ZStack {
            Rectangle()
                .fill(.ultraThinMaterial)
                .opacity(0.88)

            VStack(spacing: 6) {
                UploadProgressRing(progress: progress, size: 28, lineWidth: 2.8, tint: .primary)

                Text(UploadProgressDisplay.phaseText(for: progress, compact: true))
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .foregroundStyle(.primary)
                    .contentTransition(.numericText())
                    .lineLimit(1)
            }
            .padding(8)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(UploadProgressDisplay.phaseText(for: progress))
    }
}

struct UploadInlineStatus: View {
    let progress: UploadTransferProgress

    var body: some View {
        HStack(spacing: 5) {
            UploadProgressRing(progress: progress, size: 14, lineWidth: 1.8)
            Text(UploadProgressDisplay.phaseText(for: progress, compact: true))
                .font(.caption2.weight(.medium).monospacedDigit())
                .foregroundStyle(.secondary)
                .contentTransition(.numericText())
                .lineLimit(1)
        }
        .accessibilityElement(children: .combine)
    }
}

struct UploadDetailBanner: View {
    let upload: AppModel.ActiveUpload
    let onCancel: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                UploadProgressRing(progress: upload.progress, size: 18)

                Text(UploadProgressDisplay.phaseText(for: upload.progress))
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(.primary)
                    .monospacedDigit()
                    .contentTransition(.numericText())

                Spacer(minLength: 8)

                if let bytes = UploadProgressDisplay.byteSummary(for: upload.progress) {
                    Text(bytes)
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                }

                if upload.canCancel {
                    Button {
                        onCancel()
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 18))
                            .foregroundStyle(.secondary.opacity(0.8))
                            .frame(width: 24, height: 24)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(bookDockText("取消上传"))
                }
            }

            if let fraction = UploadProgressDisplay.fraction(for: upload.progress) {
                ProgressView(value: fraction, total: 1)
                    .tint(.primary)
            } else if upload.progress.phase != .completed {
                ProgressView()
                    .progressViewStyle(.linear)
                    .tint(.primary)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
        )
        .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
    }
}

#Preview("上传进度组件") {
    VStack(spacing: 20) {
        UploadActivityBanner(
            uploads: [
                .init(id: "file:1", deviceBookID: nil, progress: .init(phase: .uploading(sent: 5_200_000, total: 12_400_000)), isVisible: true)
            ],
            onCancel: { _ in }
        )

        UploadActivityBanner(
            uploads: [
                .init(id: "file:2", deviceBookID: nil, progress: .init(phase: .processing), isVisible: true)
            ],
            onCancel: { _ in }
        )

        UploadDetailBanner(
            upload: .init(id: "device:1", deviceBookID: UUID(), progress: .init(phase: .uploading(sent: 8_100_000, total: 12_400_000)), isVisible: true),
            onCancel: {}
        )
        .padding(.horizontal, 16)

        UploadInlineStatus(progress: .init(phase: .uploading(sent: 4_200_000, total: 10_000_000)))

        RoundedRectangle(cornerRadius: 6, style: .continuous)
            .fill(Color.secondary.opacity(0.2))
            .frame(width: 108, height: 152)
            .overlay {
                UploadCoverOverlay(progress: .init(phase: .uploading(sent: 6_800_000, total: 10_000_000)))
                    .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            }
    }
    .padding(.vertical)
}
