package app.bookdock.android.ui.components

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import com.kyant.shapes.RoundedRectangle
import com.kyant.shapes.UnevenRoundedRectangle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.bookdock.android.ui.theme.BookdockTheme

/**
 * Canonical G2 continuous-curvature shape tokens backed by Kyant0/Shapes.
 * Values are visually matched against iOS Bookdock's slightly larger circular radii:
 * card 11dp ≈ iOS 14-15pt, control 9dp ≈ iOS 10-12pt, dialog 15dp ≈ iOS 16-18pt.
 */
object BookdockShapeTokens {
    val card: Shape = RoundedRectangle(11.dp)
    val control: Shape = RoundedRectangle(9.dp)
    val dialog: Shape = RoundedRectangle(15.dp)
    val sheetTop: Shape = UnevenRoundedRectangle(
        topStart = 20.dp,
        topEnd = 20.dp,
        bottomEnd = 0.dp,
        bottomStart = 0.dp,
    )
    val segmentedTrack: Shape = RoundedRectangle(8.dp)
    val segmentedThumb: Shape = RoundedRectangle(6.dp)
    val capsule: Shape = CircleShape
}

/**
 * Returns true when the current window width is at least 600dp (tablet, unfolded foldable,
 * or landscape phone), corresponding to iOS `horizontalSizeClass == .regular`.
 */
@Composable
fun isBookdockRegularWidth(): Boolean {
    val density = LocalDensity.current
    val widthPx = LocalWindowInfo.current.containerSize.width
    return with(density) { widthPx.toDp() >= 600.dp }
}

/**
 * Shared spacing tokens keeping grouped pages and sheets visually consistent across Android.
 */
object BookdockSpacing {
    val pageHorizontal: Dp = 16.dp
    val sheetHorizontal: Dp = 14.dp
    val sectionGap: Dp = 16.dp
    val sheetSectionGap: Dp = 12.dp
    val sectionHeaderGap: Dp = 5.dp
    val rowVertical: Dp = 8.dp
    val rowMinHeight: Dp = 44.dp
}

/**
 * Standardized shadow presets matching iOS Bookdock's three elevation tiers.
 */
enum class BookdockShadowPreset(
    val lightRadius: Dp,
    val darkRadius: Dp,
    val offsetY: Dp,
    val lightAlpha: Float,
    val darkAlpha: Float,
) {
    /** Floating bubbles, capsules, popovers, and modal dialogs. */
    Floating(lightRadius = 12.dp, darkRadius = 14.dp, offsetY = 4.dp, lightAlpha = 0.11f, darkAlpha = 0.38f),

    /** Large preview cards (e.g. share card preview). */
    Card(lightRadius = 18.dp, darkRadius = 18.dp, offsetY = 8.dp, lightAlpha = 0.12f, darkAlpha = 0.42f),

    /** Small interactive thumbs (switch, segmented control, slider). */
    Subtle(lightRadius = 2.dp, darkRadius = 2.5.dp, offsetY = 1.dp, lightAlpha = 0.10f, darkAlpha = 0.35f),
}

/**
 * Soft iOS-style drop shadow using Compose Foundation's `dropShadow` API
 * (independent radius, offset, and low-opacity alpha matching SwiftUI `.shadow`).
 */
@Composable
fun Modifier.bookdockShadow(
    shape: Shape,
    preset: BookdockShadowPreset,
    spread: Dp = 0.dp,
): Modifier {
    val isDark = BookdockTheme.colors.isDark
    return this.bookdockShadow(
        shape = shape,
        radius = if (isDark) preset.darkRadius else preset.lightRadius,
        offsetY = preset.offsetY,
        lightAlpha = preset.lightAlpha,
        darkAlpha = preset.darkAlpha,
        spread = spread,
    )
}

@Composable
fun Modifier.bookdockShadow(
    shape: Shape,
    radius: Dp = 14.dp,
    offsetY: Dp = 6.dp,
    lightAlpha: Float = 0.12f,
    darkAlpha: Float = 0.42f,
    spread: Dp = 0.dp,
): Modifier {
    val isDark = BookdockTheme.colors.isDark
    return this.dropShadow(
        shape = shape,
        shadow = Shadow(
            radius = radius,
            spread = spread,
            offset = DpOffset(0.dp, offsetY),
            color = Color.Black.copy(alpha = if (isDark) darkAlpha else lightAlpha),
        ),
    )
}

/**
 * Shared Haze frost style for non-WebView chrome floating over scrolling Compose content
 * (e.g. bottom tab bar, library top bar, book detail top bar, storage selection bar).
 *
 * Boundary rule: never apply Haze over the reader WebView; use [BookdockGlassSurface]
 * (opaque fill) there to prevent unblurred text bleed-through and ghosting.
 */
@Composable
fun bookdockFrostStyle(
    tintAlpha: Float? = null,
    backgroundColor: Color = BookdockTheme.colors.canvas,
): HazeStyle {
    val colors = BookdockTheme.colors
    val defaultAlpha = if (colors.isDark) 0.78f else 0.82f
    val alpha = (tintAlpha ?: defaultAlpha).coerceIn(0f, 1f)
    return HazeStyle(
        backgroundColor = backgroundColor,
        tint = HazeTint(backgroundColor.copy(alpha = alpha)),
        blurRadius = 20.dp,
        noiseFactor = 0f,
    )
}

/**
 * Opaque floating surface mirroring iOS Bookdock's `readerGlass` shape and elevation:
 * solid fill to avoid unblurred text bleed-through over WebView/scroll content,
 * 0.5dp hairline stroke, and restrained soft shadow.
 */
@Composable
fun BookdockGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = BookdockShapeTokens.capsule,
    content: @Composable () -> Unit,
) {
    val colors = BookdockTheme.colors
    Surface(
        modifier = modifier.bookdockShadow(
            shape = shape,
            preset = BookdockShadowPreset.Floating,
        ),
        shape = shape,
        color = colors.glassSurface,
        contentColor = colors.ink,
        border = BorderStroke(0.5.dp, colors.cardBorder),
        content = content,
    )
}

/**
 * Refined 28dp circular close button with a 36dp touch target and spring press feedback,
 * matching iOS Bookdock's muted-circle `xmark` sheet dismiss control.
 */
@Composable
fun BookdockCloseButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 600f),
        label = "closeBtnScale",
    )
    Box(
        modifier = modifier
            .size(36.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (pressed) 0.72f else 1f
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(colors.surfaceMuted),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
fun BookdockDragHandle(modifier: Modifier = Modifier) {
    val colors = BookdockTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(34.dp)
                .height(3.5.dp)
                .clip(CircleShape)
                .background(colors.inkTertiary.copy(alpha = 0.42f)),
        )
    }
}

/**
 * Custom Bookdock bottom sheet wrapping Compose's ModalBottomSheet for gesture/IME handling
 * while stripping M3's default container tint, scrim weight, and oversized corner chrome.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookdockSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor: Color = BookdockTheme.colors.groupedCanvas,
    showDragHandle: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val listBoundary = remember(sheetState) {
        object : NestedScrollConnection {
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                // Material settles the sheet with the child's remaining velocity, even at
                // the expanded anchor. An upward fling there can overshoot and scale the sheet.
                return if (available.y < 0f && sheetState.currentValue == SheetValue.Expanded &&
                    sheetState.targetValue == SheetValue.Expanded && !sheetState.isAnimationRunning
                ) {
                    Velocity(0f, available.y)
                } else {
                    Velocity.Zero
                }
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetMaxWidth = 580.dp,
        shape = BookdockShapeTokens.sheetTop,
        containerColor = containerColor,
        contentColor = BookdockTheme.colors.ink,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.34f),
        dragHandle = if (showDragHandle) {
            { BookdockDragHandle() }
        } else {
            null
        },
    ) {
        // The connection must sit inside Material's own nested scroll parent.
        Column(Modifier.fillMaxWidth().nestedScroll(listBoundary), content = content)
    }
}

/**
 * Dual-detent bottom sheet (`PartiallyExpanded` ~50% height ↔ `Expanded` ~94% height),
 * matching iOS `.presentationDetents([.medium, .large])` while keeping the content's
 * layout height locked to the currently visible viewport above the navigation bar / IME.
 *
 * Material3's `ModalBottomSheet` computes both detent anchors from the measured height
 * of its content, yet keeps the content laid out at its full expanded height while the
 * sheet sits at `PartiallyExpanded`—pushing bottom-pinned bars (such as chat composers)
 * off-screen. Reporting the full `maxHeightFraction` to `ModalBottomSheet` while measuring
 * the visible child against `sheetState.requireOffset()` preserves both detents and keeps
 * footers anchored directly above the screen bottom or keyboard on every frame.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookdockDetentSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
    containerColor: Color = BookdockTheme.colors.groupedCanvas,
    showDragHandle: Boolean = true,
    maxHeightFraction: Float = 0.94f,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    val bottomInsets = WindowInsets.ime.union(WindowInsets.navigationBars)
    val statusBars = WindowInsets.statusBars
    var originY by remember { mutableFloatStateOf(0f) }
    var originCalibrated by remember { mutableStateOf(false) }

    val listBoundary = remember(sheetState) {
        object : NestedScrollConnection {
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                // Material settles the sheet with the child's remaining velocity, even at
                // the expanded anchor. An upward fling there can overshoot and scale the sheet.
                return if (available.y < 0f && sheetState.currentValue == SheetValue.Expanded &&
                    sheetState.targetValue == SheetValue.Expanded && !sheetState.isAnimationRunning
                ) {
                    Velocity(0f, available.y)
                } else {
                    Velocity.Zero
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        sheetMaxWidth = 580.dp,
        shape = BookdockShapeTokens.sheetTop,
        containerColor = containerColor,
        contentColor = BookdockTheme.colors.ink,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.34f),
        contentWindowInsets = { WindowInsets(0) },
        dragHandle = null,
    ) {
        val minContentPx = with(density) { 120.dp.roundToPx() }
        val topMarginPx = with(density) { 12.dp.roundToPx() }
        Layout(
            modifier = Modifier
                .fillMaxWidth()
                .nestedScroll(listBoundary)
                .onGloballyPositioned { coords ->
                    val offset = try {
                        sheetState.requireOffset()
                    } catch (_: IllegalStateException) {
                        null
                    }
                    if (offset != null && !offset.isNaN()) {
                        val nextOrigin = coords.positionInWindow().y - offset
                        if (!originCalibrated || abs(nextOrigin - originY) > 1f) {
                            originY = nextOrigin
                            originCalibrated = true
                        }
                    }
                },
            content = {
                if (showDragHandle) {
                    BookdockDragHandle()
                } else {
                    Spacer(Modifier.height(0.dp))
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .consumeWindowInsets(bottomInsets),
                    content = content,
                )
            },
        ) { measurables, constraints ->
            val maxAvailable = if (constraints.hasBoundedHeight) {
                constraints.maxHeight
            } else {
                windowHeightPx
            }
            val effectiveWindowHeight = if (windowHeightPx > 0) windowHeightPx else maxAvailable
            val statusTopPx = statusBars.getTop(density)
            val maxExpandedHeight = (effectiveWindowHeight - statusTopPx - topMarginPx)
                .coerceAtLeast(minContentPx)
            val outerHeight = minOf(
                (effectiveWindowHeight * maxHeightFraction).roundToInt(),
                maxExpandedHeight,
                maxAvailable,
            ).coerceAtLeast(minContentPx)

            val handlePlaceable = measurables[0].measure(
                constraints.copy(minHeight = 0, maxHeight = outerHeight),
            )
            val rawOffset = try {
                sheetState.requireOffset().takeIf { !it.isNaN() }
            } catch (_: IllegalStateException) {
                null
            }
            val bottomInsetPx = bottomInsets.getBottom(density)
            val sheetTopPx = if (rawOffset != null) {
                (if (originCalibrated) originY else 0f) + rawOffset
            } else {
                // Match Material3's initial PartiallyExpanded anchor (~50% height) on frame 1.
                effectiveWindowHeight * 0.5f
            }
            val maxContentHeight = (outerHeight - handlePlaceable.height).coerceAtLeast(minContentPx)
            val visibleContentHeight = (effectiveWindowHeight - sheetTopPx - bottomInsetPx - handlePlaceable.height)
                .roundToInt()
                .coerceIn(minContentPx, maxContentHeight)

            val contentPlaceable = measurables[1].measure(
                Constraints(
                    minWidth = constraints.maxWidth,
                    maxWidth = constraints.maxWidth,
                    minHeight = visibleContentHeight,
                    maxHeight = visibleContentHeight,
                ),
            )

            layout(constraints.maxWidth, outerHeight) {
                handlePlaceable.placeRelative(0, 0)
                contentPlaceable.placeRelative(0, handlePlaceable.height)
            }
        }
    }
}

/**
 * Custom Bookdock popup menu styled after iOS `UIMenu`:
 * 14dp G2 continuous-curvature container, comfortable 232–264dp width,
 * 0.5dp hairline border, and crisp tactile rows.
 */
@Composable
fun BookdockPopupMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset.Zero,
    minWidth: Dp = 176.dp,
    maxWidth: Dp = 248.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.widthIn(min = minWidth, max = maxWidth),
        offset = offset,
        shape = ContinuousRoundedCornerShape(14.dp),
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        // Keep popup window elevation here because DropdownMenu clips dropShadow inside its popup surface.
        shadowElevation = 10.dp,
        border = BorderStroke(0.5.dp, colors.cardBorder),
        content = content,
    )
}

@Composable
fun BookdockMenuSection(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = BookdockTheme.colors.inkTertiary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}

@Composable
fun BookdockMenuDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = BookdockTheme.colors.hairline,
    )
}

/**
 * Thick 6dp translucent section band mirroring iOS `UIMenu` group separators.
 */
@Composable
fun BookdockMenuGroupDivider() {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(colors.ink.copy(alpha = if (colors.isDark) 0.08f else 0.055f)),
    )
}

@Composable
fun BookdockMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = BookdockTheme.colors
    val contentColor = when {
        !enabled -> colors.inkTertiary
        destructive -> colors.destructive
        else -> colors.ink
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 43.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leadingIcon != null) {
            Box(
                modifier = Modifier.size(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                leadingIcon()
            }
        }
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingIcon != null) {
            Box(
                modifier = Modifier.size(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                trailingIcon()
            }
        } else if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Refined grouped card mirroring iOS `insetGrouped` sections:
 * pure surface card over `groupedCanvas`, 14dp corners, ultra-faint 0.5dp border.
 */
@Composable
fun BookdockGroupedCard(
    modifier: Modifier = Modifier,
    shape: Shape = BookdockShapeTokens.card,
    showBorder: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    val swipeGroup = remember { BookdockSwipeGroupState() }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surface,
        contentColor = colors.ink,
        border = if (showBorder) BorderStroke(0.5.dp, colors.cardBorder) else null,
    ) {
        CompositionLocalProvider(LocalBookdockSwipeGroup provides swipeGroup) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
fun BookdockInsetDivider(startIndent: Dp = 16.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent),
        thickness = 0.5.dp,
        color = BookdockTheme.colors.hairline,
    )
}

@Composable
fun BookdockPickerChevron(modifier: Modifier = Modifier) {
    Icon(
        imageVector = Icons.Outlined.UnfoldMore,
        contentDescription = null,
        tint = BookdockTheme.colors.inkTertiary,
        modifier = modifier.size(16.dp),
    )
}

enum class BookdockToastStyle {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

/**
 * Floating translucent capsule toast mirroring iOS Bookdock's `ToastBanner`:
 * semantic status icon, optional Haze frost over Compose content, and optional
 * icon+label action button (e.g. Undo) separated by a hairline divider.
 */
@Composable
fun BookdockToastBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    style: BookdockToastStyle = BookdockToastStyle.INFO,
    actionLabel: String? = null,
    actionIcon: ImageVector? = Icons.AutoMirrored.Outlined.Undo,
    onAction: () -> Unit = {},
    hazeState: HazeState? = null,
) {
    val colors = BookdockTheme.colors
    val statusIcon = when (style) {
        BookdockToastStyle.SUCCESS -> Icons.Filled.CheckCircle
        BookdockToastStyle.INFO -> Icons.Filled.Info
        BookdockToastStyle.WARNING -> Icons.Filled.Warning
        BookdockToastStyle.ERROR -> Icons.Filled.Error
    }
    val statusTint = when (style) {
        BookdockToastStyle.SUCCESS -> if (colors.isDark) Color(0xFF34C759) else Color(0xFF28A745)
        BookdockToastStyle.INFO -> if (colors.isDark) Color(0xFF5AC8FA) else Color(0xFF007AFF)
        BookdockToastStyle.WARNING -> if (colors.isDark) Color(0xFFFF9F0A) else Color(0xFFE68A00)
        BookdockToastStyle.ERROR -> colors.destructive
    }
    val surfaceContent: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 14.dp, end = if (actionLabel != null) 6.dp else 16.dp),
        ) {
            Icon(
                imageVector = statusIcon,
                contentDescription = null,
                tint = statusTint,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = message,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(vertical = 10.dp),
            )
            if (actionLabel != null) {
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .width(0.5.dp)
                        .height(16.dp)
                        .background(colors.hairline),
                )
                val actionInteraction = remember { MutableInteractionSource() }
                val actionPressed by actionInteraction.collectIsPressedAsState()
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = actionInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = onAction,
                        )
                        .alpha(if (actionPressed) 0.55f else 1f)
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (actionIcon != null) {
                        Icon(
                            imageVector = actionIcon,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Text(
                        text = actionLabel,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                }
            }
        }
    }
    if (hazeState != null) {
        Box(
            modifier = modifier
                .bookdockShadow(shape = CircleShape, preset = BookdockShadowPreset.Floating)
                .clip(CircleShape)
                .hazeEffect(
                    state = hazeState,
                    style = bookdockFrostStyle(
                        tintAlpha = if (colors.isDark) 0.72f else 0.78f,
                        backgroundColor = colors.glassSurface,
                    ),
                )
                .border(0.5.dp, colors.cardBorder, CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            surfaceContent()
        }
    } else {
        BookdockGlassSurface(
            shape = CircleShape,
            modifier = modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        ) {
            surfaceContent()
        }
    }
}

/**
 * Continuous-curvature rounded rectangle (G2 continuity) backed by Kyant0/Shapes.
 */
fun ContinuousRoundedCornerShape(cornerRadius: Dp): Shape = RoundedRectangle(cornerRadius)

/**
 * Restrained Bookdock primary button (ink-filled G2 continuous rounded rect) with subtle spring press feedback.
 */
@Composable
fun BookdockPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = BookdockShapeTokens.control,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        label = "primaryBtnScale",
    )
    val container by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceMuted
            pressed -> colors.ink.copy(alpha = 0.86f)
            else -> colors.ink
        },
        animationSpec = tween(120),
        label = "primaryBtnColor",
    )
    val contentColor = if (enabled) colors.surface else colors.inkTertiary
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .defaultMinSize(minHeight = 46.dp)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        shape = shape,
        color = container,
        contentColor = contentColor,
        border = if (enabled) BorderStroke(0.5.dp, Color.White.copy(alpha = if (colors.isDark) 0.08f else 0.12f)) else null,
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun BookdockSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = BookdockShapeTokens.control,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        label = "secondaryBtnScale",
    )
    val container by animateColorAsState(
        targetValue = if (pressed && enabled) colors.hairline.copy(alpha = if (colors.isDark) 0.22f else 0.12f) else colors.surfaceMuted,
        animationSpec = tween(120),
        label = "secondaryBtnColor",
    )
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .defaultMinSize(minHeight = 46.dp)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        shape = shape,
        color = container,
        contentColor = if (enabled) colors.ink else colors.inkTertiary,
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * Restrained single-line or multi-line text input matching Bookdock's visual language,
 * replacing bulky Material 3 OutlinedTextField inside dialogs and forms.
 *
 * Pass `bordered = false` when placed inside a [BookdockGroupedCard] so the card itself
 * provides the container and inset dividers instead of nesting a bordered box inside a card.
 */
@Composable
fun BookdockTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    enabled: Boolean = true,
    bordered: Boolean = true,
    clearable: Boolean = false,
    textStyle: androidx.compose.ui.text.TextStyle? = null,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
) {
    val colors = BookdockTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val borderColor by animateColorAsState(
        targetValue = if (focused && enabled) colors.ink.copy(alpha = 0.32f) else colors.cardBorder,
        animationSpec = tween(140),
        label = "textFieldBorder",
    )
    val resolvedTextStyle = (textStyle ?: androidx.compose.ui.text.TextStyle(fontSize = 15.sp, lineHeight = 21.sp)).copy(
        color = if (enabled) colors.ink else colors.inkTertiary,
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (bordered) 4.dp else 3.dp),
    ) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                fontSize = 12.sp,
                color = colors.inkSecondary,
                modifier = if (bordered) Modifier.padding(horizontal = 4.dp) else Modifier,
            )
        }
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            minLines = if (singleLine) 1 else minLines,
            maxLines = maxLines,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            interactionSource = interactionSource,
            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.ink),
            textStyle = resolvedTextStyle,
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                val containerModifier = if (bordered) {
                    Modifier
                        .fillMaxWidth()
                        .clip(BookdockShapeTokens.control)
                        .background(colors.surfaceMuted)
                        .border(if (focused) 0.75.dp else 0.5.dp, borderColor, BookdockShapeTokens.control)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                }
                Row(
                    modifier = containerModifier,
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                text = placeholder,
                                fontSize = resolvedTextStyle.fontSize,
                                color = colors.inkTertiary,
                                maxLines = if (singleLine) 1 else 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                    if (clearable && enabled && value.isNotEmpty() && singleLine) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { onValueChange("") },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cancel,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}

/**
 * Custom Bookdock modal dialog replacing raw M3 AlertDialog.
 */
@Composable
fun BookdockDialog(
    onDismissRequest: () -> Unit,
    title: String? = null,
    message: String? = null,
    body: (@Composable ColumnScope.() -> Unit)? = null,
    actions: @Composable ColumnScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = true),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .bookdockShadow(
                    shape = BookdockShapeTokens.dialog,
                    preset = BookdockShadowPreset.Floating,
                ),
            shape = BookdockShapeTokens.dialog,
            color = colors.surface,
            contentColor = colors.ink,
            border = BorderStroke(0.5.dp, colors.cardBorder),
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!title.isNullOrBlank()) {
                        Text(
                            text = title,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    if (!message.isNullOrBlank()) {
                        Text(
                            text = message,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.inkSecondary,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                    if (body != null) {
                        Spacer(Modifier.height(4.dp))
                        Column(modifier = Modifier.fillMaxWidth(), content = body)
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Column(modifier = Modifier.fillMaxWidth(), content = actions)
            }
        }
    }
}

@Composable
fun BookdockDialogAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    emphasized: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = BookdockTheme.colors
    val textColor = when {
        !enabled -> colors.inkTertiary
        destructive -> colors.destructive
        emphasized -> colors.ink
        else -> colors.inkSecondary
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = if (emphasized || destructive) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
        )
    }
}

/**
 * Compact side-by-side 2-button row for dialogs (Cancel | Confirm),
 * avoiding tall stacked action rows for simple rename/confirm dialogs.
 */
@Composable
fun BookdockDialogActionRow(
    leadingText: String,
    onLeadingClick: () -> Unit,
    trailingText: String,
    onTrailingClick: () -> Unit,
    leadingEnabled: Boolean = true,
    trailingEmphasized: Boolean = true,
    trailingDestructive: Boolean = false,
    trailingEnabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookdockDialogAction(
            text = leadingText,
            onClick = onLeadingClick,
            enabled = leadingEnabled,
            modifier = Modifier.weight(1f),
        )
        androidx.compose.material3.VerticalDivider(
            thickness = 0.5.dp,
            color = BookdockTheme.colors.hairline,
        )
        BookdockDialogAction(
            text = trailingText,
            onClick = onTrailingClick,
            emphasized = trailingEmphasized,
            destructive = trailingDestructive,
            enabled = trailingEnabled,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Lightweight single-line text input styled after iOS alert text fields, with optional auto-focus.
 */
@Composable
fun BookdockDialogTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false,
    autoFocus: Boolean = true,
) {
    val colors = BookdockTheme.colors
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            focusRequester.requestFocus()
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .background(colors.groupedCanvas, BookdockShapeTokens.control)
            .border(0.5.dp, colors.hairline, BookdockShapeTokens.control)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = colors.ink, fontSize = 14.5.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.ink),
            visualTransformation = if (isPassword) {
                androidx.compose.ui.text.input.PasswordVisualTransformation()
            } else {
                androidx.compose.ui.text.input.VisualTransformation.None
            },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = colors.inkTertiary,
                        fontSize = 14.5.sp,
                    )
                }
                inner()
            },
        )
    }
}

/**
 * Clean icon button with a compact visual footprint, 40dp touch target,
 * and SwiftUI-like spring press scale / alpha feedback (no Material ripple).
 */
@Composable
fun BookdockIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = BookdockTheme.colors.ink,
    iconSize: Dp = 21.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 600f),
        label = "iconBtnScale",
    )
    Box(
        modifier = modifier
            .size(40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (pressed && enabled) 0.65f else 1f
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else BookdockTheme.colors.inkTertiary.copy(alpha = 0.5f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * Restrained inline text action button replacing M3 TextButton (no ripple, smooth press fade).
 */
@Composable
fun BookdockTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = BookdockTheme.colors.ink,
    fontWeight: FontWeight = FontWeight.Medium,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val resolvedColor = if (enabled) color else BookdockTheme.colors.inkTertiary
    Box(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(BookdockShapeTokens.control)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .alpha(if (pressed && enabled) 0.55f else 1f)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 14.5.sp,
            fontWeight = fontWeight,
            color = resolvedColor,
        )
    }
}

/**
 * Restrained activity spinner replacing raw M3 CircularProgressIndicator defaults.
 */
@Composable
fun BookdockSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    strokeWidth: Dp = 1.8.dp,
    color: Color = BookdockTheme.colors.inkSecondary,
) {
    CircularProgressIndicator(
        modifier = modifier.size(size),
        strokeWidth = strokeWidth,
        color = color,
        trackColor = color.copy(alpha = 0.14f),
    )
}

/**
 * Sleek SwiftUI-inspired switch: spring physics, press-to-stretch thumb capsule,
 * horizontal drag toggle, and subtle haptic feedback.
 */
@Composable
fun BookdockSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentChecked by rememberUpdatedState(checked)
    val currentOnCheckedChange by rememberUpdatedState(onCheckedChange)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var dragging by remember { mutableStateOf(false) }
    var dragAccumulated by remember { mutableFloatStateOf(0f) }

    val trackWidth = 42.dp
    val trackHeight = 24.dp
    val thumbHeight = 20.dp
    val thumbWidth by animateDpAsState(
        targetValue = if ((pressed || dragging) && enabled) 25.dp else thumbHeight,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "switchThumbWidth",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.ink else colors.surfaceMuted,
        animationSpec = tween(160),
        label = "switchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) trackWidth - thumbWidth - 2.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 500f),
        label = "switchThumb",
    )
    val thumbColor = if (checked) colors.surface else Color(0xFFFFFFFF)
    val dragThresholdPx = with(density) { 12.dp.toPx() }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = trackWidth, minHeight = 36.dp)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnCheckedChange(!currentChecked)
                },
            )
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        dragAccumulated = 0f
                    },
                    onDragEnd = {
                        dragging = false
                        dragAccumulated = 0f
                    },
                    onDragCancel = {
                        dragging = false
                        dragAccumulated = 0f
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumulated += dragAmount
                        if (dragAccumulated > dragThresholdPx && !currentChecked) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnCheckedChange(true)
                            dragAccumulated = 0f
                        } else if (dragAccumulated < -dragThresholdPx && currentChecked) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnCheckedChange(false)
                            dragAccumulated = 0f
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = trackWidth, height = trackHeight)
                .clip(CircleShape)
                .background(if (enabled) trackColor else colors.surfaceMuted.copy(alpha = 0.6f)),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(with(density) { thumbOffset.roundToPx() }, 0) }
                    .size(width = thumbWidth, height = thumbHeight)
                    .bookdockShadow(CircleShape, BookdockShadowPreset.Subtle)
                    .clip(CircleShape)
                    .background(thumbColor),
            )
        }
    }
}

/**
 * Compact segmented control mirroring iOS `.pickerStyle(.segmented)` with a
 * spring-animated sliding thumb pill and horizontal drag-to-scrub selection.
 */
@Composable
fun BookdockSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (options.isEmpty()) return
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val safeIndex = selectedIndex.coerceIn(0, options.lastIndex)
    val currentIndex by rememberUpdatedState(safeIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val animatedIndex by animateFloatAsState(
        targetValue = safeIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 480f),
        label = "segmentedThumbIndex",
    )
    var trackWidthPx by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .clip(BookdockShapeTokens.segmentedTrack)
            .background(colors.surfaceMuted)
            .padding(2.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat() }
            .pointerInput(options.size) {
                detectHorizontalDragGestures { change, _ ->
                    if (trackWidthPx <= 0f) return@detectHorizontalDragGestures
                    change.consume()
                    val slotWidth = trackWidthPx / options.size
                    val target = (change.position.x / slotWidth).toInt().coerceIn(0, options.lastIndex)
                    if (target != currentIndex) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnSelect(target)
                    }
                }
            },
    ) {
        // Sliding white pill thumb behind the labels
        Box(
            modifier = Modifier
                .fillMaxWidth(1f / options.size)
                .fillMaxHeight()
                .offset {
                    val slotPx = if (options.isNotEmpty()) trackWidthPx / options.size else 0f
                    IntOffset((animatedIndex * slotPx).roundToInt(), 0)
                }
                .bookdockShadow(
                    shape = BookdockShapeTokens.segmentedThumb,
                    preset = BookdockShadowPreset.Subtle,
                )
                .clip(BookdockShapeTokens.segmentedThumb)
                .background(colors.surface),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { index, label ->
                val selected = index == safeIndex
                // UISegmentedControl only shows the hairline separator between two unselected segments.
                if (index > 0) {
                    val showSep = !selected && index - 1 != safeIndex
                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .height(15.dp)
                            .alpha(if (showSep) 1f else 0f)
                            .background(colors.hairline),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 28.dp)
                        .clip(BookdockShapeTokens.segmentedThumb)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (index != currentIndex) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    currentOnSelect(index)
                                }
                            },
                        )
                        .semantics { this.selected = selected }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) colors.ink else colors.inkSecondary,
                        lineHeight = 16.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * Slim SwiftUI-style slider replacing bulky Material 3 Slider:
 * 3.5dp rounded track, white shadowed circular thumb with subtle press scale,
 * tap-to-seek and smooth drag-to-scrub with optional stepped snapping and boundary haptics.
 */
@Composable
fun BookdockSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    activeTrackColor: Color = BookdockTheme.colors.ink,
    inactiveTrackColor: Color = BookdockTheme.colors.ink.copy(alpha = 0.16f),
    thumbColor: Color = Color.White,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val rangeSpan = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f)
    val fraction = ((value - valueRange.start) / rangeSpan).coerceIn(0f, 1f)
    var dragging by remember { mutableStateOf(false) }
    var lastSnappedStep by remember { mutableStateOf<Int?>(null) }
    var widthPx by remember { mutableFloatStateOf(0f) }

    val thumbSize = 22.dp
    val thumbSizePx = with(density) { thumbSize.toPx() }
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging && enabled) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        label = "sliderThumbScale",
    )

    fun updateFromX(x: Float) {
        val usable = (widthPx - thumbSizePx).coerceAtLeast(1f)
        val rawFraction = ((x - thumbSizePx / 2f) / usable).coerceIn(0f, 1f)
        val snappedFraction = if (steps > 0) {
            val intervals = steps + 1
            val stepIdx = (rawFraction * intervals).roundToInt().coerceIn(0, intervals)
            if (lastSnappedStep != stepIdx) {
                lastSnappedStep = stepIdx
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            stepIdx.toFloat() / intervals.toFloat()
        } else {
            val atEdge = rawFraction <= 0f || rawFraction >= 1f
            val edgeId = if (rawFraction <= 0f) 0 else if (rawFraction >= 1f) 2 else 1
            if (atEdge && lastSnappedStep != edgeId) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            lastSnappedStep = edgeId
            rawFraction
        }
        currentOnValueChange(valueRange.start + snappedFraction * rangeSpan)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = { offset ->
                        dragging = true
                        updateFromX(offset.x)
                        tryAwaitRelease()
                        dragging = false
                        currentOnFinished?.invoke()
                    },
                )
            }
            .pointerInput(enabled, valueRange, steps) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        updateFromX(offset.x)
                    },
                    onDragEnd = {
                        dragging = false
                        currentOnFinished?.invoke()
                    },
                    onDragCancel = {
                        dragging = false
                        currentOnFinished?.invoke()
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        updateFromX(change.position.x)
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Track
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = thumbSize / 2)
                .height(3.5.dp)
                .clip(CircleShape)
                .background(inactiveTrackColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(activeTrackColor),
            )
        }
        // Thumb
        val thumbOffsetX = ((widthPx - thumbSizePx).coerceAtLeast(0f) * fraction).roundToInt()
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffsetX, 0) }
                .size(thumbSize)
                .graphicsLayer {
                    scaleX = thumbScale
                    scaleY = thumbScale
                }
                .bookdockShadow(CircleShape, BookdockShadowPreset.Subtle)
                .clip(CircleShape)
                .background(thumbColor)
                .border(0.5.dp, Color.Black.copy(alpha = 0.08f), CircleShape),
        )
    }
}

/**
 * Compact capsule pill button with subtle hairline border and spring press feedback.
 */
@Composable
fun BookdockPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 13.dp, vertical = 6.5.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 600f),
        label = "pillScale",
    )
    val container by animateColorAsState(
        targetValue = when {
            selected && pressed -> colors.ink.copy(alpha = 0.86f)
            selected -> colors.ink
            pressed -> colors.hairline.copy(alpha = if (colors.isDark) 0.22f else 0.12f)
            else -> colors.surfaceMuted
        },
        animationSpec = tween(140),
        label = "pillContainer",
    )
    val contentColor = when {
        !enabled -> colors.inkTertiary
        selected -> colors.surface
        else -> colors.ink
    }
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.selected = selected },
        shape = CircleShape,
        color = container,
        contentColor = contentColor,
    ) {
        val pillTextStyle = LocalTextStyle.current.copy(
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
        CompositionLocalProvider(LocalTextStyle provides pillTextStyle) {
            Row(
                modifier = Modifier.padding(contentPadding),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable
internal fun BookdockDelayedLoading(content: @Composable () -> Unit) {
    val visible = androidx.compose.runtime.produceState(false) {
        kotlinx.coroutines.delay(180L)
        value = true
    }
    if (visible.value) content()
}
