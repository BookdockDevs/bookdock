package app.bookdock.android.reader

import app.bookdock.android.model.ReadingSession
import app.bookdock.android.model.decodeReadingSessionJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device-local runtime persistence for unfinished automatic-reading drafts and the server upload outbox.
 * Kept in SharedPreferences rather than SQLite domain tables so drafts never surface as reading sessions
 * before they settle, and so unacknowledged uploads survive process death and network loss.
 */
data class StoredTimerDraft(
    val key: String,
    val isDevice: Boolean,
    val expectedUserId: String?,
    val expiresAt: Long,
    val draft: AutomaticReadingDraft,
) {
    val storageKey: String get() = key + ":" + draft.session.id
    val scopeKey: String? get() = if (isDevice) null else key
        .takeIf { it.startsWith("reader.server.") }
        ?.removePrefix("reader.server.")?.substringBefore('.')?.takeIf { it.isNotBlank() }

    val atLimit: Boolean get() = draft.session.run {
        durationSeconds >= 86_400 || fragments.size >= 5_000 || coverage.size >= 5_000
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("isDevice", isDevice)
        put("expectedUserId", expectedUserId ?: JSONObject.NULL)
        put("expiresAt", expiresAt)
        put("revisionId", draft.revisionId)
        put("session", draft.session.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject): StoredTimerDraft? {
            val key = obj.optString("key").takeIf { !obj.isNull("key") && it.isNotBlank() } ?: return null
            val expiresAt = obj.optLong("expiresAt", 0L).takeIf { it > 0L } ?: return null
            val session = decodeReadingSessionJson(obj.optJSONObject("session") ?: return null) ?: return null
            val revisionId = obj.optString("revisionId").takeIf { it.isNotBlank() } ?: draftRevision(session)
            return StoredTimerDraft(
                key = key,
                isDevice = obj.optBoolean("isDevice", false),
                expectedUserId = if (obj.has("expectedUserId") && !obj.isNull("expectedUserId")) {
                    obj.optString("expectedUserId").takeIf { it.isNotBlank() }
                } else null,
                expiresAt = expiresAt,
                draft = AutomaticReadingDraft(
                    revisionId = revisionId,
                    expiresAt = expiresAt,
                    session = session,
                ),
            )
        }

        private fun draftRevision(session: ReadingSession): String = session.revisionId.orEmpty()
    }
}

fun encodeStoredTimerDrafts(drafts: Collection<StoredTimerDraft>): String {
    val arr = JSONArray()
    drafts.forEach { arr.put(it.toJson()) }
    return arr.toString()
}

fun decodeStoredTimerDrafts(raw: String?): MutableMap<String, StoredTimerDraft> {
    if (raw.isNullOrBlank()) return mutableMapOf()
    return runCatching {
        val arr = JSONArray(raw)
        val out = mutableMapOf<String, StoredTimerDraft>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            StoredTimerDraft.fromJson(obj)?.let { out[it.storageKey] = it }
        }
        out
    }.getOrDefault(mutableMapOf())
}

data class PendingServerReadingSession(
    val expectedUserId: String,
    val session: ReadingSession,
    // Legacy entries without a proven instance stay local.
    val scopeKey: String? = null,
) {
    val identity get() = Triple(scopeKey, expectedUserId, session.id)
    fun belongsTo(account: app.bookdock.android.model.ServerAccount) =
        scopeKey == account.scopeKey && expectedUserId == account.userId

    fun toJson(): JSONObject = JSONObject().apply {
        put("expectedUserId", expectedUserId)
        put("scopeKey", scopeKey)
        put("session", session.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject): PendingServerReadingSession? {
            val userId = obj.optString("expectedUserId").takeIf { it.isNotBlank() } ?: return null
            val session = decodeReadingSessionJson(obj.optJSONObject("session") ?: return null) ?: return null
            return PendingServerReadingSession(userId, session, obj.optString("scopeKey").ifBlank { null })
        }
    }
}

fun encodePendingServerSessions(items: Collection<PendingServerReadingSession>): String {
    val arr = JSONArray()
    items.forEach { arr.put(it.toJson()) }
    return arr.toString()
}

fun decodePendingServerSessions(raw: String?): MutableList<PendingServerReadingSession> {
    if (raw.isNullOrBlank()) return mutableListOf()
    return runCatching {
        val arr = JSONArray(raw)
        val seen = mutableSetOf<Triple<String?, String, String>>()
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val item = PendingServerReadingSession.fromJson(obj) ?: continue
                if (seen.add(item.identity)) add(item)
            }
        }.toMutableList()
    }.getOrDefault(mutableListOf())
}
