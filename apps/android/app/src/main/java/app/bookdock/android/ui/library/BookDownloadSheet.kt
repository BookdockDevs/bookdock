package app.bookdock.android.ui.library

import android.content.ClipData
import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.model.BookExportFormatChoice
import app.bookdock.android.model.BookExportProgress
import app.bookdock.android.model.BookExportTarget
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDownloadSheet(
    target: BookExportTarget,
    initialFormat: BookExportFormatChoice? = null,
    initialApplyReplacements: Boolean = false,
    onFormatChanged: (BookExportFormatChoice) -> Unit = {},
    onApplyReplacementsChanged: (Boolean) -> Unit = {},
    onExport: suspend (
        targetFormat: String,
        applyReplacements: Boolean,
        onProgress: (BookExportProgress) -> Unit,
    ) -> Result<Pair<File, String>>,
    onShowToast: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val exportSavedText = stringResource(R.string.export_saved)
    val exportSaveFailedText = stringResource(R.string.export_save_failed)
    val exportFailedText = stringResource(R.string.export_failed)

    var selectedFormat by remember(target.id) {
        mutableStateOf(
            initialFormat ?: BookExportFormatChoice.EPUB,
        )
    }
    var applyReplacements by remember(target.id) { mutableStateOf(initialApplyReplacements) }
    var preparing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<BookExportProgress?>(null) }
    var waitingSeconds by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var preparedFile by remember { mutableStateOf<Pair<File, String>?>(null) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    var sharedViaSystem by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val supportsReplacements =
        !(selectedFormat == BookExportFormatChoice.EPUB && target.sourceFormat.equals("epub", ignoreCase = true))

    LaunchedEffect(preparing, progress is BookExportProgress.Waiting) {
        if (preparing && progress is BookExportProgress.Waiting) {
            waitingSeconds = 0
            while (true) {
                delay(1000L)
                waitingSeconds++
            }
        } else {
            waitingSeconds = 0
        }
    }

    fun cancelAndClose() {
        activeJob?.cancel()
        activeJob = null
        preparing = false
        progress = null
        onDismiss()
    }

    BackHandler(enabled = true) { cancelAndClose() }

    DisposableEffect(Unit) {
        onDispose {
            activeJob?.cancel()
            if (!sharedViaSystem) {
                preparedFile?.first?.let { runCatching { it.delete() } }
            }
        }
    }

    val mimeType = if (selectedFormat == BookExportFormatChoice.EPUB) {
        "application/epub+zip"
    } else {
        "text/plain"
    }

    val createDocumentContract = remember(mimeType) {
        ActivityResultContracts.CreateDocument(mimeType)
    }
    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = createDocumentContract,
    ) { uri ->
        val file = pendingSaveFile
        pendingSaveFile = null
        if (uri != null && file != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            file.inputStream().use { input -> input.copyTo(out) }
                        } != null
                    }.getOrDefault(false)
                }
                if (ok) {
                    onShowToast(exportSavedText)
                    onDismiss()
                } else {
                    errorMessage = exportSaveFailedText
                }
            }
        }
    }

    fun sharePrepared(file: File, displayName: String) {
        sharedViaSystem = true
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            // Use a generic file MIME type so IM, transfer, and cloud-drive apps
            // appear in the Sharesheet instead of being filtered out by application/epub+zip.
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, displayName)
            clipData = ClipData.newRawUri(displayName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }

    fun invalidatePrepared() {
        if (!sharedViaSystem) {
            preparedFile?.first?.let { runCatching { it.delete() } }
        }
        preparedFile = null
        sharedViaSystem = false
        errorMessage = null
    }

    fun startExport(thenShare: Boolean) {
        if (preparing) return
        val existing = preparedFile
        if (existing != null && existing.first.isFile) {
            if (thenShare) {
                sharePrepared(existing.first, existing.second)
            } else {
                pendingSaveFile = existing.first
                saveDocumentLauncher.launch(existing.second)
            }
            return
        }
        preparing = true
        errorMessage = null
        progress = BookExportProgress.Waiting
        val effectiveReplacements = supportsReplacements && applyReplacements
        var jobRef: Job? = null
        jobRef = scope.launch {
            try {
                onExport(selectedFormat.format, effectiveReplacements) { p ->
                    progress = p
                }.fold(
                    onSuccess = { result ->
                        if (activeJob === jobRef) {
                            preparedFile = result
                            if (thenShare) {
                                sharePrepared(result.first, result.second)
                            } else {
                                pendingSaveFile = result.first
                                saveDocumentLauncher.launch(result.second)
                            }
                        } else {
                            runCatching { result.first.delete() }
                        }
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        if (activeJob === jobRef) {
                            errorMessage = exportFailedText
                        }
                    },
                )
            } catch (_: CancellationException) {
                // User cancelled in-flight export.
            } finally {
                if (activeJob === jobRef) {
                    activeJob = null
                    preparing = false
                    progress = null
                }
            }
        }
        activeJob = jobRef
    }

    BookdockSheet(
        onDismissRequest = ::cancelAndClose,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            BookDetailSheetHeader(
                title = stringResource(R.string.export_sheet_title),
                trailingText = stringResource(R.string.action_cancel),
                onTrailingClick = ::cancelAndClose,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Book title + format badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(BookdockShapeTokens.card)
                        .background(colors.surface)
                        .border(0.5.dp, colors.hairline, BookdockShapeTokens.card)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = target.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (target.badge.isNotEmpty()) {
                        Text(
                            text = target.badge,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.inkSecondary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.ink.copy(alpha = 0.08f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }

                // Format picker
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.export_format_label),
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
                        BookExportFormatChoice.entries.forEach { option ->
                            val selected = selectedFormat == option
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (selected) colors.surface else colors.canvas.copy(alpha = 0f))
                                    .clickable(enabled = !preparing, role = Role.Tab) {
                                        if (selectedFormat != option) {
                                            selectedFormat = option
                                            onFormatChanged(option)
                                            invalidatePrepared()
                                        }
                                    }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = option.format.uppercase(),
                                    fontSize = 13.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) colors.ink else colors.inkSecondary,
                                )
                            }
                        }
                    }
                }

                if (supportsReplacements) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(BookdockShapeTokens.card)
                            .background(colors.surface)
                            .border(0.5.dp, colors.hairline, BookdockShapeTokens.card)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.export_apply_replacements),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                            )
                            Text(
                                text = stringResource(R.string.export_apply_replacements_hint),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                            )
                        }
                        BookdockSwitch(
                            checked = applyReplacements,
                            enabled = !preparing,
                            onCheckedChange = { next ->
                                applyReplacements = next
                                onApplyReplacementsChanged(next)
                                invalidatePrepared()
                            },
                        )
                    }
                }

                // Progress indicator
                val activeProgress = progress
                if (preparing && activeProgress != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(BookdockShapeTokens.card)
                            .background(colors.surface)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (activeProgress) {
                            BookExportProgress.Waiting -> {
                                Text(
                                    text = if (waitingSeconds >= 1) {
                                        stringResource(R.string.export_preparing_seconds_fmt, waitingSeconds)
                                    } else {
                                        stringResource(R.string.export_preparing)
                                    },
                                    fontSize = 13.5.sp,
                                    color = colors.ink,
                                )
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = colors.ink,
                                )
                            }
                            is BookExportProgress.Downloading -> {
                                val loadedStr = Formatter.formatShortFileSize(context, activeProgress.loadedBytes)
                                val total = activeProgress.totalBytes
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.export_downloading),
                                        fontSize = 13.5.sp,
                                        color = colors.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val detail = if (total != null && total > 0L) {
                                        val pct = ((activeProgress.loadedBytes.toDouble() / total) * 100.0).roundToInt().coerceIn(0, 100)
                                        "$loadedStr / ${Formatter.formatShortFileSize(context, total)} · $pct%"
                                    } else {
                                        loadedStr
                                    }
                                    Text(
                                        text = detail,
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                                if (total != null && total > 0L) {
                                    LinearProgressIndicator(
                                        progress = { (activeProgress.loadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = colors.ink,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth(),
                                        color = colors.ink,
                                    )
                                }
                            }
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

                // Actions: Save to device & System Share
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(CircleShape)
                            .background(colors.ink)
                            .clickable(enabled = !preparing, role = Role.Button) {
                                startExport(thenShare = false)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (preparing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = colors.canvas,
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = null,
                                    tint = colors.canvas,
                                    modifier = Modifier.size(17.dp),
                                )
                                Text(
                                    text = stringResource(
                                        if (errorMessage != null) R.string.action_retry else R.string.export_save_to_device,
                                    ),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.canvas,
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(0.5.dp, colors.hairline, CircleShape)
                            .clickable(enabled = !preparing, role = Role.Button) {
                                startExport(thenShare = true)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.export_share_file),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
