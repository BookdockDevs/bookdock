package app.bookdock.android.model

import java.io.File
import java.io.IOException
import java.net.URI
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

sealed class DictionaryFailure(message: String) : IOException(message) {
    class Invalid(detail: String = "invalid") : DictionaryFailure(detail)
    class Changed : DictionaryFailure("changed")
    class Offline : DictionaryFailure("offline")
    class Timeout : DictionaryFailure("timeout")
    class TooLarge : DictionaryFailure("too_large")
    class Unavailable : DictionaryFailure("unavailable")
    class Validation(val detail: String) : DictionaryFailure(detail)
}

/**
 * Mirrors iOS `DictionaryRuleFile` and shared `dictionaryRuleFileSchema`.
 */
data class DictionaryRuleFile(
    val version: Int = 1,
    val name: String,
    val ruleJson: JSONObject,
    val revision: String? = null,
) {
    fun toRuleEnvelopeJson(): JSONObject = JSONObject().apply {
        put("version", version)
        put("name", name)
        put("rule", JSONObject(ruleJson.toString()))
    }

    fun prettyRuleJson(): String = canonicalPrettyJson(ruleJson)

    fun toPersistedJson(): JSONObject = JSONObject().apply {
        put("version", version)
        put("name", name)
        put("rule", JSONObject(ruleJson.toString()))
        if (!revision.isNullOrBlank()) put("revision", revision)
    }

    companion object {
        fun fromJson(obj: JSONObject): DictionaryRuleFile {
            val name = obj.optString("name", "")
            val rule = obj.optJSONObject("rule") ?: throw DictionaryFailure.Invalid("missing rule")
            val version = obj.optInt("version", 1)
            val revision = if (obj.has("revision") && !obj.isNull("revision")) obj.optString("revision") else null
            return DictionaryRuleFile(
                version = version,
                name = name,
                ruleJson = JSONObject(rule.toString()),
                revision = revision?.takeIf { it.isNotEmpty() },
            )
        }

        fun canonicalPrettyJson(value: Any?): String = when (value) {
            is JSONObject -> {
                val keys = value.keys().asSequence().toList().sorted()
                if (keys.isEmpty()) "{}"
                else buildString {
                    append("{\n")
                    keys.forEachIndexed { index, key ->
                        append("  ")
                        append(JSONObject.quote(key))
                        append(" : ")
                        append(canonicalPrettyJson(value.opt(key)).replace("\n", "\n  "))
                        if (index < keys.lastIndex) append(",")
                        append("\n")
                    }
                    append("}")
                }
            }
            is JSONArray -> {
                if (value.length() == 0) "[]"
                else buildString {
                    append("[\n")
                    for (i in 0 until value.length()) {
                        append("  ")
                        append(canonicalPrettyJson(value.opt(i)).replace("\n", "\n  "))
                        if (i < value.length() - 1) append(",")
                        append("\n")
                    }
                    append("]")
                }
            }
            is String -> JSONObject.quote(value).replace("\\/", "/")
            JSONObject.NULL, null -> "null"
            else -> value.toString()
        }
    }
}

/**
 * Mirrors iOS `DictionaryItem` and shared `DictionaryItem`.
 */
data class DictionaryItem(
    val id: String,
    val name: String,
    val kind: String? = null,
    val enabled: Boolean,
    val mine: Boolean = true,
    val scope: String = "user",
    val fileNames: List<String> = emptyList(),
    val revision: String? = null,
    val domain: String? = null,
    val presetId: String? = null,
    val linkTemplate: String? = null,
) {
    val isMdx: Boolean get() = kind == null || kind == "mdx"
    val isLocal: Boolean get() = id.startsWith("device-")
    val isBundle: Boolean get() = isLocal && isMdx

    fun folderIn(root: File): File = File(root, id)

    fun filesIn(root: File): List<File> {
        val folder = folderIn(root)
        return fileNames.map { File(folder, it) }
    }

    fun withAppliedRule(file: DictionaryRuleFile): DictionaryItem {
        val rule = file.ruleJson
        val type = rule.optString("kind", "").takeIf { it.isNotEmpty() }
            ?: throw DictionaryFailure.Invalid("missing kind")
        val template = (rule.optString("url", "").takeIf { it.isNotEmpty() }
            ?: rule.optJSONObject("request")?.optString("url", "")?.takeIf { it.isNotEmpty() })
            ?: throw DictionaryFailure.Invalid("missing url")
        val host = extractSafeHost(template.replace("{{word}}", "word"))
            ?: throw DictionaryFailure.Invalid("invalid host")
        return copy(
            name = file.name,
            kind = type,
            domain = host,
            revision = file.revision,
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        if (kind != null) put("kind", kind)
        put("enabled", enabled)
        put("mine", mine)
        put("scope", scope)
        put("fileNames", JSONArray(fileNames))
        if (revision != null) put("revision", revision)
        if (domain != null) put("domain", domain)
        if (presetId != null) put("presetId", presetId)
        if (linkTemplate != null) put("linkTemplate", linkTemplate)
    }

    companion object {
        internal fun extractSafeHost(rawUrl: String): String? = runCatching {
            val uri = URI(rawUrl)
            uri.host?.takeIf { it.isNotBlank() }
        }.getOrNull()

        fun fromJson(obj: JSONObject): DictionaryItem {
            val fileNamesArray = obj.optJSONArray("fileNames")
            val files = if (fileNamesArray != null) {
                (0 until fileNamesArray.length()).mapNotNull { i ->
                    fileNamesArray.optString(i, "").takeIf { it.isNotEmpty() }
                }
            } else {
                emptyList()
            }
            return DictionaryItem(
                id = obj.getString("id"),
                name = obj.optString("name", ""),
                kind = obj.optStringOrNull("kind"),
                enabled = obj.optBoolean("enabled", false),
                mine = if (obj.has("mine") && !obj.isNull("mine")) obj.optBoolean("mine", true) else true,
                scope = obj.optStringOrNull("scope") ?: "user",
                fileNames = files,
                revision = obj.optStringOrNull("revision"),
                domain = obj.optStringOrNull("domain"),
                presetId = obj.optStringOrNull("presetId"),
                linkTemplate = obj.optStringOrNull("linkTemplate"),
            )
        }
    }
}

data class DictionaryPreset(
    val id: String,
    val nameEn: String?,
    val file: DictionaryRuleFile,
)

/**
 * Mirrors iOS `DictionaryLibrary`.
 */
data class DictionaryLibrary(
    val items: List<DictionaryItem> = emptyList(),
    val rules: Map<String, DictionaryRuleFile> = emptyMap(),
    val lastUsedId: String? = null,
    val restoreAvailable: Boolean? = null,
) {
    fun appendRule(raw: DictionaryRuleFile, preset: String? = null, idProvider: () -> String = { "device-${UUID.randomUUID()}" }, revisionProvider: () -> String = { UUID.randomUUID().toString() }): DictionaryLibrary {
        val file = raw.copy(revision = revisionProvider())
        val baseItem = DictionaryItem(
            id = idProvider(),
            name = file.name,
            enabled = false,
            mine = true,
            scope = "user",
            presetId = preset,
        )
        val item = baseItem.withAppliedRule(file)
        return copy(
            items = items + item,
            rules = rules + (item.id to file),
        )
    }

    fun applyingPresets(presets: List<DictionaryPreset>): DictionaryLibrary {
        var next = this
        for (preset in presets) {
            if (next.items.none { it.presetId == preset.id }) {
                next = next.appendRule(preset.file, preset = preset.id)
            }
        }
        return next.copy(restoreAvailable = false)
    }

    /**
     * Strips shared, MDX, and non-owned entries when snapshotting an account dictionary library
     * for offline read-only access (matches iOS `DictionaryStore.load()`).
     */
    fun toOfflineAccountSnapshot(): DictionaryLibrary {
        val keptItems = items.filter { it.mine && !it.isMdx && it.scope == "user" }
        val allowedIds = keptItems.map { it.id }.toSet()
        return copy(
            items = keptItems,
            rules = rules.filterKeys { it in allowedIds },
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        put("rules", JSONObject().apply {
            rules.forEach { (id, file) -> put(id, file.toPersistedJson()) }
        })
        if (lastUsedId != null) put("lastUsedId", lastUsedId)
        if (restoreAvailable != null) put("restoreAvailable", restoreAvailable)
    }

    companion object {
        fun fromJson(obj: JSONObject): DictionaryLibrary {
            val itemsArr = obj.optJSONArray("items")
            val items = if (itemsArr != null) {
                (0 until itemsArr.length()).mapNotNull { i ->
                    itemsArr.optJSONObject(i)?.let { DictionaryItem.fromJson(it) }
                }
            } else emptyList()
            val rulesObj = obj.optJSONObject("rules")
            val rules = mutableMapOf<String, DictionaryRuleFile>()
            if (rulesObj != null) {
                val keys = rulesObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    rulesObj.optJSONObject(k)?.let { rules[k] = DictionaryRuleFile.fromJson(it) }
                }
            }
            return DictionaryLibrary(
                items = items,
                rules = rules,
                lastUsedId = obj.optStringOrNull("lastUsedId"),
                restoreAvailable = if (obj.has("restoreAvailable") && !obj.isNull("restoreAvailable")) {
                    obj.optBoolean("restoreAvailable")
                } else null,
            )
        }
    }
}

/**
 * Mirrors iOS `DictionaryResult`.
 */
data class DictionaryResult(
    val html: String? = null,
    val headword: String? = null,
    val status: String? = null,
    val externalUrl: String? = null,
    val elapsedMs: Int? = null,
) {
    /**
     * Only HTTPS URLs with a non-empty host and no userinfo are allowed as external links.
     */
    fun safeExternalUrl(): String? {
        val raw = externalUrl?.takeIf { it.isNotBlank() } ?: return null
        return runCatching {
            val uri = URI(raw)
            if (uri.scheme.equals("https", ignoreCase = true) &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null
            ) raw else null
        }.getOrNull()
    }

    companion object {
        fun fromJson(obj: JSONObject): DictionaryResult = DictionaryResult(
            html = obj.optStringOrNull("html"),
            headword = obj.optStringOrNull("headword"),
            status = obj.optStringOrNull("status"),
            externalUrl = obj.optStringOrNull("externalUrl"),
            elapsedMs = if (obj.has("elapsedMs") && !obj.isNull("elapsedMs")) obj.optInt("elapsedMs") else null,
        )
    }
}

data class DictionaryExport(
    val files: List<File>,
    val temporaryDir: File? = null,
)

object DictionaryOrderHelper {
    /**
     * Matches iOS `DictionaryStore.allItems` ordering logic.
     */
    fun orderedItems(combined: List<DictionaryItem>, customOrder: List<String>): List<DictionaryItem> {
        if (customOrder.isEmpty()) return combined
        val positions = customOrder.withIndex().associate { (index, id) -> id to index }
        return combined.withIndex()
            .sortedBy { (offset, item) -> positions[item.id] ?: (customOrder.size + offset) }
            .map { it.value }
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
