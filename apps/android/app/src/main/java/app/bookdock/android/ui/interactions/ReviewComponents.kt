package app.bookdock.android.ui.interactions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.bookdock.android.R
import app.bookdock.android.model.ReviewSummary
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.theme.BookdockTheme
import coil3.compose.AsyncImage
import java.util.Locale
import kotlin.math.round

private val StarGold = Color(0xFFFF9500)

val LocalAvatarPeek = compositionLocalOf<((String) -> ByteArray?)?> { null }
val LocalContentImagePeek = compositionLocalOf<((String) -> ByteArray?)?> { null }

@Composable
fun UserAvatarCircle(
    name: String,
    avatarKey: String?,
    size: Dp = 32.dp,
    overrideBytes: ByteArray? = null,
    loadAvatarBytes: (suspend (String) -> ByteArray?)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val peek = LocalAvatarPeek.current
    var remoteBytes by remember(avatarKey) {
        mutableStateOf(
            if (overrideBytes == null && !avatarKey.isNullOrBlank()) peek?.invoke(avatarKey) else null,
        )
    }
    LaunchedEffect(avatarKey, overrideBytes) {
        if (overrideBytes == null && remoteBytes == null && !avatarKey.isNullOrBlank() && loadAvatarBytes != null) {
            remoteBytes = runCatching { loadAvatarBytes(avatarKey) }.getOrNull()
        }
    }
    val bytes = overrideBytes ?: remoteBytes
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.surfaceMuted),
        contentAlignment = Alignment.Center,
    ) {
        if (bytes != null && bytes.isNotEmpty()) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val density = androidx.compose.ui.platform.LocalDensity.current
            val sizePx = with(density) { size.roundToPx() }.coerceAtLeast(1)
            val cacheKey = if (overrideBytes == null && !avatarKey.isNullOrBlank()) {
                "avatar:$avatarKey:$sizePx"
            } else {
                "avatar-bytes:${bytes.contentHashCode()}:$sizePx"
            }
            val request = remember(bytes, cacheKey, sizePx) {
                coil3.request.ImageRequest.Builder(context)
                    .data(bytes)
                    .size(sizePx)
                    .memoryCacheKey(cacheKey)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val currentLocale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
            Text(
                text = name.trim().take(1).uppercase(currentLocale).ifEmpty { "?" },
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.inkSecondary,
                maxLines = 1,
            )
        }
    }
}

/**
 * Half-star rating bar mirroring iOS `StarRatingView`.
 */
@Composable
fun StarRatingView(
    rating: Double?,
    starSize: Dp = 16.dp,
    maxRating: Int = 5,
    onRatingChange: ((Double) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val effective = rating ?: 0.0
    val ratingLabel = stringResource(R.string.review_rating)
    val noRating = stringResource(R.string.review_no_rating)
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = if (rating != null) {
                "$ratingLabel ${String.format(Locale.US, "%.1f", rating)}"
            } else {
                "$ratingLabel $noRating"
            }
        },
        horizontalArrangement = Arrangement.spacedBy(if (onRatingChange != null) 6.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (index in 1..maxRating) {
            val threshold = index.toDouble()
            val icon = when {
                effective >= threshold -> Icons.Filled.Star
                effective >= threshold - 0.5 -> Icons.AutoMirrored.Filled.StarHalf
                else -> Icons.Outlined.StarOutline
            }
            val tint = if (effective >= threshold - 0.5) StarGold else colors.inkSecondary.copy(alpha = 0.35f)
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(starSize)
                    .then(
                        if (onRatingChange != null) {
                            Modifier.pointerInput(index, starSize) {
                                detectTapGestures { offset ->
                                    val halfThreshold = size.width * 0.5f
                                    val tapped = if (offset.x < halfThreshold) index - 0.5 else index.toDouble()
                                    onRatingChange(tapped)
                                }
                            }
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}

/**
 * Average score & 5★–1★ distribution card mirroring iOS `RatingDistributionView`.
 */
@Composable
fun RatingDistributionView(
    summary: ReviewSummary,
    containerColor: Color = BookdockTheme.colors.surface,
    showBorder: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val starCounts = remember(summary.distribution) {
        val counts = mutableMapOf(5 to 0, 4 to 0, 3 to 0, 2 to 0, 1 to 0)
        for (bucket in summary.distribution) {
            val star = when {
                bucket.rating > 4.0 -> 5
                bucket.rating > 3.0 -> 4
                bucket.rating > 2.0 -> 3
                bucket.rating > 1.0 -> 2
                else -> 1
            }
            counts[star] = (counts[star] ?: 0) + bucket.count
        }
        listOf(5, 4, 3, 2, 1).map { it to (counts[it] ?: 0) }
    }
    val totalRated = remember(starCounts, summary.count) {
        maxOf(starCounts.sumOf { it.second }, summary.count)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        contentColor = colors.ink,
        border = if (showBorder) androidx.compose.foundation.BorderStroke(0.5.dp, colors.cardBorder) else null,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Column(
                modifier = Modifier.widthIn(min = 74.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (summary.average != null) {
                    Text(
                        text = String.format(Locale.US, "%.1f", summary.average),
                        fontSize = 32.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    )
                    StarRatingView(
                        rating = round(summary.average * 2.0) / 2.0,
                        starSize = 12.dp,
                    )
                } else {
                    Text(
                        text = "—",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.inkSecondary,
                    )
                }
                Text(
                    text = stringResource(R.string.review_ratings_count_fmt, summary.count),
                    fontSize = 11.sp,
                    color = colors.inkSecondary,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((stars, count) in starCounts) {
                    val ratio = if (totalRated > 0) count.toFloat() / totalRated.toFloat() else 0f
                    Row(
                        modifier = Modifier.height(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${stars}★",
                            fontSize = 11.sp,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.End,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(22.dp),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(colors.ink.copy(alpha = if (colors.isDark) 0.14f else 0.08f)),
                        ) {
                            if (count > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(ratio.coerceIn(0.03f, 1f))
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(StarGold.copy(alpha = 0.85f)),
                                )
                            }
                        }
                        Text(
                            text = "$count",
                            fontSize = 11.sp,
                            color = colors.inkTertiary,
                            textAlign = TextAlign.End,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(22.dp),
                        )
                    }
                }
            }
        }
    }
}

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val lines: List<String>) : MdBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<String>) : MdBlock
    data class Blockquote(val lines: List<String>) : MdBlock
    data class Code(val language: String, val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data class Image(val fileId: String, val alt: String) : MdBlock
    data object Rule : MdBlock
}

private val ContentFileImageLineRegex = Regex("""^!\[([^\]]*)\]\(<?/api/v1/content-files/(cfile_[A-Za-z0-9_-]{21})>?(?:\s+["'][^"']*["'])?\)$""")
private val HeadingRegex = Regex("""^(#{1,6})\s+(.+)$""")
private val OrderedListRegex = Regex("""^(\d+)\.\s+(.*)$""")
private val UnorderedListRegex = Regex("""^[-*+]\s+(.*)$""")
private val RuleRegex = Regex("""^(?:---|\*\*\*|___)\s*$""")

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").split('\n')
    val blocks = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        // Code fence
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val buf = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                buf.add(lines[i])
                i++
            }
            if (i < lines.size) i++
            blocks.add(MdBlock.Code(lang, buf.joinToString("\n")))
            continue
        }
        // Rule
        if (RuleRegex.matches(trimmed)) {
            blocks.add(MdBlock.Rule)
            i++
            continue
        }
        // Standalone managed image
        ContentFileImageLineRegex.matchEntire(trimmed)?.let { m ->
            blocks.add(MdBlock.Image(fileId = m.groupValues[2], alt = m.groupValues[1]))
            i++
            continue
        }
        // Heading
        HeadingRegex.matchEntire(trimmed)?.let { m ->
            blocks.add(MdBlock.Heading(level = m.groupValues[1].length, text = m.groupValues[2].trim()))
            i++
            continue
        }
        // Blockquote
        if (trimmed.startsWith(">")) {
            val buf = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                buf.add(lines[i].trim().removePrefix(">").trimStart())
                i++
            }
            blocks.add(MdBlock.Blockquote(buf))
            continue
        }
        // Unordered list
        if (UnorderedListRegex.matches(trimmed)) {
            val items = mutableListOf<String>()
            while (i < lines.size) {
                val m = UnorderedListRegex.matchEntire(lines[i].trim()) ?: break
                items.add(m.groupValues[1])
                i++
            }
            blocks.add(MdBlock.ListBlock(ordered = false, start = 1, items = items))
            continue
        }
        // Ordered list
        OrderedListRegex.matchEntire(trimmed)?.let { first ->
            val start = first.groupValues[1].toIntOrNull() ?: 1
            val items = mutableListOf<String>()
            while (i < lines.size) {
                val m = OrderedListRegex.matchEntire(lines[i].trim()) ?: break
                items.add(m.groupValues[2])
                i++
            }
            blocks.add(MdBlock.ListBlock(ordered = true, start = start, items = items))
            continue
        }
        // Table
        if (trimmed.contains('|') && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("""^\|?[\s:|-]+\|?$"""))) {
            val header = splitTableRow(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            blocks.add(MdBlock.Table(header, rows))
            continue
        }
        // Paragraph
        val buf = mutableListOf<String>()
        while (i < lines.size) {
            val cur = lines[i].trim()
            if (cur.isEmpty() || cur.startsWith("```") || RuleRegex.matches(cur) ||
                ContentFileImageLineRegex.matches(cur) || HeadingRegex.matches(cur) ||
                cur.startsWith(">") || UnorderedListRegex.matches(cur) || OrderedListRegex.matches(cur)
            ) {
                break
            }
            buf.add(lines[i])
            i++
        }
        if (buf.isNotEmpty()) blocks.add(MdBlock.Paragraph(buf))
    }
    return blocks
}

private fun splitTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

private fun renderInlineMarkdown(text: String, codeBg: Color, linkColor: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    val start = length
                    append(text.substring(i + 2, end))
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
                    i = end + 2
                } else {
                    append(text[i]); i++
                }
            }
            text.startsWith("~~", i) -> {
                val end = text.indexOf("~~", i + 2)
                if (end > i + 2) {
                    val start = length
                    append(text.substring(i + 2, end))
                    addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), start, length)
                    i = end + 2
                } else {
                    append(text[i]); i++
                }
            }
            text[i] == '*' && (i + 1 < text.length && text[i + 1] != ' ') -> {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    val start = length
                    append(text.substring(i + 1, end))
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
                    i = end + 1
                } else {
                    append(text[i]); i++
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    val start = length
                    append(text.substring(i + 1, end))
                    addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg), start, length)
                    i = end + 1
                } else {
                    append(text[i]); i++
                }
            }
            text[i] == '[' -> {
                val closeBracket = text.indexOf(']', i + 1)
                val openParen = if (closeBracket > 0 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') closeBracket + 1 else -1
                val closeParen = if (openParen > 0) text.indexOf(')', openParen + 1) else -1
                if (closeBracket > i && openParen > 0 && closeParen > openParen) {
                    val label = text.substring(i + 1, closeBracket)
                    val start = length
                    append(label)
                    addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), start, length)
                    i = closeParen + 1
                } else {
                    append(text[i]); i++
                }
            }
            else -> {
                append(text[i]); i++
            }
        }
    }
}

/**
 * Block-level Markdown renderer mirroring iOS `MarkdownBlockView`.
 * Supports headings, paragraphs, lists, blockquotes, code blocks, tables, rules,
 * inline formatting, and managed `/api/v1/content-files/cfile_...` images with lightbox.
 */
@Composable
fun MarkdownBlockView(
    content: String,
    fontSize: TextUnit = 14.5.sp,
    loadContentImage: (suspend (String) -> ByteArray?)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val blocks = remember(content) { parseMarkdownBlocks(content) }
    val codeBg = colors.surfaceMuted
    val linkColor = Color(0xFF0A84FF)
    var lightboxBytes by remember { mutableStateOf<ByteArray?>(null) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> (fontSize.value + 6f).sp
                        2 -> (fontSize.value + 4f).sp
                        3 -> (fontSize.value + 2f).sp
                        else -> fontSize
                    }
                    Text(
                        text = renderInlineMarkdown(block.text, codeBg, linkColor),
                        fontSize = size,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                        modifier = Modifier.padding(top = if (block.level <= 2) 4.dp else 2.dp),
                    )
                }
                is MdBlock.Paragraph -> {
                    Text(
                        text = renderInlineMarkdown(block.lines.joinToString("\n"), codeBg, linkColor),
                        fontSize = fontSize,
                        lineHeight = (fontSize.value * 1.55f).sp,
                        color = colors.ink,
                    )
                }
                is MdBlock.ListBlock -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        block.items.forEachIndexed { offset, item ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (block.ordered) "${block.start + offset}." else "•",
                                    fontSize = fontSize,
                                    color = colors.inkSecondary,
                                )
                                Text(
                                    text = renderInlineMarkdown(item, codeBg, linkColor),
                                    fontSize = fontSize,
                                    lineHeight = (fontSize.value * 1.5f).sp,
                                    color = colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                is MdBlock.Blockquote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.ink.copy(alpha = 0.04f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height((block.lines.size * fontSize.value * 1.4f).dp.coerceAtLeast(18.dp))
                                .background(colors.inkTertiary, CircleShape),
                        )
                        Text(
                            text = renderInlineMarkdown(block.lines.joinToString("\n"), codeBg, linkColor),
                            fontSize = fontSize,
                            lineHeight = (fontSize.value * 1.5f).sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                is MdBlock.Code -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surfaceMuted)
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        Text(
                            text = block.text,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.ink,
                        )
                    }
                }
                is MdBlock.Table -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .border(0.5.dp, colors.hairline, RoundedCornerShape(8.dp)),
                    ) {
                        Row(
                            modifier = Modifier
                                .background(colors.surfaceMuted)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            block.header.forEach { cell ->
                                Text(
                                    text = cell,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        block.rows.forEach { row ->
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                row.forEach { cell ->
                                    Text(
                                        text = cell,
                                        fontSize = 13.sp,
                                        color = colors.inkSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                is MdBlock.Image -> {
                    MarkdownManagedImage(
                        fileId = block.fileId,
                        alt = block.alt,
                        loadContentImage = loadContentImage,
                        onOpenLightbox = { lightboxBytes = it },
                    )
                }
                MdBlock.Rule -> HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
            }
        }
    }

    lightboxBytes?.let { bytes ->
        Dialog(
            onDismissRequest = { lightboxBytes = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.94f))
                    .clickable { lightboxBytes = null },
            ) {
                AsyncImage(
                    model = bytes,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                )
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.action_close),
                    tint = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(24.dp)
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable { lightboxBytes = null }
                        .padding(6.dp),
                )
            }
        }
    }
}

@Composable
private fun MarkdownManagedImage(
    fileId: String,
    alt: String,
    loadContentImage: (suspend (String) -> ByteArray?)?,
    onOpenLightbox: (ByteArray) -> Unit,
) {
    val colors = BookdockTheme.colors
    val peek = LocalContentImagePeek.current
    var bytes by remember(fileId) { mutableStateOf(peek?.invoke(fileId)) }
    var loading by remember(fileId) { mutableStateOf(bytes == null && loadContentImage != null) }
    LaunchedEffect(fileId) {
        if (bytes == null && loadContentImage != null) {
            loading = true
            bytes = runCatching { loadContentImage(fileId) }.getOrNull()
            loading = false
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceMuted),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loading -> {
                Box(modifier = Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = colors.inkSecondary, modifier = Modifier.size(22.dp))
                }
            }
            bytes != null -> {
                AsyncImage(
                    model = bytes,
                    contentDescription = alt.ifBlank { null },
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenLightbox(bytes!!) },
                )
            }
            else -> {
                Box(modifier = Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = alt.ifBlank { stringResource(R.string.review_load_failed) },
                        fontSize = 12.sp,
                        color = colors.inkTertiary,
                    )
                }
            }
        }
    }
}
