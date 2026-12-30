package app.bookdock.android.data.device

import app.bookdock.android.model.DeviceAiConnection
import app.bookdock.android.model.DeviceAiModel
import app.bookdock.android.model.InstanceAiMode
import app.bookdock.android.model.ReaderAiCommand
import app.bookdock.android.model.ReaderAiConstants
import app.bookdock.android.model.ReaderAiContext
import app.bookdock.android.model.ReaderAiDestination
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderAiOption
import app.bookdock.android.model.ServerAccount
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderAiStoreTest {
    private fun newStore(
        secretStore: SecretBlobStore = InMemorySecretStore(),
        client: OkHttpClient = DeviceAiProvider.defaultClient(),
        jsEngine: NativeAiEngine? = null,
    ): ReaderAiStore {
        val dir = Files.createTempDirectory("reader-ai-test").toFile()
        return ReaderAiStore(dir, DeviceAiProvider(secretStore, client), InMemoryAiKeyValueStore(), jsEngine)
    }

    @Test
    fun builtInCommandsAndModesSeedAndRestore() {
        val store = newStore()
        assertEquals(ReaderAiConstants.builtInCommands.size, store.effectiveDeviceCommands().size)
        assertFalse(store.hasMissingBuiltInCommands())

        store.deleteCommand("explain-selection")
        assertTrue(store.hasMissingBuiltInCommands())
        assertEquals(1, store.restoreBuiltInCommands())
        assertFalse(store.hasMissingBuiltInCommands())

        val defaultModes = store.effectiveDeviceAssistantModes()
        assertEquals(1, defaultModes.size)
        assertEquals("assistant", defaultModes.first().id)

        val saved = store.saveDeviceAssistantModes(
            customModes = listOf(InstanceAiMode("tutor", "导读", "引导思考", builtIn = false)),
            defaultMode = InstanceAiMode("assistant", "助理", "自定义默认", builtIn = true),
        )
        assertEquals(2, saved.size)
        val reset = store.saveDeviceAssistantModes(
            customModes = saved.filter { !it.builtIn },
            resetDefault = true,
        )
        assertTrue(reset.any { it.id == "assistant" && it.prompt == ReaderAiConstants.builtInAssistantModes.first().prompt })
    }

    @Test
    fun sessionResumeWindowExpiresAfterFourHours() {
        val store = newStore()
        val acc = ServerAccount("https://example.com", "u1")
        store.setLastActiveConversationId("conv-1", "pos-1", acc, nowMs = 1_000L)
        assertEquals("conv-1", store.lastActiveConversationId("pos-1", acc, nowMs = 1_000L + 60_000L))
        assertNull(
            store.lastActiveConversationId(
                "pos-1",
                acc,
                nowMs = 1_000L + ReaderAiConstants.SESSION_RESUME_WINDOW_MS + 1L,
            ),
        )
    }

    @Test
    fun accountIsolationAndClearPersonalConnections() {
        val secrets = InMemorySecretStore()
        val store = newStore(secretStore = secrets)
        val accA = ServerAccount("https://example.com", "u1")
        val accB = ServerAccount("https://example.com", "u2")
        val standalone = DeviceAiConnection(
            id = "local-1",
            name = "Standalone",
            dialect = DeviceAiConnection.Dialect.OPEN_AI,
            endpoint = "https://api.openai.com/v1",
        )
        val scopedA = DeviceAiConnection(
            id = "acc-a-1",
            name = "Alice Remote",
            dialect = DeviceAiConnection.Dialect.OPEN_AI,
            endpoint = "https://api.openai.com/v1",
            remoteId = "r1",
            accountScope = ReaderAiConstants.accountScope(accA),
        )
        store.saveConnection(standalone)
        store.setCredential("sk-local", standalone.id)
        store.saveModel(DeviceAiModel(id = "m-local", connectionId = standalone.id, name = "gpt-4o", upstreamId = "gpt-4o"))

        store.saveConnection(scopedA)
        store.setCredential("sk-alice", scopedA.id)
        store.saveModel(DeviceAiModel(id = "m-alice", connectionId = scopedA.id, name = "gpt-4o-mini", upstreamId = "gpt-4o-mini"))

        assertEquals(2, store.deviceOptions(accA).size)
        assertEquals(1, store.deviceOptions(accB).size)

        val local = store.deviceOptions(accB).single()
        val personal = store.deviceOptions(accA).single { it.destination != local.destination }
        val original = store.createConversation("book", personal, false)
        val switched = store.createConversation("book", personal, false)
        val standaloneChat = store.createConversation("book", local, false)
        assertTrue(runCatching { store.ensureConversation(original, local) }.isFailure)
        store.switchModel(switched, local)
        store.clearPersonalConnections(accA)
        assertEquals(setOf(original.id, switched.id, standaloneChat.id), store.conversations("book", accA).map { it.id }.toSet())
        assertEquals(standaloneChat.id, store.conversations("book", accB).single().id)
        assertEquals(standaloneChat.id, store.conversations("book", null).single().id)
        assertEquals(1, store.deviceOptions(accA).size)
        assertEquals("m-local", (store.deviceOptions(accA).first().destination as ReaderAiDestination.Device).modelId)
        store.deleteConnection(standalone.id)
        assertEquals(standaloneChat.id, store.conversations("book", null).single().id)
    }

    @Test
    fun invalidStorageDoesNotGetReplacedOnWrite() {
        val dir = Files.createTempDirectory("reader-ai-invalid").toFile()
        val store = ReaderAiStore(dir, DeviceAiProvider(InMemorySecretStore()), InMemoryAiKeyValueStore(), null)
        val file = dir.resolve("reader-ai.json")
        for (invalid in listOf("", "{", """{"conversations":[{}]}""")) {
            file.writeText(invalid)
            assertTrue(runCatching { store.restoreBuiltInCommands() }.isFailure)
            assertEquals(invalid, file.readText())
        }
    }

    @Test
    fun localToolLoopExecutesToolThenStreamsFinalAnswerAndSwitchesRevision() = runBlocking {
        val secrets = InMemorySecretStore()
        val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"答案【1】\"}}]}\ndata: [DONE]\n"
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(sse.toResponseBody("text/event-stream".toMediaType()))
                    .build()
            })
            .build()
        var stepCount = 0
        val fakeEngine = object : NativeAiEngine {
            override suspend fun start(inputJson: String): NativeAiSession = object : NativeAiSession {
                override suspend fun next(resultJson: String): String {
                    stepCount++
                    return when (stepCount) {
                        1 -> """{"tool":{"name":"search_book","arguments":"{\"query\":\"道\"}"}}"""
                        2 -> """{"body":{"model":"gpt-4o","messages":[],"stream":true}}"""
                        else -> """{"answer":{"content":"最终回答【1】","citations":[{"id":"c1","chapterIndex":0,"chapterId":"ch1","chapterTitle":"第一章","startOffset":0,"endOffset":3,"excerpt":"道可道","revisionId":"rev-1"}],"receipt":{"selectionChars":0,"beforeChars":0,"contextChars":10,"sourceCfi":"none"}}}"""
                    }
                }
                override suspend fun event(rawEventJson: String): String =
                    JSONObject(rawEventJson).getJSONArray("choices").getJSONObject(0).getJSONObject("delta").getString("content")
                override suspend fun finish(): String = """{"text":"答案【1】","completed":true,"toolCalls":[]}"""
                override suspend fun dispose() = Unit
            }
        }
        val store = newStore(secrets, client, fakeEngine)
        val conn = DeviceAiConnection(
            id = "c1",
            name = "OpenAI",
            dialect = DeviceAiConnection.Dialect.OPEN_AI,
            endpoint = "https://api.openai.com/v1",
        )
        store.saveConnection(conn)
        store.setCredential("sk-local", conn.id)
        val model = DeviceAiModel(id = "m1", connectionId = conn.id, name = "gpt-4o", upstreamId = "gpt-4o")
        store.saveModel(model)
        val opt = ReaderAiOption(
            destination = ReaderAiDestination.Device(conn.id, conn.destination, model.id, model.upstreamId),
            name = model.name,
            connectionName = conn.name,
        )
        val posKey = "reader.device.book1.rev-1"
        var toolCalled = false
        store.setLocalBookToolExecutor(posKey) { name, args, scope ->
            toolCalled = (name == "search_book" && args.optString("query") == "道" && scope == "to_here")
            """{"hits":[]}"""
        }
        val conv = store.createConversation(posKey, opt, explicitlySelected = true)
        val chunks = mutableListOf<String>()
        val result = store.send(
            conversationId = conv.id,
            positionKey = posKey,
            isDeviceBook = true,
            serverBookId = null,
            revisionId = "rev-1",
            server = null,
            prompt = "道是什么？",
            attachment = ReaderAiContext.build(),
            readingScope = "to_here",
            enabledTools = listOf("search_book"),
        ) { job -> if (job.content.isNotEmpty()) chunks.add(job.content) }
        assertTrue(toolCalled)
        assertTrue(chunks.any { it.contains("答案") })
        val reply = result.messages.last { it.role == ReaderAiMessage.Role.ASSISTANT }
        assertEquals("最终回答【1】", reply.content)
        assertEquals(1, reply.citations.size)
        assertNotNull(result.messages.first { it.role == ReaderAiMessage.Role.USER }.retry)
    }

    @Test
    fun commandValidationRejectsBlankNameOrPrompt() {
        val store = newStore()
        var rejected = false
        try {
            store.saveCommand(ReaderAiCommand(name = "   ", prompt = "hello"))
        } catch (_: app.bookdock.android.model.ReaderServiceException.InvalidInput) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test
    fun contextJsonOmitsNullOptionalFieldsForStrictServerSchema() {
        val ctx = ReaderAiContext.build(
            chapterIndex = 2,
            chapters = listOf(
                app.bookdock.android.model.ReaderAiChapterReference(
                    chapterIndex = 2,
                    chapterTitle = null,
                    text = "正文片段",
                    chapterHref = null,
                ),
            ),
        )
        val json = ctx.toJson()
        assertEquals(2, json.getInt("chapterIndex"))
        assertEquals("none", json.getString("cfiRange"))
        assertEquals("", json.getString("selection"))
        assertTrue(!json.has("chapterTitle"))
        assertTrue(!json.has("chapterHref"))
        assertTrue(!json.has("paragraph"))
        val ref = json.getJSONArray("chapterReferences").getJSONObject(0)
        assertTrue(!ref.has("chapterTitle"))
        assertTrue(!ref.has("chapterHref"))
        assertEquals("正文片段", ref.getString("text"))
    }
}
