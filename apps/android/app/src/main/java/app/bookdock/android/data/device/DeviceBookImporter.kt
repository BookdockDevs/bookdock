package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.DeviceBookMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale
import java.util.UUID

sealed class ImportException(message: String) : IOException(message) {
    class UnsupportedFormat : ImportException("unsupported_format")
    class EmptyOrTooLarge : ImportException("empty_or_too_large")
    class ValidationFailed(detail: String) : ImportException(detail)
    class PublishFailed(detail: String) : ImportException(detail)
}

/**
 * Stages a user-selected EPUB or TXT file into `Books/.import-<UUID>/`, validates it (and converts
 * TXT -> EPUB + normalized text + facts) using the shared reader-core.js inside an offscreen
 * WebView, resizes any extracted cover to <= 1600px JPEG, and atomically publishes it via
 * [DeviceVaultDatabase.publish].
 */
class DeviceBookImporter(
    private val context: Context,
    private val vault: DeviceVaultDatabase,
) {
    private val appContext = context.applicationContext

    suspend fun <T> withUploadSource(uri: Uri, limit: Long?, upload: suspend (File, String) -> T): T =
        withContext(Dispatchers.IO) {
            val name = resolveDisplayName(uri)?.substringAfterLast('/')?.substringAfterLast('\\')
                ?: throw ImportException.UnsupportedFormat()
            val format = resolveFormat(name) ?: throw ImportException.UnsupportedFormat()
            val file = File.createTempFile("upload-", ".$format", appContext.cacheDir)
            try {
                copySource(uri, format, file, limit)
                upload(file, name)
            } finally {
                file.delete()
            }
        }

    private suspend fun copySource(uri: Uri, format: String, stagedSource: File, limit: Long? = null): Long = withContext(Dispatchers.IO) {
        stagedSource.parentFile?.mkdirs()
        val maxBytes = minOf(if (format == "txt") MAX_TXT_BYTES else MAX_EPUB_BYTES, limit ?: Long.MAX_VALUE)
        var total = 0L
        val input = appContext.contentResolver.openInputStream(uri)
            ?: throw ImportException.ValidationFailed("source_unreadable")
        input.use { src ->
            FileOutputStream(stagedSource).use { dst ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = src.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) throw ImportException.EmptyOrTooLarge()
                    dst.write(buffer, 0, read)
                }
            }
        }
        if (total <= 0L) throw ImportException.EmptyOrTooLarge()
        total
    }

    suspend fun importUri(uri: Uri, normalizeTitle: Boolean = true): DeviceBook {
        val displayName = resolveDisplayName(uri) ?: "book.epub"
        val format = resolveFormat(displayName) ?: throw ImportException.UnsupportedFormat()
        val bookId = UUID.randomUUID().toString()
        val stageDir = vault.beginImport(bookId)
        val sourceFileName = if (format == "txt") "original.txt" else "book.epub"
        val stagedSource = File(stageDir, sourceFileName)

        try {
            val fileSize = copySource(uri, format, stagedSource)

            return validateAndPublish(
                bookId = bookId,
                displayName = displayName,
                format = format,
                fileSize = fileSize,
                stageDir = stageDir,
                stagedSource = stagedSource,
                normalizeTitle = normalizeTitle,
            )
        } catch (t: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { stageDir.deleteRecursively() }
            throw t
        } finally {
            vault.finishImport(bookId)
        }
    }

    suspend fun importLocalFile(file: File, normalizeTitle: Boolean = true): DeviceBook {
        val displayName = file.name
        val format = resolveFormat(displayName) ?: throw ImportException.UnsupportedFormat()
        val maxBytes = if (format == "txt") MAX_TXT_BYTES else MAX_EPUB_BYTES
        val fileSize = file.length()
        if (fileSize <= 0L || fileSize > maxBytes) throw ImportException.EmptyOrTooLarge()

        val bookId = UUID.randomUUID().toString()
        val stageDir = vault.beginImport(bookId)
        val sourceFileName = if (format == "txt") "original.txt" else "book.epub"
        val stagedSource = File(stageDir, sourceFileName)

        try {
            withContext(Dispatchers.IO) {
                stageDir.mkdirs()
                file.copyTo(stagedSource, overwrite = true)
            }
            return validateAndPublish(
                bookId = bookId,
                displayName = displayName,
                format = format,
                fileSize = fileSize,
                stageDir = stageDir,
                stagedSource = stagedSource,
                normalizeTitle = normalizeTitle,
            )
        } catch (t: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { stageDir.deleteRecursively() }
            throw t
        } finally {
            vault.finishImport(bookId)
        }
    }

    private suspend fun validateAndPublish(
        bookId: String,
        displayName: String,
        format: String,
        fileSize: Long,
        stageDir: File,
        stagedSource: File,
        normalizeTitle: Boolean,
    ): DeviceBook {
        val validationResult = withTimeoutOrNull(VALIDATION_TIMEOUT_MS) {
            runHeadlessValidation(
                stageDir = stageDir,
                stagedSource = stagedSource,
                format = format,
                fileName = displayName,
                normalizeTitle = normalizeTitle,
            )
        } ?: throw ImportException.ValidationFailed("validation_timeout")

        val book = withContext(Dispatchers.IO) {
            val requiredFiles = if (format == "txt") {
                listOf("book.epub", "normalized.txt", "txt.json")
            } else {
                listOf("book.epub")
            }
            for (req in requiredFiles) {
                val f = File(stageDir, req)
                if (!f.exists() || f.length() <= 0L) {
                    throw ImportException.ValidationFailed("missing_artifact_$req")
                }
            }

            // Convert raw embedded cover to <= 1600px JPEG @ 86% quality, matching iOS DeviceLibrary.coverJPEG.
            val rawCover = File(stageDir, "embedded-cover")
            var hasCover = false
            if (rawCover.exists() && rawCover.length() > 0L) {
                hasCover = writeResizedCoverJpeg(rawCover, File(stageDir, "cover.jpg"))
                rawCover.delete()
            }

            val fallbackTitle = displayName.substringBeforeLast('.').ifBlank { displayName }
            val resolvedTitle = validationResult.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val deviceBook = DeviceBook(
                id = bookId,
                title = resolvedTitle,
                authors = validationResult.authors,
                format = format,
                fileName = displayName,
                fileSize = fileSize,
                contentRevision = "initial",
                hasCover = hasCover,
                addedAtMs = System.currentTimeMillis(),
                fileMetadata = validationResult,
            )

            currentCoroutineContext().ensureActive()
            try {
                vault.publish(deviceBook, stageDir)
            } catch (e: IOException) {
                throw ImportException.PublishFailed(e.message ?: "publish_failed")
            }
            deviceBook
        }
        return book
    }

    suspend fun convertTxt(
        bookId: String,
        selection: DeviceTocSelection?,
        apply: Boolean,
    ): List<DeviceTxtChapter> = withContext(Dispatchers.IO) {
        val book = vault.getBook(bookId, includeTrashed = false)
            ?: throw ReadingRuleValidationException.Unavailable("Book not found")
        if (!book.format.equals("txt", ignoreCase = true)) {
            throw ReadingRuleValidationException.InvalidInput("Not a TXT book")
        }
        val baseRevision = book.contentRevision
        val newRevision = UUID.randomUUID().toString()
        val input = vault.originalTxtFile(bookId)
        if (!input.isFile) {
            throw ReadingRuleValidationException.Unavailable("Original TXT missing")
        }
        val stageDir = File(appContext.cacheDir, "retoc-$newRevision")
        stageDir.mkdirs()
        try {
            withTimeout(VALIDATION_TIMEOUT_MS) {
                runHeadlessValidation(
                    stageDir = stageDir,
                    stagedSource = input,
                    format = "txt",
                    fileName = book.fileName,
                    normalizeTitle = false,
                    tocRule = selection,
                    conversionOnly = true,
                    contentRevision = newRevision,
                )
            }
            val factsFile = File(stageDir, "txt.json")
            if (!factsFile.isFile) {
                throw ImportException.ValidationFailed("missing_txt_facts")
            }
            val factsJson = JSONObject(factsFile.readText(Charsets.UTF_8))
            val arr = factsJson.optJSONArray("chapters") ?: JSONArray()
            val chapters = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title")
                    val level = obj.optInt("level", 1).coerceAtLeast(1)
                    val wordCount = if (obj.has("wordCount") && !obj.isNull("wordCount")) obj.optInt("wordCount") else null
                    add(DeviceTxtChapter(title = title, level = level, wordCount = wordCount))
                }
            }
            if (!apply) return@withContext chapters
            currentCoroutineContext().ensureActive()
            val latest = vault.getBook(bookId, includeTrashed = false)
                ?: throw ReadingRuleValidationException.Unavailable("Book removed")
            if (latest.contentRevision != baseRevision) {
                throw ReadingRuleValidationException.Unavailable("Book revision changed")
            }
            val destination = vault.editionDirectory(bookId, newRevision)
            destination.parentFile?.mkdirs()
            if (!stageDir.renameTo(destination)) {
                stageDir.copyRecursively(destination, overwrite = true)
            }
            try {
                vault.updateBook(latest.copy(contentRevision = newRevision))
            } catch (e: Exception) {
                destination.deleteRecursively()
                throw e
            }
            chapters
        } finally {
            stageDir.deleteRecursively()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runHeadlessValidation(
        stageDir: File,
        stagedSource: File,
        format: String,
        fileName: String,
        normalizeTitle: Boolean,
        tocRule: DeviceTocSelection? = null,
        conversionOnly: Boolean = false,
        contentRevision: String? = null,
    ): DeviceBookMetadata {
        val initPayload = JSONObject().apply {
            put("mode", "validate-import")
            put("format", format)
            put("fileName", fileName)
            put("normalizeTitle", normalizeTitle)
            put("localArchiveSize", stagedSource.length())
            if (tocRule != null) put("tocRule", tocRule.toJson())
            if (conversionOnly) put("conversionOnly", true)
            if (contentRevision != null) put("contentRevision", contentRevision)
        }
        return runHeadlessShell(stageDir, stagedSource, initPayload) { metadata ->
            metadata?.let(::decodeDeviceBookMetadata) ?: DeviceBookMetadata()
        }
    }

    /**
     * Word-count-only headless pass over an installed EPUB (shell `wordCountOnly` mode):
     * mirrors iOS `cacheEpubWordCount` and skips markup validation entirely.
     */
    suspend fun computeEpubWordCount(epubFile: File): Int? {
        val stageDir = File(appContext.cacheDir, "wordcount-${UUID.randomUUID()}")
        stageDir.mkdirs()
        return try {
            val initPayload = JSONObject().apply {
                put("mode", "validate-import")
                put("format", "epub")
                put("fileName", "book.epub")
                put("normalizeTitle", false)
                put("localArchiveSize", epubFile.length())
                put("wordCountOnly", true)
            }
            withTimeoutOrNull(VALIDATION_TIMEOUT_MS) {
                runHeadlessShell(stageDir, epubFile, initPayload) { metadata ->
                    metadata?.optInt("wordCount", -1)?.takeIf { it >= 0 }
                }
            }
        } finally {
            stageDir.deleteRecursively()
        }
    }

    private suspend fun <T> runHeadlessShell(
        stageDir: File,
        stagedSource: File,
        initPayload: JSONObject,
        parseValidated: (JSONObject?) -> T,
    ): T {
        val deferred = CompletableDeferred<T>()
        var webView: WebView? = null

        return try {
            withContext(Dispatchers.Main) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    deferred.completeExceptionally(ImportException.ValidationFailed("webview_unsupported"))
                    return@withContext
                }
                val wv = WebView(appContext)
                webView = wv
                wv.layoutParams = ViewGroup.LayoutParams(400, 700)
                wv.measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(400, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(700, android.view.View.MeasureSpec.EXACTLY),
                )
                wv.layout(0, 0, 400, 700)
                wv.settings.javaScriptEnabled = true
                wv.settings.allowFileAccess = false
                wv.settings.allowContentAccess = false

                val assets = WebViewAssetLoader.Builder()
                    .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
                    .build()

                val mime = if (initPayload.optString("format") == "txt") "text/plain; charset=utf-8" else "application/epub+zip"
                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse {
                        val uri = request.url
                        if (uri.scheme == "https" && uri.host == HOST) {
                            when (uri.path) {
                                "/publication" -> {
                                    return WebResourceResponse(
                                        mime,
                                        null,
                                        200,
                                        "OK",
                                        mapOf(
                                            "Cache-Control" to "no-store",
                                            "Content-Length" to stagedSource.length().toString(),
                                        ),
                                        FileInputStream(stagedSource),
                                    )
                                }
                                "/publication-range" -> {
                                    val offset = uri.getQueryParameter("offset")?.toLongOrNull() ?: 0L
                                    val length = uri.getQueryParameter("length")?.toIntOrNull()?.coerceIn(1, 1024 * 1024) ?: 0
                                    val bytes = readRange(stagedSource, offset, length)
                                    return WebResourceResponse(
                                        "application/octet-stream",
                                        null,
                                        200,
                                        "OK",
                                        mapOf(
                                            "Cache-Control" to "no-store",
                                            "Content-Length" to bytes.size.toString(),
                                        ),
                                        bytes.inputStream(),
                                    )
                                }
                            }
                        }
                        return assets.shouldInterceptRequest(uri)
                            ?: WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.isForMainFrame || request.url.scheme !in setOf("blob", "about")

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) {
                            deferred.completeExceptionally(ImportException.ValidationFailed(error.description.toString()))
                        }
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        if (request.isForMainFrame) {
                            deferred.completeExceptionally(ImportException.ValidationFailed("reader_http_${response.statusCode}"))
                        }
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        deferred.completeExceptionally(ImportException.ValidationFailed("render_process_gone"))
                        return true
                    }
                }

                WebViewCompat.addWebMessageListener(wv, "bookdockHost", setOf(ORIGIN)) { _, message, sourceOrigin, isMainFrame, reply ->
                    if (!isMainFrame || sourceOrigin != ORIGIN_URI || deferred.isCompleted) return@addWebMessageListener
                    val data = try {
                        JSONObject(message.data ?: return@addWebMessageListener)
                    } catch (_: Exception) {
                        return@addWebMessageListener
                    }
                    when (data.optString("type")) {
                        "start" -> {
                            reply.postMessage(initPayload.toString())
                        }
                        "chunk" -> {
                            val kind = data.optString("kind")
                            val offset = data.optLong("offset", 0L)
                            val b64 = data.optString("base64")
                            val targetName = when (kind) {
                                "epub" -> "book.epub"
                                "text" -> "normalized.txt"
                                "facts" -> "txt.json"
                                "cover" -> "embedded-cover"
                                else -> null
                            }
                            if (targetName != null && b64.isNotEmpty()) {
                                try {
                                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                                    val outFile = File(stageDir, targetName)
                                    RandomAccessFile(outFile, "rw").use { raf ->
                                        if (offset == 0L) raf.setLength(0L)
                                        raf.seek(offset)
                                        raf.write(bytes)
                                    }
                                } catch (e: Exception) {
                                    deferred.completeExceptionally(ImportException.ValidationFailed(e.message ?: "chunk_write_failed"))
                                }
                            }
                        }
                        "validated" -> {
                            deferred.complete(parseValidated(data.optJSONObject("metadata")))
                        }
                        "error" -> {
                            val reason = data.optString("reason", "validation_failed")
                            deferred.completeExceptionally(ImportException.ValidationFailed(reason))
                        }
                    }
                }

                wv.loadUrl("$ORIGIN/assets/reader/index.html")
            }

            deferred.await()
        } finally {
            deferred.cancel()
            withContext(NonCancellable + Dispatchers.Main) {
                webView?.destroy()
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun resolveFormat(fileName: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "epub" -> "epub"
            "txt" -> "txt"
            else -> null
        }
    }

    private fun writeResizedCoverJpeg(source: File, destination: File): Boolean {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDim / sampleSize > MAX_COVER_PIXEL_SIZE * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeFile(source.absolutePath, decodeOpts) ?: return false
            val scaled = if (maxOf(decoded.width, decoded.height) > MAX_COVER_PIXEL_SIZE) {
                val scale = MAX_COVER_PIXEL_SIZE.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }
            FileOutputStream(destination).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
            scaled.recycle()
            destination.exists() && destination.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    private fun readRange(file: File, offset: Long, length: Int): ByteArray {
        val fileLen = file.length()
        if (offset < 0 || offset >= fileLen || length <= 0) return ByteArray(0)
        val toRead = minOf(length.toLong(), fileLen - offset).toInt()
        val buf = ByteArray(toRead)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(offset)
            raf.readFully(buf)
        }
        return buf
    }

    companion object {
        private const val HOST = "appassets.androidplatform.net"
        private const val ORIGIN = "https://$HOST"
        private val ORIGIN_URI = ORIGIN.toUri()
        const val MAX_EPUB_BYTES = 512L * 1024L * 1024L
        const val MAX_TXT_BYTES = 64L * 1024L * 1024L
        private const val MAX_COVER_PIXEL_SIZE = 1600
        private const val VALIDATION_TIMEOUT_MS = 180_000L
    }
}
