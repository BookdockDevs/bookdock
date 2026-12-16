import AVFoundation
import SwiftUI
import UniformTypeIdentifiers
import WebKit

struct DictionaryDefinition: UIViewRepresentable {
    let markup: String
    let engine: DictionaryEngine
    var navigate: (String) -> Void = { _ in }

    func makeCoordinator() -> Coordinator { Coordinator(engine: engine, navigate: navigate) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = false
        config.setURLSchemeHandler(context.coordinator, forURLScheme: "dict-resource")
        let world = WKContentWorld.defaultClient
        config.userContentController.add(context.coordinator, contentWorld: world, name: "entry")
        config.userContentController.addUserScript(WKUserScript(source: """
        document.addEventListener('click', event => {
          const a = event.target.closest('a')
          if (!a) return
          event.preventDefault()
          const { dictionaryEntry, soundSrc } = a.dataset
          if (dictionaryEntry || soundSrc) window.webkit.messageHandlers.entry.postMessage(dictionaryEntry ? { dictionaryEntry } : { soundSrc })
        })
        """, injectionTime: .atDocumentEnd, forMainFrameOnly: true, in: world))
        let view = WKWebView(frame: .zero, configuration: config)
        view.navigationDelegate = context.coordinator
        view.isOpaque = false
        view.backgroundColor = .clear
        view.scrollView.backgroundColor = .clear
        view.loadHTMLString(markup, baseURL: nil)
        return view
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    static func dismantleUIView(_ uiView: WKWebView, coordinator: Coordinator) {
        coordinator.stop()
        uiView.stopLoading()
        uiView.pauseAllMediaPlayback()
    }

    final class Coordinator: NSObject, WKURLSchemeHandler, WKScriptMessageHandler, WKNavigationDelegate {
        let engine: DictionaryEngine
        let navigate: (String) -> Void
        var tasks: [ObjectIdentifier: Task<Void, Never>] = [:]
        var playback: Task<Void, Never>?
        var player: AVAudioPlayer?

        init(engine: DictionaryEngine, navigate: @escaping (String) -> Void) {
            self.engine = engine
            self.navigate = navigate
        }

        func stop() {
            for task in tasks.values { task.cancel() }
            tasks.removeAll()
            playback?.cancel()
            player?.stop()
        }

        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            decisionHandler(action.request.url?.absoluteString == "about:blank" ? .allow : .cancel)
        }

        private func key(_ url: URL) throws -> String {
            guard url.scheme == "dict-resource", url.host == "local",
                  let key = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "key" })?.value,
                  !key.isEmpty, key.utf8.count <= 2048 else { throw DictionaryFailure.invalid }
            return key
        }

        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            guard let body = message.body as? [String: Any] else { return }
            if let word = body["dictionaryEntry"] as? String, !word.isEmpty, word.utf16.count <= 500 {
                navigate(word)
            } else if let value = body["soundSrc"] as? String, let url = URL(string: value), let key = try? key(url) {
                playback?.cancel()
                player?.stop()
                playback = Task {
                    guard let data = try? await engine.resource(key), !Task.isCancelled else { return }
                    player = try? AVAudioPlayer(data: data)
                    player?.play()
                }
            }
        }

        func webView(_ webView: WKWebView, start task: WKURLSchemeTask) {
            let id = ObjectIdentifier(task)
            tasks[id] = Task {
                defer { tasks[id] = nil }
                do {
                    guard let url = task.request.url else { throw DictionaryFailure.invalid }
                    let name = try key(url)
                    let data = try await engine.resource(name)
                    try Task.checkCancellation()
                    let type = UTType(filenameExtension: (name as NSString).pathExtension)?.preferredMIMEType
                    task.didReceive(URLResponse(url: url, mimeType: type, expectedContentLength: data.count, textEncodingName: nil))
                    task.didReceive(data)
                    task.didFinish()
                } catch { if !Task.isCancelled { task.didFailWithError(error) } }
            }
        }

        func webView(_ webView: WKWebView, stop task: WKURLSchemeTask) {
            tasks.removeValue(forKey: ObjectIdentifier(task))?.cancel()
        }
    }
}

struct DictionaryOutput: Identifiable {
    let id = UUID()
    let result: DictionaryResult
    let markup: String?
    let engine: DictionaryEngine

    init(_ result: DictionaryResult, engine: DictionaryEngine, mdx: Bool) async throws {
        self.result = result
        self.engine = engine
        if let html = result.html, !html.isEmpty, mdx ? result.headword != nil : result.status == "matched" {
            markup = try await engine.run("render", ["html": html, "mdx": mdx])
        } else { markup = nil }
    }

    init(previewResult: DictionaryResult, markup: String? = nil) {
        self.result = previewResult
        self.markup = markup
        self.engine = DictionaryEngine()
    }
}

struct DictionaryResultView: View {
    let output: DictionaryOutput
    var word: String = ""
    var domain: String? = nil
    var showInlineLink: Bool = true
    var navigate: (String) -> Void = { _ in }

    var body: some View {
        if let markup = output.markup {
            VStack(spacing: 0) {
                DictionaryDefinition(markup: markup, engine: output.engine, navigate: navigate)
                    .id(output.id)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                if showInlineLink, let link = output.result.link {
                    Divider()
                    HStack {
                        Spacer()
                        Link(destination: link) {
                            Label(bookDockText("在浏览器中打开"), systemImage: "arrow.up.right.square")
                                .font(.footnote.weight(.medium))
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                }
            }
        } else if let link = output.result.link {
            VStack(spacing: 12) {
                if let host = domain ?? link.host {
                    Text(host)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                Link(destination: link) {
                    Label(bookDockText("在浏览器中打开"), systemImage: "arrow.up.right.square")
                        .font(.subheadline.weight(.medium))
                }
                .buttonStyle(.bordered)
            }
            .padding(20)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            Text(bookDockText("未找到该词条"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
}
