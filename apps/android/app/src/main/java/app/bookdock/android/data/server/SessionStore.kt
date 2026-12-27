package app.bookdock.android.data.server

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerSession
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SessionCorruptException(cause: Throwable? = null) : IOException("session_corrupt", cause)

/**
 * Encrypts and persists the active [ServerSession] (`bd_token` cookie + account identity) using
 * an AES-256-GCM key held in the Android Keystore.
 * Mirrors iOS ServerSession.swift Keychain storage (single active session, device-only).
 */
class SessionStore internal constructor(
    private val prefs: SharedPreferences,
    private val readSecretKey: () -> SecretKey?,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        ::readKeystoreKey,
    )

    private val lock = Any()

    fun save(session: ServerSession) = synchronized(lock) {
        val payload = JSONObject().apply {
            put("instanceUrl", session.account.instanceUrl)
            put("userId", session.account.userId)
            put("token", session.token)
            if (session.expiresAtMs != null) put("expiresAtMs", session.expiresAtMs)
        }.toString()

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, readSecretKey() ?: generateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)

        prefs.edit {
            putString(KEY_ACTIVE_SESSION, Base64.getEncoder().encodeToString(combined))
        }
    }

    fun replaceIfActive(previous: ServerSession, replacement: ServerSession?) = synchronized(lock) {
        val current = runCatching { load() }.getOrNull() ?: return
        if (current.account != previous.account || current.token != previous.token || current == replacement) return
        if (replacement == null) clear() else save(replacement)
    }

    @Throws(IOException::class)
    fun load(): ServerSession? = synchronized(lock) {
        val encoded = prefs.getString(KEY_ACTIVE_SESSION, null) ?: return null
        return try {
            val combined = try {
                Base64.getDecoder().decode(encoded)
            } catch (e: IllegalArgumentException) {
                throw SessionCorruptException(e)
            }
            if (combined.size < 2) throw SessionCorruptException()
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen == 0 || combined.size <= 1 + ivLen + GCM_TAG_BITS / Byte.SIZE_BITS) {
                throw SessionCorruptException()
            }
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            val key = readSecretKey() ?: throw SessionCorruptException()
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plain = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            val obj = JSONObject(plain)
            val instanceUrl = obj.getString("instanceUrl")
            val userId = obj.getString("userId")
            val token = obj.getString("token")
            val expiresAtMs = if (obj.has("expiresAtMs") && !obj.isNull("expiresAtMs")) obj.getLong("expiresAtMs") else null
            ServerSession(
                account = ServerAccount(instanceUrl = instanceUrl, userId = userId),
                token = token,
                expiresAtMs = expiresAtMs,
            )
        } catch (e: Exception) {
            when (e) {
                is SessionCorruptException, is AEADBadTagException, is KeyPermanentlyInvalidatedException, is JSONException -> {
                    clear()
                    throw if (e is SessionCorruptException) e else SessionCorruptException(e)
                }
                else -> throw IOException("session_unavailable", e)
            }
        }
    }

    fun clear() = synchronized(lock) {
        prefs.edit { remove(KEY_ACTIVE_SESSION) }
    }

    private fun generateSecretKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private companion object {
        fun readKeystoreKey(): SecretKey? =
            KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey

        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "bookdock_server_session_aes_gcm"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val PREFS_NAME = "bookdock_secure_session"
        const val KEY_ACTIVE_SESSION = "active"
    }
}
