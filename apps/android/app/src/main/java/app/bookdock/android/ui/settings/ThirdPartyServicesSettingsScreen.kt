package app.bookdock.android.ui.settings

import app.bookdock.android.ui.components.BookdockDelayedLoading
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceMetadataCredentials
import app.bookdock.android.data.device.DevicePersonalMetadataStore
import app.bookdock.android.model.MetadataLookupConfiguration
import app.bookdock.android.model.PersonalMetadataSource
import app.bookdock.android.model.PersonalSourceConfiguration
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwipeAction
import app.bookdock.android.ui.components.BookdockSwipeActionRow
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.theme.BookdockTheme
import coil3.compose.AsyncImage
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ThirdPartyServiceDescriptor(
    val id: String,
    val title: String,
    val iconRes: Int,
    val helpUrl: String,
    val compactPaddingDp: Int,
)

/**
 * Mirrors iOS `ThirdPartyServicesSettingsView.swift`, `ServiceAPIKeySheet`,
 * and `MetadataVariablesSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThirdPartyServicesSettingsScreen(
    connectedAccount: ServerAccount?,
    cachedConfig: MetadataLookupConfiguration?,
    cachedAccountSources: List<PersonalMetadataSource>?,
    deviceSourcesProvider: () -> List<PersonalMetadataSource>,
    deviceSourceIcon: (String) -> ByteArray?,
    serverSourceIconCached: (String) -> ByteArray?,
    onLoadServerSourceIcon: suspend (String, Boolean) -> ByteArray?,
    hasDeviceKey: (String) -> Boolean,
    deviceMaskedKey: (String) -> String?,
    usesDeviceKey: (String) -> Boolean,
    usesDeviceSource: (String, List<PersonalMetadataSource>) -> Boolean,
    previewProviders: List<String>?,
    previewSources: List<String>?,
    onLoadConfig: suspend (Boolean) -> MetadataLookupConfiguration,
    onLoadSources: suspend (Boolean) -> List<PersonalMetadataSource>,
    onTestConnection: suspend (provider: String, usesServer: Boolean, key: String?) -> Boolean,
    onSaveApiKey: suspend (provider: String, usesServer: Boolean, key: String?) -> MetadataLookupConfiguration?,
    onTransferKeyToServer: suspend (provider: String) -> MetadataLookupConfiguration?,
    onPreferAccountSource: (String) -> Unit,
    onPreferDeviceSource: (String) -> Unit,
    onInstallGitHub: suspend (String) -> PersonalMetadataSource,
    onInstallZip: suspend (ByteArray, String) -> PersonalMetadataSource,
    onTransferSourceToServer: suspend (PersonalMetadataSource) -> Unit,
    onRemoveSource: suspend (PersonalMetadataSource, Boolean) -> Unit,
    onLoadSourceVariables: suspend (PersonalMetadataSource, Boolean) -> PersonalSourceConfiguration,
    onSaveSourceVariables: suspend (PersonalMetadataSource, Boolean, Map<String, String>, Set<String>) -> Unit,
    formatError: (Throwable) -> String,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    val scope = rememberCoroutineScope()
    val wereadTitle = stringResource(R.string.metadata_source_weread)
    val invalidGithubMsg = stringResource(R.string.third_party_install_github_invalid)
    val zipTooLargeMsg = stringResource(R.string.metadata_err_too_large)
    val removeLabel = stringResource(R.string.third_party_remove)

    val services = remember(wereadTitle) {
        listOf(
            ThirdPartyServiceDescriptor(
                id = DeviceMetadataCredentials.PROVIDER_WEREAD,
                title = wereadTitle,
                iconRes = R.drawable.metadata_weread,
                helpUrl = "https://weread.qq.com/r/weread-skills",
                compactPaddingDp = 4,
            ),
            ThirdPartyServiceDescriptor(
                id = DeviceMetadataCredentials.PROVIDER_GOOGLE_BOOKS,
                title = "Google Books",
                iconRes = R.drawable.metadata_googlebooks,
                helpUrl = "https://developers.google.com/books/docs/v1/using#APIKey",
                compactPaddingDp = 5,
            ),
        )
    }

    val usesServer = connectedAccount != null
    var configError by remember(connectedAccount) { mutableStateOf<String?>(null) }
    var providerLabels by remember(connectedAccount) { mutableStateOf(previewProviders) }
    var sourceLabels by remember(connectedAccount) { mutableStateOf(previewSources) }
    var config by remember(connectedAccount) { mutableStateOf(cachedConfig) }
    var accountSources by remember(connectedAccount) { mutableStateOf(cachedAccountSources.orEmpty()) }
    var sourcesLoaded by remember(connectedAccount) { mutableStateOf(cachedAccountSources != null) }
    var sourcesLoadError by remember(connectedAccount) { mutableStateOf<String?>(null) }
    var deviceSources by remember { mutableStateOf(deviceSourcesProvider()) }
    val sourceIcons = remember(connectedAccount) { mutableStateMapOf<String, ByteArray>() }
    var localRevision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }

    var showAddMenu by remember { mutableStateOf(false) }
    var showGitHubDialog by remember { mutableStateOf(false) }
    var githubUrlText by remember { mutableStateOf("") }

    var editingService by remember { mutableStateOf<ThirdPartyServiceDescriptor?>(null) }
    var editingVariables by remember { mutableStateOf<PersonalMetadataSource?>(null) }
    var transferringService by remember { mutableStateOf<ThirdPartyServiceDescriptor?>(null) }
    var publishingSource by remember { mutableStateOf<PersonalMetadataSource?>(null) }
    var deletingSource by remember { mutableStateOf<PersonalMetadataSource?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun editsAccountKey(providerId: String): Boolean = usesServer && !usesDeviceKey(providerId)

    fun isAccountConfigured(providerId: String): Boolean {
        val c = config
        return when (providerId) {
            DeviceMetadataCredentials.PROVIDER_WEREAD -> c?.weread == true
            DeviceMetadataCredentials.PROVIDER_GOOGLE_BOOKS -> c?.googlebooks == true
            else -> false
        }
    }

    fun accountMaskedKey(providerId: String): String? {
        val c = config
        return when (providerId) {
            DeviceMetadataCredentials.PROVIDER_WEREAD -> c?.keys?.weread
            DeviceMetadataCredentials.PROVIDER_GOOGLE_BOOKS -> c?.keys?.googlebooks
            else -> null
        }
    }

    fun isDeviceSource(sourceId: String): Boolean =
        deviceSources.any { it.sourceId == sourceId } && usesDeviceSource(sourceId, accountSources)

    val resolvedSources = remember(deviceSources, accountSources, localRevision, connectedAccount) {
        val activeDevice = deviceSources.filter { usesDeviceSource(it.sourceId, accountSources) }
        val deviceIds = activeDevice.mapTo(mutableSetOf()) { it.sourceId }
        activeDevice + accountSources.filter { it.sourceId !in deviceIds }
    }

    val hasResolvedSources = !usesServer || sourcesLoaded || sourceLabels != null

    suspend fun loadData(force: Boolean, userInitiated: Boolean) {
        if (!usesServer || loading) return
        loading = true
        if (userInitiated) refreshing = true
        try {
            kotlinx.coroutines.coroutineScope {
                launch {
                    try {
                        config = onLoadConfig(force)
                        configError = null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is app.bookdock.android.data.server.ServerException && (e.deniesAccess || e.isPermissionOrMissing)) {
                            config = null
                            providerLabels = null
                        }
                        configError = formatError(e)
                        if (userInitiated) errorMessage = configError
                    }
                }
                try {
                    val nextSources = onLoadSources(force)
                    accountSources = nextSources
                    sourcesLoaded = true
                    sourcesLoadError = null
                    nextSources.filter { it.hasIcon }.forEach { src ->
                        serverSourceIconCached(src.sourceId)?.let { sourceIcons[src.sourceId] = it }
                        scope.launch {
                            runCatching { onLoadServerSourceIcon(src.sourceId, force) }
                                .getOrNull()?.let { bytes -> sourceIcons[src.sourceId] = bytes }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is app.bookdock.android.data.server.ServerException && (e.deniesAccess || e.isPermissionOrMissing)) {
                        accountSources = emptyList()
                        sourceIcons.clear()
                        sourcesLoaded = false
                        sourceLabels = null
                    }
                    sourcesLoadError = formatError(e)
                    if (userInitiated) errorMessage = sourcesLoadError
                }
            }
        } finally {
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(connectedAccount) {
        editingService = null
        editingVariables = null
        deviceSources = deviceSourcesProvider()
        if (usesServer) {
            loadData(force = false, userInitiated = false)
        }
    }

    val zipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            installing = true
            try {
                val (bytes, name) = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Cannot read selected file")
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    stream.use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > 20_000_000) throw IllegalArgumentException(zipTooLargeMsg)
                            out.write(buf, 0, n)
                        }
                    }
                    out.toByteArray() to (uri.lastPathSegment?.substringAfterLast('/') ?: "source.zip")
                }
                val installed = onInstallZip(bytes, name)
                if (usesServer) {
                    accountSources = accountSources.filterNot { it.sourceId == installed.sourceId } + installed
                    sourcesLoaded = true
                    if (installed.hasIcon) {
                        runCatching { onLoadServerSourceIcon(installed.sourceId, true) }
                            .getOrNull()?.let { sourceIcons[installed.sourceId] = it }
                    }
                } else {
                    deviceSources = deviceSourcesProvider()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errorMessage = if (e.message == zipTooLargeMsg) zipTooLargeMsg else formatError(e)
            } finally {
                installing = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        // Inline top bar matching iOS navigationTitle("三方服务") + trailing "+" Menu
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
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
                text = stringResource(R.string.third_party_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.align(Alignment.Center),
            )

            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !installing, role = Role.Button) { showAddMenu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    if (installing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.ink,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.third_party_add_source),
                            tint = colors.ink,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                BookdockPopupMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                    BookdockMenuItem(
                        text = stringResource(R.string.third_party_install_github),
                        leadingIcon = { Icon(Icons.Outlined.Link, null, Modifier.size(18.dp), tint = colors.ink) },
                        onClick = {
                            showAddMenu = false
                            githubUrlText = ""
                            showGitHubDialog = true
                        },
                    )
                    BookdockMenuItem(
                        text = stringResource(R.string.third_party_install_zip),
                        leadingIcon = { Icon(Icons.Outlined.Archive, null, Modifier.size(18.dp), tint = colors.ink) },
                        onClick = {
                            showAddMenu = false
                            zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        },
                    )
                }
            }
        }

        val bodyContent: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // Section 1: API Keys
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.third_party_api_keys),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    BookdockGroupedCard {
                        services.forEachIndexed { index, service ->
                            val isAccount = editsAccountKey(service.id)
                            val configured = if (isAccount) isAccountConfigured(service.id) else hasDeviceKey(service.id)
                            val statusText = when {
                                isAccount && config == null && providerLabels != null ->
                                    stringResource(if (service.id in providerLabels.orEmpty()) R.string.third_party_configured else R.string.third_party_not_configured)
                                isAccount && config == null && configError != null -> stringResource(R.string.review_load_failed)
                                isAccount && config == null ->
                                    stringResource(R.string.third_party_loading)
                                configured -> stringResource(R.string.third_party_configured)
                                else -> stringResource(R.string.third_party_not_configured)
                            }
                            var rowMenuExpanded by remember { mutableStateOf(false) }
                            val canTransfer = connectedAccount != null && !isAccount
                            val anchorKey = "tp-service:${service.id}"
                            val rowBounds = remember { ContextMenuAnchorBounds() }
                            val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                            val serviceRowBody: @Composable () -> Unit = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 54.dp)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(colors.ink.copy(alpha = 0.06f))
                                            .border(0.5.dp, colors.ink.copy(alpha = 0.08f), RoundedCornerShape(7.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Image(
                                            painter = painterResource(service.iconRes),
                                            contentDescription = null,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(service.compactPaddingDp.dp),
                                        )
                                    }
                                    Text(
                                        text = service.title,
                                        fontSize = 16.sp,
                                        color = colors.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = statusText,
                                        fontSize = 14.sp,
                                        color = colors.inkSecondary,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.inkTertiary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isLifted) 0f else 1f)
                                    .contextMenuAnchor(rowBounds)
                                    .combinedClickable(
                                        role = Role.Button,
                                        onClick = { editingService = service },
                                        onLongClick = if (canTransfer) {
                                            {
                                                if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    val label = if (isAccountConfigured(service.id)) {
                                                        R.string.third_party_use_account_key
                                                    } else {
                                                        R.string.third_party_upload_to_server
                                                    }
                                                    contextMenu.show(
                                                        BookdockContextMenuRequest(
                                                            anchorKey = anchorKey,
                                                            anchorBounds = rowBounds.rect,
                                                            previewScale = 1.03f,
                                                            previewShadowShape = RoundedCornerShape(11.dp),
                                                            preview = {
                                                                Box(Modifier.background(colors.surface, RoundedCornerShape(11.dp))) {
                                                                    serviceRowBody()
                                                                }
                                                            },
                                                            menuContent = { _, runAfterDismiss ->
                                                                BookdockMenuItem(
                                                                    text = stringResource(label),
                                                                    onClick = {
                                                                        runAfterDismiss { transferringService = service }
                                                                    },
                                                                )
                                                            },
                                                        ),
                                                    )
                                                } else {
                                                    rowMenuExpanded = true
                                                }
                                            }
                                        } else null,
                                    ),
                            ) {
                                serviceRowBody()
                                if (canTransfer) {
                                    BookdockPopupMenu(
                                        expanded = rowMenuExpanded,
                                        onDismissRequest = { rowMenuExpanded = false },
                                    ) {
                                        val label = if (isAccountConfigured(service.id)) {
                                            R.string.third_party_use_account_key
                                        } else {
                                            R.string.third_party_upload_to_server
                                        }
                                        BookdockMenuItem(
                                            text = stringResource(label),
                                            onClick = {
                                                rowMenuExpanded = false
                                                transferringService = service
                                            },
                                        )
                                    }
                                }
                            }
                            if (index < services.lastIndex) {
                                BookdockInsetDivider(startIndent = 58.dp)
                            }
                        }
                    }
                    if (!usesServer) {
                        Text(
                            text = stringResource(R.string.third_party_device_key_footer),
                            fontSize = 12.5.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                }

                // Section 2: Personal Metadata Sources
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.third_party_sources),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    BookdockGroupedCard {
                        if (!sourcesLoaded) SettingsPreviewRows(sourceLabels.orEmpty())
                        when {
                            !hasResolvedSources && sourcesLoadError == null && deviceSources.isEmpty() -> {
                                BookdockDelayedLoading {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 24.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                }
                            }
                            hasResolvedSources && (sourcesLoaded || sourceLabels.isNullOrEmpty()) && resolvedSources.isEmpty() && sourcesLoadError == null -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Extension,
                                        contentDescription = null,
                                        tint = colors.inkTertiary,
                                        modifier = Modifier.size(30.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.third_party_no_sources),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.ink,
                                    )
                                    Text(
                                        text = stringResource(R.string.third_party_no_sources_desc),
                                        fontSize = 13.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }
                            else -> {
                                resolvedSources.forEachIndexed { index, source ->
                                    val deviceOwned = isDeviceSource(source.sourceId)
                                    val iconBytes = if (deviceOwned) {
                                        remember(source.sourceId, localRevision) { deviceSourceIcon(source.sourceId) }
                                    } else {
                                        sourceIcons[source.sourceId] ?: serverSourceIconCached(source.sourceId)
                                    }
                                    var rowMenuExpanded by remember { mutableStateOf(false) }
                                    val anchorKey = "tp-source:${source.sourceId}:$deviceOwned"
                                    val rowBounds = remember { ContextMenuAnchorBounds() }
                                    val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                                    val sourceRowBody: @Composable () -> Unit = {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 58.dp)
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(RoundedCornerShape(7.dp))
                                                    .background(colors.ink.copy(alpha = 0.06f))
                                                    .border(0.5.dp, colors.ink.copy(alpha = 0.08f), RoundedCornerShape(7.dp)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (iconBytes != null) {
                                                    AsyncImage(
                                                        model = iconBytes,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Extension,
                                                        contentDescription = null,
                                                        tint = colors.inkSecondary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                }
                                            }
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Text(
                                                        text = source.name,
                                                        fontSize = 15.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = colors.ink,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Text(
                                                        text = "v${source.version}",
                                                        fontSize = 12.sp,
                                                        color = colors.inkSecondary,
                                                    )
                                                }
                                                source.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                                    Text(
                                                        text = desc,
                                                        fontSize = 12.5.sp,
                                                        color = colors.inkSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    BookdockSwipeActionRow(
                                        trailingAction = BookdockSwipeAction(
                                            label = removeLabel,
                                            background = Color(0xFFFF3B30),
                                            icon = Icons.Outlined.DeleteOutline,
                                            onClick = { deletingSource = source },
                                        ),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(colors.surface)
                                                .alpha(if (isLifted) 0f else 1f)
                                                .contextMenuAnchor(rowBounds)
                                                .combinedClickable(
                                                    onClick = {
                                                        if (!source.variables.isNullOrEmpty()) {
                                                            editingVariables = source
                                                        }
                                                    },
                                                    onLongClick = {
                                                        if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            contextMenu.show(
                                                                BookdockContextMenuRequest(
                                                                    anchorKey = anchorKey,
                                                                    anchorBounds = rowBounds.rect,
                                                                    previewScale = 1.03f,
                                                                    previewShadowShape = RoundedCornerShape(11.dp),
                                                                    preview = {
                                                                        Box(Modifier.background(colors.surface, RoundedCornerShape(11.dp))) {
                                                                            sourceRowBody()
                                                                        }
                                                                    },
                                                                    menuContent = { _, runAfterDismiss ->
                                                                        if (!source.variables.isNullOrEmpty()) {
                                                                            BookdockMenuItem(
                                                                                text = stringResource(R.string.third_party_configure),
                                                                                leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp), tint = colors.ink) },
                                                                                onClick = { runAfterDismiss { editingVariables = source } },
                                                                            )
                                                                        }
                                                                        if (deviceOwned && connectedAccount != null) {
                                                                            val hasRemote = accountSources.any {
                                                                                it.sourceId == source.sourceId &&
                                                                                    it.originRef?.startsWith("device-transfer:") != true
                                                                            }
                                                                            if (hasRemote) {
                                                                                BookdockMenuItem(
                                                                                    text = stringResource(R.string.third_party_use_account_source),
                                                                                    onClick = {
                                                                                        runAfterDismiss {
                                                                                            onPreferAccountSource(source.sourceId)
                                                                                            localRevision += 1
                                                                                        }
                                                                                    },
                                                                                )
                                                                            } else {
                                                                                BookdockMenuItem(
                                                                                    text = stringResource(R.string.third_party_upload_to_server),
                                                                                    leadingIcon = { Icon(Icons.Outlined.CloudUpload, null, Modifier.size(18.dp), tint = colors.ink) },
                                                                                    onClick = { runAfterDismiss { publishingSource = source } },
                                                                                )
                                                                            }
                                                                        } else if (connectedAccount != null && deviceSources.any { it.sourceId == source.sourceId }) {
                                                                            BookdockMenuItem(
                                                                                text = stringResource(R.string.third_party_use_device_source),
                                                                                onClick = {
                                                                                    runAfterDismiss {
                                                                                        onPreferDeviceSource(source.sourceId)
                                                                                        localRevision += 1
                                                                                    }
                                                                                },
                                                                            )
                                                                        }
                                                                        BookdockMenuDivider()
                                                                        BookdockMenuItem(
                                                                            text = removeLabel,
                                                                            destructive = true,
                                                                            leadingIcon = {
                                                                                Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(18.dp), tint = Color(0xFFFF3B30))
                                                                            },
                                                                            onClick = { runAfterDismiss { deletingSource = source } },
                                                                        )
                                                                    },
                                                                ),
                                                            )
                                                        } else {
                                                            rowMenuExpanded = true
                                                        }
                                                    },
                                                ),
                                        ) {
                                            sourceRowBody()
                                            BookdockPopupMenu(
                                                expanded = rowMenuExpanded,
                                                onDismissRequest = { rowMenuExpanded = false },
                                            ) {
                                                if (!source.variables.isNullOrEmpty()) {
                                                    BookdockMenuItem(
                                                        text = stringResource(R.string.third_party_configure),
                                                        leadingIcon = { Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp), tint = colors.ink) },
                                                        onClick = {
                                                            rowMenuExpanded = false
                                                            editingVariables = source
                                                        },
                                                    )
                                                }
                                                if (deviceOwned && connectedAccount != null) {
                                                    val hasRemote = accountSources.any {
                                                        it.sourceId == source.sourceId &&
                                                            it.originRef?.startsWith("device-transfer:") != true
                                                    }
                                                    if (hasRemote) {
                                                        BookdockMenuItem(
                                                            text = stringResource(R.string.third_party_use_account_source),
                                                            onClick = {
                                                                rowMenuExpanded = false
                                                                onPreferAccountSource(source.sourceId)
                                                                localRevision += 1
                                                            },
                                                        )
                                                    } else {
                                                        BookdockMenuItem(
                                                            text = stringResource(R.string.third_party_upload_to_server),
                                                            leadingIcon = { Icon(Icons.Outlined.CloudUpload, null, Modifier.size(18.dp), tint = colors.ink) },
                                                            onClick = {
                                                                rowMenuExpanded = false
                                                                publishingSource = source
                                                            },
                                                        )
                                                    }
                                                } else if (connectedAccount != null && deviceSources.any { it.sourceId == source.sourceId }) {
                                                    BookdockMenuItem(
                                                        text = stringResource(R.string.third_party_use_device_source),
                                                        onClick = {
                                                            rowMenuExpanded = false
                                                            onPreferDeviceSource(source.sourceId)
                                                            localRevision += 1
                                                        },
                                                    )
                                                }
                                                BookdockMenuDivider()
                                                BookdockMenuItem(
                                                    text = removeLabel,
                                                    destructive = true,
                                                    leadingIcon = {
                                                        Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(18.dp), tint = Color(0xFFFF3B30))
                                                    },
                                                    onClick = {
                                                        rowMenuExpanded = false
                                                        deletingSource = source
                                                    },
                                                )
                                            }
                                        }
                                    }
                                    if (index < resolvedSources.lastIndex) {
                                        BookdockInsetDivider(startIndent = 58.dp)
                                    }
                                }
                            }
                        }

                        val failure = configError?.takeIf { config == null && providerLabels == null }
                            ?: sourcesLoadError?.takeIf { !hasResolvedSources }
                        if (failure != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = failure,
                                    fontSize = 13.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(R.string.action_retry),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (loading) colors.inkTertiary else colors.ink,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !loading) {
                                            scope.launch { loadData(force = true, userInitiated = false) }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (usesServer) {
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { scope.launch { loadData(force = true, userInitiated = true) } },
                modifier = Modifier.fillMaxSize(),
            ) {
                bodyContent()
            }
        } else {
            bodyContent()
        }
    }

    // API Key editor sheet
    editingService?.let { service ->
        val isAccount = editsAccountKey(service.id)
        val configured = if (isAccount) isAccountConfigured(service.id) else hasDeviceKey(service.id)
        val masked = if (isAccount) accountMaskedKey(service.id) else deviceMaskedKey(service.id)
        ServiceAPIKeySheet(
            service = service,
            usesServer = isAccount,
            isConfigured = configured,
            maskedKey = masked,
            onTest = { key -> onTestConnection(service.id, isAccount, key) },
            onSave = { key ->
                val updated = onSaveApiKey(service.id, isAccount, key)
                if (updated != null) {
                    config = updated
                } else {
                    localRevision += 1
                }
            },
            formatError = formatError,
            onDismiss = { editingService = null },
        )
    }

    // Personal source variables editor sheet
    editingVariables?.let { source ->
        val deviceOwned = isDeviceSource(source.sourceId)
        MetadataVariablesSheet(
            source = source,
            isDevice = deviceOwned,
            onLoad = { onLoadSourceVariables(source, deviceOwned) },
            onSave = { values, clearing ->
                onSaveSourceVariables(source, deviceOwned, values, clearing)
                if (usesServer && !deviceOwned) {
                    loadData(force = true, userInitiated = false)
                } else {
                    localRevision += 1
                }
            },
            formatError = formatError,
            onDismiss = { editingVariables = null },
        )
    }

    // Confirm transfer key / upload source
    if (transferringService != null || publishingSource != null) {
        val targetSvc = transferringService
        val targetSrc = publishingSource
        val useAccount = targetSvc != null && isAccountConfigured(targetSvc.id)
        val titleRes = if (useAccount) R.string.third_party_use_account_config else R.string.third_party_upload_to_server
        val confirmRes = if (useAccount) R.string.third_party_use_account_key else R.string.third_party_upload_to_server
        BookdockDialog(
            title = stringResource(titleRes),
            onDismissRequest = {
                transferringService = null
                publishingSource = null
            },
            actions = {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = {
                        transferringService = null
                        publishingSource = null
                    },
                    trailingText = stringResource(confirmRes),
                    onTrailingClick = {
                        transferringService = null
                        publishingSource = null
                        scope.launch {
                            try {
                                if (targetSvc != null) {
                                    onTransferKeyToServer(targetSvc.id)?.let { config = it }
                                    localRevision += 1
                                }
                                if (targetSrc != null) {
                                    onTransferSourceToServer(targetSrc)
                                    deviceSources = deviceSourcesProvider()
                                    loadData(force = true, userInitiated = false)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                errorMessage = formatError(e)
                            }
                        }
                    },
                    trailingEmphasized = true,
                )
            },
        )
    }

    // GitHub install dialog
    if (showGitHubDialog) {
        BookdockSheet(onDismissRequest = { showGitHubDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.third_party_install_github),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Text(
                    text = stringResource(R.string.third_party_install_github_hint),
                    fontSize = 13.5.sp,
                    color = colors.inkSecondary,
                )
                BasicTextField(
                    value = githubUrlText,
                    onValueChange = { githubUrlText = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                    cursorBrush = SolidColor(colors.ink),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    decorationBox = { inner ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.ink.copy(alpha = 0.06f))
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                        ) {
                            if (githubUrlText.isEmpty()) {
                                Text("https://github.com/...", fontSize = 15.sp, color = colors.inkTertiary)
                            }
                            inner()
                        }
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        fontSize = 15.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showGitHubDialog = false }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.third_party_install),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val trimmed = githubUrlText.trim()
                                showGitHubDialog = false
                                if (DevicePersonalMetadataStore.parseGitHubRepoUrl(trimmed) == null) {
                                    errorMessage = invalidGithubMsg
                                    return@clickable
                                }
                                scope.launch {
                                    installing = true
                                    try {
                                        val installed = onInstallGitHub(trimmed)
                                        if (usesServer) {
                                            accountSources = accountSources.filterNot { it.sourceId == installed.sourceId } + installed
                                            sourcesLoaded = true
                                            if (installed.hasIcon) {
                                                runCatching { onLoadServerSourceIcon(installed.sourceId, true) }
                                                    .getOrNull()?.let { sourceIcons[installed.sourceId] = it }
                                            }
                                        } else {
                                            deviceSources = deviceSourcesProvider()
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Throwable) {
                                        errorMessage = formatError(e)
                                    } finally {
                                        installing = false
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }

    // Confirm remove source
    deletingSource?.let { source ->
        BookdockDialog(
            title = stringResource(R.string.third_party_remove_title),
            message = stringResource(R.string.third_party_remove_message, source.name),
            onDismissRequest = { deletingSource = null },
            actions = {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = { deletingSource = null },
                    trailingText = removeLabel,
                    onTrailingClick = {
                        deletingSource = null
                        val deviceOwned = isDeviceSource(source.sourceId)
                        scope.launch {
                            try {
                                onRemoveSource(source, deviceOwned)
                                if (deviceOwned) {
                                    deviceSources = deviceSourcesProvider()
                                } else {
                                    accountSources = accountSources.filterNot { it.sourceId == source.sourceId }
                                    sourceIcons.remove(source.sourceId)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                errorMessage = formatError(e)
                            }
                        }
                    },
                    trailingDestructive = true,
                )
            },
        )
    }

    // Error alert
    errorMessage?.let { msg ->
        BookdockDialog(
            title = stringResource(R.string.third_party_operation_failed),
            message = msg,
            onDismissRequest = { errorMessage = null },
            actions = {
                BookdockDialogAction(
                    text = stringResource(R.string.third_party_ok),
                    emphasized = true,
                    onClick = { errorMessage = null },
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceAPIKeySheet(
    service: ThirdPartyServiceDescriptor,
    usesServer: Boolean,
    isConfigured: Boolean,
    maskedKey: String?,
    onTest: suspend (String?) -> Boolean,
    onSave: suspend (String?) -> Unit,
    formatError: (Throwable) -> String,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val testSuccessText = stringResource(R.string.third_party_test_success)
    val testFailedText = stringResource(R.string.third_party_test_failed)

    var apiKey by remember { mutableStateOf("") }
    var revealKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var testFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val trimmed = apiKey.trim()

    BookdockSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.groupedCanvas)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = if (saving) colors.inkTertiary else colors.inkSecondary,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !saving, onClick = onDismiss)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
                Text(
                    text = service.title,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                val canSave = !saving && !testing && trimmed.isNotEmpty()
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSave) colors.ink else colors.inkTertiary,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = canSave) {
                            saving = true
                            scope.launch {
                                try {
                                    onSave(trimmed)
                                    onDismiss()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    errorMessage = formatError(e)
                                } finally {
                                    saving = false
                                }
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BookdockGroupedCard {
                        if (isConfigured && !maskedKey.isNullOrBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.third_party_current_key),
                                    fontSize = 15.sp,
                                    color = colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = maskedKey,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colors.inkSecondary,
                                )
                            }
                            BookdockInsetDivider(startIndent = 14.dp)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BasicTextField(
                                value = apiKey,
                                onValueChange = { apiKey = it },
                                singleLine = true,
                                visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                                textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                                cursorBrush = SolidColor(colors.ink),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                decorationBox = { inner ->
                                    if (apiKey.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.third_party_new_key_hint),
                                            fontSize = 15.sp,
                                            color = colors.inkTertiary,
                                        )
                                    }
                                    inner()
                                },
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = if (revealKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = stringResource(
                                    if (revealKey) R.string.third_party_hide_key else R.string.third_party_reveal_key,
                                ),
                                tint = colors.inkSecondary,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clickable { revealKey = !revealKey },
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(service.helpUrl)))
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.third_party_help_link),
                                fontSize = 12.5.sp,
                                color = colors.inkSecondary,
                            )
                            Icon(
                                imageVector = Icons.Outlined.OpenInBrowser,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        if (!usesServer) {
                            Text(
                                text = stringResource(R.string.third_party_device_key_footer),
                                fontSize = 12.5.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val canTest = !testing && !saving && (trimmed.isNotEmpty() || isConfigured)
                    BookdockGroupedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = canTest) {
                                    testing = true
                                    scope.launch {
                                        try {
                                            val ok = onTest(trimmed.ifEmpty { null })
                                            testFeedback = ok to if (ok) testSuccessText else testFailedText
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Throwable) {
                                            testFeedback = false to formatError(e)
                                        } finally {
                                            testing = false
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.third_party_test_connection),
                                fontSize = 15.5.sp,
                                color = if (canTest) colors.ink else colors.inkTertiary,
                                modifier = Modifier.weight(1f),
                            )
                            if (testing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                    }
                    testFeedback?.let { (ok, text) ->
                        val tint = if (ok) Color(0xFF34C759) else Color(0xFFFF3B30)
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(text = text, fontSize = 12.5.sp, color = tint)
                        }
                    }
                }

                if (isConfigured) {
                    BookdockGroupedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !saving && !testing) {
                                    saving = true
                                    scope.launch {
                                        try {
                                            onSave(null)
                                            onDismiss()
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Throwable) {
                                            errorMessage = formatError(e)
                                        } finally {
                                            saving = false
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.third_party_clear_key),
                                fontSize = 15.5.sp,
                                color = if (!saving && !testing) Color(0xFFFF3B30) else colors.inkTertiary,
                            )
                        }
                    }
                }
            }
        }
    }

    errorMessage?.let { msg ->
        BookdockDialog(
            title = stringResource(R.string.third_party_operation_failed),
            message = msg,
            onDismissRequest = { errorMessage = null },
            actions = {
                BookdockDialogAction(
                    text = stringResource(R.string.third_party_ok),
                    emphasized = true,
                    onClick = { errorMessage = null },
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MetadataVariablesSheet(
    source: PersonalMetadataSource,
    isDevice: Boolean,
    onLoad: suspend () -> PersonalSourceConfiguration,
    onSave: suspend (Map<String, String>, Set<String>) -> Unit,
    formatError: (Throwable) -> String,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val invalidInputText = stringResource(R.string.metadata_err_invalid_input)

    var configuration by remember(source.sourceId, isDevice) { mutableStateOf<PersonalSourceConfiguration?>(null) }
    val edits = remember(source.sourceId, isDevice) { mutableStateMapOf<String, String>() }
    var clearing by remember(source.sourceId, isDevice) { mutableStateOf(emptySet<String>()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(source.sourceId, isDevice) {
        try {
            configuration = onLoad()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = formatError(e)
        }
    }

    val canSave = !saving && (edits.isNotEmpty() || clearing.isNotEmpty())

    BookdockSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.groupedCanvas)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = if (saving) colors.inkTertiary else colors.inkSecondary,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !saving, onClick = onDismiss)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
                Text(
                    text = source.name,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp),
                )
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSave) colors.ink else colors.inkTertiary,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = canSave) {
                            val values = edits.filter { (k, v) -> k !in clearing && v.isNotEmpty() }
                            if (values.values.any { it.length > 2000 }) {
                                error = invalidInputText
                                return@clickable
                            }
                            saving = true
                            error = null
                            scope.launch {
                                try {
                                    onSave(values, clearing)
                                    onDismiss()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    error = formatError(e)
                                } finally {
                                    saving = false
                                }
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val cfg = configuration
                if (cfg != null) {
                    cfg.variables.forEach { variable ->
                        val hasExisting = cfg.values.containsKey(variable.key) || cfg.secrets[variable.key] == true
                        val currentValue = edits[variable.key] ?: cfg.values[variable.key].orEmpty()
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = variable.label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                            BookdockGroupedCard {
                                BasicTextField(
                                    value = currentValue,
                                    onValueChange = { next ->
                                        edits[variable.key] = next
                                        clearing = clearing - variable.key
                                    },
                                    singleLine = true,
                                    visualTransformation = if (variable.secret) PasswordVisualTransformation() else VisualTransformation.None,
                                    textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                                    cursorBrush = SolidColor(colors.ink),
                                    decorationBox = { inner ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 13.dp),
                                        ) {
                                            if (currentValue.isEmpty()) {
                                                val hint = if (variable.secret && cfg.secrets[variable.key] == true) {
                                                    stringResource(R.string.third_party_configured)
                                                } else {
                                                    variable.defaultValue ?: variable.label
                                                }
                                                Text(hint, fontSize = 15.sp, color = colors.inkTertiary)
                                            }
                                            inner()
                                        }
                                    },
                                )
                                if (hasExisting) {
                                    BookdockInsetDivider(startIndent = 14.dp)
                                    val cleared = variable.key in clearing
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = !cleared) {
                                                clearing = clearing + variable.key
                                                edits[variable.key] = ""
                                            }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.action_clear),
                                            fontSize = 15.sp,
                                            color = if (cleared) colors.inkTertiary else Color(0xFFFF3B30),
                                        )
                                    }
                                }
                            }
                            variable.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                Text(
                                    text = desc,
                                    fontSize = 12.5.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                )
                            }
                        }
                    }
                } else if (error == null && !source.variables.isNullOrEmpty()) {
                    SettingsPreviewRows(source.variables.map { it.label })
                } else if (error == null) {
                    BookdockDelayedLoading {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }
                error?.let { msg ->
                    Text(
                        text = msg,
                        fontSize = 13.sp,
                        color = Color(0xFFFF3B30),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}
