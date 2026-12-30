package app.bookdock.android.data.device

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import app.bookdock.android.model.DeviceMetadataException
import app.bookdock.android.model.MetadataDeviceGrant
import app.bookdock.android.model.MetadataLookupConfiguration
import app.bookdock.android.model.MetadataLookupKeys
import app.bookdock.android.model.PersonalMetadataSource
import app.bookdock.android.model.ServerAccount
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/**
 * Low-level encrypted key-value storage abstraction so metadata secret logic,
 * grant caching, and ownership preferences can be unit-tested on the JVM.
 */
interface SecretBlobStore {
    fun read(scope: String, id: String): String?
    fun save(scope: String, id: String, value: String)
    fun clear(scope: String, id: String? = null)
}

/**
 * Android Keystore AES-256-GCM backed [SecretBlobStore] (mirrors iOS Keychain usage
 * in `MetadataSecrets` and `DeviceMetadataCredentials`).
 */
class KeystoreSecretBlobStore(context: Context) : SecretBlobStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    override fun read(scope: String, id: String): String? = synchronized(lock) {
        val encoded = prefs.getString(storageKey(scope, id), null) ?: return null
        return runCatching {
            val combined = Base64.getDecoder().decode(encoded)
            if (combined.size < 2) return@runCatching null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen == 0 || combined.size <= 1 + ivLen + GCM_TAG_BITS / 8) return@runCatching null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ct = combined.copyOfRange(1 + ivLen, combined.size)
            val key = readKey() ?: return@runCatching null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    override fun save(scope: String, id: String, value: String) = synchronized(lock) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, readKey() ?: generateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ct.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
        prefs.edit { putString(storageKey(scope, id), Base64.getEncoder().encodeToString(combined)) }
    }

    override fun clear(scope: String, id: String?) = synchronized(lock) {
        prefs.edit {
            if (id != null) {
                remove(storageKey(scope, id))
            } else {
                val prefix = scopePrefix(scope)
                prefs.all.keys.filter { it.startsWith(prefix) }.forEach(::remove)
            }
        }
    }

    private fun scopePrefix(scope: String): String = "$scope|"

    private fun storageKey(scope: String, id: String): String = "$scope|$id"

    private fun readKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun generateKey(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "bookdock_metadata_secrets"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "bookdock_metadata_secrets_aes_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}

/**
 * Mirrors iOS `DeviceMetadataCredentials`: stores device-local API keys for
 * `weread` and `googlebooks` in encrypted storage.
 */
class DeviceMetadataCredentials(
    private val store: SecretBlobStore,
) {
    fun key(provider: String): String? {
        if (provider != PROVIDER_WEREAD && provider != PROVIDER_GOOGLE_BOOKS) return null
        val raw = store.read(SCOPE_DEVICE_KEYS, provider) ?: return null
        return raw.trim().takeIf { it.isNotEmpty() }
    }

    fun hasKey(provider: String): Boolean = key(provider) != null

    fun setKey(rawKey: String?, provider: String) {
        if (provider != PROVIDER_WEREAD && provider != PROVIDER_GOOGLE_BOOKS) {
            throw DeviceMetadataException.InvalidInput()
        }
        val trimmed = rawKey?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            store.clear(SCOPE_DEVICE_KEYS, provider)
            return
        }
        if (!isValidKey(trimmed)) throw DeviceMetadataException.InvalidKey()
        store.save(SCOPE_DEVICE_KEYS, provider, trimmed)
    }

    fun maskedKey(provider: String): String? = key(provider)?.let(::maskKey)

    fun configuration(): MetadataLookupConfiguration {
        val gb = key(PROVIDER_GOOGLE_BOOKS)
        val wr = key(PROVIDER_WEREAD)
        return MetadataLookupConfiguration(
            googlebooks = gb != null,
            weread = wr != null,
            keys = MetadataLookupKeys(
                googlebooks = gb?.let(::maskKey),
                weread = wr?.let(::maskKey),
            ),
        )
    }

    companion object {
        const val PROVIDER_WEREAD = "weread"
        const val PROVIDER_GOOGLE_BOOKS = "googlebooks"
        private const val SCOPE_DEVICE_KEYS = "device-api-key"

        fun isValidKey(value: String): Boolean {
            if (value.isEmpty() || value.toByteArray(Charsets.UTF_8).size > 1024) return false
            return value.all { ch -> ch.code >= 0x20 && ch.code != 0x7f }
        }

        fun maskKey(key: String): String {
            if (key.length <= 10) return "•".repeat(maxOf(4, key.length))
            return "${key.take(4)}••••••••${key.takeLast(4)}"
        }
    }
}

/**
 * Mirrors iOS `MetadataSecrets`: caches account-scoped device grants (including
 * entry script files on disk) and clears them strictly on sign-out, account switch,
 * or revocation. Also stores device package variable overrides and transfer IDs.
 */
class MetadataSecrets(
    private val store: SecretBlobStore,
    private val grantsRootDir: File,
) {
    private val lock = Any()

    data class DeviceOverrides(val revision: String, val values: Map<String, String>)
    data class TransferRecord(val id: String, val generation: String, val revision: String?)

    fun accountScope(account: ServerAccount): String = "account|${account.instanceUrl}|${account.userId}"

    private fun grantFolder(scope: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(scope.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(grantsRootDir, digest)
    }

    fun cacheGrant(grant: MetadataDeviceGrant, scope: String, providerId: String) = synchronized(lock) {
        val folder = grantFolder(scope)
        val previous = readCachedGrantMeta(scope, providerId)
        val entryFileName = grant.entry?.let { UUID.randomUUID().toString() }
        val entryFile = entryFileName?.let { File(folder, it) }
        if (entryFile != null) {
            folder.mkdirs()
            val tmp = File(folder, "$entryFileName.tmp")
            tmp.writeText(grant.entry, Charsets.UTF_8)
            if (!tmp.renameTo(entryFile)) {
                tmp.copyTo(entryFile, overwrite = true)
                tmp.delete()
            }
        }
        try {
            val meta = JSONObject().apply {
                put("expiresAt", grant.expiresAt)
                put("variables", JSONObject(grant.variables))
                if (grant.repository != null) put("repository", grant.repository)
                if (entryFileName != null) put("entryFile", entryFileName)
            }
            store.save(scope, providerId, meta.toString())
        } catch (e: Throwable) {
            entryFile?.delete()
            throw e
        }
        previous?.optString("entryFile")?.takeIf { it.isNotBlank() }?.let { stale ->
            File(folder, stale).delete()
        }
    }

    fun cachedGrant(scope: String, providerId: String, nowMs: Long = System.currentTimeMillis()): MetadataDeviceGrant? =
        synchronized(lock) {
            val meta = readCachedGrantMeta(scope, providerId) ?: return null
            val expiresAt = meta.optDouble("expiresAt", 0.0)
            if (expiresAt <= nowMs.toDouble()) {
                clear(scope, providerId)
                return null
            }
            val entryFileName = meta.optString("entryFile").takeIf { it.isNotBlank() }
            val entry = if (entryFileName != null) {
                val file = File(grantFolder(scope), entryFileName)
                if (!file.isFile) {
                    clear(scope, providerId)
                    return null
                }
                runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: run {
                    clear(scope, providerId)
                    return null
                }
            } else null
            val varsObj = meta.optJSONObject("variables")
            val vars = buildMap {
                if (varsObj != null) {
                    val keys = varsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (!varsObj.isNull(k)) put(k, varsObj.optString(k))
                    }
                }
            }
            val repo = if (meta.has("repository") && !meta.isNull("repository")) meta.optString("repository") else null
            MetadataDeviceGrant(expiresAt = expiresAt, variables = vars, entry = entry, repository = repo)
        }

    fun clear(scope: String, id: String? = null) = synchronized(lock) {
        if (scope.startsWith("account|")) {
            val folder = grantFolder(scope)
            if (id != null) {
                readCachedGrantMeta(scope, id)
                    ?.optString("entryFile")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { File(folder, it).delete() }
            } else {
                folder.deleteRecursively()
            }
        }
        store.clear(scope, id)
    }

    fun clearAccount(account: ServerAccount) {
        val scope = accountScope(account)
        clear(scope, null)
        // Keep the receipt ID for retries after a lost response and a new sign-in.
    }

    fun readDeviceOverrides(generation: String): DeviceOverrides? {
        val raw = store.read(SCOPE_DEVICE_OVERRIDES, generation) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val rev = obj.optString("revision").takeIf { it.isNotBlank() } ?: return@runCatching null
            val valuesObj = obj.optJSONObject("values")
            val values = buildMap {
                if (valuesObj != null) {
                    val keys = valuesObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (!valuesObj.isNull(k)) put(k, valuesObj.optString(k))
                    }
                }
            }
            DeviceOverrides(rev, values)
        }.getOrNull()
    }

    fun saveDeviceOverrides(generation: String, values: Map<String, String>) {
        val payload = JSONObject()
            .put("revision", UUID.randomUUID().toString())
            .put("values", JSONObject(values))
        store.save(SCOPE_DEVICE_OVERRIDES, generation, payload.toString())
    }

    fun clearDeviceOverrides(generation: String) {
        store.clear(SCOPE_DEVICE_OVERRIDES, generation)
    }

    fun transferId(account: ServerAccount, sourceId: String, generation: String): String {
        val scope = "transfer|${accountScope(account)}"
        val revision = readDeviceOverrides(generation)?.revision
        val prior = store.read(scope, sourceId)?.let { raw ->
            runCatching {
                val obj = JSONObject(raw)
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@runCatching null
                val gen = obj.optString("generation").takeIf { it.isNotBlank() } ?: return@runCatching null
                val rev = if (obj.has("revision") && !obj.isNull("revision")) obj.optString("revision") else null
                TransferRecord(id, gen, rev)
            }.getOrNull()
        }
        if (prior != null && prior.generation == generation && prior.revision == revision) {
            return prior.id
        }
        val next = UUID.randomUUID().toString()
        val payload = JSONObject()
            .put("id", next)
            .put("generation", generation)
            .apply { if (revision != null) put("revision", revision) else put("revision", JSONObject.NULL) }
        store.save(scope, sourceId, payload.toString())
        return next
    }

    fun clearTransfer(account: ServerAccount, sourceId: String) {
        store.clear("transfer|${accountScope(account)}", sourceId)
    }

    private fun readCachedGrantMeta(scope: String, providerId: String): JSONObject? {
        val raw = store.read(scope, providerId) ?: return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private companion object {
        const val SCOPE_DEVICE_OVERRIDES = "device-source-overrides"
    }
}

/**
 * Mirrors iOS `MetadataSourceOwner`: tracks whether a given account explicitly prefers
 * account-hosted credentials/sources over device-local ones, without auto-merging or
 * silently uploading device credentials.
 */
class MetadataSourceOwner(
    private val readFlag: (String) -> Boolean,
    private val writeFlag: (String, Boolean) -> Unit,
    private val credentials: DeviceMetadataCredentials,
) {
    constructor(prefs: DevicePreferences, credentials: DeviceMetadataCredentials) : this(
        readFlag = prefs::loadMetadataAuthorityPrefersAccount,
        writeFlag = prefs::saveMetadataAuthorityPrefersAccount,
        credentials = credentials,
    )

    private fun preferenceKey(provider: String, account: ServerAccount): String =
        "metadata.authority.account|${account.instanceUrl}|${account.userId}|$provider"

    fun prefersAccount(provider: String, account: ServerAccount?): Boolean {
        if (account == null) return false
        return readFlag(preferenceKey(provider, account))
    }

    fun usesDeviceKey(provider: String, account: ServerAccount?): Boolean {
        if (!credentials.hasKey(provider)) return false
        return !prefersAccount(provider, account)
    }

    fun usesDeviceSource(
        sourceId: String,
        account: ServerAccount?,
        accountSources: List<PersonalMetadataSource>,
    ): Boolean {
        if (!prefersAccount("personal:$sourceId", account)) return true
        return accountSources.none { it.sourceId == sourceId }
    }

    fun preferDeviceSource(sourceId: String, account: ServerAccount) {
        writeFlag(preferenceKey("personal:$sourceId", account), false)
    }

    fun preferAccount(provider: String, account: ServerAccount) {
        writeFlag(preferenceKey(provider, account), true)
    }
}
