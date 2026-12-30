package app.bookdock.android.data.device

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.text.font.FontFamily
import app.bookdock.android.model.BuiltinReadingFont
import app.bookdock.android.model.ServerAccount
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class AccountReadingResourceRef(
    val instance: String,
    val userId: String,
    val id: String,
) {
    fun matches(account: ServerAccount): Boolean =
        instance == account.instanceUrl && userId == account.userId

    fun toJson(): JSONObject = JSONObject()
        .put("instance", instance)
        .put("userId", userId)
        .put("id", id)

    companion object {
        fun fromJson(obj: JSONObject?): AccountReadingResourceRef? {
            if (obj == null) return null
            val instance = obj.optString("instance").takeIf { it.isNotBlank() } ?: return null
            val userId = obj.optString("userId").takeIf { it.isNotBlank() } ?: return null
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            return AccountReadingResourceRef(instance = instance, userId = userId, id = id)
        }
    }
}

data class DeviceReadingFont(
    val id: String,
    val name: String,
    val filename: String,
    val mime: String,
    val accountResource: AccountReadingResourceRef? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("filename", filename)
        .put("mime", mime)
        .apply {
            if (accountResource != null) put("accountResource", accountResource.toJson())
        }

    companion object {
        fun fromJson(obj: JSONObject): DeviceReadingFont? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name").takeIf { it.isNotBlank() } ?: id
            val filename = obj.optString("filename").takeIf { it.isNotBlank() } ?: "$id.ttf"
            val mime = obj.optString("mime").takeIf { it.isNotBlank() } ?: "font/ttf"
            return DeviceReadingFont(
                id = id,
                name = name,
                filename = filename,
                mime = mime,
                accountResource = AccountReadingResourceRef.fromJson(obj.optJSONObject("accountResource")),
            )
        }
    }
}

sealed class FontImportException(message: String) : IOException(message) {
    class TooLarge : FontImportException("Font exceeds 100 MB limit")
    class UnsupportedFormat : FontImportException("Unsupported font format")
    class InvalidFile(cause: Throwable? = null) : FontImportException(cause?.message ?: "Invalid font file")
}

/**
 * Device-local reading font storage and built-in font downloader,
 * mirroring iOS `ReadingResources` and `BuiltinReadingFont` (`ReadingResources.swift`).
 */
class ReadingResourcesStore(context: Context) {
    private val appContext = context.applicationContext
    val directory: File = File(appContext.filesDir, "ReadingResources")
    private val fontsFile: File = File(directory, "fonts.json")
    private val themesFile: File = File(directory, "themes.json")
    private val builtinDirectory: File = File(directory, "BuiltinFonts")
    private val exportCacheDir: File = File(appContext.cacheDir, "font-exports")
    val themeExportCacheDir: File = File(appContext.cacheDir, "theme-exports")

    private val lock = Any()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var cachedBuiltinCatalog: List<BuiltinReadingFont>? = null

    fun builtinCatalog(): List<BuiltinReadingFont> {
        cachedBuiltinCatalog?.let { return it }
        val raw = runCatching {
            appContext.assets.open("reader/builtin-font-downloads.json").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return emptyList()
        return BuiltinReadingFont.listFromJson(raw).also { cachedBuiltinCatalog = it }
    }

    fun builtinFontFile(font: BuiltinReadingFont): File =
        File(File(builtinDirectory, font.id), sha256Hex(font.url))

    fun isBuiltinDownloaded(font: BuiltinReadingFont): Boolean =
        builtinFontFile(font).let { it.isFile && it.length() > 4 }

    suspend fun downloadBuiltinFont(
        font: BuiltinReadingFont,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val target = builtinFontFile(font)
        if (target.isFile && target.length() > 4) {
            onProgress(1f)
            return@withContext target
        }
        target.parentFile?.mkdirs()
        val temp = File.createTempFile("bdfont-", ".part", target.parentFile)
        val fallbackExpectedBytes = (font.approximatelyMB.coerceAtLeast(1) * 1024L * 1024L).toFloat()
        try {
            val request = Request.Builder().url(font.url).get().build()
            val call = httpClient.newCall(request)
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IOException("Empty response")
                    val totalExpected = body.contentLength().takeIf { it > 0 }?.toFloat() ?: fallbackExpectedBytes
                    var written = 0L
                    var lastReported = -1f
                    val buffer = ByteArray(16 * 1024)
                    body.byteStream().use { input ->
                        temp.outputStream().buffered().use { output ->
                            while (true) {
                                if (kotlinx.coroutines.currentCoroutineContext().let { ctx ->
                                        ctx[kotlinx.coroutines.Job]?.isCancelled == true
                                    }
                                ) {
                                    throw CancellationException("Download cancelled")
                                }
                                val read = input.read(buffer)
                                if (read < 0) break
                                written += read
                                if (written > MAX_FONT_BYTES) {
                                    throw FontImportException.TooLarge()
                                }
                                output.write(buffer, 0, read)
                                val progress = (written / totalExpected).coerceIn(0f, 0.99f)
                                if (progress - lastReported >= 0.02f) {
                                    lastReported = progress
                                    onProgress(progress)
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                call.cancel()
                throw e
            }
            if (temp.length() <= 4) throw FontImportException.InvalidFile()
            val header = ByteArray(4)
            temp.inputStream().use { it.read(header) }
            if (detectMimeFromHeader(header) == null) throw FontImportException.UnsupportedFormat()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            onProgress(1f)
            target
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    fun removeBuiltinDownload(font: BuiltinReadingFont) {
        val file = builtinFontFile(font)
        if (file.exists()) file.delete()
        FontPreviewRegistry.evictFull(font.id)
    }

    fun fontEntries(): List<DeviceReadingFont> = synchronized(lock) {
        if (!fontsFile.isFile) return emptyList()
        runCatching {
            val arr = JSONArray(fontsFile.readText(StandardCharsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    DeviceReadingFont.fromJson(obj)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun deviceFonts(): List<DeviceReadingFont> =
        fontEntries().filter { it.accountResource == null }

    fun fontFile(id: String): File = File(directory, id)

    fun resolveLocalFontFile(id: String): Pair<String, File>? {
        if (!FONT_ID_REGEX.matches(id)) return null
        val builtin = builtinCatalog().firstOrNull { it.id == id }
        if (builtin != null) {
            val file = builtinFontFile(builtin)
            return if (file.isFile) builtin.mime to file else null
        }
        val entry = fontEntries().firstOrNull { it.id == id } ?: return null
        val file = fontFile(entry.id)
        return if (file.isFile) entry.mime to file else null
    }

    fun readFontResource(id: String): Pair<String, ByteArray>? {
        val (mime, file) = resolveLocalFontFile(id) ?: return null
        return runCatching { mime to file.readBytes() }.getOrNull()
    }

    fun readUploadedFont(account: ServerAccount, serverFontId: String): Pair<String, ByteArray>? {
        val entry = fontEntries().firstOrNull {
            it.accountResource?.id == serverFontId && it.accountResource.matches(account)
        } ?: return null
        val file = fontFile(entry.id)
        if (!file.isFile) return null
        return runCatching { entry.mime to file.readBytes() }.getOrNull()
    }

    // --- Device theme library & local images (mirroring iOS ReadingResources.swift) ---

    fun deviceThemes(): String? = synchronized(lock) {
        if (!themesFile.isFile) return null
        runCatching { themesFile.readText(StandardCharsets.UTF_8) }.getOrNull()
    }

    fun editDeviceThemes(
        normalizeLegacy: ((String) -> String)? = null,
        edit: (org.json.JSONObject) -> org.json.JSONObject,
    ): String = synchronized(lock) {
        val currentRaw = if (themesFile.isFile) {
            runCatching { themesFile.readText(StandardCharsets.UTF_8) }.getOrNull()
        } else {
            null
        }
        val library = app.bookdock.android.model.ReaderThemeLibraryHelper.themeLibraryObject(
            currentRaw,
            normalizeLegacy,
        )
        val updated = edit(library)
        val serialized = updated.toString()
        val bytes = serialized.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size.toLong() > app.bookdock.android.model.ReaderThemeLibraryHelper.MAX_THEME_LIBRARY_BYTES) {
            throw IOException("Theme library exceeds 32 MB limit")
        }
        directory.mkdirs()
        val temp = File.createTempFile("themes-", ".tmp", directory)
        try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(themesFile)) {
                temp.copyTo(themesFile, overwrite = true)
                temp.delete()
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
        serialized
    }

    fun listDeviceThemeImageIds(): List<String> = synchronized(lock) {
        directory.listFiles()
            ?.mapNotNull { file ->
                file.name.takeIf { file.isFile && ThemePackageProtocol.isValidDeviceAssetName(it) }
            }
            ?.sorted()
            .orEmpty()
    }

    fun saveThemeImage(id: String, bytes: ByteArray) {
        if (!SAFE_RESOURCE_ID_REGEX.matches(id)) throw IOException("Invalid theme image id")
        if (bytes.size.toLong() > ThemePackageProtocol.MAX_ASSET_BYTES) {
            throw IOException("Theme image exceeds 20 MB limit")
        }
        synchronized(lock) {
            directory.mkdirs()
            val destination = File(directory, id)
            val temp = File.createTempFile("img-", ".tmp", directory)
            try {
                temp.writeBytes(bytes)
                if (!temp.renameTo(destination)) {
                    temp.copyTo(destination, overwrite = true)
                    temp.delete()
                }
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
    }

    fun readThemeImage(id: String): Pair<String, ByteArray>? {
        if (!SAFE_RESOURCE_ID_REGEX.matches(id) || !id.startsWith("device-")) return null
        val file = File(directory, id)
        if (!file.isFile || file.length() <= 0L || file.length() > ThemePackageProtocol.MAX_ASSET_BYTES) return null
        return runCatching {
            val bytes = file.readBytes()
            val mime = detectImageMime(bytes) ?: return null
            mime to bytes
        }.getOrNull()
    }

    fun prepareThemeImage(
        rawBytes: ByteArray,
        displayName: String,
        scope: app.bookdock.android.model.ReaderThemeResourceScope,
    ): app.bookdock.android.model.ReaderImageRef {
        if (rawBytes.isEmpty()) throw IOException("Image file is empty")
        if (rawBytes.size.toLong() > ThemePackageProtocol.MAX_ASSET_BYTES) {
            throw IOException("Image exceeds 20 MB limit")
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Invalid image file")
        }
        if (maxOf(bounds.outWidth, bounds.outHeight) > MAX_IMAGE_DIMENSION_PX) {
            throw IOException("Image dimensions exceed 8192 px limit")
        }
        val detectedMime = detectImageMime(rawBytes)
        val finalBytes: ByteArray
        val finalMime: String
        val suffix: String
        if (detectedMime in setOf("image/jpeg", "image/png", "image/webp")) {
            finalBytes = rawBytes
            finalMime = detectedMime!!
            suffix = when (finalMime) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                else -> "jpg"
            }
        } else {
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                ?: throw IOException("Unsupported image format")
            val out = ByteArrayOutputStream()
            try {
                if (!bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)) {
                    throw IOException("Failed to encode image as JPEG")
                }
            } finally {
                bitmap.recycle()
            }
            finalBytes = out.toByteArray()
            if (finalBytes.size.toLong() > ThemePackageProtocol.MAX_ASSET_BYTES) {
                throw IOException("Converted image exceeds 20 MB limit")
            }
            finalMime = "image/jpeg"
            suffix = "jpg"
        }
        val base = displayName.substringBeforeLast('.').ifBlank { "photo" }.take(80)
        val hash = sha256HexBytes(finalBytes)
        val id = if (scope == app.bookdock.android.model.ReaderThemeResourceScope.DEVICE) {
            "device-$hash"
        } else {
            UUID.randomUUID().toString().lowercase(Locale.ROOT)
        }
        return app.bookdock.android.model.ReaderImageRef(
            id = id,
            name = "$base.$suffix",
            data = finalBytes,
            mime = finalMime,
        )
    }

    fun readImageBytesFromUri(uri: Uri): Pair<String, ByteArray> {
        val name = resolveDisplayName(uri) ?: "photo"
        val out = ByteArrayOutputStream()
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > ThemePackageProtocol.MAX_ASSET_BYTES) {
                    throw IOException("Image exceeds 20 MB limit")
                }
                out.write(buf, 0, read)
            }
        } ?: throw IOException("Unable to read image")
        return name to out.toByteArray()
    }

    fun createThemeExportFile(filename: String): File {
        themeExportCacheDir.mkdirs()
        val cutoff = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(6)
        themeExportCacheDir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) file.delete()
        }
        val clean = filename.replace(Regex("[^a-zA-Z0-9._-]"), "_").trim('.', '_')
            .ifBlank { "themes.zip" }
            .take(120)
        return File(themeExportCacheDir, clean)
    }

    suspend fun importDeviceFont(uri: Uri): DeviceReadingFont = withContext(Dispatchers.IO) {
        val filename = resolveDisplayName(uri) ?: "font.ttf"
        val resolver = appContext.contentResolver
        directory.mkdirs()
        val temp = File.createTempFile("import-", ".part", directory)
        val header = ByteArray(4)
        var headerFilled = 0
        try {
            var total = 0L
            resolver.openInputStream(uri)?.use { input ->
                temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_FONT_BYTES) throw FontImportException.TooLarge()
                        if (headerFilled < 4) {
                            val copy = minOf(4 - headerFilled, read)
                            System.arraycopy(buffer, 0, header, headerFilled, copy)
                            headerFilled += copy
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: throw FontImportException.InvalidFile()
            if (total <= 4L || headerFilled < 4) throw FontImportException.UnsupportedFormat()
            val mime = detectMimeFromHeader(header) ?: throw FontImportException.UnsupportedFormat()
            val id = "device-${UUID.randomUUID().toString().lowercase(Locale.ROOT)}"
            val fallbackName = filename.substringBeforeLast('.').ifBlank { id }
            val resolvedName = OpenTypeNameParser.extractLocalizedFamilyName(temp) ?: fallbackName
            val entry = DeviceReadingFont(
                id = id,
                name = resolvedName,
                filename = sanitizeFilename(filename),
                mime = mime,
            )
            synchronized(lock) {
                val destination = fontFile(id)
                if (!temp.renameTo(destination)) {
                    temp.copyTo(destination, overwrite = true)
                    temp.delete()
                }
                val entries = fontEntries().toMutableList()
                entries.add(entry)
                try {
                    writeEntriesAtomically(entries)
                } catch (e: Exception) {
                    destination.delete()
                    throw e
                }
            }
            entry
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    fun removeDeviceFonts(ids: Set<String>) {
        if (ids.isEmpty()) return
        synchronized(lock) {
            val entries = fontEntries()
            val localIds = entries.filter { it.accountResource == null }.map { it.id }.toSet()
            val removable = ids.intersect(localIds)
            if (removable.isEmpty()) return
            val next = entries.filterNot { it.id in removable }
            writeEntriesAtomically(next)
            removable.forEach { id ->
                fontFile(id).delete()
                FontPreviewRegistry.evictFull(id)
            }
        }
    }

    fun rememberFontUpload(localId: String, reference: AccountReadingResourceRef) {
        synchronized(lock) {
            val entries = fontEntries().toMutableList()
            val index = entries.indexOfFirst { it.id == localId && it.accountResource == null }
            if (index < 0) return
            entries[index] = entries[index].copy(accountResource = reference)
            writeEntriesAtomically(entries)
        }
    }

    fun clearAccountFontCopy(account: ServerAccount, serverFontId: String) {
        synchronized(lock) {
            val entries = fontEntries()
            val removed = entries.filter {
                it.accountResource?.id == serverFontId && it.accountResource.matches(account)
            }
            if (removed.isEmpty()) return
            writeEntriesAtomically(entries - removed.toSet())
            removed.forEach {
                fontFile(it.id).delete()
                FontPreviewRegistry.evictFull(it.id)
            }
        }
    }

    fun discardUnavailableAccountFonts(account: ServerAccount, availableServerIds: Set<String>) {
        synchronized(lock) {
            val entries = fontEntries()
            val stale = entries.filter { entry ->
                val ref = entry.accountResource ?: return@filter false
                ref.matches(account) && ref.id !in availableServerIds
            }
            if (stale.isEmpty()) return
            writeEntriesAtomically(entries - stale.toSet())
            stale.forEach {
                fontFile(it.id).delete()
                FontPreviewRegistry.evictFull(it.id)
            }
        }
    }

    suspend fun exportFontsToShareFile(files: List<Pair<String, File>>): File = withContext(Dispatchers.IO) {
        if (files.isEmpty()) throw IOException("No fonts to export")
        exportCacheDir.mkdirs()
        cleanOldExports()
        if (files.size == 1) {
            val (rawName, source) = files.first()
            val dest = File(exportCacheDir, sanitizeFilename(rawName))
            source.copyTo(dest, overwrite = true)
            return@withContext dest
        }
        val zipFile = File(exportCacheDir, "bookdock-fonts.zip")
        val usedNames = mutableSetOf<String>()
        ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
            for ((rawName, source) in files) {
                var name = sanitizeFilename(rawName)
                var index = 2
                while (!usedNames.add(name)) {
                    name = "$index-${sanitizeFilename(rawName)}"
                    index++
                }
                zip.putNextEntry(ZipEntry(name))
                source.inputStream().buffered().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        zipFile
    }

    private fun cleanOldExports() {
        val cutoff = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(6)
        exportCacheDir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) file.delete()
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    return cursor.getString(0)?.takeIf { it.isNotBlank() }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw FontImportException.TooLarge()
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun writeEntriesAtomically(entries: List<DeviceReadingFont>) {
        directory.mkdirs()
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        val temp = File.createTempFile("fonts-", ".tmp", directory)
        try {
            temp.writeText(arr.toString(), StandardCharsets.UTF_8)
            if (!temp.renameTo(fontsFile)) {
                temp.copyTo(fontsFile, overwrite = true)
                temp.delete()
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    companion object {
        const val MAX_FONT_BYTES = 100L * 1024L * 1024L
        const val MAX_IMAGE_DIMENSION_PX = 8192
        private val FONT_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,100}$")
        private val SAFE_RESOURCE_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,100}$")

        fun detectImageMime(bytes: ByteArray): String? {
            if (bytes.size < 12) return null
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            return when {
                b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF -> "image/jpeg"
                b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47 -> "image/png"
                b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 &&
                    bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                    bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "image/webp"
                else -> null
            }
        }

        fun sha256HexBytes(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun detectMimeFromHeader(bytes: ByteArray): String? {
            if (bytes.size < 4) return null
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            return when {
                b0 == 0 && b1 == 1 && b2 == 0 && b3 == 0 -> "font/ttf"
                b0 == 116 && b1 == 114 && b2 == 117 && b3 == 101 -> "font/ttf" // "true"
                b0 == 79 && b1 == 84 && b2 == 84 && b3 == 79 -> "font/otf" // "OTTO"
                b0 == 119 && b1 == 79 && b2 == 70 && b3 == 70 -> "font/woff" // "wOFF"
                b0 == 119 && b1 == 79 && b2 == 70 && b3 == 50 -> "font/woff2" // "wOF2"
                else -> null
            }
        }

        private fun sanitizeFilename(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
                .replace(Regex("[\\r\\n\\t]"), "_")
            return if (base.isEmpty() || base == "." || base == "..") "font.ttf" else base
        }

        private fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Loads and caches Compose [FontFamily] previews from downloaded full fonts,
 * device-imported TTF/OTF files, or bundled tiny preview subsets in assets.
 */
object FontPreviewRegistry {
    private val fullCache = ConcurrentHashMap<String, FontFamily>()
    private val previewCache = ConcurrentHashMap<String, FontFamily>()
    private val missingPreview = ConcurrentHashMap.newKeySet<String>()

    fun evictFull(id: String) {
        fullCache.remove(id)
    }

    /**
     * Synchronous cache lookup matching iOS `FontPreviewRegistry.customFontName(for:)`.
     * Prevents first-frame flash from system font to preview typeface on re-entry.
     */
    fun peek(id: String, isDownloaded: Boolean): FontFamily? {
        if (id == "sans-serif") return null
        if (isDownloaded || id.startsWith("device-")) {
            fullCache[id]?.let { return it }
        }
        return previewCache[id]
    }

    /**
     * Synchronously loads a tiny (~3-10 KB) bundled preview subset from assets so
     * built-in font chips render in their real typeface on the very first frame.
     */
    fun getOrLoadBundledPreview(context: Context, id: String): FontFamily? {
        previewCache[id]?.let { return it }
        if (id in missingPreview) return null
        for (ext in listOf("otf", "ttf")) {
            val assetPath = "reader/font-previews/$id.$ext"
            val loaded = runCatching {
                val tf = Typeface.createFromAsset(context.assets, assetPath)
                FontFamily(tf)
            }.getOrNull()
            if (loaded != null) {
                previewCache[id] = loaded
                return loaded
            }
        }
        missingPreview.add(id)
        return null
    }

    fun getOrLoad(
        context: Context,
        store: ReadingResourcesStore,
        id: String,
        mime: String?,
        builtin: BuiltinReadingFont?,
    ): FontFamily? {
        if (id == "sans-serif") return null
        fullCache[id]?.let { return it }

        // Prefer full downloaded built-in font if already on disk.
        if (builtin != null && store.isBuiltinDownloaded(builtin)) {
            val file = store.builtinFontFile(builtin)
            loadTypefaceFile(file)?.let { family ->
                fullCache[id] = family
                return family
            }
        }

        // Device-imported font (TTF/OTF only; Android Typeface does not decode WOFF/WOFF2).
        if (id.startsWith("device-") && mime?.contains("woff", ignoreCase = true) != true) {
            val file = store.fontFile(id)
            if (file.isFile) {
                loadTypefaceFile(file)?.let { family ->
                    fullCache[id] = family
                    return family
                }
            }
        }

        // Bundled tiny preview subset for built-in fonts.
        if (builtin != null) {
            previewCache[id]?.let { return it }
            if (id in missingPreview) return null
            for (ext in listOf("otf", "ttf")) {
                val assetPath = "reader/font-previews/$id.$ext"
                val loaded = runCatching {
                    val tf = Typeface.createFromAsset(context.assets, assetPath)
                    FontFamily(tf)
                }.getOrNull()
                if (loaded != null) {
                    previewCache[id] = loaded
                    return loaded
                }
            }
            missingPreview.add(id)
        }
        return null
    }

    private fun loadTypefaceFile(file: File): FontFamily? =
        runCatching { FontFamily(Typeface.createFromFile(file)) }.getOrNull()
}

/**
 * Minimal OpenType `name` table reader to extract a localized font family name
 * (preferring Simplified Chinese when available) for device-imported TTF/OTF fonts.
 */
object OpenTypeNameParser {
    private const val NAME_TAG = 0x6E616D65 // "name"
    private const val NAME_ID_FAMILY = 1
    private const val NAME_ID_TYPOGRAPHIC_FAMILY = 16

    fun extractLocalizedFamilyName(file: File): String? = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val fileSize = raf.length()
            if (fileSize < 12L) return@runCatching null
            val headerBytes = ByteArray(12)
            raf.readFully(headerBytes)
            val headerBuf = ByteBuffer.wrap(headerBytes).order(ByteOrder.BIG_ENDIAN)
            val sfnt = headerBuf.getInt(0)
            if (sfnt != 0x00010000 && sfnt != 0x74727565 && sfnt != 0x4F54544F) return@runCatching null
            val numTables = headerBuf.getShort(4).toInt() and 0xFFFF
            var nameOffset = -1L
            var nameLength = 0L
            val record = ByteArray(16)
            for (i in 0 until numTables) {
                val pos = 12L + i * 16L
                if (pos + 16L > fileSize) return@runCatching null
                raf.seek(pos)
                raf.readFully(record)
                val recBuf = ByteBuffer.wrap(record).order(ByteOrder.BIG_ENDIAN)
                if (recBuf.getInt(0) == NAME_TAG) {
                    nameOffset = recBuf.getInt(8).toLong() and 0xFFFFFFFFL
                    nameLength = recBuf.getInt(12).toLong() and 0xFFFFFFFFL
                    break
                }
            }
            if (nameOffset < 0L || nameLength < 6L || nameLength > 2L * 1024L * 1024L || nameOffset + nameLength > fileSize) {
                return@runCatching null
            }
            val table = ByteArray(nameLength.toInt())
            raf.seek(nameOffset)
            raf.readFully(table)
            parseNameTable(table)
        }
    }.getOrNull()

    private fun parseNameTable(table: ByteArray): String? {
        if (table.size < 6) return null
        val buf = ByteBuffer.wrap(table).order(ByteOrder.BIG_ENDIAN)
        val count = buf.getShort(2).toInt() and 0xFFFF
        val stringOffset = (buf.getShort(4).toInt() and 0xFFFF).toLong()
        val tableLen = table.size.toLong()
        if (stringOffset > tableLen) return null

        var bestScore = -1
        var bestName: String? = null
        val preferZh = Locale.getDefault().language.startsWith("zh")

        for (i in 0 until count) {
            val pos = 6L + i * 12L
            if (pos + 12L > tableLen) break
            val p = pos.toInt()
            val platformId = buf.getShort(p).toInt() and 0xFFFF
            val encodingId = buf.getShort(p + 2).toInt() and 0xFFFF
            val languageId = buf.getShort(p + 4).toInt() and 0xFFFF
            val nameId = buf.getShort(p + 6).toInt() and 0xFFFF
            val len = (buf.getShort(p + 8).toInt() and 0xFFFF).toLong()
            val off = (buf.getShort(p + 10).toInt() and 0xFFFF).toLong()
            if (nameId != NAME_ID_FAMILY && nameId != NAME_ID_TYPOGRAPHIC_FAMILY) continue
            val start = stringOffset + off
            if (start < 0L || len <= 0L || start + len > tableLen) continue

            val charset = when {
                platformId == 3 && (encodingId == 1 || encodingId == 10) -> StandardCharsets.UTF_16BE
                platformId == 0 -> StandardCharsets.UTF_16BE
                platformId == 1 && encodingId == 0 -> StandardCharsets.ISO_8859_1
                else -> continue
            }
            val value = runCatching { String(table, start.toInt(), len.toInt(), charset).trim() }.getOrNull()
                ?.takeIf { it.isNotEmpty() && !it.contains('\u0000') }
                ?: continue

            val typographicBonus = if (nameId == NAME_ID_TYPOGRAPHIC_FAMILY) 10 else 0
            val langScore = when {
                preferZh && platformId == 3 && languageId == 0x0804 -> 100 // zh-CN
                preferZh && platformId == 3 && (languageId == 0x0404 || languageId == 0x0C04) -> 90 // zh-TW/HK
                platformId == 3 && languageId == 0x0409 -> 50 // en-US
                platformId == 3 -> 30
                platformId == 0 -> 20
                else -> 10
            }
            val score = langScore + typographicBonus
            if (score > bestScore) {
                bestScore = score
                bestName = value
            }
        }
        return bestName
    }
}
