package app.bookdock.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.InstanceAiCitation
import app.bookdock.android.ui.theme.BookdockTheme

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<String>) : MdBlock
    data class Blockquote(val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

/**
 * Renders AI response Markdown with tappable `【n】` citation badges,
 * mirroring iOS `AIMarkdownView.swift` and `MarkdownBlockView.swift`.
 */
@Composable
fun AiMarkdownView(
    content: String,
    modifier: Modifier = Modifier,
    citations: List<InstanceAiCitation> = emptyList(),
    onCitationTap: ((InstanceAiCitation) -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val clipboard = LocalClipboardManager.current
    val blocks = remember(content) { parseMarkdownBlocks(content) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val (size, weight) = when (block.level) {
                        1 -> 18.sp to FontWeight.Bold
                        2 -> 16.sp to FontWeight.SemiBold
                        3 -> 14.5.sp to FontWeight.SemiBold
                        else -> 14.sp to FontWeight.Medium
                    }
                    MdInlineText(
                        text = block.text,
                        citations = citations,
                        onCitationTap = onCitationTap,
                        fontSize = size,
                        fontWeight = weight,
                        lineHeight = (size.value * 1.4f).sp,
                        color = colors.ink,
                        modifier = Modifier.padding(top = if (block.level <= 2) 4.dp else 1.dp),
                    )
                }
                is MdBlock.Paragraph -> {
                    MdInlineText(
                        text = block.text,
                        citations = citations,
                        onCitationTap = onCitationTap,
                        fontSize = 14.5.sp,
                        lineHeight = 22.sp,
                        color = colors.ink,
                    )
                }
                is MdBlock.ListBlock -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEachIndexed { offset, item ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = if (block.ordered) "${block.start + offset}." else "•",
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.widthIn(min = if (block.ordered) 18.dp else 10.dp),
                                )
                                MdInlineText(
                                    text = item,
                                    citations = citations,
                                    onCitationTap = onCitationTap,
                                    fontSize = 14.5.sp,
                                    lineHeight = 21.sp,
                                    color = colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                is MdBlock.Blockquote -> {
                    Row(
                        modifier = Modifier.padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(min = 3.dp, max = 3.dp)
                                .height(20.dp)
                                .clip(RoundedCornerShape(1.5.dp))
                                .background(colors.inkTertiary.copy(alpha = 0.5f)),
                        )
                        MdInlineText(
                            text = block.text,
                            citations = citations,
                            onCitationTap = onCitationTap,
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is MdBlock.Code -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(BookdockShapeTokens.control)
                            .background(colors.surfaceMuted)
                            .border(0.5.dp, colors.cardBorder, BookdockShapeTokens.control),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.ink.copy(alpha = 0.04f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = block.language.ifEmpty { "code" },
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.inkSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.ai_copy_code),
                                tint = colors.inkSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { clipboard.setText(AnnotatedString(block.code)) },
                            )
                        }
                        SelectionContainer {
                            Text(
                                text = block.code,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                                color = colors.ink,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp),
                            )
                        }
                    }
                }
                is MdBlock.Table -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .clip(RoundedCornerShape(8.dp))
                            .border(0.5.dp, colors.cardBorder, RoundedCornerShape(8.dp)),
                    ) {
                        Column {
                            Row(modifier = Modifier.background(colors.surfaceMuted)) {
                                block.header.forEach { cell ->
                                    MdInlineText(
                                        text = cell,
                                        citations = citations,
                                        onCitationTap = onCitationTap,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        lineHeight = 17.sp,
                                        color = colors.ink,
                                        modifier = Modifier
                                            .widthIn(min = 72.dp, max = 200.dp)
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                    )
                                }
                            }
                            block.rows.forEach { row ->
                                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                                Row {
                                    block.header.indices.forEach { col ->
                                        MdInlineText(
                                            text = row.getOrNull(col).orEmpty(),
                                            citations = citations,
                                            onCitationTap = onCitationTap,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp,
                                            color = colors.ink,
                                            modifier = Modifier
                                                .widthIn(min = 72.dp, max = 200.dp)
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                MdBlock.Rule -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 2.dp),
                        thickness = 0.5.dp,
                        color = colors.hairline,
                    )
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun MdInlineText(
    text: String,
    citations: List<InstanceAiCitation>,
    onCitationTap: ((InstanceAiCitation) -> Unit)?,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    val colors = BookdockTheme.colors
    val annotated = remember(text, citations, color, colors.surfaceMuted) {
        buildInlineAnnotatedString(text, citations, colors.ink, colors.surfaceMuted)
    }
    val style = TextStyle(
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        lineHeight = lineHeight,
    )
    if (citations.isEmpty() || onCitationTap == null || !text.contains('【')) {
        Text(text = annotated, style = style, modifier = modifier)
    } else {
        ClickableText(
            text = annotated,
            style = style,
            modifier = modifier,
            onClick = { offset ->
                val hit = annotated.getStringAnnotations(tag = CITE_TAG, start = offset, end = offset).firstOrNull()
                val idx = hit?.item?.toIntOrNull()?.minus(1) ?: return@ClickableText
                citations.getOrNull(idx)?.let(onCitationTap)
            },
        )
    }
}

private const val CITE_TAG = "bookdock_cite"
private val INLINE_TOKEN_REGEX = Regex("""【(\d+)】|`([^`]+)`|\*\*([^*]+)\*\*|\*([^*]+)\*""")

private fun buildInlineAnnotatedString(
    raw: String,
    citations: List<InstanceAiCitation>,
    ink: Color,
    codeBg: Color,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(raw)) {
        if (match.range.first > cursor) {
            append(raw.substring(cursor, match.range.first))
        }
        val citeNumStr = match.groups[1]?.value
        val codeStr = match.groups[2]?.value
        val boldStr = match.groups[3]?.value
        val italicStr = match.groups[4]?.value
        when {
            citeNumStr != null -> {
                val num = citeNumStr.toIntOrNull()
                if (num != null && num in 1..citations.size) {
                    pushStringAnnotation(tag = CITE_TAG, annotation = num.toString())
                    withStyle(
                        SpanStyle(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = ink.copy(alpha = 0.78f),
                            background = codeBg,
                        ),
                    ) {
                        append("[$num]")
                    }
                    pop()
                }
            }
            codeStr != null -> {
                withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        background = codeBg,
                    ),
                ) {
                    append(codeStr)
                }
            }
            boldStr != null -> {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(boldStr)
                }
            }
            italicStr != null -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(italicStr)
                }
            }
        }
        cursor = match.range.last + 1
    }
    if (cursor < raw.length) {
        append(raw.substring(cursor))
    }
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            val fenceChar = trimmed[0]
            val fenceLen = trimmed.takeWhile { it == fenceChar }.length
            if (fenceLen >= 3) {
                val lang = trimmed.substring(fenceLen).trim()
                val closing = fenceChar.toString().repeat(fenceLen)
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size) {
                    if (lines[i].trim().startsWith(closing)) {
                        i++
                        break
                    }
                    codeLines.add(lines[i])
                    i++
                }
                blocks.add(MdBlock.Code(lang, codeLines.joinToString("\n")))
                continue
            }
        }
        if (trimmed.startsWith('#')) {
            val level = trimmed.takeWhile { it == '#' }.length
            if (level in 1..6 && trimmed.length > level && (trimmed[level] == ' ' || trimmed[level] == '\t')) {
                blocks.add(MdBlock.Heading(level, trimmed.substring(level).trim()))
                i++
                continue
            }
        }
        if (isHorizontalRule(trimmed)) {
            blocks.add(MdBlock.Rule)
            i++
            continue
        }
        if (trimmed.startsWith('>')) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size) {
                val c = lines[i].trim()
                if (!c.startsWith('>')) break
                quoteLines.add(c.removePrefix(">").removePrefix(" "))
                i++
            }
            blocks.add(MdBlock.Blockquote(quoteLines.joinToString("\n")))
            continue
        }
        if (trimmed.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
            val header = splitTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size) {
                val c = lines[i].trim()
                if (c.isEmpty() || !c.contains('|')) break
                rows.add(splitTableRow(c))
                i++
            }
            blocks.add(MdBlock.Table(header, rows))
            continue
        }
        val listStart = parseListMarker(trimmed)
        if (listStart != null) {
            val ordered = listStart.first
            val start = listStart.second
            val items = mutableListOf<String>()
            while (i < lines.size) {
                val marker = parseListMarker(lines[i].trim())
                if (marker == null || marker.first != ordered) break
                items.add(marker.third)
                i++
            }
            blocks.add(MdBlock.ListBlock(ordered, start, items))
            continue
        }
        val para = mutableListOf<String>()
        while (i < lines.size) {
            val c = lines[i].trim()
            if (c.isEmpty() || c.startsWith("```") || c.startsWith("~~~") || c.startsWith('>') ||
                isHorizontalRule(c) || parseListMarker(c) != null
            ) {
                break
            }
            if (c.startsWith('#')) {
                val level = c.takeWhile { it == '#' }.length
                if (level in 1..6 && c.length > level && (c[level] == ' ' || c[level] == '\t')) break
            }
            para.add(lines[i])
            i++
        }
        if (para.isNotEmpty()) blocks.add(MdBlock.Paragraph(para.joinToString("\n"))) else i++
    }
    return blocks
}

private fun isHorizontalRule(trimmed: String): Boolean {
    val stripped = trimmed.filter { !it.isWhitespace() }
    return stripped.length >= 3 && (stripped.all { it == '-' } || stripped.all { it == '*' } || stripped.all { it == '_' })
}

private fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    return t.contains('-') && t.all { it == '|' || it == '-' || it == ':' || it.isWhitespace() }
}

private fun splitTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

private fun parseListMarker(trimmed: String): Triple<Boolean, Int, String>? {
    if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
        return Triple(false, 1, trimmed.substring(2))
    }
    val digits = trimmed.takeWhile { it.isDigit() }
    if (digits.isNotEmpty()) {
        val num = digits.toIntOrNull() ?: return null
        val rest = trimmed.substring(digits.length)
        if (rest.startsWith(". ") || rest.startsWith(") ")) {
            return Triple(true, num, rest.substring(2))
        }
    }
    return null
}
