package app.bookdock.android.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val REPOSITORY_URL = "https://github.com/BookdockDevs/bookdock"
private const val FEEDBACK_URL = "https://github.com/BookdockDevs/bookdock/issues"

data class LicenseEntry(
    val name: String,
    val assetPath: String,
)

private val bundledLicenses = listOf(
    LicenseEntry("BookDock", "reader/BookDock-LICENSE.txt"),
    LicenseEntry("Foliate", "reader/foliate-js/LICENSE"),
)

private fun appVersionInfo(context: Context): Pair<String, String> = runCatching {
    val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
    val versionName = pkg.versionName.orEmpty()
    val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pkg.longVersionCode.toString()
    } else {
        @Suppress("DEPRECATION")
        pkg.versionCode.toString()
    }
    versionName to code
}.getOrDefault("" to "")

internal fun sanitizeDiagnosticText(text: String): String {
    var out = text
    val rules = listOf(
        Regex("""(?i)((?:authorization|cookie|set-cookie|x-api-key)\s*[:=]\s*).*""") to "$1<redacted>",
        Regex("""(?i)("(?:token|password|secret|session|api[_-]?key|authorization|cookie)"\s*:\s*)".*""") to "$1<redacted>",
        Regex("(?i)(Bearer\\s+)[A-Za-z0-9._\\-~+/=]+") to "$1<redacted>",
        Regex("(?i)((?:authorization|cookie|set-cookie|x-api-key|api[_-]?key|token|password|secret|session)\\s*[:=]\\s*)([^\\s,;\"'&]+)") to "$1<redacted>",
        Regex("(?i)([?&](?:token|key|api_key|apikey|password|secret|session|code)=)([^&\\s]+)") to "$1<redacted>",
    )
    for ((regex, replacement) in rules) {
        out = regex.replace(out, replacement)
    }
    return out
}

@Composable
fun AboutSettingsScreen(
    serverVersion: String?,
    onOpenLicenses: () -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (versionName, versionCode) = remember(context) { appVersionInfo(context) }
    val versionDisplay = remember(versionName, versionCode) {
        if (versionName.isBlank()) ""
        else {
            val base = if (versionName.startsWith("v")) versionName else "v$versionName"
            if (versionCode.isBlank()) base else "$base ($versionCode)"
        }
    }
    val diagnosticsText = remember(versionName, versionCode, serverVersion) {
        buildList {
            add("BookDock for Android: $versionName ($versionCode)")
            add("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            serverVersion?.takeIf { it.isNotBlank() }?.let { add("BookDock server: $it") }
        }.joinToString("\n")
    }

    val availableLicenses = remember(context) {
        bundledLicenses.filter { entry ->
            runCatching { context.assets.open(entry.assetPath).use { true } }.getOrDefault(false)
        }
    }

    var copiedVersion by remember { mutableStateOf(false) }
    var copiedDiagnostics by remember { mutableStateOf(false) }
    var exportingLogs by remember { mutableStateOf(false) }

    val versionCopiedMsg = stringResource(R.string.about_version_copied)
    val diagnosticsCopiedMsg = stringResource(R.string.about_diagnostics_copied)
    val exportFailedMsg = stringResource(R.string.about_export_logs_failed)

    LaunchedEffect(copiedVersion) {
        if (copiedVersion) {
            delay(2000L)
            copiedVersion = false
        }
    }
    LaunchedEffect(copiedDiagnostics) {
        if (copiedDiagnostics) {
            delay(2000L)
            copiedDiagnostics = false
        }
    }

    fun copyText(label: String, value: String, toast: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(label, value))
        onShowToast(toast)
    }

    fun openExternal(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        AboutTopBar(
            title = stringResource(R.string.about_title),
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Hero
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(ContinuousRoundedCornerShape(18.dp))
                        .background(colors.surface)
                        .border(0.5.dp, colors.cardBorder, ContinuousRoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.bookdock_launch_logo),
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.app_name),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif,
                    color = colors.ink,
                )

                Text(
                    text = stringResource(R.string.about_tagline),
                    fontSize = 13.sp,
                    color = colors.inkSecondary,
                    textAlign = TextAlign.Center,
                )

                if (versionDisplay.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceMuted)
                            .clickable(role = Role.Button) {
                                copyText("version", versionDisplay, versionCopiedMsg)
                                copiedVersion = true
                            }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (copiedVersion) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = Color(0xFF34C759),
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(R.string.about_copied_short),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                            )
                        } else {
                            Text(
                                text = versionDisplay,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.Monospace,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }
            }

            if (!serverVersion.isNullOrBlank()) {
                val normalized = if (serverVersion.startsWith("v")) serverVersion else "v$serverVersion"
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.about_server_version),
                            fontSize = 14.5.sp,
                            color = colors.ink,
                        )
                        Text(
                            text = normalized,
                            fontSize = 13.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.inkSecondary,
                        )
                    }
                }
            }

            BookdockGroupedCard {
                AboutLinkRow(
                    title = stringResource(R.string.about_github_repo),
                    onClick = { openExternal(REPOSITORY_URL) },
                )
                BookdockInsetDivider(startIndent = 14.dp)
                AboutLinkRow(
                    title = stringResource(R.string.about_feedback),
                    onClick = { openExternal(FEEDBACK_URL) },
                )
                if (availableLicenses.isNotEmpty()) {
                    BookdockInsetDivider(startIndent = 14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .clickable(role = Role.Button, onClick = onOpenLicenses)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.about_open_source_licenses),
                            fontSize = 14.5.sp,
                            color = colors.ink,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.inkTertiary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            BookdockGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .clickable(role = Role.Button) {
                            copyText("diagnostics", diagnosticsText, diagnosticsCopiedMsg)
                            copiedDiagnostics = true
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.about_copy_diagnostics),
                        fontSize = 14.5.sp,
                        color = colors.ink,
                    )
                    if (copiedDiagnostics) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(R.string.about_copied_short),
                                fontSize = 13.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }
                BookdockInsetDivider(startIndent = 14.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .clickable(enabled = !exportingLogs, role = Role.Button) {
                            exportingLogs = true
                            scope.launch {
                                val result = exportDiagnosticLogs(context, diagnosticsText)
                                exportingLogs = false
                                result.onSuccess { file ->
                                    runCatching {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.note-exports",
                                            file,
                                        )
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(share, null))
                                    }.onFailure {
                                        onShowToast(exportFailedMsg)
                                    }
                                }.onFailure {
                                    onShowToast(exportFailedMsg)
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.about_export_logs),
                        fontSize = 14.5.sp,
                        color = if (exportingLogs) colors.inkSecondary else colors.ink,
                    )
                    if (exportingLogs) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.inkSecondary,
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.about_mit_footer),
                fontSize = 12.sp,
                color = colors.inkTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
            )

            Spacer(
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .height(24.dp),
            )
        }
    }
}

@Composable
fun LicensesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    var selected by remember { mutableStateOf<LicenseEntry?>(null) }

    val available = remember(context) {
        bundledLicenses.filter { entry ->
            runCatching { context.assets.open(entry.assetPath).use { true } }.getOrDefault(false)
        }
    }

    val current = selected
    if (current != null) {
        val content = remember(current.assetPath) {
            runCatching {
                context.assets.open(current.assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrDefault("")
        }
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(colors.groupedCanvas)
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            AboutTopBar(
                title = current.name,
                onBack = { selected = null },
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                SelectionContainer {
                    Text(
                        text = content,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colors.ink,
                    )
                }
                Spacer(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .height(24.dp),
                )
            }
        }
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        AboutTopBar(
            title = stringResource(R.string.about_open_source_licenses),
            onBack = onBack,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            BookdockGroupedCard {
                available.forEachIndexed { index, entry ->
                    if (index > 0) BookdockInsetDivider(startIndent = 14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { selected = entry }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = entry.name,
                            fontSize = 15.sp,
                            color = colors.ink,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = colors.inkTertiary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutTopBar(
    title: String,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.action_back),
                tint = colors.ink,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

@Composable
private fun AboutLinkRow(
    title: String,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 14.5.sp,
            color = colors.ink,
        )
        Icon(
            imageVector = Icons.Outlined.NorthEast,
            contentDescription = null,
            tint = colors.inkTertiary,
            modifier = Modifier.size(15.dp),
        )
    }
}

private suspend fun exportDiagnosticLogs(context: Context, header: String): Result<File> =
    withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
            // Prune logs older than 1 hour so repeated exports do not accumulate.
            val cutoff = System.currentTimeMillis() - 3_600_000L
            dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }

            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val body = buildString {
                appendLine("=== BookDock Diagnostics ===")
                appendLine("Exported: $ts")
                appendLine(sanitizeDiagnosticText(header))
                appendLine()
                appendLine("=== Recent Session Logs ===")
                val pid = android.os.Process.myPid().toString()
                val logLines = runCatching {
                    val proc = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=$pid", "-t", "2000")
                        .redirectErrorStream(true)
                        .start()
                    val text = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    proc.waitFor()
                    text.lineSequence().take(2000).map(::sanitizeDiagnosticText).toList()
                }.getOrElse { listOf("(Unable to read logcat: ${it.message})") }
                if (logLines.isEmpty()) {
                    appendLine("(No logs recorded in this session yet.)")
                } else {
                    logLines.forEach { appendLine(it) }
                }
            }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val file = File(dir, "bookdock-diagnostics-$stamp.txt")
            file.writeText(body, Charsets.UTF_8)
            file
        }
    }
