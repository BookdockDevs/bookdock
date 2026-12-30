package app.bookdock.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.ui.theme.BookdockTheme
import coil3.compose.AsyncImage
import coil3.request.ImageRequest

/**
 * Renders a provider or model brand icon using the bundled SVG assets under
 * `assets/ai-icons/`, matching iOS `AIBrandIcon.swift` and Web `aiBrandIcons.ts`.
 * Shared between TTS and AI Assistant features.
 */
@Composable
fun AIBrandIcon(
    name: String?,
    modifier: Modifier = Modifier,
    modelId: String? = null,
    provider: String? = null,
    size: Dp = 28.dp,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val candidates = remember(name, modelId, provider) {
        val isModelRow = !modelId.isNullOrBlank()
        val includeProvider = !(isModelRow && provider.equals("openai", ignoreCase = true))
        listOfNotNull(name, modelId, if (includeProvider) provider else null)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
    val rule = remember(candidates) {
        resolveBrandRule(candidates)
    }
    val monogram = remember(candidates) {
        val base = candidates.firstOrNull() ?: "AI"
        val words = base.split(' ', '\t', '/', '_', '-').filter { it.isNotEmpty() }
        if (words.size > 1) {
            "${words[0].first()}${words[1].first()}".uppercase()
        } else {
            base.take(2).uppercase()
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.surfaceMuted)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        if (rule != null) {
            val request = remember(context, rule.assetFile) {
                ImageRequest.Builder(context)
                    .data("file:///android_asset/ai-icons/${rule.assetFile}")
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = if (rule.monochrome) ColorFilter.tint(colors.ink) else null,
                modifier = Modifier
                    .size(size)
                    .padding(size * 0.16f),
            )
        } else {
            Text(
                text = monogram,
                fontSize = maxOf(9f, size.value * 0.36f).sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
    }
}

private data class AIBrandRule(
    val assetFile: String,
    val regex: Regex,
    val monochrome: Boolean,
)

private val AI_BRAND_RULES: List<AIBrandRule> = listOf(
    AIBrandRule("azure.svg", Regex("azure", RegexOption.IGNORE_CASE), false),
    AIBrandRule("openai.svg", Regex("""openai|gpt(?:-|\s|$)|\bo[1-9](?:-|\s|$)""", RegexOption.IGNORE_CASE), true),
    AIBrandRule("gemini-color.svg", Regex("gemini", RegexOption.IGNORE_CASE), false),
    AIBrandRule("claude-color.svg", Regex("claude", RegexOption.IGNORE_CASE), false),
    AIBrandRule("anthropic.svg", Regex("anthropic", RegexOption.IGNORE_CASE), true),
    AIBrandRule("deepseek-color.svg", Regex("deepseek", RegexOption.IGNORE_CASE), false),
    AIBrandRule("qwen-color.svg", Regex("qwen|qwq|qvq|dashscope", RegexOption.IGNORE_CASE), false),
    AIBrandRule("doubao-color.svg", Regex("doubao|豆包", RegexOption.IGNORE_CASE), false),
    AIBrandRule("zhipu-color.svg", Regex("zhipu|智谱|glm", RegexOption.IGNORE_CASE), false),
    AIBrandRule("kimi-color.svg", Regex("kimi|moonshot|月之暗面", RegexOption.IGNORE_CASE), false),
    AIBrandRule("lmstudio.svg", Regex("""lm\s*studio|lmstudio""", RegexOption.IGNORE_CASE), true),
    AIBrandRule("openrouter.svg", Regex("openrouter", RegexOption.IGNORE_CASE), true),
    AIBrandRule("siliconflow-color.svg", Regex("siliconflow|silicon cloud|硅基", RegexOption.IGNORE_CASE), false),
    AIBrandRule("minimax-color.svg", Regex("minimax|mini max", RegexOption.IGNORE_CASE), false),
    AIBrandRule("mimo.svg", Regex("mimo|xiaomi|小米", RegexOption.IGNORE_CASE), true),
    AIBrandRule("ollama.svg", Regex("ollama", RegexOption.IGNORE_CASE), true),
    AIBrandRule("mistral-color.svg", Regex("mistral", RegexOption.IGNORE_CASE), false),
    AIBrandRule("alibabacloud.svg", Regex("alibaba|aliyun|百炼", RegexOption.IGNORE_CASE), false),
    AIBrandRule("volcengine.svg", Regex("volcengine|火山", RegexOption.IGNORE_CASE), false),
)

private fun resolveBrandRule(candidates: List<String>): AIBrandRule? {
    for (value in candidates) {
        for (rule in AI_BRAND_RULES) {
            if (rule.regex.containsMatchIn(value)) return rule
        }
    }
    return null
}
