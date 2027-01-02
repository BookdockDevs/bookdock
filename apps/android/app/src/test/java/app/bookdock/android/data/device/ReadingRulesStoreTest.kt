package app.bookdock.android.data.device

import app.bookdock.android.data.server.BookTransfer
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.ServerAccount
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingRulesStoreTest {
    private val accountA = ServerAccount(
        instanceUrl = "https://a.example",
        userId = "user-a",
    )
    private val accountB = ServerAccount(
        instanceUrl = "https://a.example",
        userId = "user-b",
    )

    @Test
    fun logoutClearsOnlyAccountCatalogsAndRejectsLateWrites() {
        val root = java.nio.file.Files.createTempDirectory("rule-catalogs").toFile()
        try {
            val cache = RuleCatalogCache(root, root)
            val legacy = java.io.File(root, "replacement-cache/${accountA.scopeKey}/globals.json")
            legacy.parentFile!!.mkdirs()
            legacy.writeText("[]")
            val book = java.io.File(legacy.parentFile, "book.json").apply { writeText("[]") }
            val device = java.io.File(root, "reading-rules.json").apply { writeText("{}") }
            cache.switchAccount(accountA)
            for (resource in RuleResource.entries) {
                cache.save(resource, accountA) { it.writeText("[]") }
                assertTrue(cache.file(resource, accountA).exists())
                cache.file(resource, accountB).writeText("[]")
            }
            cache.switchAccount(null)
            for (resource in RuleResource.entries) {
                cache.save(resource, accountA) { it.writeText("[]") }
                assertFalse(cache.file(resource, accountA).exists())
                assertTrue(cache.file(resource, accountB).exists())
            }
            assertFalse(legacy.exists())
            assertTrue(book.exists())
            assertTrue(device.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun seedTocRulesCompileUnderJavaPattern() {
        assertEquals(3, ReadingRulesStore.SEED_TOC_RULES.size)
        for (rule in ReadingRulesStore.SEED_TOC_RULES) {
            assertTrue("Rule ${rule.seedKey} has empty patterns", rule.patterns.isNotEmpty())
            rule.patterns.forEachIndexed { idx, p ->
                assertEquals(idx + 1, p.level)
                assertTrue("Invalid regex in ${rule.seedKey} level ${p.level}", ReadingRulesStore.isValidRegex(p.regex))
            }
        }
    }

    @Test
    fun deduplicatedLocalTocHidesSeededBuiltInsWhenRemoteExists() {
        val builtIn = ReadingRulesStore.SEED_TOC_RULES.first()
        val custom = DeviceTocRule(
            id = "custom-1",
            name = "Custom",
            patterns = listOf(DeviceTocPattern(level = 1, regex = "^第\\d+话")),
        )
        val remote = listOf(
            InstanceTocRule(
                id = "srv-1",
                name = "Server built-in",
                enabled = true,
                sortOrder = 0,
                patterns = builtIn.patterns,
                builtIn = true,
                mine = true,
                availability = "user",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        )
        assertEquals(2, ReadingRulesStore.deduplicatedLocalToc(listOf(builtIn, custom), emptyList()).size)
        assertEquals(listOf(custom), ReadingRulesStore.deduplicatedLocalToc(listOf(builtIn, custom), remote))
    }

    @Test
    fun mergedRulesDeduplicatesUploadedLocalRuleOnlyForMatchingAccount() {
        val local = listOf(
            DeviceTocRule(id = "loc-1", name = "Local 1", patterns = listOf(DeviceTocPattern(1, "^a"))),
            DeviceTocRule(id = "loc-2", name = "Local 2", patterns = listOf(DeviceTocPattern(1, "^b"))),
        )
        val remote = listOf(
            DeviceTocRule(id = "srv-1", name = "Server 1", patterns = listOf(DeviceTocPattern(1, "^a"))),
            DeviceTocRule(id = "srv-2", name = "Server 2", patterns = listOf(DeviceTocPattern(1, "^c"))),
        )
        val uploads = mapOf(
            "loc-1" to AccountReadingResourceRef(accountA.instanceUrl, accountA.userId, "srv-1"),
        )

        val mergedForA = ReadingRulesStore.mergedRules(local, remote, uploads, accountA) { it.id }
        assertEquals(listOf("srv-2", "srv-1", "loc-2"), mergedForA.map { it.id })

        val mergedForB = ReadingRulesStore.mergedRules(local, remote, uploads, accountB) { it.id }
        assertEquals(listOf("srv-1", "srv-2", "loc-2"), mergedForB.map { it.id })
    }

    @Test
    fun deviceRulesRoundTripPreservesUploadsAndOverrides() {
        val original = DeviceRules(
            toc = listOf(
                DeviceTocRule(
                    id = "toc-1",
                    name = "卷章",
                    enabled = false,
                    patterns = listOf(DeviceTocPattern(1, "^第.+卷", "$0", true)),
                    seedKey = null,
                ),
            ),
            tocSeeded = true,
            replacements = listOf(
                ReaderReplacementRule(
                    id = "rep-1",
                    matchType = "pattern",
                    pattern = "foo",
                    replacement = "bar",
                    isRegex = false,
                    applyTo = "both",
                    enabled = true,
                    name = "Foo to Bar",
                    group = "General",
                ),
            ),
            overrides = mapOf("reader.device.b1" to mapOf("srv-rep" to false)),
            uploadedToc = mapOf("toc-1" to AccountReadingResourceRef(accountA.instanceUrl, accountA.userId, "srv-toc")),
            uploadedReplacements = mapOf("rep-1" to AccountReadingResourceRef(accountA.instanceUrl, accountA.userId, "srv-rep")),
        )
        val decoded = DeviceRules.fromJson(original.toJson())
        assertEquals(original, decoded)
        assertTrue(decoded.localToc.isEmpty())
        assertTrue(decoded.localReplacements.isEmpty())
        assertFalse(decoded.overrides["reader.device.b1"]?.get("srv-rep") ?: true)
    }

    @Test
    fun parseServerTocPreviewReadsCountsAndFallback() {
        val obj = JSONObject()
            .put("totalChapters", 12)
            .put("currentTotalChapters", 5)
            .put("fallback", true)
            .put(
                "chapters",
                JSONArray()
                    .put(JSONObject().put("title", "第一卷").put("level", 1).put("wordCount", 1200))
                    .put(JSONObject().put("title", "第一章").put("level", 2)),
            )
        val result = ReadingRulesStore.parseServerTocPreview(obj)
        assertEquals(12, result.totalChapters)
        assertEquals(5, result.currentTotalChapters)
        assertTrue(result.fallback)
        assertEquals(2, result.chapters.size)
        assertEquals(1200, result.chapters[0].wordCount)
        assertEquals(null, result.chapters[1].wordCount)
    }

    @Test
    fun nextOverrideValueClearsBackToGlobalWhenMatchingEnabled() {
        val overridden = ReaderReplacementRule(
            id = "r1",
            matchType = "pattern",
            pattern = "x",
            enabled = true,
            effectiveEnabled = false,
            hasOverride = true,
        )
        assertEquals(null, overridden.nextOverrideValue(true))
        assertEquals(false, overridden.nextOverrideValue(false))

        val unoverridden = overridden.copy(hasOverride = false, effectiveEnabled = null)
        assertEquals(false, unoverridden.nextOverrideValue(false))
        assertEquals(true, unoverridden.nextOverrideValue(true))
    }

    @Test
    fun bookTransferBuildPayloadIncludesPointRulesAndFilteredOverrides() {
        val book = DeviceBook(
            id = "book-1",
            title = "Sample",
            format = "epub",
            fileName = "sample.epub",
            contentRevision = "rev-2",
            addedAtMs = 1000L,
        )
        val rules = DeviceRules(
            replacements = listOf(
                ReaderReplacementRule(
                    id = "pt-ok",
                    matchType = "point",
                    originalText = "错字",
                    replacement = "正字",
                    spineHref = "ch1.xhtml",
                    textOffset = 42,
                    revisionId = "rev-2",
                    bookId = "book-1",
                    enabled = true,
                ),
                ReaderReplacementRule(
                    id = "pt-stale",
                    matchType = "point",
                    originalText = "旧字",
                    replacement = "新字",
                    spineHref = "ch1.xhtml",
                    textOffset = 10,
                    revisionId = "rev-1",
                    bookId = "book-1",
                    enabled = true,
                ),
                ReaderReplacementRule(
                    id = "loc-global",
                    matchType = "pattern",
                    pattern = "a",
                    replacement = "b",
                    enabled = true,
                ),
            ),
            overrides = mapOf(
                "reader.device.book-1" to mapOf(
                    "srv-keep" to false,
                    "loc-global" to false,
                    "srv-other-account" to true,
                ),
            ),
            uploadedReplacements = mapOf(
                "u1" to AccountReadingResourceRef(accountB.instanceUrl, accountB.userId, "srv-other-account"),
            ),
        )
        val payload = BookTransfer.buildPayload(
            book = book,
            progress = null,
            marks = emptyList(),
            membership = null,
            txtFactsFile = null,
            requestId = "req-1",
            deviceRules = rules,
            account = accountA,
        )
        val pointRules = payload.getJSONArray("pointRules")
        assertEquals(2, pointRules.length())
        assertEquals("ok", pointRules.getJSONObject(0).getString("relocation"))
        assertEquals("unresolved", pointRules.getJSONObject(1).getString("relocation"))
        val overrides = payload.getJSONObject("replacementOverrides")
        assertEquals(1, overrides.length())
        assertFalse(overrides.getBoolean("srv-keep"))
    }

    @Test
    fun effectiveRulesDeduplicatesUploadedDeviceRulesAndMatchesBookIdCaseInsensitively() {
        val account = ServerAccount("https://example.com", "user-1")
        val content = app.bookdock.android.model.ReadingContent.Device(
            bookId = "Book-ABC",
            revisionId = "rev-1",
            format = "epub",
        )
        val accountRules = org.json.JSONArray().put(
            org.json.JSONObject()
                .put("id", "srv-1")
                .put("matchType", "pattern")
                .put("pattern", "foo")
                .put("replacement", "bar")
                .put("enabled", true),
        )
        val deviceRules = org.json.JSONObject()
            .put(
                "replacements",
                org.json.JSONArray()
                    .put(
                        org.json.JSONObject()
                            .put("id", "loc-uploaded")
                            .put("matchType", "pattern")
                            .put("pattern", "foo")
                            .put("replacement", "bar")
                            .put("enabled", true),
                    )
                    .put(
                        org.json.JSONObject()
                            .put("id", "loc-book")
                            .put("matchType", "pattern")
                            .put("bookId", "book-abc")
                            .put("pattern", "baz")
                            .put("replacement", "qux")
                            .put("enabled", true),
                    ),
            )
            .put(
                "uploadedReplacements",
                org.json.JSONObject().put(
                    "loc-uploaded",
                    AccountReadingResourceRef(account.instanceUrl, account.userId, "srv-1").toJson(),
                ),
            )

        val effective = ReadingReplacementStore.effectiveRules(content, accountRules, deviceRules, account = account)
        val ids = (0 until effective.length()).map { effective.getJSONObject(it).getString("id") }
        assertEquals(listOf("srv-1", "loc-book"), ids)
    }

    @Test
    fun serverBookFallsBackToAccountGlobalReplacementCatalogWhenPerBookCacheMissing() {
        val dir = kotlin.io.path.createTempDirectory("rep-store-test").toFile()
        try {
            val account = ServerAccount("https://example.com", "user-1")
            val catalogCache = RuleCatalogCache(dir, dir)
            catalogCache.switchAccount(account)
            val replacementStore = ReadingReplacementStore(dir)
            val globalRule = org.json.JSONObject()
                .put("id", "global-title-1")
                .put("matchType", "pattern")
                .put("pattern", "第(\\d+)章")
                .put("replacement", "Chapter $1")
                .put("isRegex", true)
                .put("applyTo", "title")
                .put("enabled", true)
            catalogCache.save(RuleResource.REPLACEMENTS, account) { file ->
                file.writeText(org.json.JSONArray().put(globalRule).toString())
            }

            val content = app.bookdock.android.model.ReadingContent.Server(
                account = account,
                bookId = "new-book-1",
                versionId = "ver-1",
                revisionId = "rev-1",
                kind = "personal",
                format = "epub",
            )
            val resolved = org.json.JSONArray(
                replacementStore.cachedEffectiveRules(
                    content,
                    account,
                    loadGlobalCatalog = { acc ->
                        val file = catalogCache.file(RuleResource.REPLACEMENTS, acc)
                        if (file.isFile) org.json.JSONArray(file.readText()) else null
                    },
                ),
            )
            assertEquals(1, resolved.length())
            assertEquals("global-title-1", resolved.getJSONObject(0).getString("id"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun openingReplacementRulesNotifiesLateRefreshOnlyAfterFreezeWhenChanged() = kotlinx.coroutines.runBlocking {
        val lateUpdates = mutableListOf<String>()
        val opening = OpeningReplacementRules(onLateRefresh = { lateUpdates.add(it) })
        opening.publishCached("""[{"id":"r1"}]""")
        assertEquals("""[{"id":"r1"}]""", opening.freeze())

        // Identical refresh does not notify.
        opening.publishRefresh("""[{"id":"r1"}]""")
        assertEquals(emptyList<String>(), lateUpdates)

        // Changed refresh after freeze notifies once with the new snapshot.
        opening.publishRefresh("""[{"id":"r1"},{"id":"r2"}]""")
        assertEquals(listOf("""[{"id":"r1"},{"id":"r2"}]"""), lateUpdates)

        // Refresh arriving before freeze is returned directly by freeze() without late callback.
        val earlyLateUpdates = mutableListOf<String>()
        val earlyOpening = OpeningReplacementRules(onLateRefresh = { earlyLateUpdates.add(it) })
        earlyOpening.publishCached("""[]""")
        earlyOpening.publishRefresh("""[{"id":"r2"}]""")
        assertEquals("""[{"id":"r2"}]""", earlyOpening.freeze())
        assertEquals(emptyList<String>(), earlyLateUpdates)
    }

    @Test
    fun serverBookOpenUsesPrefetchedReaderOpenReplacementsAndWritesPerBookCache() = kotlinx.coroutines.runBlocking {
        val dir = kotlin.io.path.createTempDirectory("rep-prefetch-test").toFile()
        try {
            val account = ServerAccount("https://example.com", "user-1")
            val replacementStore = ReadingReplacementStore(dir)
            val content = app.bookdock.android.model.ReadingContent.Server(
                account = account,
                bookId = "book-open-1",
                versionId = "ver-1",
                revisionId = "rev-1",
                kind = "personal",
                format = "epub",
            )
            val prefetched = org.json.JSONArray().put(
                org.json.JSONObject()
                    .put("id", "srv-open-rule")
                    .put("matchType", "pattern")
                    .put("pattern", "old")
                    .put("replacement", "new")
                    .put("applyTo", "title")
                    .put("enabled", true)
                    .put("effectiveEnabled", true),
            ).toString()

            val opening = OpeningReplacementRules()
            replacementStore.open(
                content = content,
                server = null,
                account = account,
                offline = false,
                opening = opening,
                prefetchedRulesJson = prefetched,
            )
            val frozen = org.json.JSONArray(opening.freeze())
            assertEquals(1, frozen.length())
            assertEquals("srv-open-rule", frozen.getJSONObject(0).getString("id"))

            val fromDisk = org.json.JSONArray(replacementStore.cachedEffectiveRules(content, account))
            assertEquals(1, fromDisk.length())
            assertEquals("srv-open-rule", fromDisk.getJSONObject(0).getString("id"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
