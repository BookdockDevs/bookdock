package app.bookdock.android.model

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/**
 * Mirrors iOS `DeviceMetadataError` for direct-connect metadata lookup and personal sources.
 */
sealed class DeviceMetadataException(message: String) : IOException(message) {
    class MissingKey(val provider: String) : DeviceMetadataException("missing_key:$provider")
    class InvalidKey : DeviceMetadataException("invalid_key")
    class InvalidInput : DeviceMetadataException("invalid_input")
    class Unavailable : DeviceMetadataException("unavailable")
    class InvalidResponse : DeviceMetadataException("invalid_response")
    class ResponseTooLarge : DeviceMetadataException("response_too_large")
    class HttpStatus(val status: Int) : DeviceMetadataException("http:$status")
    class Network : DeviceMetadataException("network")
    class Timeout : DeviceMetadataException("timeout")
    class Source(val detail: String) : DeviceMetadataException(detail.ifBlank { "source_error" })
}

data class PersonalSourceVariable(
    val key: String,
    val label: String,
    val description: String? = null,
    val required: Boolean = false,
    val secret: Boolean = false,
    val defaultValue: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("label", label)
        if (description != null) put("description", description)
        if (required) put("required", true)
        if (secret) put("secret", true)
        if (defaultValue != null) put("default", defaultValue)
    }

    companion object {
        fun fromJson(obj: JSONObject): PersonalSourceVariable? {
            val key = obj.optString("key").takeIf { it.isNotBlank() } ?: return null
            val label = obj.optString("label").takeIf { it.isNotBlank() } ?: key
            return PersonalSourceVariable(
                key = key,
                label = label,
                description = obj.metaOptStringOrNull("description"),
                required = obj.optBoolean("required", false),
                secret = obj.optBoolean("secret", false),
                defaultValue = obj.metaOptStringOrNull("default"),
            )
        }
    }
}

data class PersonalMetadataSource(
    val sourceId: String,
    val name: String,
    val version: String,
    val description: String? = null,
    val author: String? = null,
    val repository: String? = null,
    val originType: Origin = Origin.ZIP,
    val originRef: String? = null,
    val gitRef: String? = null,
    val gitCommit: String? = null,
    val hasIcon: Boolean = false,
    val hasDetail: Boolean = false,
    val createdAt: Long = 0L,
    val variables: List<PersonalSourceVariable>? = null,
    val variablesReady: Boolean? = null,
) {
    enum class Origin(val rawValue: String) {
        GITHUB("github"),
        ZIP("zip");

        companion object {
            fun fromRaw(raw: String?): Origin =
                if (raw.equals("github", ignoreCase = true)) GITHUB else ZIP
        }
    }

    val id: String get() = sourceId

    fun toJson(): JSONObject = JSONObject().apply {
        put("sourceId", sourceId)
        put("name", name)
        put("version", version)
        if (description != null) put("description", description)
        if (author != null) put("author", author)
        if (repository != null) put("repository", repository)
        put("originType", originType.rawValue)
        if (originRef != null) put("originRef", originRef)
        if (gitRef != null) put("gitRef", gitRef)
        if (gitCommit != null) put("gitCommit", gitCommit)
        put("hasIcon", hasIcon)
        put("hasDetail", hasDetail)
        put("createdAt", createdAt)
        if (variables != null) {
            put("variables", JSONArray().apply { variables.forEach { put(it.toJson()) } })
        }
        if (variablesReady != null) put("variablesReady", variablesReady)
    }

    companion object {
        fun fromJson(obj: JSONObject): PersonalMetadataSource? {
            val sourceId = obj.metaOptStringOrNull("sourceId") ?: return null
            val name = obj.metaOptStringOrNull("name") ?: sourceId
            val version = obj.metaOptStringOrNull("version") ?: "0.0.0"
            val varsArray = obj.optJSONArray("variables")
            val vars = if (varsArray != null) {
                buildList<PersonalSourceVariable> {
                    for (i in 0 until varsArray.length()) {
                        val item = varsArray.optJSONObject(i) ?: continue
                        PersonalSourceVariable.fromJson(item)?.let(::add)
                    }
                }
            } else null
            return PersonalMetadataSource(
                sourceId = sourceId,
                name = name,
                version = version,
                description = obj.metaOptStringOrNull("description"),
                author = obj.metaOptStringOrNull("author"),
                repository = obj.metaOptStringOrNull("repository"),
                originType = Origin.fromRaw(obj.metaOptStringOrNull("originType")),
                originRef = obj.metaOptStringOrNull("originRef"),
                gitRef = obj.metaOptStringOrNull("gitRef"),
                gitCommit = obj.metaOptStringOrNull("gitCommit"),
                hasIcon = obj.optBoolean("hasIcon", false),
                hasDetail = obj.optBoolean("hasDetail", false),
                createdAt = obj.optLong("createdAt", 0L),
                variables = vars,
                variablesReady = if (obj.has("variablesReady") && !obj.isNull("variablesReady")) {
                    obj.optBoolean("variablesReady")
                } else null,
            )
        }
    }
}

data class PersonalSourceConfiguration(
    val sourceId: String,
    val variables: List<PersonalSourceVariable>,
    val values: Map<String, String>,
    val secrets: Map<String, Boolean>,
) {
    companion object {
        fun fromJson(obj: JSONObject): PersonalSourceConfiguration {
            val sourceId = obj.optString("sourceId")
            val varsArr = obj.optJSONArray("variables")
            val vars = buildList {
                if (varsArr != null) {
                    for (i in 0 until varsArr.length()) {
                        varsArr.optJSONObject(i)?.let(PersonalSourceVariable::fromJson)?.let(::add)
                    }
                }
            }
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
            val secretsObj = obj.optJSONObject("secrets")
            val secrets = buildMap {
                if (secretsObj != null) {
                    val keys = secretsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, secretsObj.optBoolean(k, false))
                    }
                }
            }
            return PersonalSourceConfiguration(
                sourceId = sourceId,
                variables = vars,
                values = values,
                secrets = secrets,
            )
        }
    }
}

data class MetadataDeviceGrant(
    val expiresAt: Double,
    val variables: Map<String, String>,
    val entry: String? = null,
    val repository: String? = null,
) {
    fun isValid(nowMs: Long = System.currentTimeMillis()): Boolean = expiresAt > nowMs.toDouble()

    fun toJson(): JSONObject = JSONObject().apply {
        put("expiresAt", expiresAt)
        put("variables", JSONObject(variables))
        if (entry != null) put("entry", entry)
        if (repository != null) put("repository", repository)
    }

    companion object {
        fun fromJson(obj: JSONObject): MetadataDeviceGrant {
            val varsObj = obj.optJSONObject("variables")
            val vars = buildMap {
                if (varsObj != null) {
                    val keys = varsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (!varsObj.isNull(k)) put(k, varsObj.optString(k))
                    }
                }
            }
            return MetadataDeviceGrant(
                expiresAt = obj.optDouble("expiresAt", 0.0),
                variables = vars,
                entry = obj.metaOptStringOrNull("entry"),
                repository = obj.metaOptStringOrNull("repository"),
            )
        }
    }
}

private fun JSONObject.metaOptStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).takeIf { it.isNotEmpty() }
}

// Keep credentials scoped to a lookup sheet. The context is never serialized or logged.
class MetadataExecution(
    val account: ServerAccount?,
    val direct: Boolean,
    val grant: MetadataDeviceGrant? = null,
) {
    fun isCurrent(current: ServerAccount?): Boolean = account == current && grant?.isValid() != false
}

class MetadataSearchResult(
    val candidates: List<MetadataSearchCandidate>,
    val execution: MetadataExecution,
)
