package app.bookdock.android.data.device

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.ResourceOrderDraft
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.sha256Hex
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.regex.Pattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class RuleResource(val wire: String) {
    TOC("toc-rules"),
    REPLACEMENTS("replacements"),
}

internal class RuleCatalogCache(private val directory: File, private val filesDir: File) {
    private var active: ServerAccount? = null

    fun file(resource: RuleResource, account: ServerAccount): File =
        File(directory, sha256Hex("${account.instanceUrl}\u0000${account.userId}\u0000${resource.wire}") + ".json")

    @Synchronized
    fun switchAccount(next: ServerAccount?) {
        val previous = active
        active = next
        if (previous == null || previous == next) return
        RuleResource.entries.forEach { file(it, previous).delete() }
        // Older versions also kept account globals beside per-book offline snapshots.
        File(filesDir, "replacement-cache/${previous.scopeKey}/globals.json").delete()
    }

    @Synchronized
    fun save(resource: RuleResource, account: ServerAccount, write: (File) -> Unit) {
        if (account == active) write(file(resource, account))
    }
}

data class DeviceTocPattern(
    val level: Int,
    val regex: String,
    val replacement: String? = null,
    val enabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("level", level)
        .put("regex", regex)
        .put("replacement", if (replacement.isNullOrEmpty()) JSONObject.NULL else replacement)
        .put("enabled", enabled)

    companion object {
        fun fromJson(obj: JSONObject): DeviceTocPattern? {
            val regex = obj.optString("regex").takeIf { it.isNotEmpty() } ?: return null
            val level = obj.optInt("level", 1).coerceAtLeast(1)
            val replacement = if (obj.isNull("replacement")) null else obj.optString("replacement")
            return DeviceTocPattern(
                level = level,
                regex = regex,
                replacement = replacement,
                enabled = obj.optBoolean("enabled", true),
            )
        }
    }
}

data class DeviceTocSelection(
    val patterns: List<DeviceTocPattern>? = null,
    val label: String? = null,
    val auto: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("auto", auto)
        .apply {
            if (patterns != null) {
                put("patterns", JSONArray().apply { patterns.forEach { put(it.toJson()) } })
            } else {
                put("patterns", JSONObject.NULL)
            }
            if (label != null) put("label", label) else put("label", JSONObject.NULL)
        }
}

data class DeviceTocRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val enabled: Boolean = true,
    val patterns: List<DeviceTocPattern>,
    val seedKey: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("enabled", enabled)
        .put("patterns", JSONArray().apply { patterns.forEach { put(it.toJson()) } })
        .apply {
            if (seedKey != null) put("seedKey", seedKey)
        }

    companion object {
        fun fromJson(obj: JSONObject): DeviceTocRule? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name").takeIf { it.isNotBlank() } ?: return null
            val arr = obj.optJSONArray("patterns") ?: return null
            val patterns = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(DeviceTocPattern::fromJson)?.let(::add)
                }
            }
            if (patterns.isEmpty()) return null
            return DeviceTocRule(
                id = id,
                name = name,
                enabled = obj.optBoolean("enabled", true),
                patterns = patterns,
                seedKey = if (obj.isNull("seedKey")) null else obj.optString("seedKey").takeIf { it.isNotBlank() },
            )
        }
    }
}

data class InstanceTocRule(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val sortOrder: Int,
    val patterns: List<DeviceTocPattern>,
    val builtIn: Boolean,
    val mine: Boolean,
    val availability: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("enabled", enabled)
        .put("sortOrder", sortOrder)
        .put("patterns", JSONArray().apply { patterns.forEach { put(it.toJson()) } })
        .put("builtIn", builtIn)
        .put("mine", mine)
        .put("availability", availability)
        .put("createdAt", createdAt)
        .put("updatedAt", updatedAt)

    companion object {
        fun fromJson(obj: JSONObject): InstanceTocRule? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name").takeIf { it.isNotBlank() } ?: return null
            val arr = obj.optJSONArray("patterns") ?: return null
            val patterns = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let(DeviceTocPattern::fromJson)?.let(::add)
                }
            }
            if (patterns.isEmpty()) return null
            return InstanceTocRule(
                id = id,
                name = name,
                enabled = obj.optBoolean("enabled", true),
                sortOrder = obj.optInt("sortOrder", 0),
                patterns = patterns,
                builtIn = obj.optBoolean("builtIn", false),
                mine = obj.optBoolean("mine", true),
                availability = obj.optString("availability", "user").ifBlank { "user" },
                createdAt = obj.optLong("createdAt", 0L),
                updatedAt = obj.optLong("updatedAt", 0L),
            )
        }
    }
}

data class ReaderReplacementRule(
    val id: String,
    val matchType: String,
    val pattern: String? = null,
    val replacement: String? = null,
    val isRegex: Boolean = false,
    val applyTo: String = "content",
    val enabled: Boolean = true,
    val effectiveEnabled: Boolean? = null,
    val spineHref: String? = null,
    val textOffset: Int? = null,
    val originalText: String? = null,
    val revisionId: String? = null,
    val bookId: String? = null,
    val locationAvailable: Boolean? = null,
    val name: String? = null,
    val group: String? = null,
    val mine: Boolean? = null,
    val hasOverride: Boolean? = null,
    val availability: String? = null,
    val createdAt: Long? = null,
) {
    val isEffectivelyEnabled: Boolean get() = effectiveEnabled ?: enabled

    fun nextOverrideValue(desired: Boolean): Boolean? =
        if (hasOverride == true && desired == enabled) null else desired

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("matchType", matchType)
        if (pattern != null) put("pattern", pattern)
        if (replacement != null) put("replacement", replacement)
        put("isRegex", isRegex)
        put("applyTo", applyTo)
        put("enabled", enabled)
        if (effectiveEnabled != null) put("effectiveEnabled", effectiveEnabled)
        if (spineHref != null) put("spineHref", spineHref)
        if (textOffset != null) put("textOffset", textOffset)
        if (originalText != null) put("originalText", originalText)
        if (revisionId != null) put("revisionId", revisionId)
        if (bookId != null) put("bookId", bookId)
        if (locationAvailable != null) put("locationAvailable", locationAvailable)
        if (name != null) put("name", name)
        if (group != null) put("group", group)
        if (mine != null) put("mine", mine)
        if (hasOverride != null) put("hasOverride", hasOverride)
        if (availability != null) put("availability", availability)
        if (createdAt != null) put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderReplacementRule? {
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
            val matchType = obj.optString("matchType").takeIf { it.isNotBlank() } ?: return null
            return ReaderReplacementRule(
                id = id,
                matchType = matchType,
                pattern = obj.optStringOrNull("pattern"),
                replacement = if (obj.has("replacement") && !obj.isNull("replacement")) obj.optString("replacement") else null,
                isRegex = obj.optBoolean("isRegex", false),
                applyTo = obj.optString("applyTo", "content").ifBlank { "content" },
                enabled = obj.optBoolean("enabled", true),
                effectiveEnabled = if (obj.has("effectiveEnabled") && !obj.isNull("effectiveEnabled")) obj.optBoolean("effectiveEnabled") else null,
                spineHref = obj.optStringOrNull("spineHref"),
                textOffset = if (obj.has("textOffset") && !obj.isNull("textOffset")) obj.optInt("textOffset") else null,
                originalText = obj.optStringOrNull("originalText"),
                revisionId = obj.optStringOrNull("revisionId"),
                bookId = obj.optStringOrNull("bookId"),
                locationAvailable = if (obj.has("locationAvailable") && !obj.isNull("locationAvailable")) obj.optBoolean("locationAvailable") else null,
                name = obj.optStringOrNull("name"),
                group = obj.optStringOrNull("group"),
                mine = if (obj.has("mine") && !obj.isNull("mine")) obj.optBoolean("mine") else null,
                hasOverride = if (obj.has("hasOverride") && !obj.isNull("hasOverride")) obj.optBoolean("hasOverride") else null,
                availability = obj.optStringOrNull("availability"),
                createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null,
            )
        }
    }
}

data class DeviceTxtChapter(
    val title: String,
    val level: Int,
    val wordCount: Int? = null,
)

data class TocRulePreviewResult(
    val chapters: List<DeviceTxtChapter>,
    val totalChapters: Int,
    val currentTotalChapters: Int = 0,
    val fallback: Boolean = false,
)

data class DeviceRules(
    val toc: List<DeviceTocRule> = emptyList(),
    val tocSeeded: Boolean = false,
    val replacements: List<ReaderReplacementRule> = emptyList(),
    val overrides: Map<String, Map<String, Boolean>> = emptyMap(),
    val uploadedToc: Map<String, AccountReadingResourceRef> = emptyMap(),
    val uploadedReplacements: Map<String, AccountReadingResourceRef> = emptyMap(),
) {
    val localToc: List<DeviceTocRule> get() = toc.filter { it.id !in uploadedToc }
    val localReplacements: List<ReaderReplacementRule> get() = replacements.filter { it.id !in uploadedReplacements }

    fun toJson(): JSONObject = JSONObject().apply {
        put("toc", JSONArray().apply { toc.forEach { put(it.toJson()) } })
        put("tocSeeded", tocSeeded)
        put("replacements", JSONArray().apply { replacements.forEach { put(it.toJson()) } })
        put(
            "overrides",
            JSONObject().apply {
                overrides.forEach { (bookKey, map) ->
                    put(bookKey, JSONObject().apply { map.forEach { (ruleId, value) -> put(ruleId, value) } })
                }
            },
        )
        put(
            "uploadedToc",
            JSONObject().apply { uploadedToc.forEach { (localId, ref) -> put(localId, ref.toJson()) } },
        )
        put(
            "uploadedReplacements",
            JSONObject().apply { uploadedReplacements.forEach { (localId, ref) -> put(localId, ref.toJson()) } },
        )
    }

    companion object {
        fun fromJson(obj: JSONObject): DeviceRules {
            val tocArr = obj.optJSONArray("toc")
            val toc = buildList {
                if (tocArr != null) {
                    for (i in 0 until tocArr.length()) {
                        tocArr.optJSONObject(i)?.let(DeviceTocRule::fromJson)?.let(::add)
                    }
                }
            }
            val repArr = obj.optJSONArray("replacements")
            val replacements = buildList {
                if (repArr != null) {
                    for (i in 0 until repArr.length()) {
                        repArr.optJSONObject(i)?.let(ReaderReplacementRule::fromJson)?.let(::add)
                    }
                }
            }
            val overridesObj = obj.optJSONObject("overrides")
            val overrides = buildMap {
                overridesObj?.keys()?.forEach { bookKey ->
                    val bookMapObj = overridesObj.optJSONObject(bookKey) ?: return@forEach
                    val map = buildMap {
                        bookMapObj.keys().forEach { ruleId ->
                            val raw = bookMapObj.opt(ruleId)
                            if (raw is Boolean) put(ruleId, raw)
                        }
                    }
                    if (map.isNotEmpty()) put(bookKey, map)
                }
            }
            fun parseUploads(name: String): Map<String, AccountReadingResourceRef> {
                val mapObj = obj.optJSONObject(name) ?: return emptyMap()
                return buildMap {
                    mapObj.keys().forEach { localId ->
                        mapObj.optJSONObject(localId)?.let(AccountReadingResourceRef::fromJson)?.let {
                            put(localId, it)
                        }
                    }
                }
            }
            return DeviceRules(
                toc = toc,
                tocSeeded = obj.optBoolean("tocSeeded", false),
                replacements = replacements,
                overrides = overrides,
                uploadedToc = parseUploads("uploadedToc"),
                uploadedReplacements = parseUploads("uploadedReplacements"),
            )
        }
    }
}

sealed class ReadingRuleValidationException(message: String) : IOException(message) {
    class InvalidInput(message: String = "Invalid rule input") : ReadingRuleValidationException(message)
    class TooLarge : ReadingRuleValidationException("Rule file exceeds 2 MB limit")
    class Unavailable(message: String = "Resource unavailable") : ReadingRuleValidationException(message)
}

/**
 * Shared device-local persistence, seeding, caching, ordering, upload tracking,
 * and JSON transfer base for BOTH TOC rules and text replacement rules.
 * Mirrors iOS `ReadingRules` (`ReadingRules.swift`).
 */
class ReadingRulesStore(context: Context) {
    private val appContext = context.applicationContext
    private val filesDir: File = appContext.filesDir
    private val rulesFile: File = File(filesDir, "reading-rules.json")
    internal val catalogs = RuleCatalogCache(File(appContext.cacheDir, "RuleCatalogs"), filesDir)
    private val exportCacheDir: File = File(appContext.cacheDir, "rule-exports")
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun deviceRules(): DeviceRules = synchronized(lock) {
        if (!rulesFile.isFile) return DeviceRules()
        val raw = runCatching { rulesFile.readText(Charsets.UTF_8) }.getOrNull() ?: return DeviceRules()
        return runCatching { DeviceRules.fromJson(JSONObject(raw)) }.getOrDefault(DeviceRules())
    }

    fun seededDeviceRules(): DeviceRules = synchronized(lock) {
        val current = deviceRules()
        if (current.tocSeeded) return current
        val nextToc = current.toc.toMutableList()
        for (preset in SEED_TOC_RULES) {
            val exists = nextToc.any {
                it.seedKey == preset.seedKey || (it.name == preset.name && it.patterns == preset.patterns)
            }
            if (!exists) {
                nextToc.add(
                    DeviceTocRule(
                        name = preset.name,
                        enabled = true,
                        patterns = preset.patterns,
                        seedKey = preset.seedKey,
                    ),
                )
            }
        }
        val updated = current.copy(toc = nextToc, tocSeeded = true)
        writeAtomic(rulesFile, updated.toJson().toString())
        updated
    }

    fun restoreBuiltInDeviceTocRules(): Int {
        var added = 0
        editDeviceRules { current ->
            val nextToc = current.toc.toMutableList()
            for (preset in SEED_TOC_RULES) {
                if (nextToc.none { it.seedKey == preset.seedKey }) {
                    nextToc.add(
                        DeviceTocRule(
                            name = preset.name,
                            enabled = true,
                            patterns = preset.patterns,
                            seedKey = preset.seedKey,
                        ),
                    )
                    added += 1
                }
            }
            current.copy(toc = nextToc, tocSeeded = true)
        }
        return added
    }

    fun editDeviceRules(transform: (DeviceRules) -> DeviceRules): DeviceRules = synchronized(lock) {
        val current = deviceRules()
        val next = transform(current)
        validateDeviceRules(next)
        writeAtomic(rulesFile, next.toJson().toString())
        next
    }

    private fun validateDeviceRules(rules: DeviceRules) {
        if (rules.toc.map { it.id }.toSet().size != rules.toc.size) {
            throw ReadingRuleValidationException.InvalidInput("Duplicate TOC rule ID")
        }
        if (rules.replacements.map { it.id }.toSet().size != rules.replacements.size) {
            throw ReadingRuleValidationException.InvalidInput("Duplicate replacement rule ID")
        }
        for (rule in rules.toc) {
            if (rule.name.trim().isEmpty() || rule.patterns.isEmpty()) {
                throw ReadingRuleValidationException.InvalidInput("TOC rule name and patterns required")
            }
            rule.patterns.forEachIndexed { index, pattern ->
                if (pattern.level != index + 1 || pattern.regex.isEmpty() || !isValidRegex(pattern.regex)) {
                    throw ReadingRuleValidationException.InvalidInput("Invalid TOC pattern at level ${index + 1}")
                }
            }
        }
        for (rule in rules.replacements) {
            when (rule.matchType) {
                "pattern" -> {
                    val pat = rule.pattern
                    if (pat.isNullOrEmpty() || (rule.isRegex && !isValidRegex(pat))) {
                        throw ReadingRuleValidationException.InvalidInput("Invalid replacement pattern")
                    }
                }
                "point" -> {
                    if (rule.bookId.isNullOrBlank() ||
                        rule.revisionId.isNullOrBlank() ||
                        rule.spineHref.isNullOrBlank() ||
                        (rule.textOffset ?: -1) < 0 ||
                        rule.originalText.isNullOrEmpty()
                    ) {
                        throw ReadingRuleValidationException.InvalidInput("Invalid point replacement rule")
                    }
                }
                else -> throw ReadingRuleValidationException.InvalidInput("Unknown matchType")
            }
        }
    }

    fun rememberUpload(
        localId: String,
        reference: AccountReadingResourceRef,
        resource: RuleResource,
        account: ServerAccount,
    ) {
        editDeviceRules { current ->
            when (resource) {
                RuleResource.TOC -> current.copy(uploadedToc = current.uploadedToc + (localId to reference))
                RuleResource.REPLACEMENTS -> {
                    val nextOverrides = current.overrides.mapValues { (_, bookMap) ->
                        val enabled = bookMap[localId] ?: return@mapValues bookMap
                        (bookMap - localId) + (reference.id to enabled)
                    }
                    current.copy(
                        uploadedReplacements = current.uploadedReplacements + (localId to reference),
                        overrides = nextOverrides,
                    )
                }
            }
        }
        val currentOrder = loadOrder(resource, account)
        if (currentOrder != null && localId in currentOrder) {
            val updated = currentOrder.filterNot { it == reference.id }.map { if (it == localId) reference.id else it }
            saveOrder(updated, resource, account)
        }
    }

    private fun orderKey(resource: RuleResource, account: ServerAccount): String =
        "ruleOrder." + sha256Hex("${account.instanceUrl}\u0000${account.userId}\u0000${resource.wire}")

    fun loadOrder(resource: RuleResource, account: ServerAccount?): List<String>? {
        if (account == null) return null
        val raw = prefs.getString(orderKey(resource, account), null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }
        }.getOrNull()
    }

    fun saveOrder(ids: List<String>?, resource: RuleResource, account: ServerAccount) {
        prefs.edit {
            val key = orderKey(resource, account)
            if (ids == null) remove(key) else putString(key, JSONArray(ids).toString())
        }
    }

    fun <T> orderedRules(
        rules: List<T>,
        resource: RuleResource,
        account: ServerAccount?,
        orderSync: ReadingOrderSync?,
        idOf: (T) -> String,
    ): List<T> {
        if (account == null) return rules
        val pendingKey = ReadingOrderSync.key(account.scopeKey, resource.wire)
        val order = loadOrder(resource, account) ?: orderSync?.pendingOrder(pendingKey) ?: return rules
        val indexed = LinkedHashMap<String, T>(rules.size)
        for (rule in rules) indexed.putIfAbsent(idOf(rule), rule)
        return ResourceOrderDraft.reordered(rules.map(idOf), order).mapNotNull { indexed[it] }
    }

    // --- Account rule catalog cache (caches/RuleCatalogs/<sha256>.json) ---

    fun saveCatalogJson(resource: RuleResource, account: ServerAccount, array: JSONArray) {
        catalogs.save(resource, account) { file -> runCatching { writeAtomic(file, array.toString()) } }
    }

    fun loadCatalogJson(resource: RuleResource, account: ServerAccount): JSONArray? {
        val file = catalogs.file(resource, account)
        if (!file.isFile) return null
        return runCatching { JSONArray(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    fun clearCatalogCache(resource: RuleResource, account: ServerAccount) {
        catalogs.file(resource, account).delete()
    }

    fun cachedTocRules(account: ServerAccount): List<InstanceTocRule>? {
        val arr = loadCatalogJson(RuleResource.TOC, account) ?: return null
        return buildList {
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(InstanceTocRule::fromJson)?.let(::add)
        }
    }

    fun cachedGlobalReplacements(account: ServerAccount): List<ReaderReplacementRule>? {
        val arr = loadCatalogJson(RuleResource.REPLACEMENTS, account) ?: return null
        return buildList {
            for (i in 0 until arr.length()) {
                val rule = arr.optJSONObject(i)?.let(ReaderReplacementRule::fromJson) ?: continue
                if (rule.matchType == "pattern" && rule.bookId.isNullOrEmpty()) add(rule)
            }
        }
    }

    // --- JSON import / export (matching @bookdock/shared rule-transfer.ts) ---

    suspend fun readRuleTransferFile(uri: Uri): JSONObject = withContext(Dispatchers.IO) {
        val bytes = appContext.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > MAX_TRANSFER_BYTES) throw ReadingRuleValidationException.TooLarge()
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw ReadingRuleValidationException.InvalidInput("Unable to read file")
        val obj = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: JSONException) {
            throw ReadingRuleValidationException.InvalidInput("Invalid JSON")
        }
        obj
    }

    fun importDeviceRules(resource: RuleResource, envelope: JSONObject) {
        val expectedKind = if (resource == RuleResource.TOC) TOC_TRANSFER_KIND else REPLACEMENT_TRANSFER_KIND
        if (envelope.optString("kind") != expectedKind || envelope.optInt("formatVersion", -1) != TRANSFER_FORMAT_VERSION) {
            throw ReadingRuleValidationException.InvalidInput("Unsupported rule transfer format")
        }
        val items = envelope.optJSONArray("rules")
            ?: throw ReadingRuleValidationException.InvalidInput("Missing rules array")
        editDeviceRules { current ->
            when (resource) {
                RuleResource.TOC -> {
                    val nextToc = current.toc.toMutableList()
                    for (i in 0 until items.length()) {
                        val obj = items.optJSONObject(i) ?: throw ReadingRuleValidationException.InvalidInput()
                        val name = obj.optString("name").trim()
                        if (name.isEmpty() || name.length > 200) throw ReadingRuleValidationException.InvalidInput()
                        val patArr = obj.optJSONArray("patterns") ?: throw ReadingRuleValidationException.InvalidInput()
                        val patterns = buildList {
                            for (j in 0 until patArr.length()) {
                                val p = patArr.optJSONObject(j) ?: throw ReadingRuleValidationException.InvalidInput()
                                val regex = p.optString("regex")
                                val level = p.optInt("level", -1)
                                if (level != j + 1 || regex.isEmpty() || !isValidRegex(regex)) {
                                    throw ReadingRuleValidationException.InvalidInput("Invalid TOC pattern")
                                }
                                add(
                                    DeviceTocPattern(
                                        level = level,
                                        regex = regex,
                                        replacement = if (p.isNull("replacement")) null else p.optString("replacement"),
                                        enabled = p.optBoolean("enabled", true),
                                    ),
                                )
                            }
                        }
                        if (patterns.isEmpty()) throw ReadingRuleValidationException.InvalidInput()
                        nextToc.add(
                            DeviceTocRule(
                                id = UUID.randomUUID().toString(),
                                name = name,
                                enabled = obj.optBoolean("enabled", true),
                                patterns = patterns,
                            ),
                        )
                    }
                    current.copy(toc = nextToc)
                }
                RuleResource.REPLACEMENTS -> {
                    val nextReps = current.replacements.toMutableList()
                    for (i in 0 until items.length()) {
                        val obj = items.optJSONObject(i) ?: throw ReadingRuleValidationException.InvalidInput()
                        val pattern = obj.optString("pattern")
                        val isRegex = obj.optBoolean("isRegex", false)
                        val applyTo = obj.optString("applyTo", "content").ifBlank { "content" }
                        if (pattern.isEmpty() || applyTo !in setOf("content", "title", "both") ||
                            (isRegex && !isValidRegex(pattern))
                        ) {
                            throw ReadingRuleValidationException.InvalidInput("Invalid replacement rule")
                        }
                        nextReps.add(
                            ReaderReplacementRule(
                                id = UUID.randomUUID().toString(),
                                matchType = "pattern",
                                pattern = pattern,
                                replacement = if (obj.has("replacement") && !obj.isNull("replacement")) obj.optString("replacement") else null,
                                isRegex = isRegex,
                                applyTo = applyTo,
                                enabled = obj.optBoolean("enabled", true),
                                name = obj.optStringOrNull("name")?.take(200),
                                group = obj.optStringOrNull("group")?.take(200),
                                createdAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    current.copy(replacements = nextReps)
                }
            }
        }
    }

    suspend fun exportDeviceRules(resource: RuleResource, ids: Set<String>? = null): File = withContext(Dispatchers.IO) {
        val current = deviceRules()
        val entries = JSONArray()
        when (resource) {
            RuleResource.TOC -> {
                current.localToc.filter { ids == null || it.id in ids }.forEach { rule ->
                    entries.put(
                        JSONObject()
                            .put("name", rule.name)
                            .put("enabled", rule.enabled)
                            .put("patterns", JSONArray().apply { rule.patterns.forEach { put(it.toJson()) } }),
                    )
                }
            }
            RuleResource.REPLACEMENTS -> {
                current.localReplacements
                    .filter { (ids == null || it.id in ids) && it.matchType == "pattern" && it.bookId.isNullOrEmpty() && !it.pattern.isNullOrEmpty() }
                    .forEach { rule ->
                        entries.put(
                            JSONObject()
                                .put("pattern", rule.pattern)
                                .put("replacement", rule.replacement ?: JSONObject.NULL)
                                .put("isRegex", rule.isRegex)
                                .put("applyTo", rule.applyTo)
                                .put("enabled", rule.enabled)
                                .put("name", rule.name ?: JSONObject.NULL)
                                .put("group", rule.group ?: JSONObject.NULL),
                        )
                    }
            }
        }
        val envelope = JSONObject()
            .put("kind", if (resource == RuleResource.TOC) TOC_TRANSFER_KIND else REPLACEMENT_TRANSFER_KIND)
            .put("formatVersion", TRANSFER_FORMAT_VERSION)
            .put("rules", entries)
        val bytes = envelope.toString(2).toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_TRANSFER_BYTES) throw ReadingRuleValidationException.TooLarge()
        exportCacheDir.mkdirs()
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        exportCacheDir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.deleteRecursively() }
        val file = File(exportCacheDir, "${resource.wire}.json")
        writeAtomic(file, String(bytes, Charsets.UTF_8))
        file
    }

    private fun writeAtomic(target: File, content: String) {
        target.parentFile?.mkdirs()
        val temp = File.createTempFile("rules-", ".tmp", target.parentFile)
        try {
            temp.writeText(content, Charsets.UTF_8)
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: IOException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
    }

    companion object {
        private const val PREFS_NAME = "bookdock_reading_rules"
        const val TOC_TRANSFER_KIND = "bookdock.toc-rules"
        const val REPLACEMENT_TRANSFER_KIND = "bookdock.text-replacements"
        const val TRANSFER_FORMAT_VERSION = 1
        const val MAX_TRANSFER_BYTES = 2 * 1024 * 1024

        // Mirror of packages/shared/src/toc-presets.ts (SEED_TOC_RULES).
        val SEED_TOC_RULES: List<DeviceTocRule> = listOf(
            DeviceTocRule(
                id = "seed-toc-zh-hierarchy",
                name = "中文网文（卷·章）",
                enabled = true,
                seedKey = "toc.zh-hierarchy",
                patterns = listOf(
                    DeviceTocPattern(
                        level = 1,
                        regex = """^[ \t　]{0,4}(?:【|\[|〖)?(?:第\s{0,4}[\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+?\s{0,4}(?:卷|部(?![分是门落赛游]))|(?<!（)卷\s{0,4}[\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+|[上中下][部卷]|终卷|最终卷)(?:】|\]|〗)?(?:[\s:：、_—\-].{0,30}|[^\n。，；]{0,30})$""",
                        replacement = null,
                        enabled = true,
                    ),
                    DeviceTocPattern(
                        level = 2,
                        regex = """^[ \t　]{0,4}(?:【|\[|〖)?(?:[引楔]子|[引序前]言|自序|序文|序章|正文(?!完|结)|[末终]章|大结局|后记|尾声|番外|外[篇传]|后篇|扉页|.{0,4}感言|第\s{0,4}[\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]+?\s{0,4}(?:章|回(?![合来事去])|节(?!课)|篇(?!张)|话|集(?![合和])))(?:】|\]|〗)?(?:[\s:：、_—\-].{0,35}|[^\n。，；]{0,35})$""",
                        replacement = null,
                        enabled = true,
                    ),
                ),
            ),
            DeviceTocRule(
                id = "seed-toc-numeric",
                name = "数字/大写数字 分隔符 标题",
                enabled = true,
                seedKey = "toc.numeric",
                patterns = listOf(
                    DeviceTocPattern(
                        level = 1,
                        regex = """^[ \t　]{0,4}(?:\d{1,5}[:：,.， 、_—\-]|[〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]{1,8}章?[ 、_—\-]).{1,30}$""",
                        replacement = null,
                        enabled = true,
                    ),
                ),
            ),
            DeviceTocRule(
                id = "seed-toc-en",
                name = "English Chapter/Section/Part",
                enabled = true,
                seedKey = "toc.en",
                patterns = listOf(
                    DeviceTocPattern(
                        level = 1,
                        regex = """^[ \t　]{0,4}(?:[Cc]hapter|[Ss]ection|[Pp]art|ＰＡＲＴ|[Nn][oO][.、]|[Ee]pisode)\s{0,4}\d{1,4}.{0,30}$""",
                        replacement = null,
                        enabled = true,
                    ),
                ),
            ),
        )

        fun isValidRegex(pattern: String): Boolean = runCatching {
            Pattern.compile(pattern, Pattern.MULTILINE)
            true
        }.getOrDefault(false)

        fun deduplicatedLocalToc(local: List<DeviceTocRule>, remote: List<InstanceTocRule>): List<DeviceTocRule> =
            if (remote.isEmpty()) local else local.filter { it.seedKey == null }

        fun <T> mergedRules(
            device: List<T>,
            accountRules: List<T>,
            uploads: Map<String, AccountReadingResourceRef>,
            account: ServerAccount?,
            idOf: (T) -> String,
        ): List<T> {
            val localIds = device.map(idOf).toSet()
            val mounted = if (account == null) emptyMap() else {
                uploads.filter { (localId, ref) -> ref.matches(account) && localId in localIds }
                    .mapValues { it.value.id }
            }
            val mountedIds = mounted.values.toSet()
            val remoteById = LinkedHashMap<String, T>()
            for (rule in accountRules) remoteById.putIfAbsent(idOf(rule), rule)
            val remaining = accountRules.filterNot { idOf(it) in mountedIds }
            val mappedDevice = device.mapNotNull { rule ->
                val localId = idOf(rule)
                val accountId = mounted[localId]
                if (accountId != null) {
                    remoteById.remove(accountId)
                } else if (localId !in uploads) {
                    rule
                } else {
                    null
                }
            }
            return remaining + mappedDevice
        }

        fun parseServerTocPreview(obj: JSONObject): TocRulePreviewResult {
            val total = obj.optInt("totalChapters", 0)
            val currentTotal = obj.optInt("currentTotalChapters", 0)
            val fallback = obj.optBoolean("fallback", false)
            val arr = obj.optJSONArray("chapters")
            val chapters = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val title = item.optString("title").takeIf { it.isNotBlank() } ?: continue
                        val level = item.optInt("level", 1).coerceAtLeast(1)
                        val wordCount = if (item.has("wordCount") && !item.isNull("wordCount")) item.optInt("wordCount") else null
                        add(DeviceTxtChapter(title = title, level = level, wordCount = wordCount))
                    }
                }
            }
            return TocRulePreviewResult(
                chapters = chapters,
                totalChapters = if (total > 0) total else chapters.size,
                currentTotalChapters = currentTotal,
                fallback = fallback,
            )
        }
    }
}

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null
