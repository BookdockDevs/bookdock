package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.model.ArchiveLocatorItem
import app.bookdock.android.model.ArchiveLocatorMatch
import app.bookdock.android.model.ArchiveLocatorReport
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

class LocalArchiveMountException(val code: String) : IOException(code)

data class LocalArchiveLocatorItem(
    val recordId: String,
    val text: String,
    val state: String,
    val chapter: String? = null,
    val sourceChapter: String? = null,
    val cfiRange: String? = null,
    val fallbackCfiRange: String? = null,
    val chapterIndex: Int? = null,
    val chapterHref: String? = null,
)

data class LocalArchiveLocatorResult(
    val targetBookId: String,
    val targetRevisionId: String,
    val chapters: Int,
    val items: List<LocalArchiveLocatorItem>,
)

data class LocalArchiveMountResult(
    val targetBookId: String,
    val migrated: Int,
    val positioned: Int,
    val durationSeconds: Int,
)

/**
 * Computes quote matches against a local EPUB/TXT book using `assets/reader/native-reading-import.js`
 * (`BookDockReadingImport.locate`) and mounts imported archive records into the device vault,
 * mirroring iOS `LocalArchiveMount.swift`.
 */
object LocalArchiveMount {
    private const val HOST = "bookdock-locator.androidplatform.net"
    private const val ORIGIN = "https://$HOST"
    private val ORIGIN_URI = ORIGIN.toUri()
    private const val TIMEOUT_MS = 90_000L

    data class Preview(
        val entry: DeviceHistoryImport.Entry,
        val targetBookId: String,
        val occupied: Set<String>,
        val report: LocalArchiveLocatorResult,
    ) {
        fun toUiReport(): ArchiveLocatorReport {
            val marksById = entry.marks.associateBy { it.id }
            return ArchiveLocatorReport(
                targetBookVersionId = report.targetBookId,
                items = report.items.mapNotNull { item ->
                    val state = ArchiveLocatorMatch.fromRaw(item.state) ?: return@mapNotNull null
                    val mark = marksById[item.recordId]
                    ArchiveLocatorItem(
                        recordId = item.recordId,
                        text = item.text,
                        state = state,
                        chapter = item.chapter,
                        sourceChapter = item.sourceChapter,
                        kind = if (mark?.type == ReaderMarkType.NOTE) "idea" else "highlight",
                        color = mark?.color,
                        style = mark?.style,
                    )
                },
            )
        }
    }

    suspend fun report(
        context: Context,
        vault: DeviceVaultDatabase,
        historyImport: DeviceHistoryImport,
        entryId: String,
        targetBookId: String,
    ): Preview {
        val entry = withContext(Dispatchers.IO) {
            historyImport.entries().firstOrNull { it.id == entryId }
        } ?: throw LocalArchiveMountException("archive_not_found")
        val target = withContext(Dispatchers.IO) {
            vault.getBook(targetBookId)
        }
        if (target == null || target.deletedAtMs != null || target.format !in setOf("epub", "txt")) {
            throw LocalArchiveMountException("target_unavailable")
        }
        val excluded = entry.marks.map { it.id }.toSet()
        val occupied = withContext(Dispatchers.IO) { occupiedRanges(vault, target.id, excluded) }
        val notes = locatorNotes(entry)
        val result = if (notes.length() == 0) {
            LocalArchiveLocatorResult(
                targetBookId = target.id,
                targetRevisionId = target.contentRevision,
                chapters = 0,
                items = emptyList(),
            )
        } else {
            val chapters = withContext(Dispatchers.IO) { extractChapters(vault, target) }
            currentCoroutineContext().ensureActive()
            val input = JSONObject().apply {
                put("targetBookVersionId", target.id)
                put("targetRevisionId", target.contentRevision)
                put("entries", chapters)
                put("notes", notes)
                put("occupied", JSONArray(occupied.sorted()))
            }
            val rawOut = runLocateJs(context, input.toString())
            currentCoroutineContext().ensureActive()
            parseLocatorResult(rawOut)
        }

        if (result.targetBookId != target.id) {
            throw LocalArchiveMountException("locator_unavailable")
        }
        val fresh = withContext(Dispatchers.IO) { vault.getBook(target.id) }
        if (fresh == null || fresh.deletedAtMs != null || fresh.contentRevision != target.contentRevision) {
            throw LocalArchiveMountException("target_changed")
        }
        return Preview(entry = entry, targetBookId = target.id, occupied = occupied, report = result)
    }

    fun mount(
        vault: DeviceVaultDatabase,
        historyImport: DeviceHistoryImport,
        preview: Preview,
        nowMs: Long = System.currentTimeMillis(),
    ): LocalArchiveMountResult {
        val entryId = preview.entry.id
        val report = preview.report
        val freshEntry = historyImport.entries().firstOrNull { it.id == entryId }
        if (freshEntry == null || freshEntry != preview.entry) {
            throw LocalArchiveMountException("archive_changed")
        }
        val freshTarget = vault.getBook(preview.targetBookId)
        if (freshTarget == null || freshTarget.deletedAtMs != null || freshTarget.contentRevision != report.targetRevisionId) {
            throw LocalArchiveMountException("target_changed")
        }
        val excluded = freshEntry.marks.map { it.id }.toSet()
        val occupied = occupiedRanges(vault, freshTarget.id, excluded)
        if (occupied != preview.occupied) {
            throw LocalArchiveMountException("positions_changed")
        }

        val itemsById = report.items.associateBy { it.recordId }
        val used = mutableSetOf<String>()
        val merged = freshEntry.marks.map { mark ->
            val freshItem = itemsById[mark.id]?.takeIf { it.text == mark.text }
            val candidate = freshItem?.cfiRange ?: freshItem?.fallbackCfiRange
            val cfi = if (
                candidate != null &&
                candidate.startsWith("epubcfi(") &&
                candidate !in occupied &&
                used.add(candidate)
            ) {
                candidate
            } else null
            val targetChapter = freshItem?.chapter?.trim()?.takeIf { it.isNotEmpty() }
            val targetHref = freshItem?.chapterHref?.trim()?.takeIf { it.isNotEmpty() }
            mark.copy(
                cfiRange = cfi,
                cfiAnchor = null,
                chapter = targetChapter ?: mark.chapter,
                chapterHref = targetHref ?: mark.chapterHref,
                revisionId = if (cfi != null) report.targetRevisionId else null,
                locationAvailable = cfi != null,
                updatedAt = nowMs,
            )
        }
        val (inserted, positioned) = vault.applyImportedArchive(
            bookId = freshTarget.id,
            entryId = entryId,
            marks = merged,
            durationSeconds = freshEntry.durationSeconds,
        )
        // Remove source archive only after target commit succeeds so failures stay retryable & idempotent.
        historyImport.removeEntry(entryId)
        return LocalArchiveMountResult(
            targetBookId = freshTarget.id,
            migrated = inserted,
            positioned = positioned,
            durationSeconds = freshEntry.durationSeconds,
        )
    }

    internal fun occupiedRanges(vault: DeviceVaultDatabase, bookId: String, excludedIds: Set<String>): Set<String> {
        val occupied = mutableSetOf<String>()
        for (mark in vault.listMarks(bookId)) {
            if (mark.id !in excludedIds) {
                mark.cfiRange?.takeIf { it.isNotEmpty() }?.let(occupied::add)
            }
        }
        for (deleted in vault.readDeletedMarks(bookId, System.currentTimeMillis()).values) {
            if (deleted.mark.id !in excludedIds) {
                deleted.mark.cfiRange?.takeIf { it.isNotEmpty() }?.let(occupied::add)
            }
        }
        return occupied
    }

    internal fun locatorNotes(entry: DeviceHistoryImport.Entry): JSONArray {
        val sorted = entry.marks
            .filter { it.type == ReaderMarkType.HIGHLIGHT || it.type == ReaderMarkType.NOTE }
            .sortedWith { a, b ->
                val aIdx = a.importChapterIndex
                val bIdx = b.importChapterIndex
                if (aIdx != null && bIdx != null && aIdx != bIdx) return@sortedWith aIdx.compareTo(bIdx)
                val aCreated = a.createdAt ?: 0L
                val bCreated = b.createdAt ?: 0L
                if (aCreated != bCreated) return@sortedWith aCreated.compareTo(bCreated)
                a.id.compareTo(b.id)
            }
        val arr = JSONArray()
        for (mark in sorted) {
            arr.put(JSONObject().apply {
                put("recordId", mark.id)
                put("kind", if (mark.type == ReaderMarkType.NOTE) "idea" else "highlight")
                put("text", mark.text)
                put("color", mark.color)
                put("style", mark.style)
                put("chapter", mark.chapter ?: JSONObject.NULL)
            })
        }
        return arr
    }

    private suspend fun extractChapters(vault: DeviceVaultDatabase, target: DeviceBook): JSONArray {
        val arr = JSONArray()
        if (target.format == "txt") {
            val factsFile = vault.txtFactsFile(target)
            val facts = if (factsFile.isFile) runCatching { JSONObject(factsFile.readText(Charsets.UTF_8)) }.getOrNull() else null
            val chapters = facts?.optJSONArray("chapters")
            if (chapters != null && chapters.length() > 0) {
                val epubFile = vault.epubFile(target)
                val normalized = vault.normalizedTxtFile(target).takeIf { it.isFile }?.readText(Charsets.UTF_8)
                ZipFile(epubFile).use { zip ->
                    for (i in 0 until chapters.length()) {
                        currentCoroutineContext().ensureActive()
                        val ch = chapters.optJSONObject(i) ?: continue
                        val title = ch.optString("title").trim().ifEmpty { "第 ${i + 1} 章" }
                        val href = "OEBPS/chapter-%04d.xhtml".format(i + 1)
                        val zipEntry = zip.getEntry(href)
                        val markup = if (zipEntry != null) {
                            zip.getInputStream(zipEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                        } else if (normalized != null) {
                            val start = ch.optInt("contentStartOffset", 0).coerceIn(0, normalized.length)
                            val end = ch.optInt("endOffset", start).coerceIn(start, normalized.length)
                            val body = normalized.substring(start, end)
                            "<html><body><h1>${escapeXml(title)}</h1><p>${escapeXml(body)}</p></body></html>"
                        } else ""
                        arr.put(JSONObject().apply {
                            put("spineIndex", i)
                            put("href", href)
                            put("markup", markup)
                        })
                    }
                }
                return arr
            }
        }
        val epubFile = vault.epubFile(target)
        ZipFile(epubFile).use { zip ->
            val (_, spine) = publicationSpine(zip)
            spine.forEachIndexed { index, href ->
                currentCoroutineContext().ensureActive()
                val entry = zip.getEntry(href) ?: return@forEachIndexed
                val markup = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                arr.put(JSONObject().apply {
                    put("spineIndex", index)
                    put("href", href)
                    put("markup", markup)
                })
            }
        }
        return arr
    }

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    internal fun parseLocatorResult(rawJson: String): LocalArchiveLocatorResult {
        val obj = JSONObject(rawJson)
        val arr = obj.optJSONArray("items") ?: JSONArray()
        val items = buildList {
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                fun optStr(k: String): String? = if (it.has(k) && !it.isNull(k)) it.optString(k).takeIf { s -> s.isNotBlank() } else null
                add(
                    LocalArchiveLocatorItem(
                        recordId = it.optString("recordId"),
                        text = it.optString("text"),
                        state = it.optString("state"),
                        chapter = optStr("chapter"),
                        sourceChapter = optStr("sourceChapter"),
                        cfiRange = optStr("cfiRange"),
                        fallbackCfiRange = optStr("fallbackCfiRange"),
                        chapterIndex = if (it.has("chapterIndex") && !it.isNull("chapterIndex")) it.optInt("chapterIndex") else null,
                        chapterHref = optStr("chapterHref"),
                    ),
                )
            }
        }
        return LocalArchiveLocatorResult(
            targetBookId = obj.optString("targetBookVersionId"),
            targetRevisionId = obj.optString("targetRevisionId"),
            chapters = obj.optInt("chapters", 0),
            items = items,
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runLocateJs(context: Context, inputJson: String): String {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            throw LocalArchiveMountException("locator_unavailable")
        }
        val appContext = context.applicationContext
        val deferred = CompletableDeferred<String>()
        var webView: WebView? = null
        val indexHtml = """
            <!doctype html>
            <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self' 'unsafe-inline'">
            <script src="native-reading-import.js"></script>
            <script>
            window.addEventListener('message', (event) => {
              // Unused; driven from evaluateJavascript.
            });
            </script>
        """.trimIndent()

        withContext(Dispatchers.Main) {
            val view = WebView(appContext)
            webView = view
            view.settings.javaScriptEnabled = true
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.settings.domStorageEnabled = false
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse {
                    val uri = request.url
                    if (uri.scheme == "https" && uri.host == HOST) {
                        when (uri.path) {
                            "/index.html" -> {
                                val bytes = indexHtml.toByteArray(StandardCharsets.UTF_8)
                                return WebResourceResponse("text/html", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                            }
                            "/native-reading-import.js" -> {
                                val bytes = runCatching {
                                    appContext.assets.open("reader/native-reading-import.js").use { it.readBytes() }
                                }.getOrNull() ?: return notFound()
                                return WebResourceResponse("text/javascript", "UTF-8", 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                            }
                        }
                    }
                    return notFound()
                }

                override fun onPageFinished(v: WebView, url: String?) {
                    val quoted = JSONObject.quote(inputJson)
                    val script = """
                        try {
                          const out = globalThis.BookDockReadingImport.locate($quoted);
                          bookdockLocatorHost.postMessage(JSON.stringify({ result: out }));
                        } catch (e) {
                          bookdockLocatorHost.postMessage(JSON.stringify({ error: (e && e.message) ? e.message : String(e) }));
                        }
                    """.trimIndent()
                    v.evaluateJavascript(script, null)
                }

                override fun onRenderProcessGone(v: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    deferred.completeExceptionally(LocalArchiveMountException("locator_unavailable"))
                    return true
                }
            }
            WebViewCompat.addWebMessageListener(view, "bookdockLocatorHost", setOf(ORIGIN)) {
                    _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                    ?: return@addWebMessageListener
                if (payload.has("error") && !payload.isNull("error")) {
                    deferred.completeExceptionally(LocalArchiveMountException("locator_unavailable"))
                } else {
                    deferred.complete(payload.optString("result"))
                }
            }
            view.loadUrl("$ORIGIN/index.html")
        }

        return try {
            withTimeout(TIMEOUT_MS) { deferred.await() }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) {
                webView?.apply {
                    stopLoading()
                    destroy()
                }
                webView = null
            }
        }
    }

    private fun notFound(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
}
