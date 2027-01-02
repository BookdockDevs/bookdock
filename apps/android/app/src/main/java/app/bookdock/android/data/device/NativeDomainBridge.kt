package app.bookdock.android.data.device

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wrapper around `assets/reader/native-domain.js` (`globalThis.BookDockDomain`) backed by
 * the shared [NativeJsHost], matching iOS `NativeDomain.swift`.
 */
class NativeDomainBridge internal constructor(
    private val host: NativeJsHost,
    private val ownsHost: Boolean,
) {
    constructor(context: Context) : this(NativeJsHost(context), ownsHost = true)

    private suspend fun callJs(expression: String): String =
        host.evalJson(NativeJsHost.BUNDLE_DOMAIN, expression, timeoutMs = 30_000L)

    suspend fun limits(): JSONObject {
        val out = callJs("globalThis.BookDockDomain.limits()")
        return JSONObject(out)
    }

    suspend fun validateTransfer(payloadJson: String): Boolean {
        val out = callJs("globalThis.BookDockDomain.validateTransfer(${JSONObject.quote(payloadJson)})")
        return out.trim() == "true"
    }

    suspend fun errorKeyByCode(code: String): String? {
        val out = callJs("globalThis.BookDockDomain.getErrorKeyByCode(${JSONObject.quote(code)})")
        val trimmed = out.trim()
        return if (trimmed == "null" || trimmed.isEmpty()) null else JSONArray("[$trimmed]").optString(0).takeIf { it.isNotEmpty() }
    }

    suspend fun reviewExcerpt(body: String, maxLength: Int? = null): String {
        val expr = if (maxLength != null) {
            "globalThis.BookDockDomain.reviewExcerpt(${JSONObject.quote(body)}, $maxLength)"
        } else {
            "globalThis.BookDockDomain.reviewExcerpt(${JSONObject.quote(body)})"
        }
        val out = callJs(expr)
        return JSONArray("[$out]").optString(0, "")
    }

    suspend fun shareSpecification(): JSONObject {
        val out = callJs("globalThis.BookDockDomain.shareSpecification()")
        return JSONObject(out)
    }

    suspend fun shareCopy(body: String, quote: String, idea: Boolean): JSONObject {
        val out = callJs(
            "globalThis.BookDockDomain.shareCopy(${JSONObject.quote(body)}, ${JSONObject.quote(quote)}, $idea)",
        )
        return JSONObject(out)
    }

    suspend fun shareDate(year: Int, month: Int, day: Int): JSONObject {
        val components = JSONObject().put("year", year).put("month", month).put("day", day)
        val out = callJs("globalThis.BookDockDomain.shareDate($components)")
        return JSONObject(out)
    }

    suspend fun shareFileNameForDay(year: Int, month: Int, day: Int): String {
        val components = JSONObject().put("year", year).put("month", month).put("day", day)
        val out = callJs("globalThis.BookDockDomain.shareFileNameForDay($components)")
        return JSONArray("[$out]").getString(0)
    }

    suspend fun deviceReadingProjection(booksJson: String, range: JSONObject): JSONObject {
        val out = callJs(
            "globalThis.BookDockDomain.deviceReadingProjection(${JSONObject.quote(booksJson)}, $range)",
        )
        return JSONObject(out)
    }

    suspend fun deviceReadingSummary(booksJson: String, today: String): JSONObject {
        val out = callJs(
            "globalThis.BookDockDomain.deviceReadingSummary(${JSONObject.quote(booksJson)}, ${JSONObject.quote(today)})",
        )
        return JSONObject(out)
    }

    suspend fun legadoPreview(shelfJson: String, notesJson: String, durationsJson: String): JSONObject {
        val out = callJs(
            "globalThis.BookDockDomain.legadoPreview(${JSONObject.quote(shelfJson)}, ${JSONObject.quote(notesJson)}, ${JSONObject.quote(durationsJson)})",
        )
        return JSONObject(out)
    }

    suspend fun wereadReadInfoEndpoint(): String {
        val out = callJs("globalThis.BookDockDomain.wereadReadInfoEndpoint()")
        return JSONArray("[$out]").getString(0)
    }

    suspend fun normalizeWereadHighlight(row: JSONObject): JSONObject {
        val out = callJs("globalThis.BookDockDomain.normalizeWereadHighlight($row)")
        return JSONObject(out)
    }

    suspend fun normalizeWereadReview(row: JSONObject): JSONObject {
        val out = callJs("globalThis.BookDockDomain.normalizeWereadReview($row)")
        return JSONObject(out)
    }

    suspend fun wereadUndatedTotal(payload: JSONObject): Int {
        val out = callJs("globalThis.BookDockDomain.wereadUndatedTotal($payload)")
        return out.trim().toIntOrNull() ?: 0
    }

    suspend fun edgeConfiguration(): JSONObject {
        val out = callJs("globalThis.BookDockDomain.edgeConfiguration()")
        return JSONObject(out)
    }

    suspend fun edgeSpeechFrames(
        text: String,
        voice: String,
        rate: Double,
        connectionId: String,
        dateIso: String,
    ): JSONObject {
        val out = callJs(
            "globalThis.BookDockDomain.edgeSpeechFrames(${JSONObject.quote(text)}, ${JSONObject.quote(voice)}, $rate, ${JSONObject.quote(connectionId)}, ${JSONObject.quote(dateIso)})",
        )
        return JSONObject(out)
    }

    suspend fun parseEdgeTextFrame(message: String): JSONObject {
        val out = callJs("globalThis.BookDockDomain.parseEdgeTextFrame(${JSONObject.quote(message)})")
        return JSONObject(out)
    }

    suspend fun edgeBinaryBodyStart(first: Int, second: Int, length: Int): Int? {
        val out = callJs("globalThis.BookDockDomain.edgeBinaryBodyStart($first, $second, $length)")
        val trimmed = out.trim()
        return if (trimmed == "null" || trimmed.isEmpty()) null else trimmed.toIntOrNull()
    }

    suspend fun edgeFramePath(header: String): String? {
        val out = callJs("globalThis.BookDockDomain.edgeFramePath(${JSONObject.quote(header)})")
        val trimmed = out.trim()
        return if (trimmed == "null" || trimmed.isEmpty()) null else JSONArray("[$trimmed]").optString(0).takeIf { it.isNotEmpty() }
    }

    suspend fun parseEdgeWordBoundaries(body: String): JSONArray {
        val out = callJs("globalThis.BookDockDomain.parseEdgeWordBoundaries(${JSONObject.quote(body)})")
        return runCatching { JSONArray(out) }.getOrDefault(JSONArray())
    }

    fun dispose() {
        if (ownsHost) host.dispose()
    }
}
