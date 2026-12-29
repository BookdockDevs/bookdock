package app.bookdock.android.ui.components

import android.content.Context
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.server.UploadTransferProgress
import app.bookdock.android.ui.ActiveUpload
import app.bookdock.android.ui.theme.BookdockTheme

private val UploadCompletedGreen = Color(0xFF34C759)

@Composable
private fun uploadPhaseLabel(progress: UploadTransferProgress, compact: Boolean = false): String = when (progress) {
    UploadTransferProgress.Preparing ->
        stringResource(if (compact) R.string.upload_book_phase_preparing_compact else R.string.upload_book_phase_preparing)
    is UploadTransferProgress.Uploading -> {
        val pct = progress.percent
        if (pct != null) {
            if (compact) "$pct%" else stringResource(R.string.upload_book_phase_uploading_pct, pct)
        } else {
            stringResource(R.string.upload_book_phase_uploading)
        }
    }
    UploadTransferProgress.Processing ->
        stringResource(if (compact) R.string.upload_book_phase_processing_compact else R.string.upload_book_phase_processing)
    UploadTransferProgress.Completed -> stringResource(R.string.upload_book_phase_completed)
}

private fun formatByteSummary(context: Context, progress: UploadTransferProgress): String? {
    val uploading = progress as? UploadTransferProgress.Uploading ?: return null
    if (uploading.total <= 0L) return null
    val sentText = Formatter.formatFileSize(context, uploading.sent)
    val totalText = Formatter.formatFileSize(context, uploading.total)
    return "$sentText / $totalText"
}

@Composable
fun UploadProgressRing(
    progress: UploadTransferProgress,
    size: Dp = 18.dp,
    strokeWidth: Dp = 2.2.dp,
    tint: Color = BookdockTheme.colors.ink,
) {
    when (progress) {
        UploadTransferProgress.Completed -> {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = UploadCompletedGreen,
                modifier = Modifier.size(size),
            )
        }
        is UploadTransferProgress.Uploading -> {
            val fraction = (progress.fraction ?: 0f).coerceAtLeast(0.04f)
            Canvas(modifier = Modifier.size(size)) {
                val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = tint.copy(alpha = 0.22f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = stroke,
                )
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 360f * fraction,
                    useCenter = false,
                    style = stroke,
                )
            }
        }
        UploadTransferProgress.Preparing, UploadTransferProgress.Processing -> {
            CircularProgressIndicator(
                color = tint,
                strokeWidth = strokeWidth,
                modifier = Modifier.size(size),
            )
        }
    }
}

/**
 * Mirrors iOS `UploadDetailBanner`: rounded card below the book detail hero showing phase,
 * formatted byte progress, linear bar, and cancel button.
 */
@Composable
fun UploadDetailBanner(
    upload: ActiveUpload,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val bytes = formatByteSummary(context, upload.progress)
    val cancelLabel = stringResource(R.string.upload_book_cancel)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(BookdockShapeTokens.card)
            .background(colors.surface)
            .border(0.5.dp, colors.ink.copy(alpha = 0.08f), BookdockShapeTokens.card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            UploadProgressRing(progress = upload.progress, size = 18.dp, tint = colors.ink)
            Text(
                text = uploadPhaseLabel(upload.progress),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            if (bytes != null) {
                Text(
                    text = bytes,
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
            if (upload.canCancel) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onCancel)
                        .semantics { contentDescription = cancelLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Cancel,
                        contentDescription = null,
                        tint = colors.inkSecondary.copy(alpha = 0.8f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        val fraction = upload.progress.fraction
        when {
            fraction != null -> {
                LinearProgressIndicator(
                    progress = { fraction },
                    color = colors.ink,
                    trackColor = colors.ink.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape),
                )
            }
            upload.progress != UploadTransferProgress.Completed -> {
                LinearProgressIndicator(
                    color = colors.ink,
                    trackColor = colors.ink.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape),
                )
            }
        }
    }
}

/**
 * Mirrors iOS `UploadCoverOverlay`: frosted overlay displayed on a library book cover while uploading.
 */
@Composable
fun UploadCoverOverlay(
    progress: UploadTransferProgress,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val label = uploadPhaseLabel(progress, compact = true)
    Box(
        modifier = modifier
            .background(colors.surface.copy(alpha = 0.88f))
            .semantics(mergeDescendants = true) {
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(8.dp),
        ) {
            UploadProgressRing(
                progress = progress,
                size = 28.dp,
                strokeWidth = 2.8.dp,
                tint = colors.ink,
            )
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

/**
 * Mirrors iOS `UploadActivityBanner`: floating capsule banner shown in the library during active uploads.
 */
@Composable
fun UploadActivityBanner(
    uploads: List<ActiveUpload>,
    onCancel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val primary = uploads.firstOrNull()
    val cancelLabel = stringResource(R.string.upload_book_cancel)

    AnimatedVisibility(
        visible = primary != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier,
    ) {
        if (primary != null) {
            val titleText = if (uploads.size > 1) {
                val pct = primary.progress.percent
                if (pct != null) stringResource(R.string.upload_book_banner_multi_pct, uploads.size, pct)
                else stringResource(R.string.upload_book_banner_multi, uploads.size)
            } else {
                uploadPhaseLabel(primary.progress)
            }
            val bytes = if (uploads.size == 1) formatByteSummary(context, primary.progress) else null
            val canCancel = uploads.size == 1 && primary.canCancel

            BookdockGlassSurface(
                shape = CircleShape,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    UploadProgressRing(progress = primary.progress, size = 18.dp, tint = colors.ink)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        Text(
                            text = titleText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (bytes != null) {
                            Text(
                                text = bytes,
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                            )
                        }
                    }
                    if (canCancel) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { onCancel(primary.id) }
                                .semantics { contentDescription = cancelLabel },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cancel,
                                contentDescription = null,
                                tint = colors.inkSecondary.copy(alpha = 0.8f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
