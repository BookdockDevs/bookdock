package app.bookdock.android.model

import java.io.IOException
import org.json.JSONObject

sealed class ReaderServiceException(message: String) : IOException(message) {
    class Unavailable : ReaderServiceException("unavailable")
    class InvalidInput : ReaderServiceException("invalid_input")
    class InvalidResponse : ReaderServiceException("invalid_response")
    class Busy : ReaderServiceException("busy")
    class Provider(val status: Int) : ReaderServiceException("provider_$status")
    class Instance(val code: String, val serverMessage: String) :
        ReaderServiceException(serverMessage.ifEmpty { code })
}

/**
 * Mirrors iOS `ReaderTranslation.Language` and shared `TRANSLATION_LANGUAGES`.
 */
enum class TranslationLanguage(val code: String, val label: String) {
    SIMPLIFIED_CHINESE("zh-Hans", "简体中文"),
    TRADITIONAL_CHINESE("zh-Hant", "繁體中文"),
    ENGLISH("en", "English"),
    JAPANESE("ja", "日本語"),
    KOREAN("ko", "한국어"),
    FRENCH("fr", "Français"),
    GERMAN("de", "Deutsch"),
    SPANISH("es", "Español"),
    RUSSIAN("ru", "Русский"),
    PORTUGUESE("pt", "Português");

    companion object {
        fun fromStoredCode(raw: String?): TranslationLanguage? = when (raw) {
            "zh-CN" -> SIMPLIFIED_CHINESE
            "zh-TW" -> TRADITIONAL_CHINESE
            else -> entries.firstOrNull { it.code == raw }
        }
    }
}

data class TranslationChannel(
    val kind: String = "ai",
    val modelId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("kind", kind)
        put("modelId", modelId ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(obj: JSONObject?): TranslationChannel = TranslationChannel(
            kind = obj?.optString("kind", "ai")?.takeIf { it.isNotEmpty() } ?: "ai",
            modelId = if (obj == null || !obj.has("modelId") || obj.isNull("modelId")) {
                null
            } else {
                obj.optString("modelId").takeIf { it.isNotEmpty() }
            },
        )
    }
}

data class TranslationPreferences(
    val targetLang: String = TranslationLanguage.SIMPLIFIED_CHINESE.code,
    val channel: TranslationChannel = TranslationChannel(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("targetLang", targetLang)
        put("channel", channel.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject): TranslationPreferences {
            val lang = TranslationLanguage.fromStoredCode(obj.optString("targetLang"))?.code
                ?: TranslationLanguage.SIMPLIFIED_CHINESE.code
            return TranslationPreferences(
                targetLang = lang,
                channel = TranslationChannel.fromJson(obj.optJSONObject("channel")),
            )
        }
    }
}

data class InstanceAIModel(
    val id: String,
    val name: String,
    val connectionId: String,
    val connectionName: String,
    val upstreamModelId: String,
    val provider: String,
    val destinationId: String?,
    val enabled: Boolean,
    val mine: Boolean,
    val isEmbedding: Boolean = false,
    val isVision: Boolean = false,
    val isTools: Boolean = false,
    val isReasoning: Boolean = false,
) {
    val isTranslationEligible: Boolean
        get() = enabled && !isEmbedding && destinationId != null && destinationId.length == 64

    companion object {
        fun fromJson(obj: JSONObject): InstanceAIModel {
            val caps = obj.optJSONObject("capabilities")
            return InstanceAIModel(
                id = obj.getString("id"),
                name = obj.optString("name", ""),
                connectionId = obj.optString("connectionId", ""),
                connectionName = obj.optString("connectionName", ""),
                upstreamModelId = obj.optString("upstreamModelId", ""),
                provider = obj.optString("provider", ""),
                destinationId = if (obj.has("destinationId") && !obj.isNull("destinationId")) {
                    obj.optString("destinationId").takeIf { it.isNotEmpty() }
                } else null,
                enabled = obj.optBoolean("enabled", false),
                mine = obj.optBoolean("mine", false),
                isEmbedding = caps?.optBoolean("embedding", false) == true,
                isVision = caps?.optBoolean("vision", false) == true,
                isTools = caps?.optBoolean("tools", false) == true,
                isReasoning = caps?.optBoolean("reasoning", false) == true,
            )
        }
    }
}

data class InstanceAIStatus(
    val models: List<InstanceAIModel>,
    val lastUsedModelId: String? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAIStatus {
            val arr = obj.optJSONArray("models")
            val models = if (arr != null) {
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { runCatching { InstanceAIModel.fromJson(it) }.getOrNull() }
                }
            } else emptyList()
            val lastUsed = if (obj.has("lastUsedModelId") && !obj.isNull("lastUsedModelId")) {
                obj.optString("lastUsedModelId").takeIf { it.isNotEmpty() }
            } else null
            return InstanceAIStatus(models = models, lastUsedModelId = lastUsed)
        }
    }
}

/**
 * Mirrors iOS `TranslationEngineChoice`.
 * `Device` is reserved for the upcoming device-local AI assistant subsystem.
 */
sealed interface TranslationEngineChoice {
    val id: String
    val label: String
    val isInstance: Boolean
    val modelId: String?
    val groupName: String?

    data object System : TranslationEngineChoice {
        override val id: String = "system"
        override val label: String = "系统翻译"
        override val isInstance: Boolean = false
        override val modelId: String? = null
        override val groupName: String? = null
    }

    data class Device(
        val connectionId: String,
        val deviceModelId: String,
        val destinationId: String,
        override val label: String,
        val upstreamModelId: String? = null,
        val provider: String? = null,
        val connectionName: String? = null,
    ) : TranslationEngineChoice {
        override val id: String = "device:$deviceModelId"
        override val isInstance: Boolean = false
        override val modelId: String? = null
        override val groupName: String? = connectionName?.trim()?.takeIf { it.isNotEmpty() }
    }

    data object InstanceDefault : TranslationEngineChoice {
        override val id: String = "instance:default"
        override val label: String = "默认 AI"
        override val isInstance: Boolean = true
        override val modelId: String? = null
        override val groupName: String? = null
    }

    data class Instance(
        override val modelId: String,
        val destinationId: String,
        override val label: String,
        val upstreamModelId: String? = null,
        val provider: String? = null,
        val connectionName: String? = null,
    ) : TranslationEngineChoice {
        override val id: String = "instance:$modelId"
        override val isInstance: Boolean = true
        override val groupName: String? = connectionName?.trim()?.takeIf { it.isNotEmpty() }
    }
}

sealed interface TranslationStreamEvent {
    data class Delta(val text: String) : TranslationStreamEvent
    data object Done : TranslationStreamEvent
    data class Error(val code: String, val message: String) : TranslationStreamEvent
}

object ReaderTranslationValidator {
    const val MAX_CHARS = 20_000
    const val MAX_REQUEST_BYTES = 64 * 1024
    const val MAX_STREAM_OUTPUT_BYTES = 1_000_000
    const val MAX_ERROR_BODY_BYTES = 64 * 1024

    fun validateText(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_CHARS) {
            throw ReaderServiceException.InvalidInput()
        }
        return text
    }

    fun parseStreamEvent(line: String): TranslationStreamEvent {
        val obj = try {
            JSONObject(line)
        } catch (_: Exception) {
            throw ReaderServiceException.InvalidResponse()
        }
        return when (obj.optString("type")) {
            "delta" -> {
                if (!obj.has("text") || obj.isNull("text")) {
                    throw ReaderServiceException.InvalidResponse()
                }
                TranslationStreamEvent.Delta(obj.getString("text"))
            }
            "done" -> TranslationStreamEvent.Done
            "error" -> TranslationStreamEvent.Error(
                code = obj.optString("code", "").ifEmpty { "AI_PROVIDER_ERROR" },
                message = obj.optString("message", ""),
            )
            else -> throw ReaderServiceException.InvalidResponse()
        }
    }

    /**
     * Parses an NDJSON translation stream matching iOS `BookDockServer.translate(...)`.
     */
    fun consumeStream(
        lines: Sequence<String>,
        checkActive: () -> Unit = {},
        onUpdate: (String) -> Unit = {},
    ): String {
        val result = StringBuilder()
        var totalUtf8Bytes = 0
        for (line in lines) {
            checkActive()
            if (line.isBlank()) continue
            when (val event = parseStreamEvent(line)) {
                is TranslationStreamEvent.Delta -> {
                    val deltaBytes = event.text.toByteArray(Charsets.UTF_8).size
                    if (totalUtf8Bytes + deltaBytes > MAX_STREAM_OUTPUT_BYTES) {
                        throw ReaderServiceException.InvalidResponse()
                    }
                    totalUtf8Bytes += deltaBytes
                    result.append(event.text)
                    onUpdate(result.toString())
                }
                TranslationStreamEvent.Done -> {
                    if (result.isEmpty()) throw ReaderServiceException.InvalidResponse()
                    return result.toString()
                }
                is TranslationStreamEvent.Error -> {
                    throw ReaderServiceException.Instance(event.code, event.message)
                }
            }
        }
        throw ReaderServiceException.InvalidResponse()
    }
}
