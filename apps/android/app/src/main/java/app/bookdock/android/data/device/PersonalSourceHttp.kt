package app.bookdock.android.data.device

import app.bookdock.android.model.DeviceMetadataException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Mirrors iOS `PersonalSourceHTTP.swift` and server `personal-source-fetch.ts`:
 * - Only allows public HTTPS URLs on port 443 with no userinfo.
 * - Custom [Dns] validates every resolved IPv4/IPv6 address and pins the connection
 *   to those validated addresses while TLS verifies the requested hostname.
 * - Disables redirects, cookies, caching, and compression (`Accept-Encoding: identity`).
 * - Decodes text responses using HTTP Content-Type charset or HTML `<meta charset>`.
 */
class PersonalSourceHttp(
    private val client: OkHttpClient = defaultClient(),
    private val dnsResolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    data class FetchResult(
        val status: Int,
        val body: ByteArray,
        val contentType: String?,
        val charset: String?,
    ) {
        fun decodeText(): String = decodeResponseText(body, contentType, charset)
    }

    suspend fun fetch(
        rawUrl: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        limitBytes: Int = DEFAULT_TEXT_LIMIT_BYTES,
    ): FetchResult {
        val upperMethod = method.uppercase()
        if (rawUrl.toByteArray(Charsets.UTF_8).size > MAX_URL_BYTES) {
            throw DeviceMetadataException.InvalidInput()
        }
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: throw DeviceMetadataException.InvalidInput()
        val host = uri.host
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            host.isNullOrBlank() ||
            uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port != 443) ||
            !HOST_REGEX.matches(host)
        ) {
            throw DeviceMetadataException.InvalidInput()
        }
        if (upperMethod !in ALLOWED_METHODS) throw DeviceMetadataException.InvalidInput()
        if (body != null && upperMethod != "POST") throw DeviceMetadataException.InvalidInput()
        val bodyBytes = body?.toByteArray(Charsets.UTF_8)
        if ((bodyBytes?.size ?: 0) > MAX_POST_BODY_BYTES) throw DeviceMetadataException.InvalidInput()
        if (headers.size > MAX_HEADER_COUNT) throw DeviceMetadataException.InvalidInput()

        val reqBuilder = Request.Builder().url(rawUrl)
        reqBuilder.header("User-Agent", USER_AGENT)
        reqBuilder.header("Accept-Encoding", "identity")
        for ((rawName, rawValue) in headers) {
            val lower = rawName.lowercase()
            if (!HEADER_NAME_REGEX.matches(lower) || lower in RESERVED_HEADERS) {
                throw DeviceMetadataException.InvalidInput()
            }
            if (rawValue.toByteArray(Charsets.UTF_8).size > MAX_HEADER_VALUE_BYTES) {
                throw DeviceMetadataException.InvalidInput()
            }
            if (rawValue.any { ch -> ch.code < 0x20 || ch.code == 0x7f }) {
                throw DeviceMetadataException.InvalidInput()
            }
            reqBuilder.header(rawName, rawValue)
        }
        if (upperMethod == "POST") {
            val mediaType = headers.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }
                ?.value?.let { runCatching { it.toMediaType() }.getOrNull() }
            reqBuilder.method(upperMethod, (bodyBytes ?: ByteArray(0)).toRequestBody(mediaType))
        } else {
            reqBuilder.method(upperMethod, null)
        }

        // Pre-validate DNS so callers get InvalidInput rather than wrapping inside OkHttp's IOException.
        val resolved = withContext(Dispatchers.IO) {
            try {
                dnsResolver(host)
            } catch (_: UnknownHostException) {
                throw DeviceMetadataException.Network()
            }
        }
        if (resolved.isEmpty() || resolved.any { !isPublicAddress(it) }) {
            throw DeviceMetadataException.InvalidInput()
        }

        return withContext(Dispatchers.IO) {
            executeBounded(reqBuilder.build(), headOnly = upperMethod == "HEAD", limitBytes = limitBytes)
        }
    }

    private suspend fun executeBounded(
        request: Request,
        headOnly: Boolean,
        limitBytes: Int,
    ): FetchResult = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isActive) return
                val mapped = when (e) {
                    is DeviceMetadataException -> e
                    is SocketTimeoutException -> DeviceMetadataException.Timeout()
                    is BlockedPrivateAddressException -> DeviceMetadataException.InvalidInput()
                    else -> DeviceMetadataException.Network()
                }
                continuation.resumeWithException(mapped)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { res ->
                        val status = res.code
                        val contentType = res.header("Content-Type")
                        val contentEncoding = res.header("Content-Encoding")?.lowercase()
                        if (contentEncoding != null && contentEncoding != "identity") {
                            throw DeviceMetadataException.InvalidResponse()
                        }
                        if (headOnly || status == 204 || status == 304) {
                            if (continuation.isActive) {
                                continuation.resume(FetchResult(status, ByteArray(0), contentType, null))
                            }
                            return
                        }
                        val body = res.body ?: run {
                            if (continuation.isActive) {
                                continuation.resume(FetchResult(status, ByteArray(0), contentType, null))
                            }
                            return
                        }
                        val declared = body.contentLength()
                        if (declared > limitBytes.toLong()) {
                            throw DeviceMetadataException.ResponseTooLarge()
                        }
                        val charset = body.contentType()?.charset()?.name()
                        val out = ByteArrayOutputStream(minOf(maxOf(declared.toInt(), 8192), 65_536))
                        val buffer = ByteArray(8192)
                        var total = 0
                        body.byteStream().use { stream ->
                            while (true) {
                                val read = stream.read(buffer)
                                if (read <= 0) break
                                total += read
                                if (total > limitBytes) {
                                    throw DeviceMetadataException.ResponseTooLarge()
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                        if (continuation.isActive) {
                            continuation.resume(FetchResult(status, out.toByteArray(), contentType, charset))
                        }
                    }
                } catch (e: Throwable) {
                    val mapped = if (e is DeviceMetadataException) e else DeviceMetadataException.InvalidResponse()
                    if (continuation.isActive) continuation.resumeWithException(mapped)
                }
            }
        })
    }

    private class BlockedPrivateAddressException : UnknownHostException("Blocked non-public address")

    companion object {
        const val DEFAULT_TEXT_LIMIT_BYTES = 2_000_000
        const val GITHUB_COMMIT_LIMIT_BYTES = 1_000_000
        const val ARCHIVE_LIMIT_BYTES = 20_000_000
        const val COVER_LIMIT_BYTES = 8_000_000

        private const val MAX_URL_BYTES = 4096
        private const val MAX_POST_BODY_BYTES = 1_048_576
        private const val MAX_HEADER_COUNT = 32
        private const val MAX_HEADER_VALUE_BYTES = 2048
        private const val USER_AGENT = "BookDock/Android"

        private val ALLOWED_METHODS = setOf("GET", "HEAD", "POST")
        private val HOST_REGEX = Regex("""^[a-zA-Z0-9.-]+$""")
        private val HEADER_NAME_REGEX = Regex("""^[a-z0-9-]{1,100}$""")
        private val RESERVED_HEADERS = setOf(
            "host",
            "content-length",
            "connection",
            "transfer-encoding",
            "proxy-authorization",
            "cookie",
            "accept-encoding",
        )
        private val HEADER_CHARSET_REGEX = Regex("""charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)
        private val META_CHARSET_REGEX = Regex("""<meta[^>]+charset\s*=\s*["']?([\w-]+)""", RegexOption.IGNORE_CASE)

        fun defaultClient(resolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): OkHttpClient =
            OkHttpClient.Builder()
                .dns(
                    object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> {
                            val addresses = resolver(hostname)
                            if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
                                throw BlockedPrivateAddressException()
                            }
                            return addresses.take(4)
                        }
                    },
                )
                .protocols(listOf(Protocol.HTTP_1_1))
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .cookieJar(CookieJar.NO_COOKIES)
                .cache(null)
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(12, TimeUnit.SECONDS)
                .build()

        /**
         * Matches iOS `PersonalSourceHTTP.resolve`: rejects loopback, private, link-local,
         * CGNAT, multicast, TEST-NET, documentation, 6to4, Teredo, and IPv4-mapped IPv6 addresses.
         */
        fun isPublicAddress(address: InetAddress): Boolean {
            return when (address) {
                is Inet4Address -> isPublicIpv4(address.address)
                is Inet6Address -> isPublicIpv6(address.address)
                else -> false
            }
        }

        private fun isPublicIpv4(bytes: ByteArray): Boolean {
            if (bytes.size != 4) return false
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            if (first == 0 || first == 10 || first == 127 || first >= 224) return false
            if (first == 100 && second in 64..127) return false
            if (first == 169 && second == 254) return false
            if (first == 172 && second in 16..31) return false
            if (first == 192 && (second == 0 || second == 168)) return false
            if (first == 198 && (second == 18 || second == 19 || second == 51)) return false
            if (first == 203 && second == 0) return false
            return true
        }

        private fun isPublicIpv6(bytes: ByteArray): Boolean {
            if (bytes.size != 16) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            // Only global unicast (2000::/3). Automatically excludes ::, ::1, fc00::/7, fe80::/10, ff00::/8, ::ffff:0:0/96.
            if ((b0 and 0xE0) != 0x20) return false
            // Exclude documentation range 2001:0db8::/32.
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0d && b3 == 0xb8) return false
            // Exclude 6to4 (2002::/16) and Teredo (2001:0000::/32).
            if (b0 == 0x20 && (b1 == 0x02 || (b1 == 0x01 && b2 == 0x00))) return false
            return true
        }

        /**
         * Decodes HTTP response bytes using declared charset or HTML `<meta charset>`,
         * falling back to UTF-8 and stripping a leading BOM.
         */
        fun decodeResponseText(
            bytes: ByteArray,
            contentType: String?,
            headerCharset: String? = null,
        ): String {
            val fromHeader = headerCharset?.takeIf { it.isNotBlank() }
                ?: contentType?.let { HEADER_CHARSET_REGEX.find(it)?.groupValues?.getOrNull(1) }
            val label = fromHeader ?: run {
                val headLen = minOf(bytes.size, 2048)
                val head = String(bytes, 0, headLen, Charsets.ISO_8859_1)
                META_CHARSET_REGEX.find(head)?.groupValues?.getOrNull(1)
            }
            val lower = label?.lowercase()
            val text = if (lower != null && lower != "utf-8" && lower != "utf8") {
                runCatching { String(bytes, Charset.forName(lower)) }.getOrNull()
                    ?: String(bytes, Charsets.UTF_8)
            } else {
                String(bytes, Charsets.UTF_8)
            }
            return if (text.startsWith('\uFEFF')) text.substring(1) else text
        }
    }
}
