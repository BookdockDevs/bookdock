import SwiftUI
import UIKit

struct ReaderShareSheet: View {
    let source: ReaderShareSource
    private let initialPreviewImage: UIImage?

    @Environment(\.dismiss) private var dismiss
    @State private var card: ReaderShareCard?
    @State private var renderedImage: UIImage?
    @State private var errorMessage: String?
    @State private var sharingURL: ShareableURL?
    @State private var copiedText = false

    init(source: ReaderShareSource, previewImage: UIImage? = nil) {
        self.source = source
        self.initialPreviewImage = previewImage
        _renderedImage = State(initialValue: previewImage)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                ScrollView {
                    VStack(spacing: 16) {
                        if let renderedImage {
                            Image(uiImage: renderedImage)
                                .resizable()
                                .scaledToFit()
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                                .shadow(color: .black.opacity(0.08), radius: 12, y: 4)
                                .padding(.horizontal, 20)
                                .padding(.top, 16)
                        } else if let errorMessage {
                            ContentUnavailableView(
                                bookDockText("无法生成分享卡片"),
                                systemImage: "exclamationmark.triangle",
                                description: Text(errorMessage)
                            )
                            .padding(.top, 48)
                        } else {
                            ProgressView()
                                .padding(.top, 80)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.bottom, 20)
                }

                Divider()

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
                        presentSystemShare()
                    } label: {
                        Label(bookDockText("分享图片"), systemImage: "square.and.arrow.up")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
                    .disabled(card == nil)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(.regularMaterial)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(bookDockText("分享"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(bookDockText("完成")) {
                        dismiss()
                    }
                }
            }
        }
        .tint(.primary)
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
        .task {
            guard initialPreviewImage == nil, card == nil else { return }
            do {
                let generated = try source.shareCard()
                card = generated
                renderedImage = UIImage(data: generated.png)
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func presentSystemShare() {
        guard let card else { return }
        do {
            let url = try card.writeTemporaryFile()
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
    let source = ReaderShareSource(
        title: "三体Ⅱ·黑暗森林",
        chapter: "上部",
        excerpt: "给岁月以文明，而不是给文明以岁月。",
        note: "大低谷纪念碑上的铭文，也是全书最动人的一句话。"
    )
    let size = CGSize(width: 440, height: 260)
    let previewImg = UIGraphicsImageRenderer(size: size).image { ctx in
        UIColor(white: 0.97, alpha: 1).setFill()
        ctx.fill(CGRect(origin: .zero, size: size))
        let text = "大低谷纪念碑上的铭文，也是全书最动人的一句话。\n\n给岁月以文明，而不是给文明以岁月。\n\n三体Ⅱ·黑暗森林 · 上部"
        (text as NSString).draw(
            in: CGRect(x: 28, y: 28, width: 384, height: 204),
            withAttributes: [
                .font: UIFont.systemFont(ofSize: 16),
                .foregroundColor: UIColor(white: 0.15, alpha: 1),
            ]
        )
    }
    return ReaderShareSheet(source: source, previewImage: previewImg)
}
