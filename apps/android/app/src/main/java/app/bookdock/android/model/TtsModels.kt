package app.bookdock.android.model

import app.bookdock.android.R

import java.net.URI
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * TTS domain models mirroring iOS `ReaderServiceModels.swift`,
 * `ReaderPreferences.swift` (`ReaderSpeechPreferences`), and `DeviceTTSProvider.swift`.
 */
enum class SpeechEngineType(val rawValue: String) {
    SYSTEM("system"),
    EDGE("edge"),
    SERVICE("service"),
    DEVICE_SERVICE("deviceService"),
    ;

    companion object {
        fun fromRaw(raw: String?): SpeechEngineType =
            entries.firstOrNull { it.rawValue == raw } ?: SYSTEM
    }
}

data class ReaderSpeechPreferences(
    val engine: SpeechEngineType = SpeechEngineType.SYSTEM,
    val serviceId: String? = null,
    val voiceId: String? = null,
    val rate: Double = 1.0,
    val systemEnginePackage: String? = null,
) {
    fun clamped(): ReaderSpeechPreferences = copy(
        serviceId = serviceId?.takeIf { it.isNotBlank() },
        voiceId = voiceId?.takeIf { it.isNotBlank() },
        rate = if (rate.isFinite()) rate.coerceIn(0.5, 2.0) else 1.0,
        systemEnginePackage = systemEnginePackage?.takeIf { it.isNotBlank() },
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("engine", engine.rawValue)
        if (!serviceId.isNullOrBlank()) put("serviceID", serviceId)
        if (!voiceId.isNullOrBlank()) put("voiceID", voiceId)
        if (!systemEnginePackage.isNullOrBlank()) put("systemEnginePackage", systemEnginePackage)
        put("rate", if (rate.isFinite()) rate.coerceIn(0.5, 2.0) else 1.0)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderSpeechPreferences {
            if (obj == null) return ReaderSpeechPreferences()
            val engine = SpeechEngineType.fromRaw(obj.optString("engine", SpeechEngineType.SYSTEM.rawValue))
            val serviceId = obj.optString("serviceID").ifBlank { obj.optString("serviceId") }.ifBlank { null }
            val voiceId = obj.optString("voiceID").ifBlank { obj.optString("voiceId") }.ifBlank { null }
            val systemEnginePackage = obj.optString("systemEnginePackage").ifBlank { null }
            val rate = obj.optDouble("rate", 1.0)
            return ReaderSpeechPreferences(
                engine = engine,
                serviceId = serviceId,
                voiceId = voiceId,
                rate = rate,
                systemEnginePackage = systemEnginePackage,
            ).clamped()
        }
    }
}

enum class ReaderSpeechState {
    IDLE,
    PREPARING,
    PLAYING,
    PAUSED,
    FAILED,
    ;

    val isActive: Boolean get() = this == PREPARING || this == PLAYING || this == PAUSED
    val isSpeaking: Boolean get() = this == PREPARING || this == PLAYING
}

data class SpeechSegment(
    val text: String,
    val cfi: String,
    val language: String? = null,
    val sectionIndex: Int = -1,
    val chapter: String? = null,
) {
    val prefetchKey: String get() = "$cfi::$text"
}

data class SystemTtsEngineOption(
    val packageName: String,
    val label: String,
    val isSystemDefault: Boolean = false,
)

enum class SleepTimerMode {
    OFF,
    MINUTES,
    END_OF_CHAPTER,
}

data class SleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val remainingSeconds: Int = 0,
    val totalMinutes: Int = 0,
    val remainingChapters: Int = 0,
    val totalChapters: Int = 0,
) {
    val isActive: Boolean
        get() = (mode == SleepTimerMode.END_OF_CHAPTER && remainingChapters > 0) ||
            (mode == SleepTimerMode.MINUTES && remainingSeconds > 0)
}

data class MediaOverlayCue(
    val index: Int,
    val audioHref: String,
    val clipBegin: Double? = null,
    val clipEnd: Double? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject?): MediaOverlayCue? {
            if (obj == null) return null
            val href = obj.optString("audioHref").trim()
            if (href.isEmpty()) return null
            val begin = if (obj.isNull("clipBegin")) null else obj.optDouble("clipBegin").takeIf { it.isFinite() && it >= 0.0 }
            val end = if (obj.isNull("clipEnd")) null else obj.optDouble("clipEnd").takeIf { it.isFinite() && it >= 0.0 }
            return MediaOverlayCue(
                index = obj.optInt("index", 0),
                audioHref = href,
                clipBegin = begin,
                clipEnd = end,
            )
        }
    }
}

enum class MediaOverlayPlaybackStatus {
    IDLE,
    LOADING,
    PLAYING,
    PAUSED,
    FAILED,
    ;

    val isActive: Boolean get() = this == LOADING || this == PLAYING || this == PAUSED
}

data class MediaOverlayPlaybackState(
    val status: MediaOverlayPlaybackStatus = MediaOverlayPlaybackStatus.IDLE,
    val sectionIndex: Int = -1,
    val cueIndex: Int = 0,
    val currentTimeSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val rate: Double = 1.0,
    val label: String = "",
    val hasPrevSection: Boolean = false,
    val hasNextSection: Boolean = false,
    val errorMessage: String? = null,
) {
    val isActive: Boolean get() = status.isActive
}

sealed interface TtsOptionValue {
    data class Text(val value: String) : TtsOptionValue
    data class Number(val value: Double) : TtsOptionValue
    data class Flag(val value: Boolean) : TtsOptionValue

    val stringValue: String
        get() = when (this) {
            is Text -> value
            is Number -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
            is Flag -> if (value) "true" else "false"
        }

    val jsonValue: Any
        get() = when (this) {
            is Text -> value
            is Number -> value
            is Flag -> value
        }

    companion object {
        fun fromJsonValue(raw: Any?): TtsOptionValue? = when (raw) {
            is String -> Text(raw)
            is Boolean -> Flag(raw)
            is kotlin.Number -> Number(raw.toDouble())
            else -> null
        }

        fun mapFromJson(obj: JSONObject?): Map<String, TtsOptionValue> {
            if (obj == null) return emptyMap()
            val out = LinkedHashMap<String, TtsOptionValue>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (!obj.isNull(key)) {
                    fromJsonValue(obj.opt(key))?.let { out[key] = it }
                }
            }
            return out
        }

        fun mapToJson(map: Map<String, TtsOptionValue>): JSONObject = JSONObject().apply {
            map.forEach { (k, v) -> put(k, v.jsonValue) }
        }
    }
}

data class TtsProviderPreset(
    val id: String,
    val name: String,
    val defaultBaseUrl: String?,
    val defaultModel: String?,
    val defaultVoicePlaceholder: String,
) {
    companion object {
        val catalog: List<TtsProviderPreset> = listOf(
            TtsProviderPreset(
                id = "openai",
                name = "OpenAI",
                defaultBaseUrl = "https://api.openai.com/v1",
                defaultModel = null,
                defaultVoicePlaceholder = "alloy",
            ),
            TtsProviderPreset(
                id = "azure",
                name = "Azure OpenAI / Speech",
                defaultBaseUrl = null,
                defaultModel = null,
                defaultVoicePlaceholder = "zh-CN-XiaoxiaoNeural",
            ),
            TtsProviderPreset(
                id = "aliyun",
                name = "阿里云智能语音",
                defaultBaseUrl = "https://nls-gateway.aliyuncs.com/stream/v1/tts",
                defaultModel = null,
                defaultVoicePlaceholder = "xiaoyun",
            ),
            TtsProviderPreset(
                id = "dashscope",
                name = "通义千问 TTS",
                defaultBaseUrl = "https://dashscope.aliyuncs.com",
                defaultModel = "qwen3-tts-instruct-flash",
                defaultVoicePlaceholder = "Cherry",
            ),
            TtsProviderPreset(
                id = "minimax",
                name = "MiniMax",
                defaultBaseUrl = "https://api.minimaxi.com",
                defaultModel = "speech-2.8-turbo",
                defaultVoicePlaceholder = "Chinese (Mandarin)_Male_Announcer",
            ),
            TtsProviderPreset(
                id = "mimo",
                name = "MiMo",
                defaultBaseUrl = "https://api.xiaomimimo.com/v1",
                defaultModel = "mimo-v2.5-tts",
                defaultVoicePlaceholder = "冰糖",
            ),
            TtsProviderPreset(
                id = "volcengine",
                name = "火山引擎",
                defaultBaseUrl = "https://openspeech.bytedance.com/api/v3/tts/unidirectional",
                defaultModel = "seed-tts-2.0",
                defaultVoicePlaceholder = "zh_male_ruyaqingnian_uranus_bigtts",
            ),
        )

        val edgeVoices: List<InstanceSpeechVoice> = listOf(
            InstanceSpeechVoice("zh-CN-XiaoxiaoNeural", "Xiaoxiao (zh-CN)", "zh-CN"),
            InstanceSpeechVoice("zh-CN-YunxiNeural", "Yunxi (zh-CN)", "zh-CN"),
            InstanceSpeechVoice("zh-CN-YunjianNeural", "Yunjian (zh-CN)", "zh-CN"),
            InstanceSpeechVoice("zh-CN-XiaoyiNeural", "Xiaoyi (zh-CN)", "zh-CN"),
            InstanceSpeechVoice("zh-CN-liaoning-XiaobeiNeural", "Xiaobei (zh-CN)", "zh-CN"),
            InstanceSpeechVoice("zh-TW-HsiaoChenNeural", "HsiaoChen (zh-TW)", "zh-TW"),
            InstanceSpeechVoice("en-US-AriaNeural", "Aria (en-US)", "en-US"),
            InstanceSpeechVoice("en-US-GuyNeural", "Guy (en-US)", "en-US"),
            InstanceSpeechVoice("en-US-JennyNeural", "Jenny (en-US)", "en-US"),
            InstanceSpeechVoice("en-GB-SoniaNeural", "Sonia (en-GB)", "en-GB"),
            InstanceSpeechVoice("ja-JP-NanamiNeural", "Nanami (ja-JP)", "ja-JP"),
            InstanceSpeechVoice("ko-KR-SunHiNeural", "SunHi (ko-KR)", "ko-KR"),
        )

        fun canonicalProvider(raw: String): String =
            if (raw == "openai-compatible") "openai" else raw

        fun preset(id: String): TtsProviderPreset? {
            val canonical = canonicalProvider(id)
            return catalog.firstOrNull { it.id == canonical }
        }

        fun displayName(id: String): String = preset(id)?.name ?: id

        fun requiredSecretKeys(provider: String): List<String> =
            if (canonicalProvider(provider) == "aliyun") {
                listOf("appKey", "accessKeyId", "accessKeySecret")
            } else {
                listOf("apiKey")
            }

        fun requiresModel(provider: String): Boolean {
            val canonical = canonicalProvider(provider)
            return canonical != "aliyun" && canonical != "azure"
        }

        fun staticVoices(provider: String): List<InstanceSpeechVoice> = when (canonicalProvider(provider)) {
            "dashscope" -> listOf(
                InstanceSpeechVoice("Cherry", "Cherry", "zh-CN"),
                InstanceSpeechVoice("Ethan", "Ethan", "en-US"),
                InstanceSpeechVoice("Serena", "Serena", "en-US"),
                InstanceSpeechVoice("Moon", "Moon", "zh-CN"),
                InstanceSpeechVoice("Eldric Sage", "Eldric Sage", "en-US"),
            )
            "mimo" -> listOf(
                InstanceSpeechVoice("冰糖", "冰糖", "zh-CN"),
                InstanceSpeechVoice("苏打", "苏打", "zh-CN"),
                InstanceSpeechVoice("茉莉", "茉莉", "zh-CN"),
                InstanceSpeechVoice("小宇", "小宇", "zh-CN"),
            )
            "volcengine" -> listOf(
                InstanceSpeechVoice("zh_male_ruyaqingnian_uranus_bigtts", "儒雅青年", "zh-CN"),
                InstanceSpeechVoice("zh_male_linjiananhai_uranus_bigtts", "邻家男孩", "zh-CN"),
                InstanceSpeechVoice("zh_male_huolixiaoge_uranus_bigtts", "活力小哥", "zh-CN"),
                InstanceSpeechVoice("zh_female_meilinvyou_uranus_bigtts", "美丽女友", "zh-CN"),
            )
            "aliyun" -> listOf(
                InstanceSpeechVoice("xiaoyun", "小云", "zh-CN"),
                InstanceSpeechVoice("xiaogang", "小刚", "zh-CN"),
                InstanceSpeechVoice("ruoxi", "若兮", "zh-CN"),
                InstanceSpeechVoice("siqi", "思琪", "zh-CN"),
                InstanceSpeechVoice("sijia", "思佳", "zh-CN"),
            )
            else -> listOf(
                InstanceSpeechVoice("alloy", "Alloy", "en-US"),
                InstanceSpeechVoice("ash", "Ash", "en-US"),
                InstanceSpeechVoice("coral", "Coral", "en-US"),
                InstanceSpeechVoice("echo", "Echo", "en-US"),
                InstanceSpeechVoice("fable", "Fable", "en-US"),
                InstanceSpeechVoice("nova", "Nova", "en-US"),
                InstanceSpeechVoice("onyx", "Onyx", "en-US"),
                InstanceSpeechVoice("sage", "Sage", "en-US"),
                InstanceSpeechVoice("shimmer", "Shimmer", "en-US"),
            )
        }
    }
}

data class InstanceReaderServiceProvider(
    val id: String,
    val name: String?,
    val kind: String?,
    val defaultBaseUrl: String?,
    val defaultModel: String?,
    val requiresApiKey: Boolean?,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceReaderServiceProvider? {
            val id = obj.optString("id").trim().ifEmpty { return null }
            return InstanceReaderServiceProvider(
                id = id,
                name = if (obj.isNull("name")) null else obj.optString("name").ifBlank { null },
                kind = if (obj.isNull("kind")) null else obj.optString("kind").ifBlank { null },
                defaultBaseUrl = if (obj.isNull("defaultBaseUrl")) null else obj.optString("defaultBaseUrl").ifBlank { null },
                defaultModel = if (obj.isNull("defaultModel")) null else obj.optString("defaultModel").ifBlank { null },
                requiresApiKey = if (obj.has("requiresApiKey") && !obj.isNull("requiresApiKey")) {
                    obj.optBoolean("requiresApiKey")
                } else {
                    null
                },
            )
        }
    }
}

data class InstanceSpeechService(
    val id: String,
    val name: String,
    val provider: String,
    val baseUrl: String?,
    val model: String?,
    val defaultVoice: String?,
    val options: Map<String, TtsOptionValue>,
    val credentialsConfigured: Boolean,
    val enabled: Boolean,
    val order: Int,
    val availability: String,
    val mine: Boolean,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceSpeechService? {
            val id = (obj.opt("id") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val name = (obj.opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val provider = (obj.opt("provider") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (obj.opt("mine") !is Boolean) return null
            return InstanceSpeechService(
                id = id,
                name = name,
                provider = provider,
                baseUrl = if (obj.isNull("baseUrl")) null else obj.optString("baseUrl").ifBlank { null },
                model = if (obj.isNull("model")) null else obj.optString("model").ifBlank { null },
                defaultVoice = if (obj.isNull("defaultVoice")) null else obj.optString("defaultVoice").ifBlank { null },
                options = TtsOptionValue.mapFromJson(obj.optJSONObject("options")),
                credentialsConfigured = obj.optBoolean("credentialsConfigured", false),
                enabled = obj.optBoolean("enabled", true),
                order = obj.optInt("order", 0),
                availability = obj.optString("availability", "user"),
                mine = obj.optBoolean("mine", false),
            )
        }

        fun listFromJson(array: JSONArray?): List<InstanceSpeechService> {
            if (array == null) return emptyList()
            val out = ArrayList<InstanceSpeechService>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let(::fromJson)?.let(out::add)
            }
            return out
        }
    }
}

data class InstanceSpeechServiceDraft(
    val name: String,
    val provider: String,
    val baseUrl: String?,
    val model: String?,
    val defaultVoice: String?,
    val options: Map<String, TtsOptionValue>,
    val secrets: Map<String, String>?,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("provider", provider)
        if (!baseUrl.isNullOrBlank()) put("baseUrl", baseUrl) else put("baseUrl", JSONObject.NULL)
        if (!model.isNullOrBlank()) put("model", model) else put("model", JSONObject.NULL)
        if (!defaultVoice.isNullOrBlank()) put("defaultVoice", defaultVoice) else put("defaultVoice", JSONObject.NULL)
        put("options", TtsOptionValue.mapToJson(options))
        if (!secrets.isNullOrEmpty()) {
            put("secrets", JSONObject(secrets))
        }
    }
}

data class InstanceSpeechVoice(
    val id: String,
    val name: String,
    val lang: String = "",
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceSpeechVoice? {
            val id = obj.optString("id").trim().ifEmpty { return null }
            val name = obj.optString("name").trim().ifEmpty { id }
            return InstanceSpeechVoice(
                id = id,
                name = name,
                lang = obj.optString("lang", ""),
            )
        }

        fun listFromJson(array: JSONArray?): List<InstanceSpeechVoice> {
            if (array == null) return emptyList()
            val out = ArrayList<InstanceSpeechVoice>(array.length())
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let(::fromJson)?.let(out::add)
            }
            return out
        }
    }
}

data class InstanceTtsDeviceCredential(
    val serviceId: String,
    val provider: String,
    val baseUrl: String?,
    val model: String?,
    val defaultVoice: String?,
    val options: Map<String, TtsOptionValue>,
    val secrets: Map<String, String>,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceTtsDeviceCredential? {
            val serviceId = obj.optString("serviceId").trim().ifEmpty { return null }
            val provider = obj.optString("provider").trim().ifEmpty { return null }
            val secretsObj = obj.optJSONObject("secrets")
            val secrets = LinkedHashMap<String, String>()
            if (secretsObj != null) {
                val keys = secretsObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = secretsObj.optString(key).trim()
                    if (value.isNotEmpty()) secrets[key] = value
                }
            }
            return InstanceTtsDeviceCredential(
                serviceId = serviceId,
                provider = provider,
                baseUrl = if (obj.isNull("baseUrl")) null else obj.optString("baseUrl").ifBlank { null },
                model = if (obj.isNull("model")) null else obj.optString("model").ifBlank { null },
                defaultVoice = if (obj.isNull("defaultVoice")) null else obj.optString("defaultVoice").ifBlank { null },
                options = TtsOptionValue.mapFromJson(obj.optJSONObject("options")),
                secrets = secrets,
            )
        }
    }
}

data class SpeechWordBoundary(
    val offset: Double,
    val duration: Double,
    val text: String,
) {
    companion object {
        fun listFromJson(array: JSONArray?): List<SpeechWordBoundary> {
            if (array == null) return emptyList()
            val out = ArrayList<SpeechWordBoundary>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val text = item.optString("text")
                if (text.isEmpty()) continue
                out.add(
                    SpeechWordBoundary(
                        offset = item.optDouble("offset", 0.0),
                        duration = item.optDouble("duration", 0.0),
                        text = text,
                    ),
                )
            }
            return out
        }
    }
}

class InstanceSpeechAudio(
    val data: ByteArray,
    val boundaries: List<SpeechWordBoundary> = emptyList(),
)

data class DeviceTtsService(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val provider: String,
    val baseUrl: String? = null,
    val model: String? = null,
    val defaultVoice: String? = null,
    val options: Map<String, TtsOptionValue> = emptyMap(),
    val enabled: Boolean = true,
    val remoteId: String? = null,
    val accountScope: String? = null,
) {
    val canonicalProvider: String
        get() = TtsProviderPreset.canonicalProvider(provider)

    /** Binds stored credentials to the target endpoint and region (matches iOS `DeviceTTSService.destination`). */
    val destination: String
        get() {
            val region = options["region"]?.stringValue.orEmpty()
            return sha256Hex(
                listOf(remoteId ?: id, canonicalProvider, baseUrl.orEmpty(), region).joinToString("\n"),
            )
        }

    fun validate(secrets: Map<String, String>?, requireSecrets: Boolean) {
        if (name.trim().isEmpty()) {
            throw DeviceTtsException.InvalidConfiguration(R.string.speech_name_required)
        }
        val base = baseUrl?.trim().orEmpty()
        if (base.isNotEmpty()) {
            val uri = runCatching { URI(base) }.getOrNull()
            val scheme = uri?.scheme?.lowercase()
            if (uri == null || uri.host.isNullOrBlank() || !uri.userInfo.isNullOrEmpty() || (scheme != "http" && scheme != "https")) {
                throw DeviceTtsException.InvalidConfiguration(R.string.speech_invalid_url)
            }
        }
        if (canonicalProvider == "azure") {
            val region = options["region"]?.stringValue?.trim().orEmpty()
            if (region.isEmpty()) {
                throw DeviceTtsException.InvalidConfiguration(R.string.speech_region_required)
            }
        }
        if (TtsProviderPreset.requiresModel(canonicalProvider)) {
            if (model?.trim().isNullOrEmpty()) {
                throw DeviceTtsException.InvalidConfiguration(R.string.speech_model_required)
            }
        }
        if (requireSecrets) {
            val provided = secrets.orEmpty()
            for (key in TtsProviderPreset.requiredSecretKeys(canonicalProvider)) {
                if (provided[key]?.trim().isNullOrEmpty()) {
                    throw DeviceTtsException.InvalidConfiguration(R.string.speech_keys_required)
                }
            }
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("provider", provider)
        if (!baseUrl.isNullOrBlank()) put("baseUrl", baseUrl)
        if (!model.isNullOrBlank()) put("model", model)
        if (!defaultVoice.isNullOrBlank()) put("defaultVoice", defaultVoice)
        put("options", TtsOptionValue.mapToJson(options))
        put("enabled", enabled)
        if (!remoteId.isNullOrBlank()) put("remoteId", remoteId)
        if (!accountScope.isNullOrBlank()) put("accountScope", accountScope)
    }

    companion object {
        fun fromJson(obj: JSONObject): DeviceTtsService? {
            val id = obj.optString("id").trim().ifEmpty { return null }
            val name = obj.optString("name").trim().ifEmpty { return null }
            val provider = obj.optString("provider").trim().ifEmpty { return null }
            return DeviceTtsService(
                id = id,
                name = name,
                provider = provider,
                baseUrl = if (obj.isNull("baseUrl")) null else obj.optString("baseUrl").ifBlank { null },
                model = if (obj.isNull("model")) null else obj.optString("model").ifBlank { null },
                defaultVoice = if (obj.isNull("defaultVoice")) null else obj.optString("defaultVoice").ifBlank { null },
                options = TtsOptionValue.mapFromJson(obj.optJSONObject("options")),
                enabled = obj.optBoolean("enabled", true),
                remoteId = if (obj.isNull("remoteId")) null else obj.optString("remoteId").ifBlank { null },
                accountScope = if (obj.isNull("accountScope")) null else obj.optString("accountScope").ifBlank { null },
            )
        }
    }
}

sealed class DeviceTtsException(val stringId: Int?, message: String? = null) : Exception(message) {
    class InvalidConfiguration(stringId: Int) : DeviceTtsException(stringId)
    class MissingCredentials : DeviceTtsException(R.string.speech_missing_keys)
    class ProviderFailed(message: String) : DeviceTtsException(null, message)
    class InvalidAudio : DeviceTtsException(R.string.speech_invalid_audio)
}

fun Throwable.speechMessage(context: android.content.Context, fallback: Int): String =
    (this as? DeviceTtsException)?.stringId?.let { context.getString(it) }
        ?: message?.takeIf { it.isNotBlank() } ?: context.getString(fallback)
