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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Public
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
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
import app.bookdock.android.ui.components.BookdockShadowPreset
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.components.bookdockShadow
import app.bookdock.android.ui.theme.BookdockTheme
import kotlin.math.roundToInt

data class ReaderIdeaPopoverItem(
    val id: String,
    val mark: ReaderMark,
    val cfi: String,
    val rect: ReaderRect?,
    val remote: app.bookdock.android.data.server.ReaderIdea? = null,
    val fromNotesList: Boolean = false,
) {
    val own get() = remote?.own != false
    val summary get() = remote?.takeIf { it.likes + it.comments > 0 }?.let { "${it.likes} 赞 · ${it.comments} 评论" }
}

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
    imageStore: IdeaImages,
    onWriteOwn: (ReaderIdeaPopoverItem) -> Unit,
    onShare: (ReaderMark) -> Unit,
    items: List<ReaderIdeaPopoverItem>,
    overlappingHighlight: ReaderOverlappingHighlightShortcut?,
    onFocusItem: (ReaderIdeaPopoverItem) -> Unit,
    onEdit: (ReaderMark) -> Unit,
    editingId: String?,
    sharing: ReaderIdeaSharing?,
    saving: Boolean,
    editError: String?,
    onInlineSave: (ReaderMark, String, ReaderVisibility?, ImageDraft) -> Unit,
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

    var currentIndex by remember(items.map { it.mark.clientId ?: it.id }) { mutableIntStateOf(0) }
    val safeIndex = currentIndex.coerceIn(0, items.lastIndex)
    val activeItem = items[safeIndex]
    val isEditing = editingId != null && editingId == (activeItem.mark.clientId ?: activeItem.mark.id)

    LaunchedEffect(activeItem.id, activeItem.cfi) {
        onFocusItem(activeItem)
    }

    var cardWidthPx by remember { mutableIntStateOf(0) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val measured = cardWidthPx > 0 && cardHeightPx > 0 || LocalInspectionMode.current

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth
        val containerH = constraints.maxHeight
        val safeTop = WindowInsets.safeDrawing.getTop(density)
        val safeBottom = WindowInsets.safeDrawing.getBottom(density)
        val marginPx = with(density) { 16.dp.roundToPx() }
        val arrowGapPx = with(density) { 6.dp.roundToPx() }

        val anchorRect = activeItem.rect
        val placement = remember(anchorRect, cardWidthPx, cardHeightPx, containerW, containerH, safeTop, safeBottom) {
            val cw = cardWidthPx.takeIf { it > 0 } ?: with(density) { 256.dp.roundToPx() }
            val ch = cardHeightPx.takeIf { it > 0 } ?: with(density) { 112.dp.roundToPx() }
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
                // Prefer placing above when the passage sits in the lower half or near the middle
                // so the next unread line stays visible (mirrors iOS UIPopoverPlacement).
                val preferAbove = midY > containerH * 0.42f
                val aboveY = (rectTop - ch - arrowGapPx).roundToInt()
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
                    with(density) { 26.dp.toPx() },
                    (cw - with(density) { 26.dp.toPx() }).coerceAtLeast(with(density) { 26.dp.toPx() }),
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
        val arrowHeightDp = if (placement.showArrow) 9.dp else 0.dp
        val bubbleShape = remember(placement.showArrow, placement.arrowBelow, placement.arrowCenterX) {
            PopoverBubbleShape(
                cornerRadius = 15.dp,
                arrowHeight = arrowHeightDp,
                arrowHalfWidth = 10.dp,
                arrowCenterX = placement.arrowCenterX,
                arrowBelow = placement.arrowBelow,
            )
        }

        Box(
            modifier = Modifier
                .offset { placement.offset }
                .graphicsLayer { alpha = if (measured) 1f else 0f }
                .widthIn(min = if (isEditing) 280.dp else 216.dp, max = if (isEditing) 336.dp else 264.dp)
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
                }
                .bookdockShadow(
                    shape = bubbleShape,
                    preset = BookdockShadowPreset.Floating,
                )
                .clip(bubbleShape)
                .background(colors.glassSurface)
                .border(0.5.dp, colors.cardBorder, bubbleShape),
        ) {
            Column(
                modifier = Modifier.padding(
                    start = 14.dp,
                    end = 14.dp,
                    top = 11.dp + if (placement.showArrow && !placement.arrowBelow) arrowHeightDp else 0.dp,
                    bottom = 11.dp + if (placement.showArrow && placement.arrowBelow) arrowHeightDp else 0.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                    if (!isEditing && (!activeItem.own || items.size > 1 || overlappingHighlight != null)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (!activeItem.own) {
                                val time = (activeItem.mark.updatedAt ?: activeItem.mark.createdAt)?.takeIf { it > 0 }?.let { formatRelativeIdeaTime(it) }
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    activeItem.remote?.author?.takeIf { it.isNotBlank() }?.let { author ->
                                        Text(
                                            text = author,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            fontSize = 12.sp,
                                            color = colors.inkSecondary,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    if (time != null) {
                                        Text("·", fontSize = 12.sp, color = colors.inkTertiary)
                                        Text(time, maxLines = 1, fontSize = 12.sp, color = colors.inkTertiary)
                                    }
                                }
                            } else if (items.size > 1) {
                                Text(
                                    text = stringResource(R.string.annotation_note),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                )
                            }
                            if (activeItem.own) Spacer(Modifier.weight(1f))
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
                                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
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
                            imageStore = imageStore,
                            initialImages = activeItem.mark.images.orEmpty(),
                            initialText = activeItem.mark.note.orEmpty(),
                            initialVisibility = activeItem.mark.visibility,
                            sharing = sharing,
                            saving = saving,
                            error = editError,
                            compact = true,
                            onSave = { text, visibility, draft -> onInlineSave(activeItem.mark, text, visibility, draft) },
                            onCancel = onCancelEdit,
                        )
                        return@Column
                    }

                    val noteBody = activeItem.mark.note?.trim().orEmpty()
                    val isLongText = noteBody.codePointCount(0, noteBody.length) > 105 || noteBody.lines().size > 4
                    if (noteBody.isNotEmpty()) {
                        SelectionContainer {
                            Text(
                                text = noteBody,
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                color = colors.ink,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    IdeaStrip(imageStore, activeItem.mark.images, 56, 3, overflow = { onOpenDetail(activeItem) })
                    if (activeItem.own) Row(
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
                        ShareIcon { onShare(activeItem.mark) }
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

                    val shared = activeItem.mark.visibility == ReaderVisibility.SHARED || activeItem.summary != null
                    val showDetail = isLongText || !activeItem.own || activeItem.mark.images.orEmpty().size > 3 || shared
                    if (showDetail || items.size > 1) {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val summaryText = activeItem.remote?.takeIf { it.likes + it.comments > 0 }?.let {
                                stringResource(R.string.idea_stats_fmt, it.likes, it.comments)
                            }
                            if (!activeItem.own) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(role = Role.Button) { onWriteOwn(activeItem) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    SquarePencilGlyph(color = colors.ink, modifier = Modifier.size(13.dp))
                                    Text(
                                        text = stringResource(R.string.idea_write_mine),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                            }
                            if (activeItem.own || items.size == 1) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(role = Role.Button) { onOpenDetail(activeItem) }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    if (activeItem.own && shared) {
                                        Icon(Icons.Outlined.Public, stringResource(R.string.idea_visibility_shared),
                                            Modifier.size(12.dp), tint = colors.inkSecondary)
                                    }
                                    Text(
                                        text = summaryText ?: stringResource(R.string.idea_view_detail),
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
                            if (activeItem.own && items.size > 1) {
                                Spacer(Modifier.weight(1f))
                            }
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
        }
    }

private data class PopoverPlacement(
    val offset: IntOffset,
    val showArrow: Boolean,
    val arrowBelow: Boolean,
    val arrowCenterX: Float,
)

/**
 * Single continuous Path combining rounded card body and rounded-tip directional arrow,
 * so the shadow and hairline border wrap the entire popover with zero seam.
 */
private class PopoverBubbleShape(
    private val cornerRadius: Dp,
    private val arrowHeight: Dp,
    private val arrowHalfWidth: Dp,
    private val arrowCenterX: Float,
    private val arrowBelow: Boolean,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        val ah = with(density) { arrowHeight.toPx() }.coerceAtLeast(0f)
        val aw = with(density) { arrowHalfWidth.toPx() }.coerceAtLeast(0f)
        val r = with(density) { cornerRadius.toPx() }.coerceAtMost((minOf(w, h - ah)) / 2f).coerceAtLeast(0f)
        val top = if (ah > 0f && !arrowBelow) ah else 0f
        val bottom = if (ah > 0f && arrowBelow) h - ah else h
        val cx = arrowCenterX.coerceIn(r + aw, (w - r - aw).coerceAtLeast(r + aw))
        val c = r * 0.5523f

        val path = Path().apply {
            moveTo(r, top)
            if (ah > 0f && !arrowBelow) {
                lineTo(cx - aw, top)
                cubicTo(cx - aw * 0.42f, top, cx - aw * 0.28f, 0f, cx, 0f)
                cubicTo(cx + aw * 0.28f, 0f, cx + aw * 0.42f, top, cx + aw, top)
            }
            lineTo(w - r, top)
            cubicTo(w - r + c, top, w, top + r - c, w, top + r)
            lineTo(w, bottom - r)
            cubicTo(w, bottom - r + c, w - r + c, bottom, w - r, bottom)
            if (ah > 0f && arrowBelow) {
                lineTo(cx + aw, bottom)
                cubicTo(cx + aw * 0.42f, bottom, cx + aw * 0.28f, h, cx, h)
                cubicTo(cx - aw * 0.28f, h, cx - aw * 0.42f, bottom, cx - aw, bottom)
            }
            lineTo(r, bottom)
            cubicTo(r - c, bottom, 0f, bottom - r + c, 0f, bottom - r)
            lineTo(0f, top + r)
            cubicTo(0f, top + r - c, r - c, top, r, top)
            close()
        }
        return Outline.Generic(path)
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
internal fun ReaderIdeaListSheet(
    imageStore: IdeaImages,
    onWriteOwn: (ReaderIdeaPopoverItem) -> Unit,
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
                items.firstOrNull()?.let { primary ->
                    Box(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(CircleShape)
                            .background(colors.groupedCanvas)
                            .border(0.5.dp, colors.hairline, CircleShape)
                            .clickable(role = Role.Button) { onWriteOwn(primary) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.idea_write_mine),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                }
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            val distinctRanges = items.map { it.cfi }.distinct().size > 1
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
                            .clip(ContinuousRoundedCornerShape(11.dp))
                            .background(colors.surface)
                            .border(0.5.dp, colors.hairline, ContinuousRoundedCornerShape(11.dp))
                            .clickable(role = Role.Button) { onSelect(item) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val time = (item.mark.updatedAt ?: item.mark.createdAt)?.takeIf { it > 0 }?.let { formatRelativeIdeaTime(it) }
                            val authorLabel = if (item.own) stringResource(R.string.idea_mine) else item.remote?.author ?: stringResource(R.string.idea_friend_fallback)
                            val statsLabel = item.remote?.takeIf { it.likes + it.comments > 0 }?.let {
                                stringResource(R.string.idea_stats_fmt, it.likes, it.comments)
                            }
                            Text(authorLabel,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                                color = if (item.own) colors.ink else colors.inkSecondary)
                            if (time != null) Text("· $time", color = colors.inkTertiary, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            statsLabel?.let { Text(it, color = colors.inkSecondary, fontSize = 11.sp) }
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(14.dp), tint = colors.inkTertiary)
                        }
                        if (distinctRanges && item.mark.text.isNotBlank()) {
                            Text(item.mark.text.trim(), Modifier.padding(start = 8.dp), color = colors.inkSecondary,
                                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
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
                        IdeaStrip(imageStore, item.mark.images, 52)
                    }
                }
            }
        }
    }
}
