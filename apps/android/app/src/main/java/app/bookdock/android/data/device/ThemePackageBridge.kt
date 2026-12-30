package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.PublicationEntryBytes
import app.bookdock.android.model.ReaderResourceKey
import app.bookdock.android.model.ReaderThemeLibraryHelper
import app.bookdock.android.model.ReaderThemeResourceScope
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ThemeLibraryConflictException
import app.bookdock.android.model.ThemeResourceInvalidException
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

class ThemePackageException(message: String) : IOException(message)

/**
 * Pure validation helper for `ThemePackageBridge` messages, mirroring iOS
 * `ThemePackageBridge.userContentController` bounds and filename allowlists.
 */
object ThemePackageProtocol {
    const val MAX_CHUNK_BASE64_LENGTH = 350_000
    const val MAX_ASSET_BYTES = 20L * 1024L * 1024L
    const val MAX_PACKAGE_BYTES = 256L * 1024L * 1024L
    const val MAX_TOTAL_STAGE_BYTES = 512L * 1024L * 1024L
    const val MAX_LEGADO_ENTRY_BYTES = 64L * 1024L * 1024L

    private val HASH_NAME_REGEX = Regex("^hash-[0-9]{1,6}$")
    private val DEVICE_ASSET_REGEX = Regex("^device-[a-f0-9]{64}$")
    private val LEGADO_ENTRIES = setOf("bookshelf.json", "bookmark.json", "readRecord.json")

    fun allowedChunkLimit(name: String, isExport: Boolean, isLegado: Boolean): Long? = when {
        isLegado && name in LEGADO_ENTRIES -> MAX_LEGADO_ENTRY_BYTES
        !isLegado && HASH_NAME_REGEX.matches(name) -> MAX_ASSET_BYTES
        !isLegado && isExport && name == "package.zip" -> MAX_PACKAGE_BYTES
        !isLegado && !isExport && DEVICE_ASSET_REGEX.matches(name) -> MAX_ASSET_BYTES
        else -> null
    }

    fun isValidDeviceAssetName(name: String): Boolean = DEVICE_ASSET_REGEX.matches(name)

    fun isValidHashName(name: String): Boolean = HASH_NAME_REGEX.matches(name)

    fun exportFilename(keys: Set<ReaderResourceKey>?): String {
        val scopes = keys?.map { it.scope }?.toSet().orEmpty()
        val source = when {
            scopes.size > 1 -> "mixed"
            scopes.isNotEmpty() -> scopes.first().rawValue
            else -> "device"
        }
        return "bookdock-$source-themes.zip"
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * Offscreen WebView bridge executing the bundled `native-theme-package.js` ZIP pack/unpack
 * engine without modifying the iOS `window.webkit.messageHandlers.themePackage` contract.
 */
object ThemePackageBridge {
    private const val HOST = "bookdock-themes.androidplatform.net"
    private const val ORIGIN = "https://$HOST"
    private val ORIGIN_URI = ORIGIN.toUri()
    private const val TIMEOUT_MS = 120_000L

    suspend fun readLegado(
        context: Context,
        zipFile: File,
        domainBridge: NativeDomainBridge,
    ): DeviceHistoryImport.Preview {
        val stage = createStageDir(context)
        try {
            withContext(Dispatchers.IO) {
                val size = zipFile.length()
                if (!zipFile.isFile || size !in 1L..ThemePackageProtocol.MAX_LEGADO_ENTRY_BYTES) {
                    throw ThemePackageException("Legado backup exceeds 64 MB limit or is empty")
                }
            }
            runBridge(
                context = context,
                stage = stage,
                operation = "legado",
                inputFile = zipFile,
                libraryRaw = null,
                selection = null,
                assetIds = emptyList(),
                loadAsset = { null },
            )
            val args = withContext(Dispatchers.IO) {
                listOf("bookshelf.json", "bookmark.json", "readRecord.json").map { name ->
                    val f = File(stage, name)
                    if (!f.isFile) return@map "[]"
                    if (f.length() > ThemePackageProtocol.MAX_LEGADO_ENTRY_BYTES) {
                        throw ThemePackageException("Legado entry exceeds 64 MB limit: $name")
                    }
                    f.readText(Charsets.UTF_8)
                }
            }
            val previewJson = domainBridge.legadoPreview(args[0], args[1], args[2])
            return DeviceHistoryImport.buildLegadoPreview(previewJson)
        } finally {
            stage.deleteRecursively()
        }
    }

    suspend fun importPackage(
        context: Context,
        uri: Uri,
        store: ReadingResourcesStore,
        normalizeLegacy: ((String) -> String)? = null,
    ) {
        val stage = createStageDir(context)
        try {
            val inputZip = File(stage, "input.zip")
            withContext(Dispatchers.IO) {
                var total = 0L
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(inputZip).buffered().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > ThemePackageProtocol.MAX_PACKAGE_BYTES) {
                                throw ThemePackageException("Theme package exceeds 256 MB limit")
                            }
                            output.write(buf, 0, read)
                        }
                    }
                } ?: throw ThemePackageException("Theme package unavailable")
                if (total <= 0L) throw ThemePackageException("Theme package is empty")
            }

            val baselineRaw = store.deviceThemes()
            val runResult = runBridge(
                context = context,
                stage = stage,
                operation = "import",
                inputFile = inputZip,
                libraryRaw = baselineRaw,
                selection = null,
                assetIds = emptyList(),
                loadAsset = { null },
            )
            val mergedRaw = runResult.libraryRaw ?: throw ThemeResourceInvalidException("Missing imported theme library")
            if (store.deviceThemes() != baselineRaw) {
                throw ThemeLibraryConflictException("Device themes modified during import")
            }
            val addedFiles = mutableListOf<File>()
            try {
                withContext(Dispatchers.IO) {
                    store.directory.mkdirs()
                    for (id in runResult.writtenAssetIds) {
                        val src = File(stage, id)
                        if (!src.isFile) continue
                        val dst = File(store.directory, id)
                        if (!dst.exists()) {
                            if (!src.renameTo(dst)) {
                                src.copyTo(dst, overwrite = true)
                                src.delete()
                            }
                            addedFiles.add(dst)
                        }
                    }
                    store.editDeviceThemes {
                        ReaderThemeLibraryHelper.themeLibraryObject(mergedRaw, normalizeLegacy)
                    }
                }
            } catch (e: Exception) {
                addedFiles.forEach { it.delete() }
                throw e
            }
        } finally {
            stage.deleteRecursively()
        }
    }

    suspend fun exportPackage(
        context: Context,
        store: ReadingResourcesStore,
        keys: Set<ReaderResourceKey>?,
        raw: String? = null,
        server: BookDockServer? = null,
        expectedAccount: ServerAccount? = null,
        normalizeLegacy: ((String) -> String)? = null,
    ): Pair<File, String> {
        val stage = createStageDir(context)
        try {
            val selectedAssets = LinkedHashMap<String, PublicationEntryBytes>()
            val selectionMap: Map<String, List<String>>?
            val assetIds: List<String>

            if (keys != null) {
                if (keys.isEmpty()) throw ThemeResourceInvalidException("Empty export selection")
                val grouped = keys.groupBy({ it.kind }, { it.id })
                selectionMap = grouped
                val library = ReaderThemeLibraryHelper.themeLibraryObject(raw, normalizeLegacy)
                val palettes = grouped["palettes"].orEmpty().toMutableSet()
                val styles = grouped["css"].orEmpty().toMutableSet()
                val themes = grouped["themes"].orEmpty().toSet()
                val themeArr = library.optJSONArray("themes") ?: JSONArray()
                for (i in 0 until themeArr.length()) {
                    val t = themeArr.optJSONObject(i) ?: continue
                    if (t.optString("id") !in themes) continue
                    val cards = t.optJSONObject("cards") ?: continue
                    if (!cards.isNull("paletteId")) cards.optString("paletteId").takeIf { it.isNotBlank() }?.let(palettes::add)
                    if (!cards.isNull("cssId")) cards.optString("cssId").takeIf { it.isNotBlank() }?.let(styles::add)
                }
                val neededIds = linkedSetOf<String>()
                val palArr = library.optJSONArray("palettes") ?: JSONArray()
                for (i in 0 until palArr.length()) {
                    val p = palArr.optJSONObject(i) ?: continue
                    if (p.optString("id") !in palettes) continue
                    if (!p.isNull("wallpaperAssetId")) p.optString("wallpaperAssetId").takeIf { it.isNotBlank() }?.let(neededIds::add)
                }
                val cssArr = library.optJSONArray("css") ?: JSONArray()
                for (i in 0 until cssArr.length()) {
                    val c = cssArr.optJSONObject(i) ?: continue
                    if (c.optString("id") !in styles) continue
                    val assets = c.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        assets.optJSONObject(j)?.optString("id")?.takeIf { it.isNotBlank() }?.let(neededIds::add)
                    }
                }
                var remaining = ThemePackageProtocol.MAX_PACKAGE_BYTES
                for (id in neededIds) {
                    val resource: PublicationEntryBytes = if (server != null && !id.startsWith("device-")) {
                        if (expectedAccount == null || server.account != expectedAccount) {
                            throw ThemePackageException("Account changed during export")
                        }
                        server.readerThemeResource("image", id)
                    } else {
                        withContext(Dispatchers.IO) {
                            val (mime, bytes) = store.readThemeImage(id)
                                ?: throw ThemePackageException("Missing theme image: $id")
                            PublicationEntryBytes(mime, bytes)
                        }
                    }
                    remaining -= resource.bytes.size.toLong()
                    if (remaining < 0L) throw ThemePackageException("Export package exceeds 256 MB limit")
                    selectedAssets[id] = resource
                }
                assetIds = selectedAssets.keys.toList()
            } else {
                selectionMap = null
                assetIds = withContext(Dispatchers.IO) { store.listDeviceThemeImageIds() }
            }

            runBridge(
                context = context,
                stage = stage,
                operation = "export",
                inputFile = null,
                libraryRaw = if (keys != null) raw else store.deviceThemes(),
                selection = selectionMap,
                assetIds = assetIds,
                loadAsset = { id ->
                    if (selectionMap != null) {
                        selectedAssets[id]
                    } else {
                        store.readThemeImage(id)?.let { (mime, bytes) -> PublicationEntryBytes(mime, bytes) }
                    }
                },
            )
            if (expectedAccount != null && server?.account != expectedAccount) {
                throw ThemePackageException("Account changed during export")
            }
            val zipFile = File(stage, "package.zip")
            if (!zipFile.isFile || zipFile.length() <= 0L) {
                throw ThemePackageException("Failed to build theme package archive")
            }
            val filename = ThemePackageProtocol.exportFilename(keys)
            val dest = withContext(Dispatchers.IO) {
                store.createThemeExportFile(filename).also { target ->
                    zipFile.copyTo(target, overwrite = true)
                }
            }
            return dest to filename
        } finally {
            stage.deleteRecursively()
        }
    }

    private data class BridgeResult(
        val libraryRaw: String?,
        val writtenAssetIds: Set<String>,
    )

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runBridge(
        context: Context,
        stage: File,
        operation: String,
        inputFile: File?,
        libraryRaw: String?,
        selection: Map<String, List<String>>?,
        assetIds: List<String>,
        loadAsset: (String) -> PublicationEntryBytes?,
    ): BridgeResult {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            throw ThemePackageException("WebView message listener unavailable")
        }
        val deferred = CompletableDeferred<BridgeResult>()
        val writtenBytes = ConcurrentHashMap<String, Long>()
        val isExport = operation == "export"
        val isLegado = operation == "legado"
        val appContext = context.applicationContext
        var webView: WebView? = null
        val ioExecutor = Executors.newSingleThreadExecutor()

        val indexHtml = buildIndexHtml(operation, libraryRaw, selection, assetIds)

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
                    if (uri.scheme == "https" && uri.host == HOST && request.method.equals("GET", ignoreCase = true)) {
                        when (val path = uri.path.orEmpty()) {
                            "/index.html" -> {
                                val bytes = indexHtml.toByteArray(StandardCharsets.UTF_8)
                                return WebResourceResponse(
                                    "text/html",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    mapOf("Content-Length" to bytes.size.toString(), "Access-Control-Allow-Origin" to "*"),
                                    ByteArrayInputStream(bytes),
                                )
                            }
                            "/native-theme-package.js" -> {
                                val bytes = runCatching {
                                    appContext.assets.open("reader/native-theme-package.js").use { it.readBytes() }
                                }.getOrNull() ?: return notFound()
                                return WebResourceResponse(
                                    "text/javascript",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    mapOf("Content-Length" to bytes.size.toString(), "Access-Control-Allow-Origin" to "*"),
                                    ByteArrayInputStream(bytes),
                                )
                            }
                            "/input" -> {
                                val file = inputFile ?: return notFound()
                                return runCatching {
                                    WebResourceResponse(
                                        "application/zip",
                                        null,
                                        200,
                                        "OK",
                                        mapOf("Content-Length" to file.length().toString(), "Access-Control-Allow-Origin" to "*"),
                                        file.inputStream().buffered(),
                                    )
                                }.getOrElse { notFound() }
                            }
                            else -> if (path.startsWith("/asset/") && isExport) {
                                val id = Uri.decode(path.removePrefix("/asset/"))
                                val resource = loadAsset(id) ?: return notFound()
                                return WebResourceResponse(
                                    resource.mime,
                                    null,
                                    200,
                                    "OK",
                                    mapOf(
                                        "Content-Length" to resource.bytes.size.toString(),
                                        "Access-Control-Allow-Origin" to "*",
                                    ),
                                    ByteArrayInputStream(resource.bytes),
                                )
                            }
                        }
                    }
                    return notFound()
                }

                override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) {
                        deferred.completeExceptionally(ThemePackageException(error.description?.toString() ?: "Load error"))
                    }
                }

                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                    deferred.completeExceptionally(ThemePackageException("Theme package renderer terminated"))
                    return true
                }
            }

            WebViewCompat.addWebMessageListener(view, "bookdockThemePkgHost", setOf(ORIGIN)) {
                    _, message, sourceOrigin, isMainFrame, _ ->
                if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                val msg = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                    ?: return@addWebMessageListener
                val seq = msg.optLong("seq", -1L)
                val body = msg.optJSONObject("body") ?: return@addWebMessageListener
                val action = body.optString("type")

                fun resolveJs(valueJson: String) {
                    view.post {
                        view.evaluateJavascript("window.__bdThemePkgResolve($seq, $valueJson)", null)
                    }
                }

                fun rejectJs(err: String) {
                    val escaped = JSONObject.quote(err)
                    view.post {
                        view.evaluateJavascript("window.__bdThemePkgReject($seq, $escaped)", null)
                    }
                }

                ioExecutor.execute {
                    try {
                        when (action) {
                            "chunk" -> {
                                val name = body.optString("name")
                                val start = body.optLong("offset", -1L)
                                val b64 = body.optString("bytes")
                                if (b64.length > ThemePackageProtocol.MAX_CHUNK_BASE64_LENGTH) {
                                    throw ThemePackageException("Chunk exceeds size limit")
                                }
                                val current = writtenBytes[name] ?: 0L
                                if (start != current) throw ThemePackageException("Unexpected chunk offset")
                                val limit = ThemePackageProtocol.allowedChunkLimit(name, isExport, isLegado = isLegado)
                                    ?: throw ThemePackageException("Disallowed package entry: $name")
                                val chunk = Base64.getDecoder().decode(b64)
                                if (chunk.isEmpty()) throw ThemePackageException("Empty chunk")
                                if (start + chunk.size > limit) throw ThemePackageException("Entry exceeds size limit")
                                val file = File(stage, name)
                                FileOutputStream(file, start > 0L).use { it.write(chunk) }
                                writtenBytes[name] = start + chunk.size
                                val total = writtenBytes.values.sum()
                                if (total > ThemePackageProtocol.MAX_TOTAL_STAGE_BYTES) {
                                    throw ThemePackageException("Staged theme package exceeds 512 MB limit")
                                }
                                resolveJs("true")
                            }
                            "hash" -> {
                                val name = body.optString("name")
                                if (!ThemePackageProtocol.isValidHashName(name) || !writtenBytes.containsKey(name)) {
                                    throw ThemePackageException("Invalid hash target")
                                }
                                val file = File(stage, name)
                                val digest = ThemePackageProtocol.sha256Hex(file)
                                file.delete()
                                writtenBytes.remove(name)
                                resolveJs(JSONObject.quote(digest))
                            }
                            "done" -> {
                                val lib = if (body.has("library") && !body.isNull("library")) {
                                    body.optString("library").takeIf { it.isNotBlank() }
                                } else {
                                    null
                                }
                                val assetsOut = writtenBytes.keys.filter { ThemePackageProtocol.isValidDeviceAssetName(it) }.toSet()
                                resolveJs("true")
                                deferred.complete(BridgeResult(libraryRaw = lib, writtenAssetIds = assetsOut))
                            }
                            "error" -> {
                                val msgText = body.optString("message").ifBlank { "Theme package failed" }
                                resolveJs("true")
                                deferred.completeExceptionally(ThemePackageException(msgText))
                            }
                            else -> throw ThemePackageException("Unknown theme package action: $action")
                        }
                    } catch (e: Exception) {
                        rejectJs(e.message ?: "Cannot process resource package")
                        deferred.completeExceptionally(e)
                    }
                }
            }

            view.loadUrl("$ORIGIN/index.html")
        }

        return try {
            withTimeout(TIMEOUT_MS) { deferred.await() }
        } finally {
            ioExecutor.shutdownNow()
            withContext(NonCancellable + Dispatchers.Main) {
                webView?.apply {
                    stopLoading()
                    destroy()
                }
                webView = null
            }
        }
    }

    private fun buildIndexHtml(
        operation: String,
        libraryRaw: String?,
        selection: Map<String, List<String>>?,
        assetIds: List<String>,
    ): String {
        val request = JSONObject().apply {
            put("operation", operation)
            put("assets", JSONArray(assetIds))
            if (selection != null) {
                val selObj = JSONObject()
                selection.forEach { (k, v) -> selObj.put(k, JSONArray(v)) }
                put("selection", selObj)
            } else {
                put("selection", JSONObject.NULL)
            }
            put("library", libraryRaw ?: JSONObject.NULL)
        }
        val safeReq = request.toString().replace("<", "\\u003c")
        // Promise adapter shimming `window.webkit.messageHandlers.themePackage.postMessage`
        // so the shared `native-theme-package.js` bundle works unchanged on both iOS and Android.
        return """
            <!doctype html>
            <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self' 'unsafe-inline'; img-src blob:">
            <script>
            (() => {
              let nextSeq = 0;
              const pending = new Map();
              window.__bdThemePkgResolve = (seq, value) => {
                const entry = pending.get(seq);
                if (!entry) return;
                pending.delete(seq);
                entry.resolve(value);
              };
              window.__bdThemePkgReject = (seq, message) => {
                const entry = pending.get(seq);
                if (!entry) return;
                pending.delete(seq);
                entry.reject(new Error(message || 'Theme package error'));
              };
              window.webkit = {
                messageHandlers: {
                  themePackage: {
                    postMessage(body) {
                      return new Promise((resolve, reject) => {
                        const seq = ++nextSeq;
                        pending.set(seq, { resolve, reject });
                        bookdockThemePkgHost.postMessage(JSON.stringify({ seq, body }));
                      });
                    }
                  }
                }
              };
            })();
            </script>
            <script src="native-theme-package.js"></script>
            <script>BookDockThemePackage.run($safeReq)</script>
        """.trimIndent()
    }

    private fun createStageDir(context: Context): File =
        File(context.cacheDir, "theme-pkg-${UUID.randomUUID()}").apply { mkdirs() }

    private fun notFound(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
}
