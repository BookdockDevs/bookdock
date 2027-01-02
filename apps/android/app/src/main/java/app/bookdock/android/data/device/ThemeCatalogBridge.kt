package app.bookdock.android.data.device

import android.content.Context
import app.bookdock.android.model.ThemeCatalogOps
import app.bookdock.android.model.ThemeCssIssue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wrapper around `assets/reader/native-catalog.js` (`globalThis.BookDockCatalog`) backed by
 * the shared [NativeJsHost], providing shared theme validation, catalog sorting/projection,
 * rule transfer normalization, and archive export/stats merging.
 */
class ThemeCatalogBridge internal constructor(
    private val host: NativeJsHost,
    private val ownsHost: Boolean,
) : ThemeCatalogOps {
    constructor(context: Context) : this(NativeJsHost(context), ownsHost = true)

    private suspend fun callJs(expression: String): String =
        host.evalJson(NativeJsHost.BUNDLE_CATALOG, expression, timeoutMs = 15_000L)

    override suspend fun initialThemeLibrary(): String {
        val raw = callJs("globalThis.BookDockCatalog.initialThemeLibrary()")
        return JSONArray("[$raw]").getString(0)
    }

    override suspend fun normalizeThemeLibrary(raw: String): String {
        val quoted = JSONObject.quote(raw)
        val out = callJs("globalThis.BookDockCatalog.normalizeThemeLibrary($quoted)")
        return JSONArray("[$out]").getString(0)
    }

    override suspend fun smartColors(backgroundHex: String): Map<String, String> {
        val quoted = JSONObject.quote(backgroundHex)
        val out = callJs("globalThis.BookDockCatalog.generateSmartPalette($quoted)")
        val obj = runCatching { JSONObject(out) }.getOrNull() ?: return emptyMap()
        return buildMap {
            obj.keys().forEach { k ->
                val v = obj.optString(k)
                if (v.isNotBlank() && !obj.isNull(k)) put(k, v)
            }
        }
    }

    override suspend fun themeFontIds(css: String): List<String> {
        val quoted = JSONObject.quote(css)
        val out = callJs("globalThis.BookDockCatalog.collectThemeFontRefs($quoted)")
        val arr = runCatching { JSONArray(out) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    override suspend fun remapThemeCss(css: String, images: Map<String, String>, fonts: Map<String, String>): String {
        val cssArg = JSONObject.quote(css)
        val imgArg = JSONObject(images).toString()
        val fontArg = JSONObject(fonts).toString()
        val out = callJs("globalThis.BookDockCatalog.remapThemeCss($cssArg, $imgArg, $fontArg)")
        return JSONArray("[$out]").getString(0)
    }

    override suspend fun cssIssues(css: String, assetIds: List<String>): List<ThemeCssIssue> {
        val cssArg = JSONObject.quote(css)
        val idsArg = JSONArray(assetIds).toString()
        val out = callJs("globalThis.BookDockCatalog.themeCssIssues($cssArg, $idsArg)")
        val arr = runCatching { JSONArray(out) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(ThemeCssIssue(line = obj.optInt("line", 1), message = obj.optString("message", "Invalid CSS")))
            }
        }
    }

    override suspend fun highlightIssue(ruleJson: JSONObject): String {
        val out = callJs("globalThis.BookDockCatalog.themeHighlightIssue($ruleJson)")
        return JSONArray("[$out]").optString(0, "")
    }

    override suspend fun captureCount(ruleJson: JSONObject): Int {
        val out = callJs("globalThis.BookDockCatalog.ruleGroupCount($ruleJson)")
        return out.trim().toIntOrNull() ?: 0
    }

    /** Formats a `bookdock-data-export` JSON payload via shared `BookDockCatalog.formatArchive`. */
    suspend fun formatArchive(dataJson: String, formatWire: String, language: String): Pair<String, String> {
        val out = callJs(
            "globalThis.BookDockCatalog.formatArchive(JSON.parse(${JSONObject.quote(dataJson)}), ${JSONObject.quote(formatWire)}, ${JSONObject.quote(language)})",
        )
        val obj = JSONObject(out)
        val text = obj.optString("text")
        val suffix = obj.optString("suffix").ifBlank { formatWire }
        return text to suffix
    }

    suspend fun sortCatalogBookIds(rows: JSONArray, sortBy: String, direction: String): List<String> {
        val out = callJs(
            "globalThis.BookDockCatalog.sortCatalogBookIDs($rows, ${JSONObject.quote(sortBy)}, ${JSONObject.quote(direction)})",
        )
        val arr = runCatching { JSONArray(out) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }
    }

    suspend fun sortBookIds(rows: JSONArray, direction: String): List<String> {
        val out = callJs("globalThis.BookDockCatalog.sortBookIDs($rows, ${JSONObject.quote(direction)})")
        val arr = runCatching { JSONArray(out) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }
    }

    suspend fun sortSidebarItems(rows: JSONArray, preference: JSONObject?): JSONArray {
        val prefArg = preference?.toString() ?: "undefined"
        val out = callJs("globalThis.BookDockCatalog.sortSidebarItems($rows, $prefArg)")
        return runCatching { JSONArray(out) }.getOrDefault(JSONArray())
    }

    suspend fun tocRulePresets(): JSONArray {
        val out = callJs("globalThis.BookDockCatalog.tocRulePresets()")
        return runCatching { JSONArray(out) }.getOrDefault(JSONArray())
    }

    suspend fun normalizeRuleTransfer(kind: String, value: JSONObject): JSONObject {
        val out = callJs("globalThis.BookDockCatalog.normalizeRuleTransfer(${JSONObject.quote(kind)}, $value)")
        return JSONObject(out)
    }

    suspend fun mergeNativeReadingSummary(remote: JSONObject, device: JSONObject): JSONObject {
        val out = callJs("globalThis.BookDockCatalog.mergeNativeReadingSummary($remote, $device)")
        return JSONObject(out)
    }

    suspend fun mergeNativeArchiveStats(remote: JSONObject, device: JSONObject): JSONObject {
        val out = callJs("globalThis.BookDockCatalog.mergeNativeArchiveStats($remote, $device)")
        return JSONObject(out)
    }

    suspend fun mergeDaily(remote: JSONArray, device: JSONArray): JSONArray {
        val out = callJs("globalThis.BookDockCatalog.mergeDaily($remote, $device)")
        return runCatching { JSONArray(out) }.getOrDefault(JSONArray())
    }

    suspend fun resolveNativeReadingBackground(input: JSONObject): String? {
        val out = callJs("globalThis.BookDockCatalog.resolveNativeReadingBackground($input)")
        val trimmed = out.trim()
        return if (trimmed == "null" || trimmed.isEmpty()) null else JSONArray("[$trimmed]").optString(0).takeIf { it.isNotEmpty() }
    }

    suspend fun projectDeviceCatalog(organization: JSONObject, rows: JSONArray, showHidden: Boolean = false): JSONObject {
        val out = callJs("globalThis.BookDockCatalog.project($organization, $rows, $showHidden)")
        return JSONObject(out)
    }

    suspend fun matchingCatalogIds(rows: JSONArray, filter: JSONObject): Set<String> {
        val out = callJs("globalThis.BookDockCatalog.matchingIDs($rows, $filter)")
        val arr = runCatching { JSONArray(out) }.getOrNull() ?: return emptySet()
        return buildSet {
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (id.isNotEmpty()) add(id)
            }
        }
    }

    fun dispose() {
        if (ownsHost) host.dispose()
    }
}
