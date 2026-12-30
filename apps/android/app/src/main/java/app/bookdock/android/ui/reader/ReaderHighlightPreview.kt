package app.bookdock.android.ui.reader

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.R
import app.bookdock.android.model.ReaderHighlightRule
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Web Worker live highlight rule preview mirroring iOS `ReaderHighlightPreview.swift`.
 * Executes `assets/reader/reader-highlight-worker.js` inside a sandboxed Blob Worker.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ReaderHighlightPreview(
    rule: ReaderHighlightRule,
    onSampleChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = BookdockTheme.colors
    val placeholder = stringResource(R.string.reader_highlight_preview_placeholder)
    val errorMessage = stringResource(R.string.reader_highlight_preview_error)
    val latestOnSampleChange by rememberUpdatedState(onSampleChange)
    var webView by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }

    val colorScheme = if (colors.isDark) "dark" else "light"
    val inkHex = remember(colors.ink) { colorToCssHex(colors.ink) }
    val mutedHex = remember(colors.inkSecondary) { colorToCssHex(colors.inkSecondary) }

    val html = remember(context) {
        val workerBytes = runCatching {
            context.assets.open("reader/reader-highlight-worker.js").use { it.readBytes() }
        }.getOrDefault(ByteArray(0))
        val workerB64 = Base64.encodeToString(workerBytes, Base64.NO_WRAP)
        """
        <!doctype html>
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; worker-src blob:; style-src 'unsafe-inline'">
        <style>
        :root { color-scheme: light dark; --bd-ink: CanvasText; --bd-muted: GrayText }
        body { margin: 0; height: 100dvh; display: flex; flex-direction: column; font-family: system-ui, sans-serif; font-size: 14px; color: var(--bd-ink); }
        #field { position: relative; flex: 1; min-height: 0 }
        textarea, main {
          position: absolute; inset: 0; box-sizing: border-box; width: 100%; height: 100%;
          padding: 4px 0; margin: 0; border: 0; font: inherit; line-height: 1.5;
          white-space: pre-wrap; overflow-wrap: break-word; tab-size: 4; scrollbar-width: none;
        }
        textarea { appearance: none; resize: none; background: transparent; outline: none; color: var(--bd-ink); caret-color: var(--bd-ink) }
        textarea::placeholder { color: var(--bd-muted) }
        main { pointer-events: none; visibility: hidden; overflow: hidden; color: var(--bd-ink) }
        #field.painted main { visibility: visible }
        #field.painted textarea { color: transparent }
        #status { font-size: 11px; color: var(--bd-muted); min-height: 14px; }
        </style>
        <body>
        <div id="field"><main aria-hidden="true"></main><textarea maxlength="4000" spellcheck="false" disabled></textarea></div>
        <div id="status" role="status"></div>
        <script>
        const field = document.querySelector('#field')
        const output = document.querySelector('main')
        const editor = document.querySelector('textarea')
        const status = document.querySelector('#status')
        const bytes = Uint8Array.from(atob('$workerB64'), c => c.charCodeAt(0))
        const source = bytes.length ? URL.createObjectURL(new Blob([bytes], {type:'text/javascript'})) : null
        let worker, timer, currentRule, composing = false, errorMessage = ''
        function stop() { clearTimeout(timer); worker?.terminate(); worker = null }
        function reset() { stop(); field.classList.remove('painted'); status.textContent = '' }
        function failed() { reset(); status.textContent = errorMessage }
        function syncScroll() { output.scrollTop = editor.scrollTop; output.scrollLeft = editor.scrollLeft }
        function edited() {
          reset()
          if (composing) return
          if (window.bookdockHighlightPreviewHost) {
            window.bookdockHighlightPreviewHost.postMessage(editor.value)
          }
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
          if (!sample || !(rule.pattern || '').trim()) return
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
              worker.postMessage({ preview: true, paragraphs: [sample], rule: { ...rule, enabled: true }, order: 0, limit: 1000 })
              return
            }
            stop()
            output.replaceChildren()
            sample.split('\n').forEach((text, index) => {
              if (index) output.append('\n')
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
            if (sample.endsWith('\n')) output.append('\u200b')
            field.classList.add('painted')
            syncScroll()
          }
        }
        </script>
        </body>
        """.trimIndent()
    }

    val ruleKey = remember(rule) { rule.toJson(includeId = true).toString() }
    LaunchedEffect(ready, colorScheme, inkHex, mutedHex) {
        val view = webView ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        view.evaluateJavascript(
            "document.documentElement.style.colorScheme=${JSONObject.quote(colorScheme)};" +
                "document.documentElement.style.setProperty('--bd-ink',${JSONObject.quote(inkHex)});" +
                "document.documentElement.style.setProperty('--bd-muted',${JSONObject.quote(mutedHex)});",
            null,
        )
    }
    LaunchedEffect(ready, ruleKey, placeholder, errorMessage) {
        val view = webView ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        delay(120L)
        val p = JSONObject.quote(placeholder)
        val m = JSONObject.quote(errorMessage)
        view.evaluateJavascript("preview($ruleKey, $p, $m)", null)
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                evaluateJavascript("stop()", null)
                stopLoading()
                destroy()
            }
            webView = null
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                isVerticalScrollBarEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        ready = true
                    }
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    WebViewCompat.addWebMessageListener(
                        this,
                        "bookdockHighlightPreviewHost",
                        setOf("https://bookdock-hl.androidplatform.net"),
                    ) { _, message, sourceOrigin, isMainFrame, _ ->
                        if (!isMainFrame || sourceOrigin != "https://bookdock-hl.androidplatform.net".toUri()) return@addWebMessageListener
                        val text = message.data ?: return@addWebMessageListener
                        if (text.length <= 4000) {
                            latestOnSampleChange(text)
                        }
                    }
                }
                loadDataWithBaseURL(
                    "https://bookdock-hl.androidplatform.net/",
                    html,
                    "text/html",
                    "UTF-8",
                    null,
                )
                webView = this
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .height(116.dp),
    )
}

private fun colorToCssHex(color: Color): String {
    val argb = color.toArgb()
    val rgb = argb and 0xFFFFFF
    return String.format("#%06X", rgb)
}
