package app.bookdock.android.ui.archive

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceHistoryImport
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.data.device.DeviceWeReadException
import app.bookdock.android.data.device.DeviceWeReadImport
import app.bookdock.android.data.device.LocalArchiveMountException
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.ArchiveImportBook
import app.bookdock.android.model.ArchiveImportPreview
import app.bookdock.android.model.ArchiveImportSortField
import app.bookdock.android.model.ArchiveScope
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.ReadingImportConflict
import app.bookdock.android.model.ReadingImportResult
import app.bookdock.android.model.ReadingImportSource
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.WeReadImportChannel
import app.bookdock.android.model.WeReadLoginStart
import app.bookdock.android.model.WeReadLoginStatus
import app.bookdock.android.model.WeReadSessionStatus
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import coil3.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ImportPreviewPayload(
    val source: ReadingImportSource,
    val weReadChannel: WeReadImportChannel,
    val serverPreview: ArchiveImportPreview? = null,
    val devicePreview: DeviceHistoryImport.Preview? = null,
    val legadoFile: File? = null,
    val account: ServerAccount? = null,
    val deviceWeReadCatalog: DeviceWeReadImport.Catalog? = null,
)

internal fun android.content.res.Resources.archiveTransferError(error: Exception, fallback: String): String {
    val code = when (error) {
        is DeviceWeReadException -> error.code
        is LocalArchiveMountException -> error.code
        is ServerException.Transport -> return getString(R.string.error_network)
        is ServerException.Api -> when (error.code) {
            "WEREAD_WEB_AUTH_EXPIRED", "WEREAD_WEB_NOT_CONFIGURED" -> "auth_expired"
            "WEREAD_QR_LOGIN_FAILED" -> "login_failed"
            else -> return when (error.httpStatus) {
                401 -> getString(R.string.error_unauthorized)
                403 -> getString(R.string.error_forbidden)
                else -> error.serverMessage?.takeIf { it.isNotBlank() } ?: fallback
            }
        }
        is java.net.SocketTimeoutException -> "timeout"
        is java.net.SocketException, is java.net.UnknownHostException -> "network"
        else -> return fallback
    }
    return when (code) {
        "api_error" -> getString(R.string.archive_err_api_error, (error as DeviceWeReadException).apiCode)
        "missing_key" -> getString(R.string.archive_err_missing_key)
        "invalid_key" -> getString(R.string.archive_err_invalid_key)
        "positions_changed" -> getString(R.string.archive_err_archive_changed)
        "archive_not_found" -> getString(R.string.archive_err_archive_not_found)
        "target_unavailable" -> getString(R.string.archive_err_target_unavailable)
        "target_changed" -> getString(R.string.archive_err_target_changed)
        "locator_unavailable" -> getString(R.string.archive_err_locator_unavailable)
        "archive_changed" -> getString(R.string.archive_err_archive_changed)
        "auth_expired" -> getString(R.string.archive_err_auth_expired)
        "identity_changed" -> getString(R.string.archive_err_identity_changed)
        "invalid_response" -> getString(R.string.archive_err_invalid_response)
        "login_failed" -> getString(R.string.archive_err_login_failed)
        "timeout" -> getString(R.string.archive_err_timeout)
        "mounted" -> getString(R.string.archive_err_mounted)
        "network" -> getString(R.string.archive_err_network)
        else -> fallback
    }
}

private enum class ImportBookFilter { ALL, NEW, IMPORTED, MOUNTED }

/**
 * Matches iOS `ArchiveImportSheet` + `WeReadWebLoginSection` + `ArchiveImportPreviewView` +
 * `ArchiveImportConflictsSheet`:
 * - Choose source (WeRead / Legado backup zip), remembered in [DevicePreferences].
 * - WeRead supports Server Skill channel and device Skill key (configured in Third-Party Services)
 *   and Web QR login (both server-proxied and device-local Keystore credential).
 * - Legado picks a .zip via SAF and previews locally or on the connected instance.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveImportSheet(
    isConnected: Boolean,
    connectedAccount: ServerAccount?,
    prefs: DevicePreferences,
    usesDeviceWeReadSkill: () -> Boolean = { false },
    onFetchWeReadSkillConfigured: suspend () -> Boolean,
    onVerifyWeReadSession: suspend (usingServer: Boolean) -> WeReadSessionStatus,
    onDisconnectWeReadSession: suspend (usingServer: Boolean) -> Unit,
    onStartServerWeReadLogin: suspend () -> WeReadLoginStart,
    onPollServerWeReadLogin: suspend (id: String) -> WeReadLoginStatus,
    onCancelServerWeReadLogin: suspend (id: String) -> Unit,
    onStartDeviceWeReadLogin: suspend () -> DeviceWeReadImport.QRChallenge,
    onFinishDeviceWeReadLogin: suspend (DeviceWeReadImport.QRChallenge) -> WeReadSessionStatus,
    onPreviewLegado: suspend (File, ArchiveScope, Boolean) -> Pair<ArchiveImportPreview?, DeviceHistoryImport.Preview?>,
    onFetchWeReadCatalog: suspend (WeReadImportChannel, Boolean) -> Pair<ArchiveImportPreview, DeviceWeReadImport.Catalog?>,
    onImportServer: suspend (
        source: ReadingImportSource,
        weReadChannel: WeReadImportChannel,
        scope: ArchiveScope,
        existingPreviewId: String?,
        legadoFile: File?,
        bookKeys: List<String>,
        expectedAccount: ServerAccount,
    ) -> Pair<ArchiveImportPreview?, ReadingImportResult>,
    onImportDeviceWeRead: suspend (
        catalog: DeviceWeReadImport.Catalog,
        scope: ArchiveScope,
        bookKeys: List<String>,
    ) -> DeviceWeReadImport.ImportResult,
    onApplyDeviceHistory: suspend (DeviceHistoryImport.Preview, Set<String>, ArchiveScope) -> Int,
    onLoadCoverBytes: suspend (String) -> ByteArray?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val loadFailedMsg = stringResource(R.string.archive_load_failed)
    val scopeCoroutine = rememberCoroutineScope()

    var source by remember { mutableStateOf(ReadingImportSource.fromRaw(prefs.readingImportSource())) }
    var weReadChannel by remember { mutableStateOf(WeReadImportChannel.fromRaw(prefs.readingImportWeReadChannel())) }
    var skillConfigured by remember { mutableStateOf<Boolean?>(null) }
    var legadoFile by remember { mutableStateOf<File?>(null) }
    var legadoFileName by remember { mutableStateOf<String?>(null) }
    var legadoFileSize by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var previewPayload by remember { mutableStateOf<ImportPreviewPayload?>(null) }
    var conflictsToShow by remember { mutableStateOf<List<ReadingImportConflict>>(emptyList()) }

    val usingServer = isConnected && connectedAccount != null &&
        (source != ReadingImportSource.WEREAD || weReadChannel != WeReadImportChannel.SKILL || !usesDeviceWeReadSkill())

    DisposableEffect(Unit) {
        onDispose {
            legadoFile?.delete()
        }
    }

    LaunchedEffect(connectedAccount, usingServer, source, weReadChannel) {
        skillConfigured = when {
            source == ReadingImportSource.WEREAD && weReadChannel == WeReadImportChannel.SKILL && usesDeviceWeReadSkill() -> true
            usingServer -> onFetchWeReadSkillConfigured()
            else -> false
        }
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scopeCoroutine.launch {
            try {
                val (copied, displayName, size) = withContext(Dispatchers.IO) {
                    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "legado-backup.zip"
                    val outFile = File(context.cacheDir, "legado-${UUID.randomUUID()}.zip")
                    var total = 0L
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(outFile).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                total += read
                                output.write(buf, 0, read)
                            }
                        }
                    } ?: throw IllegalStateException("File unavailable")
                    Triple(outFile, name, total)
                }
                legadoFile?.delete()
                legadoFile = copied
                legadoFileName = displayName
                legadoFileSize = size
                errorMessage = null
            } catch (e: Exception) {
                errorMessage = context.resources.archiveTransferError(e, loadFailedMsg)
            }
        }
    }

    val isSkillBlocked = source == ReadingImportSource.WEREAD &&
        weReadChannel == WeReadImportChannel.SKILL &&
        skillConfigured == false

    val canPreview = !busy && when (source) {
        ReadingImportSource.LEGADO -> legadoFile != null
        ReadingImportSource.WEREAD -> !isSkillBlocked
    }

    fun cleanupFile() {
        legadoFile?.delete()
        legadoFile = null
        legadoFileName = null
        legadoFileSize = null
    }

    BackHandler(enabled = previewPayload != null) {
        if (!busy) previewPayload = null
    }

    BookdockSheet(onDismissRequest = { if (!busy) onDismiss() }) {
        AnimatedContent(
            targetState = previewPayload,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f),
            label = "archiveImportStep",
        ) { currentPayload ->
            if (currentPayload == null) {
                ArchiveImportConfigPage(
                    source = source,
                    weReadChannel = weReadChannel,
                    usingServer = usingServer,
                    skillConfigured = skillConfigured,
                    legadoFileName = legadoFileName,
                    legadoFileSize = legadoFileSize,
                    busy = busy,
                    canPreview = canPreview,
                    onSelectSource = {
                        source = it
                        prefs.setReadingImportSource(it.rawValue)
                        errorMessage = null
                    },
                    onSelectWeReadChannel = {
                        weReadChannel = it
                        prefs.setReadingImportWeReadChannel(it.rawValue)
                    },
                    onPickLegadoFile = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    onClearLegadoFile = ::cleanupFile,
                    onVerifyWeReadSession = onVerifyWeReadSession,
                    onDisconnectWeReadSession = onDisconnectWeReadSession,
                    onStartServerWeReadLogin = onStartServerWeReadLogin,
                    onPollServerWeReadLogin = onPollServerWeReadLogin,
                    onCancelServerWeReadLogin = onCancelServerWeReadLogin,
                    onStartDeviceWeReadLogin = onStartDeviceWeReadLogin,
                    onFinishDeviceWeReadLogin = onFinishDeviceWeReadLogin,
                    onCancel = onDismiss,
                    onNext = {
                        if (!canPreview) return@ArchiveImportConfigPage
                        busy = true
                        errorMessage = null
                        val chosenChannel = weReadChannel
                        val chosenSource = source
                        scopeCoroutine.launch {
                            try {
                                if (chosenSource == ReadingImportSource.LEGADO) {
                                    val file = legadoFile ?: return@launch
                                    val savedScope = ArchiveScope.fromRaw(prefs.readingImportScope())
                                    val (srvPreview, devPreview) = onPreviewLegado(file, savedScope, usingServer)
                                    previewPayload = ImportPreviewPayload(
                                        source = ReadingImportSource.LEGADO,
                                        weReadChannel = WeReadImportChannel.SKILL,
                                        serverPreview = srvPreview,
                                        devicePreview = devPreview,
                                        legadoFile = file,
                                        account = if (usingServer) connectedAccount else null,
                                    )
                                } else {
                                    val (srvPreview, catalog) = onFetchWeReadCatalog(chosenChannel, usingServer)
                                    previewPayload = ImportPreviewPayload(
                                        source = ReadingImportSource.WEREAD,
                                        weReadChannel = chosenChannel,
                                        serverPreview = srvPreview,
                                        account = if (usingServer) connectedAccount else null,
                                        deviceWeReadCatalog = catalog,
                                    )
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                errorMessage = context.resources.archiveTransferError(e, loadFailedMsg)
                            } finally {
                                busy = false
                            }
                        }
                    },
                )
            } else {
                ArchiveImportPreviewPage(
                    payload = currentPayload,
                    prefs = prefs,
                    onPreviewLegado = onPreviewLegado,
                    onImportServer = onImportServer,
                    onImportDeviceWeRead = onImportDeviceWeRead,
                    onApplyDeviceHistory = onApplyDeviceHistory,
                    onLoadCoverBytes = onLoadCoverBytes,
                    onShowConflicts = { conflictsToShow = it },
                    onBack = { previewPayload = null },
                    onCompleted = onDismiss,
                )
            }
        }
    }

    if (conflictsToShow.isNotEmpty()) {
        ArchiveImportConflictsDialog(
            conflicts = conflictsToShow,
            onDismiss = { conflictsToShow = emptyList() },
        )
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
private fun ArchiveImportConfigPage(
    source: ReadingImportSource,
    weReadChannel: WeReadImportChannel,
    usingServer: Boolean,
    skillConfigured: Boolean?,
    legadoFileName: String?,
    legadoFileSize: Long?,
    busy: Boolean,
    canPreview: Boolean,
    onSelectSource: (ReadingImportSource) -> Unit,
    onSelectWeReadChannel: (WeReadImportChannel) -> Unit,
    onPickLegadoFile: () -> Unit,
    onClearLegadoFile: () -> Unit,
    onVerifyWeReadSession: suspend (Boolean) -> WeReadSessionStatus,
    onDisconnectWeReadSession: suspend (Boolean) -> Unit,
    onStartServerWeReadLogin: suspend () -> WeReadLoginStart,
    onPollServerWeReadLogin: suspend (String) -> WeReadLoginStatus,
    onCancelServerWeReadLogin: suspend (String) -> Unit,
    onStartDeviceWeReadLogin: suspend () -> DeviceWeReadImport.QRChallenge,
    onFinishDeviceWeReadLogin: suspend (DeviceWeReadImport.QRChallenge) -> WeReadSessionStatus,
    onCancel: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val accent = ArchiveTheme.chartAccent(colors.isDark)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel, enabled = !busy) {
                Text(stringResource(R.string.action_cancel), color = colors.ink)
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.archive_import_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
            }
            TextButton(onClick = onNext, enabled = canPreview) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = accent)
                } else {
                    Text(
                        text = stringResource(R.string.archive_import_next),
                        fontWeight = FontWeight.SemiBold,
                        color = if (canPreview) accent else colors.inkTertiary,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.archive_export_source),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                BookdockGroupedCard {
                    SourceOptionRow(
                        iconRes = R.drawable.metadata_weread,
                        label = stringResource(R.string.archive_import_weread),
                        selected = source == ReadingImportSource.WEREAD,
                        clipIcon = true,
                        onClick = { onSelectSource(ReadingImportSource.WEREAD) },
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 52.dp))
                    SourceOptionRow(
                        iconRes = R.drawable.import_legado,
                        label = stringResource(R.string.archive_import_legado),
                        selected = source == ReadingImportSource.LEGADO,
                        clipIcon = false,
                        onClick = { onSelectSource(ReadingImportSource.LEGADO) },
                    )
                }
            }

            if (source == ReadingImportSource.WEREAD) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.archive_import_channel),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    BookdockSegmentedControl(
                        options = listOf(
                            stringResource(R.string.archive_import_channel_skill),
                            stringResource(R.string.archive_import_channel_web),
                        ),
                        selectedIndex = if (weReadChannel == WeReadImportChannel.SKILL) 0 else 1,
                        onSelect = { onSelectWeReadChannel(if (it == 0) WeReadImportChannel.SKILL else WeReadImportChannel.WEB) },
                    )
                }

                if (weReadChannel == WeReadImportChannel.SKILL) {
                    BookdockGroupedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            when {
                                skillConfigured == false -> {
                                    Icon(
                                        imageVector = Icons.Outlined.Warning,
                                        contentDescription = null,
                                        tint = ArchiveTheme.amberAccent(colors.isDark),
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.archive_import_skill_missing),
                                        fontSize = 13.sp,
                                        color = ArchiveTheme.amberAccent(colors.isDark),
                                    )
                                }
                                !usingServer -> {
                                    Text(
                                        text = stringResource(R.string.archive_import_skill_device_hint),
                                        fontSize = 13.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                                else -> {
                                    Text(
                                        text = stringResource(R.string.archive_import_skill_server_hint),
                                        fontSize = 13.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BookdockGroupedCard {
                            WeReadWebLoginSection(
                                usingServer = usingServer,
                                onVerifySession = onVerifyWeReadSession,
                                onDisconnectSession = onDisconnectWeReadSession,
                                onStartServerLogin = onStartServerWeReadLogin,
                                onPollServerLogin = onPollServerWeReadLogin,
                                onCancelServerLogin = onCancelServerWeReadLogin,
                                onStartDeviceLogin = onStartDeviceWeReadLogin,
                                onFinishDeviceLogin = onFinishDeviceWeReadLogin,
                            )
                        }
                        if (!usingServer) {
                            Text(
                                text = stringResource(R.string.archive_import_web_device_footer),
                                fontSize = 12.sp,
                                color = colors.inkTertiary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.archive_import_legado),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    BookdockGroupedCard {
                        if (legadoFileName != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Archive,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = legadoFileName,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (legadoFileSize != null) {
                                        Text(
                                            text = android.text.format.Formatter.formatFileSize(LocalContext.current, legadoFileSize),
                                            fontSize = 12.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                }
                                IconButton(onClick = onClearLegadoFile, enabled = !busy) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.action_clear),
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !busy, onClick = onPickLegadoFile)
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(20.dp),
                                )
                                Text(
                                    text = stringResource(R.string.archive_import_pick_legado),
                                    fontSize = 15.sp,
                                    color = accent,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceOptionRow(
    iconRes: Int,
    label: String,
    selected: Boolean,
    clipIcon: Boolean,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier
                .size(24.dp)
                .then(if (clipIcon) Modifier.clip(RoundedCornerShape(5.dp)) else Modifier),
            contentScale = ContentScale.Fit,
        )
        Text(text = label, fontSize = 15.sp, color = colors.ink, modifier = Modifier.weight(1f))
        if (selected) {
            Icon(Icons.Outlined.Check, contentDescription = null, tint = ArchiveTheme.chartAccent(colors.isDark), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun WeReadWebLoginSection(
    usingServer: Boolean,
    onVerifySession: suspend (Boolean) -> WeReadSessionStatus,
    onDisconnectSession: suspend (Boolean) -> Unit,
    onStartServerLogin: suspend () -> WeReadLoginStart,
    onPollServerLogin: suspend (String) -> WeReadLoginStatus,
    onCancelServerLogin: suspend (String) -> Unit,
    onStartDeviceLogin: suspend () -> DeviceWeReadImport.QRChallenge,
    onFinishDeviceLogin: suspend (DeviceWeReadImport.QRChallenge) -> WeReadSessionStatus,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val qrExpiredMsg = stringResource(R.string.archive_weread_qr_expired)
    val loginFailedMsg = stringResource(R.string.archive_weread_login_failed)
    val loginSavedMsg = stringResource(R.string.archive_weread_login_saved)
    val disconnectedMsg = stringResource(R.string.archive_weread_disconnected)
    val scopeCoroutine = rememberCoroutineScope()

    var checking by remember { mutableStateOf(true) }
    var sessionStatus by remember { mutableStateOf<WeReadSessionStatus?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var activeServerLoginId by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var pollJob by remember { mutableStateOf<Job?>(null) }

    val connected = sessionStatus?.isConnected == true

    LaunchedEffect(usingServer) {
        checking = true
        sessionStatus = onVerifySession(usingServer)
        checking = false
    }

    DisposableEffect(Unit) {
        onDispose {
            pollJob?.cancel()
            val pendingId = activeServerLoginId
            if (pendingId != null && usingServer) {
                scopeCoroutine.launch { runCatching { onCancelServerLogin(pendingId) } }
            }
        }
    }

    fun startQR() {
        pollJob?.cancel()
        busy = true
        statusMessage = null
        scopeCoroutine.launch {
            try {
                if (usingServer) {
                    val started = onStartServerLogin()
                    activeServerLoginId = started.id
                    qrBitmap = withContext(Dispatchers.Default) { generateQrBitmap(started.confirmUrl, 480) }
                    pollJob = scopeCoroutine.launch {
                        while (true) {
                            delay(1200L)
                            try {
                                val res = onPollServerLogin(started.id)
                                when (res.status) {
                                    "pending" -> continue
                                    "complete" -> {
                                        qrBitmap = null
                                        activeServerLoginId = null
                                        sessionStatus = res.session ?: onVerifySession(true)
                                        return@launch
                                    }
                                    "expired" -> {
                                        qrBitmap = null
                                        activeServerLoginId = null
                                        statusMessage = qrExpiredMsg
                                        return@launch
                                    }
                                    else -> {
                                        qrBitmap = null
                                        activeServerLoginId = null
                                        statusMessage = loginFailedMsg
                                        return@launch
                                    }
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                statusMessage = context.resources.archiveTransferError(e, loginFailedMsg)
                                return@launch
                            }
                        }
                    }
                } else {
                    val challenge = onStartDeviceLogin()
                    qrBitmap = withContext(Dispatchers.Default) { generateQrBitmap(challenge.confirmUrl, 480) }
                    pollJob = scopeCoroutine.launch {
                        try {
                            val status = onFinishDeviceLogin(challenge)
                            qrBitmap = null
                            sessionStatus = status
                            statusMessage = loginSavedMsg
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            qrBitmap = null
                            statusMessage = context.resources.archiveTransferError(e, loginFailedMsg)
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                statusMessage = context.resources.archiveTransferError(e, loginFailedMsg)
            } finally {
                busy = false
            }
        }
    }

    val dotColor = when {
        checking -> colors.inkTertiary
        connected -> ArchiveTheme.chartAccent(colors.isDark)
        qrBitmap != null -> ArchiveTheme.amberAccent(colors.isDark)
        else -> colors.inkTertiary
    }
    val statusText = when {
        checking -> stringResource(R.string.archive_weread_checking)
        connected -> stringResource(R.string.archive_weread_logged_in_fmt, sessionStatus?.vid.orEmpty())
        qrBitmap != null -> stringResource(R.string.archive_weread_waiting)
        else -> stringResource(R.string.archive_weread_logged_out)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape),
            )
            Text(
                text = statusText,
                fontSize = 14.sp,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            when {
                checking -> CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.inkSecondary)
                connected -> TextButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scopeCoroutine.launch {
                            try {
                                onDisconnectSession(usingServer)
                                sessionStatus = WeReadSessionStatus(false, valid = false)
                                statusMessage = disconnectedMsg
                            } catch (e: Exception) {
                                statusMessage = context.resources.archiveTransferError(e, loginFailedMsg)
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.archive_weread_logout), color = colors.ink) }
                qrBitmap == null -> TextButton(enabled = !busy, onClick = ::startQR) {
                    Text(stringResource(R.string.archive_weread_login), fontWeight = FontWeight.Medium, color = ArchiveTheme.chartAccent(colors.isDark))
                }
            }
        }

        qrBitmap?.let { bmp ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(144.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.archive_weread_login),
                        modifier = Modifier.size(132.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.archive_weread_qr_hint),
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .border(0.5.dp, colors.hairline, RoundedCornerShape(8.dp))
                            .clickable {
                                scopeCoroutine.launch {
                                    val file = withContext(Dispatchers.IO) {
                                        val dir = File(context.cacheDir, "qr-share").apply { mkdirs() }
                                        val out = File(dir, "weread-login-qr.png")
                                        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                        out
                                    }
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, null))
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = null, tint = colors.ink, modifier = Modifier.size(14.dp))
                        Text(stringResource(R.string.archive_weread_share_qr), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .border(0.5.dp, colors.hairline, RoundedCornerShape(8.dp))
                            .clickable(enabled = !busy, onClick = ::startQR)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, tint = colors.ink, modifier = Modifier.size(14.dp))
                        Text(stringResource(R.string.archive_weread_regen_qr), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                    }
                }
            }
        }

        statusMessage?.let { msg ->
            Text(text = msg, fontSize = 12.sp, color = colors.inkSecondary)
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap {
    val hints = mapOf(EncodeHintType.MARGIN to 1)
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[offset + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    }
}

@Composable
private fun ArchiveImportPreviewPage(
    payload: ImportPreviewPayload,
    prefs: DevicePreferences,
    onPreviewLegado: suspend (File, ArchiveScope, Boolean) -> Pair<ArchiveImportPreview?, DeviceHistoryImport.Preview?>,
    onImportServer: suspend (
        ReadingImportSource,
        WeReadImportChannel,
        ArchiveScope,
        String?,
        File?,
        List<String>,
        ServerAccount,
    ) -> Pair<ArchiveImportPreview?, ReadingImportResult>,
    onImportDeviceWeRead: suspend (DeviceWeReadImport.Catalog, ArchiveScope, List<String>) -> DeviceWeReadImport.ImportResult,
    onApplyDeviceHistory: suspend (DeviceHistoryImport.Preview, Set<String>, ArchiveScope) -> Int,
    onLoadCoverBytes: suspend (String) -> ByteArray?,
    onShowConflicts: (List<ReadingImportConflict>) -> Unit,
    onBack: () -> Unit,
    onCompleted: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val resources = androidx.compose.ui.platform.LocalResources.current
    val loadFailedMsg = stringResource(R.string.archive_load_failed)
    val isEnglish = LocalConfiguration.current.locales.get(0)?.language == "en"
    val scopeCoroutine = rememberCoroutineScope()

    val sortChannel = if (payload.source == ReadingImportSource.LEGADO) "legado" else payload.weReadChannel.rawValue
    val initialSort = remember(sortChannel) { prefs.readingImportSort(sortChannel) }

    var scope by remember { mutableStateOf(ArchiveScope.fromRaw(prefs.readingImportScope())) }
    var serverPreview by remember(payload) { mutableStateOf(payload.serverPreview) }
    var locallyImportedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedKeys by remember(payload) {
        mutableStateOf(payload.devicePreview?.entries?.map { it.id }?.toSet() ?: emptySet())
    }
    var filter by remember { mutableStateOf(ImportBookFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var sortField by remember { mutableStateOf(ArchiveImportSortField.fromRaw(initialSort.first)) }
    var sortAscending by remember { mutableStateOf(initialSort.second) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val isServerMode = payload.serverPreview != null
    val showScopeControl = payload.source == ReadingImportSource.LEGADO ||
        (payload.source == ReadingImportSource.WEREAD && payload.weReadChannel == WeReadImportChannel.WEB)
    val activeScope = if (payload.source == ReadingImportSource.WEREAD && payload.weReadChannel == WeReadImportChannel.SKILL) {
        ArchiveScope.ALL
    } else scope

    fun effectiveStatus(item: ArchiveImportBook): String =
        if (item.bookKey in locallyImportedKeys && item.status != "mounted") "imported" else item.status

    val filteredServerItems = remember(serverPreview, locallyImportedKeys, filter, searchQuery, sortField, sortAscending) {
        val q = searchQuery.trim().lowercase()
        val base = serverPreview?.items.orEmpty().filter { item ->
            val st = effectiveStatus(item)
            val passFilter = when (filter) {
                ImportBookFilter.ALL -> true
                ImportBookFilter.NEW -> st == "new"
                ImportBookFilter.IMPORTED -> st == "imported" || st == "mounted"
                ImportBookFilter.MOUNTED -> st == "mounted"
            }
            passFilter && (q.isEmpty() || item.title.lowercase().contains(q) || item.author?.lowercase()?.contains(q) == true)
        }
        val cmp = Comparator<ArchiveImportBook> { a, b ->
            val raw = when (sortField) {
                ArchiveImportSortField.TITLE -> a.title.compareTo(b.title, ignoreCase = true)
                ArchiveImportSortField.LAST_READ_AT -> compareNullableLong(a.lastReadAt, b.lastReadAt, sortAscending)
                ArchiveImportSortField.LAST_NOTE_AT -> compareNullableLong(a.lastNoteAt, b.lastNoteAt, sortAscending)
                ArchiveImportSortField.NOTE_COUNT -> (a.notes + a.reviews).compareTo(b.notes + b.reviews)
            }
            val ordered = if (sortAscending) raw else -raw
            if (ordered != 0) ordered else a.title.compareTo(b.title, ignoreCase = true)
        }
        base.sortedWith(cmp)
    }

    val filteredDeviceEntries = remember(payload.devicePreview, searchQuery, sortField, sortAscending) {
        val q = searchQuery.trim().lowercase()
        val base = payload.devicePreview?.entries.orEmpty().filter { entry ->
            q.isEmpty() || entry.title.lowercase().contains(q) || entry.author?.lowercase()?.contains(q) == true
        }
        val cmp = Comparator<DeviceHistoryImport.Entry> { a, b ->
            val raw = when (sortField) {
                ArchiveImportSortField.TITLE -> a.title.compareTo(b.title, ignoreCase = true)
                ArchiveImportSortField.LAST_READ_AT, ArchiveImportSortField.LAST_NOTE_AT ->
                    compareNullableLong(a.lastActivityAt, b.lastActivityAt, sortAscending)
                ArchiveImportSortField.NOTE_COUNT -> a.marks.size.compareTo(b.marks.size)
            }
            if (sortAscending) raw else -raw
        }
        base.sortedWith(cmp)
    }

    val selectableVisibleKeys = if (isServerMode) {
        filteredServerItems.filter { it.selectable }.map { it.bookKey }
    } else {
        filteredDeviceEntries.map { it.id }
    }
    val allPicked = selectableVisibleKeys.isNotEmpty() && selectableVisibleKeys.all { it in selectedKeys }

    fun importBooks(keys: List<String>) {
        if (keys.isEmpty() || busy) return
        busy = true
        errorMessage = null
        scopeCoroutine.launch {
            try {
                if (payload.account != null) {
                    if (payload.source == ReadingImportSource.LEGADO && serverPreview?.scope != activeScope) {
                        errorMessage = loadFailedMsg
                        return@launch
                    }
                    val (refreshed, result) = onImportServer(
                        payload.source,
                        payload.weReadChannel,
                        activeScope,
                        serverPreview?.previewId,
                        payload.legadoFile,
                        keys,
                        payload.account,
                    )
                    if (refreshed != null) serverPreview = refreshed
                    locallyImportedKeys = locallyImportedKeys + keys
                    selectedKeys = selectedKeys - keys.toSet()
                    if (result.conflicts.isNotEmpty()) {
                        onShowConflicts(result.conflicts)
                    }
                } else if (payload.deviceWeReadCatalog != null) {
                    val res = onImportDeviceWeRead(payload.deviceWeReadCatalog, activeScope, keys)
                    locallyImportedKeys = locallyImportedKeys + res.imported
                    selectedKeys = selectedKeys - res.imported
                    val notices = buildList {
                        val firstFailure = keys.firstNotNullOfOrNull { res.failures[it] }
                        if (firstFailure != null) {
                            add(resources.getString(R.string.archive_import_partial_fail_fmt, res.failures.size))
                            add(resources.archiveTransferError(firstFailure, loadFailedMsg))
                        }
                        if (res.emptyCount > 0) {
                            add(resources.getString(R.string.archive_import_empty_count_fmt, res.emptyCount))
                        }
                    }
                    if (notices.isNotEmpty()) errorMessage = notices.joinToString("\n")
                } else if (payload.devicePreview != null) {
                    onApplyDeviceHistory(payload.devicePreview, keys.toSet(), scope)
                    onCompleted()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                errorMessage = resources.archiveTransferError(e, loadFailedMsg)
            } finally {
                busy = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, enabled = !busy) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.action_back), tint = colors.ink)
            }
            Text(
                text = stringResource(
                    if (payload.source == ReadingImportSource.WEREAD) R.string.archive_import_preview_weread
                    else R.string.archive_import_preview_legado,
                ),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box {
                IconButton(onClick = { sortMenuExpanded = true }) {
                    Icon(Icons.Outlined.SwapVert, contentDescription = null, tint = colors.ink)
                }
                BookdockPopupMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                    listOf(
                        ArchiveImportSortField.LAST_READ_AT to R.string.archive_import_sort_read,
                        ArchiveImportSortField.LAST_NOTE_AT to R.string.archive_import_sort_note,
                        ArchiveImportSortField.NOTE_COUNT to R.string.archive_import_sort_count,
                        ArchiveImportSortField.TITLE to R.string.archive_import_sort_title,
                    ).forEach { (field, res) ->
                        val active = sortField == field
                        val arrow = if (active) (if (sortAscending) " ↑" else " ↓") else ""
                        BookdockMenuItem(
                            text = stringResource(res) + arrow,
                            onClick = {
                                if (sortField == field) sortAscending = !sortAscending
                                else {
                                    sortField = field
                                    sortAscending = (field == ArchiveImportSortField.TITLE)
                                }
                                prefs.setReadingImportSort(sortChannel, sortField.rawValue, sortAscending)
                                sortMenuExpanded = false
                            },
                        )
                    }
                }
            }
            TextButton(
                enabled = selectableVisibleKeys.isNotEmpty() && !busy,
                onClick = {
                    selectedKeys = if (allPicked) selectedKeys - selectableVisibleKeys.toSet()
                    else selectedKeys + selectableVisibleKeys
                },
            ) {
                Text(
                    text = stringResource(if (allPicked) R.string.archive_import_deselect_all else R.string.archive_import_select_all),
                    color = colors.ink,
                    fontSize = 13.sp,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showScopeControl) {
                BookdockSegmentedControl(
                    options = listOf(
                        stringResource(R.string.archive_export_scope_all),
                        stringResource(R.string.archive_import_scope_time),
                        stringResource(R.string.archive_import_scope_notes),
                    ),
                    selectedIndex = scope.ordinal,
                    onSelect = { idx ->
                        val nextScope = ArchiveScope.entries[idx]
                        if (busy || nextScope == scope) return@BookdockSegmentedControl
                        if (isServerMode && payload.source == ReadingImportSource.LEGADO && payload.legadoFile != null) {
                            busy = true
                            scopeCoroutine.launch {
                                try {
                                    val (srv, _) = onPreviewLegado(payload.legadoFile, nextScope, true)
                                    check(srv != null && srv.scope == nextScope && !srv.previewId.isNullOrBlank())
                                    serverPreview = srv
                                    selectedKeys = emptySet()
                                    scope = nextScope
                                    prefs.setReadingImportScope(nextScope.rawValue)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    errorMessage = loadFailedMsg
                                } finally {
                                    busy = false
                                }
                            }
                        } else {
                            scope = nextScope
                            prefs.setReadingImportScope(nextScope.rawValue)
                        }
                    },
                )
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.archive_import_search_hint), fontSize = 14.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
            )

            if (isServerMode) {
                val allItems = serverPreview?.items.orEmpty()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        ImportBookFilter.ALL to R.string.archive_import_filter_all,
                        ImportBookFilter.NEW to R.string.archive_import_filter_new,
                        ImportBookFilter.IMPORTED to R.string.archive_import_filter_imported,
                        ImportBookFilter.MOUNTED to R.string.archive_import_filter_mounted,
                    ).forEach { (opt, labelRes) ->
                        val count = allItems.count { item ->
                            val st = effectiveStatus(item)
                            when (opt) {
                                ImportBookFilter.ALL -> true
                                ImportBookFilter.NEW -> st == "new"
                                ImportBookFilter.IMPORTED -> st == "imported" || st == "mounted"
                                ImportBookFilter.MOUNTED -> st == "mounted"
                            }
                        }
                        val selected = filter == opt
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) colors.ink else colors.surfaceMuted)
                                .clickable { filter = opt }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "${stringResource(labelRes)} $count",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (selected) colors.groupedCanvas else colors.ink,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (isServerMode) {
                if (filteredServerItems.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.archive_import_empty), color = colors.inkSecondary, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(filteredServerItems, key = { it.bookKey }) { item ->
                            val isSelected = item.bookKey in selectedKeys
                            val st = effectiveStatus(item)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (item.selectable) 1f else 0.45f)
                                    .clickable(enabled = item.selectable && !busy) {
                                        selectedKeys = if (isSelected) selectedKeys - item.bookKey else selectedKeys + item.bookKey
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (isSelected) ArchiveTheme.chartAccent(colors.isDark) else colors.inkTertiary,
                                    modifier = Modifier.size(22.dp),
                                )
                                ImportCoverThumb(coverUrl = item.coverUrl, onLoadCoverBytes = onLoadCoverBytes)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = item.title,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (!item.author.isNullOrBlank()) {
                                        Text(
                                            text = item.author,
                                            fontSize = 12.sp,
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                val actionLabel = when {
                                    !item.selectable && st == "mounted" -> R.string.archive_import_action_mounted
                                    st == "new" -> R.string.archive_import_action_import
                                    else -> R.string.archive_import_action_update
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceMuted)
                                        .clickable(enabled = item.selectable && !busy) { importBooks(listOf(item.bookKey)) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(stringResource(actionLabel), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                                }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 84.dp))
                        }
                    }
                }
            } else {
                if (filteredDeviceEntries.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.archive_import_empty), color = colors.inkSecondary, fontSize = 14.sp)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(filteredDeviceEntries, key = { it.id }) { entry ->
                            val isSelected = entry.id in selectedKeys
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !busy) {
                                        selectedKeys = if (isSelected) selectedKeys - entry.id else selectedKeys + entry.id
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (isSelected) colors.ink else colors.inkTertiary,
                                    modifier = Modifier.size(22.dp),
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = entry.title,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val parts = buildList {
                                        entry.author?.takeIf { it.isNotBlank() }?.let(::add)
                                        if (entry.marks.isNotEmpty()) add(stringResource(R.string.archive_import_notes_fmt, entry.marks.size))
                                        if (entry.durationSeconds > 0) add(formatArchiveDuration(entry.durationSeconds, isEnglish))
                                    }
                                    if (parts.isNotEmpty()) {
                                        Text(
                                            text = parts.joinToString(" · "),
                                            fontSize = 12.sp,
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 50.dp))
                        }
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val summary = if (selectedKeys.isEmpty()) "" else {
                if (isServerMode) {
                    val picked = serverPreview?.items.orEmpty().filter { it.bookKey in selectedKeys }
                    val notes = picked.sumOf { it.notes }
                    val reviews = picked.sumOf { it.reviews }
                    val durations = picked.sumOf { it.durationFacts }
                    buildList {
                        add(stringResource(R.string.archive_import_selected_fmt, picked.size))
                        if (activeScope != ArchiveScope.TIME && notes > 0) add(stringResource(R.string.archive_import_notes_fmt, notes))
                        if (activeScope != ArchiveScope.TIME && reviews > 0) add(stringResource(R.string.archive_import_reviews_fmt, reviews))
                        if (activeScope != ArchiveScope.NOTES && durations > 0) add(stringResource(R.string.archive_import_durations_fmt, durations))
                    }.joinToString(" · ")
                } else {
                    stringResource(R.string.archive_import_selected_fmt, selectedKeys.size)
                }
            }
            Text(
                text = summary,
                fontSize = 12.sp,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val enabled = selectedKeys.isNotEmpty() && !busy
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (enabled) ArchiveTheme.chartAccent(colors.isDark) else colors.surfaceMuted)
                    .clickable(enabled = enabled) { importBooks(selectedKeys.toList()) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                }
                Text(
                    text = stringResource(R.string.archive_import_start),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (enabled) Color.White else colors.inkTertiary,
                )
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
private fun ImportCoverThumb(
    coverUrl: String?,
    onLoadCoverBytes: suspend (String) -> ByteArray?,
) {
    val colors = BookdockTheme.colors
    var bytes by remember(coverUrl) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(coverUrl) {
        bytes = if (!coverUrl.isNullOrBlank()) onLoadCoverBytes(coverUrl) else null
    }
    Box(
        modifier = Modifier
            .size(width = 30.dp, height = 42.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(colors.surfaceMuted)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (bytes != null) {
            AsyncImage(
                model = bytes,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 30.dp, height = 42.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveImportConflictsDialog(
    conflicts: List<ReadingImportConflict>,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    BookdockSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.archive_import_conflicts_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.archive_import_conflicts_ok), fontWeight = FontWeight.SemiBold, color = ArchiveTheme.chartAccent(colors.isDark))
                }
            }
            Text(
                text = stringResource(R.string.archive_import_conflicts_header),
                fontSize = 13.sp,
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(conflicts, key = { it.key }) { c ->
                    BookdockGroupedCard {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!c.chapter.isNullOrBlank()) {
                                Text(c.chapter, fontSize = 11.sp, color = colors.inkTertiary)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(R.string.archive_import_conflict_local), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                                Text(c.localText, fontSize = 12.sp, color = colors.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(R.string.archive_import_conflict_incoming), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
                                Text(c.incomingText, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun compareNullableLong(lhs: Long?, rhs: Long?, ascending: Boolean): Int = when {
    lhs == null && rhs == null -> 0
    lhs == null -> if (ascending) 1 else -1
    rhs == null -> if (ascending) -1 else 1
    else -> lhs.compareTo(rhs)
}
