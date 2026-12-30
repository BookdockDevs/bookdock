package app.bookdock.android.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ReaderHighlightColor
import app.bookdock.android.model.ReaderHighlightMemory
import app.bookdock.android.model.ReaderHighlightStyle
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderSelectionEvent
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.theme.BookdockTheme
import kotlin.math.roundToInt

/**
 * Floating selection menu bubble and highlight style/color bar mirroring iOS `ReaderSelectionMenu`.
 */
@Composable
fun ReaderSelectionToolbar(
    selection: ReaderSelectionEvent,
    existingMark: ReaderMark?,
    highlightMemory: ReaderHighlightMemory,
    canSearch: Boolean,
    selectionPrefs: app.bookdock.android.model.ReaderSelectionToolbarPreferences = app.bookdock.android.model.ReaderSelectionToolbarPreferences(),
    onHighlight: (ReaderHighlightStyle, ReaderHighlightColor) -> Unit,
    onNote: () -> Unit,
    onCopy: () -> Unit,
    onDictionary: (() -> Unit)? = null,
    onTranslate: (() -> Unit)? = null,
    onSpeak: (() -> Unit)? = null,
    onShare: () -> Unit,
    onSearch: () -> Unit,
    onAi: (() -> Unit)? = null,
    onReplace: (() -> Unit)? = null,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val density = LocalDensity.current

    var showStyleBar by remember(selection.cfi, existingMark?.id) {
        mutableStateOf(existingMark != null)
    }
    var draftStyle by remember(selection.cfi, existingMark?.id) {
        mutableStateOf(existingMark?.let { ReaderHighlightStyle.fromRaw(it.style) } ?: highlightMemory.style)
    }
    var draftColor by remember(selection.cfi, existingMark?.id) {
        mutableStateOf(
            existingMark?.let { ReaderHighlightColor.fromRaw(it.color) }
                ?: highlightMemory.colorFor(highlightMemory.style),
        )
    }

    val selectedStyle = existingMark?.let { ReaderHighlightStyle.fromRaw(it.style) } ?: draftStyle
    val selectedColor = existingMark?.let { ReaderHighlightColor.fromRaw(it.color) } ?: draftColor

    var bubbleWidthPx by remember(showStyleBar) { mutableIntStateOf(0) }
    var bubbleHeightPx by remember(showStyleBar) { mutableIntStateOf(0) }
    val measured = bubbleWidthPx > 0 && bubbleHeightPx > 0

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth
        val containerH = constraints.maxHeight
        val safeTop = WindowInsets.safeDrawing.getTop(density)
        val safeBottom = WindowInsets.safeDrawing.getBottom(density)
        val marginPx = with(density) { 16.dp.roundToPx() }
        val gapPx = with(density) { 12.dp.roundToPx() }
        val fallbackTopY = safeTop + with(density) { 64.dp.roundToPx() }

        val anchorRect = selection.geometry?.focusRect ?: selection.geometry?.rect ?: selection.rect
        val preferBelow = selection.geometry?.preferBelow == true

        val (offset, placedBelow) = remember(anchorRect, preferBelow, bubbleWidthPx, bubbleHeightPx, containerW, containerH, safeTop, safeBottom) {
            val bw = bubbleWidthPx.takeIf { it > 0 } ?: with(density) { 260.dp.roundToPx() }
            val bh = bubbleHeightPx.takeIf { it > 0 } ?: with(density) { 52.dp.roundToPx() }
            if (anchorRect == null) {
                IntOffset(((containerW - bw) / 2).coerceAtLeast(marginPx), fallbackTopY) to true
            } else {
                val rectLeft = with(density) { anchorRect.x.dp.toPx() }
                val rectTop = with(density) { anchorRect.y.dp.toPx() }
                val rectWidth = with(density) { anchorRect.width.dp.toPx() }
                val rectHeight = with(density) { anchorRect.height.dp.toPx() }
                val centerX = rectLeft + rectWidth / 2f
                val x = (centerX - bw / 2f).roundToInt()
                    .coerceIn(marginPx, (containerW - bw - marginPx).coerceAtLeast(marginPx))

                val aboveY = (rectTop - bh - gapPx).roundToInt()
                val belowY = (rectTop + rectHeight + gapPx).roundToInt()
                val minY = safeTop + with(density) { 12.dp.roundToPx() }
                val maxY = (containerH - safeBottom - bh - with(density) { 16.dp.roundToPx() }).coerceAtLeast(minY)
                val fitsAbove = aboveY >= minY
                val fitsBelow = belowY <= maxY
                val below = when {
                    preferBelow && fitsBelow -> true
                    !preferBelow && fitsAbove -> false
                    fitsBelow -> true
                    fitsAbove -> false
                    else -> (maxY - rectTop) > (rectTop - minY)
                }
                val rawY = if (below) belowY else aboveY
                IntOffset(x, rawY.coerceIn(minY, maxY)) to below
            }
        }

        Column(
            modifier = Modifier
                .offset { offset }
                .graphicsLayer { alpha = if (measured) 1f else 0f }
                .widthIn(max = (maxWidth - 32.dp).coerceAtLeast(0.dp))
                .onSizeChanged { size ->
                    bubbleWidthPx = size.width
                    bubbleHeightPx = size.height
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (placedBelow) {
                SelectionActionBubble(
                    hasExisting = existingMark != null,
                    canSearch = canSearch,
                    selectionPrefs = selectionPrefs,
                    onHighlight = {
                        showStyleBar = true
                        if (existingMark == null) {
                            onHighlight(selectedStyle, selectedColor)
                        }
                    },
                    onNote = onNote,
                    onCopy = onCopy,
                    onDictionary = onDictionary,
                    onTranslate = onTranslate,
                    onShare = onShare,
                    onSearch = onSearch,
                    onAi = onAi,
                    onReplace = onReplace,
                    onDelete = onDelete,
                )
                AnimatedVisibility(
                    visible = showStyleBar,
                    enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.94f),
                    exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.94f),
                ) {
                    HighlightStyleBar(
                        selectedStyle = selectedStyle,
                        selectedColor = selectedColor,
                        onSelectStyle = { style ->
                            draftStyle = style
                            val remembered = highlightMemory.colorFor(style)
                            draftColor = remembered
                            onHighlight(style, draftColor)
                        },
                        onSelectColor = { color ->
                            draftColor = color
                            onHighlight(selectedStyle, color)
                        },
                    )
                }
            } else {
                AnimatedVisibility(
                    visible = showStyleBar,
                    enter = fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.94f),
                    exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = 0.94f),
                ) {
                    HighlightStyleBar(
                        selectedStyle = selectedStyle,
                        selectedColor = selectedColor,
                        onSelectStyle = { style ->
                            draftStyle = style
                            val remembered = highlightMemory.colorFor(style)
                            draftColor = remembered
                            onHighlight(style, draftColor)
                        },
                        onSelectColor = { color ->
                            draftColor = color
                            onHighlight(selectedStyle, color)
                        },
                    )
                }
                SelectionActionBubble(
                    hasExisting = existingMark != null,
                    canSearch = canSearch,
                    selectionPrefs = selectionPrefs,
                    onHighlight = {
                        showStyleBar = true
                        if (existingMark == null) {
                            onHighlight(selectedStyle, selectedColor)
                        }
                    },
                    onNote = onNote,
                    onCopy = onCopy,
                    onDictionary = onDictionary,
                    onTranslate = onTranslate,
                    onShare = onShare,
                    onSearch = onSearch,
                    onAi = onAi,
                    onReplace = onReplace,
                    onDelete = onDelete,
                )
            }
        }
    }
}

@Composable
private fun SelectionActionBubble(
    hasExisting: Boolean,
    canSearch: Boolean,
    selectionPrefs: app.bookdock.android.model.ReaderSelectionToolbarPreferences,
    onHighlight: () -> Unit,
    onNote: () -> Unit,
    onCopy: () -> Unit,
    onDictionary: (() -> Unit)? = null,
    onTranslate: (() -> Unit)? = null,
    onSpeak: (() -> Unit)? = null,
    onShare: () -> Unit,
    onSearch: () -> Unit,
    onAi: (() -> Unit)? = null,
    onReplace: (() -> Unit)? = null,
    onDelete: (() -> Unit)?,
) {
    val colors = BookdockTheme.colors
    val orderedVisible = selectionPrefs.normalized().let { prefs ->
        prefs.order.filter { it.isSupportedOnAndroid && it !in prefs.hidden }
    }.ifEmpty {
        listOf(app.bookdock.android.model.ReaderSelectionAction.COPY)
    }
    BookdockGlassSurface(shape = CircleShape) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (hasExisting && onDelete != null) {
                SelectionActionItem(
                    icon = Icons.Outlined.Delete,
                    label = stringResource(R.string.action_delete),
                    tint = colors.destructive,
                    onClick = onDelete,
                )
            }
            for (action in orderedVisible) {
                when (action) {
                    app.bookdock.android.model.ReaderSelectionAction.HIGHLIGHT -> {
                        if (!(hasExisting && onDelete != null)) {
                            SelectionActionContentItem(
                                label = stringResource(R.string.annotation_highlight),
                                onClick = onHighlight,
                            ) {
                                HighlighterGlyph(
                                    color = colors.ink,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                    app.bookdock.android.model.ReaderSelectionAction.NOTE -> SelectionActionItem(
                        icon = Icons.Outlined.Lightbulb,
                        label = stringResource(R.string.annotation_note),
                        onClick = onNote,
                    )
                    app.bookdock.android.model.ReaderSelectionAction.COPY -> SelectionActionItem(
                        icon = Icons.Outlined.ContentCopy,
                        label = stringResource(R.string.action_copy),
                        onClick = onCopy,
                    )
                    app.bookdock.android.model.ReaderSelectionAction.DICTIONARY -> if (onDictionary != null) {
                        SelectionActionItem(
                            icon = Icons.AutoMirrored.Outlined.MenuBook,
                            label = stringResource(R.string.reader_toolbar_sel_dictionary),
                            onClick = onDictionary,
                        )
                    }
                    app.bookdock.android.model.ReaderSelectionAction.TRANSLATE -> if (onTranslate != null) {
                        SelectionActionItem(
                            icon = Icons.Outlined.Translate,
                            label = stringResource(R.string.reader_toolbar_sel_translate),
                            onClick = onTranslate,
                        )
                    }
                    app.bookdock.android.model.ReaderSelectionAction.SPEAK -> if (onSpeak != null) {
                        SelectionActionItem(
                            icon = Icons.Outlined.GraphicEq,
                            label = stringResource(R.string.reader_toolbar_sel_speak),
                            onClick = onSpeak,
                        )
                    }
                    app.bookdock.android.model.ReaderSelectionAction.SHARE -> SelectionActionItem(
                        icon = Icons.Outlined.Share,
                        label = stringResource(R.string.action_share),
                        onClick = onShare,
                    )
                    app.bookdock.android.model.ReaderSelectionAction.SEARCH -> if (canSearch) {
                        SelectionActionItem(
                            icon = Icons.Outlined.Search,
                            label = stringResource(R.string.action_search),
                            onClick = onSearch,
                        )
                    }
                    app.bookdock.android.model.ReaderSelectionAction.AI -> if (onAi != null) {
                        SelectionActionItem(
                            icon = Icons.Outlined.AutoAwesome,
                            label = stringResource(R.string.reader_toolbar_sel_ai),
                            onClick = onAi,
                        )
                    }
                    app.bookdock.android.model.ReaderSelectionAction.REPLACE -> if (onReplace != null) {
                        SelectionActionItem(
                            icon = Icons.Outlined.FindReplace,
                            label = stringResource(R.string.replacement_action),
                            onClick = onReplace,
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun SelectionActionItem(
    icon: ImageVector,
    label: String,
    tint: Color = BookdockTheme.colors.ink,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun SelectionActionContentItem(
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun HighlightStyleBar(
    selectedStyle: ReaderHighlightStyle,
    selectedColor: ReaderHighlightColor,
    onSelectStyle: (ReaderHighlightStyle) -> Unit,
    onSelectColor: (ReaderHighlightColor) -> Unit,
) {
    val colors = BookdockTheme.colors
    BookdockGlassSurface(shape = CircleShape) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (style in ReaderHighlightStyle.entries) {
                val isSelected = selectedStyle == style
                val label = stringResource(style.labelRes())
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) colors.ink.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable(role = Role.Button) { onSelectStyle(style) }
                        .semantics {
                            contentDescription = label
                            selected = isSelected
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    HighlightStyleGlyph(
                        style = style,
                        color = selectedColor.color,
                        inkColor = colors.ink,
                    )
                }
            }
            VerticalDivider(
                modifier = Modifier.height(18.dp).padding(horizontal = 3.dp),
                thickness = 0.5.dp,
                color = colors.hairline,
            )
            for (c in ReaderHighlightColor.entries) {
                val isSelected = c == selectedColor
                val label = stringResource(c.labelRes())
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onSelectColor(c) }
                        .semantics {
                            contentDescription = label
                            selected = isSelected
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 22.dp else 18.dp)
                            .background(c.color, CircleShape)
                            .then(
                                if (isSelected) {
                                    Modifier.border(2.dp, colors.ink.copy(alpha = 0.8f), CircleShape)
                                } else {
                                    Modifier.border(0.5.dp, Color.Black.copy(alpha = 0.14f), CircleShape)
                                },
                            ),
                    )
                }
            }
        }
    }
}

/**
 * Mirrors iOS `HighlightStyleGlyph` (A with highlight fill / underline capsule / 3-wave squiggly).
 */
@Composable
internal fun HighlightStyleGlyph(
    style: ReaderHighlightStyle,
    color: Color,
    inkColor: Color = BookdockTheme.colors.ink,
) {
    when (style) {
        ReaderHighlightStyle.HIGHLIGHT -> {
            Box(
                modifier = Modifier
                    .background(color.copy(alpha = 0.32f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "A",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = inkColor,
                    lineHeight = 14.sp,
                )
            }
        }
        ReaderHighlightStyle.UNDERLINE -> {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = "A",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = inkColor,
                    lineHeight = 13.sp,
                )
                Box(
                    modifier = Modifier
                        .size(width = 14.dp, height = 2.dp)
                        .background(color, CircleShape),
                )
            }
        }
        ReaderHighlightStyle.SQUIGGLY -> {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = "A",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = inkColor,
                    lineHeight = 13.sp,
                )
                SquigglyLineGlyph(
                    color = color,
                    modifier = Modifier.size(width = 15.dp, height = 4.dp),
                )
            }
        }
    }
}

/**
 * Mirrors iOS `SquigglyLineShape` (3 smooth quadratic bezier waves with round caps).
 */
@Composable
internal fun SquigglyLineGlyph(
    color: Color,
    modifier: Modifier = Modifier,
    strokeWidthDp: Float = 1.6f,
) {
    Canvas(modifier = modifier) {
        val waves = 3
        val step = size.width / (waves * 2)
        val midY = size.height / 2f
        val path = Path().apply {
            moveTo(0f, midY)
            for (i in 0 until waves * 2) {
                val x = (i + 1) * step
                val controlX = i * step + step * 0.5f
                val controlY = if (i % 2 == 0) 0f else size.height
                quadraticTo(controlX, controlY, x, midY)
            }
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = strokeWidthDp * density,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

/**
 * Clean chisel-tip highlighter marker matching iOS `highlighter` SF Symbol.
 */
@Composable
internal fun HighlighterGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.45f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
        // Marker body diagonal outline
        val body = Path().apply {
            moveTo(w * 0.30f, h * 0.60f)
            lineTo(w * 0.64f, h * 0.16f)
            lineTo(w * 0.86f, h * 0.33f)
            lineTo(w * 0.52f, h * 0.77f)
            close()
        }
        drawPath(path = body, color = color, style = stroke)
        // Chisel tip
        val tip = Path().apply {
            moveTo(w * 0.30f, h * 0.60f)
            lineTo(w * 0.16f, h * 0.82f)
            lineTo(w * 0.36f, h * 0.82f)
            lineTo(w * 0.52f, h * 0.77f)
        }
        drawPath(path = tip, color = color, style = stroke)
        // Bottom highlight swipe bar
        drawRoundRect(
            color = color.copy(alpha = 0.35f),
            topLeft = Offset(w * 0.12f, h * 0.86f),
            size = Size(w * 0.76f, h * 0.11f),
            cornerRadius = CornerRadius(h * 0.05f, h * 0.05f),
        )
    }
}

internal fun ReaderHighlightColor.labelRes(): Int = when (this) {
    ReaderHighlightColor.RED -> R.string.highlight_color_red
    ReaderHighlightColor.PURPLE -> R.string.highlight_color_purple
    ReaderHighlightColor.BLUE -> R.string.highlight_color_blue
    ReaderHighlightColor.GREEN -> R.string.highlight_color_green
    ReaderHighlightColor.YELLOW -> R.string.highlight_color_yellow
}

internal fun ReaderHighlightStyle.labelRes(): Int = when (this) {
    ReaderHighlightStyle.HIGHLIGHT -> R.string.highlight_style_highlight
    ReaderHighlightStyle.UNDERLINE -> R.string.highlight_style_underline
    ReaderHighlightStyle.SQUIGGLY -> R.string.highlight_style_squiggly
}
