package app.bookdock.android.data.server

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.ServerSession
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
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
class SessionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun save(session: ServerSession) = synchronized(lock) {
        val payload = JSONObject().apply {
            put("instanceUrl", session.account.instanceUrl)
            put("userId", session.account.userId)
            put("token", session.token)
            if (session.expiresAtMs != null) put("expiresAtMs", session.expiresAtMs)
        }.toString()

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)

        prefs.edit {
            putString(KEY_ACTIVE_SESSION, Base64.encodeToString(combined, Base64.NO_WRAP))
        }
    }

    fun replaceIfActive(previous: ServerSession, replacement: ServerSession?) = synchronized(lock) {
        val current = runCatching { load() }.getOrNull() ?: return
        if (current.account != previous.account || current.token != previous.token || current == replacement) return
        if (replacement == null) clear() else save(replacement)
    }

    @Throws(SessionCorruptException::class)
    fun load(): ServerSession? = synchronized(lock) {
        val encoded = prefs.getString(KEY_ACTIVE_SESSION, null) ?: return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) throw SessionCorruptException()
            val ivLen = combined[0].toInt() and 0xFF
            if (combined.size <= 1 + ivLen) throw SessionCorruptException()
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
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
            prefs.edit { remove(KEY_ACTIVE_SESSION) }
            throw if (e is SessionCorruptException) e else SessionCorruptException(e)
        }
    }

    fun clear() = synchronized(lock) {
        prefs.edit { remove(KEY_ACTIVE_SESSION) }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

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
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "bookdock_server_session_aes_gcm"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val PREFS_NAME = "bookdock_secure_session"
        const val KEY_ACTIVE_SESSION = "active"
    }
}
