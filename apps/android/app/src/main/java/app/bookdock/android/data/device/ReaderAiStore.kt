package app.bookdock.android.data.device

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.data.server.acknowledgeAiJob
import app.bookdock.android.data.server.aiDeviceCredential
import app.bookdock.android.data.server.cachedAiThreadDetail
import app.bookdock.android.data.server.cachedAiThreads
import app.bookdock.android.data.server.cancelAiJob
import app.bookdock.android.data.server.createAiJob
import app.bookdock.android.data.server.fetchAiJob
import app.bookdock.android.data.server.fetchAiJobs
import app.bookdock.android.data.server.fetchAiMessageRevisions
import app.bookdock.android.data.server.fetchAiThreadDetail
import app.bookdock.android.data.server.fetchAiThreads
import app.bookdock.android.data.server.fetchReaderAiStatus
import app.bookdock.android.data.server.localAiTurn
import app.bookdock.android.data.server.selectAiMessageRevision
import app.bookdock.android.model.DeviceAiConnection
import app.bookdock.android.model.DeviceAiModel
import app.bookdock.android.model.InstanceAIStatus
import app.bookdock.android.model.InstanceAiCitation
import app.bookdock.android.model.InstanceAiConfiguration
import app.bookdock.android.model.InstanceAiConversationSettings
import app.bookdock.android.model.InstanceAiJob
import app.bookdock.android.model.InstanceAiMessageRevision
import app.bookdock.android.model.InstanceAiMode
import app.bookdock.android.model.InstanceAiReceipt
import app.bookdock.android.model.InstanceAiRetryRecipe
import app.bookdock.android.model.InstanceAiToolEvent
import app.bookdock.android.model.ReaderAiCommand
import app.bookdock.android.model.ReaderAiCommandChoice
import app.bookdock.android.model.ReaderAiConstants
import app.bookdock.android.model.ReaderAiContext
import app.bookdock.android.model.ReaderAiConversation
import app.bookdock.android.model.ReaderAiDestination
import app.bookdock.android.model.ReaderAiMessage
import app.bookdock.android.model.ReaderAiOption
import app.bookdock.android.model.ReaderAiPending
import app.bookdock.android.model.ReaderServiceException
import app.bookdock.android.model.ServerAccount
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

/**
 * Simple key-value storage abstraction for AI panel memory/settings so [ReaderAiStore]
 * can be unit-tested on the JVM without Android SharedPreferences.
 */
interface AiKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getLong(key: String): Long?
    fun putLong(key: String, value: Long?)
}

class InMemoryAiKeyValueStore : AiKeyValueStore {
    private val strings = mutableMapOf<String, String>()
    private val longs = mutableMapOf<String, Long>()
    override fun getString(key: String): String? = strings[key]
    override fun putString(key: String, value: String?) {
        if (value == null) strings.remove(key) else strings[key] = value
    }
    override fun getLong(key: String): Long? = longs[key]
    override fun putLong(key: String, value: Long?) {
        if (value == null) longs.remove(key) else longs[key] = value
    }
}

data class ReaderAiPanelMemory(
    val inputText: String = "",
    val selectedChapterIndices: List<Int> = emptyList(),
    val attachedSelectionCfi: String? = null,
    val attachedSelectionText: String? = null,
    val attachedSelectionChapter: String? = null,
    val attachedSelectionHref: String? = null,
) {
    val isEmpty: Boolean
        get() = inputText.isEmpty() && selectedChapterIndices.isEmpty() && attachedSelectionCfi.isNullOrEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("inputText", inputText)
        put("selectedChapterIndices", JSONArray(selectedChapterIndices))
        if (attachedSelectionCfi != null) put("attachedSelectionCfi", attachedSelectionCfi)
        if (attachedSelectionText != null) put("attachedSelectionText", attachedSelectionText)
        if (attachedSelectionChapter != null) put("attachedSelectionChapter", attachedSelectionChapter)
        if (attachedSelectionHref != null) put("attachedSelectionHref", attachedSelectionHref)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderAiPanelMemory {
            if (obj == null) return ReaderAiPanelMemory()
            val arr = obj.optJSONArray("selectedChapterIndices")
            val indices = arr?.let { List(it.length()) { i -> it.optInt(i) } } ?: emptyList()
            return ReaderAiPanelMemory(
                inputText = obj.optString("inputText", ""),
                selectedChapterIndices = indices,
                attachedSelectionCfi = obj.optString("attachedSelectionCfi", "").takeIf { it.isNotEmpty() },
                attachedSelectionText = obj.optString("attachedSelectionText", "").takeIf { it.isNotEmpty() },
                attachedSelectionChapter = obj.optString("attachedSelectionChapter", "").takeIf { it.isNotEmpty() },
                attachedSelectionHref = obj.optString("attachedSelectionHref", "").takeIf { it.isNotEmpty() },
            )
        }
    }
}

data class ReaderAiPanelSettings(
    val readingScope: String = "to_here",
    val enabledTools: List<String> = ReaderAiConstants.serverToolNames,
    val assistantModeId: String = "assistant",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("readingScope", readingScope)
        put("enabledTools", JSONArray(enabledTools))
        put("assistantModeId", assistantModeId)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderAiPanelSettings {
            if (obj == null) return ReaderAiPanelSettings()
            val arr = obj.optJSONArray("enabledTools")
            val tools = arr?.let {
                (0 until it.length()).mapNotNull { i -> it.optString(i).takeIf(String::isNotEmpty) }
            } ?: ReaderAiConstants.serverToolNames
            return ReaderAiPanelSettings(
                readingScope = if (obj.optString("readingScope") == "full_book") "full_book" else "to_here",
                enabledTools = tools,
                assistantModeId = obj.optString("assistantModeId", "assistant").ifBlank { "assistant" },
            )
        }
    }
}

typealias LocalBookToolExecutor = suspend (name: String, arguments: JSONObject, readingScope: String) -> String

/**
 * Persistent reader AI store & orchestrator mirroring iOS `ReaderAI.swift`.
 * Handles device connections/models/commands/modes, mirrored account connections,
 * local and server-backed conversations, 4h session resume window, panel memory,
 * local tool-loop execution via `native-ai.js`, and server background AI jobs.
 */
class ReaderAiStore(
    directory: File,
    val provider: DeviceAiProvider,
    private val kvStore: AiKeyValueStore,
    private val jsEngine: NativeAiEngine?,
) {
    private val file = File(directory, "reader-ai.json")
    private val lock = Any()
    private val active = ConcurrentHashMap.newKeySet<String>()
    private val localJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var executorScope: String? = null

    @Volatile
    private var localBookToolExecutor: LocalBookToolExecutor? = null

    private data class State(
        var connections: MutableList<DeviceAiConnection> = mutableListOf(),
        var models: MutableList<DeviceAiModel> = mutableListOf(),
        var commands: MutableList<ReaderAiCommand> = mutableListOf(),
        var commandsSeeded: Boolean? = null,
        var assistantModes: MutableList<InstanceAiMode> = mutableListOf(),
        var conversations: MutableList<ReaderAiConversation> = mutableListOf(),
        var preferredSource: ReaderAiDestination.Source? = null,
        var preferredDeviceModel: String? = null,
    )

    fun setLocalBookToolExecutor(positionKey: String, executor: LocalBookToolExecutor?) {
        val key = ReaderAiConstants.readerAiKey(positionKey)
        if (executor == null && executorScope != key) return
        executorScope = if (executor == null) null else key
        localBookToolExecutor = executor
    }

    private fun readLocked(): State {
        if (Files.notExists(file.toPath())) return State()
        val obj = JSONObject(file.readText(Charsets.UTF_8))
        return State(
            connections = obj.getJSONArray("connections").mapObjects(DeviceAiConnection::fromJson),
            models = obj.getJSONArray("models").mapObjects(DeviceAiModel::fromJson),
            commands = obj.getJSONArray("commands").mapObjects(ReaderAiCommand::fromJson),
            commandsSeeded = if (obj.has("commandsSeeded") && !obj.isNull("commandsSeeded")) obj.optBoolean("commandsSeeded") else null,
            assistantModes = obj.getJSONArray("assistantModes").mapObjects(InstanceAiMode::fromJson),
            conversations = obj.getJSONArray("conversations").mapObjects(ReaderAiConversation::fromJson),
            preferredSource = if (obj.has("preferredSource") && !obj.isNull("preferredSource")) {
                ReaderAiDestination.Source.fromRaw(obj.optString("preferredSource"))
            } else null,
            preferredDeviceModel = if (obj.has("preferredDeviceModel") && !obj.isNull("preferredDeviceModel")) {
                obj.optString("preferredDeviceModel").takeIf { it.isNotEmpty() }
            } else null,
        )
    }

    // Resolve legacy owners while the original connection still exists.
    private fun bindOwners(state: State) {
        state.conversations.forEachIndexed { index, conversation ->
            if (conversation.ownerScope != null && conversation.ownerScope != "device") return@forEachIndexed
            val owner = when (val dest = conversation.destination) {
                is ReaderAiDestination.Instance -> ReaderAiConstants.accountScope(dest.account)
                is ReaderAiDestination.Device -> {
                    val connection = state.connections.firstOrNull { it.id == dest.connectionId } ?: return@forEachIndexed
                    connection.accountScope ?: "device"
                }
            }
            if (owner != conversation.ownerScope) state.conversations[index] = conversation.copy(ownerScope = owner)
        }
    }

    private fun writeLocked(state: State) {
        val parent = file.parentFile ?: return
        if (!parent.exists()) parent.mkdirs()
        val obj = JSONObject()
            .put("connections", JSONArray().apply { state.connections.forEach { put(it.toJson()) } })
            .put("models", JSONArray().apply { state.models.forEach { put(it.toJson()) } })
            .put("commands", JSONArray().apply { state.commands.forEach { put(it.toJson()) } })
            .put("assistantModes", JSONArray().apply { state.assistantModes.forEach { put(it.toJson()) } })
            .put("conversations", JSONArray().apply { state.conversations.forEach { put(it.toJson()) } })
        state.commandsSeeded?.let { obj.put("commandsSeeded", it) }
        state.preferredSource?.let { obj.put("preferredSource", it.rawValue) }
        state.preferredDeviceModel?.let { obj.put("preferredDeviceModel", it) }
        val temp = File(parent, "${file.name}.tmp")
        temp.writeText(obj.toString(), Charsets.UTF_8)
        runCatching {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun <T> update(edit: (State) -> T): T = synchronized(lock) {
        val state = readLocked()
        bindOwners(state)
        val result = edit(state)
        bindOwners(state)
        writeLocked(state)
        result
    }

    private fun <T> read(block: (State) -> T): T = synchronized(lock) { block(readLocked()) }

    private fun resolvedCommands(state: State): List<ReaderAiCommand> =
        if (state.commandsSeeded != true && state.commands.isEmpty()) {
            ReaderAiConstants.builtInCommands
        } else {
            state.commands.toList()
        }

    private fun ensureCommandsSeeded(state: State) {
        if (state.commandsSeeded != true && state.commands.isEmpty()) {
            state.commands.addAll(ReaderAiConstants.builtInCommands)
        }
        state.commandsSeeded = true
    }

    data class DeviceConfiguration(
        val connections: List<DeviceAiConnection>,
        val models: List<DeviceAiModel>,
        val commands: List<ReaderAiCommand>,
    )

    fun deviceConfiguration(): DeviceConfiguration = read { state ->
        DeviceConfiguration(state.connections.toList(), state.models.toList(), resolvedCommands(state))
    }

    fun effectiveDeviceCommands(): List<ReaderAiCommand> = read(::resolvedCommands)

    fun effectiveDeviceAssistantModes(): List<InstanceAiMode> = read { state ->
        if (state.assistantModes.isEmpty()) ReaderAiConstants.builtInAssistantModes else state.assistantModes.toList()
    }

    fun saveDeviceAssistantModes(
        customModes: List<InstanceAiMode>,
        defaultMode: InstanceAiMode? = null,
        resetDefault: Boolean = false,
    ): List<InstanceAiMode> = update { state ->
        val fallback = defaultMode ?: ReaderAiConstants.builtInAssistantModes.first()
        val custom = customModes.filter { !it.builtIn && it.id.isNotBlank() }
        val next = if (resetDefault) {
            custom + ReaderAiConstants.builtInAssistantModes.first()
        } else {
            listOf(fallback) + custom
        }
        state.assistantModes.clear()
        state.assistantModes.addAll(next)
        next
    }

    fun hasMissingBuiltInCommands(): Boolean {
        val existing = effectiveDeviceCommands().map { it.id }.toSet()
        return ReaderAiConstants.builtInCommands.any { it.id !in existing }
    }

    fun restoreBuiltInCommands(): Int = update { state ->
        ensureCommandsSeeded(state)
        val existing = state.commands.map { it.id }.toSet()
        var added = 0
        for (seed in ReaderAiConstants.builtInCommands) {
            if (seed.id !in existing) {
                state.commands.add(seed)
                added++
            }
        }
        added
    }

    fun saveConnection(connection: DeviceAiConnection) {
        connection.validate()
        update { state ->
            val idx = state.connections.indexOfFirst { it.id == connection.id }
            if (idx >= 0) {
                val previous = state.connections[idx]
                if (previous.destination != connection.destination) {
                    runCatching { provider.setCredential(null, previous) }
                }
                state.connections[idx] = connection
            } else {
                state.connections.add(connection)
            }
        }
    }

    fun setCredential(secret: String?, connectionId: String) {
        val connection = read { state -> state.connections.firstOrNull { it.id == connectionId } }
            ?: throw ReaderServiceException.Unavailable()
        provider.setCredential(secret, connection)
    }

    fun hasCredential(connectionId: String): Boolean {
        val connection = read { state -> state.connections.firstOrNull { it.id == connectionId } }
            ?: throw ReaderServiceException.Unavailable()
        return provider.hasCredential(connection)
    }

    fun deleteConnection(id: String) = update { state ->
        val conn = state.connections.firstOrNull { it.id == id } ?: return@update
        runCatching { provider.setCredential(null, conn) }
        state.connections.removeAll { it.id == id }
        state.models.removeAll { it.connectionId == id }
    }

    suspend fun discoverModels(connectionId: String): List<String> {
        val connection = read { state -> state.connections.firstOrNull { it.id == connectionId } }
            ?: throw ReaderServiceException.Unavailable()
        val discovered = provider.discover(connection)
        val stillExists = read { state -> state.connections.any { it.destination == connection.destination } }
        if (!stillExists) throw ReaderServiceException.Unavailable()
        return discovered
    }

    suspend fun testModel(modelId: String) {
        val (model, connection) = read { state ->
            val m = state.models.firstOrNull { it.id == modelId } ?: return@read null
            val c = state.connections.firstOrNull { it.id == m.connectionId } ?: return@read null
            m to c
        } ?: throw ReaderServiceException.Unavailable()
        provider.chat(listOf(ReaderAiMessage(role = ReaderAiMessage.Role.USER, content = "Reply with OK.")), model.upstreamId, connection)
    }

    fun saveModel(model: DeviceAiModel) {
        if (model.name.trim().isEmpty() ||
            model.upstreamId.trim().isEmpty() ||
            model.upstreamId.length > ReaderAiConstants.MAX_MODEL_ID_CHARS
        ) {
            throw ReaderServiceException.InvalidInput()
        }
        update { state ->
            if (state.connections.none { it.id == model.connectionId }) {
                throw ReaderServiceException.Unavailable()
            }
            state.models.removeAll { it.id == model.id }
            state.models.add(model)
        }
    }

    fun deleteModel(id: String) = update { state ->
        state.models.removeAll { it.id == id }
    }

    fun saveCommand(command: ReaderAiCommand) {
        if (command.name.trim().isEmpty() ||
            command.prompt.trim().isEmpty() ||
            command.name.length > ReaderAiConstants.MAX_COMMAND_NAME_CHARS ||
            command.prompt.length > ReaderAiConstants.MAX_COMMAND_PROMPT_CHARS
        ) {
            throw ReaderServiceException.InvalidInput()
        }
        update { state ->
            ensureCommandsSeeded(state)
            val idx = state.commands.indexOfFirst { it.id == command.id }
            if (idx >= 0) state.commands[idx] = command else state.commands.add(command)
        }
    }

    fun deleteCommand(id: String) = update { state ->
        ensureCommandsSeeded(state)
        state.commands.removeAll { it.id == id }
    }

    suspend fun syncPersonalConnections(
        configuration: InstanceAiConfiguration,
        account: ServerAccount,
        server: BookDockServer,
    ) {
        val scope = ReaderAiConstants.accountScope(account)
        val personal = configuration.connections.filter { it.mine }
        val personalIds = personal.map { it.id }.toSet()
        for (connection in personal) {
            val dialect = ReaderAiConstants.deviceDialectForProvider(connection.provider) ?: continue
            val endpoint = ReaderAiConstants.deviceEndpointForProvider(connection.provider, connection.baseUrl) ?: continue
            try {
                val credential = server.aiDeviceCredential(connection.id)
                if (server.account != account) return
                val existing = read { state ->
                    state.connections.firstOrNull { it.remoteId == connection.id && it.accountScope == scope }
                }
                val synced = if (existing != null) {
                    existing.copy(name = connection.name, dialect = dialect, endpoint = endpoint)
                } else {
                    DeviceAiConnection(
                        name = connection.name,
                        dialect = dialect,
                        endpoint = endpoint,
                        remoteId = connection.id,
                        accountScope = scope,
                    )
                }
                saveConnection(synced)
                runCatching { setCredential(credential.apiKey, synced.id) }
                val remoteModels = configuration.models.filter { it.connectionId == connection.id && !it.isEmbedding }
                val remoteByUpstream = remoteModels.associateBy { it.upstreamModelId }
                val localModels = read { state -> state.models.filter { it.connectionId == synced.id } }
                for (localModel in localModels) {
                    val remote = remoteByUpstream[localModel.upstreamId]
                    if (remote == null) {
                        deleteModel(localModel.id)
                    } else {
                        saveModel(
                            localModel.copy(
                                name = remote.name,
                                remoteEnabled = remote.enabled,
                            ),
                        )
                    }
                }
                val localUpstreams = localModels.map { it.upstreamId }.toSet()
                for (remote in remoteModels) {
                    if (remote.upstreamModelId !in localUpstreams) {
                        saveModel(
                            DeviceAiModel(
                                connectionId = synced.id,
                                name = remote.name,
                                upstreamId = remote.upstreamModelId,
                                enabled = true,
                                remoteEnabled = remote.enabled,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
        }
        val staleIds = read { state ->
            state.connections.filter { it.accountScope == scope && it.remoteId !in personalIds }.map { it.id }
        }
        staleIds.forEach(::deleteConnection)
    }

    fun clearPersonalConnections(account: ServerAccount) {
        val scope = ReaderAiConstants.accountScope(account)
        val ids = read { state -> state.connections.filter { it.accountScope == scope }.map { it.id } }
        ids.forEach(::deleteConnection)
    }

    fun deviceOptions(account: ServerAccount?): List<ReaderAiOption> {
        val scope = account?.let(ReaderAiConstants::accountScope)
        return read { state ->
            state.models.mapNotNull { model ->
                if (!model.enabled || model.remoteEnabled == false) return@mapNotNull null
                val conn = state.connections.firstOrNull { it.id == model.connectionId } ?: return@mapNotNull null
                if (conn.accountScope != null && conn.accountScope != scope) return@mapNotNull null
                val hasKey = if (conn.dialect == DeviceAiConnection.Dialect.OLLAMA) {
                    true
                } else {
                    runCatching { provider.hasCredential(conn) }.getOrDefault(false)
                }
                if (!hasKey) return@mapNotNull null
                ReaderAiOption(
                    destination = ReaderAiDestination.Device(
                        connectionId = conn.id,
                        destinationId = conn.destination,
                        modelId = model.id,
                        upstreamId = model.upstreamId,
                    ),
                    name = model.name,
                    connectionName = conn.name,
                )
            }
        }
    }

    fun instanceOptions(status: InstanceAIStatus, account: ServerAccount): List<ReaderAiOption> =
        status.models.mapNotNull { model ->
            if (!model.enabled || model.isEmbedding) return@mapNotNull null
            val destination = model.destinationId?.takeIf { it.length == 64 } ?: return@mapNotNull null
            ReaderAiOption(
                destination = ReaderAiDestination.Instance(account, model.id, destination),
                name = model.name,
                connectionName = model.connectionName,
            )
        }

    fun preferredSource(): ReaderAiDestination.Source? = runCatching { read { it.preferredSource } }.getOrNull()

    fun defaultOption(
        isDeviceBook: Boolean,
        device: List<ReaderAiOption>,
        instance: List<ReaderAiOption>,
        lastInstanceModelId: String?,
    ): ReaderAiOption? {
        val state = runCatching { read { it } }.getOrNull()
        val deviceDefault = device.firstOrNull {
            val d = it.destination
            d is ReaderAiDestination.Device && d.modelId == state?.preferredDeviceModel
        } ?: device.firstOrNull()
        val instanceDefault = instance.firstOrNull {
            val d = it.destination
            d is ReaderAiDestination.Instance && d.modelId == lastInstanceModelId
        } ?: instance.firstOrNull()
        if (isDeviceBook) return deviceDefault ?: instanceDefault
        return when (state?.preferredSource) {
            ReaderAiDestination.Source.DEVICE -> deviceDefault ?: instanceDefault
            ReaderAiDestination.Source.INSTANCE, null -> instanceDefault ?: deviceDefault
        }
    }

    // MARK: - Panel memory & 4h active thread resume window

    private fun scopePrefix(account: ServerAccount?): String =
        account?.let { "${it.instanceUrl}|${it.userId}" } ?: "device"

    fun lastActiveConversationId(positionKey: String, account: ServerAccount?, nowMs: Long = System.currentTimeMillis()): String? {
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val prefix = scopePrefix(account)
        val id = kvStore.getString("reader.ai.lastThread.$prefix.$aiKey")?.takeIf { it.isNotEmpty() } ?: return null
        val updatedAt = kvStore.getLong("reader.ai.lastThreadUpdatedAt.$prefix.$aiKey")
        if (updatedAt != null && nowMs - updatedAt > ReaderAiConstants.SESSION_RESUME_WINDOW_MS) {
            return null
        }
        return id
    }

    fun setLastActiveConversationId(id: String?, positionKey: String, account: ServerAccount?, nowMs: Long = System.currentTimeMillis()) {
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val prefix = scopePrefix(account)
        if (!id.isNullOrEmpty()) {
            kvStore.putString("reader.ai.lastThread.$prefix.$aiKey", id)
            kvStore.putLong("reader.ai.lastThreadUpdatedAt.$prefix.$aiKey", nowMs)
        } else {
            kvStore.putString("reader.ai.lastThread.$prefix.$aiKey", null)
            kvStore.putLong("reader.ai.lastThreadUpdatedAt.$prefix.$aiKey", null)
        }
    }

    fun panelMemory(positionKey: String, account: ServerAccount?): ReaderAiPanelMemory {
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val raw = kvStore.getString("reader.ai.panelMemory.${scopePrefix(account)}.$aiKey") ?: return ReaderAiPanelMemory()
        return runCatching { ReaderAiPanelMemory.fromJson(JSONObject(raw)) }.getOrDefault(ReaderAiPanelMemory())
    }

    fun savePanelMemory(memory: ReaderAiPanelMemory, positionKey: String, account: ServerAccount?) {
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val key = "reader.ai.panelMemory.${scopePrefix(account)}.$aiKey"
        kvStore.putString(key, if (memory.isEmpty) null else memory.toJson().toString())
    }

    fun panelSettings(account: ServerAccount?): ReaderAiPanelSettings {
        val raw = kvStore.getString("reader.ai.panelSettings.${scopePrefix(account)}") ?: return ReaderAiPanelSettings()
        return runCatching { ReaderAiPanelSettings.fromJson(JSONObject(raw)) }.getOrDefault(ReaderAiPanelSettings())
    }

    fun savePanelSettings(settings: ReaderAiPanelSettings, account: ServerAccount?) {
        kvStore.putString("reader.ai.panelSettings.${scopePrefix(account)}", settings.toJson().toString())
    }

    // MARK: - Conversations

    fun conversations(positionKey: String, account: ServerAccount?): List<ReaderAiConversation> {
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val scope = account?.let(ReaderAiConstants::accountScope)
        return read { state ->
            state.conversations.asReversed().filter { conv ->
                if (conv.scopeKey != aiKey) return@filter false
                if (conv.ownerScope != null && conv.ownerScope != "device" && conv.ownerScope != scope) return@filter false
                when (val dest = conv.destination) {
                    is ReaderAiDestination.Instance -> dest.account == account
                    is ReaderAiDestination.Device -> {
                        val connection = state.connections.firstOrNull { it.id == dest.connectionId }
                            ?: return@filter (conv.ownerScope != null)
                        connection.accountScope == null || connection.accountScope == scope
                    }
                }
            }
        }
    }

    fun ensureConversation(conversation: ReaderAiConversation, option: ReaderAiOption): ReaderAiConversation = update { state ->
        if (option.destination != conversation.destination) throw ReaderServiceException.Unavailable()
        val idx = state.conversations.indexOfFirst {
            it.id == conversation.id || (conversation.serverThreadId != null && it.serverThreadId == conversation.serverThreadId)
        }
        if (idx >= 0) {
            val existing = state.conversations[idx]
            val updated = existing.copy(
                destination = option.destination,
                modelName = option.name,
                serverThreadId = conversation.serverThreadId ?: existing.serverThreadId,
                serverBacked = conversation.serverBacked,
            )
            state.conversations[idx] = updated
            updated
        } else {
            val tracked = conversation.copy(
                destination = option.destination,
                modelName = option.name,
                messages = if (conversation.serverBacked) emptyList() else conversation.messages,
                pending = null,
                acknowledgement = null,
            )
            state.conversations.add(tracked)
            tracked
        }
    }

    fun createConversation(
        positionKey: String,
        option: ReaderAiOption,
        explicitlySelected: Boolean,
    ): ReaderAiConversation = update { state ->
        val conv = ReaderAiConversation(
            id = UUID.randomUUID().toString(),
            scopeKey = ReaderAiConstants.readerAiKey(positionKey),
            destination = option.destination,
            modelName = option.name,
        )
        state.conversations.add(conv)
        if (explicitlySelected) {
            state.preferredSource = option.destination.source
            val dest = option.destination
            if (dest is ReaderAiDestination.Device) {
                state.preferredDeviceModel = dest.modelId
            }
        }
        conv
    }

    fun switchModel(conversation: ReaderAiConversation, option: ReaderAiOption): ReaderAiConversation {
        val sourceChanged = conversation.destination.source != option.destination.source
        if (conversation.serverBacked && conversation.messages.isEmpty()) throw ReaderServiceException.Busy()
        return update { state ->
            val idx = state.conversations.indexOfFirst { it.id == conversation.id || it.serverThreadId == conversation.id }
            val local = state.conversations.getOrNull(idx)
            if (local?.pending != null || conversation.pending != null) throw ReaderServiceException.Busy()
            val switched = conversation.copy(
                destination = option.destination,
                modelName = option.name,
                serverThreadId = if (sourceChanged) null else conversation.serverThreadId,
                serverBacked = !sourceChanged && conversation.serverBacked,
            )
            if (sourceChanged || !conversation.serverBacked) {
                val tracked = switched.copy(ownerScope = local?.ownerScope ?: conversation.ownerScope)
                if (idx >= 0) state.conversations[idx] = tracked else state.conversations.add(tracked)
            } else if (local != null) {
                state.conversations[idx] = local.copy(destination = option.destination, modelName = option.name)
            }
            switched
        }
    }

    fun deleteConversation(id: String) {
        if (active.contains(id)) throw ReaderServiceException.Busy()
        update { state ->
            val target = state.conversations.firstOrNull { it.id == id }
            if (target?.pending?.jobId != null) throw ReaderServiceException.Busy()
            state.conversations.removeAll { it.id == id }
        }
    }

    fun renameLocalConversation(conversationId: String, title: String) {
        changeConversation(conversationId) { it.copy(title = title) }
    }

    fun updateLocalConversationSettings(conversationId: String, settings: InstanceAiConversationSettings) {
        changeConversation(conversationId) { it.copy(settings = settings) }
    }

    fun selectLocalRevision(conversationId: String, revisionId: String): ReaderAiConversation =
        changeConversation(conversationId) { conv ->
            val target = conv.messages.firstOrNull { it.id == revisionId && it.role == ReaderAiMessage.Role.ASSISTANT }
                ?: throw ReaderServiceException.Unavailable()
            val groupId = target.revisionGroupId ?: throw ReaderServiceException.Unavailable()
            val next = conv.messages.map { msg ->
                if (msg.role == ReaderAiMessage.Role.ASSISTANT && msg.revisionGroupId == groupId) {
                    msg.copy(selected = msg.id == revisionId)
                } else msg
            }
            conv.copy(messages = next)
        }

    // MARK: - Server thread helpers

    fun cachedServerThreads(positionKey: String, serverBookId: String, server: BookDockServer, options: List<ReaderAiOption>): List<ReaderAiConversation>? {
        val account = server.account ?: return null
        val threads = server.cachedAiThreads(serverBookId) ?: return null
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        return threads.map { thread ->
            val modelName = options.firstOrNull {
                val d = it.destination
                d is ReaderAiDestination.Instance && d.account == account && d.modelId == thread.settings.modelId
            }?.name
            ReaderAiConversation.fromServerThread(thread, aiKey, account, modelName)
        }
    }

    fun cachedServerThread(threadId: String, positionKey: String, server: BookDockServer, options: List<ReaderAiOption>): ReaderAiConversation? {
        val account = server.account ?: return null
        val detail = server.cachedAiThreadDetail(threadId) ?: return null
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val modelName = options.firstOrNull {
            val d = it.destination
            d is ReaderAiDestination.Instance && d.account == account && d.modelId == detail.settings.modelId
        }?.name
        return ReaderAiConversation.fromServerThreadDetail(detail, aiKey, account, modelName)
    }

    suspend fun serverThreads(positionKey: String, serverBookId: String, server: BookDockServer, options: List<ReaderAiOption>, force: Boolean = false): List<ReaderAiConversation> {
        val account = server.account ?: return emptyList()
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val threads = server.fetchAiThreads(serverBookId, force = force)
        return threads.map { thread ->
            val modelName = options.firstOrNull {
                val d = it.destination
                d is ReaderAiDestination.Instance && d.account == account && d.modelId == thread.settings.modelId
            }?.name
            ReaderAiConversation.fromServerThread(thread, aiKey, account, modelName)
        }
    }

    suspend fun restoreServerThread(threadId: String, positionKey: String, server: BookDockServer, options: List<ReaderAiOption>, force: Boolean = false): ReaderAiConversation {
        val account = server.account ?: throw ReaderServiceException.Unavailable()
        val aiKey = ReaderAiConstants.readerAiKey(positionKey)
        val detail = server.fetchAiThreadDetail(threadId, force = force)
        val modelName = options.firstOrNull {
            val d = it.destination
            d is ReaderAiDestination.Instance && d.account == account && d.modelId == detail.settings.modelId
        }?.name
        return ReaderAiConversation.fromServerThreadDetail(detail, aiKey, account, modelName)
    }

    // MARK: - Send, regenerate, edit, resume, cancel

    suspend fun send(
        conversationId: String,
        positionKey: String,
        isDeviceBook: Boolean,
        serverBookId: String?,
        revisionId: String,
        server: BookDockServer?,
        prompt: String,
        attachment: ReaderAiContext? = null,
        command: ReaderAiCommandChoice? = null,
        readingScope: String = "to_here",
        enabledTools: List<String> = ReaderAiConstants.serverToolNames,
        assistantModeId: String? = null,
        assistantModePrompt: String? = null,
        onUpdate: (InstanceAiJob) -> Unit = {},
    ): ReaderAiConversation {
        if (!active.add(conversationId)) throw ReaderServiceException.Busy()
        try {
            val conv = requireConversation(conversationId, positionKey, server)
            if (conv.pending != null) throw ReaderServiceException.Busy()
            val ctx = attachment ?: ReaderAiContext.build()
            var text = prompt.trim()
            var instancePromptId: String? = null
            if (command != null) {
                val definition: ReaderAiCommand? = when (command) {
                    is ReaderAiCommandChoice.Device ->
                        effectiveDeviceCommands().firstOrNull { it.id == command.id && it.enabled }
                    is ReaderAiCommandChoice.Instance -> {
                        if (server == null || server.account != command.account) throw ReaderServiceException.Unavailable()
                        val status = server.fetchReaderAiStatus()
                        if (server.account != command.account) throw ReaderServiceException.Unavailable()
                        if (conv.destination.source == ReaderAiDestination.Source.INSTANCE) {
                            instancePromptId = command.id
                        }
                        status.prompts.firstOrNull { it.id == command.id && it.enabled }
                    }
                }
                if (definition == null) throw ReaderServiceException.Unavailable()
                text = definition.prompt
            }
            if (text.isEmpty() || text.length > ReaderAiConstants.MAX_PROMPT_CHARS) {
                throw ReaderServiceException.InvalidInput()
            }
            currentCoroutineContext().ensureActive()
            val pending = ReaderAiPending(
                id = UUID.randomUUID().toString(),
                message = ReaderAiMessage(role = ReaderAiMessage.Role.USER, content = text, context = ctx),
                instancePromptId = instancePromptId,
                readingScope = readingScope,
                enabledTools = enabledTools,
                assistantModeId = assistantModeId,
                assistantModePrompt = assistantModePrompt,
            )
            val staged = changeConversation(conversationId) { it.copy(pending = pending) }
            return perform(staged, positionKey, isDeviceBook, serverBookId, revisionId, server, onUpdate)
        } finally {
            active.remove(conversationId)
        }
    }

    suspend fun regenerateServer(
        conversation: ReaderAiConversation,
        positionKey: String,
        serverBookId: String,
        server: BookDockServer,
        onUpdate: (InstanceAiJob) -> Unit = {},
    ): ReaderAiConversation {
        val threadId = conversation.serverThreadId ?: throw ReaderServiceException.Unavailable()
        val dest = conversation.destination as? ReaderAiDestination.Instance ?: throw ReaderServiceException.Unavailable()
        val account = dest.account
        if (server.account != account) throw ReaderServiceException.Unavailable()
        val lastUser = conversation.messages.lastOrNull { it.role == ReaderAiMessage.Role.USER }
            ?: throw ReaderServiceException.Unavailable()
        val recipe = lastUser.retry ?: throw ReaderServiceException.Unavailable()
        if (!active.add(conversation.id)) throw ReaderServiceException.Busy()
        try {
            val pending = ReaderAiPending(
                id = UUID.randomUUID().toString(),
                message = ReaderAiMessage(role = ReaderAiMessage.Role.USER, content = lastUser.content, context = recipe.context),
                readingScope = recipe.readingScope,
                enabledTools = recipe.enabledTools,
                assistantModeId = recipe.assistantModeId,
                assistantModePrompt = recipe.assistantModePrompt,
                regenerate = true,
            )
            var job = server.createAiJob(conversation, pending, serverBookId, account)
            while (true) {
                if (server.account != account || job.clientRequestId != pending.id) throw ReaderServiceException.InvalidResponse()
                onUpdate(job)
                if (job.state != InstanceAiJob.State.RUNNING) break
                delay(700L)
                job = server.fetchAiJob(job.id)
            }
            runCatching { server.acknowledgeAiJob(job.id) }
            if (job.state != InstanceAiJob.State.COMPLETED) {
                if (job.errorCode != null || job.errorMessage != null) {
                    throw ReaderServiceException.Instance(job.errorCode.orEmpty(), job.errorMessage.orEmpty())
                }
                throw CancellationException("AI job stopped")
            }
            val detail = server.fetchAiThreadDetail(threadId, force = true)
            return ReaderAiConversation.fromServerThreadDetail(
                detail,
                ReaderAiConstants.readerAiKey(positionKey),
                account,
                conversation.modelName,
            )
        } finally {
            active.remove(conversation.id)
        }
    }

    suspend fun regenerateLocal(
        conversation: ReaderAiConversation,
        positionKey: String,
        isDeviceBook: Boolean,
        revisionId: String,
        server: BookDockServer?,
        assistantModeId: String? = null,
        assistantModePrompt: String? = null,
        onUpdate: (InstanceAiJob) -> Unit = {},
    ): ReaderAiConversation {
        if (conversation.destination.source != ReaderAiDestination.Source.DEVICE && !isDeviceBook) {
            throw ReaderServiceException.Unavailable()
        }
        val lastUser = conversation.messages.lastOrNull { it.role == ReaderAiMessage.Role.USER }
            ?: throw ReaderServiceException.Unavailable()
        val recipe = lastUser.retry ?: throw ReaderServiceException.Unavailable()
        if (!active.add(conversation.id)) throw ReaderServiceException.Busy()
        try {
            val pending = ReaderAiPending(
                id = UUID.randomUUID().toString(),
                message = ReaderAiMessage(role = ReaderAiMessage.Role.USER, content = lastUser.content, context = recipe.context),
                readingScope = recipe.readingScope,
                enabledTools = recipe.enabledTools,
                assistantModeId = assistantModeId ?: recipe.assistantModeId,
                assistantModePrompt = assistantModePrompt ?: recipe.assistantModePrompt,
                regenerate = true,
            )
            val staged = changeConversation(conversation.id) { it.copy(pending = pending) }
            return perform(staged, positionKey, isDeviceBook, null, revisionId, server, onUpdate)
        } finally {
            active.remove(conversation.id)
        }
    }

    suspend fun editAndRegenerateServer(
        conversation: ReaderAiConversation,
        messageId: String,
        newPrompt: String,
        positionKey: String,
        serverBookId: String,
        server: BookDockServer,
        onUpdate: (InstanceAiJob) -> Unit = {},
    ): ReaderAiConversation {
        val trimmed = newPrompt.trim()
        if (trimmed.isEmpty() || trimmed.length > ReaderAiConstants.MAX_PROMPT_CHARS) {
            throw ReaderServiceException.InvalidInput()
        }
        val threadId = conversation.serverThreadId ?: throw ReaderServiceException.Unavailable()
        val dest = conversation.destination as? ReaderAiDestination.Instance ?: throw ReaderServiceException.Unavailable()
        val account = dest.account
        if (server.account != account) throw ReaderServiceException.Unavailable()
        val target = conversation.messages.firstOrNull { it.id == messageId && it.role == ReaderAiMessage.Role.USER }
            ?: throw ReaderServiceException.Unavailable()
        val recipe = target.retry ?: throw ReaderServiceException.Unavailable()
        if (!active.add(conversation.id)) throw ReaderServiceException.Busy()
        try {
            val pending = ReaderAiPending(
                id = UUID.randomUUID().toString(),
                message = ReaderAiMessage(role = ReaderAiMessage.Role.USER, content = trimmed, context = recipe.context),
                readingScope = recipe.readingScope,
                enabledTools = recipe.enabledTools,
                assistantModeId = recipe.assistantModeId,
                assistantModePrompt = recipe.assistantModePrompt,
                editMessageId = messageId,
            )
            var job = server.createAiJob(conversation, pending, serverBookId, account)
            while (true) {
                if (server.account != account || job.clientRequestId != pending.id) throw ReaderServiceException.InvalidResponse()
                onUpdate(job)
                if (job.state != InstanceAiJob.State.RUNNING) break
                delay(700L)
                job = server.fetchAiJob(job.id)
            }
            runCatching { server.acknowledgeAiJob(job.id) }
            if (job.state != InstanceAiJob.State.COMPLETED) {
                if (job.errorCode != null || job.errorMessage != null) {
                    throw ReaderServiceException.Instance(job.errorCode.orEmpty(), job.errorMessage.orEmpty())
                }
                throw CancellationException("AI job stopped")
            }
            val detail = server.fetchAiThreadDetail(threadId, force = true)
            return ReaderAiConversation.fromServerThreadDetail(
                detail,
                ReaderAiConstants.readerAiKey(positionKey),
                account,
                conversation.modelName,
            )
        } finally {
            active.remove(conversation.id)
        }
    }

    suspend fun editAndRegenerateLocal(
        conversation: ReaderAiConversation,
        messageId: String,
        newPrompt: String,
        positionKey: String,
        isDeviceBook: Boolean,
        revisionId: String,
        server: BookDockServer?,
        assistantModeId: String? = null,
        assistantModePrompt: String? = null,
        onUpdate: (InstanceAiJob) -> Unit = {},
    ): ReaderAiConversation {
        val trimmed = newPrompt.trim()
        if (trimmed.isEmpty()) throw ReaderServiceException.InvalidInput()
        val target = conversation.messages.firstOrNull { it.id == messageId && it.role == ReaderAiMessage.Role.USER }
            ?: throw ReaderServiceException.Unavailable()
        val recipe = target.retry ?: throw ReaderServiceException.Unavailable()
        if (!active.add(conversation.id)) throw ReaderServiceException.Busy()
        try {
            val pending = ReaderAiPending(
                id = UUID.randomUUID().toString(),
                message = ReaderAiMessage(id = messageId, role = ReaderAiMessage.Role.USER, content = trimmed, context = target.context),
                readingScope = recipe.readingScope,
                enabledTools = recipe.enabledTools,
                assistantModeId = assistantModeId ?: recipe.assistantModeId,
                assistantModePrompt = assistantModePrompt ?: recipe.assistantModePrompt,
                editMessageId = messageId,
            )
            val staged = changeConversation(conversation.id) { it.copy(pending = pending) }
            return perform(staged, positionKey, isDeviceBook, null, revisionId, server, onUpdate)
        } finally {
            active.remove(conversation.id)
        }
    }

    suspend fun resume(
        conversationId: String,
        positionKey: String,
        isDeviceBook: Boolean,
        serverBookId: String?,
        revisionId: String,
        server: BookDockServer?,
        onUpdate: (InstanceAiJob) -> Unit = {},
    ): ReaderAiConversation {
        if (!active.add(conversationId)) throw ReaderServiceException.Busy()
        try {
            val conv = requireConversation(conversationId, positionKey, server)
            return perform(conv, positionKey, isDeviceBook, serverBookId, revisionId, server, onUpdate)
        } finally {
            active.remove(conversationId)
        }
    }

    suspend fun cancel(
        conversationId: String,
        positionKey: String,
        isDeviceBook: Boolean,
        serverBookId: String?,
        server: BookDockServer?,
    ) {
        val conv = requireConversation(conversationId, positionKey, server)
        val pending = conv.pending ?: return
        var jobId = pending.jobId
        if (conv.destination.source == ReaderAiDestination.Source.DEVICE || (isDeviceBook && jobId == null)) {
            localJobs[conv.id]?.cancel()
        } else if (server != null) {
            if (jobId == null) {
                if (active.contains(conversationId)) throw ReaderServiceException.Busy()
                val kind = if (!serverBookId.isNullOrBlank()) "book" else "local"
                val scope = serverBookId ?: conv.scopeKey
                jobId = server.fetchAiJobs(kind, scope).firstOrNull { it.clientRequestId == pending.id }?.id
            }
            if (jobId != null) {
                try {
                    val job = server.cancelAiJob(jobId)
                    if (job.state == InstanceAiJob.State.COMPLETED) {
                        complete(conversationId, pending, job.content, jobId, job.citations, job.receipt)
                        acknowledge(jobId, conv, server)
                        return
                    }
                } catch (e: ServerException.Api) {
                    if (e.httpStatus != 404) throw e
                }
            }
        } else if (active.contains(conversationId)) {
            throw ReaderServiceException.Busy()
        }
        changeConversation(conversationId) {
            if (it.pending?.id == pending.id) {
                it.copy(pending = null, acknowledgement = jobId)
            } else it
        }
        if (jobId != null && server != null) acknowledge(jobId, conv, server)
    }

    private suspend fun perform(
        conversation: ReaderAiConversation,
        positionKey: String,
        isDeviceBook: Boolean,
        serverBookId: String?,
        revisionId: String,
        server: BookDockServer?,
        onUpdate: (InstanceAiJob) -> Unit,
    ): ReaderAiConversation {
        if (conversation.acknowledgement != null && server != null) {
            acknowledge(conversation.acknowledgement, conversation, server)
        }
        val pending = conversation.pending ?: return requireConversation(conversation.id, positionKey, server)
        if (conversation.destination.source == ReaderAiDestination.Source.DEVICE || (isDeviceBook && pending.jobId == null)) {
            return performLocal(conversation, pending, positionKey, revisionId, server, onUpdate)
        }
        val dest = conversation.destination as? ReaderAiDestination.Instance ?: throw ReaderServiceException.Unavailable()
        val account = dest.account
        if (server == null || server.account != account) throw ReaderServiceException.Unavailable()
        var job: InstanceAiJob = try {
            if (pending.jobId != null) {
                server.fetchAiJob(pending.jobId)
            } else {
                val created = server.createAiJob(conversation, pending, serverBookId, account)
                changeConversation(conversation.id) {
                    it.copy(
                        pending = it.pending?.copy(jobId = created.id, runId = created.runId),
                        serverThreadId = if (created.kind == "book") created.threadId else it.serverThreadId,
                    )
                }
                created
            }
        } catch (e: ServerException.Api) {
            // Clear pending when the server definitively rejected creation or a polled job vanished.
            val rejectedBeforeStart = pending.jobId == null && e.httpStatus in setOf(400, 403, 404, 413, 422)
            if (rejectedBeforeStart || (e.httpStatus == 404 && pending.jobId != null)) {
                changeConversation(conversation.id) { if (it.pending?.id == pending.id) it.copy(pending = null) else it }
            }
            throw e
        }
        while (true) {
            if (server.account != account || job.clientRequestId != pending.id) {
                throw ReaderServiceException.InvalidResponse()
            }
            val latest = requireConversation(conversation.id, positionKey, server)
            if (latest.pending?.id != pending.id) throw CancellationException("Superseded")
            onUpdate(job)
            if (job.state != InstanceAiJob.State.RUNNING) break
            delay(700L)
            job = server.fetchAiJob(job.id)
        }
        if (job.state == InstanceAiJob.State.COMPLETED) {
            if (!serverBookId.isNullOrBlank() && !job.threadId.isNullOrBlank()) {
                val detail = runCatching { server.fetchAiThreadDetail(job.threadId, force = true) }.getOrNull()
                if (detail != null) {
                    val authoritative = ReaderAiConversation.fromServerThreadDetail(
                        detail,
                        ReaderAiConstants.readerAiKey(positionKey),
                        account,
                        conversation.modelName,
                    )
                    changeConversation(conversation.id) { local ->
                        if (local.pending?.id == pending.id) {
                            local.copy(
                                serverThreadId = job.threadId,
                                title = authoritative.title,
                                updatedAt = authoritative.updatedAt,
                                serverBacked = true,
                                messages = emptyList(),
                                pending = null,
                                acknowledgement = job.id,
                            )
                        } else local
                    }
                    acknowledge(job.id, conversation, server)
                    return authoritative
                }
            }
            complete(conversation.id, pending, job.content, job.id, job.citations, job.receipt)
        } else {
            changeConversation(conversation.id) { it.copy(pending = null, acknowledgement = job.id) }
        }
        acknowledge(job.id, conversation, server)
        if (job.state != InstanceAiJob.State.COMPLETED) {
            if (job.errorCode != null || job.errorMessage != null) {
                throw ReaderServiceException.Instance(job.errorCode.orEmpty(), job.errorMessage.orEmpty())
            }
            throw CancellationException("AI job stopped")
        }
        return requireConversation(conversation.id, positionKey, server)
    }

    private suspend fun performLocal(
        conversation: ReaderAiConversation,
        pending: ReaderAiPending,
        positionKey: String,
        revisionId: String,
        server: BookDockServer?,
        onUpdate: (InstanceAiJob) -> Unit,
    ): ReaderAiConversation {
        val currentJob = currentCoroutineContext()[Job]
        if (currentJob != null) localJobs[conversation.id] = currentJob
        try {
            val aiKey = ReaderAiConstants.readerAiKey(positionKey)
            if (conversation.scopeKey != aiKey) throw ReaderServiceException.Unavailable()
            val engine = jsEngine ?: throw ReaderServiceException.Unavailable()
            val executor = if (executorScope == aiKey) localBookToolExecutor else null
            if (executor == null && pending.enabledTools.any { it in ReaderAiConstants.localToolNames }) {
                throw ReaderServiceException.Unavailable()
            }
            val endIndex = when {
                pending.editMessageId != null ->
                    conversation.messages.indexOfFirst { it.id == pending.editMessageId }.takeIf { it >= 0 }
                        ?: conversation.messages.size
                pending.regenerate == true ->
                    conversation.messages.indexOfLast { it.role == ReaderAiMessage.Role.USER }.takeIf { it >= 0 }
                        ?: conversation.messages.size
                else -> conversation.messages.size
            }
            val historyArr = JSONArray()
            conversation.messages.take(endIndex).forEach { msg ->
                if (msg.selected != false && msg.role != ReaderAiMessage.Role.SYSTEM) {
                    historyArr.put(JSONObject().put("role", msg.role.rawValue).put("content", msg.content))
                }
            }
            val attachment = pending.message.context ?: ReaderAiContext.build()
            val input = JSONObject()
                .put("prompt", pending.message.content)
                .put("readingScope", pending.readingScope)
                .put("enabledTools", JSONArray(pending.enabledTools.filter { it in ReaderAiConstants.localToolNames }))
                .put("revisionId", revisionId)
                .put("history", historyArr)
                .put("context", attachment.toJson())
            pending.assistantModePrompt?.let { input.put("assistantModePrompt", it) }

            val deviceConnection: DeviceAiConnection?
            when (val dest = conversation.destination) {
                is ReaderAiDestination.Instance -> {
                    if (server?.account != dest.account) throw CancellationException("Account changed")
                    deviceConnection = null
                    input.put("modelId", dest.modelId)
                    input.put("destinationId", dest.destinationId)
                }
                is ReaderAiDestination.Device -> {
                    val found = read { state ->
                        val conn = state.connections.firstOrNull { it.id == dest.connectionId && it.destination == dest.destinationId }
                        val hasModel = state.models.any {
                            it.id == dest.modelId && it.enabled && it.upstreamId == dest.upstreamId && it.connectionId == dest.connectionId
                        }
                        if (conn != null && hasModel) conn else null
                    } ?: throw ReaderServiceException.Unavailable()
                    deviceConnection = found
                    input.put("modelId", dest.upstreamId)
                    input.put("protocol", found.dialect.protocolName)
                }
            }

            val session = engine.start(input.toString())
            try {
                var streamedText = ""
                fun emit(tool: InstanceAiToolEvent? = null) {
                    onUpdate(
                        InstanceAiJob(
                            id = pending.id,
                            kind = "local",
                            scopeKey = conversation.scopeKey,
                            clientRequestId = pending.id,
                            threadId = conversation.id,
                            runId = null,
                            state = InstanceAiJob.State.RUNNING,
                            content = streamedText,
                            citations = emptyList(),
                            receipt = null,
                            tool = tool,
                            errorCode = null,
                            errorMessage = null,
                        ),
                    )
                }

                var resultJson = ""
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (requireConversation(conversation.id, positionKey, server).pending?.id != pending.id) {
                        throw CancellationException("Superseded")
                    }
                    val action = session.next(resultJson)
                    val step = runCatching { JSONObject(action) }.getOrElse { throw ReaderServiceException.InvalidResponse() }
                    if (step.has("answer") && !step.isNull("answer")) {
                        val answerObj = step.optJSONObject("answer") ?: throw ReaderServiceException.InvalidResponse()
                        val content = answerObj.optString("content", "")
                        val citesArr = answerObj.optJSONArray("citations")
                        val citations = citesArr?.let { arr ->
                            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(InstanceAiCitation::fromJson) }
                        } ?: emptyList()
                        val receipt = InstanceAiReceipt.fromJson(answerObj.optJSONObject("receipt"))
                        currentCoroutineContext().ensureActive()
                        if (requireConversation(conversation.id, positionKey, server).pending?.id != pending.id) {
                            throw CancellationException("Superseded")
                        }
                        // Mark stream completed before persisting so the spinner stops immediately.
                        onUpdate(
                            InstanceAiJob(
                                id = pending.id,
                                kind = "local",
                                scopeKey = conversation.scopeKey,
                                clientRequestId = pending.id,
                                threadId = conversation.id,
                                runId = null,
                                state = InstanceAiJob.State.COMPLETED,
                                content = content,
                                citations = citations,
                                receipt = receipt,
                                tool = null,
                                errorCode = null,
                                errorMessage = null,
                            ),
                        )
                        return complete(conversation.id, pending, content, null, citations, receipt)
                    }
                    val toolObj = step.optJSONObject("tool")
                    if (toolObj != null) {
                        val name = toolObj.optString("name", "")
                        if (executor == null || executorScope != aiKey || name !in pending.enabledTools) {
                            throw ReaderServiceException.InvalidResponse()
                        }
                        val rawArgs = toolObj.optString("arguments", "{}").ifEmpty { "{}" }
                        val args = runCatching { JSONObject(rawArgs) }.getOrElse { throw ReaderServiceException.InvalidResponse() }
                        val chIndex = if (args.has("chapterIndex") && !args.isNull("chapterIndex")) args.optInt("chapterIndex") else null
                        emit(InstanceAiToolEvent(name = name, phase = "start", chapterIndex = chIndex))
                        resultJson = executor(name, args, pending.readingScope)
                        emit(InstanceAiToolEvent(name = name, phase = "result", chapterIndex = chIndex, resultChars = resultJson.length))
                        continue
                    }
                    val body = step.optJSONObject("body") ?: throw ReaderServiceException.InvalidResponse()
                    val dest = conversation.destination
                    if (deviceConnection != null && dest is ReaderAiDestination.Device) {
                        provider.stream(deviceConnection, dest.upstreamId, body) { raw ->
                            val chunk = session.event(raw)
                            if (chunk.isNotEmpty()) {
                                streamedText += chunk
                                emit()
                            }
                        }
                        resultJson = session.finish()
                    } else if (server != null && dest is ReaderAiDestination.Instance) {
                        resultJson = server.localAiTurn(body, dest.account) { chunk ->
                            streamedText += chunk
                            emit()
                        }
                    } else {
                        throw ReaderServiceException.Unavailable()
                    }
                }
            } finally {
                session.dispose()
            }
        } finally {
            localJobs.remove(conversation.id, currentJob)
        }
    }

    private fun complete(
        conversationId: String,
        pending: ReaderAiPending,
        output: String,
        jobId: String?,
        citations: List<InstanceAiCitation>,
        receipt: InstanceAiReceipt?,
    ): ReaderAiConversation = changeConversation(conversationId) { conv ->
        if (conv.pending?.id != pending.id) return@changeConversation conv
        val existingUser = conv.messages.lastOrNull { it.role == ReaderAiMessage.Role.USER }
        val groupId = (if (pending.regenerate == true) existingUser?.revisionGroupId else null)
            ?: UUID.randomUUID().toString()
        val messages = conv.messages.toMutableList()
        if (pending.regenerate == true) {
            for (i in messages.indices) {
                if (messages[i].role == ReaderAiMessage.Role.ASSISTANT && messages[i].revisionGroupId == groupId) {
                    messages[i] = messages[i].copy(selected = false)
                }
            }
        }
        val currentRevision = messages.filter { it.revisionGroupId == groupId }.mapNotNull { it.revision }.maxOrNull() ?: 0
        val context = pending.message.context ?: existingUser?.context ?: return@changeConversation conv
        val retry = InstanceAiRetryRecipe(
            context = context,
            readingScope = pending.readingScope,
            enabledTools = pending.enabledTools,
            assistantModeId = pending.assistantModeId,
            assistantModePrompt = pending.assistantModePrompt,
        )
        if (pending.editMessageId != null) {
            val idx = messages.indexOfFirst { it.id == pending.editMessageId }
            if (idx >= 0) {
                messages.subList(idx, messages.size).clear()
            }
        }
        if (pending.regenerate != true) {
            messages.add(
                ReaderAiMessage(
                    id = pending.message.id ?: UUID.randomUUID().toString(),
                    role = ReaderAiMessage.Role.USER,
                    revisionGroupId = groupId,
                    revision = 1,
                    content = pending.message.content,
                    context = pending.message.context,
                    retry = retry,
                ),
            )
        }
        messages.add(
            ReaderAiMessage(
                id = UUID.randomUUID().toString(),
                role = ReaderAiMessage.Role.ASSISTANT,
                revisionGroupId = groupId,
                revision = currentRevision + 1,
                content = output,
                citations = citations,
                receipt = receipt,
                selected = true,
            ),
        )
        conv.copy(messages = messages, pending = null, acknowledgement = jobId)
    }

    private suspend fun acknowledge(jobId: String, conversation: ReaderAiConversation, server: BookDockServer) {
        val dest = conversation.destination as? ReaderAiDestination.Instance ?: return
        if (server.account != dest.account) return
        try {
            server.acknowledgeAiJob(jobId)
        } catch (e: ServerException.Api) {
            if (e.httpStatus != 404) return
        } catch (_: Exception) {
            return
        }
        changeConversation(conversation.id) {
            if (it.acknowledgement == jobId) it.copy(acknowledgement = null) else it
        }
    }

    private fun requireConversation(id: String, positionKey: String, server: BookDockServer?): ReaderAiConversation =
        conversations(positionKey, server?.account).firstOrNull { it.id == id || it.serverThreadId == id }
            ?: throw ReaderServiceException.Unavailable()

    private fun changeConversation(id: String, edit: (ReaderAiConversation) -> ReaderAiConversation): ReaderAiConversation =
        update { state ->
            val idx = state.conversations.indexOfFirst { it.id == id || it.serverThreadId == id }
            if (idx < 0) throw ReaderServiceException.Unavailable()
            val updated = edit(state.conversations[idx])
            state.conversations[idx] = updated
            updated
        }

    suspend fun revisions(threadId: String, messageId: String, server: BookDockServer): List<InstanceAiMessageRevision> =
        server.fetchAiMessageRevisions(threadId, messageId)

    suspend fun selectRevision(threadId: String, messageId: String, server: BookDockServer): InstanceAiMessageRevision =
        server.selectAiMessageRevision(threadId, messageId)

    private fun <T> JSONArray?.mapObjects(mapper: (JSONObject) -> T?): MutableList<T> {
        if (this == null) return mutableListOf()
        val out = ArrayList<T>(length())
        for (i in 0 until length()) {
            out.add(requireNotNull(mapper(getJSONObject(i))) { "Invalid AI record" })
        }
        return out
    }
}
