import UIKit

struct ReaderShareSource {
    let title: String
    let chapter: String?
    let excerpt: String
    let note: String?

    init(title: String, chapter: String? = nil, excerpt: String, note: String? = nil) {
        self.title = title
        self.chapter = chapter
        self.excerpt = excerpt
        self.note = note
    }

    init(title: String, mark: ReaderMark) {
        self.init(title: title, chapter: mark.chapter, excerpt: mark.text, note: mark.type == .note ? mark.note : nil)
    }

    var text: String {
        let attribution = [title, chapter].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
        return [note, excerpt, attribution].compactMap { $0 }.filter {
            !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }.joined(separator: "\n\n")
    }

    func shareCard() throws -> ReaderShareCard {
        let formatted = try DeviceCatalogStore().formatShareCard(self)
        guard !formatted.paragraphs.isEmpty else { throw ReaderServiceError.invalidInput }
        let width: CGFloat = 440
        let inset: CGFloat = 34
        let textWidth = width - 2 * inset
        let foreground = UIColor(white: 0.13, alpha: 1)
        let secondary = UIColor(white: 0.36, alpha: 1)
        let style = NSMutableParagraphStyle()
        style.lineHeightMultiple = formatted.typography.lineHeight
        style.paragraphSpacing = formatted.typography.fontSize * 0.52
        let body = NSAttributedString(string: formatted.paragraphs.joined(separator: "\n"),
            attributes: [.font: UIFont.systemFont(ofSize: formatted.typography.fontSize),
                         .foregroundColor: foreground, .paragraphStyle: style])
        let quoteStyle = NSMutableParagraphStyle()
        quoteStyle.lineHeightMultiple = 1.36
        let quote = NSAttributedString(string: formatted.quote.joined(separator: "\n"),
            attributes: [.font: UIFont.systemFont(ofSize: 15), .foregroundColor: secondary, .paragraphStyle: quoteStyle])
        let source = NSAttributedString(string: String(formatted.attribution.prefix(500)),
            attributes: [.font: UIFont.systemFont(ofSize: 13, weight: .medium), .foregroundColor: secondary])
        let bounds = CGSize(width: textWidth, height: .greatestFiniteMagnitude)
        let bodyHeight = ceil(body.boundingRect(with: bounds, options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height)
        let quoteHeight = quote.length == 0 ? 0 : ceil(quote.boundingRect(with: bounds,
            options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height)
        let sourceHeight = ceil(source.boundingRect(with: bounds, options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil).height)
        let footerY = inset + bodyHeight + (quoteHeight > 0 ? 20 + quoteHeight : 0) + 24
        let size = CGSize(width: width, height: footerY + sourceHeight + inset)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.opaque = true
        let png = UIGraphicsImageRenderer(size: size, format: format).pngData { context in
            UIColor(white: 0.97, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            let options: NSStringDrawingOptions = [.usesLineFragmentOrigin, .usesFontLeading]
            body.draw(with: CGRect(x: inset, y: inset, width: textWidth, height: bodyHeight), options: options, context: nil)
            if quoteHeight > 0 {
                quote.draw(with: CGRect(x: inset, y: inset + bodyHeight + 20, width: textWidth, height: quoteHeight),
                           options: options, context: nil)
            }
            source.draw(with: CGRect(x: inset, y: footerY, width: textWidth, height: sourceHeight), options: options, context: nil)
        }
        return ReaderShareCard(png: png)
    }
}

struct ReaderShareCardText: Decodable {
    struct Typography: Decodable {
        let fontSize: CGFloat
        let lineHeight: CGFloat
    }

    let attribution: String
    let paragraphs: [String]
    let quote: [String]
    let typography: Typography
}

struct ReaderShareCard {
    let png: Data

    func writeTemporaryFile() throws -> URL {
        let url = FileManager.default.temporaryDirectory.appending(component: UUID().uuidString + ".png")
        try png.write(to: url, options: .atomic)
        return url
    }
}
