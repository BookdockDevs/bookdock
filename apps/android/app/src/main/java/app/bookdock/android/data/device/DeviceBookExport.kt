package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import app.bookdock.android.model.DeviceBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.resume

private suspend fun InputStream.copyChecked(output: OutputStream) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return
        output.write(buffer, 0, count)
    }
}

private suspend fun ZipFile.text(name: String): String {
    val entry = requireNotNull(getEntry(name))
    require(entry.size in 0..(32L * 1024 * 1024))
    return getInputStream(entry).bufferedReader().use { reader ->
        val buffer = CharArray(16384)
        buildString {
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = reader.read(buffer)
                if (count < 0) break
                require(length + count <= 32 * 1024 * 1024)
                append(buffer, 0, count)
            }
        }
    }
}

internal suspend fun publicationSpine(archive: ZipFile): Pair<String, List<String>> {
    val parser = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
    }.newDocumentBuilder()
    suspend fun parse(name: String): Element {
        val xml = archive.text(name)
        require("<!DOCTYPE" !in xml && "<!ENTITY" !in xml)
        return parser.parse(xml.byteInputStream()).documentElement
    }
    fun Element.elements(name: String): List<Element> {
        val nodes = getElementsByTagNameNS("*", name)
        return List(nodes.length) { nodes.item(it) as Element }
    }
    val opf = parse("META-INF/container.xml").elements("rootfile").first().getAttribute("full-path")
    val root = parse(opf)
    val base = URI(null, null, "/$opf", null)
    val items = root.elements("manifest").first().elements("item").associate {
        it.getAttribute("id") to it
    }
    val textTypes = setOf("application/xhtml+xml", "text/html", "application/xml", "text/xml")
    val paths = root.elements("spine").first().elements("itemref").mapNotNull { ref ->
        if (ref.getAttribute("linear").equals("no", ignoreCase = true)) return@mapNotNull null
        val item = items.getValue(ref.getAttribute("idref"))
        val type = item.getAttribute("media-type").trim().lowercase()
        if (type.isNotEmpty() && type !in textTypes) return@mapNotNull null
        val href = item.getAttribute("href").replace(" ", "%20")
        val resolved = base.resolve(href)
        require(!resolved.isAbsolute && resolved.authority == null)
        resolved.path.removePrefix("/").also { require(archive.getEntry(it) != null) }
    }
    require(paths.isNotEmpty())
    return opf to paths
}

// Only bundled code runs in the blank view. Publication markup is always a quoted argument.
@SuppressLint("SetJavaScriptEnabled")
private class ExportEngine(context: Context) {
    private var gone = false
    private val view = WebView(context).apply {
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        settings.javaScriptEnabled = true
        webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                gone = true
                view.destroy()
                return true
            }
        }
    }

    suspend fun evaluate(script: String): String {
        val value = withContext(Dispatchers.Main) {
            check(!gone)
            withTimeoutOrNull(30000L) {
                suspendCancellableCoroutine<String> { continuation ->
                    view.evaluateJavascript(script) { result ->
                        if (continuation.isActive) continuation.resume(result ?: "null")
                    }
                }
            } ?: throw java.io.IOException("Book export timed out")
        }
        check(value != "null")
        return JSONArray("[$value]").getString(0)
    }

    fun close() {
        if (!gone) view.destroy()
    }
}

internal suspend fun exportDeviceBook(
    context: Context,
    vault: DeviceVaultDatabase,
    book: DeviceBook,
    format: String,
    rules: String?,
    destination: File,
) {
    val source = vault.epubFile(book)
    if (format == book.format && (format == "epub" || rules == null)) {
        val file = if (format == "epub") source else vault.normalizedTxtFile(book)
            .takeIf { it.isFile } ?: vault.originalTxtFile(book.id)
        file.inputStream().use { input -> destination.outputStream().use { input.copyChecked(it) } }
        return
    }
    val script = context.assets.open("reader/native-book-export.js").bufferedReader().use { it.readText() }
    var engine: ExportEngine? = null
    try {
        withContext(Dispatchers.Main) { engine = ExportEngine(context) }
        val js = requireNotNull(engine)
        js.evaluate(script + "\n;typeof BookDockBookExport === 'object' ? 'ready' : null")
        suspend fun chapter(archive: ZipFile, path: String, plain: Boolean): String {
            val raw = archive.text(path)
            val markup = if (rules == null) JSONObject.quote(raw) else
                "BookDockBookExport.applyReplacements(${JSONObject.quote(raw)}, ${JSONObject.quote(rules)}, ${JSONObject.quote(path)})"
            return js.evaluate(if (plain) "BookDockBookExport.extractPlainText($markup)" else markup)
        }
        ZipFile(source).use { archive ->
            val (opf, spine) = publicationSpine(archive)
            if (format == "txt") {
                destination.bufferedWriter().use { writer ->
                    for (path in spine) {
                        val text = chapter(archive, path, true)
                        if (text.isNotBlank()) {
                            writer.write(text)
                            writer.write("\n\n")
                        }
                    }
                }
                check(destination.length() > 0)
                return
            }
            require(book.format == "txt" && format == "epub")
            val cover = vault.coverFile(book.id).takeIf { book.hasCover && it.isFile }
            val metadata = JSONObject().put("title", book.title).put("authors", JSONArray(book.authors))
                .put("id", book.contentRevision).put("bookmeta", DeviceVaultDatabase.encodeMetadata(book.effectiveMetadata))
            val payload = JSONObject().put("metadata", metadata).put("hasCover", cover != null)
            val xml = js.evaluate("BookDockBookExport.buildEpubMetadata(${JSONObject.quote(payload.toString())})")
            val original = archive.text(opf)
            val range = requireNotNull(Regex("""<metadata\b[^>]*>[\s\S]*?</metadata>""").find(original)).range
            var manifest = original.replaceRange(range, xml)
            if (cover != null) {
                val item = """<item id="cover-image" href="cover.jpg" media-type="image/jpeg" properties="cover-image"/>"""
                manifest = manifest.replace("</manifest>", "$item</manifest>")
            }
            val chapterNames = spine.toSet()
            ZipOutputStream(destination.outputStream().buffered()).use { out ->
                val mime = "application/epub+zip".toByteArray()
                out.putNextEntry(ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mime.size.toLong()
                    crc = CRC32().apply { update(mime) }.value
                })
                out.write(mime)
                for (entry in archive.entries()) {
                    currentCoroutineContext().ensureActive()
                    val name = entry.name
                    if (name == "mimetype" || name == "OEBPS/cover.jpg") continue
                    out.putNextEntry(ZipEntry(name))
                    when {
                        name == opf -> out.write(manifest.toByteArray())
                        rules != null && name in chapterNames -> out.write(chapter(archive, name, false).toByteArray())
                        name == "OEBPS/toc.ncx" -> {
                            val title = book.title.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                            val toc = archive.text(name).replace(Regex("""<docTitle>\s*<text>.*?</text>""")) {
                                "<docTitle><text>$title</text>"
                            }
                            out.write(toc.toByteArray())
                        }
                        else -> archive.getInputStream(entry).use { it.copyChecked(out) }
                    }
                }
                if (cover != null) {
                    out.putNextEntry(ZipEntry("OEBPS/cover.jpg"))
                    cover.inputStream().use { it.copyChecked(out) }
                }
            }
        }
    } finally {
        withContext(NonCancellable + Dispatchers.Main) { engine?.close() }
    }
}
