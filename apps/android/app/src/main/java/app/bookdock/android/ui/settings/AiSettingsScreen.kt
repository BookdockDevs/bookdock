package app.bookdock.android.ui.settings

import app.bookdock.android.ui.components.BookdockDelayedLoading
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.ReaderAiStore
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.data.server.createAiConnection
import app.bookdock.android.data.server.createAiModel
import app.bookdock.android.data.server.createAiPrompt
import app.bookdock.android.data.server.deleteAiConnection
import app.bookdock.android.data.server.deleteAiModel
import app.bookdock.android.data.server.deleteAiPrompt
import app.bookdock.android.data.server.discoverAiConnectionModels
import app.bookdock.android.data.server.fetchAiConfiguration
import app.bookdock.android.data.server.fetchAiProviders
import app.bookdock.android.data.server.patchAiModel
import app.bookdock.android.data.server.patchAiPrompt
import app.bookdock.android.data.server.reorderAiPrompts
import app.bookdock.android.data.server.restoreAiPrompts
import app.bookdock.android.data.server.testAiModel
import app.bookdock.android.data.server.updateAiConnection
import app.bookdock.android.model.AiProviderPreset
import app.bookdock.android.model.DeviceAiConnection
import app.bookdock.android.model.DeviceAiModel
import app.bookdock.android.model.InstanceAIModel
import app.bookdock.android.model.InstanceAiConfiguration
import app.bookdock.android.model.InstanceAiConnection
import app.bookdock.android.model.ReaderAiCommand
import app.bookdock.android.model.ReaderAiConstants
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.model.ReaderServiceException
import app.bookdock.android.ui.components.AIBrandIcon
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDetentSheet
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockLocalContextMenuHost
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private sealed interface AiConnectionTarget {
    data class Device(val connection: DeviceAiConnection) : AiConnectionTarget
    data class Server(val connection: InstanceAiConnection) : AiConnectionTarget

    val id: String
        get() = when (this) {
            is Device -> "device:${connection.id}"
            is Server -> "server:${connection.id}"
        }

    val name: String
        get() = when (this) {
            is Device -> connection.name
            is Server -> connection.name.ifEmpty { connection.provider }
        }
}

private data class AiCommandEditTarget(
    val command: ReaderAiCommand?,
    val isServer: Boolean,
)

/**
 * AI Assistant settings screen mirroring iOS `AISettingsView.swift`.
 * Uses Android-native long-press context menus (Edit / Copy / Delete) and
 * drag handles for quick command ordering.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AiSettingsScreen(
    server: BookDockServer?,
    aiStore: ReaderAiStore,
    onBack: () -> Unit,
    inSheet: Boolean = false,
) {
    if (inSheet) {
        BookdockLocalContextMenuHost {
            AiSettingsContent(
                server = server,
                aiStore = aiStore,
                onBack = onBack,
                inSheet = true,
            )
        }
    } else {
        AiSettingsContent(
            server = server,
            aiStore = aiStore,
            onBack = onBack,
            inSheet = false,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun AiSettingsContent(
    server: BookDockServer?,
    aiStore: ReaderAiStore,
    onBack: () -> Unit,
    inSheet: Boolean,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val contextMenu = LocalBookdockContextMenu.current
    val account = server?.account
    val isLoggedIn = account != null

    var deviceConnections by remember { mutableStateOf<List<DeviceAiConnection>>(emptyList()) }
    var deviceModels by remember { mutableStateOf<List<DeviceAiModel>>(emptyList()) }
    var deviceCommands by remember { mutableStateOf<List<ReaderAiCommand>>(emptyList()) }
    var connectionLabels by remember(server) { mutableStateOf(server?.settingsPreview?.labels("connections")) }
    var commandLabels by remember(server) { mutableStateOf(server?.settingsPreview?.labels("commands")) }
    var cloudConfig by remember(server) { mutableStateOf(server?.cachedAiConfiguration) }
    var presets by remember { mutableStateOf(AiProviderPreset.catalog) }
    var localLoaded by remember { mutableStateOf(false) }
    var missingLocalBuiltIns by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var cloudError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reloadSeq by remember { mutableIntStateOf(0) }

    var showProviderPicker by remember { mutableStateOf(false) }
    var creatingPreset by remember { mutableStateOf<AiProviderPreset?>(null) }
    var detailTarget by remember { mutableStateOf<AiConnectionTarget?>(null) }
    var pendingDeleteConn by remember { mutableStateOf<AiConnectionTarget?>(null) }
    var editingCommand by remember { mutableStateOf<AiCommandEditTarget?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val serverConnections = cloudConfig?.connections.orEmpty()
    val serverModels = cloudConfig?.models.orEmpty()
    val serverCommands = cloudConfig?.prompts.orEmpty()
    val visibleDeviceConnections = remember(deviceConnections, serverConnections, isLoggedIn, cloudConfig, connectionLabels) {
        val serverIds = serverConnections.map { it.id }.toSet()
        val awaitingCloudPreview = isLoggedIn && cloudConfig == null && !connectionLabels.isNullOrEmpty()
        deviceConnections.filter { conn ->
            if (conn.remoteId == null) true
            else if (awaitingCloudPreview) false
            else conn.remoteId !in serverIds
        }
    }
    val commandsLoaded = if (isLoggedIn) cloudConfig != null else localLoaded
    val activeCommands = if (isLoggedIn) serverCommands else deviceCommands
    val showRestoreButton = remember(commandsLoaded, isLoggedIn, serverCommands, missingLocalBuiltIns) {
        if (!commandsLoaded) false
        else if (isLoggedIn) serverCommands.count { it.builtIn == true } < ReaderAiConstants.builtInCommands.size
        else missingLocalBuiltIns
    }

    suspend fun reload(force: Boolean = false, userInitiated: Boolean = false) {
        val seq = ++reloadSeq
        if (userInitiated) refreshing = true else loading = true
        try {
            runCatching {
                val local = aiStore.deviceConfiguration()
                deviceConnections = local.connections
                deviceModels = local.models
                deviceCommands = local.commands
                missingLocalBuiltIns = aiStore.hasMissingBuiltInCommands()
                localLoaded = true
                localError = null
            }.onFailure {
                localError = formatAiError(context, it)
            }
            if (server != null && account != null) {
                try {
                    val remote = server.fetchAiConfiguration(force = force)
                    if (reloadSeq != seq || server.account != account) return
                    cloudConfig = remote
                    cloudError = null
                    aiStore.syncPersonalConnections(remote, account, server)
                    if (reloadSeq == seq && server.account == account) {
                        val local = runCatching { aiStore.deviceConfiguration() }.getOrNull()
                        if (local != null) {
                            deviceConnections = local.connections
                            deviceModels = local.models
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (reloadSeq != seq || server.account != account) return
                    if (e is ServerException && (e.deniesAccess || e.isPermissionOrMissing)) {
                        connectionLabels = null
                        commandLabels = null
                        cloudConfig = null
                    }
                    cloudError = formatAiError(context, e)
                }
            }
        } finally {
            if (reloadSeq == seq) {
                loading = false
                refreshing = false
            }
        }
    }

    fun runBusy(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = formatAiError(context, e)
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(server, account) {
        reload(force = false)
    }

    LaunchedEffect(server, account) {
        if (server == null || account == null) return@LaunchedEffect
        val remote = runCatching { server.fetchAiProviders() }.getOrNull()
        if (!remote.isNullOrEmpty() && server.account == account) {
            presets = remote.map { info ->
                val fallback = AiProviderPreset.preset(info.id)
                AiProviderPreset(
                    id = info.id,
                    name = info.name ?: fallback?.name ?: info.id,
                    dialect = fallback?.dialect ?: DeviceAiConnection.Dialect.fromServerKind(info.kind),
                    defaultBaseUrl = info.defaultBaseUrl ?: fallback?.defaultBaseUrl ?: "https://api.openai.com/v1",
                    requiresApiKey = info.requiresApiKey ?: fallback?.requiresApiKey ?: true,
                )
            }
        }
    }

    val currentDetail = detailTarget
    if (currentDetail != null) {
        BackHandler { detailTarget = null }
        val initDeviceModels = if (currentDetail is AiConnectionTarget.Device) {
            deviceModels.filter { it.connectionId == currentDetail.connection.id }
        } else emptyList()
        val initServerModels = if (currentDetail is AiConnectionTarget.Server) {
            serverModels.filter { it.connectionId == currentDetail.connection.id }
        } else emptyList()
        AiConnectionDetailScreen(
            target = currentDetail,
            initialDeviceModels = initDeviceModels,
            initialServerModels = initServerModels,
            presets = presets,
            server = server,
            aiStore = aiStore,
            inSheet = inSheet,
            onBack = { detailTarget = null },
            onChanged = { reload(force = true) },
        )
        return
    }

    val scrollState = rememberScrollState()
    val headerMod = if (inSheet) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .then(headerMod),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (inSheet) {
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onBack,
                )
            } else {
                BookdockIconButton(
                    icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.action_back),
                    onClick = onBack,
                )
            }
            Text(
                text = stringResource(R.string.ai_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
            )
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.inkSecondary,
                )
            }
            BookdockIconButton(
                icon = Icons.Outlined.Add,
                contentDescription = stringResource(R.string.ai_add_provider),
                enabled = !busy,
                onClick = { showProviderPicker = true },
            )
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { reload(force = true, userInitiated = true) } },
            modifier = Modifier.weight(1f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // Connections section
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.ai_providers_header),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        val noConnections = serverConnections.isEmpty() && visibleDeviceConnections.isEmpty()
                        val previewConnections = if (cloudConfig == null) connectionLabels.orEmpty() else emptyList()
                        previewConnections.forEachIndexed { idx, label ->
                            if (idx > 0) BookdockInsetDivider(startIndent = 58.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AIBrandIcon(name = label, size = 34.dp)
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.55f)
                                            .height(11.dp)
                                            .clip(CircleShape)
                                            .background(colors.ink.copy(alpha = 0.08f)),
                                    )
                                }
                            }
                        }
                        if (previewConnections.isNotEmpty()) {
                            BookdockInsetDivider(startIndent = if (visibleDeviceConnections.isNotEmpty()) 58.dp else 14.dp)
                        }
                        if (noConnections && localLoaded && (!isLoggedIn || cloudConfig != null || connectionLabels?.isEmpty() == true) && localError == null && cloudError == null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(28.dp),
                                )
                                Text(
                                    text = stringResource(R.string.ai_no_providers),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink,
                                )
                                Text(
                                    text = stringResource(R.string.ai_no_providers_desc),
                                    fontSize = 12.5.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                            BookdockInsetDivider(startIndent = 14.dp)
                        } else {
                            var renderedAny = false
                            serverConnections.forEach { conn ->
                                if (renderedAny) BookdockInsetDivider(startIndent = 58.dp)
                                renderedAny = true
                                val models = serverModels.filter { it.connectionId == conn.id }
                                val title = conn.name.ifEmpty { presets.firstOrNull { it.id == conn.provider }?.name ?: conn.provider }
                                val providerName = presets.firstOrNull { it.id == conn.provider }?.name ?: conn.provider
                                val anchor = remember(conn.id) { ContextMenuAnchorBounds() }
                                AiConnectionRow(
                                    title = title,
                                    provider = conn.provider,
                                    badge = if (conn.mine) null else stringResource(R.string.speech_badge_shared),
                                    subtitle = aiConnectionSubtitle(resources, providerName, conn.baseUrl, models.size),
                                    modifier = Modifier
                                        .contextMenuAnchor(anchor)
                                        .combinedClickable(
                                            role = Role.Button,
                                            onClick = { detailTarget = AiConnectionTarget.Server(conn) },
                                            onLongClick = if (conn.mine) {
                                                {
                                                    contextMenu?.show(
                                                        BookdockContextMenuRequest(
                                                            anchorBounds = anchor.rect,
                                                            previewScale = 1.03f,
                                                            preview = {
                                                                AiConnectionRow(
                                                                    title = title,
                                                                    provider = conn.provider,
                                                                    badge = null,
                                                                    subtitle = aiConnectionSubtitle(resources, providerName, conn.baseUrl, models.size),
                                                                    showChevron = false,
                                                                )
                                                            },
                                                            menuContent = { _, runAfterDismiss ->
                                                                BookdockMenuItem(
                                                                    text = stringResource(R.string.action_delete),
                                                                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                    destructive = true,
                                                                    onClick = {
                                                                        runAfterDismiss { pendingDeleteConn = AiConnectionTarget.Server(conn) }
                                                                    },
                                                                )
                                                            },
                                                        ),
                                                    )
                                                }
                                            } else null,
                                        ),
                                )
                            }
                            visibleDeviceConnections.forEach { conn ->
                                if (renderedAny) BookdockInsetDivider(startIndent = 58.dp)
                                renderedAny = true
                                val models = deviceModels.filter { it.connectionId == conn.id }
                                val anchor = remember(conn.id) { ContextMenuAnchorBounds() }
                                AiConnectionRow(
                                    title = conn.name,
                                    provider = conn.dialect.displayName,
                                    badge = if (isLoggedIn) stringResource(R.string.speech_badge_device_only) else null,
                                    subtitle = aiConnectionSubtitle(resources, conn.dialect.displayName, conn.hostOrEndpoint, models.size),
                                    modifier = Modifier
                                        .contextMenuAnchor(anchor)
                                        .combinedClickable(
                                            role = Role.Button,
                                            onClick = { detailTarget = AiConnectionTarget.Device(conn) },
                                            onLongClick = {
                                                contextMenu?.show(
                                                    BookdockContextMenuRequest(
                                                        anchorBounds = anchor.rect,
                                                        previewScale = 1.03f,
                                                        preview = {
                                                            AiConnectionRow(
                                                                title = conn.name,
                                                                provider = conn.dialect.displayName,
                                                                badge = if (isLoggedIn) stringResource(R.string.speech_badge_device_only) else null,
                                                                subtitle = aiConnectionSubtitle(resources, conn.dialect.displayName, conn.hostOrEndpoint, models.size),
                                                                showChevron = false,
                                                            )
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_delete),
                                                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                destructive = true,
                                                                onClick = {
                                                                    runAfterDismiss { pendingDeleteConn = AiConnectionTarget.Device(conn) }
                                                                },
                                                            )
                                                        },
                                                    ),
                                                )
                                            },
                                        ),
                                )
                            }
                            if (renderedAny) BookdockInsetDivider(startIndent = 14.dp)
                        }

                        val err = cloudError ?: localError
                        if (err != null && serverConnections.isEmpty() && visibleDeviceConnections.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = err,
                                    fontSize = 13.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(R.string.action_retry),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink,
                                    modifier = Modifier
                                        .clip(BookdockShapeTokens.control)
                                        .clickable(enabled = !loading) { scope.launch { reload(force = true) } }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            BookdockInsetDivider(startIndent = 14.dp)
                        } else if (connectionLabels == null && (!localLoaded || (isLoggedIn && cloudConfig == null && cloudError == null))) {
                            BookdockDelayedLoading {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.inkSecondary,
                                    )
                                }
                                BookdockInsetDivider(startIndent = 14.dp)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                                .clickable(role = Role.Button, enabled = !busy) { showProviderPicker = true }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(19.dp),
                            )
                            Text(
                                text = stringResource(R.string.ai_add_provider),
                                fontSize = 14.5.sp,
                                color = colors.ink,
                            )
                        }
                    }
                }

                // Quick Commands section
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.ai_commands_header),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    if (commandsLoaded && activeCommands.isNotEmpty()) {
                        var draftOrder by remember(activeCommands) { mutableStateOf(activeCommands) }
                        ReorderableResourceCard(
                            items = draftOrder,
                            keyOf = { it.id },
                            scrollState = scrollState,
                            dividerStartIndent = 14.dp,
                            onMove = { from, to ->
                                val mutable = draftOrder.toMutableList()
                                val item = mutable.removeAt(from)
                                mutable.add(to, item)
                                draftOrder = mutable
                            },
                            onDragEnd = {
                                val ordered = draftOrder
                                runBusy {
                                    if (isLoggedIn && server != null) {
                                        server.reorderAiPrompts(ordered.map { it.id })
                                    } else {
                                        ordered.forEachIndexed { idx, cmd ->
                                            aiStore.saveCommand(cmd.copy(order = idx))
                                        }
                                    }
                                    reload(force = true)
                                }
                            },
                        ) { cmd, _, dragHandleModifier ->
                            val editable = if (isLoggedIn) cmd.mine != false else true
                            val anchor = remember(cmd.id) { ContextMenuAnchorBounds() }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .contextMenuAnchor(anchor)
                                    .combinedClickable(
                                        role = Role.Button,
                                        onClick = {
                                            if (editable) editingCommand = AiCommandEditTarget(cmd, isLoggedIn)
                                        },
                                        onLongClick = {
                                            contextMenu?.show(
                                                BookdockContextMenuRequest(
                                                    anchorBounds = anchor.rect,
                                                    previewScale = 1.03f,
                                                    preview = {
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .background(colors.surface)
                                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                                        ) {
                                                            Text(cmd.name, fontSize = 14.5.sp, color = colors.ink)
                                                            Text(cmd.prompt, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        }
                                                    },
                                                    menuContent = { _, runAfterDismiss ->
                                                        if (editable) {
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.resource_edit),
                                                                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                onClick = {
                                                                    runAfterDismiss { editingCommand = AiCommandEditTarget(cmd, isLoggedIn) }
                                                                },
                                                            )
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_delete),
                                                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                destructive = true,
                                                                onClick = {
                                                                    runAfterDismiss {
                                                                        runBusy {
                                                                            if (isLoggedIn && server != null) server.deleteAiPrompt(cmd.id)
                                                                            else aiStore.deleteCommand(cmd.id)
                                                                            reload(force = true)
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        } else if (isLoggedIn && server != null) {
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_copy),
                                                                leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                onClick = {
                                                                    runAfterDismiss {
                                                                        runBusy {
                                                                            server.createAiPrompt(
                                                                                JSONObject()
                                                                                    .put("name", cmd.name)
                                                                                    .put("prompt", cmd.prompt)
                                                                                    .put("scope", cmd.scope.rawValue),
                                                                            )
                                                                            statusMessage = resources.getString(R.string.ai_copied_command)
                                                                            reload(force = true)
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        }
                                                    },
                                                ),
                                            )
                                        },
                                    )
                                    .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = cmd.name,
                                        fontSize = 14.5.sp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = cmd.prompt,
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BookdockSwitch(
                                    checked = cmd.enabled,
                                    onCheckedChange = { next ->
                                        runBusy {
                                            if (isLoggedIn && server != null) {
                                                server.patchAiPrompt(cmd.id, JSONObject().put("enabled", next))
                                            } else {
                                                aiStore.saveCommand(cmd.copy(enabled = next))
                                            }
                                            reload(force = true)
                                        }
                                    },
                                )
                                Box(modifier = dragHandleModifier)
                            }
                        }
                    }

                    if (!commandsLoaded && !commandLabels.isNullOrEmpty()) {
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            commandLabels.orEmpty().forEachIndexed { idx, label ->
                                if (idx > 0) BookdockInsetDivider(startIndent = 14.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(0.75f)
                                                .height(11.dp)
                                                .clip(CircleShape)
                                                .background(colors.ink.copy(alpha = 0.08f)),
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(width = 42.dp, height = 24.dp)
                                            .clip(CircleShape)
                                            .background(colors.surfaceMuted),
                                    )
                                }
                            }
                        }
                    }

                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        if (!commandsLoaded && commandLabels == null && (if (isLoggedIn) cloudError else localError) == null) {
                            BookdockDelayedLoading {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = colors.inkSecondary,
                                    )
                                }
                                BookdockInsetDivider(startIndent = 14.dp)
                            }
                        } else if ((commandsLoaded || commandLabels != null) && activeCommands.isEmpty()) {
                            Text(
                                text = stringResource(R.string.ai_no_commands),
                                fontSize = 14.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            )
                            BookdockInsetDivider(startIndent = 14.dp)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 46.dp)
                                .clickable(role = Role.Button, enabled = commandsLoaded && !busy) {
                                    editingCommand = AiCommandEditTarget(null, isLoggedIn)
                                }
                                .alpha(if (commandsLoaded && !busy) 1f else 0.5f)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(19.dp),
                            )
                            Text(
                                text = stringResource(R.string.ai_new_command),
                                fontSize = 14.5.sp,
                                color = colors.ink,
                            )
                        }
                        if (showRestoreButton) {
                            BookdockInsetDivider(startIndent = 14.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 46.dp)
                                    .clickable(role = Role.Button, enabled = !busy) {
                                        runBusy {
                                            val added = if (isLoggedIn && server != null) {
                                                val before = serverCommands.map { it.id }.toSet()
                                                val restored = server.restoreAiPrompts()
                                                restored.count { it.builtIn == true && it.id !in before }
                                            } else {
                                                aiStore.restoreBuiltInCommands()
                                            }
                                            reload(force = true)
                                            statusMessage = resources.getString(R.string.ai_restored_commands_fmt, added)
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Restore,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(19.dp),
                                )
                                Text(
                                    text = stringResource(R.string.ai_restore_commands),
                                    fontSize = 14.5.sp,
                                    color = colors.ink,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showProviderPicker) {
        AiProviderPickerSheet(
            presets = presets,
            onDismiss = { showProviderPicker = false },
            onSelect = { preset ->
                showProviderPicker = false
                creatingPreset = preset
            },
        )
    }

    creatingPreset?.let { preset ->
        AiConnectionCreateSheet(
            preset = preset,
            presets = presets,
            saveToServer = isLoggedIn,
            server = server,
            aiStore = aiStore,
            onDismiss = { creatingPreset = null },
            onSaved = {
                creatingPreset = null
                scope.launch { reload(force = true) }
            },
        )
    }

    editingCommand?.let { target ->
        AiCommandEditorSheet(
            initial = target.command,
            saveToServer = target.isServer,
            server = server,
            aiStore = aiStore,
            onDismiss = { editingCommand = null },
            onSaved = {
                editingCommand = null
                scope.launch { reload(force = true) }
            },
        )
    }

    pendingDeleteConn?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingDeleteConn = null },
            title = stringResource(R.string.ai_delete_provider_title),
            message = target.name,
            actions = {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = { pendingDeleteConn = null },
                    trailingText = stringResource(R.string.action_delete),
                    trailingDestructive = true,
                    onTrailingClick = {
                        val deleting = target
                        pendingDeleteConn = null
                        runBusy {
                            when (deleting) {
                                is AiConnectionTarget.Server -> server?.deleteAiConnection(deleting.connection.id)
                                is AiConnectionTarget.Device -> aiStore.deleteConnection(deleting.connection.id)
                            }
                            reload(force = true)
                        }
                    },
                )
            },
        )
    }

    statusMessage?.let { msg ->
        BookdockDialog(
            onDismissRequest = { statusMessage = null },
            title = stringResource(R.string.ai_alert_title),
            message = msg,
            actions = {
                BookdockDialogAction(
                    text = stringResource(R.string.third_party_ok),
                    emphasized = true,
                    onClick = { statusMessage = null },
                )
            },
        )
    }

    errorMessage?.let { msg ->
        BookdockDialog(
            onDismissRequest = { errorMessage = null },
            title = stringResource(R.string.ai_alert_title),
            message = msg,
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

@Composable
private fun AiConnectionRow(
    title: String,
    provider: String,
    badge: String?,
    subtitle: String,
    modifier: Modifier = Modifier,
    showChevron: Boolean = true,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .background(colors.surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AIBrandIcon(name = title, provider = provider, size = 32.dp)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badge != null) {
                    Text(
                        text = badge,
                        fontSize = 11.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surfaceMuted)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private fun aiConnectionSubtitle(resources: android.content.res.Resources, provider: String, endpoint: String?, modelCount: Int): String {
    val countText = resources.getString(R.string.ai_model_count_fmt, modelCount)
    return if (!endpoint.isNullOrBlank()) "$provider · $endpoint · $countText" else "$provider · $countText"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiProviderPickerSheet(
    presets: List<AiProviderPreset>,
    onDismiss: () -> Unit,
    onSelect: (AiProviderPreset) -> Unit,
) {
    val colors = BookdockTheme.colors
    BookdockDetentSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                )
                Text(
                    text = stringResource(R.string.ai_pick_provider),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    presets.forEachIndexed { index, preset ->
                        if (index > 0) BookdockInsetDivider(startIndent = 56.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .clickable(role = Role.Button) { onSelect(preset) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AIBrandIcon(name = preset.name, provider = preset.id, size = 28.dp)
                            Text(
                                text = preset.name,
                                fontSize = 15.sp,
                                color = colors.ink,
                                modifier = Modifier.weight(1f),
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiConnectionCreateSheet(
    preset: AiProviderPreset,
    presets: List<AiProviderPreset>,
    saveToServer: Boolean,
    server: BookDockServer?,
    aiStore: ReaderAiStore,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedPreset by remember(preset.id) { mutableStateOf(preset) }
    var presetMenuOpen by remember { mutableStateOf(false) }
    var name by remember(preset.id) { mutableStateOf(preset.name) }
    var endpoint by remember(preset.id) { mutableStateOf(preset.defaultBaseUrl) }
    var apiKey by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BookdockSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_cancel),
                    onClick = { if (!saving) onDismiss() },
                )
                Text(
                    text = stringResource(R.string.ai_add_provider),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp),
                )
            }

            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { presetMenuOpen = true }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ai_provider_label),
                        fontSize = 14.5.sp,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AIBrandIcon(name = selectedPreset.name, provider = selectedPreset.id, size = 20.dp)
                            Text(selectedPreset.name, fontSize = 14.5.sp, color = colors.ink)
                            Icon(
                                imageVector = Icons.Outlined.UnfoldMore,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        BookdockPopupMenu(
                            expanded = presetMenuOpen,
                            onDismissRequest = { presetMenuOpen = false },
                        ) {
                            presets.forEach { item ->
                                BookdockMenuItem(
                                    text = item.name,
                                    selected = item.id == selectedPreset.id,
                                    onClick = {
                                        presetMenuOpen = false
                                        selectedPreset = item
                                        name = item.name
                                        endpoint = item.defaultBaseUrl
                                        apiKey = ""
                                    },
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.speech_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it },
                label = { Text(stringResource(R.string.ai_endpoint_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = {
                    Text(
                        if (selectedPreset.requiresApiKey) "API Key (${stringResource(R.string.speech_required)})"
                        else "API Key (${stringResource(R.string.ai_key_optional)})",
                    )
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )

            errorMessage?.let { msg ->
                Text(msg, fontSize = 12.5.sp, color = colors.destructive)
            }

            BookdockPrimaryButton(
                enabled = name.trim().isNotEmpty() && !saving,
                onClick = {
                    saving = true
                    errorMessage = null
                    scope.launch {
                        try {
                            val trimmedName = name.trim()
                            val trimmedEndpoint = endpoint.trim()
                            val trimmedKey = apiKey.trim()
                            if (saveToServer && server != null) {
                                val body = JSONObject()
                                    .put("name", trimmedName)
                                    .put("provider", selectedPreset.id)
                                    .put("baseUrl", trimmedEndpoint.ifEmpty { JSONObject.NULL })
                                if (trimmedKey.isNotEmpty()) body.put("apiKey", trimmedKey)
                                server.createAiConnection(body)
                            } else {
                                val conn = DeviceAiConnection(
                                    name = trimmedName,
                                    dialect = selectedPreset.dialect,
                                    endpoint = trimmedEndpoint,
                                )
                                aiStore.saveConnection(conn)
                                if (trimmedKey.isNotEmpty()) aiStore.setCredential(trimmedKey, conn.id)
                            }
                            onSaved()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            errorMessage = formatAiError(context, e)
                        } finally {
                            saving = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun AiConnectionDetailScreen(
    target: AiConnectionTarget,
    initialDeviceModels: List<DeviceAiModel>,
    initialServerModels: List<InstanceAIModel>,
    presets: List<AiProviderPreset>,
    server: BookDockServer?,
    aiStore: ReaderAiStore,
    inSheet: Boolean,
    onBack: () -> Unit,
    onChanged: suspend () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val contextMenu = LocalBookdockContextMenu.current

    var deviceModels by remember(target.id) { mutableStateOf(initialDeviceModels) }
    var serverModels by remember(target.id) { mutableStateOf(initialServerModels) }
    var name by remember(target.id) { mutableStateOf(target.name) }
    var providerId by remember(target.id) {
        mutableStateOf(
            when (target) {
                is AiConnectionTarget.Device -> target.connection.dialect.rawValue
                is AiConnectionTarget.Server -> target.connection.provider
            },
        )
    }
    var dialect by remember(target.id) {
        mutableStateOf(
            when (target) {
                is AiConnectionTarget.Device -> target.connection.dialect
                is AiConnectionTarget.Server -> DeviceAiConnection.Dialect.OPEN_AI
            },
        )
    }
    var endpoint by remember(target.id) {
        mutableStateOf(
            when (target) {
                is AiConnectionTarget.Device -> target.connection.endpoint
                is AiConnectionTarget.Server -> target.connection.baseUrl.orEmpty()
            },
        )
    }
    var apiKey by remember(target.id) { mutableStateOf("") }
    var hasStoredKey by remember(target.id) {
        mutableStateOf(
            when (target) {
                is AiConnectionTarget.Device -> runCatching { aiStore.hasCredential(target.connection.id) }.getOrDefault(false)
                is AiConnectionTarget.Server -> target.connection.apiKeyConfigured
            },
        )
    }
    var providerMenuOpen by remember { mutableStateOf(false) }
    var dialectMenuOpen by remember { mutableStateOf(false) }
    var addingManualModel by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val canEdit = when (target) {
        is AiConnectionTarget.Device -> true
        is AiConnectionTarget.Server -> target.connection.mine
    }
    val totalModels = when (target) {
        is AiConnectionTarget.Device -> deviceModels.size
        is AiConnectionTarget.Server -> serverModels.size
    }

    suspend fun refreshLocalModels() {
        when (target) {
            is AiConnectionTarget.Device -> {
                deviceModels = aiStore.deviceConfiguration().models.filter { it.connectionId == target.connection.id }
            }
            is AiConnectionTarget.Server -> {
                if (server != null) {
                    serverModels = server.fetchAiConfiguration(force = true).models.filter { it.connectionId == target.connection.id }
                }
            }
        }
    }

    fun runBusy(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = formatAiError(context, e)
            } finally {
                busy = false
            }
        }
    }

    val headerMod = if (inSheet) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .then(headerMod),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookdockIconButton(
                icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.action_back),
                onClick = onBack,
            )
            Text(
                text = name.ifEmpty { stringResource(R.string.ai_providers_header) },
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
            )
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.inkSecondary,
                )
            } else if (canEdit) {
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (name.trim().isNotEmpty()) colors.ink else colors.inkTertiary,
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .clickable(enabled = name.trim().isNotEmpty()) {
                            runBusy {
                                val trimmedName = name.trim()
                                val trimmedEndpoint = endpoint.trim()
                                val trimmedKey = apiKey.trim()
                                when (target) {
                                    is AiConnectionTarget.Device -> {
                                        val updated = target.connection.copy(
                                            name = trimmedName,
                                            dialect = dialect,
                                            endpoint = trimmedEndpoint,
                                        )
                                        aiStore.saveConnection(updated)
                                        if (trimmedKey.isNotEmpty()) {
                                            aiStore.setCredential(trimmedKey, updated.id)
                                            hasStoredKey = true
                                            apiKey = ""
                                        }
                                    }
                                    is AiConnectionTarget.Server -> {
                                        val body = JSONObject()
                                            .put("name", trimmedName)
                                            .put("provider", providerId)
                                            .put("baseUrl", trimmedEndpoint.ifEmpty { JSONObject.NULL })
                                        if (trimmedKey.isNotEmpty()) body.put("apiKey", trimmedKey)
                                        server?.updateAiConnection(target.connection.id, body)
                                        if (trimmedKey.isNotEmpty()) {
                                            hasStoredKey = true
                                            apiKey = ""
                                        }
                                    }
                                }
                                onChanged()
                                statusMessage = resources.getString(R.string.ai_saved)
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.ai_connection_config),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                if (canEdit) {
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                label = { Text(stringResource(R.string.speech_name)) },
                                placeholder = { Text(stringResource(R.string.ai_provider_name)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (target is AiConnectionTarget.Device) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 40.dp)
                                        .clickable { dialectMenuOpen = true },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(R.string.ai_dialect_label), fontSize = 14.5.sp, color = colors.ink, modifier = Modifier.weight(1f))
                                    Box {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(dialect.displayName, fontSize = 14.5.sp, color = colors.inkSecondary)
                                            Icon(Icons.Outlined.UnfoldMore, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(16.dp))
                                        }
                                        BookdockPopupMenu(expanded = dialectMenuOpen, onDismissRequest = { dialectMenuOpen = false }) {
                                            DeviceAiConnection.Dialect.entries.forEach { d ->
                                                BookdockMenuItem(
                                                    text = d.displayName,
                                                    selected = d == dialect,
                                                    onClick = { dialect = d; dialectMenuOpen = false },
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 40.dp)
                                        .clickable { providerMenuOpen = true },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(R.string.ai_provider_label), fontSize = 14.5.sp, color = colors.ink, modifier = Modifier.weight(1f))
                                    Box {
                                        val currentName = presets.firstOrNull { it.id == providerId }?.name ?: providerId
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            AIBrandIcon(name = currentName, provider = providerId, size = 20.dp)
                                            Text(currentName, fontSize = 14.5.sp, color = colors.ink)
                                            Icon(Icons.Outlined.UnfoldMore, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(16.dp))
                                        }
                                        BookdockPopupMenu(expanded = providerMenuOpen, onDismissRequest = { providerMenuOpen = false }) {
                                            presets.forEach { p ->
                                                BookdockMenuItem(
                                                    text = p.name,
                                                    selected = p.id == providerId,
                                                    onClick = {
                                                        providerId = p.id
                                                        endpoint = p.defaultBaseUrl
                                                        providerMenuOpen = false
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = endpoint,
                                onValueChange = { endpoint = it },
                                label = { Text(stringResource(R.string.ai_endpoint_label)) },
                                placeholder = { Text(stringResource(R.string.ai_endpoint_hint)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = apiKey,
                                onValueChange = { apiKey = it },
                                label = { Text("API Key") },
                                placeholder = {
                                    Text(
                                        if (hasStoredKey) stringResource(R.string.ai_key_saved_hint)
                                        else stringResource(R.string.ai_key_optional),
                                    )
                                },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (hasStoredKey) {
                                Text(
                                    text = stringResource(R.string.ai_clear_api_key),
                                    fontSize = 14.sp,
                                    color = colors.destructive,
                                    modifier = Modifier
                                        .clip(BookdockShapeTokens.control)
                                        .clickable(enabled = !busy) {
                                            runBusy {
                                                when (target) {
                                                    is AiConnectionTarget.Device -> aiStore.setCredential(null, target.connection.id)
                                                    is AiConnectionTarget.Server -> server?.updateAiConnection(
                                                        target.connection.id,
                                                        JSONObject().put("apiKey", JSONObject.NULL),
                                                    )
                                                }
                                                hasStoredKey = false
                                                apiKey = ""
                                                onChanged()
                                                statusMessage = resources.getString(R.string.ai_api_key_cleared)
                                            }
                                        }
                                        .padding(vertical = 4.dp),
                                )
                            }
                        }
                    }
                } else if (target is AiConnectionTarget.Server) {
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val currentName = presets.firstOrNull { it.id == target.connection.provider }?.name ?: target.connection.provider
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.ai_provider_label), fontSize = 14.sp, color = colors.inkSecondary, modifier = Modifier.weight(1f))
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AIBrandIcon(name = currentName, provider = target.connection.provider, size = 20.dp)
                                    Text(currentName, fontSize = 14.sp, color = colors.ink)
                                }
                            }
                            if (!target.connection.baseUrl.isNullOrBlank()) {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.ai_endpoint_label), fontSize = 14.sp, color = colors.inkSecondary, modifier = Modifier.weight(1f))
                                    Text(target.connection.baseUrl, fontSize = 13.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(stringResource(R.string.ai_owner_only_edit), fontSize = 12.sp, color = colors.inkTertiary)
                        }
                    }
                }
            }

            // Models section
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ai_models_header_fmt, totalModels),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    if (canEdit) {
                        BookdockIconButton(
                            icon = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.ai_discover_models),
                            enabled = !busy,
                            onClick = {
                                runBusy {
                                    when (target) {
                                        is AiConnectionTarget.Device -> {
                                            val discovered = aiStore.discoverModels(target.connection.id)
                                            val existing = deviceModels.map { it.upstreamId }.toSet()
                                            var added = 0
                                            discovered.filter { it !in existing }.forEach { upstream ->
                                                aiStore.saveModel(
                                                    DeviceAiModel(
                                                        connectionId = target.connection.id,
                                                        name = upstream,
                                                        upstreamId = upstream,
                                                        enabled = true,
                                                    ),
                                                )
                                                added++
                                            }
                                            refreshLocalModels()
                                            onChanged()
                                            statusMessage = resources.getString(R.string.ai_models_added_fmt, added)
                                        }
                                        is AiConnectionTarget.Server -> {
                                            val discovered = server?.discoverAiConnectionModels(target.connection.id).orEmpty()
                                            refreshLocalModels()
                                            onChanged()
                                            statusMessage = resources.getString(R.string.ai_models_discovered_fmt, discovered.size)
                                        }
                                    }
                                }
                            },
                        )
                        BookdockIconButton(
                            icon = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.ai_add_model_manual),
                            enabled = !busy,
                            onClick = { addingManualModel = true },
                        )
                    }
                }
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    if (totalModels == 0) {
                        Text(
                            text = stringResource(R.string.ai_no_models),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        )
                    } else if (target is AiConnectionTarget.Device) {
                        deviceModels.forEachIndexed { index, model ->
                            if (index > 0) BookdockInsetDivider(startIndent = 52.dp)
                            val anchor = remember(model.id) { ContextMenuAnchorBounds() }
                            val serverDisabled = model.remoteEnabled == false
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .contextMenuAnchor(anchor)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            contextMenu?.show(
                                                BookdockContextMenuRequest(
                                                    anchorBounds = anchor.rect,
                                                    previewScale = 1.03f,
                                                    preview = {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .background(colors.surface)
                                                                .padding(14.dp),
                                                        ) { Text(model.name, fontSize = 14.5.sp, color = colors.ink) }
                                                    },
                                                    menuContent = { _, runAfterDismiss ->
                                                        BookdockMenuItem(
                                                            text = stringResource(R.string.action_delete),
                                                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                            destructive = true,
                                                            onClick = {
                                                                runAfterDismiss {
                                                                    runBusy {
                                                                        aiStore.deleteModel(model.id)
                                                                        refreshLocalModels()
                                                                        onChanged()
                                                                    }
                                                                }
                                                            },
                                                        )
                                                    },
                                                ),
                                            )
                                        },
                                    )
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AIBrandIcon(name = model.name, modelId = model.upstreamId, size = 28.dp)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(model.name, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (model.name != model.upstreamId) {
                                        Text(model.upstreamId, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (serverDisabled) {
                                        Text(stringResource(R.string.ai_model_server_disabled), fontSize = 11.sp, color = colors.inkTertiary)
                                    }
                                }
                                BookdockIconButton(
                                    icon = Icons.Outlined.Speed,
                                    contentDescription = stringResource(R.string.ai_test),
                                    enabled = !busy,
                                    onClick = {
                                        runBusy {
                                            aiStore.testModel(model.id)
                                            statusMessage = resources.getString(R.string.ai_model_test_ok_fmt, model.name)
                                        }
                                    },
                                )
                                BookdockSwitch(
                                    checked = model.enabled,
                                    enabled = !serverDisabled && !busy,
                                    onCheckedChange = { next ->
                                        runBusy {
                                            aiStore.saveModel(model.copy(enabled = next))
                                            refreshLocalModels()
                                            onChanged()
                                        }
                                    },
                                )
                            }
                        }
                    } else if (target is AiConnectionTarget.Server) {
                        serverModels.forEachIndexed { index, model ->
                            if (index > 0) BookdockInsetDivider(startIndent = 52.dp)
                            val anchor = remember(model.id) { ContextMenuAnchorBounds() }
                            val tags = listOfNotNull(
                                if (model.isEmbedding) stringResource(R.string.ai_cap_embedding) else null,
                                if (model.isVision) stringResource(R.string.ai_cap_vision) else null,
                                if (model.isTools) stringResource(R.string.ai_cap_tools) else null,
                                if (model.isReasoning) stringResource(R.string.ai_cap_reasoning) else null,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .contextMenuAnchor(anchor)
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = if (model.mine) {
                                            {
                                                contextMenu?.show(
                                                    BookdockContextMenuRequest(
                                                        anchorBounds = anchor.rect,
                                                        previewScale = 1.03f,
                                                        preview = {
                                                            Box(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .background(colors.surface)
                                                                    .padding(14.dp),
                                                            ) { Text(model.name, fontSize = 14.5.sp, color = colors.ink) }
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            BookdockMenuItem(
                                                                text = stringResource(R.string.action_delete),
                                                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                                                destructive = true,
                                                                onClick = {
                                                                    runAfterDismiss {
                                                                        runBusy {
                                                                            server?.deleteAiModel(model.id)
                                                                            refreshLocalModels()
                                                                            onChanged()
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        },
                                                    ),
                                                )
                                            }
                                        } else null,
                                    )
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AIBrandIcon(name = model.name, modelId = model.upstreamModelId, provider = model.provider, size = 28.dp)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(model.name, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (model.name != model.upstreamModelId) {
                                        Text(model.upstreamModelId, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (tags.isNotEmpty()) {
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            tags.forEach { tag ->
                                                Text(
                                                    text = tag,
                                                    fontSize = 10.5.sp,
                                                    color = colors.inkSecondary,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(colors.surfaceMuted)
                                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (!model.isEmbedding) {
                                    BookdockIconButton(
                                        icon = Icons.Outlined.Speed,
                                        contentDescription = stringResource(R.string.ai_test),
                                        enabled = !busy,
                                        onClick = {
                                            runBusy {
                                                val res = server?.testAiModel(model.id) ?: return@runBusy
                                                statusMessage = resources.getString(R.string.ai_model_test_latency_fmt, model.name, res.latencyMs)
                                            }
                                        },
                                    )
                                }
                                if (model.mine) {
                                    BookdockSwitch(
                                        checked = model.enabled,
                                        enabled = !busy,
                                        onCheckedChange = { next ->
                                            runBusy {
                                                server?.patchAiModel(model.id, JSONObject().put("enabled", next))
                                                refreshLocalModels()
                                                onChanged()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (addingManualModel) {
        AiManualModelSheet(
            target = target,
            server = server,
            aiStore = aiStore,
            onDismiss = { addingManualModel = false },
            onSaved = {
                addingManualModel = false
                scope.launch {
                    refreshLocalModels()
                    onChanged()
                }
            },
        )
    }

    statusMessage?.let { msg ->
        BookdockDialog(
            onDismissRequest = { statusMessage = null },
            title = stringResource(R.string.ai_alert_title),
            message = msg,
            actions = {
                BookdockDialogAction(
                    text = stringResource(R.string.third_party_ok),
                    emphasized = true,
                    onClick = { statusMessage = null },
                )
            },
        )
    }

    errorMessage?.let { msg ->
        BookdockDialog(
            onDismissRequest = { errorMessage = null },
            title = stringResource(R.string.ai_alert_title),
            message = msg,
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
private fun AiManualModelSheet(
    target: AiConnectionTarget,
    server: BookDockServer?,
    aiStore: ReaderAiStore,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var upstreamId by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BookdockSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BookdockCloseButton(contentDescription = stringResource(R.string.action_cancel), onClick = { if (!saving) onDismiss() })
                Text(
                    text = stringResource(R.string.ai_add_model_manual),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            OutlinedTextField(
                value = upstreamId,
                onValueChange = { upstreamId = it },
                label = { Text(stringResource(R.string.ai_model_id_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text(stringResource(R.string.ai_model_display_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            errorMessage?.let { Text(it, fontSize = 12.5.sp, color = colors.destructive) }
            BookdockPrimaryButton(
                enabled = upstreamId.trim().isNotEmpty() && !saving,
                onClick = {
                    saving = true
                    errorMessage = null
                    scope.launch {
                        try {
                            val trimmedUpstream = upstreamId.trim()
                            val trimmedName = displayName.trim().ifEmpty { trimmedUpstream }
                            when (target) {
                                is AiConnectionTarget.Device -> aiStore.saveModel(
                                    DeviceAiModel(
                                        connectionId = target.connection.id,
                                        name = trimmedName,
                                        upstreamId = trimmedUpstream,
                                        enabled = true,
                                    ),
                                )
                                is AiConnectionTarget.Server -> server?.createAiModel(
                                    target.connection.id,
                                    trimmedUpstream,
                                    trimmedName,
                                )
                            }
                            onSaved()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            errorMessage = formatAiError(context, e)
                        } finally {
                            saving = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AiCommandEditorSheet(
    initial: ReaderAiCommand?,
    saveToServer: Boolean,
    server: BookDockServer?,
    aiStore: ReaderAiStore,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vars = remember { listOf("{SELTEXT}", "{SELPARA}", "{CHAPTER}") }

    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var prompt by remember(initial?.id) { mutableStateOf(initial?.prompt.orEmpty()) }
    var enabled by remember(initial?.id) { mutableStateOf(initial?.enabled ?: true) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BookdockSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BookdockCloseButton(contentDescription = stringResource(R.string.action_cancel), onClick = { if (!saving) onDismiss() })
                Text(
                    text = stringResource(if (initial == null) R.string.ai_new_command else R.string.ai_edit_command),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.ai_command_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text(stringResource(R.string.ai_command_prompt_header)) },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.ai_command_insert_var), fontSize = 12.sp, color = colors.inkSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vars.forEach { token ->
                        Text(
                            text = token,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.ink,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surfaceMuted)
                                .clickable { prompt += token }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.ai_command_enabled), fontSize = 14.5.sp, color = colors.ink, modifier = Modifier.weight(1f))
                    BookdockSwitch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }
            errorMessage?.let { Text(it, fontSize = 12.5.sp, color = colors.destructive) }
            BookdockPrimaryButton(
                enabled = name.trim().isNotEmpty() && prompt.trim().isNotEmpty() && !saving,
                onClick = {
                    saving = true
                    errorMessage = null
                    scope.launch {
                        try {
                            val trimmedName = name.trim()
                            val trimmedPrompt = prompt.trim()
                            if (saveToServer && server != null) {
                                val body = JSONObject()
                                    .put("name", trimmedName)
                                    .put("prompt", trimmedPrompt)
                                    .put("scope", (initial?.scope ?: ReaderAiCommand.Scope.BOTH).rawValue)
                                    .put("enabled", enabled)
                                if (initial != null) server.patchAiPrompt(initial.id, body)
                                else server.createAiPrompt(body)
                            } else {
                                aiStore.saveCommand(
                                    (initial ?: ReaderAiCommand(name = trimmedName, prompt = trimmedPrompt)).copy(
                                        name = trimmedName,
                                        prompt = trimmedPrompt,
                                        enabled = enabled,
                                    ),
                                )
                            }
                            onSaved()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            errorMessage = formatAiError(context, e)
                        } finally {
                            saving = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
}

internal fun formatAiError(context: Context, error: Throwable): String = when (error) {
    is ReaderServiceException.Unavailable -> context.getString(R.string.ai_err_unavailable)
    is ReaderServiceException.InvalidInput -> context.getString(R.string.ai_err_invalid_input)
    is ReaderServiceException.InvalidResponse -> context.getString(R.string.ai_err_invalid_response)
    is ReaderServiceException.Busy -> context.getString(R.string.ai_err_busy)
    is ReaderServiceException.Provider -> context.getString(R.string.ai_err_provider_http_fmt, error.status)
    is ReaderServiceException.Instance -> error.serverMessage.ifEmpty { context.getString(R.string.ai_err_generic) }
    is ServerException.Api -> error.serverMessage?.takeIf { it.isNotBlank() } ?: context.getString(R.string.ai_err_generic)
    else -> error.localizedMessage?.takeIf { it.isNotBlank() } ?: context.getString(R.string.ai_err_generic)
}
