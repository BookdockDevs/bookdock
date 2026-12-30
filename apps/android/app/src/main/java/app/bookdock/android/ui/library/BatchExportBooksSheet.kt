package app.bookdock.android.ui.library

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.model.BookExportProgress
import app.bookdock.android.model.BookExportTarget
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Mirrors iOS `BookDownloadSheet` batch mode: prepares selected books, zips them into
 * a single archive under `cacheDir/book-exports/`, and offers system share or SAF save.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchExportBooksSheet(
    targets: List<BookExportTarget>,
    initialChoice: Pair<String, Boolean>?,
    onPrepared: (String, Boolean) -> Unit,
    onFinished: () -> Unit,
    onExportSingle: suspend (
        target: BookExportTarget,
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

    val saveOkText = stringResource(R.string.export_saved)
    val saveFailText = stringResource(R.string.export_save_failed)
    val exportFailText = stringResource(R.string.export_failed)

    var selectedMode by remember { mutableStateOf(initialChoice?.first ?: "keep") }
    var applyReplacements by remember { mutableStateOf(initialChoice?.second == true) }
    var preparing by remember { mutableStateOf(false) }
    var archiving by remember { mutableStateOf(false) }
    var completedCount by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var failedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    val preparedFiles = remember { mutableStateMapOf<String, Pair<File, String>>() }
    var zipFile by remember { mutableStateOf<File?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        val file = zipFile ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(file).use { input -> input.copyTo(out) }
                } ?: error("no stream")
            }.isSuccess
            withContext(Dispatchers.Main) {
                onShowToast(if (ok) saveOkText else saveFailText)
                if (ok) onFinished()
            }
        }
    }

    fun cleanupPrepared() {
        preparedFiles.values.forEach { it.first.delete() }
        preparedFiles.clear()
    }

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { cleanupPrepared() }
    }

    fun resetPrepared() {
        cleanupPrepared()
        failedIds = emptyList()
        errorMessage = null
        zipFile = null
    }

    fun cancelAndClose() {
        activeJob?.cancel()
        activeJob = null
        if (zipFile != null) onFinished() else onDismiss()
    }

    BackHandler(enabled = preparing) { cancelAndClose() }

    fun targetFormatFor(target: BookExportTarget): String = when (selectedMode) {
        "epub" -> "epub"
        "txt" -> "txt"
        else -> target.sourceFormat.lowercase()
    }

    fun shareZip(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, null))
        }.onFailure {
            onShowToast(exportFailText)
        }
    }

    suspend fun deliverZip() {
        archiving = true
        val ordered = targets.mapNotNull { preparedFiles[it.id] }
        val result = createZipArchive(context, ordered)
        archiving = false
        result.onSuccess { out ->
            cleanupPrepared()
            failedIds = emptyList()
            errorMessage = null
            onPrepared(selectedMode, applyReplacements)
            zipFile = out
            shareZip(out)
        }.onFailure {
            if (it is CancellationException) throw it
            resetPrepared()
            errorMessage = exportFailText
        }
    }

    fun startPrepare(ids: List<String>) {
        if (preparing || ids.isEmpty()) return
        preparing = true
        errorMessage = null
        completedCount = preparedFiles.size
        activeJob = scope.launch {
            try {
                val failed = mutableListOf<String>()
                var done = preparedFiles.size
                for (id in ids) {
                    val target = targets.firstOrNull { it.id == id } ?: continue
                    val fmt = targetFormatFor(target)
                    val useEdited = applyReplacements && (target.sourceFormat.equals("txt", true) || fmt == "txt")
                    val res = onExportSingle(target, fmt, useEdited) {}
                    res.onSuccess { pair ->
                        preparedFiles[id] = pair
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
                        failed.add(id)
                        errorMessage = err.message ?: exportFailText
                    }
                    done++
                    completedCount = done
                }
                failedIds = failed
                if (failed.isEmpty() && preparedFiles.isNotEmpty()) {
                    deliverZip()
                }
            } catch (_: CancellationException) {
            } finally {
                preparing = false
                archiving = false
                activeJob = null
            }
        }
    }

    BookdockSheet(
        onDismissRequest = { cancelAndClose() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier.clickable(onClick = { cancelAndClose() }),
                )
                Text(
                    text = stringResource(R.string.batch_download),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Box(modifier = Modifier.size(36.dp))
            }

            BookdockGroupedCard {
                Text(
                    text = stringResource(R.string.batch_export_title_fmt, targets.size),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.export_format_label),
                    fontSize = 12.5.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(start = 6.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ContinuousRoundedCornerShape(10.dp))
                        .background(colors.surfaceMuted)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        "keep" to stringResource(R.string.batch_export_keep_format),
                        "epub" to "EPUB",
                        "txt" to "TXT",
                    ).forEach { (id, label) ->
                        val active = selectedMode == id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(34.dp)
                                .clip(ContinuousRoundedCornerShape(8.dp))
                                .background(if (active) colors.surface else colors.surfaceMuted)
                                .clickable(enabled = !preparing, role = Role.Button) {
                                    if (selectedMode != id) {
                                        selectedMode = id
                                        resetPrepared()
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = colors.ink,
                            )
                        }
                    }
                }
            }

            if (targets.any { it.sourceFormat.equals("txt", true) || targetFormatFor(it) == "txt" }) {
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.export_apply_replacements),
                            fontSize = 14.5.sp,
                            color = colors.ink,
                        )
                        BookdockSwitch(
                            checked = applyReplacements,
                            onCheckedChange = {
                                if (!preparing) {
                                    applyReplacements = it
                                    resetPrepared()
                                }
                            },
                        )
                    }
                }
            }

            if (preparing) {
                BookdockGroupedCard {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = if (archiving) stringResource(R.string.batch_export_archiving)
                                else stringResource(R.string.batch_export_downloading_fmt, (completedCount + 1).coerceAtMost(targets.size), targets.size),
                                fontSize = 13.5.sp,
                                color = colors.ink,
                            )
                            Text(
                                text = "$completedCount/${targets.size}",
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { if (targets.isEmpty()) 0f else completedCount.toFloat() / targets.size.toFloat() },
                            modifier = Modifier.fillMaxWidth().clip(CircleShape),
                            color = colors.ink,
                            trackColor = colors.surfaceMuted,
                        )
                    }
                }
            }

            errorMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 12.5.sp,
                    color = colors.destructive,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            if (failedIds.isNotEmpty() && preparedFiles.isNotEmpty() && !preparing) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(ContinuousRoundedCornerShape(10.dp))
                        .background(colors.surfaceMuted)
                        .clickable {
                            preparing = true
                            activeJob = scope.launch {
                                try {
                                    deliverZip()
                                } finally {
                                    preparing = false
                                    archiving = false
                                    activeJob = null
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.batch_export_deliver_ok_fmt, preparedFiles.size),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                }
            }

            val existingZip = zipFile
            if (existingZip != null && !preparing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .clip(ContinuousRoundedCornerShape(10.dp))
                            .background(colors.surfaceMuted)
                            .clickable { saveLauncher.launch(existingZip.name) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.export_save_to_device),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                    BookdockPrimaryButton(
                        onClick = { shareZip(existingZip) },
                        modifier = Modifier.weight(1f).height(46.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_share),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.canvas,
                        )
                    }
                }
            } else {
                BookdockPrimaryButton(
                    onClick = {
                        val ids = if (failedIds.isNotEmpty()) failedIds
                        else targets.map { it.id }.filter { it !in preparedFiles }
                        startPrepare(ids)
                    },
                    enabled = !preparing,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    if (preparing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.canvas,
                            )
                            Text(
                                text = stringResource(R.string.batch_export_preparing_fmt, completedCount, targets.size),
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.canvas,
                            )
                        }
                    } else {
                        Text(
                            text = if (failedIds.isNotEmpty()) {
                                stringResource(R.string.batch_export_retry_failed_fmt, failedIds.size)
                            } else {
                                stringResource(R.string.batch_download)
                            },
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.canvas,
                        )
                    }
                }
            }
        }
    }
}

private suspend fun createZipArchive(
    context: android.content.Context,
    files: List<Pair<File, String>>,
): Result<File> = withContext(Dispatchers.IO) {
    runCatching {
        val dir = File(context.cacheDir, "book-exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        require(files.isNotEmpty())
        val zipFile = File.createTempFile("bookdock-books-$stamp-", ".zip", dir)
        try {
            val usedNames = mutableSetOf<String>()
            ZipOutputStream(FileOutputStream(zipFile).buffered()).use { zos ->
                for ((file, rawName) in files) {
                    coroutineContext.ensureActive()
                    check(file.isFile && file.length() > 0L)
                    val baseName = rawName.ifBlank { file.name }
                        .replace(Regex("[/\\\\:*?\"<>|]"), "_")
                    var entryName = baseName
                    var idx = 1
                    while (!usedNames.add(entryName.lowercase(Locale.ROOT))) {
                        val dot = baseName.lastIndexOf('.')
                        entryName = if (dot > 0) {
                            "${baseName.substring(0, dot)} ($idx)${baseName.substring(dot)}"
                        } else "$baseName ($idx)"
                        idx++
                    }
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(file).use { input ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            zos.write(buf, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }
        } catch (error: Throwable) {
            zipFile.delete()
            throw error
        }
        zipFile
    }
}
