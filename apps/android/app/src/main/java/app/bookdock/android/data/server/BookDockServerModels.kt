package app.bookdock.android.data.server

import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.CatalogUndoReceipt
import app.bookdock.android.model.CatalogVisibility
import app.bookdock.android.model.InstanceInfo
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.model.ReaderIdeaSharing
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ReadingPositionAnchor
import app.bookdock.android.model.ReadingProgress
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.ServerSession
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.Dispatcher
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer as OkioBuffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.resume

sealed class ServerException(message: String) : IOException(message) {
    class InvalidAddress : ServerException("invalid_address")
    class InvalidResponse(detail: String = "invalid_response") : ServerException(detail)
    class SyncUnsupported : ServerException("sync_unsupported")
    class ThemePublicationUnsupported : ServerException("theme_publication_unsupported")
    class Transport(cause: Throwable) : ServerException(cause.message ?: "network_error") {
        init {
            initCause(cause)
        }
    }

    class Api(
        val httpStatus: Int,
        val code: String?,
        val serverMessage: String?,
        val details: JSONObject? = null,
    ) : ServerException(serverMessage ?: code ?: "HTTP $httpStatus")

    val isUnauthorized: Boolean
        get() = this is Api && httpStatus == 401

    val deniesAccess: Boolean
        get() = this is Api && (httpStatus == 401 || httpStatus == 403)

    /**
     * Matches `packages/shared/src/reading-sync-failures.json` permission statuses (403/404/410)
     * plus `FORBIDDEN`. Intentionally excludes 401 (expired session) so offline downloads and
     * pending writes are preserved until the user signs back in.
     */
    val isPermissionOrMissing: Boolean
        get() = this is Api && ReadingSyncFailurePolicy.current.isPermissionOrMissing(this)

    val isTransportFailure: Boolean
        get() = this is Transport
}

@Serializable
data class HealthInfo(
    val ok: Boolean,
    val readingSyncVersion: Int,
)

data class CatalogSyncChange(
    val type: String, // "upsert" | "remove"
    val book: ServerBook?,
    val libraryVersionLinkId: String?,
)

data class CatalogSyncPage(
    val mode: String, // "snapshot" | "delta" | "reset"
    val changes: List<CatalogSyncChange>,
    val cursor: String?,
    val hasMore: Boolean,
)

data class ReaderOpenResponse(
    val book: ServerBook,
    val progress: ReadingProgress?,
    val publicationMode: String, // "manifest" | "cached" | "metadata" | "file"
    val manifestJson: String?,
    val initialEntryPath: String?,
    val initialEntryMime: String?,
    val initialEntryMarkup: String?,
    val initialEntryBase64: String?,
    val replacementsJson: String? = null,
)

data class PublicationEntryBytes(
    val mime: String,
    val bytes: ByteArray,
)

data class PublicationMediaRequest(
    val url: String,
    val headers: Map<String, String>,
    val mimeType: String,
)

sealed interface UploadTransferProgress {
    data object Preparing : UploadTransferProgress
    data class Uploading(val sent: Long, val total: Long) : UploadTransferProgress
    data object Processing : UploadTransferProgress
    data object Completed : UploadTransferProgress

    val fraction: Float?
        get() = when (this) {
            is Uploading -> if (total > 0L) (sent.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
            else -> null
        }

    val percent: Int?
        get() = fraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
}

data class TransferUploadPart(
    val name: String,
    val file: File,
    val mimeType: String,
    val fileName: String,
)

data class LocalBookDuplicateResult(
    val duplicated: Boolean,
    val bookId: String? = null,
    val title: String? = null,
)

data class ImportDeviceBookReceipt(
    val book: ServerBook,
    val rawBookJson: JSONObject,
    val requestId: String,
)

internal class CountingRequestBody(
    private val delegate: RequestBody,
    private val onProgress: (UploadTransferProgress) -> Unit,
) : RequestBody() {
    override fun contentType(): MediaType? = delegate.contentType()
    override fun contentLength(): Long = delegate.contentLength()

    override fun writeTo(sink: BufferedSink) {
        val total = contentLength()
        var written = 0L
        var lastReportedSent = -1L
        var lastReportNanos = 0L
        var reportedProcessing = false
        val countingSink = object : ForwardingSink(sink) {
            override fun write(source: OkioBuffer, byteCount: Long) {
                super.write(source, byteCount)
                if (total <= 0L) return
                written = (written + byteCount).coerceAtMost(total)
                if (written >= total) {
                    if (!reportedProcessing) {
                        reportedProcessing = true
                        lastReportedSent = written
                        onProgress(UploadTransferProgress.Processing)
                    }
                } else {
                    val now = System.nanoTime()
                    if (written != lastReportedSent && (lastReportNanos == 0L || now - lastReportNanos >= 100_000_000L)) {
                        lastReportedSent = written
                        lastReportNanos = now
                        onProgress(UploadTransferProgress.Uploading(written, total))
                    }
                }
            }
        }
        val buffered = countingSink.buffer()
        delegate.writeTo(buffered)
        buffered.flush()
    }
}

/**
 * HTTP client for a single Bookdock server instance & authenticated session.
 * Mirrors iOS BookDockServer.swift:
 * - Blocks all HTTP redirects.
 * - Uses HttpOnly `bd_token` cookie (not Bearer) and rotates persisted cookie on 2xx responses.
 * - Rejects credentials/query/fragment in server URLs and traversal in API path segments.
 */

internal class BdTokenCookies(
    private val host: String,
    initialToken: String?,
    initialExpiresAtMs: Long?,
    isHttps: Boolean,
) {
    var current: Cookie? = initialToken?.let { token ->
        Cookie.Builder()
            .name(COOKIE_NAME)
            .value(token)
            .domain(host)
            .path("/")
            .apply {
                if (isHttps) secure()
                if (initialExpiresAtMs != null) expiresAt(initialExpiresAtMs)
            }
            .httpOnly()
            .build()
    }

    fun update(url: HttpUrl, headers: Headers) {
        if (!url.host.equals(host, ignoreCase = true)) return
        val updated = Cookie.parseAll(url, headers).lastOrNull { it.name == COOKIE_NAME } ?: return
        current = updated.takeIf { it.value.isNotEmpty() && it.expiresAt > System.currentTimeMillis() }
    }

    fun session(account: ServerAccount): ServerSession? = current?.let { cookie ->
        ServerSession(account, cookie.value, cookie.expiresAt.takeIf { cookie.persistent })
    }

    fun isCurrent(sent: Cookie?): Boolean = current === sent

    private companion object {
        const val COOKIE_NAME = "bd_token"
    }
}

internal data class OpeningRead(val url: HttpUrl, val generation: Long) :
    ReaderRequestScheduler.Key<ReaderOpenResponse?>

internal class WarmedOpening(val bookId: String, val url: HttpUrl, val expectedRevision: String?) {
    var response: ReaderOpenResponse? = null
    var fetchedAtNanos: Long = 0L
}

internal data class ManifestRead(val url: HttpUrl) : ReaderRequestScheduler.Key<String?>
internal data class CoverRead(val url: HttpUrl) : ReaderRequestScheduler.Key<ByteArray?>
internal data class DetailRead(val url: HttpUrl) : ReaderRequestScheduler.Key<ServerBook>
internal data class ProgressRead(val url: HttpUrl) : ReaderRequestScheduler.Key<ReadingProgress?>
internal data class AnnotationsRead(val url: HttpUrl) : ReaderRequestScheduler.Key<List<ReaderMark>>
internal data class EntryRead(val bookId: String, val revisionId: String, val path: String, val cacheGeneration: Long?) :
    ReaderRequestScheduler.Key<PublicationEntryBytes>

internal const val MAX_READER_FILE_BYTES = 512L * 1024L * 1024L
internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
