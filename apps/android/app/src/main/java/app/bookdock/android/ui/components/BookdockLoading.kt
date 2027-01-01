package app.bookdock.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.ui.theme.BookdockTheme

internal enum class SkeletonLayout { DIRECTORY, BOOKS, GALLERY, PROFILE, ACTIVITY, REVIEW, DISCUSSION, NOTES, READER_DATA, METRICS, METRIC_GRID, CHART }

@Composable
internal fun BookdockSkeleton(layout: SkeletonLayout, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.loading)
    val colors = BookdockTheme.colors
    val color = colors.ink.copy(alpha = 0.075f)
    @Composable fun block(size: Modifier, round: Boolean = false) {
        Box(size.background(color, if (round) CircleShape else RoundedCornerShape(6.dp)))
    }
    BookdockDelayedLoading {
        val cards = layout == SkeletonLayout.NOTES || layout == SkeletonLayout.METRIC_GRID
        Column(
            modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = label }
                .padding(if (cards) 0.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (cards) 12.dp else 16.dp),
        ) {
            when (layout) {
                SkeletonLayout.DIRECTORY -> {
                    repeat(3) { index ->
                        Row(
                            Modifier.fillMaxWidth().height(32.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            block(Modifier.size(18.dp), round = true)
                            block(Modifier.fillMaxWidth(if (index == 1) .55f else .35f).height(14.dp))
                        }
                    }
                }
                SkeletonLayout.READER_DATA -> {
                    Row(
                        Modifier.fillMaxWidth().background(colors.surface, BookdockShapeTokens.card).padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            block(Modifier.size(84.dp), round = true)
                            block(Modifier.size(48.dp, 18.dp), round = true)
                        }
                        repeat(2) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                repeat(2) {
                                    block(Modifier.fillMaxWidth(.65f).height(12.dp))
                                    block(Modifier.fillMaxWidth(.92f).height(21.dp))
                                }
                            }
                        }
                    }
                    block(Modifier.size(74.dp, 14.dp))
                    repeat(3) { block(Modifier.fillMaxWidth().height(44.dp)) }
                }
                SkeletonLayout.NOTES -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        block(Modifier.size(78.dp, 30.dp), round = true)
                        block(Modifier.size(62.dp, 30.dp), round = true)
                    }
                    repeat(3) { index ->
                        Row(
                            Modifier.fillMaxWidth().background(colors.surface, ContinuousRoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            block(Modifier.size(16.dp), round = true)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                block(Modifier.fillMaxWidth(.42f).height(12.dp))
                                block(Modifier.fillMaxWidth().height(14.dp))
                                block(Modifier.fillMaxWidth(if (index == 1) .55f else .78f).height(14.dp))
                                block(Modifier.fillMaxWidth(.36f).height(10.dp))
                            }
                        }
                    }
                }
                SkeletonLayout.METRIC_GRID -> repeat(2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(2) {
                            Column(
                                Modifier.weight(1f).background(colors.surface, RoundedCornerShape(16.dp)).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                    block(Modifier.fillMaxWidth(.48f).height(12.dp))
                                    block(Modifier.size(26.dp), round = true)
                                }
                                block(Modifier.fillMaxWidth(.72f).height(26.dp))
                            }
                        }
                    }
                }
                SkeletonLayout.GALLERY -> Column(
                    Modifier.fillMaxWidth().padding(top = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    block(Modifier.widthIn(max = 260.dp).fillMaxWidth(.65f).aspectRatio(.72f))
                    block(Modifier.fillMaxWidth(.52f).height(18.dp))
                    block(Modifier.fillMaxWidth(.28f).height(12.dp))
                }
                SkeletonLayout.CHART, SkeletonLayout.METRICS -> {
                    block(Modifier.width(90.dp).height(13.dp))
                    if (layout == SkeletonLayout.CHART) {
                        block(Modifier.width(112.dp).height(28.dp))
                        Row(Modifier.fillMaxWidth().height(150.dp), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                            for (height in listOf(45, 80, 60, 110, 75, 96, 55)) {
                                block(Modifier.weight(1f).height(height.dp))
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            repeat(3) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    block(Modifier.fillMaxWidth(.85f).height(28.dp))
                                    block(Modifier.fillMaxWidth(.65f).height(12.dp))
                                }
                            }
                        }
                    }
                }
                else -> {
                    val books = layout == SkeletonLayout.BOOKS
                    val count = when (layout) {
                        SkeletonLayout.REVIEW -> 1
                        SkeletonLayout.PROFILE -> 2
                        else -> 3
                    }
                    repeat(count) { index ->
                        val profile = layout == SkeletonLayout.PROFILE && index == 0
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (books) block(Modifier.size(46.dp, 66.dp))
                            else block(Modifier.size(if (profile) 68.dp else 36.dp), round = true)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                block(Modifier.fillMaxWidth(if (books) .72f else .45f).height(14.dp))
                                block(Modifier.fillMaxWidth(if (books) .38f else .65f).height(11.dp))
                            }
                        }
                        if (!books && !profile) {
                            block(Modifier.fillMaxWidth(.96f).height(12.dp))
                            block(Modifier.fillMaxWidth(.74f).height(12.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BookdockLoadFailure(message: String, onRetry: () -> Unit) {
    val colors = BookdockTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, color = colors.inkSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
        TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry), color = colors.ink) }
    }
}
