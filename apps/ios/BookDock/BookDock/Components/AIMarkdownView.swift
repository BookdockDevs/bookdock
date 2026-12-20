import SwiftUI

/// Renders AI response Markdown with tappable `【n】` citation badges,
/// delegating block-level rendering to `MarkdownBlockView`.
struct AIMarkdownView: View {
    let content: String
    var citations: [InstanceAICitation] = []
    var onCitationTap: ((InstanceAICitation) -> Void)? = nil

    var body: some View {
        MarkdownBlockView(
            content: content,
            bodyFont: .subheadline,
            server: nil,
            citations: citations,
            onCitationTap: onCitationTap
        )
    }
}
