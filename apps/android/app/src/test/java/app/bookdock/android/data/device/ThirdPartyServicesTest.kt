package app.bookdock.android.data.device

import app.bookdock.android.data.server.MetadataReadCache
import app.bookdock.android.model.DeviceMetadataException
import app.bookdock.android.model.MetadataDeviceGrant
import app.bookdock.android.model.PersonalMetadataSource
import app.bookdock.android.model.ServerAccount
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyServicesTest {

    private class InMemorySecretStore : SecretBlobStore {
        private val data = mutableMapOf<String, String>()
        override fun read(scope: String, id: String): String? = data["$scope|$id"]
        override fun save(scope: String, id: String, value: String) {
            data["$scope|$id"] = value
        }
        override fun clear(scope: String, id: String?) {
            if (id != null) data.remove("$scope|$id")
            else {
                val prefix = "$scope|"
                data.keys.filter { it.startsWith(prefix) }.forEach(data::remove)
            }
        }
    }

    @Test
    fun publicAddressFilterRejectsPrivateAndSpecialRanges() {
        val blocked = listOf(
            "0.0.0.0",
            "10.0.0.1",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.1.1",
            "172.16.0.1",
            "172.31.255.255",
            "192.0.2.1",
            "192.168.1.1",
            "198.18.0.1",
            "203.0.113.1",
            "224.0.0.1",
            "::",
            "::1",
            "fc00::1",
            "fd12::1",
            "fe80::1",
            "2001:db8::1",
            "2002:c000:0201::",
            "2001:0000::1",
            "::ffff:127.0.0.1",
        )
        blocked.forEach { ip ->
            assertFalse("Expected $ip to be blocked", PersonalSourceHttp.isPublicAddress(InetAddress.getByName(ip)))
        }
        val allowed = listOf(
            "1.1.1.1",
            "8.8.8.8",
            "172.15.255.255",
            "172.32.0.1",
            "100.128.0.1",
            "2606:4700:4700::1111",
        )
        allowed.forEach { ip ->
            assertTrue("Expected $ip to be allowed", PersonalSourceHttp.isPublicAddress(InetAddress.getByName(ip)))
        }
    }

    @Test
    fun decodeResponseTextHandlesGbkMetaCharsetAndBom() {
        val gbkBytes = "<html><head><meta charset=\"gbk\"></head><body>三体</body></html>"
            .toByteArray(Charset.forName("GBK"))
        assertTrue(PersonalSourceHttp.decodeResponseText(gbkBytes, "text/html").contains("三体"))

        val headerGbk = "红楼梦".toByteArray(Charset.forName("GB18030"))
        assertEquals("红楼梦", PersonalSourceHttp.decodeResponseText(headerGbk, "text/plain; charset=gb18030"))

        val bomUtf8 = "\uFEFFhello".toByteArray(Charsets.UTF_8)
        assertEquals("hello", PersonalSourceHttp.decodeResponseText(bomUtf8, "text/plain; charset=utf-8"))
    }

    @Test
    fun metadataSourceAndCoverAllowlistsMatchRules() {
        assertTrue(DeviceMetadataLookup.allowedSourceUrl("https://book.douban.com/subject/123/", "douban"))
        assertFalse(DeviceMetadataLookup.allowedSourceUrl("http://book.douban.com/subject/123/", "douban"))
        assertFalse(DeviceMetadataLookup.allowedSourceUrl("https://book.douban.com:8443/subject/123/", "douban"))
        assertFalse(DeviceMetadataLookup.allowedSourceUrl("https://user@book.douban.com/subject/123/", "douban"))
        assertTrue(DeviceMetadataLookup.allowedSourceUrl("https://i.weread.qq.com/api/store/search", "weread"))
        assertFalse(DeviceMetadataLookup.allowedSourceUrl("https://evil.example/api", "weread"))

        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://img9.doubanio.com/view/subject/l/public/s12345.jpg", "douban"))
        assertFalse(DeviceMetadataLookup.allowedCoverUrl("https://img9.doubanio.com/view/subject/l/public/s12345.jpg?x=1", "douban"))
        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://covers.openlibrary.org/b/id/12345-L.jpg", "openlibrary"))
        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://books.google.com/books/content?id=abc", "googlebooks"))
        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://cdn.weread.qq.com/weread/cover/1/2/t6_123.jpg", "weread"))
        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://wfqqreader-1252317822.image.myqcloud.com/cover/1/2/t6_123.jpg", "weread"))
        assertFalse(DeviceMetadataLookup.allowedCoverUrl("https://cdn.weread.qq.com/other/123.jpg", "weread"))
        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://bookcover.yuewen.com/qdbimg/349573/1001/300", "qidian"))
        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://bookcover.yuewen.com/qdbimg/349573/1001/600", "qidian"))
        assertFalse(DeviceMetadataLookup.allowedCoverUrl("https://bookcover.yuewen.com/qdbimg/349573/1001/180", "qidian"))
        assertTrue(DeviceMetadataLookup.allowedCoverUrl("https://lain.bgm.tv/r/800/pic/cover/l/ab/cd/123.jpg", "bangumi"))
    }

    @Test
    fun deviceCredentialsValidateMaskAndClearKeys() {
        val creds = DeviceMetadataCredentials(InMemorySecretStore())
        assertFalse(creds.hasKey("weread"))
        creds.setKey("  sk-1234567890abcd  ", "weread")
        assertTrue(creds.hasKey("weread"))
        assertEquals("sk-1234567890abcd", creds.key("weread"))
        assertEquals("sk-1••••••••abcd", creds.maskedKey("weread"))
        val cfg = creds.configuration()
        assertTrue(cfg.weread)
        assertFalse(cfg.googlebooks)
        assertEquals("sk-1••••••••abcd", cfg.keys?.weread)

        creds.setKey("short", "googlebooks")
        assertEquals("•••••", creds.maskedKey("googlebooks"))

        var rejected = false
        try {
            creds.setKey("bad\nkey", "weread")
        } catch (_: DeviceMetadataException.InvalidKey) {
            rejected = true
        }
        assertTrue(rejected)

        creds.setKey("   ", "weread")
        assertFalse(creds.hasKey("weread"))
        assertNull(creds.maskedKey("weread"))
    }

    @Test
    fun metadataSecretsCacheGrantExpiresAndClearsPerAccount() {
        val tempDir = File.createTempFile("bd-grants-", "").apply { delete(); mkdirs() }
        try {
            val secrets = MetadataSecrets(InMemorySecretStore(), tempDir)
            val a = ServerAccount("https://a.example", "u1")
            val b = ServerAccount("https://a.example", "u2")
            val scopeA = secrets.accountScope(a)
            val scopeB = secrets.accountScope(b)

            val future = System.currentTimeMillis() + 60_000L
            secrets.cacheGrant(
                MetadataDeviceGrant(future.toDouble(), mapOf("k" to "v1"), "export default {}", "https://github.com/a/b"),
                scopeA,
                "personal:src1",
            )
            secrets.cacheGrant(
                MetadataDeviceGrant(future.toDouble(), mapOf("k" to "v2"), "export default {b:1}", null),
                scopeB,
                "personal:src1",
            )
            assertEquals("export default {}", secrets.cachedGrant(scopeA, "personal:src1")?.entry)
            assertEquals("v2", secrets.cachedGrant(scopeB, "personal:src1")?.variables?.get("k"))

            // Expired grant is purged automatically.
            secrets.cacheGrant(
                MetadataDeviceGrant((System.currentTimeMillis() - 1000L).toDouble(), emptyMap(), "stale", null),
                scopeA,
                "personal:expired",
            )
            assertNull(secrets.cachedGrant(scopeA, "personal:expired"))

            // Clearing account A leaves account B untouched.
            secrets.clearAccount(a)
            assertNull(secrets.cachedGrant(scopeA, "personal:src1"))
            assertNotNull(secrets.cachedGrant(scopeB, "personal:src1"))

            // Transfer ID stays stable across same generation+revision, rotates on override change.
            val t1 = secrets.transferId(b, "src1", "gen-1")
            secrets.clearAccount(b)
            assertNotEquals(t1, secrets.transferId(a, "src1", "gen-1"))
            val t2 = secrets.transferId(b, "src1", "gen-1")
            assertEquals(t1, t2)
            secrets.saveDeviceOverrides("gen-1", mapOf("token" to "abc"))
            val t3 = secrets.transferId(b, "src1", "gen-1")
            assertNotEquals(t1, t3)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun metadataReadsExpireCoalesceAndIgnoreInvalidatedResponses() = runBlocking {
        var time = 0L
        val cache = MetadataReadCache<String>(30_000L) { time }
        assertEquals("first", cache.read(false) { "first" })
        time = 29_999L
        assertEquals("first", cache.read(false) { error("fresh") })
        time++
        val response = CompletableDeferred<String>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { cache.read(false) { response.await() } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { cache.read(false) { error("duplicate") } }
        response.complete("updated")
        assertEquals("updated", first.await())
        assertEquals("updated", second.await())
        val pending = CompletableDeferred<String>()
        val old = async(start = CoroutineStart.UNDISPATCHED) { cache.read(true) { pending.await() } }
        cache.invalidate()
        pending.complete("stale")
        old.join()
        assertTrue(old.isCancelled)
        assertNull(cache.value)
    }

    @Test
    fun sourceOwnerRespectsAccountIsolation() {
        val flags = mutableMapOf<String, Boolean>()
        val creds = DeviceMetadataCredentials(InMemorySecretStore())
        creds.setKey("device-key-123456", "weread")
        val owner = MetadataSourceOwner(
            readFlag = { flags[it] ?: false },
            writeFlag = { k, v -> if (v) flags[k] = true else flags.remove(k) },
            credentials = creds,
        )
        val a = ServerAccount("https://a.example", "u1")
        val b = ServerAccount("https://a.example", "u2")

        assertTrue(owner.usesDeviceKey("weread", null))
        assertTrue(owner.usesDeviceKey("weread", a))
        owner.preferAccount("weread", a)
        assertFalse(owner.usesDeviceKey("weread", a))
        assertTrue(owner.usesDeviceKey("weread", b))

        val remoteSources = listOf(PersonalMetadataSource("demo", "Demo", "1.0.0"))
        assertTrue(owner.usesDeviceSource("demo", a, remoteSources))
        owner.preferAccount("personal:demo", a)
        assertFalse(owner.usesDeviceSource("demo", a, remoteSources))
        // If remote disappears, falls back to device copy.
        assertTrue(owner.usesDeviceSource("demo", a, emptyList()))
        assertTrue(owner.usesDeviceSource("demo", b, remoteSources))
    }

    @Test
    fun githubUrlAndZipPackageValidation() {
        val root = DevicePersonalMetadataStore.parseGitHubRepoUrl("https://github.com/BookdockDevs/sample-source")
        assertNotNull(root)
        assertEquals("https://api.github.com/repos/BookdockDevs/sample-source/commits/HEAD", root?.commitApiUrl)

        val tree = DevicePersonalMetadataStore.parseGitHubRepoUrl("https://github.com/BookdockDevs/sample.git/tree/feat/v2")
        assertEquals("sample", tree?.repository)
        assertEquals("https://api.github.com/repos/BookdockDevs/sample/commits/feat%2Fv2", tree?.commitApiUrl)

        assertNull(DevicePersonalMetadataStore.parseGitHubRepoUrl("http://github.com/a/b"))
        assertNull(DevicePersonalMetadataStore.parseGitHubRepoUrl("https://github.com/a/b/blob/main/x.js"))
        assertNull(DevicePersonalMetadataStore.parseGitHubRepoUrl("https://user@github.com/a/b"))

        assertFalse(DevicePersonalMetadataStore.isValidRelativePackagePath("../evil.js"))
        assertFalse(DevicePersonalMetadataStore.isValidRelativePackagePath("a\\b.js"))
        assertFalse(DevicePersonalMetadataStore.isValidRelativePackagePath("C:/x.js"))
        assertTrue(DevicePersonalMetadataStore.isValidRelativePackagePath("src/index.js"))

        // Nested single top-level folder (GitHub codeload format)
        val nestedZip = buildZip(
            mapOf(
                "repo-abc/manifest.json" to """{"id":"demo-src","name":"Demo","version":"1.0.0","entry":"src/index.js","icon":"icon.png"}""".toByteArray(),
                "repo-abc/src/index.js" to "export default { search() { return [] } }".toByteArray(),
                "repo-abc/icon.png" to byteArrayOf(1, 2, 3, 4),
            ),
        )
        val contents = DevicePersonalMetadataStore.readArchive(nestedZip)
        assertTrue(contents.manifest.contains("demo-src"))
        assertTrue(contents.entry.contains("export default"))
        assertEquals(4, contents.icon?.size)

        // Path traversal rejected
        val traversalZip = buildZip(
            mapOf(
                "manifest.json" to """{"id":"evil","name":"Evil","version":"1.0.0","entry":"../outside.js"}""".toByteArray(),
                "outside.js" to "bad".toByteArray(),
            ),
        )
        var rejected = false
        try {
            DevicePersonalMetadataStore.readArchive(traversalZip)
        } catch (_: DeviceMetadataException.InvalidInput) {
            rejected = true
        }
        assertTrue(rejected)
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
