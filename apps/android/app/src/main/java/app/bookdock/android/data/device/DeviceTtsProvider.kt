package app.bookdock.android.data.device

import app.bookdock.android.model.DeviceTtsException
import app.bookdock.android.model.DeviceTtsService
import app.bookdock.android.model.InstanceSpeechAudio
import app.bookdock.android.model.InstanceSpeechVoice
import app.bookdock.android.model.SpeechWordBoundary
import app.bookdock.android.model.TtsProviderPreset
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

/**
 * Abstraction over Edge TTS frame coding so unit tests can run without WebView.
 * Backed by [NativeDomainBridge] in production (reuses `packages/shared/src/edge-speech-codec.ts`).
 */
interface EdgeSpeechCodec {
    suspend fun edgeConfiguration(): JSONObject
    suspend fun edgeSpeechFrames(text: String, voice: String, rate: Double, connectionId: String, dateIso: String): JSONObject
    suspend fun parseEdgeTextFrame(message: String): JSONObject
    suspend fun edgeBinaryBodyStart(first: Int, second: Int, length: Int): Int?
    suspend fun edgeFramePath(header: String): String?
    suspend fun parseEdgeWordBoundaries(body: String): JSONArray
}

class NativeDomainEdgeSpeechCodec(
    private val bridge: NativeDomainBridge,
) : EdgeSpeechCodec {
    override suspend fun edgeConfiguration(): JSONObject = bridge.edgeConfiguration()
    override suspend fun edgeSpeechFrames(
        text: String,
        voice: String,
        rate: Double,
        connectionId: String,
        dateIso: String,
    ): JSONObject = bridge.edgeSpeechFrames(text, voice, rate, connectionId, dateIso)

    override suspend fun parseEdgeTextFrame(message: String): JSONObject = bridge.parseEdgeTextFrame(message)
    override suspend fun edgeBinaryBodyStart(first: Int, second: Int, length: Int): Int? =
        bridge.edgeBinaryBodyStart(first, second, length)

    override suspend fun edgeFramePath(header: String): String? = bridge.edgeFramePath(header)
    override suspend fun parseEdgeWordBoundaries(body: String): JSONArray = bridge.parseEdgeWordBoundaries(body)
}

private sealed interface EdgeEvent {
    data class Text(val message: String) : EdgeEvent
    data class Binary(val bytes: ByteArray) : EdgeEvent
    data object Closed : EdgeEvent
    data class Failure(val error: Throwable) : EdgeEvent
}

/**
 * Direct device-side TTS provider mirroring iOS `DeviceTTSProvider.swift`.
 * Supports 7 third-party providers plus native Edge TTS over WebSocket.
 */
class DeviceTtsProvider(
    private val secretStore: SecretBlobStore,
    private val edgeCodec: EdgeSpeechCodec?,
    private val client: OkHttpClient = defaultClient(),
) {
    // MARK: - Credentials bound to service destination

    fun hasCredentials(service: DeviceTtsService): Boolean {
        val secrets = runCatching { loadSecrets(service) }.getOrNull() ?: return false
        return TtsProviderPreset.requiredSecretKeys(service.canonicalProvider).all { key ->
            !secrets[key]?.trim().isNullOrEmpty()
        }
    }

    fun loadSecrets(service: DeviceTtsService): Map<String, String> {
        val raw = secretStore.read(CREDENTIAL_SCOPE, service.id) ?: return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: throw DeviceTtsException.MissingCredentials()
        val destination = obj.optString("destination", "")
        if (destination != service.destination) {
            throw DeviceTtsException.MissingCredentials()
        }
        val secretsObj = obj.optJSONObject("secrets") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = secretsObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = secretsObj.optString(key, "").trim()
            if (value.isNotEmpty()) out[key] = value
        }
        return out
    }

    fun saveSecrets(secrets: Map<String, String>, service: DeviceTtsService) {
        val filtered = LinkedHashMap<String, String>()
        secrets.forEach { (key, value) ->
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) filtered[key] = trimmed
        }
        if (filtered.isEmpty()) {
            secretStore.clear(CREDENTIAL_SCOPE, service.id)
            return
        }
        val envelope = JSONObject()
            .put("destination", service.destination)
            .put("secrets", JSONObject(filtered))
        secretStore.save(CREDENTIAL_SCOPE, service.id, envelope.toString())
    }

    fun deleteSecrets(id: String) {
        secretStore.clear(CREDENTIAL_SCOPE, id)
    }

    // MARK: - Voices

    suspend fun listVoices(
        service: DeviceTtsService,
        secrets: Map<String, String>,
    ): List<InstanceSpeechVoice> = when (service.canonicalProvider) {
        "azure" -> listAzureVoices(service, secrets)
        "minimax" -> listMinimaxVoices(service, secrets)
        else -> TtsProviderPreset.staticVoices(service.canonicalProvider)
    }

    private suspend fun listAzureVoices(
        service: DeviceTtsService,
        secrets: Map<String, String>,
    ): List<InstanceSpeechVoice> {
        val region = service.options["region"]?.stringValue?.trim().orEmpty()
        val apiKey = secrets["apiKey"]?.trim().orEmpty()
        if (region.isEmpty() || apiKey.isEmpty()) return emptyList()
        val base = service.baseUrl?.trim().orEmpty()
        val url = if (base.isNotEmpty()) {
            base.replace(Regex("/cognitiveservices/v1$", RegexOption.IGNORE_CASE), "/cognitiveservices/voices/list")
        } else {
            "https://$region.tts.speech.microsoft.com/cognitiveservices/voices/list"
        }
        val request = Request.Builder()
            .url(validUrl(url))
            .get()
            .header("Ocp-Apim-Subscription-Key", apiKey)
            .build()
        val bytes = executeForBytes(request, "Azure")
        val array = runCatching { JSONArray(String(bytes, StandardCharsets.UTF_8)) }.getOrNull() ?: return emptyList()
        val out = ArrayList<InstanceSpeechVoice>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("ShortName").trim().ifEmpty { continue }
            val name = item.optString("LocalName").ifBlank { item.optString("Name").ifBlank { id } }
            val lang = item.optString("Locale", "")
            out.add(InstanceSpeechVoice(id = id, name = name, lang = lang))
        }
        return out
    }

    private suspend fun listMinimaxVoices(
        service: DeviceTtsService,
        secrets: Map<String, String>,
    ): List<InstanceSpeechVoice> {
        val apiKey = secrets["apiKey"]?.trim().orEmpty()
        if (apiKey.isEmpty()) return emptyList()
        val base = resolvedBaseUrl(service) ?: "https://api.minimaxi.com"
        val url = joinUrl(base, "/v1/get_voice")
        val body = JSONObject().put("voice_type", "all").toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url(validUrl(url))
            .post(body)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .build()
        val bytes = executeForBytes(request, "MiniMax")
        val root = runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrNull() ?: return emptyList()
        val array = root.optJSONArray("system_voice") ?: return emptyList()
        val out = ArrayList<InstanceSpeechVoice>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("voice_id").trim().ifEmpty { continue }
            val name = item.optString("voice_name").ifBlank { id }
            out.add(InstanceSpeechVoice(id = id, name = name, lang = ""))
        }
        return out
    }

    // MARK: - Synthesis (7 Providers)

    suspend fun synthesize(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
        rate: Double,
    ): InstanceSpeechAudio {
        val audio = when (service.canonicalProvider) {
            "openai" -> synthesizeOpenAi(service, secrets, text, voice, rate)
            "azure" -> synthesizeAzure(service, secrets, text, voice, rate)
            "aliyun" -> synthesizeAliyun(service, secrets, text, voice, rate)
            "dashscope" -> synthesizeDashscope(service, secrets, text, voice)
            "minimax" -> synthesizeMinimax(service, secrets, text, voice, rate)
            "mimo" -> synthesizeMimo(service, secrets, text, voice)
            "volcengine" -> synthesizeVolcengine(service, secrets, text, voice, rate)
            else -> throw DeviceTtsException.ProviderFailed("Unsupported TTS provider: ${service.provider}")
        }
        if (audio.isEmpty() || audio.size > MAX_AUDIO_BYTES) {
            throw DeviceTtsException.InvalidAudio()
        }
        return InstanceSpeechAudio(data = audio, boundaries = emptyList())
    }

    private suspend fun synthesizeOpenAi(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
        rate: Double,
    ): ByteArray {
        val base = resolvedBaseUrl(service) ?: throw DeviceTtsException.MissingCredentials()
        val model = trimmedNonEmpty(service.model) ?: throw DeviceTtsException.MissingCredentials()
        val apiKey = trimmedNonEmpty(secrets["apiKey"]) ?: throw DeviceTtsException.MissingCredentials()
        val body = JSONObject()
            .put("model", model)
            .put("input", text)
            .put("voice", trimmedNonEmpty(voice) ?: trimmedNonEmpty(service.defaultVoice) ?: "alloy")
            .put("response_format", "mp3")
            .put("speed", rate)
        trimmedNonEmpty(service.options["instructions"]?.stringValue)?.let {
            body.put("instructions", it)
        }
        val request = Request.Builder()
            .url(validUrl(joinUrl(base, "/audio/speech")))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .build()
        return executeForBytes(request, "OpenAI")
    }

    private suspend fun synthesizeAzure(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
        rate: Double,
    ): ByteArray {
        val region = trimmedNonEmpty(service.options["region"]?.stringValue) ?: throw DeviceTtsException.MissingCredentials()
        val apiKey = trimmedNonEmpty(secrets["apiKey"]) ?: throw DeviceTtsException.MissingCredentials()
        val url = trimmedNonEmpty(service.baseUrl) ?: "https://$region.tts.speech.microsoft.com/cognitiveservices/v1"
        val selectedVoice = trimmedNonEmpty(voice) ?: trimmedNonEmpty(service.defaultVoice) ?: "zh-CN-XiaoxiaoNeural"
        val ssml = "<speak version=\"1.0\" xml:lang=\"zh-CN\"><voice name=\"${xmlEscape(selectedVoice)}\"><prosody rate=\"${ratePercent(rate)}\">${xmlEscape(text)}</prosody></voice></speak>"
        val request = Request.Builder()
            .url(validUrl(url))
            .post(ssml.toByteArray(StandardCharsets.UTF_8).toRequestBody(SSML_MEDIA_TYPE))
            .header("Ocp-Apim-Subscription-Key", apiKey)
            .header("Content-Type", "application/ssml+xml")
            .header("X-Microsoft-OutputFormat", "audio-24khz-48kbitrate-mono-mp3")
            .header("User-Agent", "Bookdock")
            .build()
        return executeForBytes(request, "Azure")
    }

    private suspend fun aliyunToken(accessKeyId: String, accessKeySecret: String): String {
        val timestamp = ALIYUN_ISO_FORMATTER.format(Instant.now())
        val params = sortedMapOf(
            "AccessKeyId" to accessKeyId,
            "Action" to "CreateToken",
            "Format" to "JSON",
            "RegionId" to "cn-shanghai",
            "SignatureMethod" to "HMAC-SHA1",
            "SignatureNonce" to UUID.randomUUID().toString().lowercase(Locale.ROOT),
            "SignatureVersion" to "1.0",
            "Timestamp" to timestamp,
            "Version" to "2019-02-28",
        )
        val query = params.entries.joinToString("&") { (k, v) -> "${percentEncode(k)}=${percentEncode(v)}" }
        val stringToSign = "GET&%2F&${percentEncode(query)}"
        val mac = Mac.getInstance("HmacSHA1").apply {
            init(SecretKeySpec("$accessKeySecret&".toByteArray(StandardCharsets.UTF_8), "HmacSHA1"))
        }
        val signature = Base64.getEncoder().encodeToString(mac.doFinal(stringToSign.toByteArray(StandardCharsets.UTF_8)))
        val url = "https://nls-meta.cn-shanghai.aliyuncs.com/?Signature=${percentEncode(signature)}&$query"
        val request = Request.Builder()
            .url(validUrl(url))
            .get()
            .header("Accept", "application/json")
            .build()
        val bytes = executeForBytes(request, "Aliyun Token")
        val root = runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrNull()
        val token = root?.optJSONObject("Token")?.optString("Id").orEmpty()
        if (token.isEmpty()) {
            throw DeviceTtsException.ProviderFailed("Aliyun token response is invalid")
        }
        return token
    }

    private suspend fun synthesizeAliyun(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
        rate: Double,
    ): ByteArray {
        val appKey = trimmedNonEmpty(secrets["appKey"]) ?: throw DeviceTtsException.MissingCredentials()
        val accessKeyId = trimmedNonEmpty(secrets["accessKeyId"]) ?: throw DeviceTtsException.MissingCredentials()
        val accessKeySecret = trimmedNonEmpty(secrets["accessKeySecret"]) ?: throw DeviceTtsException.MissingCredentials()
        val token = aliyunToken(accessKeyId, accessKeySecret)
        val url = resolvedBaseUrl(service) ?: "https://nls-gateway.aliyuncs.com/stream/v1/tts"
        val speechRate = (((rate - 1.0) * 500.0).roundToInt()).coerceIn(-500, 500)
        val body = JSONObject()
            .put("appkey", appKey)
            .put("token", token)
            .put("text", text)
            .put("format", "mp3")
            .put("sample_rate", 16000)
            .put("voice", trimmedNonEmpty(voice) ?: trimmedNonEmpty(service.defaultVoice) ?: "xiaoyun")
            .put("speech_rate", speechRate)
            .put("pitch_rate", 0)
        val request = Request.Builder()
            .url(validUrl(url))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .build()
        return executeForBytes(request, "Aliyun")
    }

    private suspend fun synthesizeDashscope(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
    ): ByteArray {
        val model = trimmedNonEmpty(service.model) ?: throw DeviceTtsException.MissingCredentials()
        val apiKey = trimmedNonEmpty(secrets["apiKey"]) ?: throw DeviceTtsException.MissingCredentials()
        val base = resolvedBaseUrl(service) ?: "https://dashscope.aliyuncs.com"
        val url = joinUrl(base, "/api/v1/services/aigc/multimodal-generation/generation")
        val body = JSONObject()
            .put("model", model)
            .put(
                "input",
                JSONObject()
                    .put("text", text)
                    .put("voice", trimmedNonEmpty(voice) ?: trimmedNonEmpty(service.defaultVoice) ?: "Cherry"),
            )
        val request = Request.Builder()
            .url(validUrl(url))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("X-DashScope-SSE", "enable")
            .build()
        val raw = String(executeForBytes(request, "DashScope"), StandardCharsets.UTF_8)
        val pcm = ByteArrayOutputStream()
        for (line in raw.lineSequence()) {
            val trimmed = (if (line.startsWith("data:")) line.drop(5) else line).trim()
            if (trimmed.isEmpty() || trimmed == "[DONE]") continue
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
            val encoded = obj.optJSONObject("output")?.optJSONObject("audio")?.optString("data").orEmpty()
            if (encoded.isEmpty()) continue
            val chunk = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: continue
            pcm.write(chunk)
        }
        val pcmBytes = pcm.toByteArray()
        if (pcmBytes.isEmpty()) throw DeviceTtsException.InvalidAudio()
        return pcmToWav(pcmBytes, sampleRate = 24_000)
    }

    private suspend fun synthesizeMinimax(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
        rate: Double,
    ): ByteArray {
        val model = trimmedNonEmpty(service.model) ?: throw DeviceTtsException.MissingCredentials()
        val apiKey = trimmedNonEmpty(secrets["apiKey"]) ?: throw DeviceTtsException.MissingCredentials()
        val base = resolvedBaseUrl(service) ?: "https://api.minimaxi.com"
        val url = joinUrl(base, "/v1/t2a_v2")
        val body = JSONObject()
            .put("model", model)
            .put("text", text)
            .put("stream", false)
            .put(
                "voice_setting",
                JSONObject()
                    .put("voice_id", trimmedNonEmpty(voice) ?: trimmedNonEmpty(service.defaultVoice) ?: "Chinese (Mandarin)_Male_Announcer")
                    .put("speed", rate.coerceIn(0.5, 2.0))
                    .put("vol", 1)
                    .put("pitch", 0),
            )
            .put(
                "audio_setting",
                JSONObject()
                    .put("sample_rate", 32_000)
                    .put("format", "mp3"),
            )
        val request = Request.Builder()
            .url(validUrl(url))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .build()
        val bytes = executeForBytes(request, "MiniMax")
        val root = runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrNull()
            ?: throw DeviceTtsException.InvalidAudio()
        val encoded = root.optJSONObject("data")?.optString("audio")?.ifEmpty { null }
            ?: root.optString("audio").ifEmpty { null }
            ?: throw DeviceTtsException.InvalidAudio()
        decodeHex(encoded)?.let { if (it.isNotEmpty()) return it }
        val decoded = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
            ?: throw DeviceTtsException.InvalidAudio()
        if (decoded.isEmpty()) throw DeviceTtsException.InvalidAudio()
        return decoded
    }

    private suspend fun synthesizeMimo(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
    ): ByteArray {
        val model = trimmedNonEmpty(service.model) ?: throw DeviceTtsException.MissingCredentials()
        val apiKey = trimmedNonEmpty(secrets["apiKey"]) ?: throw DeviceTtsException.MissingCredentials()
        val base = resolvedBaseUrl(service) ?: "https://api.xiaomimimo.com/v1"
        val url = joinUrl(base, "/chat/completions")
        val body = JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(JSONObject().put("role", "assistant").put("content", text)))
            .put(
                "audio",
                JSONObject()
                    .put("format", "wav")
                    .put("voice", trimmedNonEmpty(voice) ?: trimmedNonEmpty(service.defaultVoice) ?: "冰糖"),
            )
        val request = Request.Builder()
            .url(validUrl(url))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("api-key", apiKey)
            .header("Content-Type", "application/json")
            .build()
        val bytes = executeForBytes(request, "MiMo")
        val root = runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrNull()
            ?: throw DeviceTtsException.InvalidAudio()
        root.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() }?.let {
            throw DeviceTtsException.ProviderFailed(it)
        }
        val encoded = root.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optJSONObject("audio")
            ?.optString("data")
            .orEmpty()
        if (encoded.isEmpty()) throw DeviceTtsException.InvalidAudio()
        val wav = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
            ?: throw DeviceTtsException.InvalidAudio()
        if (wav.isEmpty()) throw DeviceTtsException.InvalidAudio()
        return wav
    }

    private suspend fun synthesizeVolcengine(
        service: DeviceTtsService,
        secrets: Map<String, String>,
        text: String,
        voice: String?,
        rate: Double,
    ): ByteArray {
        val apiKey = trimmedNonEmpty(secrets["apiKey"]) ?: throw DeviceTtsException.MissingCredentials()
        val url = resolvedBaseUrl(service) ?: "https://openspeech.bytedance.com/api/v3/tts/unidirectional"
        val resourceId = trimmedNonEmpty(service.options["resourceId"]?.stringValue) ?: "seed-tts-2.0"
        val body = JSONObject().put(
            "req_params",
            JSONObject()
                .put("text", text)
                .put("speaker", trimmedNonEmpty(voice) ?: trimmedNonEmpty(service.defaultVoice) ?: "zh_male_ruyaqingnian_uranus_bigtts")
                .put(
                    "audio_params",
                    JSONObject()
                        .put("format", "pcm")
                        .put("sample_rate", 24_000)
                        .put("speech_rate", (rate * 100.0).roundToInt()),
                ),
        )
        val request = Request.Builder()
            .url(validUrl(url))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")
            .header("X-Api-Key", apiKey)
            .header("X-Api-Resource-Id", resourceId)
            .header("X-Api-Request-Id", UUID.randomUUID().toString().lowercase(Locale.ROOT))
            .build()
        val raw = String(executeForBytes(request, "Volcengine"), StandardCharsets.UTF_8)
        val pcm = ByteArrayOutputStream()
        var completed = false
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val event = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
            val code = event.optInt("code", -1)
            if (code == 20_000_000) {
                completed = true
                break
            }
            if (code != 0) {
                val message = event.optString("message").ifBlank { "Volcengine error $code" }
                throw DeviceTtsException.ProviderFailed(message)
            }
            val encoded = event.optString("data")
            if (encoded.isNotEmpty()) {
                val chunk = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: continue
                pcm.write(chunk)
            }
        }
        val pcmBytes = pcm.toByteArray()
        if (!completed || pcmBytes.isEmpty()) throw DeviceTtsException.InvalidAudio()
        return pcmToWav(pcmBytes, sampleRate = 24_000)
    }

    // MARK: - Native Edge TTS (WebSocket)

    suspend fun synthesizeEdge(
        text: String,
        voice: String?,
        rate: Double,
    ): InstanceSpeechAudio = withContext(Dispatchers.IO) {
        val codec = edgeCodec ?: throw DeviceTtsException.ProviderFailed("Edge TTS codec unavailable")
        val config = codec.edgeConfiguration()
        val baseUrl = config.optString("url")
        val version = config.optString("version")
        val major = config.optString("major")
        val defaultVoice = config.optString("voice")
        val selectedVoice = trimmedNonEmpty(voice) ?: defaultVoice
        val clampedRate = rate.coerceIn(0.5, 2.0)
        val connectionId = UUID.randomUUID().toString().replace("-", "").lowercase(Locale.ROOT)
        val gec = generateEdgeSecMsGec()
        val separator = if (baseUrl.contains('?')) "&" else "?"
        val wsUrl = "$baseUrl${separator}ConnectionId=$connectionId&TrustedClientToken=$EDGE_API_TOKEN&Sec-MS-GEC=$gec&Sec-MS-GEC-Version=2-$version"
        val muid = UUID.randomUUID().toString().replace("-", "").uppercase(Locale.ROOT)
        val request = Request.Builder()
            .url(wsUrl)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cache-Control", "no-cache")
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("Pragma", "no-cache")
            .header("Cookie", "muid=$muid;")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36 Edg/$major.0.0.0",
            )
            .build()

        val dateIso = Instant.now().toString()
        val frames = codec.edgeSpeechFrames(text, selectedVoice, clampedRate, connectionId, dateIso)
        val configFrame = frames.optString("config")
        val contentFrame = frames.optString("content")

        // Collect raw frames on the WebSocket callback thread, then decode with the offscreen JS codec sequentially.
        val queue = kotlinx.coroutines.channels.Channel<EdgeEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        var socket: WebSocket? = null
        socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(configFrame)
                    webSocket.send(contentFrame)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    queue.trySend(EdgeEvent.Text(text))
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    queue.trySend(EdgeEvent.Binary(bytes.toByteArray()))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    queue.trySend(EdgeEvent.Closed)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    queue.trySend(EdgeEvent.Failure(t))
                }
            },
        )
        try {
            val audio = ByteArrayOutputStream()
            val boundaries = ArrayList<SpeechWordBoundary>()
            while (true) {
                when (val event = queue.receive()) {
                    is EdgeEvent.Text -> {
                        val parsed = codec.parseEdgeTextFrame(event.message)
                        val path = if (parsed.isNull("path")) null else parsed.optString("path").ifEmpty { null }
                        val body = parsed.optString("body", "")
                        if (path == "audio.metadata") {
                            boundaries.addAll(SpeechWordBoundary.listFromJson(codec.parseEdgeWordBoundaries(body)))
                        } else if (path == "turn.end") {
                            val bytes = audio.toByteArray()
                            if (bytes.isEmpty()) throw DeviceTtsException.InvalidAudio()
                            return@withContext InstanceSpeechAudio(bytes, boundaries)
                        }
                    }
                    is EdgeEvent.Binary -> {
                        val data = event.bytes
                        if (data.size < 2) continue
                        val first = data[0].toInt() and 0xFF
                        val second = data[1].toInt() and 0xFF
                        val bodyStart = codec.edgeBinaryBodyStart(first, second, data.size)
                            ?: throw DeviceTtsException.InvalidAudio()
                        val header = String(data, 2, bodyStart - 2, StandardCharsets.UTF_8)
                        val path = codec.edgeFramePath(header)
                        val bodySize = data.size - bodyStart
                        if (path == "audio" && bodySize > 0) {
                            if (audio.size() + bodySize > MAX_AUDIO_BYTES) {
                                throw DeviceTtsException.InvalidAudio()
                            }
                            audio.write(data, bodyStart, bodySize)
                        } else if (path == "audio.metadata" && bodySize > 0) {
                            val metaBody = String(data, bodyStart, bodySize, StandardCharsets.UTF_8)
                            boundaries.addAll(SpeechWordBoundary.listFromJson(codec.parseEdgeWordBoundaries(metaBody)))
                        }
                    }
                    is EdgeEvent.Closed -> throw DeviceTtsException.InvalidAudio()
                    is EdgeEvent.Failure -> throw DeviceTtsException.ProviderFailed(
                        event.error.message ?: "Edge TTS connection failed",
                    )
                }
            }
            @Suppress("UNREACHABLE_CODE")
            throw DeviceTtsException.InvalidAudio()
        } finally {
            queue.close()
            socket.close(1000, null)
            socket.cancel()
        }
    }

    // MARK: - HTTP helper

    private suspend fun executeForBytes(request: Request, providerName: String): ByteArray =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(
                                DeviceTtsException.ProviderFailed(e.message ?: "$providerName request failed"),
                            )
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { res ->
                            if (!res.isSuccessful) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(
                                        DeviceTtsException.ProviderFailed("$providerName returned HTTP ${res.code}"),
                                    )
                                }
                                return
                            }
                            val body = res.body
                            if (body == null) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(DeviceTtsException.InvalidAudio())
                                }
                                return
                            }
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            try {
                                body.byteStream().use { input ->
                                    while (true) {
                                        val read = input.read(buf)
                                        if (read == -1) break
                                        if (out.size() + read > MAX_AUDIO_BYTES) {
                                            throw DeviceTtsException.InvalidAudio()
                                        }
                                        out.write(buf, 0, read)
                                    }
                                }
                                if (continuation.isActive) {
                                    continuation.resume(out.toByteArray())
                                }
                            } catch (e: Exception) {
                                if (continuation.isActive) {
                                    continuation.resumeWithException(
                                        if (e is DeviceTtsException) e else DeviceTtsException.ProviderFailed(
                                            e.message ?: "$providerName read failed",
                                        ),
                                    )
                                }
                            }
                        }
                    }
                },
            )
        }

    // MARK: - Helpers

    private fun validUrl(raw: String): String {
        val uri = runCatching { java.net.URI(raw) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.ROOT)
        if (uri == null || uri.host.isNullOrBlank() || (scheme != "http" && scheme != "https")) {
            throw DeviceTtsException.InvalidConfiguration(app.bookdock.android.R.string.speech_invalid_url)
        }
        return raw
    }

    private fun resolvedBaseUrl(service: DeviceTtsService): String? =
        trimmedNonEmpty(service.baseUrl) ?: TtsProviderPreset.preset(service.canonicalProvider)?.defaultBaseUrl

    private fun trimmedNonEmpty(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

    private fun joinUrl(base: String, suffix: String): String {
        val normalized = base.replace(Regex("/+$"), "")
        return if (normalized.endsWith(suffix, ignoreCase = true)) normalized else "$normalized$suffix"
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun ratePercent(rate: Double): String {
        val delta = ((rate - 1.0) * 100.0).roundToInt()
        return if (delta >= 0) "+$delta%" else "$delta%"
    }

    private fun percentEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")

    companion object {
        const val CREDENTIAL_SCOPE = "tts_device"
        const val MAX_AUDIO_BYTES = 10 * 1024 * 1024
        private const val EDGE_API_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        private const val EDGE_GEC_EPOCH_OFFSET_SECONDS = 11_644_473_600.0
        private const val EDGE_GEC_SALT = "Copyright (C) Microsoft Corporation. All rights reserved."
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SSML_MEDIA_TYPE = "application/ssml+xml; charset=utf-8".toMediaType()
        private val ALIYUN_ISO_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).withZone(ZoneOffset.UTC)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()

        internal fun pcmToWav(pcm: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(StandardCharsets.US_ASCII))
            header.putInt(36 + pcm.size)
            header.put("WAVE".toByteArray(StandardCharsets.US_ASCII))
            header.put("fmt ".toByteArray(StandardCharsets.US_ASCII))
            header.putInt(16)
            header.putShort(1)
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(sampleRate * channels * 2)
            header.putShort((channels * 2).toShort())
            header.putShort(16)
            header.put("data".toByteArray(StandardCharsets.US_ASCII))
            header.putInt(pcm.size)
            return ByteArray(44 + pcm.size).also { out ->
                System.arraycopy(header.array(), 0, out, 0, 44)
                System.arraycopy(pcm, 0, out, 44, pcm.size)
            }
        }

        internal fun decodeHex(value: String): ByteArray? {
            if (value.isEmpty() || value.length % 2 != 0) return null
            val out = ByteArray(value.length / 2)
            for (i in out.indices) {
                val hi = Character.digit(value[i * 2], 16)
                val lo = Character.digit(value[i * 2 + 1], 16)
                if (hi == -1 || lo == -1) return null
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }

        internal fun generateEdgeSecMsGec(unixTimestampSeconds: Double = System.currentTimeMillis() / 1000.0): String {
            var seconds = unixTimestampSeconds + EDGE_GEC_EPOCH_OFFSET_SECONDS
            seconds -= seconds % 300.0
            val ticks = String.format(Locale.US, "%.0f", seconds * 10_000_000.0)
            val input = "$ticks$EDGE_API_TOKEN".toByteArray(StandardCharsets.UTF_8)
            val sha = MessageDigest.getInstance("SHA-256")
            sha.update(EDGE_GEC_SALT.toByteArray(StandardCharsets.UTF_8))
            sha.update(input)
            val digest = sha.digest()
            val cs64 = cs64Digest(input, digest)
            return "${toUpperHex(cs64)}-${toUpperHex(digest)}"
        }

        private fun cs64Digest(input: ByteArray, digest: ByteArray): ByteArray {
            val coefficients = arrayOf(
                0xe82e91b1u to 0xb32700d0u, 0x44de24c6u to 0x88dff51du, 0x3beb65bcu to 0x29514038u, 0xc89c5933u to 0xb328cbdfu,
                0x8d1ec211u to 0xd405b4d5u, 0x314ef5d5u to 0x26e55f3cu, 0xe92491b1u to 0x607801c6u, 0xf0a5b9d5u to 0x82b2c1fbu,
                0x06064cf3u to 0xfa51a3dau, 0xda79fa60u to 0x207cc464u, 0xbed20560u to 0x3c3c74f3u, 0x89f9c9f8u to 0xd2d14b61u,
                0x35fa38c6u to 0xbb04a2c1u, 0xcb49e3c6u to 0xc5626167u,
            )

            fun rot16(value: UInt): UInt = (value shl 16) or (value shr 16)
            fun u32(b: Byte): UInt = (b.toInt() and 0xFF).toUInt()

            val keyA = (u32(digest[0]) or (u32(digest[1]) shl 8) or (u32(digest[2]) shl 16) or (u32(digest[3]) shl 24)) or 1u
            val keyB = (u32(digest[4]) or (u32(digest[5]) shl 8) or (u32(digest[6]) shl 16) or (u32(digest[7]) shl 24)) or 1u
            val factorA = keyA * 0x82893933u
            val factorB = keyB * 0x82893933u

            val terms = ArrayList<UInt>(coefficients.size + input.size / 4 + 4)
            val offsets = ArrayList<UInt>(coefficients.size + input.size / 4 + 4)
            coefficients.forEachIndexed { index, pair ->
                terms.add(pair.first * if (index % 2 == 0) factorA else factorB)
                offsets.add(pair.second)
            }

            val paddedLen = ((1 + input.size + 3) / 4) * 4
            val bytes = ByteArray(paddedLen)
            System.arraycopy(input, 0, bytes, 1, input.size)
            val words = ArrayList<UInt>(paddedLen / 4 + 1)
            var idx = 0
            while (idx < bytes.size) {
                words.add(u32(bytes[idx]) or (u32(bytes[idx + 1]) shl 8) or (u32(bytes[idx + 2]) shl 16) or (u32(bytes[idx + 3]) shl 24))
                idx += 4
            }
            if (words.size % 2 != 0) words.add(0u)

            words.forEachIndexed { index, word ->
                val term = word * if (index % 2 == 0) keyA else keyB
                var offset = rot16(word) * if (index % 2 == 0) 0xef0569fbu else 0xc31713dbu
                if (index == 0) {
                    terms.add(term + (0xf2f90b1au * factorA))
                    offset += 0x0b1a0000u
                } else {
                    terms.add(term)
                }
                offsets.add(offset)
            }

            var sumSwaps = 0u
            var lastSwap = 0u
            var state = 0u
            var accumulator = 0u
            val factors = uintArrayOf(0xcf98b111u, 0x87085b9fu, 0x12ceb96du, 0x257e1d83u)
            var i = 0
            while (i < terms.size) {
                var value = rot16(offsets[i] + terms[i])
                var mixed = value * 0x76f50f34u
                sumSwaps += (rot16(mixed) * 0xc3efea97u) + mixed
                value = rot16(offsets[i + 1] + terms[i + 1])
                mixed = value * 0x1881ce3cu
                lastSwap = (rot16(mixed) * 0x35bd1ec9u) + mixed
                sumSwaps += lastSwap

                state = (state * keyA) + terms[i]
                for (factor in factors) {
                    state = rot16(state) * factor
                }
                accumulator += state
                var next = (state * keyB) + terms[i + 1]
                next = rot16(next) * 0xa27416f5u
                next = rot16(next) * 0xd38396ffu
                state = rot16(rot16(next) * 0x7c932b89u) * 0xbfa49f69u
                accumulator += state
                i += 2
            }

            val outWords = uintArrayOf(lastSwap xor state, sumSwaps xor accumulator)
            val result = ByteArray(8)
            outWords.forEachIndexed { wIdx, word ->
                result[wIdx * 4] = (word and 0xffu).toByte()
                result[wIdx * 4 + 1] = ((word shr 8) and 0xffu).toByte()
                result[wIdx * 4 + 2] = ((word shr 16) and 0xffu).toByte()
                result[wIdx * 4 + 3] = ((word shr 24) and 0xffu).toByte()
            }
            return result
        }

        private fun toUpperHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
            val hex = "0123456789ABCDEF"
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                append(hex[v ushr 4])
                append(hex[v and 0x0F])
            }
        }
    }
}
