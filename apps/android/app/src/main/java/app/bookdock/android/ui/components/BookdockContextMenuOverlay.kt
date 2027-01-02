package app.bookdock.android.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Request payload for [BookdockContextMenuOverlay].
 * [anchorBounds] must be in unclipped root window coordinates so the preview lifts
 * at its true size and position even near the edge of a scrolling list/grid.
 */
class BookdockContextMenuRequest(
    val anchorKey: Any? = null,
    val anchorBounds: Rect,
    val previewScale: Float = 1.08f,
    val previewShadowShape: androidx.compose.ui.graphics.Shape? = null,
    val preview: @Composable () -> Unit,
    val menuContent: @Composable ColumnScope.(dismiss: () -> Unit, runAfterDismiss: (() -> Unit) -> Unit) -> Unit,
)

class BookdockContextMenuController {
    var activeRequest by mutableStateOf<BookdockContextMenuRequest?>(null)
        private set
    var isDismissing by mutableStateOf(false)
        private set
    private var pendingAction: (() -> Unit)? = null

    fun show(request: BookdockContextMenuRequest) {
        pendingAction = null
        isDismissing = false
        activeRequest = request
    }

    /** Triggers the continuous exit animation before removing the overlay. */
    fun dismiss() {
        if (activeRequest == null || isDismissing) return
        pendingAction = null
        isDismissing = true
    }

    /** Plays the exit animation first, then runs [action] once the overlay is removed. */
    fun dismissAndRun(action: () -> Unit) {
        if (isDismissing) return
        if (activeRequest == null) {
            action()
            return
        }
        pendingAction = action
        isDismissing = true
    }

    /** Called once the exit animation finishes. */
    fun finishDismiss() {
        val action = pendingAction
        pendingAction = null
        isDismissing = false
        activeRequest = null
        action?.invoke()
    }

    /** Clears the overlay immediately (e.g. when navigating to another screen or opening the reader). */
    fun dismissImmediately() {
        pendingAction = null
        isDismissing = false
        activeRequest = null
    }
}

val LocalBookdockContextMenu = staticCompositionLocalOf<BookdockContextMenuController?> { null }
val LocalBookdockContextMenuOrigin = staticCompositionLocalOf { Offset.Zero }

class ContextMenuAnchorBounds {
    var rect: Rect = Rect.Zero
}

@Composable
fun Modifier.contextMenuAnchor(bounds: ContextMenuAnchorBounds): Modifier {
    val origin = LocalBookdockContextMenuOrigin.current
    return this.onGloballyPositioned { coords ->
        val topLeft = coords.positionInRoot() - origin
        bounds.rect = Rect(topLeft, Size(coords.size.width.toFloat(), coords.size.height.toFloat()))
    }
}

/**
 * Provides a sheet-scoped [BookdockContextMenuController] and renders its overlay with
 * `matchParentSize()` so wrap-content modal sheets keep their natural height.
 */
@Composable
fun BookdockLocalContextMenuHost(
    modifier: Modifier = Modifier,
    includeWindowInsets: Boolean = false,
    content: @Composable () -> Unit,
) {
    val hazeState = rememberHazeState()
    val controller = remember { BookdockContextMenuController() }
    var originInRoot by remember { mutableStateOf(Offset.Zero) }
    CompositionLocalProvider(
        LocalBookdockContextMenu provides controller,
        LocalBookdockContextMenuOrigin provides originInRoot,
    ) {
        Box(
            modifier = modifier.onGloballyPositioned { coords ->
                originInRoot = coords.positionInRoot()
            },
        ) {
            Box(
                modifier = Modifier
                    .then(if (controller.activeRequest != null) Modifier.clearAndSetSemantics {} else Modifier)
                    .hazeSource(hazeState),
            ) {
                content()
            }
            val active = controller.activeRequest
            if (active != null) {
                BookdockContextMenuOverlay(
                    request = active,
                    hazeState = hazeState,
                    isDismissing = controller.isDismissing,
                    includeWindowInsets = includeWindowInsets,
                    modifier = Modifier.matchParentSize(),
                    onDismiss = controller::dismiss,
                    onRunAfterDismiss = controller::dismissAndRun,
                    onDismissFinished = controller::finishDismiss,
                )
            }
        }
    }
}

/**
 * Full-screen in-window context menu overlay mirroring iOS `.contextMenu`:
 * - Blurs the entire underlying UI (including top/bottom bars) using Haze.
 * - Lifts the target preview with a subtle spring scale and shadow.
 * - Computes menu placement strictly outside the preview, shifting the preview upward
 *   when near the bottom edge so the menu never covers the target item.
 */
@Composable
fun BookdockContextMenuOverlay(
    request: BookdockContextMenuRequest,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    isDismissing: Boolean = false,
    includeWindowInsets: Boolean = true,
    onDismiss: () -> Unit,
    onRunAfterDismiss: (() -> Unit) -> Unit = { action ->
        onDismiss()
        action()
    },
    onDismissFinished: () -> Unit = onDismiss,
) {
    val colors = BookdockTheme.colors
    val density = LocalDensity.current
    var entered by remember(request) { mutableStateOf(false) }
    var menuSize by remember(request) { mutableStateOf(IntSize.Zero) }
    val showing = entered && !isDismissing

    LaunchedEffect(request) {
        entered = true
    }
    LaunchedEffect(request, isDismissing) {
        if (isDismissing) {
            delay(210L)
            onDismissFinished()
        }
    }

    BackHandler(enabled = !isDismissing, onBack = onDismiss)

    val scrimProgress by animateFloatAsState(
        targetValue = if (showing) 1f else 0f,
        animationSpec = tween(durationMillis = if (showing) 210 else 190),
        label = "contextMenuScrim",
    )
    val targetPreviewScale = request.previewScale
    val previewScale by animateFloatAsState(
        targetValue = if (showing) targetPreviewScale else 1f,
        animationSpec = if (showing) {
            spring(dampingRatio = 0.72f, stiffness = 460f)
        } else {
            tween(durationMillis = 190)
        },
        label = "contextMenuPreviewScale",
    )
    val menuAlpha by animateFloatAsState(
        targetValue = if (showing && menuSize.height > 0) 1f else 0f,
        animationSpec = tween(durationMillis = if (showing) 160 else 130),
        label = "contextMenuAlpha",
    )
    val menuScale by animateFloatAsState(
        targetValue = if (showing && menuSize.height > 0) 1f else 0.84f,
        animationSpec = if (showing) {
            spring(dampingRatio = 0.76f, stiffness = 520f)
        } else {
            tween(durationMillis = 150)
        },
        label = "contextMenuScale",
    )

    val statusBarTopPx = if (includeWindowInsets) {
        with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
    } else 0f
    val navBarBottomPx = if (includeWindowInsets) {
        with(density) { WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx() }
    } else 0f
    val edgeMarginPx = with(density) { 16.dp.toPx() }
    val gapPx = with(density) { 12.dp.toPx() }

    val blurStyle = remember(colors.isDark, colors.canvas) {
        HazeStyle(
            backgroundColor = colors.canvas,
            tint = HazeTint(colors.canvas.copy(alpha = if (colors.isDark) 0.42f else 0.30f)),
            blurRadius = 22.dp,
            noiseFactor = 0f,
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .semantics { isTraversalGroup = true }
            .clickable(
                enabled = !isDismissing,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        // Crossfade the Haze blur and scrim smoothly in and out with the lift/drop motion.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimProgress }
                .hazeEffect(state = hazeState, style = blurStyle)
                .background(Color.Black.copy(alpha = if (colors.isDark) 0.38f else 0.18f)),
        )
        val containerWidthPx = constraints.maxWidth.toFloat()
        val containerHeightPx = constraints.maxHeight.toFloat()
        val safeTopPx = statusBarTopPx + edgeMarginPx
        val safeBottomPx = containerHeightPx - navBarBottomPx - edgeMarginPx

        val anchor = request.anchorBounds
        val previewWidthPx = anchor.width.coerceAtLeast(1f)
        val previewHeightPx = anchor.height.coerceAtLeast(1f)
        val previewX = anchor.left.coerceIn(
            edgeMarginPx,
            (containerWidthPx - edgeMarginPx - previewWidthPx).coerceAtLeast(edgeMarginPx),
        )

        // Shift the lifted preview upward only as much as needed so the menu always fits below it.
        // Account for the scaled preview's visual expansion so the menu never touches the cover.
        val scaleExtraY = previewHeightPx * (targetPreviewScale - 1f) / 2f
        val effectiveGapPx = gapPx + scaleExtraY

        // Measure menu against the full possible vertical budget (independent of anchor.top and
        // previous menuSize) so it never gets clamped before positioning.
        val maxPossibleMenuHeightPx = (safeBottomPx - safeTopPx - previewHeightPx - effectiveGapPx).coerceAtLeast(120f)
        val menuHeightPx = menuSize.height.toFloat()
        val requiredMenuPx = if (menuHeightPx > 0f) menuHeightPx + effectiveGapPx else 0f

        // Mirror iOS `.contextMenu`: prefer below when it fits; otherwise flip above when it fits;
        // if neither fits cleanly, pick the side with more space and shift the preview as needed.
        val spaceAbove = anchor.top - safeTopPx
        val spaceBelow = safeBottomPx - (anchor.top + previewHeightPx)
        val placeAbove = when {
            menuHeightPx <= 0f -> spaceAbove > spaceBelow
            spaceBelow >= requiredMenuPx -> false
            spaceAbove >= requiredMenuPx -> true
            else -> spaceAbove >= spaceBelow
        }

        val targetPreviewY = if (!showing || menuHeightPx <= 0f) {
            anchor.top
        } else if (placeAbove) {
            anchor.top
                .coerceAtLeast(safeTopPx + requiredMenuPx)
                .coerceAtMost((safeBottomPx - previewHeightPx).coerceAtLeast(safeTopPx))
        } else {
            anchor.top
                .coerceAtMost(safeBottomPx - requiredMenuPx - previewHeightPx)
                .coerceAtLeast(safeTopPx)
        }

        val animatedPreviewOffset by animateIntOffsetAsState(
            targetValue = IntOffset(previewX.roundToInt(), targetPreviewY.roundToInt()),
            animationSpec = if (showing) {
                spring(dampingRatio = 0.78f, stiffness = 440f)
            } else {
                tween(durationMillis = 190)
            },
            label = "contextMenuPreviewOffset",
        )

        val isWidePreview = previewWidthPx > containerWidthPx * 0.65f
        val previewCenterX = previewX + previewWidthPx / 2f
        val alignRight = !isWidePreview && previewCenterX > containerWidthPx / 2f
        val menuWidthPx = menuSize.width.toFloat()
        val menuX = if (menuWidthPx > 0f) {
            val preferredX = when {
                isWidePreview -> previewX + (previewWidthPx - menuWidthPx) / 2f
                alignRight -> previewX + previewWidthPx - menuWidthPx
                else -> previewX
            }
            preferredX.coerceIn(
                edgeMarginPx,
                (containerWidthPx - edgeMarginPx - menuWidthPx).coerceAtLeast(edgeMarginPx),
            )
        } else {
            previewX
        }
        val menuY = if (placeAbove) {
            (animatedPreviewOffset.y - effectiveGapPx - menuHeightPx).coerceAtLeast(safeTopPx)
        } else {
            (animatedPreviewOffset.y + previewHeightPx + effectiveGapPx).coerceAtLeast(safeTopPx)
        }
        val maxMenuHeightDp = with(density) { maxPossibleMenuHeightPx.toDp() }
        val previewShadowShape = request.previewShadowShape

        // Lifted target preview
        Box(
            modifier = Modifier
                .offset { animatedPreviewOffset }
                .width(with(density) { previewWidthPx.toDp() })
                .height(with(density) { previewHeightPx.toDp() })
                .graphicsLayer {
                    scaleX = previewScale
                    scaleY = previewScale
                    // Expand inward from the outer screen edge for side columns; center for wide cards.
                    transformOrigin = TransformOrigin(
                        pivotFractionX = when {
                            isWidePreview -> 0.5f
                            alignRight -> 1f
                            else -> 0f
                        },
                        pivotFractionY = 0.5f,
                    )
                }
                .then(
                    if (previewShadowShape != null) {
                        Modifier.bookdockShadow(
                            shape = previewShadowShape,
                            preset = BookdockShadowPreset.Card,
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            request.preview()
        }

        // Contextual menu strictly outside the preview bounds
        val menuShape = ContinuousRoundedCornerShape(14.dp)
        Surface(
            modifier = Modifier
                .offset { IntOffset(menuX.roundToInt(), menuY.roundToInt()) }
                .onSizeChanged { menuSize = it }
                .widthIn(min = if (isWidePreview) 216.dp else 176.dp, max = if (isWidePreview) 260.dp else 248.dp)
                .heightIn(max = maxMenuHeightDp)
                .graphicsLayer {
                    alpha = menuAlpha
                    scaleX = menuScale
                    scaleY = menuScale
                    transformOrigin = TransformOrigin(
                        pivotFractionX = when {
                            isWidePreview -> 0.5f
                            alignRight -> 1f
                            else -> 0f
                        },
                        pivotFractionY = if (placeAbove) 1f else 0f,
                    )
                }
                .bookdockShadow(
                    shape = menuShape,
                    preset = BookdockShadowPreset.Floating,
                )
                // Swallow taps on menu body so empty gaps don't dismiss unintentionally.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = menuShape,
            color = colors.glassSurface,
            contentColor = colors.ink,
            border = BorderStroke(0.5.dp, colors.cardBorder),
        ) {
            Column(
                modifier = Modifier
                    .width(IntrinsicSize.Max)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
            ) {
                request.menuContent(this, onDismiss, onRunAfterDismiss)
            }
        }
    }
}
