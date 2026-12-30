package app.bookdock.android.data.device

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.createSpeechService
import app.bookdock.android.data.server.deleteSpeechService
import app.bookdock.android.data.server.reorderSpeechServices
import app.bookdock.android.data.server.speechProviders
import app.bookdock.android.data.server.speechServices
import app.bookdock.android.data.server.speechVoices
import app.bookdock.android.data.server.synthesizeServerSpeech
import app.bookdock.android.data.server.testSpeechService
import app.bookdock.android.data.server.testSpeechServiceDraft
import app.bookdock.android.data.server.updateSpeechService
import app.bookdock.android.model.DeviceTtsException
import app.bookdock.android.model.DeviceTtsService
import app.bookdock.android.model.InstanceSpeechServiceDraft
import app.bookdock.android.model.ReaderSpeechPreferences
import app.bookdock.android.model.ServerSession
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.SpeechEngineType
import app.bookdock.android.model.TtsOptionValue
import app.bookdock.android.model.TtsProviderPreset
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class InMemorySecretBlobStore : SecretBlobStore {
    private val map = LinkedHashMap<String, String>()
    override fun read(scope: String, id: String): String? = map["$scope|$id"]
    override fun save(scope: String, id: String, value: String) {
        map["$scope|$id"] = value
    }

    override fun clear(scope: String, id: String?) {
        if (id != null) map.remove("$scope|$id")
        else map.keys.removeAll { it.startsWith("$scope|") }
    }
}

class TtsFoundationTest {
    @Test
    fun providerPresetRulesMatchIos() {
        assertEquals("openai", TtsProviderPreset.canonicalProvider("openai-compatible"))
        assertEquals(listOf("appKey", "accessKeyId", "accessKeySecret"), TtsProviderPreset.requiredSecretKeys("aliyun"))
        assertEquals(listOf("apiKey"), TtsProviderPreset.requiredSecretKeys("openai"))
        assertFalse(TtsProviderPreset.requiresModel("azure"))
        assertFalse(TtsProviderPreset.requiresModel("aliyun"))
        assertTrue(TtsProviderPreset.requiresModel("dashscope"))
    }

    @Test
    fun speechPreferencesRoundTripAndClampRate() {
        val prefs = ReaderSpeechPreferences(
            engine = SpeechEngineType.SERVICE,
            serviceId = "svc-1",
            voiceId = "alloy",
            rate = 5.0,
        ).clamped()
        assertEquals(2.0, prefs.rate, 0.0001)
        val restored = ReaderSpeechPreferences.fromJson(prefs.toJson())
        assertEquals(prefs, restored)

        val low = ReaderSpeechPreferences(rate = 0.1).clamped()
        assertEquals(0.5, low.rate, 0.0001)
    }

    @Test
    fun credentialsAreBoundToDestinationHash() {
        val secretStore = InMemorySecretBlobStore()
        val provider = DeviceTtsProvider(secretStore, edgeCodec = null)
        val original = DeviceTtsService(
            id = "svc-openai",
            name = "My OpenAI",
            provider = "openai",
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4o-mini-tts",
        )
        provider.saveSecrets(mapOf("apiKey" to "sk-test-123"), original)
        assertTrue(provider.hasCredentials(original))
        assertEquals("sk-test-123", provider.loadSecrets(original)["apiKey"])

        val tampered = original.copy(baseUrl = "https://evil.example.com/v1")
        assertFalse(provider.hasCredentials(tampered))
        val threw = runCatching { provider.loadSecrets(tampered) }.exceptionOrNull()
        assertTrue(threw is DeviceTtsException.MissingCredentials)
    }

    @Test
    fun validationEnforcesAzureRegionModelAndSecrets() {
        val azure = DeviceTtsService(name = "Azure", provider = "azure")
        assertTrue(runCatching { azure.validate(mapOf("apiKey" to "k"), requireSecrets = true) }.isFailure)
        val azureWithRegion = azure.copy(options = mapOf("region" to TtsOptionValue.Text("eastasia")))
        azureWithRegion.validate(mapOf("apiKey" to "k"), requireSecrets = true)

        val aliyun = DeviceTtsService(name = "Aliyun", provider = "aliyun")
        assertTrue(runCatching { aliyun.validate(mapOf("appKey" to "a"), requireSecrets = true) }.isFailure)
        aliyun.validate(mapOf("appKey" to "a", "accessKeyId" to "id", "accessKeySecret" to "sec"), requireSecrets = true)
    }

    @Test
    fun pcmToWavAndDecodeHexProduceValidOutput() {
        val pcm = ByteArray(480) { (it % 127).toByte() }
        val wav = DeviceTtsProvider.pcmToWav(pcm, sampleRate = 24_000, channels = 1)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + pcm.size, header.getInt(4))
        assertEquals(24_000, header.getInt(24))
        assertEquals(pcm.size, header.getInt(40))

        val hex = DeviceTtsProvider.decodeHex("49443303")
        assertNotNull(hex)
        assertEquals(4, hex!!.size)
        assertEquals(0x49.toByte(), hex[0])
        assertNull(DeviceTtsProvider.decodeHex("abc"))
        assertNull(DeviceTtsProvider.decodeHex("zzzz"))
    }

    @Test
    fun edgeSecMsGecIsBucketedAndFormatted() {
        val g1 = DeviceTtsProvider.generateEdgeSecMsGec(1_700_000_100.0)
        val g2 = DeviceTtsProvider.generateEdgeSecMsGec(1_700_000_150.0)
        val g3 = DeviceTtsProvider.generateEdgeSecMsGec(1_700_000_400.0)
        assertEquals(g1, g2)
        assertTrue(g1 != g3)
        assertTrue(Regex("^[0-9A-F]{16}-[0-9A-F]{64}$").matches(g1))
    }

    private val serviceJson = """{"id":"s","name":"S","provider":"openai","mine":true,"enabled":true,"credentialsConfigured":true}"""

    private fun server(account: ServerAccount, reply: (Request) -> String) = BookDockServer(
        baseUrl = BookDockServer.normalizeBaseUrl(account.instanceUrl),
        saveSession = {},
        replaceSession = { _, _ -> },
        initialSession = ServerSession(account, "session"),
        configureHttpClient = {
            addInterceptor { chain ->
                val request = chain.request()
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(reply(request).toResponseBody()).build()
            }
        },
    )

    @Test
    fun serverContractsAndInvalidSnapshots() = runBlocking {
        val account = ServerAccount("https://demo.example.com", "reader")
        var snapshot = """{"data":[$serviceJson]}"""
        var reads = 0
        var deleted = false
        val client = server(account) { request ->
            val body = request.body?.takeIf { it.contentLength() > 0 }?.let { JSONObject(Buffer().also(it::writeTo).readUtf8()) }
            assertTrue(request.url.encodedPath.startsWith("/api/v1/tts/"))
            when (request.method + " " + request.url.encodedPath.removePrefix("/api/v1/tts/")) {
                "GET providers" -> """{"data":[{"id":"azure","defaultBaseUrl":null,"defaultModel":null}]}"""
                "GET services" -> { reads++; snapshot }
                "GET services/s/voices" -> """{"data":[{"id":"v","name":"Voice","lang":"en"}]}"""
                "POST services" -> {
                    assertTrue(body!!.isNull("baseUrl"))
                    assertEquals("key", body.getJSONObject("secrets").getString("apiKey"))
                    """{"data":$serviceJson}"""
                }
                "PUT services/s" -> {
                    assertFalse(body!!.getBoolean("enabled"))
                    """{"data":$serviceJson}"""
                }
                "PUT services/order" -> {
                    assertEquals("s", body!!.getJSONArray("ids").getString(0))
                    snapshot
                }
                "POST services/test", "POST services/s/test" -> """{"data":{"ok":true}}"""
                "POST speech" -> {
                    assertEquals("s", body!!.getString("serviceId"))
                    assertEquals("text", body.getString("text"))
                    "abc"
                }
                "POST edge/speech" -> {
                    assertFalse(body!!.has("serviceId"))
                    """{"data":{"audioBase64":"YWJj","boundaries":[{"text":"a","offset":10,"duration":2}]}}"""
                }
                "DELETE services/s" -> {
                    deleted = true
                    """{"data":null}"""
                }
                else -> error(request.url.toString())
            }
        }
        val preset = client.speechProviders().single()
        assertNull(preset.defaultBaseUrl)
        assertNull(preset.defaultModel)
        val saved = client.speechServices()
        assertEquals(saved, client.speechServices())
        assertEquals(1, reads)
        for (invalid in listOf("{}", """{"data":[{}]}""")) {
            snapshot = invalid
            assertTrue(runCatching { client.speechServices(force = true) }.isFailure)
            assertEquals(saved, client.cachedSpeechServices)
        }
        snapshot = """{"data":[$serviceJson]}"""
        val secrets = mapOf("apiKey" to "key")
        assertEquals("s", client.createSpeechService("S", "openai", null, "model", null, emptyMap(), secrets).id)
        assertNull(client.cachedSpeechServices)
        assertEquals("v", client.speechVoices("s").single().id)
        client.updateSpeechService("s", JSONObject().put("enabled", false))
        assertEquals(saved, client.reorderSpeechServices(listOf("s")))
        assertTrue(client.testSpeechService("s"))
        assertTrue(client.testSpeechServiceDraft(InstanceSpeechServiceDraft("S", "openai", null, "model", null, emptyMap(), secrets)))
        val raw = client.synthesizeServerSpeech("text", "s", "v", 1.0, account)
        val edge = client.synthesizeServerSpeech("text", null, "v", 1.0, account)
        assertEquals("abc", raw.data.decodeToString())
        assertTrue(raw.data.contentEquals(edge.data))
        assertEquals("a", edge.boundaries.single().text)
        client.deleteSpeechService("s")
        assertTrue(deleted)
    }

    @Test
    fun deviceTtsStorePersistsReordersAndClearsPerAccount() = runBlocking {
        val tempDir: File = Files.createTempDirectory("tts-store-test").toFile()
        try {
            val secretStore = InMemorySecretBlobStore()
            val provider = DeviceTtsProvider(secretStore, edgeCodec = null)
            val store = DeviceTtsStore(tempDir, provider)

            val s1 = DeviceTtsService(id = "a", name = "A", provider = "openai", model = "m1")
            val s2 = DeviceTtsService(id = "b", name = "B", provider = "dashscope", model = "qwen3-tts-instruct-flash")
            store.saveStandaloneService(s1, mapOf("apiKey" to "k1"))
            store.saveStandaloneService(s2, mapOf("apiKey" to "k2"))
            assertEquals(listOf("a", "b"), store.standaloneServices().map { it.id })

            store.reorderStandaloneServices(listOf("b", "a"))
            assertEquals(listOf("b", "a"), store.standaloneServices().map { it.id })

            store.setEnabled("a", false)
            assertFalse(store.service("a")!!.enabled)

            // Verify synced record cleared per account without touching standalone services
            val account = ServerAccount("https://demo.example.com", "user-1")
            val other = ServerAccount(account.instanceUrl, "user-2")
            var clearDuringFetch = false
            fun remote(owner: ServerAccount) = server(owner) { request ->
                when (request.url.encodedPath) {
                    "/api/v1/tts/services" -> """{"data":[$serviceJson]}"""
                    "/api/v1/tts/services/s/device-credential" -> {
                        if (clearDuringFetch) store.clearPersonalServices(owner)
                        """{"data":{"serviceId":"s","provider":"openai","model":"m","secrets":{"apiKey":"${owner.userId}"}}}"""
                    }
                    else -> error(request.url.toString())
                }
            }
            val client = remote(account)
            val second = remote(other)
            val services = client.speechServices()
            store.syncPersonalServices(services, account, client)
            store.syncPersonalServices(services, other, second)
            val synced = requireNotNull(store.syncedService("s", account))
            assertEquals(account.userId, store.loadSecrets(synced)["apiKey"])
            store.clearPersonalServices(account)
            assertNull(store.syncedService("s", account))
            assertNull(secretStore.read(DeviceTtsProvider.CREDENTIAL_SCOPE, synced.id))
            assertEquals(other.userId, store.loadSecrets(requireNotNull(store.syncedService("s", other)))["apiKey"])
            clearDuringFetch = true
            store.syncPersonalServices(services, account, client)
            assertNull(store.syncedService("s", account))
            store.syncPersonalServices(emptyList(), other, second)
            assertNull(store.syncedService("s", other))
            assertEquals(2, store.standaloneServices().size)

            store.deleteService("a")
            assertNull(store.service("a"))
            assertNull(secretStore.read(DeviceTtsProvider.CREDENTIAL_SCOPE, "a"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun instanceSpeechServiceParsesJsonAndOptions() {
        val json = JSONObject(
            """
            {
              "id": "tts-1",
              "name": "通义千问朗读",
              "provider": "dashscope",
              "baseUrl": "https://dashscope.aliyuncs.com",
              "model": "qwen3-tts-instruct-flash",
              "defaultVoice": "Cherry",
              "options": { "region": "eastasia", "speed": 1.2, "stream": true },
              "credentialsConfigured": true,
              "enabled": true,
              "order": 10,
              "availability": "user",
              "mine": true
            }
            """.trimIndent(),
        )
        val parsed = app.bookdock.android.model.InstanceSpeechService.fromJson(json)
        assertNotNull(parsed)
        assertEquals("tts-1", parsed!!.id)
        assertEquals("eastasia", parsed.options["region"]?.stringValue)
        assertEquals("1.2", parsed.options["speed"]?.stringValue)
        assertEquals("true", parsed.options["stream"]?.stringValue)
        assertTrue(parsed.credentialsConfigured)
        assertTrue(parsed.mine)
    }
}
