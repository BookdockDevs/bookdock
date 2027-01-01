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
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.UnfoldMore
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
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
 * Refined 28dp circular close button with a 36dp touch target,
 * matching iOS Bookdock's muted-circle `xmark` sheet dismiss control.
 */
@Composable
fun BookdockCloseButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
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
 * Custom Bookdock popup menu replacing bulky M3 DropdownMenu styling with a crisp
 * 11dp G2 continuous-curvature card, 0.5dp hairline border, and compact tactile rows.
 */
@Composable
fun BookdockPopupMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.widthIn(min = 180.dp, max = 260.dp),
        shape = BookdockShapeTokens.card,
        containerColor = colors.surface,
        tonalElevation = 0.dp,
        // Keep popup window elevation here because DropdownMenu clips dropShadow inside its popup surface.
        shadowElevation = 8.dp,
        border = BorderStroke(0.5.dp, colors.cardBorder),
        content = content,
    )
}

@Composable
fun BookdockMenuSection(text: String) {
    Text(
        text = text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        color = BookdockTheme.colors.inkTertiary,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
    )
}

@Composable
fun BookdockMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp),
        thickness = 0.5.dp,
        color = BookdockTheme.colors.hairline,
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
            .heightIn(min = 38.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (leadingIcon != null) {
            Box(
                modifier = Modifier.size(17.dp),
                contentAlignment = Alignment.Center,
            ) {
                leadingIcon()
            }
        }
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailingIcon != null) {
            Box(
                modifier = Modifier.size(17.dp),
                contentAlignment = Alignment.Center,
            ) {
                trailingIcon()
            }
        } else if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(15.dp),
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
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surface,
        contentColor = colors.ink,
        border = if (showBorder) BorderStroke(0.5.dp, colors.cardBorder) else null,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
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

/**
 * Floating translucent capsule toast mirroring iOS Bookdock's `ToastBanner`.
 */
@Composable
fun BookdockToastBanner(
    message: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    BookdockGlassSurface(
        shape = CircleShape,
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onDismiss,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = message,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = BookdockTheme.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 18.dp, vertical = 10.dp),
            )
            if (actionLabel != null) {
                Text(
                    text = actionLabel,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = BookdockTheme.colors.ink,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onAction)
                        .padding(start = 4.dp, end = 18.dp, top = 14.dp, bottom = 14.dp),
                )
            }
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
 */
@Composable
fun BookdockTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = true,
    enabled: Boolean = true,
    textStyle: androidx.compose.ui.text.TextStyle? = null,
) {
    val colors = BookdockTheme.colors
    val resolvedTextStyle = (textStyle ?: androidx.compose.ui.text.TextStyle(fontSize = 15.sp)).copy(
        color = if (enabled) colors.ink else colors.inkTertiary,
    )
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = singleLine,
        cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.ink),
        textStyle = resolvedTextStyle,
        modifier = modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(BookdockShapeTokens.control)
                    .background(colors.surfaceMuted)
                    .border(0.5.dp, colors.cardBorder, BookdockShapeTokens.control)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 15.sp,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                inner()
            }
        },
    )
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
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!title.isNullOrBlank()) {
                        Text(
                            text = title,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                        )
                    }
                    if (!message.isNullOrBlank()) {
                        Text(
                            text = message,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.inkSecondary,
                        )
                    }
                    if (body != null) {
                        Spacer(Modifier.height(4.dp))
                        body()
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
 * Clean icon button with a compact visual footprint and comfortable 40dp touch target.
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
    Box(
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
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
 * Sleek 40x23dp tactile switch replacing bulky M3 Switch.
 */
@Composable
fun BookdockSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = BookdockTheme.colors
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.ink else colors.surfaceMuted,
        animationSpec = tween(180),
        label = "switchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 19.dp else 2.dp,
        animationSpec = tween(180),
        label = "switchThumb",
    )
    val thumbColor = if (checked) colors.surface else Color(0xFFFFFFFF)
    val density = LocalDensity.current

    Box(
        modifier = modifier
            .size(width = 40.dp, height = 23.dp)
            .clip(CircleShape)
            .background(if (enabled) trackColor else colors.surfaceMuted.copy(alpha = 0.6f))
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(with(density) { thumbOffset.roundToPx() }, 0) }
                .size(19.dp)
                .bookdockShadow(CircleShape, BookdockShadowPreset.Subtle)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

/**
 * Compact segmented control mirroring iOS `.pickerStyle(.segmented)`.
 */
@Composable
fun BookdockSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .clip(BookdockShapeTokens.segmentedTrack)
            .background(colors.surfaceMuted)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            // UISegmentedControl only shows the hairline separator between two unselected segments.
            if (index > 0 && !selected && index - 1 != selectedIndex) {
                Box(
                    modifier = Modifier
                        .width(0.5.dp)
                        .height(15.dp)
                        .background(colors.hairline),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 28.dp)
                    .then(
                        if (selected) {
                            Modifier.bookdockShadow(
                                shape = BookdockShapeTokens.segmentedThumb,
                                preset = BookdockShadowPreset.Subtle,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clip(BookdockShapeTokens.segmentedThumb)
                    .background(if (selected) colors.surface else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(index) },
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
