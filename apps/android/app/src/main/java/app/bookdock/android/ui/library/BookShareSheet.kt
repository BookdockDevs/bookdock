package app.bookdock.android.ui.library

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.BookShareContext
import app.bookdock.android.model.BookShareDuration
import app.bookdock.android.model.BookShareLink
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private enum class ShareConfirmation {
    REGENERATE,
    REVOKE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookShareSheet(
    shareContext: BookShareContext,
    initialDuration: BookShareDuration,
    resolveShareUrl: (String) -> String,
    onLoadLink: suspend () -> Result<BookShareLink?>,
    onCreateLink: suspend (BookShareDuration, Boolean) -> Result<BookShareLink>,
    onRevokeLink: suspend () -> Result<Unit>,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copiedText = stringResource(R.string.copied_to_clipboard)
    val regeneratedText = stringResource(R.string.share_link_regenerated)
    val generatedText = stringResource(R.string.share_link_generated)
    val loadFailedText = stringResource(R.string.share_link_load_failed)
    val revokedText = stringResource(R.string.share_link_revoked)

    var link by remember { mutableStateOf<BookShareLink?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var draftDuration by remember { mutableStateOf<BookShareDuration?>(null) }
    var lastDuration by remember { mutableStateOf(initialDuration) }
    var mutating by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<ShareConfirmation?>(null) }
    var copiedUrl by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val activeLink = link?.let { current ->
        if (current.expiresAtMs == null || current.expiresAtMs > System.currentTimeMillis()) current else null
    }
    val selectedDuration = draftDuration ?: activeLink?.duration ?: lastDuration
    val resolvedUrl = activeLink?.let { resolveShareUrl(it.url) }

    suspend fun refreshLink(showLoading: Boolean) {
        if (showLoading) {
            loading = true
            loadFailed = false
        }
        onLoadLink().fold(
            onSuccess = {
                link = it
                loadFailed = false
                errorMessage = null
            },
            onFailure = {
                link = null
                loadFailed = true
            },
        )
        if (showLoading) loading = false
    }

    LaunchedEffect(shareContext.versionId, shareContext.libraryId) {
        refreshLink(showLoading = true)
    }

    // Automatically re-check when the active link reaches expiry.
    LaunchedEffect(activeLink?.expiresAtMs) {
        val expiresAt = activeLink?.expiresAtMs ?: return@LaunchedEffect
        val remaining = expiresAt - System.currentTimeMillis()
        if (remaining > 0L) {
            delay(remaining + 250L)
            refreshLink(showLoading = false)
        }
    }

    LaunchedEffect(copiedUrl) {
        val current = copiedUrl ?: return@LaunchedEffect
        delay(2000L)
        if (copiedUrl == current) copiedUrl = null
    }

    fun copyUrl(url: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(shareContext.title, url))
        copiedUrl = url
        onShowToast(copiedText)
    }

    fun generate(replace: Boolean) {
        if (mutating) return
        mutating = true
        errorMessage = null
        scope.launch {
            try {
                onCreateLink(selectedDuration, replace).fold(
                    onSuccess = { created ->
                        link = created
                        loadFailed = false
                        draftDuration = null
                        copiedUrl = null
                        lastDuration = created.duration
                        onShowToast(
                            if (replace) regeneratedText else generatedText,
                        )
                    },
                    onFailure = { err ->
                        errorMessage = err.message ?: loadFailedText
                    },
                )
            } finally {
                mutating = false
            }
        }
    }

    fun revoke() {
        if (mutating) return
        mutating = true
        errorMessage = null
        scope.launch {
            try {
                onRevokeLink().fold(
                    onSuccess = {
                        link = null
                        loadFailed = false
                        draftDuration = null
                        copiedUrl = null
                        onShowToast(revokedText)
                    },
                    onFailure = { err ->
                        errorMessage = err.message ?: loadFailedText
                    },
                )
            } finally {
                mutating = false
            }
        }
    }

    BookdockSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            BookDetailSheetHeader(
                title = stringResource(R.string.share_link_title),
                trailingText = stringResource(R.string.action_close),
                onTrailingClick = onDismiss,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = colors.ink,
                            )
                        }
                    }

                    loadFailed -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(BookdockShapeTokens.card)
                                .background(colors.surface)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.share_link_load_failed),
                                fontSize = 14.sp,
                                color = colors.destructive,
                            )
                            Text(
                                text = stringResource(R.string.action_retry),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        scope.launch { refreshLink(showLoading = true) }
                                    }
                                    .padding(vertical = 4.dp),
                            )
                        }
                    }

                    else -> {
                        // Book identity & notice
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = shareContext.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (shareContext.badge.isNotEmpty()) {
                                    Text(
                                        text = shareContext.badge,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.inkSecondary,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(colors.ink.copy(alpha = 0.08f))
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = stringResource(R.string.share_link_notice),
                                fontSize = 13.sp,
                                color = colors.inkSecondary,
                            )
                        }

                        // Expiry duration segmented picker
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.share_link_duration),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.ink.copy(alpha = 0.06f))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                BookShareDuration.entries.forEach { option ->
                                    val selected = selectedDuration == option
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (selected) colors.surface else colors.canvas.copy(alpha = 0f))
                                            .clickable(enabled = !mutating, role = Role.Tab) {
                                                draftDuration = option
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = stringResource(shareDurationLabelRes(option)),
                                            fontSize = 12.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) colors.ink else colors.inkSecondary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }

                        if (activeLink != null && resolvedUrl != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = stringResource(R.string.share_link_download_label),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(BookdockShapeTokens.card)
                                        .background(colors.surface)
                                        .border(0.5.dp, colors.hairline, BookdockShapeTokens.card)
                                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = resolvedUrl,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.MiddleEllipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { copyUrl(resolvedUrl) },
                                    )
                                    ShareActionIconButton(
                                        enabled = !mutating,
                                        contentDescription = stringResource(R.string.share_link_regenerate),
                                        onClick = { confirmation = ShareConfirmation.REGENERATE },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Refresh,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    ShareActionIconButton(
                                        enabled = !mutating,
                                        contentDescription = stringResource(R.string.share_link_copy),
                                        onClick = { copyUrl(resolvedUrl) },
                                    ) {
                                        val isCopied = copiedUrl == resolvedUrl
                                        val copiedTint = if (colors.isDark) {
                                            androidx.compose.ui.graphics.Color(0xFF66BB6A)
                                        } else {
                                            androidx.compose.ui.graphics.Color(0xFF2E7D32)
                                        }
                                        Icon(
                                            imageVector = if (isCopied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                            contentDescription = null,
                                            tint = if (isCopied) copiedTint else colors.ink,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    ShareActionIconButton(
                                        enabled = !mutating,
                                        contentDescription = stringResource(R.string.action_share),
                                        onClick = {
                                            val intent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, resolvedUrl)
                                            }
                                            context.startActivity(Intent.createChooser(intent, null))
                                        },
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Share,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Schedule,
                                        contentDescription = null,
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    val expiryText = if (activeLink.expiresAtMs == null) {
                                        stringResource(R.string.share_link_permanent_desc)
                                    } else {
                                        val formatted = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                            .format(Date(activeLink.expiresAtMs))
                                        stringResource(R.string.share_link_expires_at, formatted)
                                    }
                                    Text(
                                        text = expiryText,
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .clip(BookdockShapeTokens.card)
                                    .background(colors.surface)
                                    .border(0.5.dp, colors.hairline, BookdockShapeTokens.card)
                                    .clickable(enabled = !mutating, role = Role.Button) {
                                        confirmation = ShareConfirmation.REVOKE
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(R.string.share_link_revoke),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.destructive,
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .clip(CircleShape)
                                    .background(colors.ink)
                                    .clickable(enabled = !mutating, role = Role.Button) {
                                        generate(replace = false)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (mutating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.canvas,
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.share_link_generate),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.canvas,
                                    )
                                }
                            }
                        }

                        if (!errorMessage.isNullOrBlank()) {
                            Text(
                                text = errorMessage.orEmpty(),
                                fontSize = 13.sp,
                                color = colors.destructive,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    when (confirmation) {
        ShareConfirmation.REGENERATE -> BookdockDialog(
            onDismissRequest = { confirmation = null },
            title = stringResource(R.string.share_link_regenerate),
            message = stringResource(R.string.share_link_regenerate_confirm),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.share_link_regenerate_action),
                destructive = true,
                onClick = {
                    confirmation = null
                    generate(replace = true)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmation = null },
            )
        }

        ShareConfirmation.REVOKE -> BookdockDialog(
            onDismissRequest = { confirmation = null },
            title = stringResource(R.string.share_link_revoke),
            message = stringResource(R.string.share_link_revoke_confirm),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.share_link_revoke_action),
                destructive = true,
                onClick = {
                    confirmation = null
                    revoke()
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmation = null },
            )
        }

        null -> Unit
    }
}

@Composable
internal fun BookDetailSheetHeader(
    title: String,
    leadingText: String? = null,
    onLeadingClick: (() -> Unit)? = null,
    trailingText: String? = null,
    trailingEnabled: Boolean = true,
    onTrailingClick: (() -> Unit)? = null,
    extraAction: (@Composable () -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (leadingText != null && onLeadingClick != null) {
            Text(
                text = leadingText,
                fontSize = 15.sp,
                color = colors.inkSecondary,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onLeadingClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = if (extraAction != null) 92.dp else 62.dp),
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        if (trailingText != null && onTrailingClick != null) {
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                extraAction?.invoke()
                Text(
                text = trailingText,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (trailingEnabled) colors.ink else colors.inkTertiary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(enabled = trailingEnabled, role = Role.Button, onClick = onTrailingClick)
                    .padding(horizontal = 6.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun ShareActionIconButton(
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.ink.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

private fun shareDurationLabelRes(duration: BookShareDuration): Int = when (duration) {
    BookShareDuration.ONE_HOUR -> R.string.share_duration_1h
    BookShareDuration.ONE_DAY -> R.string.share_duration_1d
    BookShareDuration.SEVEN_DAYS -> R.string.share_duration_7d
    BookShareDuration.THIRTY_DAYS -> R.string.share_duration_30d
    BookShareDuration.PERMANENT -> R.string.share_duration_permanent
}
