package app.bookdock.android.data.device

import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryItem
import app.bookdock.android.model.DictionaryLibrary
import app.bookdock.android.model.DictionaryOrderHelper
import app.bookdock.android.model.DictionaryPreset
import app.bookdock.android.model.DictionaryResult
import app.bookdock.android.model.DictionaryRuleFile
import app.bookdock.android.model.ServerAccount
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DictionaryFoundationTest {
    private class MemoryPrefs : DictionaryPrefsAccess {
        val last = mutableMapOf<String, String?>()
        val order = mutableMapOf<String, List<String>>()
        val proxy = mutableMapOf<String, String?>()

        override fun loadLast(key: String): String? = last[key]
        override fun saveLast(key: String, id: String?) { last[key] = id }
        override fun loadOrder(key: String): List<String> = order[key].orEmpty()
        override fun saveOrder(key: String, ids: List<String>) { order[key] = ids }
        override fun loadProxyRevision(key: String, itemId: String): String? = proxy["$key|$itemId"]
        override fun saveProxyRevision(key: String, itemId: String, revision: String?) {
            if (revision == null) proxy.remove("$key|$itemId") else proxy["$key|$itemId"] = revision
        }
    }

    private class FakeEngine(
        private val presets: List<DictionaryPreset> = emptyList(),
        private val onRun: (String, JSONObject) -> String = { type, _ ->
            when (type) {
                "validate" -> "true"
                "lookup" -> """{"headword":"hello","html":"<p>hi</p>"}"""
                "import" -> "[]"
                else -> "null"
            }
        },
        private val onDirect: (JSONObject, String, String?, (String?) -> Unit) -> DictionaryResult =
            { _, word, _, fallback ->
                val link = "https://example.org/$word"
                fallback(link)
                DictionaryResult(html = "<p>$word</p>", status = "matched", externalUrl = link)
            },
    ) : DictionaryEngineRunner {
        var directCalls = 0
        var runCalls = mutableListOf<String>()

        override suspend fun runRaw(type: String, arguments: JSONObject): String {
            runCalls += type
            if (type == "presets") {
                return JSONArray().apply {
                    presets.forEach { p ->
                        put(
                            JSONObject()
                                .put("id", p.id)
                                .put("nameEn", p.nameEn)
                                .put("file", p.file.toRuleEnvelopeJson()),
                        )
                    }
                }.toString()
            }
            return onRun(type, arguments)
        }

        override suspend fun resource(key: String): ByteArray = key.toByteArray()

        override suspend fun direct(
            ruleJson: JSONObject,
            word: String,
            instanceHost: String?,
            fallback: (String?) -> Unit,
        ): DictionaryResult {
            directCalls += 1
            return onDirect(ruleJson, word, instanceHost, fallback)
        }
    }

    private class FakeServer(
        override val account: ServerAccount? = ServerAccount("https://book.example", "u1"),
        override val instanceHost: String = "book.example",
        override val isOwner: Boolean = false,
        override val supportsUploadByPolicy: Boolean? = false,
    ) : DictionaryServerGateway {
        var libraryResponse: () -> DictionaryLibrary = { DictionaryLibrary() }
        var ruleLookupCalls = 0
        var mdxLookupCalls = 0
        var deletedIds = mutableListOf<String>()

        override suspend fun fetchLibrary(): DictionaryLibrary = libraryResponse()
        override suspend fun importRules(files: List<DictionaryRuleFile>) {}
        override suspend fun createRule(file: DictionaryRuleFile): DictionaryItem =
            error("unused")
        override suspend fun patchDictionary(id: String, patch: JSONObject) {}
        override suspend fun deleteDictionary(id: String) { deletedIds += id }
        override suspend fun reorderDictionaries(ids: List<String>) {}
        override suspend fun restorePresets() {}
        override suspend fun lookupMdx(id: String, word: String): DictionaryResult {
            mdxLookupCalls += 1
            return DictionaryResult(headword = word, html = "<p>server-mdx</p>")
        }
        override suspend fun lookupRule(id: String, word: String, revision: String): DictionaryResult {
            ruleLookupCalls += 1
            return DictionaryResult(status = "matched", html = "<p>server-rule</p>")
        }
        override suspend fun fetchResource(id: String, key: String): ByteArray = ByteArray(0)
        override suspend fun uploadMdxFiles(files: List<File>) {}
        override suspend fun exportArchive(ids: List<String>, destinationFile: File) {}
        override suspend fun testRule(ruleJson: JSONObject, word: String): DictionaryResult =
            DictionaryResult(status = "matched", html = "<p>test</p>")
    }

    private fun sampleOnlineRule(url: String = "https://dict.example.org/search?q={{word}}"): JSONObject =
        JSONObject()
            .put("kind", "online")
            .put("request", JSONObject().put("method", "GET").put("url", url))
            .put(
                "extract",
                JSONObject()
                    .put("mode", "css")
                    .put("sections", JSONArray().put(JSONObject().put("selector", ".def"))),
            )

    private fun tempDir(): File = Files.createTempDirectory("bookdock-dict-test").toFile()

    @Test
    fun canonicalPrettyJsonSortsKeysAndPreservesSlashes() {
        val a = JSONObject("""{"b":"https://a.com/x","a":1}""")
        val b = JSONObject("""{"a":1,"b":"https://a.com/x"}""")
        val formattedA = DictionaryRuleFile.canonicalPrettyJson(a)
        val formattedB = DictionaryRuleFile.canonicalPrettyJson(b)
        assertEquals(formattedA, formattedB)
        assertTrue(formattedA.contains("https://a.com/x"))
        assertFalse(formattedA.contains("\\/"))
    }

    @Test
    fun safeExternalUrlAllowsOnlyCleanHttps() {
        assertEquals(
            "https://example.org/word",
            DictionaryResult(externalUrl = "https://example.org/word").safeExternalUrl(),
        )
        assertNull(DictionaryResult(externalUrl = "http://example.org/word").safeExternalUrl())
        assertNull(DictionaryResult(externalUrl = "https://user:pass@example.org/word").safeExternalUrl())
        assertNull(DictionaryResult(externalUrl = "javascript:alert(1)").safeExternalUrl())
        assertNull(DictionaryResult(externalUrl = "").safeExternalUrl())
    }

    @Test
    fun offlineSnapshotStripsSharedMdxAndNonOwnedItems() {
        val ownedOnline = DictionaryItem("r1", "Owned", kind = "online", enabled = true, mine = true, scope = "user", revision = "v1")
        val sharedOnline = DictionaryItem("r2", "Shared", kind = "online", enabled = true, mine = true, scope = "instance", revision = "v1")
        val foreignOnline = DictionaryItem("r3", "Foreign", kind = "online", enabled = true, mine = false, scope = "user", revision = "v1")
        val ownedMdx = DictionaryItem("m1", "MDX", kind = "mdx", enabled = true, mine = true, scope = "user")
        val ruleFile = DictionaryRuleFile(name = "Owned", ruleJson = sampleOnlineRule(), revision = "v1")
        val lib = DictionaryLibrary(
            items = listOf(ownedOnline, sharedOnline, foreignOnline, ownedMdx),
            rules = mapOf("r1" to ruleFile, "r2" to ruleFile, "r3" to ruleFile),
        )
        val snapshot = lib.toOfflineAccountSnapshot()
        assertEquals(listOf("r1"), snapshot.items.map { it.id })
        assertEquals(setOf("r1"), snapshot.rules.keys)
    }

    @Test
    fun orderedItemsHonorsCustomOrderAndAppendsNewItems() {
        val items = listOf(
            DictionaryItem("a", "A", kind = "online", enabled = true),
            DictionaryItem("b", "B", kind = "online", enabled = true),
            DictionaryItem("c", "C", kind = "online", enabled = true),
        )
        val ordered = DictionaryOrderHelper.orderedItems(items, listOf("c", "a"))
        assertEquals(listOf("c", "a", "b"), ordered.map { it.id })
    }

    @Test
    fun deviceFirstRunRestoresPresetsAndPersists() = runTest {
        val dir = tempDir()
        try {
            val preset = DictionaryPreset(
                id = "zdic",
                nameEn = "Zdic",
                file = DictionaryRuleFile(name = "汉典", ruleJson = sampleOnlineRule("https://zdic.net/hans/{{word}}")),
            )
            val store = DictionaryStore(
                rootDir = dir,
                prefs = MemoryPrefs(),
                server = null,
                engineFactory = { FakeEngine(presets = listOf(preset)) },
            )
            store.load()
            assertTrue(store.ready)
            assertEquals(1, store.library.items.size)
            assertEquals("zdic", store.library.items.first().presetId)
            assertEquals("zdic.net", store.library.items.first().domain)
            assertFalse(store.library.items.first().enabled)
            assertTrue(File(dir, "device").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun accountLoadFallsBackToOfflineSnapshotOnTransportFailure() = runTest {
        val dir = tempDir()
        try {
            val prefs = MemoryPrefs()
            val owned = DictionaryItem("r1", "Owned", kind = "online", enabled = true, mine = true, scope = "user", revision = "rev1", domain = "dict.example.org")
            val shared = DictionaryItem("r2", "Shared", kind = "online", enabled = true, mine = true, scope = "instance", revision = "rev1", domain = "dict.example.org")
            val rule = DictionaryRuleFile(name = "Owned", ruleJson = sampleOnlineRule(), revision = "rev1")
            val server = FakeServer().apply {
                libraryResponse = { DictionaryLibrary(items = listOf(owned, shared), rules = mapOf("r1" to rule, "r2" to rule)) }
            }
            val store = DictionaryStore(dir, prefs, server, { FakeEngine() })
            store.load()
            assertFalse(store.offline)
            assertEquals(2, store.library.items.size)

            server.libraryResponse = { throw ServerException.Transport(IOException("offline")) }
            store.load()
            assertTrue(store.offline)
            assertNull(store.loadError)
            assertEquals(listOf("r1"), store.library.items.map { it.id })

            server.libraryResponse = { throw ServerException.Api(500, "INTERNAL", "boom") }
            store.load()
            assertTrue(store.offline)
            assertEquals("boom", store.loadError)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lookupRespectsProxyRevisionAndRejectsStaleRevision() = runTest {
        val dir = tempDir()
        try {
            val prefs = MemoryPrefs()
            val item = DictionaryItem("r1", "Online", kind = "online", enabled = true, mine = true, scope = "user", revision = "rev1", domain = "dict.example.org")
            val rule = DictionaryRuleFile(name = "Online", ruleJson = sampleOnlineRule(), revision = "rev1")
            val server = FakeServer().apply {
                libraryResponse = { DictionaryLibrary(items = listOf(item), rules = mapOf("r1" to rule)) }
            }
            val engine = FakeEngine()
            val store = DictionaryStore(dir, prefs, server, { engine })
            store.load()

            // Without proxy revision, lookup runs directly on device.
            assertFalse(store.proxy(item))
            store.lookup(item, "hello", engine) {}
            assertEquals(1, engine.directCalls)
            assertEquals(0, server.ruleLookupCalls)

            // Matching revision enables server relay.
            prefs.saveProxyRevision(store.key, item.id, "rev1")
            assertTrue(store.proxy(item))
            store.lookup(item, "hello", engine) {}
            assertEquals(1, server.ruleLookupCalls)

            // Mismatched revision disables proxy automatically.
            prefs.saveProxyRevision(store.key, item.id, "rev-old")
            assertFalse(store.proxy(item))

            // Calling lookup with a stale item revision throws Changed.
            try {
                store.lookup(item.copy(revision = "rev-stale"), "hello", engine) {}
                fail("Expected DictionaryFailure.Changed")
            } catch (_: DictionaryFailure.Changed) {
                // expected
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun importBundleValidatesAndRollsBackOnFailure() = runTest {
        val dir = tempDir()
        val src = tempDir()
        try {
            val mdx = File(src, "oald.mdx").apply { writeText("mdx") }
            val mdd = File(src, "oald.mdd").apply { writeText("mdd") }
            val txt = File(src, "bad.txt").apply { writeText("bad") }
            val secondMdx = File(src, "other.mdx").apply { writeText("mdx2") }
            val store = DictionaryStore(
                rootDir = dir,
                prefs = MemoryPrefs(),
                server = null,
                engineFactory = {
                    FakeEngine(onRun = { type, _ ->
                        if (type == "validate") throw DictionaryFailure.Invalid("corrupt") else "[]"
                    })
                },
            )

            // Unsupported extension
            try {
                store.importBundleFiles(listOf(mdx, txt), upload = false)
                fail("Expected Invalid")
            } catch (_: DictionaryFailure.Invalid) {}

            // Multiple mdx files
            try {
                store.importBundleFiles(listOf(mdx, secondMdx), upload = false)
                fail("Expected Invalid")
            } catch (_: DictionaryFailure.Invalid) {}

            // Validation failure rolls back copied folder
            try {
                store.importBundleFiles(listOf(mdx, mdd), upload = false)
                fail("Expected Invalid")
            } catch (_: DictionaryFailure.Invalid) {}
            assertTrue(store.bundles.items.isEmpty())
            assertTrue(dir.listFiles().orEmpty().none { it.isDirectory && it.name.startsWith("device-") })
        } finally {
            dir.deleteRecursively()
            src.deleteRecursively()
        }
    }

    @Test
    fun exportRulesChunksAtFiftyAndRejectsNonOwned() = runTest {
        val dir = tempDir()
        val exports = tempDir()
        try {
            val items = (1..51).map { idx ->
                DictionaryItem("device-$idx", "Dict $idx", kind = "online", enabled = true, mine = true, scope = "user", revision = "r$idx", domain = "example.org")
            }
            val rules = items.associate { item ->
                item.id to DictionaryRuleFile(name = item.name, ruleJson = sampleOnlineRule(), revision = item.revision)
            }
            val store = DictionaryStore(dir, MemoryPrefs(), null, { FakeEngine() })
            store.persist(DictionaryLibrary(items = items, rules = rules))

            val exported = store.exportItems(items, exports)
            assertEquals(2, exported.files.size)
            val firstChunk = JSONArray(exported.files[0].readText(Charsets.UTF_8))
            val secondChunk = JSONObject(exported.files[1].readText(Charsets.UTF_8))
            assertEquals(50, firstChunk.length())
            assertEquals("Dict 51", secondChunk.getString("name"))
            exported.temporaryDir?.deleteRecursively()

            try {
                store.exportItems(listOf(items.first().copy(mine = false)), exports)
                fail("Expected Invalid")
            } catch (_: DictionaryFailure.Invalid) {}
        } finally {
            dir.deleteRecursively()
            exports.deleteRecursively()
        }
    }

    @Test
    fun checkContextCancelsAfterAccountChange() = runTest {
        val dir = tempDir()
        try {
            val initial = ServerAccount("https://book.example", "u1")
            var current: ServerAccount? = initial
            val store = DictionaryStore(
                rootDir = dir,
                prefs = MemoryPrefs(),
                server = FakeServer(account = initial),
                engineFactory = { FakeEngine() },
                currentAccountProvider = { current },
            )
            current = ServerAccount("https://book.example", "u2")
            try {
                store.checkContext()
                fail("Expected CancellationException")
            } catch (_: CancellationException) {}
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun directClientBlocksInstanceHostNonHttpsAndOversizedBody() = runTest {
        val oversizedClient = OkHttpClient.Builder()
            .followRedirects(false)
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(DictionaryDirectClient.MAX_DIRECT_BODY_BYTES).toResponseBody("text/html".toMediaType()))
                    .build()
            }
            .build()
        val client = DictionaryDirectClient(oversizedClient)
        var capturedFallback: String? = null
        val plan = DictionaryDirectClient.Plan(
            method = "GET",
            headers = emptyMap(),
            url = "https://book.example/dict?w=test",
            body = null,
            externalUrl = "https://book.example/dict?w=test",
            extractJson = JSONObject().put("mode", "css"),
        )
        try {
            client.execute(plan, instanceHost = "BOOK.EXAMPLE", fallback = { capturedFallback = it }) { _, _, _ ->
                DictionaryResult()
            }
            fail("Expected Invalid for instance host")
        } catch (_: DictionaryFailure.Invalid) {
            assertEquals("https://book.example/dict?w=test", capturedFallback)
        }

        try {
            client.execute(plan.copy(url = "http://other.example/dict"), instanceHost = "book.example", fallback = {}) { _, _, _ ->
                DictionaryResult()
            }
            fail("Expected Invalid for non-HTTPS")
        } catch (_: DictionaryFailure.Invalid) {}

        try {
            client.execute(plan.copy(url = "https://other.example/dict"), instanceHost = "book.example", fallback = {}) { _, _, _ ->
                DictionaryResult()
            }
            fail("Expected TooLarge")
        } catch (_: DictionaryFailure.TooLarge) {}

        val default = DictionaryDirectClient.defaultClient()
        assertFalse(default.followRedirects)
        assertFalse(default.followSslRedirects)
        assertNotNull(default.cookieJar)
    }

    @Test
    fun loadRefreshesUploadPolicyForNonOwner() = runTest {
        val root = Files.createTempDirectory("dict-policy-test").toFile()
        var policyResult: () -> Boolean? = { true }
        val server = object : DictionaryServerGateway {
            override val account: ServerAccount? = ServerAccount("https://book.example", "u2")
            override val instanceHost: String = "book.example"
            override val isOwner: Boolean = false
            override val supportsUploadByPolicy: Boolean? = false

            override suspend fun fetchLibrary(): DictionaryLibrary = DictionaryLibrary()
            override suspend fun fetchAllowUserResourceUpload(): Boolean? = policyResult()
            override suspend fun importRules(files: List<DictionaryRuleFile>) {}
            override suspend fun createRule(file: DictionaryRuleFile): DictionaryItem = error("unused")
            override suspend fun patchDictionary(id: String, patch: JSONObject) {}
            override suspend fun deleteDictionary(id: String) {}
            override suspend fun reorderDictionaries(ids: List<String>) {}
            override suspend fun restorePresets() {}
            override suspend fun lookupMdx(id: String, word: String): DictionaryResult = DictionaryResult()
            override suspend fun lookupRule(id: String, word: String, revision: String): DictionaryResult = DictionaryResult()
            override suspend fun fetchResource(id: String, key: String): ByteArray = ByteArray(0)
            override suspend fun uploadMdxFiles(files: List<File>) {}
            override suspend fun exportArchive(ids: List<String>, destinationFile: File) {}
            override suspend fun testRule(ruleJson: JSONObject, word: String): DictionaryResult = DictionaryResult()
        }
        val store = DictionaryStore(
            rootDir = root,
            prefs = MemoryPrefs(),
            server = server,
            engineFactory = { FakeEngine() },
        )

        store.load()
        assertTrue(store.canUpload)

        policyResult = { throw IOException("timeout") }
        store.load()
        assertFalse(store.canUpload)
    }
}
