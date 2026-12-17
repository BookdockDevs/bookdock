import SwiftUI

/// Delays showing a loading placeholder so fast local or cached responses
/// render directly without flashing a skeleton.
struct DelayedLoadingView<Placeholder: View>: View {
    let active: Bool
    var delay: Duration = .milliseconds(180)
    var immediate: Bool = false
    @ViewBuilder let placeholder: () -> Placeholder

    @State private var visible: Bool

    init(
        active: Bool,
        delay: Duration = .milliseconds(180),
        immediate: Bool = false,
        @ViewBuilder placeholder: @escaping () -> Placeholder
    ) {
        self.active = active
        self.delay = delay
        self.immediate = immediate
        self.placeholder = placeholder
        _visible = State(initialValue: active && immediate)
    }

    var body: some View {
        ZStack {
            if active && visible {
                placeholder()
                    .transition(.opacity)
            } else {
                // Concrete 0x0 anchor ensures `.task` always fires on iOS 17+
                // (a `Group` with an initially false branch drops attached `.task` modifiers).
                Color.clear
                    .frame(width: 0, height: 0)
            }
        }
        .animation(.easeInOut(duration: 0.18), value: visible)
        .task(id: active) {
            guard active else {
                visible = false
                return
            }
            if immediate {
                visible = true
                return
            }
            do {
                try await Task.sleep(for: delay)
                guard !Task.isCancelled, active else { return }
                visible = true
            } catch {}
        }
    }
}

private struct SkeletonPlaceholderModifier: ViewModifier {
    let active: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dimmed = false

    @ViewBuilder
    func body(content: Content) -> some View {
        let base = content
            .redacted(reason: active ? .placeholder : [])
            .opacity(active && !reduceMotion && dimmed ? 0.55 : 1)
            .allowsHitTesting(!active)
            .task(id: active && !reduceMotion) {
                guard active, !reduceMotion else {
                    dimmed = false
                    return
                }
                dimmed = false
                withAnimation(.easeInOut(duration: 1.05).repeatForever(autoreverses: true)) {
                    dimmed = true
                }
            }
        if active {
            base
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(bookDockText("正在加载"))
        } else {
            base
        }
    }
}

extension View {
    /// Applies SwiftUI native placeholder redaction with a subtle breathing pulse
    /// (respecting Reduce Motion), disables hit testing, and exposes a single loading label.
    func skeletonPlaceholder(active: Bool = true) -> some View {
        modifier(SkeletonPlaceholderModifier(active: active))
    }
}

/// Semantic placeholder shape for non-text elements (covers, chart bars, badges)
/// paired with `.skeletonPlaceholder()`.
struct SkeletonBlock: View {
    var width: CGFloat? = nil
    var height: CGFloat
    var cornerRadius: CGFloat = 6

    var body: some View {
        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            .fill(Color(.tertiarySystemFill))
            .frame(width: width, height: height)
    }
}

/// Unified opening card shared between pre-mount authorization (`RootTabView`)
/// and initial reader rendering (`ReadingScreen`) so book opening never morphs
/// between two different spinner designs.
struct ReaderOpeningOverlay: View {
    let title: String
    let status: String
    var onCancel: (() -> Void)? = nil

    var body: some View {
        VStack(spacing: 14) {
            Text(title)
                .font(.headline)
                .lineLimit(1)
            ProgressView(status)
            if let onCancel {
                Button(bookDockText("取消"), action: onCancel)
                    .font(.subheadline)
            }
        }
        .padding(20)
        .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .padding()
    }
}

#Preview("Skeleton Placeholder") {
    VStack(alignment: .leading, spacing: 16) {
        HStack(spacing: 12) {
            SkeletonBlock(width: 44, height: 62, cornerRadius: 6)
            VStack(alignment: .leading, spacing: 6) {
                Text("百年孤独")
                    .font(.subheadline.weight(.semibold))
                Text("加西亚·马尔克斯")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text("12 条笔记 · 4 小时 20 分钟")
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
            }
            Spacer()
        }
        .padding(14)
        .background(Color(.secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .skeletonPlaceholder()
    }
    .padding()
    .background(Color(.systemGroupedBackground))
}
