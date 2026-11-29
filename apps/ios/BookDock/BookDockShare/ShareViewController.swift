import UIKit
import UniformTypeIdentifiers

final class ShareViewController: UIViewController {
    private var started = false

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !started else { return }
        started = true
        let providers = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        let epub = "org.idpf.epub-container"
        guard let provider = providers.first(where: { $0.hasItemConformingToTypeIdentifier(epub) || $0.hasItemConformingToTypeIdentifier(UTType.plainText.identifier) }),
              let directory = BookDockShareInbox.sharedDirectory else {
            finish(false)
            return
        }
        let type = provider.hasItemConformingToTypeIdentifier(epub) ? epub : UTType.plainText.identifier
        let suggested = provider.suggestedName
        provider.loadFileRepresentation(forTypeIdentifier: type) { [weak self] url, _ in
            let completed: Bool
            if let url {
                let candidate = suggested ?? url.lastPathComponent
                let extensionName = type == epub ? "epub" : "txt"
                let name = URL(fileURLWithPath: candidate).pathExtension.lowercased() == extensionName ? candidate : candidate + "." + extensionName
                completed = (try? BookDockShareInbox.stage(url, named: name, in: directory)) != nil
            } else {
                completed = false
            }
            Task { @MainActor [weak self] in self?.finish(completed) }
        }
    }

    private func finish(_ saved: Bool) {
        let title = String(localized: "Import to BookDock")
        let message = saved ? String(localized: "Open BookDock to confirm where to add this book.")
            : String(localized: "BookDock could not receive this file.")
        let alert = UIAlertController(title: title, message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: String(localized: "OK"), style: .default) { [weak self] _ in
            self?.extensionContext?.completeRequest(returningItems: nil)
        })
        present(alert, animated: true)
    }
}
