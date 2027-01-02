package app.bookdock.android.ui.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DeviceTtsStore
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.createSpeechService
import app.bookdock.android.data.server.deleteSpeechService
import app.bookdock.android.data.server.reorderSpeechServices
import app.bookdock.android.data.server.speechProviders
import app.bookdock.android.data.server.speechServices
import app.bookdock.android.data.server.testSpeechService
import app.bookdock.android.data.server.testSpeechServiceDraft
import app.bookdock.android.data.server.updateSpeechService
import app.bookdock.android.model.DeviceTtsService
import app.bookdock.android.model.InstanceSpeechService
import app.bookdock.android.model.InstanceSpeechServiceDraft
import app.bookdock.android.model.TtsOptionValue
import app.bookdock.android.model.TtsProviderPreset
import app.bookdock.android.model.speechMessage
import app.bookdock.android.ui.components.AIBrandIcon
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.ReorderableResourceCard
import app.bookdock.android.ui.components.ResourceOrderEditButton
import app.bookdock.android.ui.components.ResourceSharingSection
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private sealed interface TtsEditorTarget {
    data class Create(val preset: TtsProviderPreset) : TtsEditorTarget
    data class EditServer(val service: InstanceSpeechService) : TtsEditorTarget
    data class EditDevice(val service: DeviceTtsService) : TtsEditorTarget
}

private sealed interface TtsPendingDelete {
    val name: String
    data class Server(val service: InstanceSpeechService) : TtsPendingDelete { override val name = service.name }
    data class Device(val service: DeviceTtsService) : TtsPendingDelete { override val name = service.name }
}

/**
 * TTS services management screen mirroring iOS `TTSSettingsView.swift`.
 * Uses long-press `BookdockContextMenuOverlay` (Edit / Upload / Delete)
 * so Android system edge-back gesture never conflicts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TtsSettingsScreen(
    server: BookDockServer?,
    deviceTtsStore: DeviceTtsStore,
    modifier: Modifier = Modifier,
    isOwner: Boolean = false,
    onBack: () -> Unit,
    onChanged: () -> Unit = {},
    inSheet: Boolean = false,
    backLabel: String? = null,
) {
    val colors = BookdockTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val editLabel = stringResource(R.string.resource_edit)
    val viewLabel = stringResource(R.string.speech_view)
    val contextMenu = LocalBookdockContextMenu.current
    val account = server?.account
    val isLoggedIn = account != null && server.account == account

    var serviceLabels by remember(server) { mutableStateOf(server?.settingsPreview?.labels("speech")) }
    var serverServices by remember(server) { mutableStateOf(server?.cachedSpeechServices) }
    var deviceServices by remember { mutableStateOf<List<DeviceTtsService>>(emptyList()) }
    var presets by remember { mutableStateOf(TtsProviderPreset.catalog) }
    var localLoaded by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var userRefreshing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var editMode by remember { mutableStateOf(false) }
    var cloudLoadError by remember { mutableStateOf<String?>(null) }
    var alertMessage by remember { mutableStateOf<String?>(null) }
    var pendingToggleIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showProviderPicker by remember { mutableStateOf(false) }
    var editorTarget by remember { mutableStateOf<TtsEditorTarget?>(null) }
    var viewingShared by remember { mutableStateOf<InstanceSpeechService?>(null) }
    var pendingDelete by remember { mutableStateOf<TtsPendingDelete?>(null) }

    val resolvedServerServices = serverServices ?: if (isLoggedIn) server?.cachedSpeechServices.orEmpty() else emptyList()
    val hasCloudSnapshot = !isLoggedIn || serverServices != null || server?.cachedSpeechServices != null
    val isEmptyLoaded = localLoaded && (hasCloudSnapshot || serviceLabels?.isEmpty() == true) && cloudLoadError == null &&
        resolvedServerServices.isEmpty() && deviceServices.isEmpty()
    val canReorder = resolvedServerServices.size > 1 || deviceServices.size > 1

    suspend fun reload(force: Boolean, fromRefresh: Boolean = false) {
        deviceServices = deviceTtsStore.standaloneServices()
        localLoaded = true
        if (!isLoggedIn || server == null || account == null) {
            cloudLoadError = null
            return
        }
        if (fromRefresh) userRefreshing = true else loading = true
        try {
            val fetched = server.speechServices(force = force)
            if (server.account != account) return
            serverServices = fetched
            cloudLoadError = null
            loading = false
            userRefreshing = false
            deviceTtsStore.syncPersonalServices(fetched, account, server)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is app.bookdock.android.data.server.ServerException && (e.deniesAccess || e.isPermissionOrMissing)) {
                serverServices = null
                serviceLabels = null
            }
            if (serverServices == null && serviceLabels == null) {
                cloudLoadError = e.speechMessage(context, R.string.speech_load_services_failed)
            } else if (fromRefresh) {
                alertMessage = e.speechMessage(context, R.string.speech_failed)
            }
        } finally {
            loading = false
            userRefreshing = false
        }
    }

    LaunchedEffect(server, account) {
        reload(force = false)
        if (isLoggedIn && server != null) {
            runCatching { server.speechProviders() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { remote ->
                presets = remote.map { item ->
                    val canonical = TtsProviderPreset.canonicalProvider(item.id)
                    val fallback = TtsProviderPreset.preset(canonical)
                    TtsProviderPreset(
                        id = canonical,
                        name = item.name ?: fallback?.name ?: canonical,
                        defaultBaseUrl = item.defaultBaseUrl ?: fallback?.defaultBaseUrl,
                        defaultModel = item.defaultModel ?: fallback?.defaultModel,
                        defaultVoicePlaceholder = fallback?.defaultVoicePlaceholder.orEmpty(),
                    )
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .then(if (inSheet) Modifier else Modifier.windowInsetsPadding(WindowInsets.statusBars).navigationBarsPadding()),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar matching DictionariesSettingsScreen / TocRulesSettingsScreen / ReplacementsSettingsScreen (centered title + Edit/Done).
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            if (editMode) {
                                if (!busy) editMode = false
                            } else {
                                onBack()
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.action_back),
                        tint = colors.ink,
                        modifier = Modifier.size(22.dp),
                    )
                    if (!backLabel.isNullOrBlank()) {
                        Text(
                            text = backLabel,
                            fontSize = 15.sp,
                            color = colors.ink,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.speech_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center),
                )
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.inkSecondary,
                        )
                    }
                    if (editMode) {
                        ResourceOrderEditButton(
                            isEditing = true,
                            enabled = !busy,
                            onToggle = { editMode = false },
                        )
                    } else {
                        BookdockIconButton(
                            icon = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.speech_add_service),
                            enabled = !busy,
                            onClick = { showProviderPicker = true },
                        )
                        if (canReorder) {
                            var ttsMoreMenu by remember { mutableStateOf(false) }
                            Box {
                                BookdockIconButton(
                                    icon = androidx.compose.material.icons.Icons.Outlined.MoreHoriz,
                                    contentDescription = stringResource(R.string.more_actions),
                                    enabled = !busy,
                                    onClick = { ttsMoreMenu = true },
                                )
                                BookdockPopupMenu(
                                    expanded = ttsMoreMenu,
                                    onDismissRequest = { ttsMoreMenu = false },
                                ) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.resource_edit),
                                        leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = colors.ink, modifier = Modifier.size(18.dp)) },
                                        onClick = {
                                            ttsMoreMenu = false
                                            editMode = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

        PullToRefreshBox(
            isRefreshing = userRefreshing,
            onRefresh = { scope.launch { reload(force = true, fromRefresh = true) } },
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (!hasCloudSnapshot && !serviceLabels.isNullOrEmpty()) {
                    BookdockGroupedCard { SettingsPreviewRows(serviceLabels.orEmpty()) }
                }
                val err = cloudLoadError
                if (err != null && resolvedServerServices.isEmpty() && deviceServices.isEmpty()) {
                    BookdockGroupedCard {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(20.dp))
                            Text(err, fontSize = 14.sp, color = colors.inkSecondary)
                        }
                        BookdockInsetDivider(startIndent = 14.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { scope.launch { reload(force = true) } }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Text(stringResource(R.string.speech_retry), fontSize = 15.sp, color = colors.ink)
                        }
                    }
                }

                if (isEmptyLoaded) {
                    BookdockGroupedCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = colors.inkSecondary, modifier = Modifier.size(34.dp))
                            Text(stringResource(R.string.speech_no_services_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                            Text(stringResource(R.string.speech_no_services_desc), fontSize = 13.5.sp, color = colors.inkSecondary)
                            Spacer(Modifier.height(6.dp))
                            BookdockPrimaryButton(onClick = { showProviderPicker = true }) {
                                Text(stringResource(R.string.speech_add_service))
                            }
                        }
                    }
                } else {
                    if (isLoggedIn && resolvedServerServices.isNotEmpty()) {
                        ReorderableResourceCard(
                            items = resolvedServerServices,
                            keyOf = { it.id },
                            scrollState = scrollState,
                            dividerStartIndent = 58.dp,
                            onMove = { from, to ->
                                val mutable = resolvedServerServices.toMutableList()
                                val item = mutable.removeAt(from)
                                mutable.add(to, item)
                                serverServices = mutable
                            },
                            onDragEnd = {
                                val srv = server ?: return@ReorderableResourceCard
                                val ordered = serverServices ?: return@ReorderableResourceCard
                                scope.launch {
                                    busy = true
                                    try {
                                        serverServices = srv.reorderSpeechServices(ordered.map { it.id })
                                        onChanged()
                                    } catch (e: Exception) {
                                        alertMessage = e.speechMessage(context, R.string.speech_failed)
                                        reload(force = true)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        ) { service, _, dragHandleModifier ->
                            val toggleKey = "server:${service.id}"
                            val badge = if (!service.mine || service.availability == "instance") {
                                stringResource(R.string.speech_badge_shared)
                            } else null
                            TtsServiceRow(
                                name = service.name,
                                provider = service.provider,
                                model = service.model,
                                badge = badge,
                                enabled = service.enabled,
                                editMode = editMode && resolvedServerServices.size > 1,
                                switchEnabled = !busy && toggleKey !in pendingToggleIds,
                                onToggle = { next ->
                                    val srv = server ?: return@TtsServiceRow
                                    if (toggleKey in pendingToggleIds) return@TtsServiceRow
                                    pendingToggleIds = pendingToggleIds + toggleKey
                                    scope.launch {
                                        try {
                                            val updated = srv.updateSpeechService(service.id, JSONObject().put("enabled", next))
                                            serverServices = serverServices?.map { if (it.id == updated.id) updated else it }
                                            reload(force = true)
                                            onChanged()
                                        } catch (e: Exception) {
                                            alertMessage = e.speechMessage(context, R.string.speech_failed)
                                        } finally {
                                            pendingToggleIds = pendingToggleIds - toggleKey
                                        }
                                    }
                                },
                                onClick = {
                                    if (service.mine) editorTarget = TtsEditorTarget.EditServer(service)
                                    else viewingShared = service
                                },
                                contextMenu = if (!editMode) contextMenu else null,
                                menuContent = { _, runAfterDismiss ->
                                    BookdockMenuItem(
                                        text = if (service.mine) editLabel else viewLabel,
                                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        onClick = {
                                            runAfterDismiss {
                                                if (service.mine) editorTarget = TtsEditorTarget.EditServer(service)
                                                else viewingShared = service
                                            }
                                        },
                                    )
                                    if (service.mine) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.action_delete),
                                            destructive = true,
                                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            onClick = { runAfterDismiss { pendingDelete = TtsPendingDelete.Server(service) } },
                                        )
                                    }
                                },
                                modifier = dragHandleModifier,
                            )
                        }
                    }

                    if (deviceServices.isNotEmpty()) {
                        val uploadLabel = stringResource(R.string.speech_upload_to_server)
                        val uploadedMsg = stringResource(R.string.speech_uploaded_to_server)
                        ReorderableResourceCard(
                            items = deviceServices,
                            keyOf = { it.id },
                            scrollState = scrollState,
                            dividerStartIndent = 58.dp,
                            onMove = { from, to ->
                                val mutable = deviceServices.toMutableList()
                                val item = mutable.removeAt(from)
                                mutable.add(to, item)
                                deviceServices = mutable
                            },
                            onDragEnd = {
                                runCatching {
                                    deviceTtsStore.reorderStandaloneServices(deviceServices.map { it.id })
                                    onChanged()
                                }.onFailure { alertMessage = it.speechMessage(context, R.string.speech_failed) }
                            },
                        ) { service, _, dragHandleModifier ->
                            val badge = if (isLoggedIn) stringResource(R.string.speech_badge_device_only) else null
                            TtsServiceRow(
                                name = service.name,
                                provider = service.canonicalProvider,
                                model = service.model,
                                badge = badge,
                                enabled = service.enabled,
                                editMode = editMode && deviceServices.size > 1,
                                switchEnabled = !busy,
                                onToggle = { next ->
                                    runCatching {
                                        deviceTtsStore.setEnabled(service.id, next)
                                        deviceServices = deviceTtsStore.standaloneServices()
                                        onChanged()
                                    }.onFailure { alertMessage = it.speechMessage(context, R.string.speech_failed) }
                                },
                                onClick = { editorTarget = TtsEditorTarget.EditDevice(service) },
                                contextMenu = if (!editMode) contextMenu else null,
                                menuContent = { _, runAfterDismiss ->
                                    BookdockMenuItem(
                                        text = editLabel,
                                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        onClick = { runAfterDismiss { editorTarget = TtsEditorTarget.EditDevice(service) } },
                                    )
                                    if (isLoggedIn && server != null) {
                                        BookdockMenuItem(
                                            text = uploadLabel,
                                            leadingIcon = { Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                            onClick = {
                                                runAfterDismiss {
                                                    scope.launch {
                                                        busy = true
                                                        try {
                                                            val secrets = deviceTtsStore.loadSecrets(service)
                                                            server.createSpeechService(
                                                                name = service.name,
                                                                provider = service.canonicalProvider,
                                                                baseUrl = service.baseUrl,
                                                                model = service.model,
                                                                defaultVoice = service.defaultVoice,
                                                                options = service.options,
                                                                secrets = secrets,
                                                            )
                                                            deviceTtsStore.deleteService(service.id)
                                                            reload(force = true)
                                                            alertMessage = uploadedMsg
                                                            onChanged()
                                                        } catch (e: Exception) {
                                                            alertMessage = e.speechMessage(context, R.string.speech_failed)
                                                        } finally {
                                                            busy = false
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    BookdockMenuItem(
                                        text = stringResource(R.string.action_delete),
                                        destructive = true,
                                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                        onClick = { runAfterDismiss { pendingDelete = TtsPendingDelete.Device(service) } },
                                    )
                                },
                                modifier = dragHandleModifier,
                            )
                        }
                    }
                }
            }
        }
    }
    }

    if (showProviderPicker) {
        BookdockSheet(onDismissRequest = { showProviderPicker = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        fontSize = 15.sp,
                        color = colors.ink,
                        modifier = Modifier.clickable(role = Role.Button) { showProviderPicker = false },
                    )
                    Text(
                        text = stringResource(R.string.speech_pick_provider),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                    Spacer(Modifier.width(36.dp))
                }
                Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                    BookdockGroupedCard {
                        presets.forEachIndexed { idx, preset ->
                            if (idx > 0) BookdockInsetDivider(startIndent = 56.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clickable(role = Role.Button) {
                                        showProviderPicker = false
                                        editorTarget = TtsEditorTarget.Create(preset)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AIBrandIcon(name = preset.name, provider = preset.id, size = 30.dp)
                                Text(preset.name, fontSize = 15.sp, color = colors.ink, modifier = Modifier.weight(1f))
                                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = colors.inkTertiary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    editorTarget?.let { target ->
        TtsServiceEditorSheet(
            target = target,
            presets = presets,
            canSaveToServer = isLoggedIn,
            isOwner = isOwner,
            server = server,
            deviceTtsStore = deviceTtsStore,
            onDismiss = { editorTarget = null },
            onSaved = {
                scope.launch {
                    reload(force = true)
                    onChanged()
                }
            },
        )
    }

    viewingShared?.let { svc ->
        BookdockSheet(onDismissRequest = { viewingShared = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Spacer(Modifier.width(36.dp))
                    Text(svc.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        text = stringResource(R.string.action_done),
                        fontSize = 15.sp,
                        color = colors.ink,
                        modifier = Modifier.clickable(role = Role.Button) { viewingShared = null },
                    )
                }
                BookdockGroupedCard {
                    ReadOnlyRow(stringResource(R.string.speech_provider)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AIBrandIcon(name = svc.name, provider = svc.provider, size = 20.dp)
                            Text(TtsProviderPreset.displayName(svc.provider), fontSize = 14.sp, color = colors.inkSecondary)
                        }
                    }
                    BookdockInsetDivider(startIndent = 14.dp)
                    ReadOnlyRow(stringResource(R.string.speech_name)) { Text(svc.name, fontSize = 14.sp, color = colors.inkSecondary) }
                    if (!svc.model.isNullOrBlank()) {
                        BookdockInsetDivider(startIndent = 14.dp)
                        ReadOnlyRow(stringResource(R.string.speech_model)) { Text(svc.model, fontSize = 14.sp, color = colors.inkSecondary) }
                    }
                    if (!svc.defaultVoice.isNullOrBlank()) {
                        BookdockInsetDivider(startIndent = 14.dp)
                        ReadOnlyRow(stringResource(R.string.speech_default_voice_field)) { Text(svc.defaultVoice, fontSize = 14.sp, color = colors.inkSecondary) }
                    }
                }
                Text(stringResource(R.string.speech_readonly_hint), fontSize = 12.5.sp, color = colors.inkSecondary, modifier = Modifier.padding(horizontal = 4.dp))
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    pendingDelete?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.speech_delete_confirm_title),
            message = target.name,
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { pendingDelete = null },
                trailingText = stringResource(R.string.action_delete),
                trailingDestructive = true,
                onTrailingClick = {
                    val toDelete = target
                    pendingDelete = null
                    scope.launch {
                        busy = true
                        try {
                            when (toDelete) {
                                is TtsPendingDelete.Server -> {
                                    server?.deleteSpeechService(toDelete.service.id)
                                    reload(force = true)
                                }
                                is TtsPendingDelete.Device -> {
                                    deviceTtsStore.deleteService(toDelete.service.id)
                                    deviceServices = deviceTtsStore.standaloneServices()
                                }
                            }
                            onChanged()
                        } catch (e: Exception) {
                            alertMessage = e.speechMessage(context, R.string.speech_failed)
                        } finally {
                            busy = false
                        }
                    }
                },
            )
        }
    }

    alertMessage?.let { msg ->
        BookdockDialog(
            onDismissRequest = { alertMessage = null },
            title = stringResource(R.string.app_name),
            message = msg,
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_ok),
                emphasized = true,
                onClick = { alertMessage = null },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TtsServiceRow(
    name: String,
    provider: String,
    model: String?,
    badge: String?,
    enabled: Boolean,
    editMode: Boolean,
    switchEnabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
    contextMenu: app.bookdock.android.ui.components.BookdockContextMenuController?,
    menuContent: @Composable androidx.compose.foundation.layout.ColumnScope.(dismiss: () -> Unit, runAfterDismiss: (() -> Unit) -> Unit) -> Unit,
    modifier: Modifier,
) {
    val colors = BookdockTheme.colors
    val subtitle = model?.trim()?.takeIf { it.isNotEmpty() } ?: TtsProviderPreset.displayName(provider)
    val anchorBounds = remember { ContextMenuAnchorBounds() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .contextMenuAnchor(anchorBounds)
            .combinedClickable(
                enabled = !editMode,
                onClick = onClick,
                onLongClick = if (contextMenu != null && !editMode) {
                    {
                        contextMenu.show(
                            BookdockContextMenuRequest(
                                anchorBounds = anchorBounds.rect,
                                previewScale = 1.02f,
                                preview = {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(colors.surface)
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        AIBrandIcon(name = name, provider = provider, size = 32.dp)
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(name, fontSize = 15.sp, color = colors.ink, maxLines = 1)
                                            Text(subtitle, fontSize = 12.5.sp, color = colors.inkSecondary, maxLines = 1)
                                        }
                                    }
                                },
                                menuContent = menuContent,
                            ),
                        )
                    }
                } else null,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.weight(1f).alpha(if (enabled) 1f else 0.55f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AIBrandIcon(name = name, provider = provider, size = 32.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(name, fontSize = 15.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (badge != null) {
                        Text(
                            text = badge,
                            fontSize = 11.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surfaceMuted)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(subtitle, fontSize = 12.5.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (editMode) {
            Icon(
                imageVector = Icons.Outlined.UnfoldMore,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = modifier.size(22.dp),
            )
        } else {
            BookdockSwitch(
                checked = enabled,
                enabled = switchEnabled,
                onCheckedChange = onToggle,
            )
        }
    }
}

@Composable
private fun ReadOnlyRow(label: String, trailing: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, fontSize = 15.sp, color = BookdockTheme.colors.ink)
        trailing()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TtsServiceEditorSheet(
    target: TtsEditorTarget,
    presets: List<TtsProviderPreset>,
    canSaveToServer: Boolean,
    isOwner: Boolean,
    server: BookDockServer?,
    deviceTtsStore: DeviceTtsStore,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val isCreating = target is TtsEditorTarget.Create
    val saveToServer = when (target) {
        is TtsEditorTarget.Create -> canSaveToServer
        is TtsEditorTarget.EditServer -> true
        is TtsEditorTarget.EditDevice -> false
    }
    val initialProvider = when (target) {
        is TtsEditorTarget.Create -> target.preset.id
        is TtsEditorTarget.EditServer -> TtsProviderPreset.canonicalProvider(target.service.provider)
        is TtsEditorTarget.EditDevice -> target.service.canonicalProvider
    }
    val initialPreset = presets.firstOrNull { it.id == initialProvider } ?: TtsProviderPreset.preset(initialProvider) ?: TtsProviderPreset.catalog.first()

    var providerId by remember { mutableStateOf(initialProvider) }
    var name by remember {
        mutableStateOf(
            when (target) {
                is TtsEditorTarget.Create -> target.preset.name
                is TtsEditorTarget.EditServer -> target.service.name
                is TtsEditorTarget.EditDevice -> target.service.name
            },
        )
    }
    var baseUrl by remember {
        mutableStateOf(
            when (target) {
                is TtsEditorTarget.Create -> target.preset.defaultBaseUrl.orEmpty()
                is TtsEditorTarget.EditServer -> target.service.baseUrl ?: initialPreset.defaultBaseUrl.orEmpty()
                is TtsEditorTarget.EditDevice -> target.service.baseUrl ?: initialPreset.defaultBaseUrl.orEmpty()
            },
        )
    }
    var model by remember {
        mutableStateOf(
            when (target) {
                is TtsEditorTarget.Create -> target.preset.defaultModel.orEmpty()
                is TtsEditorTarget.EditServer -> target.service.model ?: initialPreset.defaultModel.orEmpty()
                is TtsEditorTarget.EditDevice -> target.service.model ?: initialPreset.defaultModel.orEmpty()
            },
        )
    }
    var defaultVoice by remember {
        mutableStateOf(
            when (target) {
                is TtsEditorTarget.Create -> ""
                is TtsEditorTarget.EditServer -> target.service.defaultVoice.orEmpty()
                is TtsEditorTarget.EditDevice -> target.service.defaultVoice.orEmpty()
            },
        )
    }
    var azureRegion by remember {
        mutableStateOf(
            when (target) {
                is TtsEditorTarget.Create -> if (initialProvider == "azure") "global" else ""
                is TtsEditorTarget.EditServer -> target.service.options["region"]?.stringValue ?: if (initialProvider == "azure") "global" else ""
                is TtsEditorTarget.EditDevice -> target.service.options["region"]?.stringValue ?: if (initialProvider == "azure") "global" else ""
            },
        )
    }
    var openAiInstructions by remember {
        mutableStateOf(
            when (target) {
                is TtsEditorTarget.Create -> ""
                is TtsEditorTarget.EditServer -> target.service.options["instructions"]?.stringValue.orEmpty()
                is TtsEditorTarget.EditDevice -> target.service.options["instructions"]?.stringValue.orEmpty()
            },
        )
    }
    var volcResourceId by remember {
        mutableStateOf(
            when (target) {
                is TtsEditorTarget.Create -> if (initialProvider == "volcengine") "seed-tts-2.0" else ""
                is TtsEditorTarget.EditServer -> target.service.options["resourceId"]?.stringValue.orEmpty()
                is TtsEditorTarget.EditDevice -> target.service.options["resourceId"]?.stringValue.orEmpty()
            },
        )
    }
    var apiKey by remember { mutableStateOf("") }
    var aliyunAppKey by remember { mutableStateOf("") }
    var aliyunAccessKeyId by remember { mutableStateOf("") }
    var aliyunAccessKeySecret by remember { mutableStateOf("") }
    var availability by remember {
        mutableStateOf(if (target is TtsEditorTarget.EditServer) target.service.availability else "user")
    }
    var providerMenuOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val selectedPreset = presets.firstOrNull { it.id == providerId } ?: TtsProviderPreset.preset(providerId) ?: TtsProviderPreset.catalog.first()
    val isAzure = providerId == "azure"
    val isAliyun = providerId == "aliyun"
    val needsModel = TtsProviderPreset.requiresModel(providerId)
    val hasSavedCreds = when (target) {
        is TtsEditorTarget.Create -> false
        is TtsEditorTarget.EditServer -> target.service.credentialsConfigured
        is TtsEditorTarget.EditDevice -> deviceTtsStore.hasCredentials(target.service)
    }
    val canEditAvailability = target is TtsEditorTarget.EditServer && isOwner && target.service.mine
    val secretHint = stringResource(if (hasSavedCreds) R.string.speech_secret_saved_hint else R.string.speech_required)
    val testOkMsg = stringResource(R.string.speech_test_success)

    val canSubmit = !saving && name.isNotBlank() &&
        (!isAzure || azureRegion.isNotBlank()) &&
        (!needsModel || model.isNotBlank()) &&
        (!isCreating || if (isAliyun) aliyunAppKey.isNotBlank() && aliyunAccessKeyId.isNotBlank() && aliyunAccessKeySecret.isNotBlank() else apiKey.isNotBlank())

    fun collectOptions(): Map<String, TtsOptionValue> = buildMap {
        if (isAzure && azureRegion.isNotBlank()) put("region", TtsOptionValue.Text(azureRegion.trim()))
        if (providerId == "openai" && openAiInstructions.isNotBlank()) put("instructions", TtsOptionValue.Text(openAiInstructions.trim()))
        if (providerId == "volcengine" && volcResourceId.isNotBlank()) put("resourceId", TtsOptionValue.Text(volcResourceId.trim()))
    }

    fun collectSecrets(): Map<String, String> = buildMap {
        if (isAliyun) {
            if (aliyunAppKey.isNotBlank()) put("appKey", aliyunAppKey.trim())
            if (aliyunAccessKeyId.isNotBlank()) put("accessKeyId", aliyunAccessKeyId.trim())
            if (aliyunAccessKeySecret.isNotBlank()) put("accessKeySecret", aliyunAccessKeySecret.trim())
        } else if (apiKey.isNotBlank()) {
            put("apiKey", apiKey.trim())
        }
    }

    fun draftDevice(id: String? = null, enabled: Boolean = true) = DeviceTtsService(
        id = id ?: java.util.UUID.randomUUID().toString(),
        name = name.trim(),
        provider = providerId,
        baseUrl = if (isAzure) null else baseUrl.trim().ifEmpty { null },
        model = if (needsModel) model.trim().ifEmpty { null } else null,
        defaultVoice = defaultVoice.trim().ifEmpty { null },
        options = collectOptions(),
        enabled = enabled,
    )

    BookdockSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = colors.ink,
                    modifier = Modifier.clickable(enabled = !saving, role = Role.Button, onClick = onDismiss),
                )
                Text(
                    text = stringResource(if (isCreating) R.string.speech_add_service else R.string.speech_edit_service),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSubmit) colors.ink else colors.inkTertiary,
                    modifier = Modifier.clickable(enabled = canSubmit, role = Role.Button) {
                        saving = true
                        errorMessage = null
                        scope.launch {
                            try {
                                val options = collectOptions()
                                val secrets = collectSecrets()
                                val trimmedBase = if (isAzure) null else baseUrl.trim().ifEmpty { null }
                                val trimmedModel = if (needsModel) model.trim().ifEmpty { null } else null
                                val trimmedVoice = defaultVoice.trim().ifEmpty { null }
                                when (target) {
                                    is TtsEditorTarget.Create -> if (saveToServer && server != null) {
                                        server.createSpeechService(name.trim(), providerId, trimmedBase, trimmedModel, trimmedVoice, options, secrets)
                                    } else {
                                        deviceTtsStore.saveStandaloneService(draftDevice(), secrets)
                                    }
                                    is TtsEditorTarget.EditServer -> {
                                        val body = JSONObject()
                                            .put("name", name.trim())
                                            .put("provider", providerId)
                                            .put("baseUrl", trimmedBase ?: JSONObject.NULL)
                                            .put("model", trimmedModel ?: JSONObject.NULL)
                                            .put("defaultVoice", trimmedVoice ?: JSONObject.NULL)
                                            .put("options", TtsOptionValue.mapToJson(options))
                                        if (secrets.isNotEmpty()) body.put("secrets", JSONObject(secrets))
                                        if (canEditAvailability) body.put("availability", availability)
                                        server?.updateSpeechService(target.service.id, body)
                                    }
                                    is TtsEditorTarget.EditDevice -> {
                                        deviceTtsStore.saveStandaloneService(draftDevice(target.service.id, target.service.enabled), secrets)
                                    }
                                }
                                onSaved()
                                onDismiss()
                            } catch (e: Exception) {
                                errorMessage = e.speechMessage(context, R.string.speech_failed)
                            } finally {
                                saving = false
                            }
                        }
                    },
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BookdockGroupedCard {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { providerMenuOpen = true }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.speech_provider), fontSize = 15.sp, color = colors.ink)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AIBrandIcon(name = selectedPreset.name, provider = selectedPreset.id, size = 20.dp)
                                Text(selectedPreset.name, fontSize = 14.5.sp, color = colors.ink)
                                Icon(Icons.Outlined.UnfoldMore, contentDescription = null, tint = colors.inkTertiary, modifier = Modifier.size(16.dp))
                            }
                        }
                        BookdockPopupMenu(expanded = providerMenuOpen, onDismissRequest = { providerMenuOpen = false }) {
                            presets.forEach { preset ->
                                BookdockMenuItem(
                                    text = preset.name,
                                    selected = preset.id == selectedPreset.id,
                                    onClick = {
                                        providerMenuOpen = false
                                        val prevName = selectedPreset.name
                                        providerId = preset.id
                                        if (isCreating && (name.isBlank() || name == prevName)) name = preset.name
                                        baseUrl = preset.defaultBaseUrl.orEmpty()
                                        model = preset.defaultModel.orEmpty()
                                        if (preset.id == "azure" && azureRegion.isBlank()) azureRegion = "global"
                                        if (preset.id == "volcengine" && volcResourceId.isBlank()) volcResourceId = "seed-tts-2.0"
                                        testFeedback = null
                                    },
                                )
                            }
                        }
                    }

                    BookdockInsetDivider(startIndent = 16.dp)
                    app.bookdock.android.ui.components.BookdockTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = stringResource(R.string.speech_name),
                        singleLine = true,
                        bordered = false,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                    )
                    BookdockInsetDivider(startIndent = 16.dp)
                    if (isAzure) {
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = azureRegion,
                            onValueChange = { azureRegion = it },
                            label = "Region",
                            placeholder = "global",
                            singleLine = true,
                            bordered = false,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    } else {
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = stringResource(R.string.speech_api_base),
                            placeholder = selectedPreset.defaultBaseUrl ?: "https://...",
                            singleLine = true,
                            bordered = false,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    }
                    if (needsModel) {
                        BookdockInsetDivider(startIndent = 16.dp)
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = model,
                            onValueChange = { model = it },
                            label = stringResource(R.string.speech_model),
                            placeholder = selectedPreset.defaultModel ?: stringResource(R.string.speech_required),
                            singleLine = true,
                            bordered = false,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    }
                }

                // Credentials
                Text(stringResource(R.string.speech_credentials), fontSize = 12.5.sp, color = colors.inkSecondary, modifier = Modifier.padding(start = 6.dp))
                BookdockGroupedCard {
                    if (isAliyun) {
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = aliyunAppKey,
                            onValueChange = { aliyunAppKey = it },
                            label = "App Key",
                            placeholder = secretHint,
                            singleLine = true,
                            bordered = false,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                        BookdockInsetDivider(startIndent = 16.dp)
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = aliyunAccessKeyId,
                            onValueChange = { aliyunAccessKeyId = it },
                            label = "Access Key ID",
                            placeholder = secretHint,
                            singleLine = true,
                            bordered = false,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                        BookdockInsetDivider(startIndent = 16.dp)
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = aliyunAccessKeySecret,
                            onValueChange = { aliyunAccessKeySecret = it },
                            label = "Access Key Secret",
                            placeholder = secretHint,
                            singleLine = true,
                            bordered = false,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    } else {
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = "API Key",
                            placeholder = secretHint,
                            singleLine = true,
                            bordered = false,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    }
                }

                // Voice params
                Text(stringResource(R.string.speech_voice_params), fontSize = 12.5.sp, color = colors.inkSecondary, modifier = Modifier.padding(start = 6.dp))
                BookdockGroupedCard {
                    app.bookdock.android.ui.components.BookdockTextField(
                        value = defaultVoice,
                        onValueChange = { defaultVoice = it },
                        label = stringResource(R.string.speech_default_voice_field),
                        placeholder = selectedPreset.defaultVoicePlaceholder,
                        singleLine = true,
                        bordered = false,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                    )
                    if (providerId == "openai") {
                        BookdockInsetDivider(startIndent = 16.dp)
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = openAiInstructions,
                            onValueChange = { openAiInstructions = it },
                            label = stringResource(R.string.speech_openai_instructions),
                            placeholder = stringResource(R.string.speech_openai_instructions_hint),
                            singleLine = false,
                            minLines = 2,
                            maxLines = 5,
                            bordered = false,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    }
                    if (providerId == "volcengine") {
                        BookdockInsetDivider(startIndent = 16.dp)
                        app.bookdock.android.ui.components.BookdockTextField(
                            value = volcResourceId,
                            onValueChange = { volcResourceId = it },
                            label = "Resource ID",
                            placeholder = "seed-tts-2.0",
                            singleLine = true,
                            bordered = false,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                        )
                    }
                }

                if (canEditAvailability) {
                    ResourceSharingSection(
                        isShared = availability == "instance",
                        onCheckedChange = { shared -> availability = if (shared) "instance" else "user" },
                    )
                }

                // Test connection
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(enabled = !testing && !saving, role = Role.Button) {
                                testing = true
                                testFeedback = null
                                errorMessage = null
                                scope.launch {
                                    try {
                                        val enteredSecrets = collectSecrets()
                                        val trimmedBase = if (isAzure) null else baseUrl.trim().ifEmpty { null }
                                        val trimmedModel = if (needsModel) model.trim().ifEmpty { null } else null
                                        val trimmedVoice = defaultVoice.trim().ifEmpty { null }
                                        when (target) {
                                            is TtsEditorTarget.EditServer -> if (enteredSecrets.isNotEmpty()) {
                                                val draft = InstanceSpeechServiceDraft(name.trim(), providerId, trimmedBase, trimmedModel, trimmedVoice, collectOptions(), enteredSecrets)
                                                requireNotNull(server).testSpeechServiceDraft(draft)
                                            } else {
                                                requireNotNull(server).testSpeechService(target.service.id)
                                            }
                                            is TtsEditorTarget.Create -> if (saveToServer && server != null) {
                                                val draft = InstanceSpeechServiceDraft(name.trim(), providerId, trimmedBase, trimmedModel, trimmedVoice, collectOptions(), enteredSecrets)
                                                server.testSpeechServiceDraft(draft)
                                            } else {
                                                deviceTtsStore.testDraft(draftDevice(), enteredSecrets)
                                            }
                                            is TtsEditorTarget.EditDevice -> {
                                                deviceTtsStore.testDraft(draftDevice(target.service.id, target.service.enabled), enteredSecrets)
                                            }
                                        }
                                        testFeedback = true to testOkMsg
                                    } catch (e: Exception) {
                                        testFeedback = false to (e.speechMessage(context, R.string.speech_test_failed))
                                    } finally {
                                        testing = false
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Outlined.GraphicEq, contentDescription = null, tint = colors.ink, modifier = Modifier.size(18.dp))
                            Text(
                                text = stringResource(if (testing) R.string.speech_testing else R.string.speech_test_connection),
                                fontSize = 15.sp,
                                color = colors.ink,
                            )
                        }
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            testFeedback?.let { (ok, _) ->
                                Icon(
                                    imageVector = if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (ok) Color(0xFF16A34A) else Color(0xFFDC2626),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    testFeedback?.let { (ok, msg) ->
                        Text(
                            text = msg,
                            fontSize = 12.5.sp,
                            color = if (ok) Color(0xFF16A34A) else Color(0xFFDC2626),
                            modifier = Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp),
                        )
                    }
                }

                errorMessage?.let { msg ->
                    Text(msg, fontSize = 12.5.sp, color = Color(0xFFDC2626), modifier = Modifier.padding(horizontal = 6.dp))
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}
