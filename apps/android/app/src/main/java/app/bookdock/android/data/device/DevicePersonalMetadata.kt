package app.bookdock.android.data.device

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.bookdock.android.model.DeviceMetadataException
import app.bookdock.android.model.MetadataDeviceGrant
import app.bookdock.android.model.MetadataSearchCandidate
import app.bookdock.android.model.PersonalMetadataSource
import app.bookdock.android.model.PersonalSourceVariable
import app.bookdock.android.model.ServerAccount
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Mirrors iOS `PersonalMetadataEngine`: runs `assets/reader/native-personal-source.js`
 * (QuickJS WASM sandbox) inside an isolated offscreen WebView with CSP allowing only
 * `'self'` and `'wasm-unsafe-eval'`, forwarding `fetch` through [PersonalSourceHttp].
 */
class PersonalMetadataEngine(
    context: Context,
    private val http: PersonalSourceHttp = PersonalSourceHttp(),
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    data class InspectionResult(
        val manifest: Manifest,
        val hasDetail: Boolean,
    )

    data class Manifest(
        val id: String,
        val name: String,
        val version: String,
        val entry: String,
        val icon: String?,
        val author: String?,
        val description: String?,
        val repository: String?,
        val variables: List<PersonalSourceVariable>?,
    )

    suspend fun inspect(manifestJson: String, entrySource: String): InspectionResult {
        val input = JSONObject()
            .put("manifest", manifestJson)
            .put("entry", entrySource)
        val raw = evaluate(
            operation = "inspect",
            input = input,
        )
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: throw DeviceMetadataException.InvalidResponse()
        val m = obj.optJSONObject("manifest") ?: throw DeviceMetadataException.InvalidResponse()
        val varsArr = m.optJSONArray("variables")
        val vars = if (varsArr != null) {
            buildList<PersonalSourceVariable> {
                for (i in 0 until varsArr.length()) {
                    val item = varsArr.optJSONObject(i) ?: continue
                    PersonalSourceVariable.fromJson(item)?.let(::add)
                }
            }
        } else null
        fun optText(o: JSONObject, k: String): String? =
            if (!o.has(k) || o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() }
        val manifest = Manifest(
            id = optText(m, "id") ?: throw DeviceMetadataException.InvalidResponse(),
            name = optText(m, "name") ?: throw DeviceMetadataException.InvalidResponse(),
            version = optText(m, "version") ?: "0.0.0",
            entry = optText(m, "entry") ?: throw DeviceMetadataException.InvalidResponse(),
            icon = optText(m, "icon"),
            author = optText(m, "author"),
            description = optText(m, "description"),
            repository = optText(m, "repository"),
            variables = vars,
        )
        return InspectionResult(manifest = manifest, hasDetail = obj.optBoolean("hasDetail", false))
    }

    suspend fun search(
        grant: MetadataDeviceGrant,
        provider: String,
        query: String,
    ): List<MetadataSearchCandidate> {
        if (!grant.isValid() || grant.entry == null || query.isEmpty() || query.length > 200) {
            throw DeviceMetadataException.InvalidInput()
        }
        val input = JSONObject()
            .put("entry", grant.entry)
            .put("operation", "search")
            .put("query", query)
            .put("variables", JSONObject(grant.variables))
            .put("provider", provider)
            .put("repository", grant.repository.orEmpty())
        val raw = evaluate(
            operation = "run",
            input = input,
        )
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: throw DeviceMetadataException.InvalidResponse()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parsePersonalCandidate(obj, provider)?.let(::add)
            }
        }
    }

    suspend fun detail(
        grant: MetadataDeviceGrant,
        provider: String,
        id: String,
    ): MetadataSearchCandidate {
        if (!grant.isValid() || grant.entry == null || id.isEmpty() || id.length > 256) {
            throw DeviceMetadataException.InvalidInput()
        }
        val input = JSONObject()
            .put("entry", grant.entry)
            .put("operation", "getDetail")
            .put("query", id)
            .put("variables", JSONObject(grant.variables))
            .put("provider", provider)
            .put("repository", grant.repository.orEmpty())
        val raw = evaluate(
            operation = "run",
            input = input,
        )
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: throw DeviceMetadataException.InvalidResponse()
        return parsePersonalCandidate(obj, provider) ?: throw DeviceMetadataException.InvalidResponse()
    }

    suspend fun cover(url: String): ByteArray {
        val result = http.fetch(url, method = "GET", limitBytes = PersonalSourceHttp.COVER_LIMIT_BYTES)
        val mime = result.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (result.status !in 200..299 || mime !in ALLOWED_IMAGE_TYPES || result.body.isEmpty()) {
            throw DeviceMetadataException.InvalidResponse()
        }
        return result.body
    }

    fun dispose() {
        scope.cancel()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun evaluate(operation: String, input: JSONObject): String {
        val loaded = CompletableDeferred<Unit>()
        val done = CompletableDeferred<String>()
        val activeFetchJobs = ConcurrentHashMap<Long, Job>()
        val hostRef = AtomicLong(0L)
        var webView: WebView? = null

        return try {
            val view = withContext(Dispatchers.Main) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    throw DeviceMetadataException.Unavailable()
                }
                val v = WebView(appContext)
                v.settings.javaScriptEnabled = true
                v.settings.allowFileAccess = false
                v.settings.allowContentAccess = false
                v.settings.domStorageEnabled = false
                v.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(wv: WebView, request: WebResourceRequest): WebResourceResponse {
                        val uri = request.url
                        if (uri.scheme == "https" && uri.host == HOST) {
                            when (uri.path) {
                                "/index.html" -> {
                                    return WebResourceResponse(
                                        "text/html",
                                        "UTF-8",
                                        200,
                                        "OK",
                                        emptyMap(),
                                        ByteArrayInputStream(INDEX_HTML.toByteArray(StandardCharsets.UTF_8)),
                                    )
                                }
                                "/shim.js" -> {
                                    return WebResourceResponse(
                                        "text/javascript",
                                        "UTF-8",
                                        200,
                                        "OK",
                                        emptyMap(),
                                        ByteArrayInputStream(SHIM_JS.toByteArray(StandardCharsets.UTF_8)),
                                    )
                                }
                                "/native-personal-source.js" -> {
                                    val bytes = runCatching {
                                        appContext.assets.open("reader/native-personal-source.js").use { it.readBytes() }
                                    }.getOrNull() ?: return notFound()
                                    return WebResourceResponse(
                                        "text/javascript",
                                        "UTF-8",
                                        200,
                                        "OK",
                                        emptyMap(),
                                        ByteArrayInputStream(bytes),
                                    )
                                }
                            }
                        }
                        return notFound()
                    }

                    override fun onPageFinished(wv: WebView?, url: String?) {
                        loaded.complete(Unit)
                    }

                    override fun onRenderProcessGone(wv: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        done.completeExceptionally(DeviceMetadataException.Unavailable())
                        loaded.completeExceptionally(DeviceMetadataException.Unavailable())
                        return true
                    }
                }
                WebViewCompat.addWebMessageListener(v, "bookdockPersonalHost", setOf(ORIGIN)) {
                        _, message, sourceOrigin, isMainFrame, _ ->
                    if (!isMainFrame || sourceOrigin != ORIGIN_URI) return@addWebMessageListener
                    val payload = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull()
                        ?: return@addWebMessageListener
                    when (payload.optString("kind")) {
                        "done" -> {
                            val ok = payload.optBoolean("ok", false)
                            val body = payload.optString("payload", "")
                            if (ok) done.complete(body)
                            else done.completeExceptionally(DeviceMetadataException.Source(body))
                        }
                        "fetch" -> {
                            val id = payload.optLong("id", -1L)
                            val url = payload.optString("url")
                            val initObj = payload.optJSONObject("init")
                            if (id <= 0L || url.isBlank()) {
                                sendFetchReply(v, id, ok = false, body = "Invalid metadata request")
                                return@addWebMessageListener
                            }
                            val method = initObj?.optString("method", "GET")?.ifBlank { "GET" }?.uppercase() ?: "GET"
                            val headersObj = initObj?.optJSONObject("headers")
                            val headers = buildMap {
                                if (headersObj != null) {
                                    val keys = headersObj.keys()
                                    while (keys.hasNext()) {
                                        val k = keys.next()
                                        if (!headersObj.isNull(k)) put(k, headersObj.optString(k))
                                    }
                                }
                            }
                            val reqBody = if (initObj != null && initObj.has("body") && !initObj.isNull("body")) {
                                initObj.optString("body")
                            } else null
                            val job = scope.launch {
                                try {
                                    val res = http.fetch(
                                        rawUrl = url,
                                        method = method,
                                        headers = headers,
                                        body = reqBody,
                                        limitBytes = PersonalSourceHttp.DEFAULT_TEXT_LIMIT_BYTES,
                                    )
                                    val reply = JSONObject()
                                        .put("status", res.status)
                                        .put("body", res.decodeText())
                                    sendFetchReply(v, id, ok = true, body = reply.toString())
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    sendFetchReply(v, id, ok = false, body = "Metadata request failed")
                                } finally {
                                    activeFetchJobs.remove(id)
                                }
                            }
                            activeFetchJobs[id] = job
                        }
                    }
                }
                v.loadUrl("$ORIGIN/index.html")
                v
            }
            webView = view
            hostRef.set(1L)
            withTimeoutOrNull(WALL_LIMIT_MS) {
                loaded.await()
                val script = "window.__bdPersonalRun(${JSONObject.quote(operation)}, ${JSONObject.quote(input.toString())})"
                withContext(Dispatchers.Main) { view.evaluateJavascript(script, null) }
                done.await()
            } ?: throw DeviceMetadataException.Timeout()
        } finally {
            hostRef.set(0L)
            activeFetchJobs.values.forEach { it.cancel() }
            activeFetchJobs.clear()
            webView?.let { v ->
                mainHandler.post {
                    v.stopLoading()
                    v.destroy()
                }
            }
        }
    }

    private fun sendFetchReply(view: WebView, id: Long, ok: Boolean, body: String) {
        mainHandler.post {
            val script = if (ok) {
                "window.__bdPersonalFetchResolve($id, ${JSONObject.quote(body)})"
            } else {
                "window.__bdPersonalFetchReject($id, ${JSONObject.quote(body)})"
            }
            view.evaluateJavascript(script, null)
        }
    }

    private fun parsePersonalCandidate(raw: JSONObject, provider: String): MetadataSearchCandidate? {
        fun optText(key: String): String? =
            if (!raw.has(key) || raw.isNull(key)) null else raw.optString(key).takeIf { it.isNotBlank() }
        val id = optText("id") ?: return null
        val authors = raw.optJSONArray("authors")?.let { arr ->
            buildList {
                for (i in 0 until minOf(arr.length(), 10)) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.orEmpty()
        val tags = raw.optJSONArray("tags")?.let { arr ->
            buildList {
                for (i in 0 until minOf(arr.length(), 50)) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.orEmpty()
        val subjects = raw.optJSONArray("subjects")?.let { arr ->
            buildList {
                for (i in 0 until minOf(arr.length(), 50)) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.orEmpty()
        return MetadataSearchCandidate(
            id = id,
            provider = provider,
            title = raw.optString("title"),
            authors = authors,
            description = if (!raw.has("description") || raw.isNull("description")) null else raw.optString("description").takeIf { it.isNotEmpty() },
            publisher = optText("publisher"),
            published = optText("published"),
            isbn = optText("isbn"),
            language = optText("language"),
            coverUrl = optText("coverUrl"),
            sourceUrl = raw.optString("sourceUrl"),
            series = optText("series"),
            seriesIndex = optText("seriesIndex"),
            subjects = subjects,
            category = optText("category"),
            tags = tags,
        )
    }

    private companion object {
        const val HOST = "bookdock-personal-source.androidplatform.net"
        const val ORIGIN = "https://$HOST"
        val ORIGIN_URI by lazy { ORIGIN.toUri() }
        const val WALL_LIMIT_MS = 17_000L
        val ALLOWED_IMAGE_TYPES = setOf("image/jpeg", "image/png", "image/webp")

        const val INDEX_HTML = """
            <!doctype html>
            <html><head>
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; base-uri 'none'; form-action 'none'">
            <script src="shim.js"></script>
            <script src="native-personal-source.js"></script>
            </head><body></body></html>
        """

        const val SHIM_JS = """
            (() => {
              let nextId = 1;
              const waiters = new Map();
              window.__bdPersonalFetchResolve = (id, json) => {
                const entry = waiters.get(id);
                if (!entry) return;
                waiters.delete(id);
                try { entry.resolve(JSON.parse(json)); } catch (e) { entry.reject(e); }
              };
              window.__bdPersonalFetchReject = (id, msg) => {
                const entry = waiters.get(id);
                if (!entry) return;
                waiters.delete(id);
                entry.reject(new Error(msg));
              };
              window.webkit = {
                messageHandlers: {
                  personalSourceFetch: {
                    postMessage(req) {
                      return new Promise((resolve, reject) => {
                        const id = nextId++;
                        waiters.set(id, { resolve, reject });
                        bookdockPersonalHost.postMessage(JSON.stringify({
                          kind: 'fetch', id, url: req && req.url, init: req && req.init
                        }));
                      });
                    }
                  }
                }
              };
              window.__bdPersonalRun = async (operation, inputJson) => {
                try {
                  const input = JSON.parse(inputJson);
                  const value = operation === 'inspect'
                    ? await BookDockPersonalSource.inspect(input.manifest, input.entry)
                    : await BookDockPersonalSource.run(input.entry, input.operation, input.query,
                        input.variables, input.provider, input.repository);
                  const result = JSON.stringify(value);
                  if (typeof result !== 'string') throw new Error('Invalid response');
                  bookdockPersonalHost.postMessage(JSON.stringify({ kind: 'done', ok: true, payload: result }));
                } catch (e) {
                  bookdockPersonalHost.postMessage(JSON.stringify({
                    kind: 'done', ok: false, payload: String(e && e.message ? e.message : e)
                  }));
                }
              };
            })();
        """

        fun notFound(): WebResourceResponse =
            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
    }
}

/**
 * Manages device-local personal metadata source packages (`MetadataSources/`),
 * mirroring iOS `DevicePersonalMetadataPackage`.
 */
class DevicePersonalMetadataStore(
    private val rootDir: File,
    private val secrets: MetadataSecrets,
    private val engine: PersonalMetadataEngine? = null,
    private val http: PersonalSourceHttp = PersonalSourceHttp(),
) {
    data class LoadedPackage(
        val source: PersonalMetadataSource,
        val generation: String,
        private val dir: File,
        private val secrets: MetadataSecrets,
    ) {
        val entryFile: File get() = File(dir, "entry.js")
        val iconFile: File get() = File(dir, "icon")
        val archiveFile: File get() = File(dir, "source.zip")

        val entry: String get() = entryFile.readText(Charsets.UTF_8)
        val icon: ByteArray? get() = if (iconFile.isFile) runCatching { iconFile.readBytes() }.getOrNull() else null

        val overrides: Map<String, String>
            get() = secrets.readDeviceOverrides(generation)?.values.orEmpty()

        val resolvedVariables: Map<String, String>
            get() {
                val ov = overrides
                return buildMap {
                    source.variables.orEmpty().forEach { variable ->
                        val v = ov[variable.key] ?: variable.defaultValue
                        if (v != null) put(variable.key, v)
                    }
                }
            }

        fun transferId(account: ServerAccount): String =
            secrets.transferId(account, source.sourceId, generation)

        fun clearTransfer(account: ServerAccount) {
            secrets.clearTransfer(account, source.sourceId)
        }
    }

    data class ArchiveContents(
        val manifest: String,
        val entry: String,
        val icon: ByteArray?,
        val archiveBytes: ByteArray,
    )

    fun list(): List<PersonalMetadataSource> {
        val files = rootDir.listFiles { file -> file.isFile && file.extension == "json" } ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val obj = JSONObject(file.readText(Charsets.UTF_8))
                val sourceObj = obj.optJSONObject("source") ?: return@runCatching null
                PersonalMetadataSource.fromJson(sourceObj)
            }.getOrNull()
        }.sortedWith(compareBy({ it.createdAt }, { it.sourceId }))
    }

    fun load(sourceId: String): LoadedPackage {
        if (!SOURCE_ID_REGEX.matches(sourceId)) throw DeviceMetadataException.InvalidInput()
        val recordFile = File(rootDir, "$sourceId.json")
        if (!recordFile.isFile) throw DeviceMetadataException.Unavailable()
        val obj = runCatching { JSONObject(recordFile.readText(Charsets.UTF_8)) }.getOrNull()
            ?: throw DeviceMetadataException.InvalidResponse()
        val source = obj.optJSONObject("source")?.let(PersonalMetadataSource::fromJson)
            ?: throw DeviceMetadataException.InvalidResponse()
        val generation = obj.optString("generation").takeIf { it.isNotBlank() }
            ?: throw DeviceMetadataException.InvalidResponse()
        return LoadedPackage(source, generation, File(rootDir, generation), secrets)
    }

    fun saveOverrides(sourceId: String, generation: String, values: Map<String, String>) {
        val current = load(sourceId)
        if (current.generation != generation) throw DeviceMetadataException.Unavailable()
        secrets.saveDeviceOverrides(generation, values)
    }

    fun remove(sourceId: String) {
        val pkg = load(sourceId)
        File(rootDir, "$sourceId.json").delete()
        File(rootDir, pkg.generation).deleteRecursively()
        secrets.clearDeviceOverrides(pkg.generation)
    }

    suspend fun installZip(
        bytes: ByteArray,
        origin: PersonalMetadataSource.Origin = PersonalMetadataSource.Origin.ZIP,
        originRef: String? = null,
        gitCommit: String? = null,
    ): PersonalMetadataSource {
        val contents = withContext(Dispatchers.IO) { readArchive(bytes) }
        val inspector = engine ?: throw DeviceMetadataException.Unavailable()
        val inspection = inspector.inspect(contents.manifest, contents.entry)
        val m = inspection.manifest
        if (!SOURCE_ID_REGEX.matches(m.id)) throw DeviceMetadataException.InvalidResponse()
        val source = PersonalMetadataSource(
            sourceId = m.id,
            name = m.name,
            version = m.version,
            description = m.description,
            author = m.author,
            repository = m.repository,
            originType = origin,
            originRef = originRef,
            gitRef = null,
            gitCommit = gitCommit,
            hasIcon = contents.icon != null,
            hasDetail = inspection.hasDetail,
            createdAt = System.currentTimeMillis(),
            variables = m.variables,
        )
        return withContext(Dispatchers.IO) {
            val generation = UUID.randomUUID().toString()
            val old = runCatching { load(source.sourceId) }.getOrNull()
            val pkgDir = File(rootDir, generation)
            rootDir.mkdirs()
            pkgDir.mkdirs()
            try {
                File(pkgDir, "entry.js").writeText(contents.entry, Charsets.UTF_8)
                contents.icon?.let { File(pkgDir, "icon").writeBytes(it) }
                File(pkgDir, "source.zip").writeBytes(contents.archiveBytes)
                val record = JSONObject()
                    .put("source", source.toJson())
                    .put("generation", generation)
                val recordFile = File(rootDir, "${source.sourceId}.json")
                val tmp = File(rootDir, "${source.sourceId}.json.tmp")
                tmp.writeText(record.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(recordFile)) {
                    tmp.copyTo(recordFile, overwrite = true)
                    tmp.delete()
                }
            } catch (e: Throwable) {
                pkgDir.deleteRecursively()
                throw e
            }
            if (old != null) {
                File(rootDir, old.generation).deleteRecursively()
                secrets.clearDeviceOverrides(old.generation)
            }
            source
        }
    }

    suspend fun installGitHub(rawUrl: String): PersonalMetadataSource {
        val target = parseGitHubRepoUrl(rawUrl) ?: throw DeviceMetadataException.InvalidInput()
        val commitRes = http.fetch(target.commitApiUrl, limitBytes = PersonalSourceHttp.GITHUB_COMMIT_LIMIT_BYTES)
        if (commitRes.status != 200) throw DeviceMetadataException.InvalidResponse()
        val sha = runCatching { JSONObject(commitRes.decodeText()).optString("sha") }.getOrNull()
            ?.takeIf { COMMIT_SHA_REGEX.matches(it) }
            ?: throw DeviceMetadataException.InvalidResponse()
        val zipUrl = "https://codeload.github.com/${target.owner}/${target.repository}/zip/$sha"
        val zipRes = http.fetch(zipUrl, limitBytes = PersonalSourceHttp.ARCHIVE_LIMIT_BYTES)
        if (zipRes.status != 200) throw DeviceMetadataException.HttpStatus(zipRes.status)
        return installZip(
            bytes = zipRes.body,
            origin = PersonalMetadataSource.Origin.GITHUB,
            originRef = rawUrl.trim(),
            gitCommit = sha,
        )
    }

    data class GitHubTarget(
        val owner: String,
        val repository: String,
        val ref: String,
        val commitApiUrl: String,
    )

    companion object {
        private const val MAX_ARCHIVE_BYTES = 20_000_000
        private const val MAX_ZIP_ENTRIES = 4096
        private const val MAX_MANIFEST_BYTES = 64_000
        private const val MAX_ENTRY_BYTES = 2_000_000
        private const val MAX_ICON_BYTES = 512_000

        private val SOURCE_ID_REGEX = Regex("""^[a-z0-9]+(?:-[a-z0-9]+)*$""")
        private val REPO_SEGMENT_REGEX = Regex("""^[a-zA-Z0-9._-]+$""")
        private val COMMIT_SHA_REGEX = Regex("""^[a-f0-9]{40}$""")

        fun parseGitHubRepoUrl(rawUrl: String): GitHubTarget? {
            val trimmed = rawUrl.trim()
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                !uri.host.equals("github.com", ignoreCase = false) ||
                uri.rawUserInfo != null ||
                uri.port != -1
            ) {
                return null
            }
            val segments = uri.path.split('/').filter { it.isNotEmpty() }
            val validShape = segments.size == 2 || (segments.size >= 4 && segments[2] == "tree")
            if (!validShape) return null
            val owner = segments[0]
            val repo = segments[1].removeSuffix(".git")
            if (!REPO_SEGMENT_REGEX.matches(owner) || owner == "." || owner == ".." ||
                !REPO_SEGMENT_REGEX.matches(repo) || repo == "." || repo == ".."
            ) {
                return null
            }
            val ref = if (segments.size > 2) segments.drop(3).joinToString("/") else "HEAD"
            val encodedRef = URLEncoder.encode(ref, "UTF-8").replace("+", "%20")
            return GitHubTarget(
                owner = owner,
                repository = repo,
                ref = ref,
                commitApiUrl = "https://api.github.com/repos/$owner/$repo/commits/$encodedRef",
            )
        }

        fun isValidRelativePackagePath(path: String): Boolean {
            if (path.isEmpty() || path.toByteArray(Charsets.UTF_8).size > 512) return false
            if (path.contains('\\') || path.contains(':')) return false
            return path.split('/').all { part -> part.isNotEmpty() && part != "." && part != ".." }
        }

        fun readArchive(bytes: ByteArray): ArchiveContents {
            if (bytes.isEmpty() || bytes.size > MAX_ARCHIVE_BYTES) {
                throw DeviceMetadataException.ResponseTooLarge()
            }
            val temp = File.createTempFile("bd-source-", ".zip")
            try {
                temp.writeBytes(bytes)
                ZipFile(temp).use { zip ->
                    val names = mutableListOf<String>()
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (names.size >= MAX_ZIP_ENTRIES) throw DeviceMetadataException.InvalidInput()
                        names.add(e.name)
                    }
                    val manifests = names.filter { name ->
                        name == "manifest.json" ||
                            (name.endsWith("/manifest.json") && name.split('/').size == 2)
                    }
                    val manifestPath = manifests.firstOrNull { it == "manifest.json" }
                        ?: manifests.singleOrNull()
                        ?: throw DeviceMetadataException.InvalidInput()
                    val manifestBytes = readZipEntryBounded(zip, manifestPath, MAX_MANIFEST_BYTES)
                        ?: throw DeviceMetadataException.InvalidInput()
                    val manifestStr = String(manifestBytes, Charsets.UTF_8)
                    val manifestJson = runCatching { JSONObject(manifestStr) }.getOrNull()
                        ?: throw DeviceMetadataException.InvalidInput()
                    val entryRel = manifestJson.optString("entry").takeIf { it.isNotBlank() }
                        ?: throw DeviceMetadataException.InvalidInput()
                    val iconRel = if (manifestJson.has("icon") && !manifestJson.isNull("icon")) {
                        manifestJson.optString("icon").takeIf { it.isNotBlank() }
                    } else null
                    val prefix = manifestPath.removeSuffix("manifest.json")
                    if (!isValidRelativePackagePath(entryRel)) throw DeviceMetadataException.InvalidInput()
                    val entryBytes = readZipEntryBounded(zip, prefix + entryRel, MAX_ENTRY_BYTES)
                        ?: throw DeviceMetadataException.InvalidInput()
                    if (entryBytes.isEmpty()) throw DeviceMetadataException.InvalidInput()
                    val iconBytes = iconRel?.let { rel ->
                        if (!isValidRelativePackagePath(rel)) throw DeviceMetadataException.InvalidInput()
                        readZipEntryBounded(zip, prefix + rel, MAX_ICON_BYTES)
                    }
                    return ArchiveContents(
                        manifest = manifestStr,
                        entry = String(entryBytes, Charsets.UTF_8),
                        icon = iconBytes,
                        archiveBytes = bytes,
                    )
                }
            } finally {
                temp.delete()
            }
        }

        private fun readZipEntryBounded(zip: ZipFile, name: String, maxBytes: Int): ByteArray? {
            val entry = zip.getEntry(name) ?: return null
            if (entry.isDirectory) return null
            zip.getInputStream(entry).use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) throw DeviceMetadataException.ResponseTooLarge()
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        }
    }
}
