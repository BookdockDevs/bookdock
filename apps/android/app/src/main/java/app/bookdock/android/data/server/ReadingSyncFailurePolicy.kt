package app.bookdock.android.data.server

import android.content.Context
import app.bookdock.android.model.ReadingSyncFailureKind
import org.json.JSONObject
import java.io.File

/**
 * Shared reading sync failure classification policy loaded from
 * `assets/reader/reading-sync-failures.json` (bundled from
 * `packages/shared/src/reading-sync-failures.json`), matching iOS `RemoteReadingStore.FailurePolicy`.
 */
internal data class ReadingSyncFailurePolicy(
    val codes: Map<String, ReadingSyncFailureKind>,
    val statuses: Map<Int, ReadingSyncFailureKind>,
    val deleteAlreadyApplied: String,
) {
    fun classify(error: ServerException): ReadingSyncFailureKind {
        if (error.isTransportFailure || error.isUnauthorized) return ReadingSyncFailureKind.TRANSIENT
        if (error !is ServerException.Api) return ReadingSyncFailureKind.TRANSIENT
        error.code?.let { code -> codes[code]?.let { return it } }
        return statuses[error.httpStatus] ?: ReadingSyncFailureKind.TRANSIENT
    }

    fun isPermissionOrMissing(error: ServerException.Api): Boolean {
        if (error.isUnauthorized) return false
        return (error.code != null && codes[error.code] == ReadingSyncFailureKind.PERMISSION) ||
            statuses[error.httpStatus] == ReadingSyncFailureKind.PERMISSION
    }

    fun isDeleteAlreadyApplied(error: ServerException.Api): Boolean =
        error.code == deleteAlreadyApplied

    companion object {
        private const val ASSET_PATH = "reader/reading-sync-failures.json"

        @Volatile
        var current: ReadingSyncFailurePolicy = loadFromWorkspaceOrFallback()
            private set

        fun initialize(context: Context) {
            val raw = runCatching {
                context.applicationContext.assets.open(ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull() ?: return
            runCatching { parse(raw) }.getOrNull()?.let { current = it }
        }

        fun parse(rawJson: String): ReadingSyncFailurePolicy {
            val root = JSONObject(rawJson)
            val codesObj = root.optJSONObject("codes")
            val codes = buildMap {
                if (codesObj != null) {
                    val keys = codesObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        parseKind(codesObj.optString(key))?.let { put(key, it) }
                    }
                }
            }
            val statusObj = root.optJSONObject("status")
            val statuses = buildMap {
                if (statusObj != null) {
                    val keys = statusObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val status = key.toIntOrNull() ?: continue
                        parseKind(statusObj.optString(key))?.let { put(status, it) }
                    }
                }
            }
            val deleteAlreadyApplied = root.optString("deleteAlreadyApplied", "ANNOTATION_NOT_FOUND")
                .ifBlank { "ANNOTATION_NOT_FOUND" }
            return ReadingSyncFailurePolicy(
                codes = codes,
                statuses = statuses,
                deleteAlreadyApplied = deleteAlreadyApplied,
            )
        }

        private fun parseKind(wire: String): ReadingSyncFailureKind? = when (wire) {
            "progressConflict" -> ReadingSyncFailureKind.PROGRESS_CONFLICT
            "revisionChanged" -> ReadingSyncFailureKind.REVISION_CHANGED
            "permission" -> ReadingSyncFailureKind.PERMISSION
            "rejected" -> ReadingSyncFailureKind.REJECTED
            else -> null
        }

        private fun loadFromWorkspaceOrFallback(): ReadingSyncFailurePolicy {
            val candidates = listOf(
                File("../../packages/shared/src/reading-sync-failures.json"),
                File("../../../packages/shared/src/reading-sync-failures.json"),
                File("packages/shared/src/reading-sync-failures.json"),
            )
            for (file in candidates) {
                if (file.isFile) {
                    runCatching { parse(file.readText(Charsets.UTF_8)) }.getOrNull()?.let { return it }
                }
            }
            return ReadingSyncFailurePolicy(
                codes = mapOf(
                    "READING_PROGRESS_CONFLICT" to ReadingSyncFailureKind.PROGRESS_CONFLICT,
                    "READER_REVISION_CHANGED" to ReadingSyncFailureKind.REVISION_CHANGED,
                    "FORBIDDEN" to ReadingSyncFailureKind.PERMISSION,
                ),
                statuses = mapOf(
                    400 to ReadingSyncFailureKind.REJECTED,
                    403 to ReadingSyncFailureKind.PERMISSION,
                    404 to ReadingSyncFailureKind.PERMISSION,
                    409 to ReadingSyncFailureKind.REJECTED,
                    410 to ReadingSyncFailureKind.PERMISSION,
                    413 to ReadingSyncFailureKind.REJECTED,
                    422 to ReadingSyncFailureKind.REJECTED,
                ),
                deleteAlreadyApplied = "ANNOTATION_NOT_FOUND",
            )
        }
    }
}
