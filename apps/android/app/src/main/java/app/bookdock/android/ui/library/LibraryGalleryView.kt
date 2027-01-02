package app.bookdock.android.ui.library

import android.content.Context
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.MorandiPalette
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.reader.formatRelativeIdeaTime
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class GalleryStageDragAxis { NONE, HORIZONTAL, VERTICAL_UP }
private enum class GalleryDrawerDragAxis { NONE, HORIZONTAL, VERTICAL_DOWN }

private fun galleryCoverHeight(maxWidth: Dp, usableHeight: Dp): Dp =
    (usableHeight * 0.58f).coerceIn(300.dp, 520.dp)
        .coerceAtMost(maxWidth * 0.84f)
        .coerceAtMost((usableHeight - 190.dp).coerceAtLeast(64.dp))

private fun galleryCardWidth(maxWidth: Dp): Dp {
    val hPadding = if (maxWidth > 560.dp) 72.dp else 30.dp
    return (maxWidth - hPadding * 2).coerceIn(240.dp, 380.dp)
}

/**
 * Loading skeleton matching [LibraryGalleryView]'s cover geometry, vertical centering,
 * title/author proportions, and bottom scrubber footprint so cold start transitions without a jump.
 */
@Composable
internal fun LibraryGallerySkeleton(
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.loading)
    val placeholderColor = BookdockTheme.colors.ink.copy(alpha = 0.075f)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics { contentDescription = label },
    ) {
        val cardWidth = galleryCardWidth(maxWidth)
        val usableHeight = (maxHeight - topContentPadding - bottomContentPadding).coerceAtLeast(0.dp)
        val coverHeight = galleryCoverHeight(maxWidth, usableHeight)
        val coverWidth = (coverHeight * 0.72f).coerceAtMost(cardWidth)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topContentPadding, bottom = bottomContentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.weight(1f).heightIn(min = 10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .height(coverHeight),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = coverWidth, height = coverHeight)
                        .background(placeholderColor, ContinuousRoundedCornerShape(8.dp)),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
                    .padding(top = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.56f)
                        .height(22.dp)
                        .background(placeholderColor, ContinuousRoundedCornerShape(6.dp)),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.28f)
                        .height(14.dp)
                        .background(placeholderColor, ContinuousRoundedCornerShape(6.dp)),
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            Box(
                modifier = Modifier
                    .padding(bottom = 18.dp)
                    .height(36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 140.dp, height = 10.dp)
                        .background(placeholderColor, CircleShape),
                )
            }
        }
    }
}

/**
 * Full-bleed gallery view aligned with iOS `LibraryGalleryView.swift`:
 * - Ambient dominant-color gradient extends edge-to-edge behind transparent top/bottom bars.
 * - Focused book keeps natural cover aspect ratio (2:3 / 3:4) with clothbound `heroPlaceholder`.
 * - Single-axis-locked horizontal deck paging (with predicted velocity + edge resistance)
 *   and finger-tracking upward drawer gesture.
 * - Hold-to-scrub (160ms) bottom dial scrubber with continuous Gaussian wave ticks,
 *   edge-clamped floating `X / N` counter, overshoot baseline clamping (instant reverse!),
 *   and throttled tick / boundary haptic feedback.
 */
@Composable
fun LibraryGalleryView(
    books: List<LibraryBookItem>,
    accountScopeKey: String?,
    displayMode: CoverDisplayMode,
    motionEnabled: Boolean,
    downloadingBookIds: Set<String>,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    filterChips: @Composable (() -> Unit)?,
    peekCover: CoverPeek,
    loadCover: CoverLoad,
    loadCoverBridge: CoverLoad = { _, _ -> null },
    onOpenBook: (LibraryBookItem) -> Unit,
    onOpenDetail: (LibraryBookItem) -> Unit,
    galleryDetail: suspend (LibraryBookItem) -> app.bookdock.android.model.BookArchiveDetail?,
    onOpenArchive: (LibraryBookItem) -> Unit,
    modifier: Modifier = Modifier,
    onOrganize: ((LibraryBookItem, DirectoryKind) -> Unit)? = null,
    shelfMenu: ShelfMenu? = null,
    onTogglePin: ((LibraryBookItem) -> Unit)? = null,
    onToggleHide: ((LibraryBookItem) -> Unit)? = null,
    onMoveToTrash: ((LibraryBookItem) -> Unit)? = null,
    onDownload: ((LibraryBookItem) -> Unit)? = null,
    onRemoveDownload: ((LibraryBookItem) -> Unit)? = null,
    onUploadToServer: ((LibraryBookItem) -> Unit)? = null,
    canUploadToServer: Boolean = false,
) {
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val contextMenu = LocalBookdockContextMenu.current
    val isContextMenuOpen = contextMenu?.activeRequest != null

    if (books.isEmpty()) return

    var currentBookId by remember { mutableStateOf(books.first().stableId) }
    val horizontalDragAnim = remember { Animatable(0f) }
    var horizontalDragging by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var drawerExpanded by remember { mutableStateOf(false) }
    val drawerDragAnim = remember { Animatable(0f) }
    var drawerHeightPx by remember { mutableFloatStateOf(0f) }
    var stageAxis by remember { mutableStateOf(GalleryStageDragAxis.NONE) }
    var drawerAxis by remember { mutableStateOf(GalleryDrawerDragAxis.NONE) }
    val dominantColors = remember { mutableStateMapOf<String, Color>() }

    LaunchedEffect(books) {
        if (books.none { it.stableId == currentBookId }) {
            currentBookId = books.first().stableId
            drawerExpanded = false
            drawerDragAnim.snapTo(0f)
            horizontalDragAnim.snapTo(0f)
        }
    }

    val activeIndex = remember(books, currentBookId) {
        books.indexOfFirst { it.stableId == currentBookId }.coerceAtLeast(0)
    }
    val activeBook = books[activeIndex]
    val drawerDragOffset = drawerDragAnim.value

    LaunchedEffect(activeIndex, books.size, accountScopeKey) {
        val offsets = listOf(1, -1, 2, -2)
        for (offset in offsets) {
            val target = books.getOrNull(activeIndex + offset) ?: continue
            if (peekCover(target, CoverTier.LARGE) == null) {
                loadCover(target, CoverTier.LARGE)
            }
        }
    }
    val horizontalDragOffset = horizontalDragAnim.value
    val drawerVisible = drawerExpanded || drawerDragOffset < -1f || drawerAxis != GalleryDrawerDragAxis.NONE

    val trackMotion = motionEnabled && !drawerExpanded && !isScrubbing && !isContextMenuOpen &&
        stageAxis == GalleryStageDragAxis.NONE && !horizontalDragging && abs(drawerDragOffset) < 1f
    val tilt = rememberGalleryMotionTilt(enabled = trackMotion)

    fun ambientFor(book: LibraryBookItem): Color {
        val extracted = dominantColors[book.stableId]
        if (extracted != null) {
            return tuneAmbientColor(extracted, colors.isDark)
        }
        val palette = MorandiPalette.palette(book.paletteSeed, book.customPaletteId)
        return palette.background(colors.isDark)
    }

    fun buttonAccentFor(book: LibraryBookItem): Color {
        val extracted = dominantColors[book.stableId] ?: return colors.ink
        return tuneButtonAccent(extracted, colors.isDark)
    }

    fun expandDrawer() {
        drawerExpanded = true
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun collapseDrawer() {
        if (drawerExpanded) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        drawerExpanded = false
        scope.launch { drawerDragAnim.animateTo(0f, spring(dampingRatio = 0.88f, stiffness = 380f)) }
    }

    // One coordinate throughout the gesture and settling animation: zero is fully hidden.
    LaunchedEffect(drawerExpanded, drawerHeightPx) {
        if (drawerExpanded && drawerHeightPx > 0f) {
            drawerDragAnim.animateTo(-drawerHeightPx, spring(dampingRatio = 0.86f, stiffness = 360f))
        }
    }

    val detail = remember(accountScopeKey, activeBook.stableId, drawerExpanded) {
        mutableStateOf<app.bookdock.android.model.BookArchiveDetail?>(null)
    }
    LaunchedEffect(detail) {
        if (drawerExpanded) detail.value = galleryDetail(activeBook)
    }

    val currentBooks by rememberUpdatedState(books)
    val currentActiveIndex by rememberUpdatedState(activeIndex)
    val currentDrawerExpanded by rememberUpdatedState(drawerExpanded)
    val currentContextMenuOpen by rememberUpdatedState(isContextMenuOpen)
    androidx.activity.compose.BackHandler(enabled = drawerExpanded) { collapseDrawer() }

    fun finishHorizontalDrag(dx: Float, velocityX: Float, stageWidthPx: Float) {
        val index = currentActiveIndex
        val list = currentBooks
        val threshold = min(with(density) { 90.dp.toPx() }, stageWidthPx * 0.22f)
        // Predicted end displacement matching iOS UIScrollView deceleration feel (~0.18s projection).
        val predicted = dx + velocityX * 0.18f
        val predictedThreshold = with(density) { 180.dp.toPx() }
        val shouldNext = (dx < -threshold || predicted < -predictedThreshold) && index + 1 < list.size
        val shouldPrev = (dx > threshold || predicted > predictedThreshold) && index > 0

        horizontalDragging = false
        if (shouldNext || shouldPrev) {
            val targetIdx = if (shouldNext) index + 1 else index - 1
            currentBookId = list[targetIdx].stableId
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            scope.launch {
                val stride = stageWidthPx + with(density) { 24.dp.toPx() }
                val startOffset = if (shouldNext) dx + stride else dx - stride
                horizontalDragAnim.snapTo(startOffset)
                horizontalDragAnim.animateTo(0f, spring(dampingRatio = 0.88f, stiffness = 420f))
            }
        } else {
            scope.launch {
                horizontalDragAnim.animateTo(0f, spring(dampingRatio = 0.84f, stiffness = 400f))
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val stageWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val stageHeightPx = with(density) { (maxHeight - topContentPadding - bottomContentPadding).toPx() }.coerceAtLeast(1f)
        val pageStridePx = stageWidthPx + with(density) { 24.dp.toPx() }
        val cardWidth = galleryCardWidth(maxWidth)
        val usableHeight = maxHeight - topContentPadding - bottomContentPadding
        // Match the iOS gallery's side margins for a 3:4 cover on tall phones.
        val coverHeight = galleryCoverHeight(maxWidth, usableHeight)

        // Smooth ambient background (edge-to-edge behind transparent bars!)
        val rawAmbientTarget = ambientFor(activeBook)
        val animatedAmbient by animateColorAsState(
            targetValue = rawAmbientTarget,
            animationSpec = tween(durationMillis = if (isScrubbing) 0 else 380),
            label = "galleryAmbient",
        )
        val dragProgress = if (!isScrubbing && horizontalDragOffset != 0f) {
            (abs(horizontalDragOffset) / pageStridePx).coerceIn(0f, 1f)
        } else 0f
        val targetIndex = if (horizontalDragOffset < 0f) activeIndex + 1 else activeIndex - 1
        val bgBase = if (!isScrubbing && horizontalDragOffset != 0f && targetIndex in books.indices) {
            lerp(ambientFor(activeBook), ambientFor(books[targetIndex]), dragProgress)
        } else animatedAmbient

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            bgBase.copy(alpha = if (colors.isDark) 0.42f else 0.50f),
                            bgBase.copy(alpha = if (colors.isDark) 0.14f else 0.18f),
                            Color.Transparent,
                        ),
                    ),
                )
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            bgBase.copy(alpha = if (colors.isDark) 0.30f else 0.36f),
                            Color.Transparent,
                        ),
                        center = Offset(stageWidthPx / 2f, with(density) { topContentPadding.toPx() } + stageHeightPx * 0.34f),
                        radius = stageWidthPx * 0.92f,
                    ),
                ),
        )

        val stageScale by animateFloatAsState(
            targetValue = if (drawerExpanded) 0.90f else 1.0f,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
            label = "galleryStageScale",
        )
        val stageAlpha by animateFloatAsState(
            targetValue = if (drawerExpanded) 0.92f else 1.0f,
            label = "galleryStageAlpha",
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topContentPadding, bottom = bottomContentPadding)
                .graphicsLayer {
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                    scaleX = stageScale
                    scaleY = stageScale
                    translationY = max((-12).dp.toPx(), min(0f, drawerDragOffset * 0.14f))
                    alpha = stageAlpha
                }
                .pointerInput(stageWidthPx) {
                    val slopPx = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (currentDrawerExpanded || isScrubbing || currentContextMenuOpen) return@awaitEachGesture
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)
                        var totalX = 0f
                        var totalY = 0f
                        var axis = GalleryStageDragAxis.NONE
                        val pointerId = down.id

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) break
                            if (isScrubbing || currentContextMenuOpen) break
                            val delta = change.positionChange()
                            totalX += delta.x
                            totalY += delta.y
                            velocityTracker.addPosition(change.uptimeMillis, change.position)

                            if (axis == GalleryStageDragAxis.NONE) {
                                if (abs(totalX) > slopPx || abs(totalY) > slopPx) {
                                    axis = when {
                                        abs(totalX) >= abs(totalY) -> {
                                            horizontalDragging = true
                                            GalleryStageDragAxis.HORIZONTAL
                                        }
                                        totalY < 0f -> GalleryStageDragAxis.VERTICAL_UP
                                        else -> GalleryStageDragAxis.NONE
                                    }
                                    stageAxis = axis
                                }
                            }

                            when (axis) {
                                GalleryStageDragAxis.HORIZONTAL -> {
                                    change.consume()
                                    val idx = currentActiveIndex
                                    val list = currentBooks
                                    val atStart = idx == 0 && totalX > 0f
                                    val atEnd = idx == list.lastIndex && totalX < 0f
                                    val clamped = if (atStart || atEnd) totalX * 0.25f else totalX
                                    scope.launch { horizontalDragAnim.snapTo(clamped) }
                                }
                                GalleryStageDragAxis.VERTICAL_UP -> {
                                    change.consume()
                                    scope.launch { drawerDragAnim.snapTo(min(0f, totalY)) }
                                }
                                GalleryStageDragAxis.NONE -> Unit
                            }
                        }

                        val finishedAxis = axis
                        stageAxis = GalleryStageDragAxis.NONE
                        when (finishedAxis) {
                            GalleryStageDragAxis.HORIZONTAL -> {
                                val vx = velocityTracker.calculateVelocity().x
                                finishHorizontalDrag(totalX, vx, stageWidthPx)
                            }
                            GalleryStageDragAxis.VERTICAL_UP -> {
                                val vy = velocityTracker.calculateVelocity().y
                                val predicted = totalY + vy * 0.18f
                                if (totalY < with(density) { (-68).dp.toPx() } || predicted < with(density) { (-150).dp.toPx() }) {
                                    expandDrawer()
                                } else {
                                    collapseDrawer()
                                }
                            }
                            GalleryStageDragAxis.NONE -> Unit
                        }
                    }
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (filterChips != null && !drawerExpanded) {
                Box(modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp)) {
                    filterChips()
                }
            }

            Spacer(modifier = Modifier.weight(1f).heightIn(min = 10.dp))

            // Deck stage: strictly centered natural-aspect book cover inside (cardWidth × coverHeight)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp)
                    .height(coverHeight),
                contentAlignment = Alignment.Center,
            ) {
                val first = if (isScrubbing) activeIndex else (activeIndex - 1).coerceAtLeast(0)
                val last = if (isScrubbing) activeIndex else (activeIndex + 1).coerceAtMost(books.lastIndex)
                for (i in first..last) {
                    val book = books[i]
                    val pos = i - activeIndex
                    val isFocused = pos == 0
                    val drag = if (isScrubbing) 0f else horizontalDragOffset
                    val dpRatio = drag / pageStridePx
                    val proximity = if (isFocused) {
                        1f - abs(dpRatio).coerceIn(0f, 1f)
                    } else {
                        (-pos * dpRatio).coerceIn(0f, 1f)
                    }
                    val cardTiltX = if (isFocused) tilt.first else 0f
                    val cardTiltY = if (isFocused) tilt.second else 0f
                    val coverIdentity = book.coverIdentity(accountScopeKey)

                    androidx.compose.runtime.key(coverIdentity) {
                        val personal = book !is LibraryBookItem.Server || book.book.sharedLibraryId == null
                        GalleryStageCover(
                            book = book,
                            coverIdentity = coverIdentity,
                            displayMode = displayMode,
                            maxWidth = cardWidth,
                            maxHeight = coverHeight,
                            isDownloading = book is LibraryBookItem.Server && book.book.id in downloadingBookIds,
                            tiltX = cardTiltX,
                            tiltY = cardTiltY,
                            interactionEnabled = isFocused && !drawerExpanded && !isScrubbing &&
                                !isContextMenuOpen && stageAxis == GalleryStageDragAxis.NONE &&
                                abs(horizontalDragOffset) < 2f && abs(drawerDragOffset) < 2f,
                            peekCover = peekCover,
                            loadCover = loadCover,
                            loadCoverBridge = loadCoverBridge,
                            onDominantExtracted = { color ->
                                if (dominantColors[book.stableId] == null) {
                                    dominantColors[book.stableId] = color
                                }
                            },
                            onClick = {
                                if (isFocused && !drawerExpanded && !isScrubbing && !isContextMenuOpen &&
                                    stageAxis == GalleryStageDragAxis.NONE &&
                                    abs(horizontalDragOffset) < 2f && abs(drawerDragOffset) < 2f
                                ) {
                                    onOpenBook(book)
                                }
                            },
                            menuContent = { runAction ->
                                BookCardMenuContent(
                                    item = book,
                                    isTrashMode = false,
                                    canOrganize = personal,
                                    runAction = runAction,
                                    onOpen = { onOpenBook(book) },
                                    onOpenDetail = { onOpenDetail(book) },
                                    onOrganize = onOrganize?.let { cb -> { kind -> cb(book, kind) } },
                                    shelfMenu = shelfMenu,
                                    onTogglePin = onTogglePin?.let { cb -> { cb(book) } },
                                    onToggleHide = onToggleHide?.let { cb -> { cb(book) } },
                                    onUploadToServer = if (canUploadToServer) onUploadToServer?.let { cb -> { cb(book) } } else null,
                                    onDownload = onDownload?.let { cb -> { cb(book) } },
                                    onRemoveDownload = onRemoveDownload?.let { cb -> { cb(book) } },
                                    onMoveToTrash = onMoveToTrash?.let { cb -> { cb(book) } },
                                    onRestoreFromTrash = null,
                                    onPurgeFromTrash = null,
                                )
                            },
                            modifier = Modifier.graphicsLayer {
                                translationX = pos * pageStridePx + drag
                                val scale = 0.91f + 0.09f * proximity
                                scaleX = scale
                                scaleY = scale
                                alpha = 0.66f + 0.34f * proximity
                                rotationY = cardTiltX * 5.5f
                                rotationX = -cardTiltY * 5.5f
                                cameraDistance = 14f * this.density
                            },
                        )
                    }
                }
            }

            // Title & Author (frame 0)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        enabled = !drawerExpanded && !isContextMenuOpen,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!isScrubbing && !isContextMenuOpen &&
                            stageAxis == GalleryStageDragAxis.NONE &&
                            abs(horizontalDragOffset) < 2f &&
                            abs(drawerDragOffset) < 2f
                        ) {
                            onOpenDetail(activeBook)
                        }
                    }
                    .padding(horizontal = 28.dp).padding(top = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = activeBook.title,
                    fontSize = 21.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif,
                    letterSpacing = 0.3.sp,
                    color = colors.ink,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = activeBook.displayAuthor?.takeIf { it.isNotBlank() } ?: " ",
                    fontSize = 14.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            // Hold-to-scrub (160ms) dial scrubber matching iOS GalleryScrubberTrack
            GalleryScrubberTrack(
                count = books.size,
                currentIndex = activeIndex,
                accent = buttonAccentFor(activeBook),
                onScrubStart = {
                    isScrubbing = true
                    stageAxis = GalleryStageDragAxis.NONE
                    scope.launch {
                        horizontalDragAnim.snapTo(0f)
                        drawerDragAnim.snapTo(0f)
                    }
                },
                onScrubIndex = { idx ->
                    val target = books.getOrNull(idx) ?: return@GalleryScrubberTrack
                    if (target.stableId != currentBookId) {
                        currentBookId = target.stableId
                    }
                },
                onScrubEnd = {
                    isScrubbing = false
                },
                modifier = Modifier
                    .padding(bottom = 18.dp)
                    .alpha(if (drawerExpanded) 0f else 1f),
            )
        }

        // Expandable Drawer Overlay (slides continuously with finger drag)
        if (drawerVisible) {
            val dimAlpha = run {
                val reveal = if (drawerHeightPx > 0f) (-drawerDragOffset / drawerHeightPx).coerceIn(0f, 1f) else 0f
                reveal * (if (colors.isDark) 0.24f else 0.08f)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = dimAlpha))
                    .then(
                        if (drawerExpanded) Modifier.clickable { collapseDrawer() }
                        else Modifier,
                    ),
            )

            val drawerOffsetY = if (drawerHeightPx == 0f) stageHeightPx else max(0f, drawerHeightPx + drawerDragOffset)
            GalleryDrawerCard(
                detail = detail.value,
                book = activeBook,
                ambient = bgBase,
                accent = buttonAccentFor(activeBook),
                onOpenBook = {
                    collapseDrawer()
                    onOpenBook(activeBook)
                },
                onOpenDetail = {
                    collapseDrawer()
                    onOpenDetail(activeBook)
                },
                onOpenArchive = {
                    collapseDrawer()
                    onOpenArchive(activeBook)
                },
                onOrganize = onOrganize?.let { cb -> { kind -> collapseDrawer(); cb(activeBook, kind) } },
                shelfMenu = shelfMenu,
                onTogglePin = onTogglePin?.let { cb -> { cb(activeBook) } },
                onToggleHide = onToggleHide?.let { cb -> { cb(activeBook) } },
                onMoveToTrash = onMoveToTrash?.let { cb -> { collapseDrawer(); cb(activeBook) } },
                onDownload = onDownload?.let { cb -> { cb(activeBook) } },
                onRemoveDownload = onRemoveDownload?.let { cb -> { cb(activeBook) } },
                onUploadToServer = onUploadToServer?.let { cb -> { collapseDrawer(); cb(activeBook) } },
                canUploadToServer = canUploadToServer,
                onDragDelta = { dx, dy ->
                    if (drawerAxis == GalleryDrawerDragAxis.NONE) {
                        val slop = with(density) { 8.dp.toPx() }
                        if (abs(dx) > slop || abs(dy) > slop) {
                            drawerAxis = if (abs(dx) >= abs(dy)) {
                                GalleryDrawerDragAxis.HORIZONTAL
                            } else if (dy > 0f) {
                                GalleryDrawerDragAxis.VERTICAL_DOWN
                            } else GalleryDrawerDragAxis.NONE
                        }
                    }
                    when (drawerAxis) {
                        GalleryDrawerDragAxis.HORIZONTAL -> {
                            val idx = currentActiveIndex
                            val atStart = idx == 0 && dx > 0f
                            val atEnd = idx == currentBooks.lastIndex && dx < 0f
                            val clamped = if (atStart || atEnd) dx * 0.25f else dx
                            scope.launch { horizontalDragAnim.snapTo(clamped) }
                        }
                        GalleryDrawerDragAxis.VERTICAL_DOWN -> {
                            scope.launch { drawerDragAnim.snapTo(max(0f, dy) - drawerHeightPx) }
                        }
                        GalleryDrawerDragAxis.NONE -> Unit
                    }
                },
                onDragEnd = { dx, vx, dy, vy ->
                    val finished = drawerAxis
                    drawerAxis = GalleryDrawerDragAxis.NONE
                    when (finished) {
                        GalleryDrawerDragAxis.HORIZONTAL -> finishHorizontalDrag(dx, vx, stageWidthPx)
                        GalleryDrawerDragAxis.VERTICAL_DOWN -> {
                            val predicted = dy + vy * 0.18f
                            if (dy > with(density) { 72.dp.toPx() } || predicted > with(density) { 160.dp.toPx() }) {
                                collapseDrawer()
                            } else {
                                scope.launch {
                                    drawerDragAnim.animateTo(-drawerHeightPx, spring(dampingRatio = 0.88f, stiffness = 380f))
                                }
                            }
                        }
                        GalleryDrawerDragAxis.NONE -> Unit
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 480.dp)
                    .padding(horizontal = 14.dp)
                    .padding(bottom = bottomContentPadding + 12.dp)
                    .onSizeChanged { drawerHeightPx = it.height.toFloat() }
                    .offset { IntOffset(0, drawerOffsetY.roundToInt()) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryStageCover(
    book: LibraryBookItem,
    coverIdentity: String,
    displayMode: CoverDisplayMode,
    maxWidth: Dp,
    maxHeight: Dp,
    isDownloading: Boolean,
    tiltX: Float,
    tiltY: Float,
    interactionEnabled: Boolean,
    peekCover: CoverPeek,
    loadCover: CoverLoad,
    loadCoverBridge: CoverLoad = { _, _ -> null },
    onDominantExtracted: (Color) -> Unit,
    onClick: () -> Unit,
    menuContent: @Composable androidx.compose.foundation.layout.ColumnScope.((() -> Unit) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val contextMenu = LocalBookdockContextMenu.current
    val haptics = LocalHapticFeedback.current
    val anchorKey = "gallery:${book.stableId}"
    val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
    var coverBytes by remember(coverIdentity) { mutableStateOf(peekCover(book, CoverTier.LARGE)) }
    var bridgeCoverBytes by remember(coverIdentity) { mutableStateOf<ByteArray?>(null) }
    var coverLoadFinished by remember(coverIdentity) { mutableStateOf(coverBytes != null || !book.hasConfirmedCover) }
    var coverBounds by remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(coverIdentity) {
        if (coverBytes == null) {
            val bridgeJob = launch {
                val bridge = loadCoverBridge(book, CoverTier.LARGE)
                if (coverBytes == null && bridge != null && bridge.isNotEmpty()) {
                    bridgeCoverBytes = bridge
                    val color = withContext(Dispatchers.Default) { extractDominantColor(bridge) }
                    if (color != null) onDominantExtracted(color)
                }
            }
            val loaded = loadCover(book, CoverTier.LARGE)
            bridgeJob.cancel()
            coverBytes = loaded
            if (loaded == null) bridgeCoverBytes = null
        }
        coverLoadFinished = true
        val bytes = coverBytes ?: return@LaunchedEffect
        val color = withContext(Dispatchers.Default) { extractDominantColor(bytes) }
        if (color != null) onDominantExtracted(color)
    }
    LaunchedEffect(isLifted, coverIdentity, coverBytes, bridgeCoverBytes) {
        if (isLifted) (coverBytes ?: bridgeCoverBytes)?.let { warmCoverAccent(coverIdentity, it) }
    }

    val shape = ContinuousRoundedCornerShape(8.dp)
    val magnitude = hypot(tiltX.toDouble(), tiltY.toDouble()).toFloat().coerceIn(0f, 1f)
    val shadowDx = (-tiltX * 8f).dp
    val shadowDy = (-tiltY * 8f).dp

    Box(
        modifier = modifier
            .widthIn(max = maxWidth)
            .heightIn(max = maxHeight)
            .alpha(if (isLifted) 0f else 1f)
            .then(if (isLifted) Modifier.clearAndSetSemantics {} else Modifier)
            .onGloballyPositioned { coords ->
                coverBounds = Rect(
                    offset = coords.positionInRoot(),
                    size = Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                )
            }
            .dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = 22.dp,
                    offset = DpOffset(shadowDx, 12.dp + shadowDy),
                    color = Color.Black.copy(alpha = 0.20f),
                ),
            )
            .dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = 6.dp,
                    offset = DpOffset(shadowDx, 3.dp + shadowDy),
                    color = Color.Black.copy(alpha = 0.08f),
                ),
            )
            .clip(shape)
            .combinedClickable(
                enabled = interactionEnabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = {
                    val bounds = coverBounds
                    if (interactionEnabled && contextMenu != null && bounds != null &&
                        bounds.width > 0f && bounds.height > 0f
                    ) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        contextMenu.show(
                            BookdockContextMenuRequest(
                                anchorKey = anchorKey,
                                anchorBounds = bounds,
                                previewScale = 1.04f,
                                previewShadowShape = shape,
                                preview = {
                                    BookCoverView(
                                        title = book.title,
                                        author = book.displayAuthor,
                                        format = book.format,
                                        paletteSeed = book.paletteSeed,
                                        customPaletteId = book.customPaletteId,
                                        coverBytes = coverBytes,
                                        displayMode = displayMode,
                                        tier = CoverTier.LARGE,
                                        heroPlaceholder = true,
                                        naturalAspectInFullMode = true,
                                        cornerRadius = 8.dp,
                                        centerContent = true,
                                        isDownloading = isDownloading,
                                        coverIdentity = coverIdentity,
                                        bridgeCoverBytes = bridgeCoverBytes,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                },
                                menuContent = { _, runAfterDismiss ->
                                    menuContent(runAfterDismiss)
                                },
                            ),
                        )
                    }
                },
            )
            .drawWithContent {
                drawContent()
                if (magnitude > 0.005f) {
                    val peak = if (colors.isDark) 0.18f else 0.22f
                    drawRect(
                        brush = Brush.linearGradient(
                            0.0f to Color.Transparent,
                            0.36f to Color.White.copy(alpha = peak * magnitude * 0.45f),
                            0.50f to Color.White.copy(alpha = peak * magnitude),
                            0.64f to Color.White.copy(alpha = peak * magnitude * 0.35f),
                            1.0f to Color.Transparent,
                            start = Offset(size.width * (0.15f - tiltX * 0.65f), size.height * (0.05f - tiltY * 0.65f)),
                            end = Offset(size.width * (0.85f - tiltX * 0.65f), size.height * (0.95f - tiltY * 0.65f)),
                        ),
                    )
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.36f * magnitude),
                                Color.Transparent,
                                Color.White.copy(alpha = 0.09f * magnitude),
                            ),
                            start = Offset(size.width * (0.5f - tiltX * 0.5f), size.height * (0.5f - tiltY * 0.5f)),
                            end = Offset(size.width * (0.5f + tiltX * 0.5f), size.height * (0.5f + tiltY * 0.5f)),
                        ),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Keep natural book aspect ratio (never stretch to fill a boxy card!).
        BookCoverView(
            title = book.title,
            author = book.displayAuthor,
            format = book.format,
            paletteSeed = book.paletteSeed,
            customPaletteId = book.customPaletteId,
            coverBytes = coverBytes,
            displayMode = displayMode,
            tier = CoverTier.LARGE,
            heroPlaceholder = true,
            naturalAspectInFullMode = true,
            cornerRadius = 8.dp,
            centerContent = true,
            isDownloading = isDownloading,
            coverIdentity = coverIdentity,
            bridgeCoverBytes = bridgeCoverBytes,
            showQuietPlaceholder = book.hasConfirmedCover && !coverLoadFinished,
            modifier = Modifier
                .widthIn(max = maxWidth)
                .heightIn(max = maxHeight),
        )
    }
}

/**
 * Dial-style hold-to-scrub track mirrored 1:1 from iOS `GalleryScrubberTrack`:
 * - Requires 160ms hold before entering scrub mode so casual taps/swipes never jump books.
 * - Anchors `dragStartFraction` when scrubbing begins and clamps overshoot baseline so
 *   reversing off either boundary responds immediately without unwinding dead distance.
 * - Uses continuous Gaussian wave height/opacity falloff around the exact `thumbX`.
 */
@Composable
private fun GalleryScrubberTrack(
    count: Int,
    currentIndex: Int,
    accent: Color,
    onScrubStart: () -> Unit,
    onScrubIndex: (Int) -> Unit,
    onScrubEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scrubberLabel = stringResource(R.string.gallery_scrubber_label)
    val counterText = "${min(currentIndex + 1, max(count, 1))} / ${max(count, 1)}"

    var isDragging by remember { mutableStateOf(false) }
    var lastTickMs by remember { mutableLongStateOf(0L) }
    val currentCount by rememberUpdatedState(count)
    val currentIdx by rememberUpdatedState(currentIndex)
    val latestOnStart by rememberUpdatedState(onScrubStart)
    val latestOnIndex by rememberUpdatedState(onScrubIndex)
    val latestOnEnd by rememberUpdatedState(onScrubEnd)

    val trackWidthDp by animateDpAsState(
        targetValue = if (isDragging) 240.dp else 140.dp,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f),
        label = "scrubberTrackWidth",
    )
    val backingAlpha by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = tween(160),
        label = "scrubberBackingAlpha",
    )

    fun fireTick() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTickMs < 35L) return
        lastTickMs = now
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun fireBoundaryBump() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTickMs < 180L) return
        lastTickMs = now
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    val maxVisibleTicks = min(max(count, 1), if (isDragging) 25 else 15)
    val fraction = if (count > 1) currentIndex.toFloat() / (count - 1).toFloat() else 0.5f

    Box(
        modifier = modifier
            .width(256.dp)
            .height(36.dp)
            .semantics {
                contentDescription = scrubberLabel
                stateDescription = counterText
            }
            .pointerInput(Unit) {
                val activeUsablePx = with(density) { 220.dp.toPx() }.coerceAtLeast(1f)
                val cancelSlopPx = with(density) { 12.dp.toPx() }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    // Wait 160ms before activating scrubbing so casual taps never jump books.
                    var aborted = false
                    val releasedEarly = withTimeoutOrNull(160L) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: return@withTimeoutOrNull true
                            if (!change.pressed) return@withTimeoutOrNull true
                            if ((change.position - down.position).getDistance() > cancelSlopPx) {
                                aborted = true
                                return@withTimeoutOrNull true
                            }
                        }
                        @Suppress("UNREACHABLE_CODE")
                        true
                    }
                    if (releasedEarly != null || aborted) return@awaitEachGesture

                    // Activated scrub mode!
                    isDragging = true
                    latestOnStart()
                    fireTick()
                    val total = currentCount
                    var anchorFraction = if (total > 1) currentIdx.toFloat() / (total - 1).toFloat() else 0.5f
                    var lastX = down.position.x
                    var accumDx = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) break
                        val dx = change.position.x - lastX
                        lastX = change.position.x
                        change.consume()

                        if (currentCount <= 1) {
                            latestOnIndex(0)
                            continue
                        }

                        accumDx += dx
                        val rawFraction = anchorFraction + accumDx / activeUsablePx
                        // Clamp baseline on boundary overshoot so reversing direction responds instantly
                        // instead of forcing the user to unwind dead travel past either edge!
                        val clamped = when {
                            rawFraction < 0f -> {
                                anchorFraction = 0f
                                accumDx = 0f
                                0f
                            }
                            rawFraction > 1f -> {
                                anchorFraction = 1f
                                accumDx = 0f
                                1f
                            }
                            else -> rawFraction
                        }
                        val nextIdx = (clamped * (currentCount - 1)).roundToInt().coerceIn(0, currentCount - 1)
                        val prevIdx = currentIdx
                        val isEdge = (rawFraction < 0f && prevIdx == 0) || (rawFraction > 1f && prevIdx == currentCount - 1)
                        if (nextIdx != prevIdx) {
                            latestOnIndex(nextIdx)
                            fireTick()
                        } else if (isEdge) {
                            fireBoundaryBump()
                        }
                    }

                    isDragging = false
                    latestOnEnd()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val knobWidthPx = with(density) { (if (isDragging) 3.5.dp else 2.5.dp).toPx() }
        val knobHeightPx = with(density) { (if (isDragging) 19.dp else 12.dp).toPx() }
        val trackWidthPx = with(density) { trackWidthDp.toPx() }
        val usableWidthPx = max(trackWidthPx - knobWidthPx - with(density) { 16.dp.toPx() }, 1f)
        val leadingInsetPx = (trackWidthPx - usableWidthPx) / 2f
        val thumbX = if (count > 1) leadingInsetPx + usableWidthPx * fraction else trackWidthPx * 0.5f

        // Soft frosted pill backing appears only while actively scrubbing.
        if (backingAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .width(trackWidthDp + 16.dp)
                    .height(36.dp)
                    .graphicsLayer {
                        alpha = backingAlpha
                        val s = 0.92f + 0.08f * backingAlpha
                        scaleX = s
                        scaleY = s
                    }
                    .dropShadow(
                        shape = CircleShape,
                        shadow = Shadow(
                            radius = 10.dp,
                            offset = DpOffset(0.dp, 3.dp),
                            color = Color.Black.copy(alpha = if (colors.isDark) 0.24f else 0.08f),
                        ),
                    )
                    .clip(CircleShape)
                    .background(colors.glassSurface.copy(alpha = 0.94f))
                    .border(0.5.dp, colors.ink.copy(alpha = if (colors.isDark) 0.14f else 0.08f), CircleShape),
            )
        }

        // Exact pixel-positioned Gaussian wave ticks + unified indicator bar.
        Canvas(
            modifier = Modifier
                .width(trackWidthDp)
                .height(36.dp),
        ) {
            val centerY = size.height / 2f
            val waveSigma = with(density) { (if (isDragging) 24.dp else 18.dp).toPx() }
            val baseHeight = with(density) { (if (isDragging) 6.dp else 5.dp).toPx() }
            val peakLift = with(density) { (if (isDragging) 6.5.dp else 3.5.dp).toPx() }
            val baseOpacity = if (isDragging) {
                if (colors.isDark) 0.26f else 0.20f
            } else {
                if (colors.isDark) 0.18f else 0.14f
            }
            val waveOpacity = if (isDragging) 0.22f else 0.14f
            val tickWidth = with(density) { 1.5.dp.toPx() }

            for (idx in 0 until maxVisibleTicks) {
                val tickFrac = if (maxVisibleTicks > 1) idx.toFloat() / (maxVisibleTicks - 1).toFloat() else 0.5f
                val tickX = leadingInsetPx + usableWidthPx * tickFrac
                val dist = abs(tickX - thumbX)
                val normalized = dist / waveSigma
                val wave = exp(-(normalized * normalized).toDouble()).toFloat()
                val overlapFade = ((dist - knobWidthPx * 0.6f) / with(density) { 6.dp.toPx() }).coerceIn(0f, 1f)
                val edgeFade = max(0.35f, 1.0f - abs(tickFrac - 0.5f) * 1.05f)
                val h = baseHeight + peakLift * wave
                val a = (baseOpacity + waveOpacity * wave) * edgeFade * overlapFade
                drawRoundRect(
                    color = colors.ink.copy(alpha = a),
                    topLeft = Offset(tickX - tickWidth / 2f, centerY - h / 2f),
                    size = Size(tickWidth, h),
                    cornerRadius = CornerRadius(tickWidth / 2f, tickWidth / 2f),
                )
            }

            // Indicator bar
            drawRoundRect(
                color = if (isDragging) accent else colors.ink.copy(alpha = if (colors.isDark) 0.48f else 0.38f),
                topLeft = Offset(thumbX - knobWidthPx / 2f, centerY - knobHeightPx / 2f),
                size = Size(knobWidthPx, knobHeightPx),
                cornerRadius = CornerRadius(knobWidthPx / 2f, knobWidthPx / 2f),
            )
        }

        // Edge-clamped floating X / N badge kept high above thumb.
        if (backingAlpha > 0.01f) {
            val bubbleHalfPx = with(density) { 44.dp.toPx() }
            val clampedX = thumbX.coerceIn(bubbleHalfPx, max(bubbleHalfPx, trackWidthPx - bubbleHalfPx))
            val offsetX = (clampedX - trackWidthPx / 2f).roundToInt()
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(offsetX, with(density) { (-52).dp.roundToPx() }) }
                    .graphicsLayer {
                        alpha = backingAlpha
                        val s = 0.85f + 0.15f * backingAlpha
                        scaleX = s
                        scaleY = s
                    }
                    .dropShadow(
                        shape = CircleShape,
                        shadow = Shadow(
                            radius = 10.dp,
                            offset = DpOffset(0.dp, 4.dp),
                            color = Color.Black.copy(alpha = 0.12f),
                        ),
                    )
                    .clip(CircleShape)
                    .background(colors.glassSurface.copy(alpha = 0.96f))
                    .border(0.5.dp, colors.ink.copy(alpha = 0.08f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(
                    text = counterText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
            }
        }
    }
}

@Composable
private fun GalleryDrawerCard(
    detail: app.bookdock.android.model.BookArchiveDetail?,
    book: LibraryBookItem,
    ambient: Color,
    accent: Color,
    onOpenBook: () -> Unit,
    onOpenDetail: () -> Unit,
    onOpenArchive: () -> Unit,
    onOrganize: ((DirectoryKind) -> Unit)?,
    shelfMenu: ShelfMenu?,
    onTogglePin: (() -> Unit)?,
    onToggleHide: (() -> Unit)?,
    onMoveToTrash: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onRemoveDownload: (() -> Unit)?,
    onUploadToServer: (() -> Unit)?,
    canUploadToServer: Boolean,
    onDragDelta: (dx: Float, dy: Float) -> Unit,
    onDragEnd: (dx: Float, vx: Float, dy: Float, vy: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestDragDelta by rememberUpdatedState(onDragDelta)
    val colors = BookdockTheme.colors
    val shape = ContinuousRoundedCornerShape(28.dp)
    var menuExpanded by remember { mutableStateOf(false) }
    val personal = book !is LibraryBookItem.Server || book.book.sharedLibraryId == null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = 24.dp,
                    offset = DpOffset(0.dp, 8.dp),
                    color = Color.Black.copy(alpha = if (colors.isDark) 0.36f else 0.12f),
                ),
            )
            .clip(shape)
            .background(colors.glassSurface.copy(alpha = 0.96f))
            .background(ambient.copy(alpha = if (colors.isDark) 0.14f else 0.20f))
            .border(0.5.dp, colors.ink.copy(alpha = if (colors.isDark) 0.10f else 0.06f), shape)
            .pointerInput(Unit) {
                val velocity = VelocityTracker()
                var totalX = 0f
                var totalY = 0f
                detectDragGestures(
                    onDragStart = {
                        totalX = 0f
                        totalY = 0f
                        velocity.resetTracking()
                    },
                    onDragEnd = {
                        val v = velocity.calculateVelocity()
                        latestDragEnd(totalX, v.x, totalY, v.y)
                    },
                    onDragCancel = {
                        latestDragEnd(0f, 0f, 0f, 0f)
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        totalX += amount.x
                        totalY += amount.y
                        velocity.addPosition(change.uptimeMillis, change.position)
                        latestDragDelta(totalX, totalY)
                    },
                )
            }
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.ink.copy(alpha = 0.20f)),
        )

        val pct = book.progressPercent.coerceIn(0.0, 100.0)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = book.progressDisplayText ?: "0%",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink.copy(alpha = 0.85f),
                )
                val remaining = detail?.remainingSeconds?.takeIf { it > 0 }
                val seconds = remaining ?: detail?.totalSeconds ?: 0
                if (seconds > 0) {
                    val duration = app.bookdock.android.model.formatArchiveDuration(
                        seconds, androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "en",
                    )
                    val label = if (remaining != null) stringResource(R.string.archive_book_card_remaining) + " " + duration
                        else stringResource(R.string.gallery_read_duration_fmt, duration)
                    Text(" · $label", fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1)
                }
                Spacer(modifier = Modifier.weight(1f))
                book.lastReadAtMs?.takeIf { it > 0L }?.let {
                    Text(
                        text = formatRelativeIdeaTime(it),
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(colors.ink.copy(alpha = if (colors.isDark) 0.14f else 0.08f)),
            ) {
                if (pct > 0.0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.03f, 1f))
                            .height(5.dp)
                            .clip(CircleShape)
                            .background(accent),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DrawerActionButton(
                label = stringResource(R.string.gallery_action_detail),
                icon = Icons.Outlined.Info,
                onClick = onOpenDetail,
                modifier = Modifier.weight(1f),
            )
            DrawerActionButton(
                label = stringResource(R.string.gallery_action_archive),
                icon = Icons.Outlined.Assessment,
                onClick = onOpenArchive,
                modifier = Modifier.weight(1f),
            )
            Box {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(ContinuousRoundedCornerShape(14.dp))
                        .background(colors.ink.copy(alpha = if (colors.isDark) 0.12f else 0.06f))
                        .clickable(role = Role.Button) { menuExpanded = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreHoriz,
                        contentDescription = stringResource(R.string.batch_more),
                        tint = colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
                BookdockPopupMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    BookCardMenuContent(
                        item = book,
                        isTrashMode = false,
                        canOrganize = personal,
                        runAction = { action ->
                            menuExpanded = false
                            action()
                        },
                        onOpen = onOpenBook,
                        onOpenDetail = onOpenDetail,
                        onOrganize = onOrganize,
                        shelfMenu = shelfMenu,
                        onTogglePin = onTogglePin,
                        onToggleHide = onToggleHide,
                        onUploadToServer = if (canUploadToServer) onUploadToServer else null,
                        onDownload = onDownload,
                        onRemoveDownload = onRemoveDownload,
                        onMoveToTrash = onMoveToTrash,
                        onRestoreFromTrash = null,
                        onPurgeFromTrash = null,
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(ContinuousRoundedCornerShape(14.dp))
            .background(colors.ink.copy(alpha = if (colors.isDark) 0.12f else 0.06f))
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = colors.ink, modifier = Modifier.size(17.dp))
        Text(text = label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1)
    }
}

@Composable
private fun rememberGalleryMotionTilt(enabled: Boolean): Pair<Float, Float> {
    val context = LocalContext.current
    var tilt by remember { mutableStateOf(0f to 0f) }

    DisposableEffect(context, enabled) {
        if (!enabled) {
            tilt = 0f to 0f
            return@DisposableEffect onDispose {}
        }
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (manager == null || sensor == null) {
            return@DisposableEffect onDispose {}
        }
        var baseX: Float? = null
        var baseY: Float? = null
        var curX = 0f
        var curY = 0f
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val gx = event.values[0]
                val gy = event.values[1]
                if (baseX == null || baseY == null) {
                    baseX = gx
                    baseY = gy
                    return
                }
                val dx = gx - baseX!!
                val dy = gy - baseY!!
                // Slowly drift neutral holding posture toward current grip (matching iOS GalleryMotionTuning).
                baseX = baseX!! + dx * 0.008f
                baseY = baseY!! + dy * 0.008f
                val targetX = (-dx / 2.4f).coerceIn(-1f, 1f)
                val targetY = (dy / 2.4f).coerceIn(-1f, 1f)
                curX += (targetX - curX) * 0.20f
                curY += (targetY - curY) * 0.20f
                if (abs(curX) < 0.003f) curX = 0f
                if (abs(curY) < 0.003f) curY = 0f
                tilt = curX to curY
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose {
            manager.unregisterListener(listener)
            tilt = 0f to 0f
        }
    }
    return tilt
}

/** 12-hue-bucket weighted dominant color extraction mirrored 1:1 from iOS `CoverDominantColorExtractor`. */
private fun extractDominantColor(bytes: ByteArray): Color? = runCatching {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
    val sample = max(1, max(opts.outWidth, opts.outHeight) / 24)
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    try {
        val buckets = 12
        val weights = FloatArray(buckets)
        val rSums = FloatArray(buckets)
        val gSums = FloatArray(buckets)
        val bSums = FloatArray(buckets)
        val hsv = FloatArray(3)
        for (y in 0 until bmp.height) {
            for (x in 0 until bmp.width) {
                val px = bmp.getPixel(x, y)
                if (android.graphics.Color.alpha(px) < 153) continue
                val r = android.graphics.Color.red(px) / 255f
                val g = android.graphics.Color.green(px) / 255f
                val b = android.graphics.Color.blue(px) / 255f
                android.graphics.Color.RGBToHSV(
                    android.graphics.Color.red(px),
                    android.graphics.Color.green(px),
                    android.graphics.Color.blue(px),
                    hsv,
                )
                val sat = hsv[1]
                val bri = hsv[2]
                if (sat < 0.16f || bri < 0.10f || bri > 0.94f) continue
                val midLightness = 1f - abs(bri - 0.48f) * 1.15f
                val w = sat * max(0.25f, midLightness)
                val bucket = min(buckets - 1, ((hsv[0] / 360f) * buckets).toInt())
                weights[bucket] += w
                rSums[bucket] += r * w
                gSums[bucket] += g * w
                bSums[bucket] += b * w
            }
        }
        val best = weights.indices.maxByOrNull { weights[it] } ?: return null
        if (weights[best] <= 0.8f) return null
        val w = weights[best]
        Color(red = rSums[best] / w, green = gSums[best] / w, blue = bSums[best] / w)
    } finally {
        bmp.recycle()
    }
}.getOrNull()

private fun tuneAmbientColor(base: Color, dark: Boolean): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base.toArgb(), hsv)
    if (dark) {
        hsv[1] = min(hsv[1] * 0.62f, 0.46f)
        hsv[2] = min(max(hsv[2] * 0.42f, 0.22f), 0.36f)
    } else {
        hsv[1] = min(hsv[1] * 0.40f, 0.28f)
        hsv[2] = 0.96f
    }
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private fun tuneButtonAccent(base: Color, dark: Boolean): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base.toArgb(), hsv)
    if (dark) {
        hsv[1] = (hsv[1] * 0.68f).coerceIn(0.25f, 0.52f)
        hsv[2] = hsv[2].coerceIn(0.74f, 0.88f)
    } else {
        hsv[1] = (hsv[1] * 0.90f).coerceIn(0.32f, 0.72f)
        hsv[2] = (hsv[2] * 0.88f).coerceIn(0.36f, 0.56f)
    }
    return Color(android.graphics.Color.HSVToColor(hsv))
}
