package app.bookdock.android.ui.archive

import android.content.Intent
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveExportFormat
import app.bookdock.android.model.ArchiveScope
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.BookArchiveTarget
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.File
import kotlinx.coroutines.launch

/**
 * Matches iOS `ArchiveDataExportSheet`:
 * - Optional source toggle (cloud vs device) when exporting the global archive while connected.
 * - Export scope picker (All / Time only / Notes & reviews only).
 * - Format picker dynamically filtered by scope (All: JSON/MD, Time: JSON/CSV, Notes: JSON/MD/TXT/CSV).
 * - System share via FileProvider.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveDataExportSheet(
    isConnected: Boolean,
    bookTarget: BookArchiveTarget?,
    onExport: suspend (
        scope: ArchiveScope,
        format: ArchiveExportFormat,
        useInstance: Boolean,
        bookId: String?,
        importedId: String?,
        language: String,
    ) -> Pair<File, String>,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val loadFailedMsg = stringResource(R.string.archive_load_failed)
    val locale = LocalConfiguration.current.locales.get(0)
    val language = locale?.toLanguageTag() ?: "zh-CN"
    val scopeCoroutine = rememberCoroutineScope()

    val canChooseSource = bookTarget == null && isConnected
    var useInstance by remember(isConnected, bookTarget) { mutableStateOf(isConnected) }
    var scope by remember { mutableStateOf(ArchiveScope.ALL) }
    val availableFormats = remember(scope) { ArchiveExportFormat.availableFor(scope) }
    var format by remember { mutableStateOf(ArchiveExportFormat.JSON) }
    var exporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val accent = ArchiveTheme.chartAccent(colors.isDark)
    BookdockSheet(onDismissRequest = { if (!exporting) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, enabled = !exporting) {
                    Text(stringResource(R.string.action_cancel), color = colors.ink)
                }
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(
                            if (bookTarget == null) R.string.archive_export_title else R.string.archive_export_book_title,
                        ),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                }
                Spacer(modifier = Modifier.size(64.dp))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (canChooseSource) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.archive_export_source),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                        BookdockSegmentedControl(
                            options = listOf(
                                stringResource(R.string.archive_export_source_cloud),
                                stringResource(R.string.archive_export_source_device),
                            ),
                            selectedIndex = if (useInstance) 0 else 1,
                            onSelect = { if (!exporting) useInstance = (it == 0) },
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.archive_export_scope),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    BookdockGroupedCard {
                        val scopeOptions = listOf(
                            ArchiveScope.ALL to R.string.archive_export_scope_all,
                            ArchiveScope.TIME to R.string.archive_export_scope_time,
                            ArchiveScope.NOTES to R.string.archive_export_scope_notes,
                        )
                        scopeOptions.forEachIndexed { idx, (opt, labelRes) ->
                            ExportOptionRow(
                                label = stringResource(labelRes),
                                selected = scope == opt,
                                enabled = !exporting,
                                onClick = {
                                    scope = opt
                                    val nextFormats = ArchiveExportFormat.availableFor(opt)
                                    if (format !in nextFormats) format = ArchiveExportFormat.JSON
                                },
                            )
                            if (idx < scopeOptions.lastIndex) {
                                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.archive_export_format),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    BookdockGroupedCard {
                        availableFormats.forEachIndexed { idx, opt ->
                            ExportOptionRow(
                                label = formatLabel(opt),
                                selected = format == opt,
                                enabled = !exporting,
                                onClick = { format = opt },
                            )
                            if (idx < availableFormats.lastIndex) {
                                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.archive_export_footer),
                        fontSize = 12.sp,
                        color = colors.inkTertiary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }

                val shape = BookdockShapeTokens.card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(shape)
                        .background(if (exporting) colors.surfaceMuted else accent)
                        .clickable(enabled = !exporting) {
                            exporting = true
                            scopeCoroutine.launch {
                                try {
                                    val (file, name) = when {
                                        bookTarget != null && bookTarget.isDevice && bookTarget.imported -> {
                                            onExport(scope, format, false, null, bookTarget.bookId, language)
                                        }
                                        bookTarget != null && bookTarget.isDevice -> {
                                            onExport(scope, format, false, bookTarget.bookId, null, language)
                                        }
                                        bookTarget != null -> {
                                            onExport(scope, format, true, bookTarget.bookId, null, language)
                                        }
                                        else -> {
                                            onExport(scope, format, useInstance && isConnected, null, null, language)
                                        }
                                    }
                                    val mime = when (format) {
                                        ArchiveExportFormat.JSON -> "application/json"
                                        ArchiveExportFormat.MARKDOWN -> "text/markdown"
                                        ArchiveExportFormat.CSV -> "text/csv"
                                        ArchiveExportFormat.TEXT -> "text/plain"
                                    }
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = mime
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_TITLE, name)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, name))
                                    onDismiss()
                                } catch (e: Exception) {
                                    errorMessage = context.resources.archiveTransferError(e, loadFailedMsg)
                                } finally {
                                    exporting = false
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (exporting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = colors.ink,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.archive_export_action),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }

    errorMessage?.let { msg ->
        BookdockDialog(
            onDismissRequest = { errorMessage = null },
            title = stringResource(R.string.app_name),
            message = msg,
        ) {
            BookdockDialogAction(text = stringResource(R.string.action_ok), emphasized = true, onClick = { errorMessage = null })
        }
    }
}

@Composable
private fun ExportOptionRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            color = colors.ink,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = ArchiveTheme.chartAccent(colors.isDark),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun formatLabel(format: ArchiveExportFormat): String = when (format) {
    ArchiveExportFormat.JSON -> "JSON"
    ArchiveExportFormat.MARKDOWN -> "Markdown"
    ArchiveExportFormat.TEXT -> stringResource(R.string.archive_export_format_text)
    ArchiveExportFormat.CSV -> "CSV"
}
