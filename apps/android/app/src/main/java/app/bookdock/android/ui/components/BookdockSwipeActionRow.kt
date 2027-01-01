package app.bookdock.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.ui.theme.BookdockTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

data class BookdockSwipeAction(
    val label: String,
    val background: Color,
    val contentColor: Color = Color.White,
    val icon: ImageVector? = null,
    val width: Dp = 84.dp,
    val onClick: () -> Unit,
)

/**
 * Clean iOS-style swipe-actions wrapper for rows inside grouped cards.
 * Keeps rows uncluttered (no inline delete/upload buttons) while revealing
 * optional leading (e.g. Upload) and trailing (e.g. Delete) actions on swipe.
 */
@Composable
fun BookdockSwipeActionRow(
    modifier: Modifier = Modifier,
    leadingAction: BookdockSwipeAction? = null,
    trailingAction: BookdockSwipeAction? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = BookdockTheme.colors
    if (!enabled || (leadingAction == null && trailingAction == null)) {
        Box(modifier = modifier.fillMaxWidth()) { content() }
        return
    }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val maxLeftPx = trailingAction?.let { with(density) { it.width.toPx() } } ?: 0f
    val maxRightPx = leadingAction?.let { with(density) { it.width.toPx() } } ?: 0f
    val offsetX = remember { Animatable(0f) }

    fun animateTo(target: Float) {
        scope.launch {
            offsetX.animateTo(
                targetValue = target,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .pointerInput(maxLeftPx, maxRightPx, enabled) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val current = offsetX.value
                        val target = when {
                            current < -maxLeftPx * 0.4f && maxLeftPx > 0f -> -maxLeftPx
                            current > maxRightPx * 0.4f && maxRightPx > 0f -> maxRightPx
                            else -> 0f
                        }
                        animateTo(target)
                    },
                    onDragCancel = { animateTo(0f) },
                    onHorizontalDrag = { change, dragAmount ->
                        val next = (offsetX.value + dragAmount).coerceIn(-maxLeftPx, maxRightPx)
                        if (next != offsetX.value) {
                            change.consume()
                            scope.launch { offsetX.snapTo(next) }
                        }
                    },
                )
            },
    ) {
        if (leadingAction != null && offsetX.value > 1f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(leadingAction.background),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .width(leadingAction.width)
                        .fillMaxHeight()
                        .clickable(role = Role.Button) {
                            animateTo(0f)
                            leadingAction.onClick()
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (leadingAction.icon != null) {
                        Icon(
                            imageVector = leadingAction.icon,
                            contentDescription = leadingAction.label,
                            tint = leadingAction.contentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Text(
                            text = leadingAction.label,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = leadingAction.contentColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (trailingAction != null && offsetX.value < -1f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(trailingAction.background),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .width(trailingAction.width)
                        .fillMaxHeight()
                        .clickable(role = Role.Button) {
                            animateTo(0f)
                            trailingAction.onClick()
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (trailingAction.icon != null) {
                        Icon(
                            imageVector = trailingAction.icon,
                            contentDescription = trailingAction.label,
                            tint = trailingAction.contentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    } else {
                        Text(
                            text = trailingAction.label,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = trailingAction.contentColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .background(colors.surface)
                .then(
                    if (offsetX.value != 0f) {
                        Modifier.clickable(
                            interactionSource = null,
                            indication = null,
                        ) { animateTo(0f) }
                    } else {
                        Modifier
                    },
                ),
        ) {
            content()
        }
    }
}
