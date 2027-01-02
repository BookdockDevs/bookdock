package app.bookdock.android.ui.components

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import app.bookdock.android.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

// Drag deltas must take effect before nested scroll reports them as consumed.
internal class HeaderOffset(initial: Float) {
    var value by mutableFloatStateOf(initial)
        private set
    private var animation: AnimationState<Float, *>? = null

    fun snapTo(target: Float) {
        animation = null
        value = target
    }

    suspend fun animateTo(target: Float) {
        val current = AnimationState(value)
        animation = current
        current.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow)) {
            if (animation === current) this@HeaderOffset.value = value else this.cancelAnimation()
        }
    }
}

@Composable
internal fun rememberCollapsingHeaderScrollConnection(
    collapse: HeaderOffset,
    maxCollapsePx: Float,
    enabled: Boolean = true,
): NestedScrollConnection = remember(collapse, maxCollapsePx, enabled) {
    object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!enabled || available.y >= 0f) return Offset.Zero
            if (collapse.value >= maxCollapsePx) return Offset.Zero
            val delta = maxOf(available.y, -(maxCollapsePx - collapse.value))
            collapse.snapTo((collapse.value - delta).coerceIn(0f, maxCollapsePx))
            return Offset(0f, delta)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!enabled || available.y <= 0f || collapse.value <= 0f) return Offset.Zero
            val delta = minOf(available.y, collapse.value)
            collapse.snapTo((collapse.value - delta).coerceIn(0f, maxCollapsePx))
            return Offset(0f, delta)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            val current = collapse.value
            if (current > 0f && current < maxCollapsePx) {
                val target = if (current >= maxCollapsePx * 0.45f) maxCollapsePx else 0f
                collapse.animateTo(target)
            }
            return Velocity.Zero
        }
    }
}

/**
 * Consumes unconsumed taps, long-presses, and drags on floating chrome (top/bottom bars)
 * after child controls have had their turn, so touches never pass through to scrolling content underneath.
 */
internal fun Modifier.consumeChromePointers(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
        }
    }
}

/**
 * Shared iOS-style large-title top bar: compact inline title fades in as the large title collapses,
 * actions stay pinned to the compact row, and the bar stays visually transparent (matching the
 * page background) until scrolling content actually passes underneath it.
 */
@Composable
fun BookdockCollapsingTopBar(
    title: String,
    collapseFraction: Float,
    contentUnderBar: Boolean,
    background: Color,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    showLargeTitle: Boolean = true,
    frostEnabled: Boolean = true,
    largeTitleMaxHeight: Dp = 40.dp,
    largeTitleSize: TextUnit = 25.sp,
    dividerAlpha: Float? = null,
    leading: @Composable BoxScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    belowLargeTitle: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = BookdockTheme.colors
    val largeTitleAlpha = (1f - collapseFraction * 1.6f).coerceIn(0f, 1f)
    val centerTitleAlpha = ((collapseFraction - 0.45f) / 0.55f).coerceIn(0f, 1f)
    val animatedDividerAlpha by animateFloatAsState(
        targetValue = if (contentUnderBar && centerTitleAlpha > 0f) 1f else 0f,
        animationSpec = tween(150),
        label = "topBarDividerAlpha",
    )
    val resolvedDividerAlpha = dividerAlpha ?: animatedDividerAlpha
    val frostModifier = if (frostEnabled && contentUnderBar) {
        Modifier.hazeEffect(
            state = hazeState,
            style = bookdockFrostStyle(
                tintAlpha = if (colors.isDark) 0.78f else 0.82f,
                backgroundColor = background,
            ),
        )
    } else {
        Modifier
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(frostModifier)
            .consumeChromePointers()
            .padding(top = app.bookdock.android.ui.stableStatusTopPadding()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 10.dp),
        ) {
            Box(Modifier.align(Alignment.CenterStart)) { leading() }
            if (showLargeTitle) {
                Text(
                    text = title,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 96.dp)
                        .alpha(centerTitleAlpha),
                )
            }
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                trailing()
            }
        }

        if (resolvedDividerAlpha > 0f) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.hairline.copy(alpha = colors.hairline.alpha * resolvedDividerAlpha),
            )
        }

        if (showLargeTitle) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((largeTitleMaxHeight * (1f - collapseFraction.coerceIn(0f, 1f))).coerceAtLeast(0.dp))
                    .clipToBounds(),
                contentAlignment = Alignment.BottomStart,
            ) {
                Text(
                    text = title,
                    fontSize = largeTitleSize,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
                        .alpha(largeTitleAlpha),
                )
            }
        }

        belowLargeTitle()
    }
}

internal fun collapsedFractionOf(collapse: HeaderOffset, maxCollapsePx: Float): Float =
    (collapse.value / maxCollapsePx).coerceIn(0f, 1f)

@Composable
internal fun rememberContentUnderTopBar(scrollState: ScrollState): Boolean {
    val under = remember(scrollState) { derivedStateOf { scrollState.value > 0 } }
    return under.value
}

/**
 * Canonical subpage top navigation bar using the iOS-aligned `<` back chevron,
 * centered title, `stableStatusTopPadding()`, and optional Haze frost + hairline divider.
 */
@Composable
fun BookdockSubpageTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backContentDescription: String = stringResource(R.string.action_back),
    background: Color = BookdockTheme.colors.groupedCanvas,
    hazeState: HazeState? = null,
    showDivider: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val colors = BookdockTheme.colors
    val frostModifier = if (hazeState != null && showDivider) {
        Modifier.hazeEffect(
            state = hazeState,
            style = bookdockFrostStyle(
                tintAlpha = if (colors.isDark) 0.78f else 0.82f,
                backgroundColor = background,
            ),
        )
    } else {
        Modifier
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(frostModifier)
            .consumeChromePointers()
            .padding(top = app.bookdock.android.ui.stableStatusTopPadding()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 8.dp),
        ) {
            BookdockIconButton(
                icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                contentDescription = backContentDescription,
                onClick = onBack,
                iconSize = 24.dp,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                text = title,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 72.dp),
            )
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                content = trailing,
            )
        }
        if (showDivider) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        }
    }
}
