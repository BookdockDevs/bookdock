package app.bookdock.android.model

import java.net.URI
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * AI assistant models mirroring iOS `DeviceAIProvider.swift`, `ReaderServiceModels.swift`,
 * `ReaderAI.swift`, and `AISettingsView.swift`.
 */
object ReaderAiConstants {
    val localToolNames: List<String> = listOf("get_book_toc", "get_chapter_content", "search_book")
    val serverToolNames: List<String> = localToolNames + listOf("list_annotations", "search_annotations")
    const val SESSION_RESUME_WINDOW_MS: Long = 4L * 60L * 60L * 1000L
    const val MAX_CONTEXT_CHARS: Int = 100_000
    const val MAX_PARAGRAPH_CHARS: Int = 8_000
    const val MAX_CHAPTER_REFS: Int = 32
    const val MAX_PROMPT_CHARS: Int = 50_000
    const val MAX_COMMAND_NAME_CHARS: Int = 80
    const val MAX_COMMAND_PROMPT_CHARS: Int = 20_000
    const val MAX_MODEL_ID_CHARS: Int = 200
    const val MAX_CREDENTIAL_BYTES: Int = 4096

    val builtInCommands: List<ReaderAiCommand> = listOf(
        ReaderAiCommand(
            id = "explain-selection",
            name = "解释这段",
            prompt = "请解释以下内容，并说明其中的关键概念和隐含信息。\n\n内容：\n{SELTEXT}",
            scope = ReaderAiCommand.Scope.SELECTION,
            enabled = true,
            order = 10,
            builtIn = true,
        ),
        ReaderAiCommand(
            id = "translate-selection",
            name = "翻译这段",
            prompt = "请翻译以下内容；处理好指代、语气和专有名词，保留原意，不要擅自补充信息。\n\n待翻译内容：\n{SELTEXT}",
            scope = ReaderAiCommand.Scope.SELECTION,
            enabled = true,
            order = 20,
            builtIn = true,
        ),
        ReaderAiCommand(
            id = "summarize-selection",
            name = "概括这段",
            prompt = "请概括以下内容，提炼主要信息和关键细节；只根据提供的内容回答，不要补充未出现的事实。\n\n内容：\n{SELTEXT}",
            scope = ReaderAiCommand.Scope.SELECTION,
            enabled = true,
            order = 30,
            builtIn = true,
        ),
        ReaderAiCommand(
            id = "questions-selection",
            name = "提出问题",
            prompt = "请围绕以下内容提出 3—5 个有助于理解和思考的问题，并简要说明每个问题关注的文本线索。\n\n内容：\n{SELTEXT}",
            scope = ReaderAiCommand.Scope.SELECTION,
            enabled = true,
            order = 40,
            builtIn = true,
        ),
        ReaderAiCommand(
            id = "summarize-chapter",
            name = "总结当前章节",
            prompt = "请根据下面提供的当前章节正文，梳理主要情节、人物关系和关键线索；只依据这段正文回答，不要补充未提供的内容。\n\n当前章节正文：\n{CHAPTER}",
            scope = ReaderAiCommand.Scope.READING,
            enabled = true,
            order = 50,
            builtIn = true,
        ),
    )

    val builtInAssistantModes: List<InstanceAiMode> = listOf(
        InstanceAiMode(
            id = "assistant",
            name = "助理",
            prompt = "你是一个可靠的阅读助手。请根据提供的书籍内容回答，区分原文依据和推断。",
            builtIn = true,
        ),
    )

    private val defaultEndpoints: Map<String, String> = mapOf(
        "openai" to "https://api.openai.com/v1",
        "anthropic" to "https://api.anthropic.com",
        "gemini" to "https://generativelanguage.googleapis.com",
        "deepseek" to "https://api.deepseek.com/v1",
        "qwen" to "https://dashscope.aliyuncs.com/compatible-mode/v1",
        "glm" to "https://open.bigmodel.cn/api/paas/v4",
        "moonshot" to "https://api.moonshot.cn/v1",
        "openrouter" to "https://openrouter.ai/api/v1",
        "siliconflow" to "https://api.siliconflow.cn/v1",
        "minimax" to "https://api.minimaxi.com/v1",
        "mimo" to "https://api.xiaomimimo.com/v1",
        "ollama" to "http://localhost:11434",
        "lmstudio" to "http://localhost:1234/v1",
    )

    fun deviceDialectForProvider(provider: String): DeviceAiConnection.Dialect? = when (provider) {
        "anthropic" -> DeviceAiConnection.Dialect.ANTHROPIC
        "gemini" -> DeviceAiConnection.Dialect.GEMINI
        "ollama" -> DeviceAiConnection.Dialect.OLLAMA
        "openai", "deepseek", "qwen", "glm", "moonshot", "openrouter",
        "siliconflow", "minimax", "mimo", "lmstudio" -> DeviceAiConnection.Dialect.OPEN_AI
        else -> null
    }

    fun deviceEndpointForProvider(provider: String, configured: String?): String? {
        val candidate = configured?.trim().takeUnless { it.isNullOrEmpty() } ?: defaultEndpoints[provider] ?: return null
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if ((scheme != "https" && scheme != "http") || uri.host.isNullOrBlank()) return null
        return candidate
    }

    fun accountScope(account: ServerAccount): String =
        sha256Hex("${account.instanceUrl}\n${account.userId}")

    fun readerAiKey(positionKey: String): String = sha256Hex(positionKey)
}

data class AiProviderPreset(
    val id: String,
    val name: String,
    val dialect: DeviceAiConnection.Dialect,
    val defaultBaseUrl: String,
    val requiresApiKey: Boolean,
) {
    companion object {
        val catalog: List<AiProviderPreset> = listOf(
            AiProviderPreset("openai", "OpenAI", DeviceAiConnection.Dialect.OPEN_AI, "https://api.openai.com/v1", true),
            AiProviderPreset("anthropic", "Claude", DeviceAiConnection.Dialect.ANTHROPIC, "https://api.anthropic.com", true),
            AiProviderPreset("gemini", "Gemini", DeviceAiConnection.Dialect.GEMINI, "https://generativelanguage.googleapis.com", true),
            AiProviderPreset("deepseek", "DeepSeek", DeviceAiConnection.Dialect.OPEN_AI, "https://api.deepseek.com/v1", true),
            AiProviderPreset("qwen", "通义千问", DeviceAiConnection.Dialect.OPEN_AI, "https://dashscope.aliyuncs.com/compatible-mode/v1", true),
            AiProviderPreset("glm", "智谱 GLM", DeviceAiConnection.Dialect.OPEN_AI, "https://open.bigmodel.cn/api/paas/v4", true),
            AiProviderPreset("moonshot", "Kimi", DeviceAiConnection.Dialect.OPEN_AI, "https://api.moonshot.cn/v1", true),
            AiProviderPreset("openrouter", "OpenRouter", DeviceAiConnection.Dialect.OPEN_AI, "https://openrouter.ai/api/v1", true),
            AiProviderPreset("siliconflow", "SiliconFlow", DeviceAiConnection.Dialect.OPEN_AI, "https://api.siliconflow.cn/v1", true),
            AiProviderPreset("minimax", "MiniMax", DeviceAiConnection.Dialect.OPEN_AI, "https://api.minimaxi.com/v1", true),
            AiProviderPreset("mimo", "MiMo", DeviceAiConnection.Dialect.OPEN_AI, "https://api.xiaomimimo.com/v1", true),
            AiProviderPreset("ollama", "Ollama", DeviceAiConnection.Dialect.OLLAMA, "http://localhost:11434", false),
            AiProviderPreset("lmstudio", "LM Studio", DeviceAiConnection.Dialect.OPEN_AI, "http://localhost:1234/v1", false),
        )

        fun preset(id: String): AiProviderPreset? = catalog.firstOrNull { it.id == id }
    }
}

data class DeviceAiConnection(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val dialect: Dialect,
    val endpoint: String,
    val remoteId: String? = null,
    val accountScope: String? = null,
) {
    enum class Dialect(val rawValue: String, val protocolName: String, val displayName: String) {
        OPEN_AI("openAI", "openai-compatible", "OpenAI"),
        ANTHROPIC("anthropic", "anthropic", "Anthropic"),
        GEMINI("gemini", "gemini", "Gemini"),
        OLLAMA("ollama", "ollama", "Ollama"),
        ;

        companion object {
            fun fromRaw(raw: String?): Dialect =
                entries.firstOrNull { it.rawValue == raw } ?: OPEN_AI

            fun fromServerKind(kind: String?): Dialect = when (kind) {
                "anthropic" -> ANTHROPIC
                "gemini" -> GEMINI
                "ollama" -> OLLAMA
                else -> OPEN_AI
            }
        }
    }

    val destination: String
        get() = sha256Hex("${remoteId ?: id}\n${dialect.rawValue}\n$endpoint")

    val hostOrEndpoint: String
        get() = runCatching { URI(endpoint).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: endpoint

    fun validate() {
        if (name.trim().isEmpty()) throw ReaderServiceException.InvalidInput()
        val uri = runCatching { URI(endpoint) }.getOrNull() ?: throw ReaderServiceException.InvalidInput()
        val scheme = uri.scheme?.lowercase() ?: throw ReaderServiceException.InvalidInput()
        if ((scheme != "https" && scheme != "http") ||
            uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null ||
            uri.rawQuery != null ||
            uri.rawFragment != null
        ) {
            throw ReaderServiceException.InvalidInput()
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("dialect", dialect.rawValue)
        put("endpoint", endpoint)
        put("remoteId", remoteId ?: JSONObject.NULL)
        put("accountScope", accountScope ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(obj: JSONObject): DeviceAiConnection? = runCatching {
            DeviceAiConnection(
                id = obj.getString("id"),
                name = obj.optString("name", ""),
                dialect = Dialect.fromRaw(obj.optString("dialect")),
                endpoint = obj.getString("endpoint"),
                remoteId = obj.optStringOrNull("remoteId"),
                accountScope = obj.optStringOrNull("accountScope"),
            )
        }.getOrNull()
    }
}

data class DeviceAiModel(
    val id: String = UUID.randomUUID().toString(),
    val connectionId: String,
    val name: String,
    val upstreamId: String,
    val enabled: Boolean = true,
    val remoteEnabled: Boolean? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("connectionId", connectionId)
        put("name", name)
        put("upstreamId", upstreamId)
        put("enabled", enabled)
        put("remoteEnabled", remoteEnabled ?: JSONObject.NULL)
    }

    companion object {
        fun fromJson(obj: JSONObject): DeviceAiModel? = runCatching {
            DeviceAiModel(
                id = obj.getString("id"),
                connectionId = obj.getString("connectionId"),
                name = obj.optString("name", ""),
                upstreamId = obj.optString("upstreamId", ""),
                enabled = obj.optBoolean("enabled", true),
                remoteEnabled = if (obj.has("remoteEnabled") && !obj.isNull("remoteEnabled")) {
                    obj.optBoolean("remoteEnabled")
                } else null,
            )
        }.getOrNull()
    }
}

data class InstanceAiConnection(
    val id: String,
    val name: String,
    val provider: String,
    val baseUrl: String?,
    val apiKeyConfigured: Boolean,
    val availability: String,
    val mine: Boolean,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiConnection = InstanceAiConnection(
            id = obj.getString("id"),
            name = obj.optString("name", ""),
            provider = obj.optString("provider", ""),
            baseUrl = obj.optStringOrNull("baseUrl"),
            apiKeyConfigured = obj.optBoolean("apiKeyConfigured", false),
            availability = obj.optString("availability", "user"),
            mine = obj.optBoolean("mine", false),
        )
    }
}

data class InstanceAiDeviceCredential(
    val connectionId: String,
    val provider: String,
    val baseUrl: String?,
    val apiKey: String?,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiDeviceCredential = InstanceAiDeviceCredential(
            connectionId = obj.getString("connectionId"),
            provider = obj.optString("provider", ""),
            baseUrl = obj.optStringOrNull("baseUrl"),
            apiKey = obj.optStringOrNull("apiKey"),
        )
    }
}

data class InstanceAiMode(
    val id: String,
    val name: String,
    val prompt: String,
    val builtIn: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("prompt", prompt)
        put("builtIn", builtIn)
    }

    companion object {
        fun fromJson(obj: JSONObject): InstanceAiMode? = runCatching {
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) return@runCatching null
            InstanceAiMode(
                id = id,
                name = obj.optString("name", ""),
                prompt = obj.optString("prompt", ""),
                builtIn = obj.optBoolean("builtIn", false),
            )
        }.getOrNull()
    }
}

data class InstanceAiConversationSettings(
    val readingScope: String = "to_here",
    val enabledTools: List<String> = ReaderAiConstants.serverToolNames,
    val assistantModeId: String = "assistant",
    val destinationId: String? = null,
) {
    fun normalized(): InstanceAiConversationSettings {
        val scope = if (readingScope == "full_book") "full_book" else "to_here"
        val tools = enabledTools.filter { ReaderAiConstants.serverToolNames.contains(it) }.distinct()
        val mode = assistantModeId.trim().ifEmpty { "assistant" }
        return copy(readingScope = scope, enabledTools = tools, assistantModeId = mode)
    }

    fun toJson(): JSONObject {
        val n = normalized()
        return JSONObject().apply {
            put("readingScope", n.readingScope)
            put("enabledTools", JSONArray(n.enabledTools))
            put("assistantModeId", n.assistantModeId)
            if (n.destinationId != null) put("destinationId", n.destinationId)
        }
    }

    companion object {
        val Default = InstanceAiConversationSettings()

        fun fromJson(obj: JSONObject?): InstanceAiConversationSettings {
            if (obj == null) return Default
            val toolsArr = obj.optJSONArray("enabledTools")
            val tools = if (toolsArr != null) {
                (0 until toolsArr.length()).mapNotNull { toolsArr.optString(it).takeIf(String::isNotEmpty) }
            } else {
                ReaderAiConstants.serverToolNames
            }
            return InstanceAiConversationSettings(
                readingScope = obj.optString("readingScope", "to_here"),
                enabledTools = tools,
                assistantModeId = obj.optString("assistantModeId", "assistant"),
                destinationId = obj.optStringOrNull("destinationId"),
            ).normalized()
        }
    }
}

data class InstanceAiProviderInfo(
    val id: String,
    val name: String?,
    val kind: String?,
    val defaultBaseUrl: String?,
    val defaultModel: String?,
    val requiresApiKey: Boolean?,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiProviderInfo = InstanceAiProviderInfo(
            id = obj.getString("id"),
            name = obj.optStringOrNull("name"),
            kind = obj.optStringOrNull("kind"),
            defaultBaseUrl = obj.optStringOrNull("defaultBaseUrl"),
            defaultModel = obj.optStringOrNull("defaultModel"),
            requiresApiKey = if (obj.has("requiresApiKey") && !obj.isNull("requiresApiKey")) {
                obj.optBoolean("requiresApiKey")
            } else null,
        )
    }
}

data class InstanceAiFullStatus(
    val models: List<InstanceAIModel>,
    val prompts: List<ReaderAiCommand>,
    val lastUsedModelId: String?,
    val modes: List<InstanceAiMode>,
    val lastUsedConversationSettings: InstanceAiConversationSettings,
) {
    fun toBasicStatus(): InstanceAIStatus = InstanceAIStatus(models = models, lastUsedModelId = lastUsedModelId)

    companion object {
        fun fromJson(obj: JSONObject): InstanceAiFullStatus {
            val modelsArr = obj.optJSONArray("models")
            val models = if (modelsArr != null) {
                (0 until modelsArr.length()).mapNotNull { i ->
                    modelsArr.optJSONObject(i)?.let { runCatching { InstanceAIModel.fromJson(it) }.getOrNull() }
                }
            } else emptyList()
            val promptsArr = obj.optJSONArray("prompts")
            val prompts = if (promptsArr != null) {
                (0 until promptsArr.length()).mapNotNull { i ->
                    promptsArr.optJSONObject(i)?.let(ReaderAiCommand::fromJson)
                }
            } else emptyList()
            val modesArr = obj.optJSONArray("modes")
            val modes = if (modesArr != null) {
                (0 until modesArr.length()).mapNotNull { i ->
                    modesArr.optJSONObject(i)?.let(InstanceAiMode::fromJson)
                }
            } else emptyList()
            return InstanceAiFullStatus(
                models = models,
                prompts = prompts,
                lastUsedModelId = obj.optStringOrNull("lastUsedModelId"),
                modes = modes,
                lastUsedConversationSettings = InstanceAiConversationSettings.fromJson(
                    obj.optJSONObject("lastUsedConversationSettings"),
                ),
            )
        }
    }
}

data class InstanceAiConfiguration(
    val connections: List<InstanceAiConnection>,
    val models: List<InstanceAIModel>,
    val prompts: List<ReaderAiCommand>,
    val modes: List<InstanceAiMode> = emptyList(),
    val lastUsedConversationSettings: InstanceAiConversationSettings = InstanceAiConversationSettings.Default,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiConfiguration {
            val connArr = obj.optJSONArray("connections")
            val connections = if (connArr != null) {
                (0 until connArr.length()).mapNotNull { i ->
                    connArr.optJSONObject(i)?.let { runCatching { InstanceAiConnection.fromJson(it) }.getOrNull() }
                }
            } else emptyList()
            val modelsArr = obj.optJSONArray("models")
            val models = if (modelsArr != null) {
                (0 until modelsArr.length()).mapNotNull { i ->
                    modelsArr.optJSONObject(i)?.let { runCatching { InstanceAIModel.fromJson(it) }.getOrNull() }
                }
            } else emptyList()
            val promptsArr = obj.optJSONArray("prompts")
            val prompts = if (promptsArr != null) {
                (0 until promptsArr.length()).mapNotNull { i ->
                    promptsArr.optJSONObject(i)?.let(ReaderAiCommand::fromJson)
                }
            } else emptyList()
            val modesArr = obj.optJSONArray("modes")
            val modes = if (modesArr != null) {
                (0 until modesArr.length()).mapNotNull { i ->
                    modesArr.optJSONObject(i)?.let(InstanceAiMode::fromJson)
                }
            } else emptyList()
            return InstanceAiConfiguration(
                connections = connections,
                models = models,
                prompts = prompts,
                modes = modes,
                lastUsedConversationSettings = InstanceAiConversationSettings.fromJson(
                    obj.optJSONObject("lastUsedConversationSettings"),
                ),
            )
        }
    }
}

data class InstanceAiModelTest(
    val ok: Boolean,
    val provider: String,
    val upstreamModelId: String,
    val latencyMs: Int,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiModelTest = InstanceAiModelTest(
            ok = obj.optBoolean("ok", false),
            provider = obj.optString("provider", ""),
            upstreamModelId = obj.optString("upstreamModelId", ""),
            latencyMs = obj.optInt("latencyMs", 0),
        )
    }
}

data class ReaderAiCommand(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val prompt: String,
    val scope: Scope = Scope.BOTH,
    val enabled: Boolean = true,
    val mine: Boolean? = null,
    val order: Int? = null,
    val builtIn: Boolean? = null,
    val availability: String? = null,
) {
    enum class Scope(val rawValue: String) {
        SELECTION("selection"),
        READING("reading"),
        BOTH("both"),
        ;

        companion object {
            fun fromRaw(raw: String?): Scope =
                entries.firstOrNull { it.rawValue == raw } ?: BOTH
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("prompt", prompt)
        put("scope", scope.rawValue)
        put("enabled", enabled)
        if (mine != null) put("mine", mine)
        if (order != null) put("order", order)
        if (builtIn != null) put("builtIn", builtIn)
        if (availability != null) put("availability", availability)
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderAiCommand? = runCatching {
            ReaderAiCommand(
                id = obj.getString("id"),
                name = obj.optString("name", ""),
                prompt = obj.optString("prompt", ""),
                scope = Scope.fromRaw(obj.optString("scope")),
                enabled = obj.optBoolean("enabled", true),
                mine = if (obj.has("mine") && !obj.isNull("mine")) obj.optBoolean("mine") else null,
                order = if (obj.has("order") && !obj.isNull("order")) obj.optInt("order") else null,
                builtIn = if (obj.has("builtIn") && !obj.isNull("builtIn")) obj.optBoolean("builtIn") else null,
                availability = obj.optStringOrNull("availability"),
            )
        }.getOrNull()
    }
}

data class ReaderAiChapterReference(
    val chapterIndex: Int,
    val chapterTitle: String? = null,
    val text: String,
    val chapterHref: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("chapterIndex", chapterIndex)
        if (chapterTitle != null) put("chapterTitle", chapterTitle)
        put("text", text)
        if (chapterHref != null) put("chapterHref", chapterHref)
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderAiChapterReference? = runCatching {
            ReaderAiChapterReference(
                chapterIndex = obj.getInt("chapterIndex"),
                chapterTitle = obj.optStringOrNull("chapterTitle"),
                text = obj.optString("text", ""),
                chapterHref = obj.optStringOrNull("chapterHref"),
            )
        }.getOrNull()
    }
}

data class ReaderAiContext(
    val chapterIndex: Int = -1,
    val chapterTitle: String? = null,
    val chapterHref: String? = null,
    val cfiRange: String = "none",
    val selection: String = "",
    val paragraph: String? = null,
    val chapterReferences: List<ReaderAiChapterReference>? = null,
) {
    fun withChapterReferences(refs: List<ReaderAiChapterReference>): ReaderAiContext =
        copy(chapterReferences = refs.takeIf { it.isNotEmpty() })

    fun toJson(): JSONObject = JSONObject().apply {
        put("chapterIndex", chapterIndex)
        if (chapterTitle != null) put("chapterTitle", chapterTitle)
        if (chapterHref != null) put("chapterHref", chapterHref)
        put("cfiRange", cfiRange)
        put("selection", selection)
        if (paragraph != null) put("paragraph", paragraph)
        if (!chapterReferences.isNullOrEmpty()) {
            put("chapterReferences", JSONArray().apply {
                chapterReferences.forEach { put(it.toJson()) }
            })
        }
    }

    companion object {
        fun build(
            selectionCfi: String? = null,
            selectionText: String? = null,
            selectionChapter: String? = null,
            selectionHref: String? = null,
            paragraph: String? = null,
            chapters: List<ReaderAiChapterReference> = emptyList(),
            chapterIndex: Int = -1,
            chapterHref: String? = null,
        ): ReaderAiContext {
            val text = selectionText?.trim().orEmpty()
            val trimmedParagraph = paragraph?.trim()?.takeIf { it.isNotEmpty() }
            val normalizedChapters = chapters.mapNotNull { ch ->
                val chText = ch.text.trim()
                if (ch.chapterIndex < 0 || chText.isEmpty()) return@mapNotNull null
                val href = ch.chapterHref?.takeIf { it.length <= 2_000 }
                ReaderAiChapterReference(
                    chapterIndex = ch.chapterIndex,
                    chapterTitle = ch.chapterTitle?.take(240),
                    text = chText,
                    chapterHref = href,
                )
            }
            val totalChapterChars = normalizedChapters.sumOf { it.text.length }
            val resolvedIndex = normalizedChapters.firstOrNull()?.chapterIndex ?: chapterIndex
            if (text.length + (trimmedParagraph?.length ?: 0) + totalChapterChars > ReaderAiConstants.MAX_CONTEXT_CHARS ||
                (trimmedParagraph?.length ?: 0) > ReaderAiConstants.MAX_PARAGRAPH_CHARS ||
                resolvedIndex !in -1..1_000_000 ||
                chapters.size != normalizedChapters.size ||
                (selectionCfi != null && (selectionCfi.length > 2_000 || text.isEmpty()))
            ) {
                throw ReaderServiceException.InvalidInput()
            }
            val title = (selectionChapter ?: normalizedChapters.firstOrNull()?.chapterTitle)?.take(240)
            val href = (chapterHref ?: selectionHref ?: normalizedChapters.firstOrNull()?.chapterHref)
                ?.takeIf { it.length <= 2_000 }
            return ReaderAiContext(
                chapterIndex = resolvedIndex,
                chapterTitle = title,
                chapterHref = href,
                cfiRange = selectionCfi ?: "none",
                selection = text,
                paragraph = trimmedParagraph,
                chapterReferences = normalizedChapters.takeIf { it.isNotEmpty() },
            )
        }

        fun fromJson(obj: JSONObject?): ReaderAiContext? {
            if (obj == null) return null
            return runCatching {
                val refsArr = obj.optJSONArray("chapterReferences")
                val refs = refsArr?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.let(ReaderAiChapterReference::fromJson)
                    }
                }?.takeIf { it.isNotEmpty() }
                ReaderAiContext(
                    chapterIndex = obj.optInt("chapterIndex", -1),
                    chapterTitle = obj.optStringOrNull("chapterTitle"),
                    chapterHref = obj.optStringOrNull("chapterHref"),
                    cfiRange = obj.optString("cfiRange", "none"),
                    selection = obj.optString("selection", ""),
                    paragraph = obj.optStringOrNull("paragraph"),
                    chapterReferences = refs,
                )
            }.getOrNull()
        }
    }
}

data class InstanceAiCitation(
    val id: String,
    val chapterIndex: Int,
    val chapterId: String,
    val chapterTitle: String,
    val startOffset: Int,
    val endOffset: Int,
    val excerpt: String,
    val sourceType: String? = null,
    val sourceCfi: String? = null,
    val quote: String? = null,
    val textBasis: String? = null,
    val chapterHref: String? = null,
    val visibleTextVersion: String? = null,
    val revisionId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("chapterIndex", chapterIndex)
        put("chapterId", chapterId)
        put("chapterTitle", chapterTitle)
        put("startOffset", startOffset)
        put("endOffset", endOffset)
        put("excerpt", excerpt)
        if (sourceType != null) put("sourceType", sourceType)
        if (sourceCfi != null) put("sourceCfi", sourceCfi)
        if (quote != null) put("quote", quote)
        if (textBasis != null) put("textBasis", textBasis)
        if (chapterHref != null) put("chapterHref", chapterHref)
        if (visibleTextVersion != null) put("visibleTextVersion", visibleTextVersion)
        if (revisionId != null) put("revisionId", revisionId)
    }

    companion object {
        fun fromJson(obj: JSONObject): InstanceAiCitation? = runCatching {
            InstanceAiCitation(
                id = obj.optString("id", "").ifEmpty { UUID.randomUUID().toString() },
                chapterIndex = obj.optInt("chapterIndex", -1),
                chapterId = obj.optString("chapterId", ""),
                chapterTitle = obj.optString("chapterTitle", ""),
                startOffset = obj.optInt("startOffset", 0),
                endOffset = obj.optInt("endOffset", 0),
                excerpt = obj.optString("excerpt", ""),
                sourceType = obj.optStringOrNull("sourceType"),
                sourceCfi = obj.optStringOrNull("sourceCfi"),
                quote = obj.optStringOrNull("quote"),
                textBasis = obj.optStringOrNull("textBasis"),
                chapterHref = obj.optStringOrNull("chapterHref"),
                visibleTextVersion = obj.optStringOrNull("visibleTextVersion"),
                revisionId = obj.optStringOrNull("revisionId"),
            )
        }.getOrNull()
    }
}

data class InstanceAiReceipt(
    val questionChars: Int? = null,
    val selectionChars: Int = 0,
    val beforeChars: Int = 0,
    val paragraphChars: Int? = null,
    val chapterChars: Int? = null,
    val directChapterChars: Int? = null,
    val ragChars: Int? = null,
    val notesChars: Int? = null,
    val contextChars: Int = 0,
    val chapterTitle: String? = null,
    val sourceCfi: String = "none",
    val readingScope: String? = null,
    val enabledTools: List<String>? = null,
    val model: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (questionChars != null) put("questionChars", questionChars)
        put("selectionChars", selectionChars)
        put("beforeChars", beforeChars)
        if (paragraphChars != null) put("paragraphChars", paragraphChars)
        if (chapterChars != null) put("chapterChars", chapterChars)
        if (directChapterChars != null) put("directChapterChars", directChapterChars)
        if (ragChars != null) put("ragChars", ragChars)
        if (notesChars != null) put("notesChars", notesChars)
        put("contextChars", contextChars)
        if (chapterTitle != null) put("chapterTitle", chapterTitle)
        put("sourceCfi", sourceCfi)
        if (readingScope != null) put("readingScope", readingScope)
        if (enabledTools != null) put("enabledTools", JSONArray(enabledTools))
        if (model != null) put("model", model)
    }

    companion object {
        fun fromJson(obj: JSONObject?): InstanceAiReceipt? {
            if (obj == null) return null
            val toolsArr = obj.optJSONArray("enabledTools")
            val tools = toolsArr?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotEmpty) }
            }
            return InstanceAiReceipt(
                questionChars = obj.optIntOrNull("questionChars"),
                selectionChars = obj.optInt("selectionChars", 0),
                beforeChars = obj.optInt("beforeChars", 0),
                paragraphChars = obj.optIntOrNull("paragraphChars"),
                chapterChars = obj.optIntOrNull("chapterChars"),
                directChapterChars = obj.optIntOrNull("directChapterChars"),
                ragChars = obj.optIntOrNull("ragChars"),
                notesChars = obj.optIntOrNull("notesChars"),
                contextChars = obj.optInt("contextChars", 0),
                chapterTitle = obj.optStringOrNull("chapterTitle"),
                sourceCfi = obj.optString("sourceCfi", "none"),
                readingScope = obj.optStringOrNull("readingScope"),
                enabledTools = tools,
                model = obj.optStringOrNull("model"),
            )
        }
    }
}

data class InstanceAiToolEvent(
    val name: String,
    val phase: String,
    val chapterIndex: Int? = null,
    val resultChars: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("phase", phase)
        if (chapterIndex != null) put("chapterIndex", chapterIndex)
        if (resultChars != null) put("resultChars", resultChars)
    }

    companion object {
        fun fromJson(obj: JSONObject?): InstanceAiToolEvent? {
            if (obj == null) return null
            val name = obj.optString("name", "")
            val phase = obj.optString("phase", "")
            if (name.isEmpty() || phase.isEmpty()) return null
            return InstanceAiToolEvent(
                name = name,
                phase = phase,
                chapterIndex = obj.optIntOrNull("chapterIndex"),
                resultChars = obj.optIntOrNull("resultChars"),
            )
        }
    }
}

data class InstanceAiRetryRecipe(
    val context: ReaderAiContext,
    val readingScope: String = "to_here",
    val enabledTools: List<String> = ReaderAiConstants.serverToolNames,
    val modelId: String? = null,
    val assistantMode: String? = null,
    val assistantModeId: String? = null,
    val assistantModePrompt: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("context", context.toJson())
        put("readingScope", readingScope)
        put("enabledTools", JSONArray(enabledTools))
        if (modelId != null) put("modelId", modelId)
        if (assistantMode != null) put("assistantMode", assistantMode)
        if (assistantModeId != null) put("assistantModeId", assistantModeId)
        if (assistantModePrompt != null) put("assistantModePrompt", assistantModePrompt)
    }

    companion object {
        fun fromJson(obj: JSONObject?): InstanceAiRetryRecipe? {
            if (obj == null) return null
            val ctx = ReaderAiContext.fromJson(obj.optJSONObject("context")) ?: return null
            val toolsArr = obj.optJSONArray("enabledTools")
            val tools = toolsArr?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotEmpty) }
            } ?: ReaderAiConstants.serverToolNames
            return InstanceAiRetryRecipe(
                context = ctx,
                readingScope = obj.optString("readingScope", "to_here"),
                enabledTools = tools,
                modelId = obj.optStringOrNull("modelId"),
                assistantMode = obj.optStringOrNull("assistantMode"),
                assistantModeId = obj.optStringOrNull("assistantModeId"),
                assistantModePrompt = obj.optStringOrNull("assistantModePrompt"),
            )
        }
    }
}

data class InstanceAiThread(
    val id: String,
    val bookId: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
    val settings: Settings,
) {
    data class Settings(
        val readingScope: String,
        val enabledTools: List<String>,
        val assistantModeId: String?,
        val modelId: String?,
        val destinationId: String?,
    ) {
        companion object {
            fun fromJson(obj: JSONObject?): Settings {
                val toolsArr = obj?.optJSONArray("enabledTools")
                val tools = toolsArr?.let { arr ->
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotEmpty) }
                } ?: ReaderAiConstants.serverToolNames
                return Settings(
                    readingScope = obj?.optString("readingScope", "to_here") ?: "to_here",
                    enabledTools = tools,
                    assistantModeId = obj?.optStringOrNull("assistantModeId"),
                    modelId = obj?.optStringOrNull("modelId"),
                    destinationId = obj?.optStringOrNull("destinationId"),
                )
            }
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): InstanceAiThread = InstanceAiThread(
            id = obj.getString("id"),
            bookId = obj.optString("bookId", ""),
            title = obj.optString("title", ""),
            createdAt = obj.optLong("createdAt", 0L),
            updatedAt = obj.optLong("updatedAt", 0L),
            messageCount = obj.optInt("messageCount", 0),
            settings = Settings.fromJson(obj.optJSONObject("settings")),
        )
    }
}

data class InstanceAiMessage(
    val id: String,
    val threadId: String,
    val role: String,
    val revisionGroupId: String?,
    val revision: Int,
    val content: String,
    val context: InstanceAiReceipt?,
    val retry: InstanceAiRetryRecipe?,
    val citations: List<InstanceAiCitation>,
    val createdAt: Long,
    val aborted: Boolean,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiMessage {
            val citesArr = obj.optJSONArray("citations")
            val citations = citesArr?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let(InstanceAiCitation::fromJson)
                }
            } ?: emptyList()
            return InstanceAiMessage(
                id = obj.getString("id"),
                threadId = obj.optString("threadId", ""),
                role = obj.optString("role", "assistant"),
                revisionGroupId = obj.optStringOrNull("revisionGroupId"),
                revision = obj.optInt("revision", 1),
                content = obj.optString("content", ""),
                context = InstanceAiReceipt.fromJson(obj.optJSONObject("context")),
                retry = InstanceAiRetryRecipe.fromJson(obj.optJSONObject("retry")),
                citations = citations,
                createdAt = obj.optLong("createdAt", 0L),
                aborted = obj.optBoolean("aborted", false),
            )
        }
    }
}

data class InstanceAiThreadDetail(
    val id: String,
    val bookId: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
    val settings: InstanceAiThread.Settings,
    val messages: List<InstanceAiMessage>,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiThreadDetail {
            val msgArr = obj.optJSONArray("messages")
            val messages = msgArr?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { runCatching { InstanceAiMessage.fromJson(it) }.getOrNull() }
                }
            } ?: emptyList()
            return InstanceAiThreadDetail(
                id = obj.getString("id"),
                bookId = obj.optString("bookId", ""),
                title = obj.optString("title", ""),
                createdAt = obj.optLong("createdAt", 0L),
                updatedAt = obj.optLong("updatedAt", 0L),
                messageCount = obj.optInt("messageCount", 0),
                settings = InstanceAiThread.Settings.fromJson(obj.optJSONObject("settings")),
                messages = messages,
            )
        }
    }
}

data class InstanceAiMessageRevision(
    val id: String,
    val revisionGroupId: String,
    val revision: Int,
    val content: String,
    val citations: List<InstanceAiCitation>,
    val createdAt: Long,
    val aborted: Boolean,
    val selected: Boolean,
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceAiMessageRevision {
            val citesArr = obj.optJSONArray("citations")
            val citations = citesArr?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let(InstanceAiCitation::fromJson)
                }
            } ?: emptyList()
            return InstanceAiMessageRevision(
                id = obj.getString("id"),
                revisionGroupId = obj.optString("revisionGroupId", ""),
                revision = obj.optInt("revision", 1),
                content = obj.optString("content", ""),
                citations = citations,
                createdAt = obj.optLong("createdAt", 0L),
                aborted = obj.optBoolean("aborted", false),
                selected = obj.optBoolean("selected", false),
            )
        }
    }
}

data class InstanceAiJob(
    val id: String,
    val kind: String,
    val scopeKey: String,
    val clientRequestId: String,
    val threadId: String?,
    val runId: String?,
    val state: State,
    val content: String,
    val citations: List<InstanceAiCitation>,
    val receipt: InstanceAiReceipt?,
    val tool: InstanceAiToolEvent?,
    val errorCode: String?,
    val errorMessage: String?,
) {
    enum class State(val rawValue: String) {
        RUNNING("running"),
        COMPLETED("completed"),
        FAILED("failed"),
        CANCELLED("cancelled"),
        INTERRUPTED("interrupted"),
        ;

        companion object {
            fun fromRaw(raw: String?): State =
                entries.firstOrNull { it.rawValue == raw } ?: FAILED
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): InstanceAiJob {
            val citesArr = obj.optJSONArray("citations")
            val citations = citesArr?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let(InstanceAiCitation::fromJson)
                }
            } ?: emptyList()
            val err = obj.optJSONObject("error")
            return InstanceAiJob(
                id = obj.getString("id"),
                kind = obj.optString("kind", ""),
                scopeKey = obj.optString("scopeKey", ""),
                clientRequestId = obj.optString("clientRequestId", ""),
                threadId = obj.optStringOrNull("threadId"),
                runId = obj.optStringOrNull("runId"),
                state = State.fromRaw(obj.optString("state")),
                content = obj.optString("content", ""),
                citations = citations,
                receipt = InstanceAiReceipt.fromJson(obj.optJSONObject("receipt")),
                tool = InstanceAiToolEvent.fromJson(obj.optJSONObject("tool")),
                errorCode = err?.optStringOrNull("code"),
                errorMessage = err?.optStringOrNull("message"),
            )
        }
    }
}

sealed interface ReaderAiDestination {
    enum class Source(val rawValue: String) {
        DEVICE("device"),
        INSTANCE("instance"),
        ;

        companion object {
            fun fromRaw(raw: String?): Source =
                if (raw == "instance") INSTANCE else DEVICE
        }
    }

    val source: Source
    val destinationId: String

    data class Device(
        val connectionId: String,
        override val destinationId: String,
        val modelId: String,
        val upstreamId: String,
    ) : ReaderAiDestination {
        override val source: Source = Source.DEVICE
    }

    data class Instance(
        val account: ServerAccount,
        val modelId: String,
        override val destinationId: String,
    ) : ReaderAiDestination {
        override val source: Source = Source.INSTANCE
    }

    fun toJson(): JSONObject = JSONObject().apply {
        when (this@ReaderAiDestination) {
            is Device -> {
                put("type", "device")
                put("connectionId", connectionId)
                put("destinationId", destinationId)
                put("modelId", modelId)
                put("upstreamId", upstreamId)
            }
            is Instance -> {
                put("type", "instance")
                put("instanceUrl", account.instanceUrl)
                put("userId", account.userId)
                put("modelId", modelId)
                put("destinationId", destinationId)
            }
        }
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderAiDestination? {
            if (obj == null) return null
            return when (obj.optString("type")) {
                "device" -> Device(
                    connectionId = obj.optString("connectionId", "").ifEmpty { return null },
                    destinationId = obj.optString("destinationId", ""),
                    modelId = obj.optString("modelId", "").ifEmpty { return null },
                    upstreamId = obj.optString("upstreamId", ""),
                )
                "instance" -> Instance(
                    account = ServerAccount(
                        instanceUrl = obj.optString("instanceUrl", "").ifEmpty { return null },
                        userId = obj.optString("userId", "").ifEmpty { return null },
                    ),
                    modelId = obj.optString("modelId", ""),
                    destinationId = obj.optString("destinationId", ""),
                )
                else -> null
            }
        }
    }
}

data class ReaderAiOption(
    val destination: ReaderAiDestination,
    val name: String,
    val connectionName: String,
) {
    val modelId: String
        get() = when (destination) {
            is ReaderAiDestination.Device -> destination.upstreamId
            is ReaderAiDestination.Instance -> destination.modelId
        }

    val id: String
        get() = when (destination) {
            is ReaderAiDestination.Device -> "device:${destination.modelId}"
            is ReaderAiDestination.Instance ->
                "instance:${destination.account.instanceUrl}:${destination.account.userId}:${destination.modelId}"
        }
}

sealed interface ReaderAiCommandChoice {
    data class Device(val id: String) : ReaderAiCommandChoice
    data class Instance(val account: ServerAccount, val id: String) : ReaderAiCommandChoice
}

data class ReaderAiMessage(
    val id: String? = null,
    val role: Role,
    val revisionGroupId: String? = null,
    val revision: Int? = null,
    val content: String,
    val context: ReaderAiContext? = null,
    val citations: List<InstanceAiCitation> = emptyList(),
    val receipt: InstanceAiReceipt? = null,
    val retry: InstanceAiRetryRecipe? = null,
    val aborted: Boolean = false,
    val selected: Boolean? = null,
) {
    enum class Role(val rawValue: String) {
        SYSTEM("system"),
        USER("user"),
        ASSISTANT("assistant"),
        ;

        companion object {
            fun fromRaw(raw: String?): Role = when (raw) {
                "user" -> USER
                "system" -> SYSTEM
                else -> ASSISTANT
            }
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        if (id != null) put("id", id)
        put("role", role.rawValue)
        if (revisionGroupId != null) put("revisionGroupId", revisionGroupId)
        if (revision != null) put("revision", revision)
        put("content", content)
        if (context != null) put("context", context.toJson())
        if (citations.isNotEmpty()) {
            put("citations", JSONArray().apply { citations.forEach { put(it.toJson()) } })
        }
        if (receipt != null) put("receipt", receipt.toJson())
        if (retry != null) put("retry", retry.toJson())
        put("aborted", aborted)
        if (selected != null) put("selected", selected)
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderAiMessage? = runCatching {
            val citesArr = obj.optJSONArray("citations")
            val citations = citesArr?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let(InstanceAiCitation::fromJson)
                }
            } ?: emptyList()
            ReaderAiMessage(
                id = obj.optStringOrNull("id"),
                role = Role.fromRaw(obj.optString("role")),
                revisionGroupId = obj.optStringOrNull("revisionGroupId"),
                revision = obj.optIntOrNull("revision"),
                content = obj.optString("content", ""),
                context = ReaderAiContext.fromJson(obj.optJSONObject("context")),
                citations = citations,
                receipt = InstanceAiReceipt.fromJson(obj.optJSONObject("receipt")),
                retry = InstanceAiRetryRecipe.fromJson(obj.optJSONObject("retry")),
                aborted = obj.optBoolean("aborted", false),
                selected = if (obj.has("selected") && !obj.isNull("selected")) obj.optBoolean("selected") else null,
            )
        }.getOrNull()
    }
}

data class ReaderAiPending(
    val id: String,
    val message: ReaderAiMessage,
    val instancePromptId: String? = null,
    val jobId: String? = null,
    val runId: String? = null,
    val readingScope: String = "to_here",
    val enabledTools: List<String> = ReaderAiConstants.serverToolNames,
    val assistantModeId: String? = null,
    val assistantModePrompt: String? = null,
    val regenerate: Boolean? = null,
    val editMessageId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("message", message.toJson())
        if (instancePromptId != null) put("instancePromptId", instancePromptId)
        if (jobId != null) put("jobId", jobId)
        if (runId != null) put("runId", runId)
        put("readingScope", readingScope)
        put("enabledTools", JSONArray(enabledTools))
        if (assistantModeId != null) put("assistantModeId", assistantModeId)
        if (assistantModePrompt != null) put("assistantModePrompt", assistantModePrompt)
        if (regenerate != null) put("regenerate", regenerate)
        if (editMessageId != null) put("editMessageId", editMessageId)
    }

    companion object {
        fun fromJson(obj: JSONObject?): ReaderAiPending? {
            if (obj == null) return null
            val msg = obj.optJSONObject("message")?.let(ReaderAiMessage::fromJson) ?: return null
            val toolsArr = obj.optJSONArray("enabledTools")
            val tools = toolsArr?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotEmpty) }
            } ?: ReaderAiConstants.serverToolNames
            return ReaderAiPending(
                id = obj.optString("id", "").ifEmpty { return null },
                message = msg,
                instancePromptId = obj.optStringOrNull("instancePromptId"),
                jobId = obj.optStringOrNull("jobId"),
                runId = obj.optStringOrNull("runId"),
                readingScope = obj.optString("readingScope", "to_here"),
                enabledTools = tools,
                assistantModeId = obj.optStringOrNull("assistantModeId"),
                assistantModePrompt = obj.optStringOrNull("assistantModePrompt"),
                regenerate = if (obj.has("regenerate") && !obj.isNull("regenerate")) obj.optBoolean("regenerate") else null,
                editMessageId = obj.optStringOrNull("editMessageId"),
            )
        }
    }
}

data class ReaderAiConversation(
    val id: String,
    val scopeKey: String,
    val destination: ReaderAiDestination,
    val title: String? = null,
    val modelName: String? = null,
    val messages: List<ReaderAiMessage> = emptyList(),
    val serverThreadId: String? = null,
    val updatedAt: Long? = null,
    val settings: InstanceAiConversationSettings? = null,
    val pending: ReaderAiPending? = null,
    val acknowledgement: String? = null,
    val serverBacked: Boolean = false,
    val ownerScope: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("scopeKey", scopeKey)
        put("destination", destination.toJson())
        if (title != null) put("title", title)
        if (modelName != null) put("modelName", modelName)
        put("messages", JSONArray().apply { messages.forEach { put(it.toJson()) } })
        if (serverThreadId != null) put("serverThreadId", serverThreadId)
        if (updatedAt != null) put("updatedAt", updatedAt)
        if (settings != null) put("settings", settings.toJson())
        if (pending != null) put("pending", pending.toJson())
        if (acknowledgement != null) put("acknowledgement", acknowledgement)
        put("serverBacked", serverBacked)
        ownerScope?.let { put("ownerScope", it) }
    }

    companion object {
        fun fromServerMessage(message: InstanceAiMessage): ReaderAiMessage = ReaderAiMessage(
            id = message.id,
            role = ReaderAiMessage.Role.fromRaw(message.role),
            revisionGroupId = message.revisionGroupId,
            revision = message.revision,
            content = message.content,
            context = message.retry?.context,
            citations = message.citations,
            receipt = message.context,
            retry = message.retry,
            aborted = message.aborted,
        )

        fun fromServerThread(
            thread: InstanceAiThread,
            scopeKey: String,
            account: ServerAccount,
            modelName: String?,
        ): ReaderAiConversation = ReaderAiConversation(
            id = thread.id,
            scopeKey = scopeKey,
            destination = ReaderAiDestination.Instance(
                account = account,
                modelId = thread.settings.modelId.orEmpty(),
                destinationId = thread.settings.destinationId.orEmpty(),
            ),
            title = thread.title,
            modelName = modelName,
            messages = emptyList(),
            serverThreadId = thread.id,
            updatedAt = thread.updatedAt,
            settings = InstanceAiConversationSettings(
                readingScope = thread.settings.readingScope,
                enabledTools = thread.settings.enabledTools,
                assistantModeId = thread.settings.assistantModeId ?: "assistant",
                destinationId = thread.settings.destinationId,
            ).normalized(),
            serverBacked = true,
        )

        fun fromServerThreadDetail(
            detail: InstanceAiThreadDetail,
            scopeKey: String,
            account: ServerAccount,
            modelName: String?,
        ): ReaderAiConversation = ReaderAiConversation(
            id = detail.id,
            scopeKey = scopeKey,
            destination = ReaderAiDestination.Instance(
                account = account,
                modelId = detail.settings.modelId.orEmpty(),
                destinationId = detail.settings.destinationId.orEmpty(),
            ),
            title = detail.title,
            modelName = modelName,
            messages = detail.messages.map(::fromServerMessage),
            serverThreadId = detail.id,
            updatedAt = detail.updatedAt,
            settings = InstanceAiConversationSettings(
                readingScope = detail.settings.readingScope,
                enabledTools = detail.settings.enabledTools,
                assistantModeId = detail.settings.assistantModeId ?: "assistant",
                destinationId = detail.settings.destinationId,
            ).normalized(),
            serverBacked = true,
        )

        fun fromJson(obj: JSONObject): ReaderAiConversation? = runCatching {
            val dest = ReaderAiDestination.fromJson(obj.optJSONObject("destination")) ?: return@runCatching null
            val msgArr = obj.optJSONArray("messages")
            val messages = msgArr?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let(ReaderAiMessage::fromJson)
                }
            } ?: emptyList()
            ReaderAiConversation(
                id = obj.getString("id"),
                scopeKey = obj.getString("scopeKey"),
                destination = dest,
                title = obj.optStringOrNull("title"),
                modelName = obj.optStringOrNull("modelName"),
                messages = messages,
                serverThreadId = obj.optStringOrNull("serverThreadId"),
                updatedAt = obj.optLongOrNull("updatedAt"),
                settings = obj.optJSONObject("settings")?.let(InstanceAiConversationSettings::fromJson),
                pending = ReaderAiPending.fromJson(obj.optJSONObject("pending")),
                acknowledgement = obj.optStringOrNull("acknowledgement"),
                serverBacked = obj.optBoolean("serverBacked", false),
                ownerScope = obj.optStringOrNull("ownerScope"),
            )
        }.getOrNull()
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).takeIf { it.isNotEmpty() } else null

private fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) optInt(key) else null

private fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key) else null
