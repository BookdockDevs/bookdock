import SwiftUI
import UIKit

struct ReaderShareSheet: View {
    let source: ReaderShareSource
    let server: BookDockServer?

    @Environment(\.dismiss) private var dismiss
    @State private var prefs = ShareCardPrefs.load()
    @State private var fontOptions: [ShareCardFontOption] = ShareCardFontResolver.defaultOptions
    @State private var resolvedFontName: String?
    @State private var cardHeight: CGFloat = 0
    @State private var dockHeight: CGFloat = 0
    @State private var sharingURL: ShareableURL?
    @State private var errorMessage: String?
    @State private var copiedText = false

    init(source: ReaderShareSource, server: BookDockServer? = nil, previewImage: UIImage? = nil) {
        self.source = source
        self.server = server
        _ = previewImage
    }

    private var selectedFontLabel: String {
        fontOptions.first(where: { $0.id == prefs.fontId })?.name ?? bookDockText("系统字体")
    }

    private var fittedDetentHeight: CGFloat {
        guard cardHeight > 0, dockHeight > 0 else { return 0 }
        let navBarHeight: CGFloat = 56
        let previewVerticalPadding: CGFloat = 40
        let errorHeight: CGFloat = errorMessage == nil ? 0 : 28
        let raw = navBarHeight + cardHeight + previewVerticalPadding + errorHeight + dockHeight
        let maxSheetHeight = max(460, UIScreen.main.bounds.height - 88)
        return min(max(raw, 380), maxSheetHeight)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                previewScroll
                errorBanner
                controlDock
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(bookDockText("书摘"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
            .onChange(of: prefs) { _, updated in
                updated.save()
            }
            .task {
                let loaded = ShareCardFontResolver.loadOptions(server: server)
                fontOptions = loaded
                if !loaded.contains(where: { $0.id == prefs.fontId }), let first = loaded.first {
                    prefs.fontId = first.id
                }
            }
            .task(id: prefs.fontId) {
                resolvedFontName = await ShareCardFontResolver.resolveCustomFontName(for: prefs.fontId, server: server)
            }
        }
        .presentationDetents(fittedDetentHeight > 0 ? [.height(fittedDetentHeight)] : [.medium, .large])
        .animation(.snappy(duration: 0.22), value: fittedDetentHeight)
        .sheet(item: $sharingURL, onDismiss: {
            if let url = sharingURL?.url {
                try? FileManager.default.removeItem(at: url)
            }
        }) { item in
            ShareActivitySheet(url: item.url) {
                try? FileManager.default.removeItem(at: item.url)
                sharingURL = nil
            }
        }
    }

    private var previewScroll: some View {
        ScrollView {
            ShareCardCanvas(source: source, prefs: prefs, resolvedFontName: resolvedFontName)
                .frame(maxWidth: 360)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .shadow(color: .black.opacity(0.10), radius: 16, y: 6)
                .onGeometryChange(for: CGFloat.self) { proxy in
                    proxy.size.height
                } action: { height in
                    if abs(height - cardHeight) > 1 {
                        cardHeight = height
                    }
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 20)
                .frame(maxWidth: .infinity)
                .animation(.snappy(duration: 0.2), value: prefs)
        }
    }

    @ViewBuilder
    private var errorBanner: some View {
        if let errorMessage {
            Text(errorMessage)
                .font(.footnote)
                .foregroundStyle(.red)
                .padding(.horizontal, 16)
                .padding(.bottom, 8)
        }
    }

    private var controlDock: some View {
        VStack(spacing: 12) {
            templatePickerRow
            styleAndColorRow
            actionButtonRow
        }
        .padding(.top, 12)
        .padding(.bottom, 12)
        .background(.bar)
        .overlay(alignment: .top) {
            Divider()
        }
        .onGeometryChange(for: CGFloat.self) { proxy in
            proxy.size.height
        } action: { height in
            if abs(height - dockHeight) > 1 {
                dockHeight = height
            }
        }
    }

    private var templatePickerRow: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(ShareCardTemplate.allCases) { template in
                    templatePill(template)
                }
            }
            .padding(.horizontal, 16)
        }
    }

    private func templatePill(_ template: ShareCardTemplate) -> some View {
        let active = prefs.template == template
        return Button {
            prefs.template = template
        } label: {
            Text(template.label)
                .font(.subheadline.weight(active ? .semibold : .medium))
                .foregroundStyle(active ? Color.white : Color.primary)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(
                    active ? Color.accentColor : Color(.secondarySystemFill),
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
    }

    private var styleAndColorRow: some View {
        HStack(spacing: 12) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(ShareCardBackground.allCases) { bg in
                        backgroundSwatch(bg)
                    }
                }
                .padding(.vertical, 2)
            }

            Divider()
                .frame(height: 20)

            typographyAndBrandMenu
        }
        .padding(.horizontal, 16)
    }

    private func backgroundSwatch(_ bg: ShareCardBackground) -> some View {
        let selected = prefs.background == bg
        return Button {
            prefs.background = bg
        } label: {
            Circle()
                .fill(bg.palette.bg)
                .frame(width: 26, height: 26)
                .overlay(
                    Circle()
                        .strokeBorder(Color.primary.opacity(0.15), lineWidth: 0.75)
                )
                .padding(3)
                .overlay(
                    Circle()
                        .strokeBorder(selected ? Color.accentColor : Color.clear, lineWidth: 2)
                )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(bg.label)
    }

    private var typographyAndBrandMenu: some View {
        Menu {
            Section(bookDockText("字体")) {
                ForEach(fontOptions) { option in
                    Button {
                        prefs.fontId = option.id
                    } label: {
                        Label(option.name, systemImage: prefs.fontId == option.id ? "checkmark" : "")
                    }
                }
            }

            Section(bookDockText("水印")) {
                ForEach(ShareCardBrand.allCases) { brand in
                    Button {
                        prefs.brand = brand
                    } label: {
                        Label(brand.label, systemImage: prefs.brand == brand ? "checkmark" : "")
                    }
                }
            }
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "textformat")
                    .font(.subheadline.weight(.medium))
                Text(selectedFontLabel)
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
            }
            .foregroundStyle(.primary)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Color(.secondarySystemFill), in: Capsule())
        }
        .accessibilityLabel(bookDockText("字体与水印"))
    }

    private var actionButtonRow: some View {
        HStack(spacing: 12) {
            Button {
                copiedText = true
                UIPasteboard.general.string = source.text
                Task {
                    try? await Task.sleep(for: .seconds(1.6))
                    copiedText = false
                }
            } label: {
                Label(
                    copiedText ? bookDockText("已复制") : bookDockText("复制文字"),
                    systemImage: copiedText ? "checkmark" : "doc.on.doc"
                )
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
            .controlSize(.large)

            Button {
                exportAndShareImage()
            } label: {
                Label(bookDockText("分享图片"), systemImage: "square.and.arrow.up")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .tint(.blue)
            .controlSize(.large)
        }
        .padding(.horizontal, 16)
    }

    @MainActor
    private func exportAndShareImage() {
        errorMessage = nil
        let exportView = ShareCardCanvas(source: source, prefs: prefs, resolvedFontName: resolvedFontName)
            .frame(width: 440)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        let renderer = ImageRenderer(content: exportView)
        renderer.scale = 3
        guard let image = renderer.uiImage,
              let png = image.pngData() else {
            errorMessage = bookDockText("无法生成分享卡片")
            return
        }
        do {
            let url = try ReaderShareCard(png: png).writeTemporaryFile()
            sharingURL = ShareableURL(url: url)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private struct ShareableURL: Identifiable {
    let id = UUID()
    let url: URL
}

private struct ShareActivitySheet: UIViewControllerRepresentable {
    let url: URL
    let onComplete: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in
            onComplete()
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

#Preview("Share Card") {
    ReaderShareSheet(
        source: ReaderShareSource(
            title: "三体Ⅱ·黑暗森林",
            author: "刘慈欣",
            chapter: "上部",
            excerpt: "给岁月以文明，而不是给文明以岁月。",
            note: "大低谷纪念碑上的铭文，也是全书最动人的一句话。",
            authorName: "书坞读者",
            createdAt: 1_764_345_600_000
        )
    )
}

#Preview("Share Card - Excerpt") {
    ReaderShareSheet(
        source: ReaderShareSource(
            title: "三体Ⅱ·黑暗森林",
            author: "刘慈欣",
            chapter: "第一章 科学边界",
            excerpt: "给岁月以文明，而不是给文明以岁月。"
        )
    )
}
