import SwiftUI
import WebKit

struct ReaderHighlightPreview: UIViewRepresentable {
    let rule: ReaderHighlightRule
    let onChange: (String) -> Void

    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
        var onChange: (String) -> Void
        var pending: Data?
        var ready = false
        var update: Task<Void, Never>?

        init(onChange: @escaping (String) -> Void) {
            self.onChange = onChange
        }

        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            guard message.frameInfo.isMainFrame, let sample = message.body as? String, sample.utf16.count <= 4000 else { return }
            onChange(sample)
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            ready = true
            render(webView)
        }

        func render(_ view: WKWebView) {
            update?.cancel()
            guard ready, let pending else { return }
            update = Task { @MainActor in
                do {
                    try await Task.sleep(for: .milliseconds(120))
                    let value = try JSONSerialization.jsonObject(with: pending)
                    _ = try await view.callAsyncJavaScript(
                        "preview(rule, placeholder, errorMessage)",
                        arguments: ["rule": value, "placeholder": bookDockText("输入示例文字"),
                                    "errorMessage": bookDockText("预览不可用，请检查表达式。")],
                        in: nil, contentWorld: .page
                    )
                } catch is CancellationError {
                    return
                } catch {
                    guard !Task.isCancelled else { return }
                    _ = try? await view.evaluateJavaScript("failed()")
                }
            }
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(onChange: onChange) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.userContentController.add(context.coordinator, name: "sampleChanged")
        let view = WKWebView(frame: .zero, configuration: config)
        view.isOpaque = false
        view.backgroundColor = .clear
        view.scrollView.isScrollEnabled = false
        view.navigationDelegate = context.coordinator
        let worker = Bundle.main.url(forResource: "reader-highlight-worker", withExtension: "js")
            .flatMap { try? Data(contentsOf: $0) }
        // Only the bundled worker enters the script. Drafts are passed as structured arguments.
        view.loadHTMLString("""
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; worker-src blob:; style-src 'unsafe-inline'">
        <style>
        :root { color-scheme: light dark }
        body { margin: 0; height: 100dvh; display: flex; flex-direction: column; font: -apple-system-body }
        #field { position: relative; flex: 1; min-height: 0 }
        textarea, main {
          position: absolute; inset: 0; box-sizing: border-box; width: 100%; height: 100%;
          padding: 2px 0; margin: 0; border: 0; font: inherit; line-height: 1.5;
          white-space: pre-wrap; overflow-wrap: break-word; tab-size: 4; scrollbar-width: none;
        }
        textarea { appearance: none; resize: none; background: transparent; outline: none; color: CanvasText; caret-color: CanvasText }
        textarea:focus { box-shadow: inset 0 -1px Highlight }
        main { pointer-events: none; visibility: hidden; overflow: hidden }
        #field.painted main { visibility: visible }
        #field.painted textarea { color: transparent }
        #status { font-size: .75em; color: GrayText }
        </style>
        <body>
        <div id="field"><main aria-hidden="true"></main><textarea maxlength="4000" spellcheck="false" disabled></textarea></div>
        <div id="status" role="status"></div>
        <script>
        const field = document.querySelector('#field')
        const output = document.querySelector('main')
        const editor = document.querySelector('textarea')
        const status = document.querySelector('#status')
        const bytes = Uint8Array.from(atob('\(worker?.base64EncodedString() ?? "")'), c => c.charCodeAt(0))
        const source = bytes.length ? URL.createObjectURL(new Blob([bytes], {type:'text/javascript'})) : null
        let worker, timer
        let currentRule, composing = false, errorMessage = ''
        function stop() { clearTimeout(timer); worker?.terminate(); worker = null }
        function reset() { stop(); field.classList.remove('painted'); status.textContent = '' }
        function failed() { reset(); status.textContent = errorMessage }
        function syncScroll() { output.scrollTop = editor.scrollTop; output.scrollLeft = editor.scrollLeft }
        function edited() {
          reset()
          if (composing) return
          window.webkit.messageHandlers.sampleChanged.postMessage(editor.value)
          if (currentRule && editor.value === (currentRule.sampleText || '')) render(currentRule)
        }
        editor.addEventListener('input', edited)
        editor.addEventListener('scroll', syncScroll)
        editor.addEventListener('compositionstart', () => { composing = true; reset() })
        editor.addEventListener('compositionend', () => { composing = false; edited() })
        function preview(rule, placeholder, message) {
          if (!currentRule) {
            editor.value = rule.sampleText || ''
            editor.placeholder = placeholder
            editor.setAttribute('aria-label', placeholder)
            editor.disabled = false
            errorMessage = message
          }
          currentRule = rule
          render(rule)
        }
        function render(rule) {
          const sample = rule.sampleText || ''
          if (composing || sample !== editor.value) return
          reset()
          if (!sample || !rule.pattern.trim()) return
          if (!source) { failed(); return }
          if (rule.isRegex) {
            try { new RegExp(rule.pattern, 'gu') } catch { failed(); return }
          }
          const request = new Worker(source)
          worker = request
          timer = setTimeout(failed, 5000)
          worker.onerror = failed
          worker.onmessage = ({ data }) => {
            if (worker !== request) return
            if (data.type === 'ready') {
              clearTimeout(timer)
              timer = setTimeout(failed, 250)
              worker.postMessage({ preview:true, paragraphs:[sample], rule:{...rule, enabled:true}, order:0, limit:1000 })
              return
            }
            stop()
            output.replaceChildren()
            sample.split('\\n').forEach((text, index) => {
              if (index) output.append('\\n')
              let cursor = 0
              for (const part of data[index] || []) {
                output.append(text.slice(cursor, part.start))
                const span = document.createElement('span')
                span.textContent = text.slice(part.start, part.end)
                span.style.color = part.textColor || ''
                span.style.backgroundColor = part.backgroundColor || ''
                if (part.line) {
                  span.style.textDecorationLine = 'underline'
                  span.style.textDecorationStyle = part.line.style
                  span.style.textDecorationColor = part.line.color || 'currentColor'
                }
                output.append(span)
                cursor = part.end
              }
              output.append(text.slice(cursor))
            })
            if (sample.endsWith('\\n')) output.append('\\u200b')
            field.classList.add('painted')
            syncScroll()
          }
        }
        </script>
        """, baseURL: nil)
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {
        context.coordinator.onChange = onChange
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        guard let data = try? encoder.encode(rule), context.coordinator.pending != data else { return }
        context.coordinator.pending = data
        context.coordinator.render(view)
    }

    static func dismantleUIView(_ view: WKWebView, coordinator: Coordinator) {
        coordinator.update?.cancel()
        view.configuration.userContentController.removeScriptMessageHandler(forName: "sampleChanged")
        view.evaluateJavaScript("stop()")
        view.stopLoading()
    }
}
