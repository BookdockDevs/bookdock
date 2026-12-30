package app.bookdock.android.data.device

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ttsDeviceCredential
import app.bookdock.android.model.DeviceTtsService
import app.bookdock.android.model.InstanceSpeechAudio
import app.bookdock.android.model.InstanceSpeechService
import app.bookdock.android.model.InstanceSpeechVoice
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.TtsProviderPreset
import app.bookdock.android.model.sha256Hex
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent device-local TTS service store mirroring iOS `DeviceTTSStore`.
 * Holds standalone user-added services and account-scoped personal server services
 * synced via `/tts/services/:id/device-credential`.
 */
class DeviceTtsStore(
    directory: File,
    val provider: DeviceTtsProvider,
    private val isCurrentServer: (BookDockServer) -> Boolean = { true },
) {
    private val file = File(directory, "reader-tts.json")
    private val lock = Any()
    private var syncGeneration = 0L

    private fun accountScope(account: ServerAccount): String =
        sha256Hex("${account.instanceUrl}\n${account.userId}")

    private fun readServicesLocked(): MutableList<DeviceTtsService> {
        if (!file.exists()) return mutableListOf()
        val raw = file.readText(Charsets.UTF_8)
        if (raw.isBlank()) return mutableListOf()
        val root = JSONObject(raw)
        val array = root.optJSONArray("services") ?: return mutableListOf()
        val out = ArrayList<DeviceTtsService>(array.length())
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let(DeviceTtsService::fromJson)?.let(out::add)
        }
        return out
    }

    private fun writeServicesLocked(services: List<DeviceTtsService>) {
        val parent = file.parentFile ?: return
        if (!parent.exists()) parent.mkdirs()
        val array = JSONArray()
        services.forEach { array.put(it.toJson()) }
        val payload = JSONObject().put("services", array).toString()
        val temp = File(parent, "${file.name}.tmp")
        temp.writeText(payload, Charsets.UTF_8)
        runCatching {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun update(mutate: (MutableList<DeviceTtsService>) -> Unit) {
        synchronized(lock) {
            val services = readServicesLocked()
            mutate(services)
            writeServicesLocked(services)
        }
    }

    fun standaloneServices(): List<DeviceTtsService> = synchronized(lock) {
        runCatching { readServicesLocked() }.getOrDefault(mutableListOf()).filter { it.remoteId == null }
    }

    fun service(id: String): DeviceTtsService? = synchronized(lock) {
        runCatching { readServicesLocked() }.getOrDefault(mutableListOf()).firstOrNull { it.id == id }
    }

    fun syncedService(remoteId: String, account: ServerAccount): DeviceTtsService? {
        val scope = accountScope(account)
        return synchronized(lock) {
            runCatching { readServicesLocked() }.getOrDefault(mutableListOf())
                .firstOrNull { it.remoteId == remoteId && it.accountScope == scope }
        }
    }

    fun hasCredentials(service: DeviceTtsService): Boolean = provider.hasCredentials(service)

    fun loadSecrets(service: DeviceTtsService): Map<String, String> = provider.loadSecrets(service)

    fun saveStandaloneService(service: DeviceTtsService, secrets: Map<String, String>?) {
        val existingSecrets = service(service.id)?.let {
            runCatching { provider.loadSecrets(it) }.getOrDefault(emptyMap())
        }.orEmpty()
        val merged = LinkedHashMap(existingSecrets)
        secrets?.forEach { (key, value) ->
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) merged[key] = trimmed
        }
        service.validate(merged, requireSecrets = true)
        update { list ->
            val idx = list.indexOfFirst { it.id == service.id }
            if (idx >= 0) list[idx] = service else list.add(service)
        }
        provider.saveSecrets(merged, service)
    }

    fun setEnabled(id: String, enabled: Boolean) {
        update { list ->
            val idx = list.indexOfFirst { it.id == id }
            if (idx >= 0) list[idx] = list[idx].copy(enabled = enabled)
        }
    }

    fun reorderStandaloneServices(orderedIds: List<String>) {
        update { list ->
            val standalone = list.filter { it.remoteId == null }
            val synced = list.filter { it.remoteId != null }
            val byId = standalone.associateBy { it.id }
            val reordered = orderedIds.mapNotNull { byId[it] }.toMutableList()
            val seen = reordered.map { it.id }.toSet()
            reordered.addAll(standalone.filter { it.id !in seen })
            list.clear()
            list.addAll(reordered)
            list.addAll(synced)
        }
    }

    fun deleteService(id: String) {
        update { list -> list.removeAll { it.id == id } }
        provider.deleteSecrets(id)
    }

    suspend fun syncPersonalServices(
        services: List<InstanceSpeechService>,
        account: ServerAccount,
        server: BookDockServer,
    ) {
        val scope = accountScope(account)
        // An older request may finish after a refresh, logout or account switch.
        val generation = synchronized(lock) {
            if (server.account != account || !isCurrentServer(server)) return
            ++syncGeneration
        }
        fun isCurrent() = syncGeneration == generation && server.account == account && isCurrentServer(server)
        val personal = services.filter { it.mine }
        val personalIds = personal.map { it.id }.toSet()

        for (remote in personal) {
            try {
                if (!synchronized(lock) { isCurrent() }) return
                val credential = server.ttsDeviceCredential(remote.id)
                if (credential.serviceId != remote.id) continue
                val existing = syncedService(remote.id, account)
                val synced = (existing ?: DeviceTtsService(
                    name = remote.name,
                    provider = TtsProviderPreset.canonicalProvider(credential.provider),
                )).copy(
                    name = remote.name,
                    provider = TtsProviderPreset.canonicalProvider(credential.provider),
                    baseUrl = credential.baseUrl,
                    model = credential.model,
                    defaultVoice = credential.defaultVoice,
                    options = credential.options,
                    enabled = remote.enabled,
                    remoteId = remote.id,
                    accountScope = scope,
                )
                synchronized(lock) {
                    if (!isCurrent()) return
                    update { list ->
                        val idx = list.indexOfFirst { it.id == synced.id }
                        if (idx >= 0) list[idx] = synced else list.add(synced)
                    }
                    provider.saveSecrets(credential.secrets, synced)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep existing credentials on transient / 401 / 403 / 404 failures;
                // older servers without device-credential fall back to server synthesis.
                continue
            }
        }

        synchronized(lock) {
            if (!isCurrent()) return
            removePersonalServices(scope, personalIds)
        }
    }

    fun clearPersonalServices(account: ServerAccount) {
        synchronized(lock) {
            syncGeneration++
            removePersonalServices(accountScope(account), emptySet())
        }
    }

    private fun removePersonalServices(scope: String, keep: Set<String>) {
        val services = runCatching { readServicesLocked() }.getOrNull() ?: return
        val removed = services.filter { it.accountScope == scope && it.remoteId !in keep }
        if (removed.isEmpty()) return
        for (service in removed) {
            runCatching { provider.deleteSecrets(service.id) }
        }
        runCatching { writeServicesLocked(services - removed.toSet()) }
    }

    suspend fun synthesize(
        service: DeviceTtsService,
        text: String,
        voice: String?,
        rate: Double,
    ): InstanceSpeechAudio {
        val secrets = provider.loadSecrets(service)
        return provider.synthesize(service, secrets, text, voice, rate)
    }

    suspend fun testDraft(service: DeviceTtsService, secrets: Map<String, String>) {
        val resolved = LinkedHashMap(secrets)
        service(service.id)?.let { existing ->
            runCatching { provider.loadSecrets(existing) }.getOrNull()?.forEach { (key, value) ->
                if (resolved[key]?.trim().isNullOrEmpty()) resolved[key] = value
            }
        }
        service.validate(resolved, requireSecrets = true)
        provider.synthesize(
            service = service,
            secrets = resolved,
            text = "这是一段测试语音。",
            voice = service.defaultVoice,
            rate = 1.0,
        )
    }

    suspend fun listVoices(service: DeviceTtsService): List<InstanceSpeechVoice> {
        val secrets = runCatching { provider.loadSecrets(service) }.getOrDefault(emptyMap())
        return provider.listVoices(service, secrets)
    }

    suspend fun synthesizeEdge(text: String, voice: String?, rate: Double): InstanceSpeechAudio =
        provider.synthesizeEdge(text, voice, rate)
}
