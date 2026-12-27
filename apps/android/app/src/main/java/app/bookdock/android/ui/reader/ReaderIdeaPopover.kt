package app.bookdock.android.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ReaderHighlightColor
import app.bookdock.android.model.ReaderIdeaSharing
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderRect
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.reader.ReaderAnnotationHit
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt

data class ReaderIdeaPopoverItem(
    val id: String,
    val mark: ReaderMark,
    val cfi: String,
    val rect: ReaderRect?,
)

data class ReaderOverlappingHighlightShortcut(
    val mark: ReaderMark,
    val hit: ReaderAnnotationHit,
)

/**
 * Anchored idea popover card mirroring iOS `ReaderIdeaPopover`:
 * - Directional arrow pointing toward the annotated passage.
 * - Up to 5 lines of selectable idea text with relative timestamp.
 * - Stepping across multiple overlapping ideas (`< 1/N >` and horizontal swipe).
 * - Highlight shortcut pill when overlapping with a highlight.
 * - Footer bar with `查看详情 >` for long text and `全部 N 条 >` for multiple items.
 */
@Composable
internal fun ReaderIdeaPopover(
    items: List<ReaderIdeaPopoverItem>,
    overlappingHighlight: ReaderOverlappingHighlightShortcut?,
    onFocusItem: (ReaderIdeaPopoverItem) -> Unit,
    onEdit: (ReaderMark) -> Unit,
    editingId: String?,
    sharing: ReaderIdeaSharing?,
    saving: Boolean,
    editError: String?,
    onInlineSave: (ReaderMark, String, ReaderVisibility?) -> Unit,
    onCancelEdit: () -> Unit,
    onDelete: (ReaderMark) -> Unit,
    onOpenDetail: (ReaderIdeaPopoverItem) -> Unit,
    onOpenAllList: (List<ReaderIdeaPopoverItem>) -> Unit,
    onSelectHighlight: (ReaderOverlappingHighlightShortcut) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val colors = BookdockTheme.colors
    val density = LocalDensity.current

    var currentIndex by remember(items.map { it.id }) { mutableIntStateOf(0) }
    val safeIndex = currentIndex.coerceIn(0, items.lastIndex)
    val activeItem = items[safeIndex]
    val isEditing = editingId != null && editingId == (activeItem.mark.clientId ?: activeItem.mark.id)

    LaunchedEffect(activeItem.id, activeItem.cfi) {
        onFocusItem(activeItem)
    }

    var cardWidthPx by remember { mutableIntStateOf(0) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val measured = cardWidthPx > 0 && cardHeightPx > 0

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth
        val containerH = constraints.maxHeight
        val safeTop = WindowInsets.safeDrawing.getTop(density)
        val safeBottom = WindowInsets.safeDrawing.getBottom(density)
        val marginPx = with(density) { 16.dp.roundToPx() }
        val arrowHeightPx = with(density) { 7.dp.roundToPx() }
        val arrowGapPx = with(density) { 4.dp.roundToPx() }

        val anchorRect = activeItem.rect
        val placement = remember(anchorRect, cardWidthPx, cardHeightPx, containerW, containerH, safeTop, safeBottom) {
            val cw = cardWidthPx.takeIf { it > 0 } ?: with(density) { 260.dp.roundToPx() }
            val ch = cardHeightPx.takeIf { it > 0 } ?: with(density) { 120.dp.roundToPx() }
            val minY = safeTop + with(density) { 12.dp.roundToPx() }
            val maxY = (containerH - safeBottom - ch - with(density) { 16.dp.roundToPx() }).coerceAtLeast(minY)
            if (anchorRect == null) {
                PopoverPlacement(
                    offset = IntOffset(((containerW - cw) / 2).coerceAtLeast(marginPx), (containerH / 3).coerceIn(minY, maxY)),
                    showArrow = false,
                    arrowBelow = false,
                    arrowCenterX = cw / 2f,
                )
            } else {
                val rectLeft = with(density) { anchorRect.x.dp.toPx() }
                val rectTop = with(density) { anchorRect.y.dp.toPx() }
                val rectWidth = with(density) { anchorRect.width.dp.toPx() }
                val rectHeight = with(density) { anchorRect.height.dp.toPx() }
                val centerX = rectLeft + rectWidth / 2f
                val x = (centerX - cw / 2f).roundToInt()
                    .coerceIn(marginPx, (containerW - cw - marginPx).coerceAtLeast(marginPx))
                val midY = rectTop + rectHeight / 2f
                val preferAbove = midY > containerH * 0.58f
                val aboveY = (rectTop - ch - arrowHeightPx - arrowGapPx).roundToInt()
                val belowY = (rectTop + rectHeight + arrowGapPx).roundToInt()
                val placedAbove = when {
                    preferAbove && aboveY >= minY -> true
                    !preferAbove && belowY <= maxY -> false
                    aboveY >= minY -> true
                    belowY <= maxY -> false
                    else -> preferAbove
                }
                val rawY = if (placedAbove) aboveY else belowY
                val clampedArrowX = (centerX - x).coerceIn(
                    with(density) { 22.dp.toPx() },
                    (cw - with(density) { 22.dp.toPx() }).coerceAtLeast(with(density) { 22.dp.toPx() }),
                )
                PopoverPlacement(
                    offset = IntOffset(x, rawY.coerceIn(minY, maxY)),
                    showArrow = true,
                    arrowBelow = placedAbove,
                    arrowCenterX = clampedArrowX,
                )
            }
        }

        var dragAccum by remember(activeItem.id) { mutableFloatStateOf(0f) }

        Column(
            modifier = Modifier
                .offset { placement.offset }
                .graphicsLayer { alpha = if (measured) 1f else 0f }
                .widthIn(min = 216.dp, max = 300.dp)
                .onSizeChanged { size ->
                    cardWidthPx = size.width
                    cardHeightPx = size.height
                }
                .pointerInput(items.size, safeIndex, isEditing) {
                    if (items.size <= 1 || isEditing) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { dragAccum = 0f },
                        onDragEnd = {
                            if (dragAccum < -90f) {
                                currentIndex = (safeIndex + 1) % items.size
                            } else if (dragAccum > 90f) {
                                currentIndex = (safeIndex - 1 + items.size) % items.size
                            }
                            dragAccum = 0f
                        },
                        onHorizontalDrag = { _, delta -> dragAccum += delta },
                    )
                },
        ) {
            if (placement.showArrow && !placement.arrowBelow) {
                PopoverArrow(
                    fillColor = colors.glassSurface,
                    borderColor = colors.cardBorder,
                    centerX = placement.arrowCenterX,
                    pointDown = false,
                )
            }

            Box(
                modifier = Modifier
                    .shadow(elevation = 10.dp, shape = RoundedCornerShape(16.dp), ambientColor = Color.Black.copy(alpha = 0.14f), spotColor = Color.Black.copy(alpha = 0.14f))
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.glassSurface)
                    .border(0.5.dp, colors.cardBorder, RoundedCornerShape(16.dp)),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!isEditing && (items.size > 1 || overlappingHighlight != null)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (items.size > 1) {
                                Text(
                                    text = stringResource(R.string.annotation_note),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (overlappingHighlight != null) {
                                val shortcutColor = ReaderHighlightColor.fromRaw(overlappingHighlight.mark.color).color
                                val shortcutDesc = stringResource(R.string.idea_view_overlapping_highlight)
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceMuted)
                                        .clickable(role = Role.Button) { onSelectHighlight(overlappingHighlight) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .semantics { contentDescription = shortcutDesc },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(Modifier.size(7.dp).background(shortcutColor, CircleShape))
                                    HighlighterGlyph(color = colors.inkSecondary, modifier = Modifier.size(12.dp))
                                }
                            }
                            if (items.size > 1) {
                                val prevDesc = stringResource(R.string.idea_prev)
                                val nextDesc = stringResource(R.string.idea_next)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) {
                                                currentIndex = (safeIndex - 1 + items.size) % items.size
                                            }
                                            .semantics { contentDescription = prevDesc },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    Text(
                                        text = "${safeIndex + 1}/${items.size}",
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) {
                                                currentIndex = (safeIndex + 1) % items.size
                                            }
                                            .semantics { contentDescription = nextDesc },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (isEditing) {
                        ReaderIdeaEditor(
                            initialText = activeItem.mark.note.orEmpty(),
                            initialVisibility = activeItem.mark.visibility,
                            sharing = sharing,
                            saving = saving,
                            error = editError,
                            compact = true,
                            onSave = { text, visibility -> onInlineSave(activeItem.mark, text, visibility) },
                            onCancel = onCancelEdit,
                        )
                        return@Column
                    }

                    val noteBody = activeItem.mark.note?.trim().orEmpty()
                    var isLongText by remember(activeItem.id, noteBody) { mutableStateOf(false) }
                    if (noteBody.isNotEmpty()) {
                        SelectionContainer {
                            Text(
                                text = noteBody,
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                color = colors.ink,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { isLongText = it.hasVisualOverflow },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val timestamp = activeItem.mark.updatedAt ?: activeItem.mark.createdAt
                        if (timestamp != null && timestamp > 0L) {
                            Text(
                                text = formatRelativeIdeaTime(timestamp),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                            )
                        }
                        activeItem.mark.visibility?.let { visibility ->
                            Text(
                                text = stringResource(visibility.labelRes()),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        val editDesc = stringResource(R.string.notes_edit_note)
                        val deleteDesc = stringResource(R.string.action_delete)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { onEdit(activeItem.mark) }
                                .semantics { contentDescription = editDesc },
                            contentAlignment = Alignment.Center,
                        ) {
                            SquarePencilGlyph(color = colors.inkSecondary, modifier = Modifier.size(15.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { onDelete(activeItem.mark) }
                                .semantics { contentDescription = deleteDesc },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    if (isLongText || items.size > 1) {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (isLongText) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(role = Role.Button) { onOpenDetail(activeItem) }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.idea_view_detail),
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.inkTertiary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            if (items.size > 1) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(role = Role.Button) { onOpenAllList(items) }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.idea_all_count_fmt, items.size),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.inkSecondary,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.inkTertiary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (placement.showArrow && placement.arrowBelow) {
                PopoverArrow(
                    fillColor = colors.glassSurface,
                    borderColor = colors.cardBorder,
                    centerX = placement.arrowCenterX,
                    pointDown = true,
                )
            }
        }
    }
}

private data class PopoverPlacement(
    val offset: IntOffset,
    val showArrow: Boolean,
    val arrowBelow: Boolean,
    val arrowCenterX: Float,
)

@Composable
private fun PopoverArrow(
    fillColor: Color,
    borderColor: Color,
    centerX: Float,
    pointDown: Boolean,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(7.dp),
    ) {
        val halfW = 7.dp.toPx()
        val tipY = if (pointDown) size.height else 0f
        val baseY = if (pointDown) 0f else size.height
        val tri = Path().apply {
            moveTo(centerX - halfW, baseY)
            lineTo(centerX, tipY)
            lineTo(centerX + halfW, baseY)
            close()
        }
        drawPath(path = tri, color = fillColor)
        val edge = Path().apply {
            moveTo(centerX - halfW, baseY)
            lineTo(centerX, tipY)
            lineTo(centerX + halfW, baseY)
        }
        drawPath(path = edge, color = borderColor, style = Stroke(width = 0.75.dp.toPx()))
    }
}

/**
 * Mirrors SF Symbol `square.and.pencil` used in iOS `ReaderIdeaPopover`.
 */
@Composable
private fun SquarePencilGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = 1.35f * density
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val box = Path().apply {
            moveTo(w * 0.54f, h * 0.16f)
            lineTo(w * 0.22f, h * 0.16f)
            quadraticTo(w * 0.12f, h * 0.16f, w * 0.12f, h * 0.26f)
            lineTo(w * 0.12f, h * 0.78f)
            quadraticTo(w * 0.12f, h * 0.88f, w * 0.22f, h * 0.88f)
            lineTo(w * 0.74f, h * 0.88f)
            quadraticTo(w * 0.84f, h * 0.88f, w * 0.84f, h * 0.78f)
            lineTo(w * 0.84f, h * 0.46f)
        }
        drawPath(box, color = color, style = stroke)
        val pencil = Path().apply {
            moveTo(w * 0.44f, h * 0.56f)
            lineTo(w * 0.86f, h * 0.14f)
        }
        drawPath(pencil, color = color, style = stroke)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderIdeaDetailSheet(
    item: ReaderIdeaPopoverItem,
    onEdit: (ReaderMark) -> Unit,
    onDelete: (ReaderMark) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BookdockSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.62f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.annotation_note),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                val editDesc = stringResource(R.string.notes_edit_note)
                val deleteDesc = stringResource(R.string.action_delete)
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onEdit(item.mark) }
                        .semantics { contentDescription = editDesc },
                    contentAlignment = Alignment.Center,
                ) {
                    SquarePencilGlyph(color = colors.ink, modifier = Modifier.size(17.dp))
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onDelete(item.mark) }
                        .semantics { contentDescription = deleteDesc },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = colors.destructive,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.size(4.dp))
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val noteBody = item.mark.note?.trim().orEmpty()
                if (noteBody.isNotEmpty()) {
                    SelectionContainer {
                        Text(
                            text = noteBody,
                            fontSize = 15.5.sp,
                            lineHeight = 24.sp,
                            color = colors.ink,
                        )
                    }
                }
                val timestamp = item.mark.updatedAt ?: item.mark.createdAt
                if (timestamp != null && timestamp > 0L) {
                    Text(
                        text = formatRelativeIdeaTime(timestamp),
                        fontSize = 12.5.sp,
                        color = colors.inkSecondary,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderIdeaListSheet(
    items: List<ReaderIdeaPopoverItem>,
    onSelect: (ReaderIdeaPopoverItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BookdockSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.68f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.idea_count_title_fmt, items.size),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items, key = { it.id }) { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surface)
                            .border(0.5.dp, colors.hairline, RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) { onSelect(item) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val noteBody = item.mark.note?.trim().orEmpty()
                        if (noteBody.isNotEmpty()) {
                            Text(
                                text = noteBody,
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                color = colors.ink,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val timestamp = item.mark.updatedAt ?: item.mark.createdAt
                        if (timestamp != null && timestamp > 0L) {
                            Text(
                                text = formatRelativeIdeaTime(timestamp),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun formatRelativeIdeaTime(timestampMs: Long): String {
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val minutes = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    return when {
        minutes < 1L -> stringResource(R.string.time_just_now)
        minutes < 60L -> stringResource(R.string.time_minutes_ago_fmt, minutes.toInt())
        hours < 24L -> stringResource(R.string.time_hours_ago_fmt, hours.toInt())
        else -> {
            val date = Date(timestampMs)
            val now = Calendar.getInstance()
            val target = Calendar.getInstance().apply { time = date }
            val pattern = if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)) "M/d" else "yyyy/M/d"
            SimpleDateFormat(pattern, LocalLocale.current.platformLocale).format(date)
        }
    }
}
