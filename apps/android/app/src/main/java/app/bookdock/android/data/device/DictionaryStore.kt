package app.bookdock.android.data.device

import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.DictionaryExport
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryItem
import app.bookdock.android.model.DictionaryLibrary
import app.bookdock.android.model.DictionaryOrderHelper
import app.bookdock.android.model.DictionaryPreset
import app.bookdock.android.model.DictionaryResult
import app.bookdock.android.model.DictionaryRuleFile
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.sha256Hex
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Preferences abstraction backing [DictionaryStore] so store logic is JVM-unit-testable.
 */
interface DictionaryPrefsAccess {
    fun loadLast(key: String): String?
    fun saveLast(key: String, id: String?)
    fun loadOrder(key: String): List<String>
    fun saveOrder(key: String, ids: List<String>)
    fun loadProxyRevision(key: String, itemId: String): String?
    fun saveProxyRevision(key: String, itemId: String, revision: String?)
}

class AndroidDictionaryPrefsAccess(
    private val preferences: DevicePreferences,
) : DictionaryPrefsAccess {
    override fun loadLast(key: String): String? = preferences.loadDictionaryLast(key)
    override fun saveLast(key: String, id: String?) = preferences.saveDictionaryLast(key, id)
    override fun loadOrder(key: String): List<String> = preferences.loadDictionaryOrder(key)
    override fun saveOrder(key: String, ids: List<String>) = preferences.saveDictionaryOrder(key, ids)
    override fun loadProxyRevision(key: String, itemId: String): String? =
        preferences.loadDictionaryProxyRevision(key, itemId)
    override fun saveProxyRevision(key: String, itemId: String, revision: String?) =
        preferences.saveDictionaryProxyRevision(key, itemId, revision)
}

/**
 * Server operations required by [DictionaryStore]. Mirrors `dictionaries.routes.ts`.
 */
interface DictionaryServerGateway {
    val account: ServerAccount?
    val instanceHost: String?
    val isOwner: Boolean
    val supportsUploadByPolicy: Boolean?

    suspend fun fetchLibrary(): DictionaryLibrary
    suspend fun fetchAllowUserResourceUpload(): Boolean? = supportsUploadByPolicy
    suspend fun importRules(files: List<DictionaryRuleFile>)
    suspend fun createRule(file: DictionaryRuleFile): DictionaryItem
    suspend fun patchDictionary(id: String, patch: JSONObject)
    suspend fun deleteDictionary(id: String)
    suspend fun reorderDictionaries(ids: List<String>)
    suspend fun restorePresets()
    suspend fun lookupMdx(id: String, word: String): DictionaryResult
    suspend fun lookupRule(id: String, word: String, revision: String): DictionaryResult
    suspend fun fetchResource(id: String, key: String): ByteArray
    suspend fun uploadMdxFiles(files: List<File>)
    suspend fun exportArchive(ids: List<String>, destinationFile: File)
    suspend fun testRule(ruleJson: JSONObject, word: String): DictionaryResult
}

/**
 * Mirrors iOS `DictionaryStore` and `DictionaryFiles.swift`.
 * Handles device-local and account-scoped dictionaries, offline read-only snapshots,
 * preset restoration, rule import/export, and local/remote MDX bundles.
 */
class DictionaryStore(
    val rootDir: File,
    private val prefs: DictionaryPrefsAccess,
    private val server: DictionaryServerGateway?,
    private val engineFactory: (DictionarySource) -> DictionaryEngineRunner,
    private val currentAccountProvider: () -> ServerAccount? = { server?.account },
) {
    val account: ServerAccount? = server?.account
    val key: String = if (account != null) {
        sha256Hex("${account.instanceUrl}|${account.userId}")
    } else {
        "device"
    }

    var library: DictionaryLibrary = DictionaryLibrary()
        private set
    var bundles: DictionaryLibrary = DictionaryLibrary()
        private set
    var offline: Boolean = false
        private set
    var canUpload: Boolean = server?.isOwner == true
        private set
    var loadError: String? = null
        private set
    var ready: Boolean = false
        private set
    var customOrder: List<String> = prefs.loadOrder(key)
        private set

    val isOwner: Boolean get() = server?.isOwner == true
    val last: String? get() = prefs.loadLast(key) ?: library.lastUsedId

    val allItems: List<DictionaryItem>
        get() = DictionaryOrderHelper.orderedItems(library.items + bundles.items, customOrder)

    val enabledItems: List<DictionaryItem>
        get() = allItems.filter { it.enabled }

    init {
        bundles = runCatching { readLibrary("bundles") }.getOrNull() ?: DictionaryLibrary()
        val saved = runCatching { readLibrary(key) }.getOrNull()
        if (saved != null) {
            library = saved
            ready = true
        }
    }

    suspend fun checkContext() {
        currentCoroutineContext().ensureActive()
        if (currentAccountProvider() != account) {
            throw CancellationException("Dictionary account context changed")
        }
    }

    suspend fun load() {
        checkContext()
        loadError = null
        bundles = readLibrary("bundles") ?: DictionaryLibrary()
        if (server != null) {
            try {
                // Mirror iOS DictionariesSettingsView.reload(): fetch instanceInfo in parallel for non-owners.
                coroutineScope {
                    val policyDeferred = if (!server.isOwner) {
                        async {
                            try {
                                server.fetchAllowUserResourceUpload()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        }
                    } else {
                        null
                    }
                    try {
                        val fresh = server.fetchLibrary()
                        checkContext()
                        library = fresh
                        offline = false
                        writeLibrary(key, fresh.toOfflineAccountSnapshot())
                        canUpload = if (server.isOwner) {
                            true
                        } else {
                            val allowed = policyDeferred?.await()
                            checkContext()
                            allowed == true
                        }
                    } catch (e: Throwable) {
                        policyDeferred?.cancel()
                        throw e
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                checkContext()
                offline = true
                library = readLibrary(key) ?: DictionaryLibrary()
                if (e !is ServerException.Transport) {
                    loadError = e.message
                }
            }
        } else {
            val saved = readLibrary(key)
            if (saved != null) {
                library = saved
            } else {
                val presets = loadPresets()
                val first = DictionaryLibrary().applyingPresets(presets)
                checkContext()
                val existing = readLibrary(key)
                if (existing != null) {
                    library = existing
                } else {
                    writeLibrary(key, first)
                    library = first
                }
            }
        }
        checkContext()
        ready = true
    }

    fun proxy(item: DictionaryItem): Boolean {
        if (server == null || !item.mine || item.kind != "online") return false
        val rev = item.revision ?: return false
        return prefs.loadProxyRevision(key, item.id) == rev
    }

    fun engineFor(item: DictionaryItem): DictionaryEngineRunner {
        if (item.isBundle) {
            return engineFactory(DictionarySource(files = item.filesIn(rootDir)))
        }
        if (item.isMdx && server != null) {
            return engineFactory(
                DictionarySource(
                    remoteFetcher = DictionaryRemoteResourceFetcher { id, resourceKey ->
                        server.fetchResource(id, resourceKey)
                    },
                    remoteId = item.id,
                ),
            )
        }
        return engineFactory(DictionarySource())
    }

    suspend fun parseRules(bytes: ByteArray): List<DictionaryRuleFile> {
        if (bytes.size > MAX_RULE_FILE_BYTES) throw DictionaryFailure.Invalid("rule file too large")
        val body = try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            throw DictionaryFailure.Invalid("invalid utf8")
        }
        val raw = engineFactory(DictionarySource()).runRaw("import", JSONObject().put("body", body))
        val array = JSONArray(raw)
        return (0 until array.length()).map { i -> DictionaryRuleFile.fromJson(array.getJSONObject(i)) }
    }

    suspend fun loadPresets(): List<DictionaryPreset> {
        val raw = engineFactory(DictionarySource()).runRaw("presets")
        val array = JSONArray(raw)
        return (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            DictionaryPreset(
                id = obj.getString("id"),
                nameEn = if (obj.has("nameEn") && !obj.isNull("nameEn")) obj.optString("nameEn") else null,
                file = DictionaryRuleFile.fromJson(obj.getJSONObject("file")),
            )
        }
    }

    suspend fun installRules(files: List<DictionaryRuleFile>) {
        checkContext()
        if (server != null) {
            if (offline) throw DictionaryFailure.Offline()
            server.importRules(files)
            load()
        } else {
            var updated = library
            for (file in files) updated = updated.appendRule(file)
            persist(updated, bundle = false)
        }
    }

    suspend fun importRuleFiles(payloads: List<ByteArray>) {
        val values = mutableListOf<DictionaryRuleFile>()
        for (bytes in payloads) {
            values += parseRules(bytes)
            if (values.size > MAX_IMPORTED_RULES) throw DictionaryFailure.TooLarge()
        }
        checkContext()
        installRules(values)
    }

    suspend fun importBundleFiles(files: List<File>, upload: Boolean) {
        val names = files.map { it.name }
        val main = files.filter { it.extension.equals("mdx", ignoreCase = true) }
        val allowedExts = setOf("mdx", "mdd", "css")
        val invalidNameChars = charArrayOf('"', '\\', '/', '\r', '\n')
        if (files.size > MAX_BUNDLE_FILES ||
            main.size != 1 ||
            names.map { it.lowercase() }.toSet().size != files.size ||
            files.any { it.extension.lowercase() !in allowedExts } ||
            names.any { n -> n.any { it in invalidNameChars } }
        ) {
            throw DictionaryFailure.Invalid("invalid mdx bundle selection")
        }
        if (upload) {
            if (server == null || !canUpload || offline) throw DictionaryFailure.Unavailable()
            val totalSize = files.sumOf { it.length() }
            if (totalSize > MAX_UPLOAD_BYTES) throw DictionaryFailure.TooLarge()
            checkContext()
            server.uploadMdxFiles(files)
            load()
            return
        }
        val mdx = main.first()
        val item = DictionaryItem(
            id = "device-${UUID.randomUUID()}",
            name = mdx.nameWithoutExtension,
            kind = "mdx",
            enabled = true,
            mine = true,
            scope = "user",
            fileNames = names,
        )
        val targetFolder = item.folderIn(rootDir)
        withContext(Dispatchers.IO) {
            if (!targetFolder.mkdirs() && !targetFolder.isDirectory) {
                throw DictionaryFailure.Invalid("cannot create dictionary folder")
            }
            try {
                for (file in files) {
                    currentCoroutineContext().ensureActive()
                    if (!file.isFile) throw DictionaryFailure.Invalid("not a regular file")
                    file.copyTo(File(targetFolder, file.name), overwrite = false)
                }
                engineFor(item).runRaw("validate")
                val updated = bundles.copy(items = bundles.items + item)
                persist(updated, bundle = true)
            } catch (e: Throwable) {
                targetFolder.deleteRecursively()
                throw e
            }
        }
    }

    suspend fun restore() {
        checkContext()
        if (server != null) {
            if (offline) throw DictionaryFailure.Offline()
            server.restorePresets()
            load()
        } else {
            val presets = loadPresets()
            val updated = library.applyingPresets(presets)
            persist(updated, bundle = false)
        }
    }

    suspend fun reorderAll(items: List<DictionaryItem>) {
        checkContext()
        val ids = items.map { it.id }
        customOrder = ids
        prefs.saveOrder(key, ids)
        val bundleItems = items.filter { it.isBundle }
        if (bundleItems.map { it.id } != bundles.items.map { it.id }) {
            persist(bundles.copy(items = bundleItems), bundle = true)
        }
        val libraryItems = items.filter { !it.isBundle }
        if (!offline && libraryItems.map { it.id } != library.items.map { it.id }) {
            if (server != null) {
                server.reorderDictionaries(libraryItems.map { it.id })
                load()
            } else {
                persist(library.copy(items = libraryItems), bundle = false)
            }
        }
    }

    suspend fun remove(item: DictionaryItem) {
        checkContext()
        if (item.isLocal) {
            val source = if (item.isBundle) bundles else library
            val updated = source.copy(
                items = source.items.filterNot { it.id == item.id },
                rules = source.rules - item.id,
                restoreAvailable = if (item.presetId != null) true else source.restoreAvailable,
            )
            persist(updated, bundle = item.isBundle)
            if (item.isBundle) {
                withContext(Dispatchers.IO) { item.folderIn(rootDir).deleteRecursively() }
            }
        } else {
            if (server == null || offline) throw DictionaryFailure.Offline()
            server.deleteDictionary(item.id)
            prefs.saveProxyRevision(key, item.id, null)
            load()
        }
    }

    suspend fun save(
        item: DictionaryItem?,
        name: String,
        file: DictionaryRuleFile?,
        shared: Boolean,
        relay: Boolean,
    ) {
        checkContext()
        val existingRuleJson = item?.let { library.rules[it.id]?.prettyRuleJson() }
        val changed = file != null && file.prettyRuleJson() != existingRuleJson
        if (item?.isLocal == true || server == null) {
            if (item == null) {
                val newFile = file ?: throw DictionaryFailure.Invalid("missing rule")
                installRules(listOf(newFile))
                return
            }
            val source = if (item.isBundle) bundles else library
            val index = source.items.indexOfFirst { it.id == item.id && it.revision == item.revision }
            if (index < 0) throw DictionaryFailure.Changed()
            var nextItem = source.items[index].copy(name = name)
            val nextRules = source.rules.toMutableMap()
            if (changed && file != null) {
                val revised = file.copy(name = name, revision = UUID.randomUUID().toString())
                nextItem = nextItem.withAppliedRule(revised)
                nextRules[item.id] = revised
            } else {
                nextRules[item.id]?.let { nextRules[item.id] = it.copy(name = name) }
            }
            val nextItems = source.items.toMutableList().apply { set(index, nextItem) }
            persist(source.copy(items = nextItems, rules = nextRules), bundle = item.isBundle)
            return
        }
        if (offline) throw DictionaryFailure.Offline()
        val target = item ?: server.createRule(file ?: throw DictionaryFailure.Invalid("missing rule"))
        val patch = JSONObject()
        if (target.name != name) patch.put("name", name)
        if (isOwner && shared != (target.scope == "instance")) {
            patch.put("scope", if (shared) "instance" else "user")
        }
        if (item != null && changed && file != null) {
            patch.put("rule", JSONObject(file.ruleJson.toString()))
            patch.put("revision", target.revision)
        }
        if (patch.length() > 0) {
            server.patchDictionary(target.id, patch)
        }
        load()
        val saved = library.items.firstOrNull { it.id == target.id }
            ?: throw DictionaryFailure.Unavailable()
        if (saved.mine && saved.kind == "online") {
            if (library.rules[saved.id]?.prettyRuleJson() != file?.prettyRuleJson()) {
                throw DictionaryFailure.Changed()
            }
            prefs.saveProxyRevision(key, saved.id, if (relay) saved.revision else null)
        }
    }

    suspend fun toggle(item: DictionaryItem) {
        checkContext()
        if (item.isLocal) {
            val source = if (item.isBundle) bundles else library
            val index = source.items.indexOfFirst { it.id == item.id && it.revision == item.revision }
            if (index < 0) throw DictionaryFailure.Changed()
            val nextItems = source.items.toMutableList().apply {
                set(index, source.items[index].copy(enabled = !item.enabled))
            }
            persist(source.copy(items = nextItems), bundle = item.isBundle)
        } else {
            if (server == null || offline) throw DictionaryFailure.Offline()
            val patch = JSONObject()
                .put("enabled", !item.enabled)
                .put("revision", item.revision)
            server.patchDictionary(item.id, patch)
            load()
        }
    }

    suspend fun lookup(
        item: DictionaryItem,
        word: String,
        engine: DictionaryEngineRunner,
        fallback: (String?) -> Unit,
    ): DictionaryResult {
        checkContext()
        if (enabledItems.none { it.id == item.id && it.revision == item.revision }) {
            throw DictionaryFailure.Changed()
        }
        if (item.isBundle) {
            val raw = engine.runRaw("lookup", JSONObject().put("word", word))
            return DictionaryResult.fromJson(JSONObject(raw))
        }
        if (!item.mine && item.kind == "external" && !item.linkTemplate.isNullOrBlank()) {
            val externalRule = JSONObject()
                .put("kind", "external")
                .put("url", item.linkTemplate)
            return engine.direct(externalRule, word, server?.instanceHost, fallback)
        }
        if (item.mine && !item.isMdx) {
            val file = library.rules[item.id]
            if (file == null || item.revision != file.revision || file.ruleJson.optString("kind") != item.kind) {
                throw DictionaryFailure.Changed()
            }
            if (offline || !proxy(item)) {
                return engine.direct(file.ruleJson, word, server?.instanceHost, fallback)
            }
        }
        if (server == null || offline) throw DictionaryFailure.Offline()
        if (item.isMdx) {
            return server.lookupMdx(item.id, word)
        }
        val revision = item.revision ?: throw DictionaryFailure.Changed()
        return server.lookupRule(item.id, word, revision)
    }

    suspend fun exportItems(items: List<DictionaryItem>, exportTempRoot: File): DictionaryExport {
        checkContext()
        if (items.isEmpty() || items.any { !it.mine }) throw DictionaryFailure.Invalid("invalid export items")
        if (items.all { it.isBundle }) {
            return DictionaryExport(files = items.flatMap { it.filesIn(rootDir) })
        }
        val dir = File(exportTempRoot, UUID.randomUUID().toString())
        withContext(Dispatchers.IO) {
            if (!dir.mkdirs()) throw DictionaryFailure.Invalid("cannot create export directory")
        }
        try {
            if (items.any { it.isMdx }) {
                if (server == null || offline) throw DictionaryFailure.Offline()
                val zipFile = File(dir, "bookdock-dictionaries.zip")
                server.exportArchive(items.map { it.id }, zipFile)
                checkContext()
                return DictionaryExport(files = listOf(zipFile), temporaryDir = dir)
            }
            val rules = items.mapNotNull { library.rules[it.id]?.toRuleEnvelopeJson() }
            if (rules.size != items.size) throw DictionaryFailure.Changed()
            val urls = mutableListOf<File>()
            withContext(Dispatchers.IO) {
                for (offset in rules.indices step 50) {
                    val end = minOf(offset + 50, rules.size)
                    val group = rules.subList(offset, end)
                    val content = if (group.size == 1) {
                        DictionaryRuleFile.canonicalPrettyJson(group[0])
                    } else {
                        DictionaryRuleFile.canonicalPrettyJson(JSONArray(group))
                    }
                    val file = File(dir, "bookdock-rules-${urls.size + 1}.json")
                    file.writeText(content, Charsets.UTF_8)
                    urls += file
                }
            }
            return DictionaryExport(files = urls, temporaryDir = dir)
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
    }

    suspend fun persist(updated: DictionaryLibrary, bundle: Boolean = false) {
        checkContext()
        if (!bundle && server != null) throw DictionaryFailure.Offline()
        writeLibrary(if (bundle) "bundles" else key, updated)
        if (bundle) bundles = updated else library = updated
    }

    fun rememberLast(id: String) {
        prefs.saveLast(key, id)
    }

    private fun readLibrary(fileName: String): DictionaryLibrary? {
        val file = File(rootDir, fileName)
        if (!file.isFile) return null
        return DictionaryLibrary.fromJson(JSONObject(file.readText(Charsets.UTF_8)))
    }

    private fun writeLibrary(fileName: String, value: DictionaryLibrary) {
        if (!rootDir.exists()) rootDir.mkdirs()
        val target = File(rootDir, fileName)
        val tmp = File(rootDir, "$fileName.tmp-${UUID.randomUUID()}")
        tmp.writeText(value.toJson().toString(), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(value.toJson().toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        const val MAX_RULE_FILE_BYTES = 512 * 1024
        const val MAX_IMPORTED_RULES = 50
        const val MAX_BUNDLE_FILES = 64
        const val MAX_UPLOAD_BYTES = 256L * 1024L * 1024L
    }
}
