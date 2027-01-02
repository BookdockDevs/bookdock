package app.bookdock.android.data.device

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.sha256Hex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class OpeningReplacementRules(
    private val onLateRefresh: ((String) -> Unit)? = null,
) {
    private val cached = CompletableDeferred<String>()
    private var refreshed: String? = null
    private var frozen: String? = null

    fun publishCached(rules: String) {
        cached.complete(rules)
    }

    fun publishRefresh(rules: String) {
        val lateDiff = synchronized(this) {
            refreshed = rules
            val active = frozen
            active != null && active != rules
        }
        if (lateDiff) onLateRefresh?.invoke(rules)
    }

    suspend fun freeze(): String {
        val initial = cached.await()
        return synchronized(this) {
            frozen ?: (refreshed ?: initial).also { frozen = it }
        }
    }
}

internal class ReadingReplacementStore(private val filesDir: File) {
    fun cachedEffectiveRules(
        content: ReadingContent,
        account: ServerAccount?,
        rulesStore: ReadingRulesStore? = null,
        orderSync: app.bookdock.android.data.ReadingOrderSync? = null,
        prefetchedRulesJson: String? = null,
        loadGlobalCatalog: ((ServerAccount) -> JSONArray?)? = null,
    ): String {
        val globalCatalog: (ServerAccount) -> JSONArray? =
            loadGlobalCatalog ?: { rulesStore?.loadCatalogJson(RuleResource.REPLACEMENTS, it) }
        val cache = account?.let { cacheFile(it, content) }
        val prefetched = prefetchedRulesJson?.let { readJson { JSONArray(it) } }
        val cached = prefetched ?: when {
            content is ReadingContent.Device && account != null ->
                globalCatalog(account)
                    ?: cache?.let { readJson { JSONArray(it.readText()) } }
            content is ReadingContent.Server ->
                cache?.let { readJson { JSONArray(it.readText()) } }
                    ?: account?.let(globalCatalog)
            else -> cache?.let { readJson { JSONArray(it.readText()) } }
        }
        val device = if (content is ReadingContent.Device) {
            readJson { JSONObject(File(filesDir, "reading-rules.json").readText()) }
        } else null
        return effectiveRules(content, cached, device, account, rulesStore, orderSync).toString()
    }

    suspend fun open(
        content: ReadingContent,
        server: BookDockServer?,
        account: ServerAccount?,
        offline: Boolean,
        opening: OpeningReplacementRules,
        rulesStore: ReadingRulesStore? = null,
        orderSync: app.bookdock.android.data.ReadingOrderSync? = null,
        prefetchedRulesJson: String? = null,
    ) = withContext(Dispatchers.IO) {
        val bookId = (content as? ReadingContent.Server)?.bookId
        val cache = account?.let { cacheFile(it, content) }
        val prefetched = if (content is ReadingContent.Server) {
            prefetchedRulesJson?.let { readJson { JSONArray(it) } }
        } else null
        val cached = prefetched ?: when {
            content is ReadingContent.Device && account != null && rulesStore != null ->
                rulesStore.loadCatalogJson(RuleResource.REPLACEMENTS, account)
                    ?: cache?.let { readJson { JSONArray(it.readText()) } }
            content is ReadingContent.Server ->
                cache?.let { readJson { JSONArray(it.readText()) } }
                    ?: account?.let { rulesStore?.loadCatalogJson(RuleResource.REPLACEMENTS, it) }
            else -> cache?.let { readJson { JSONArray(it.readText()) } }
        }
        val device = if (content is ReadingContent.Device) {
            readJson { JSONObject(File(filesDir, "reading-rules.json").readText()) }
        } else null

        fun snapshot(rules: JSONArray?): String =
            effectiveRules(content, rules, device, account, rulesStore, orderSync).toString()

        if (prefetched != null && cache != null) {
            writeCache(cache, prefetched)
            opening.publishCached(snapshot(prefetched))
            return@withContext
        }
        opening.publishCached(snapshot(cached))
        if (server == null || account == null || cache == null || offline) return@withContext
        try {
            val rules = server.replacementRules(bookId)
            currentCoroutineContext().ensureActive()
            if (server.account != account) return@withContext
            // Device books keep the cached globals for this opening, as on iOS.
            if (content is ReadingContent.Server) {
                opening.publishRefresh(snapshot(rules))
            } else if (content is ReadingContent.Device && rulesStore != null) {
                rulesStore.saveCatalogJson(RuleResource.REPLACEMENTS, account, rules)
                return@withContext
            }
            writeCache(cache, rules)
        } catch (error: ServerException) {
            if (server.account != account || error.isUnauthorized) {
                opening.publishRefresh(snapshot(null))
            } else if (error.isPermissionOrMissing) {
                opening.publishRefresh(snapshot(null))
                cache.delete()
                if (content is ReadingContent.Device) rulesStore?.clearCatalogCache(RuleResource.REPLACEMENTS, account)
            }
        }
    }

    suspend fun exportRules(
        content: ReadingContent.Device,
        server: BookDockServer?,
        account: ServerAccount?,
        rulesStore: ReadingRulesStore? = null,
        orderSync: app.bookdock.android.data.ReadingOrderSync? = null,
    ): String {
        val globals = server?.replacementRules(null)
        check(server?.account == account)
        val file = File(filesDir, "reading-rules.json")
        return effectiveRules(
            content,
            globals,
            if (file.exists()) JSONObject(file.readText()) else null,
            account,
            rulesStore,
            orderSync,
        ).toString()
    }

    fun deviceManagementRules(
        content: ReadingContent.Device,
        rulesStore: ReadingRulesStore,
        account: ServerAccount?,
        orderSync: app.bookdock.android.data.ReadingOrderSync?,
        accountGlobals: List<ReaderReplacementRule>,
    ): List<ReaderReplacementRule> {
        val device = rulesStore.deviceRules()
        val overrides = device.overrides[content.bookKey].orEmpty()
        val local = device.replacements.filter { rule ->
            (rule.matchType == "pattern" && rule.bookId.isNullOrEmpty()) ||
                rule.bookId.equals(content.bookId, ignoreCase = true)
        }
        val globals = accountGlobals.filter { it.matchType == "pattern" && it.bookId.isNullOrEmpty() }
        val merged = ReadingRulesStore.mergedRules(
            device = local,
            accountRules = globals,
            uploads = device.uploadedReplacements,
            account = account,
            idOf = { it.id },
        )
        val ordered = rulesStore.orderedRules(merged, RuleResource.REPLACEMENTS, account, orderSync) { it.id }
        return ordered.map { rule ->
            val isGlobal = rule.matchType == "pattern" && rule.bookId.isNullOrEmpty()
            val overrideValue = if (isGlobal) overrides[rule.id] else null
            rule.copy(
                effectiveEnabled = if (isGlobal) overrideValue else null,
                hasOverride = isGlobal && overrideValue != null,
                locationAvailable = if (rule.matchType == "point" && rule.revisionId != content.revisionId) false else rule.locationAvailable,
            )
        }
    }

    internal fun editedServerRules(
        content: ReadingContent.Server,
        rules: List<ReaderReplacementRule>,
        rulesStore: ReadingRulesStore? = null,
        orderSync: app.bookdock.android.data.ReadingOrderSync? = null,
    ): String {
        val raw = JSONArray().apply { rules.forEach { put(it.toJson()) } }
        writeCache(cacheFile(content.account, content), raw)
        return effectiveRules(content, raw, null, content.account, rulesStore, orderSync).toString()
    }

    internal fun cacheFile(account: ServerAccount, content: ReadingContent): File {
        val key = if (content is ReadingContent.Server) {
            sha256Hex("${content.bookId}\u0000${content.revisionId}")
        } else "globals"
        return File(filesDir, "replacement-cache/${account.scopeKey}/$key.json")
    }

    private fun writeCache(file: File, rules: JSONArray) {
        try {
            Files.createDirectories(file.parentFile!!.toPath())
            val temporary = Files.createTempFile(file.parentFile!!.toPath(), "rules-", ".tmp")
            try {
                Files.write(temporary, rules.toString().toByteArray(Charsets.UTF_8))
                Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temporary)
            }
        } catch (_: IOException) {
            // Reading can still use the fetched rules if the cache cannot be written.
        }
    }

    private inline fun <T> readJson(read: () -> T): T? = try {
        read()
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    companion object {
        internal fun effectiveRules(
            content: ReadingContent,
            accountRules: JSONArray?,
            deviceRules: JSONObject?,
            account: ServerAccount? = null,
            rulesStore: ReadingRulesStore? = null,
            orderSync: app.bookdock.android.data.ReadingOrderSync? = null,
        ): JSONArray {
            val collected = mutableListOf<JSONObject>()
            fun collect(
                rules: JSONArray?,
                bookId: String?,
                globalOnly: Boolean,
                overrides: JSONObject? = null,
                skipIds: Set<String> = emptySet(),
            ) {
                if (rules == null) return
                for (index in 0 until rules.length()) {
                    val original = rules.optJSONObject(index) ?: continue
                    val id = original.optString("id")
                    if (id.isEmpty() || id in skipIds) continue
                    val scope = (original.opt("bookId") as? String).orEmpty()
                    val pattern = original.optString("matchType") == "pattern"
                    val global = pattern && scope.isEmpty()
                    if (!global && (globalOnly || scope.isEmpty() || !scope.equals(bookId, ignoreCase = true))) continue
                    val enabled = if (content is ReadingContent.Device) {
                        (if (global) overrides?.opt(id) as? Boolean else null) ?: original.optBoolean("enabled")
                    } else {
                        original.opt("effectiveEnabled") as? Boolean ?: original.optBoolean("enabled")
                    }
                    if (!enabled) continue
                    when (original.optString("matchType")) {
                        "pattern" -> if ((original.opt("pattern") as? String).isNullOrEmpty()) continue
                        "point" -> {
                            if (!original.optBoolean("locationAvailable", true)) continue
                            val revision = original.opt("revisionId") as? String
                            if (revision != null && revision != content.revisionId) continue
                            if (content is ReadingContent.Device && revision == null) continue
                        }
                        else -> continue
                    }
                    collected.add(JSONObject(original.toString()).put("effectiveEnabled", true))
                }
            }
            when (content) {
                is ReadingContent.Device -> {
                    val overrides = deviceRules?.optJSONObject("overrides")?.optJSONObject(content.bookKey)
                    val uploadedIds = buildSet {
                        if (account != null && deviceRules != null) {
                            val parsed = DeviceRules.fromJson(deviceRules)
                            parsed.uploadedReplacements.forEach { (localId, ref) ->
                                if (ref.matches(account)) add(localId)
                            }
                        }
                    }
                    collect(accountRules, null, globalOnly = true, overrides = overrides)
                    collect(
                        deviceRules?.optJSONArray("replacements"),
                        content.bookId,
                        globalOnly = false,
                        overrides = overrides,
                        skipIds = uploadedIds,
                    )
                }
                is ReadingContent.Server -> collect(accountRules, content.bookId, globalOnly = false)
                ReadingContent.BundledSample -> Unit
            }
            val ordered = if (rulesStore != null) {
                rulesStore.orderedRules(collected, RuleResource.REPLACEMENTS, account, orderSync) { it.optString("id") }
            } else {
                collected
            }
            return JSONArray().apply { ordered.forEach { put(it) } }
        }
    }
}
