package app.bookdock.android.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DevicePreferences
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.fetchAIStatus
import app.bookdock.android.data.server.fetchTranslationPreferences
import app.bookdock.android.data.server.saveTranslationPreferences
import app.bookdock.android.data.server.translateStream
import app.bookdock.android.model.InstanceAIStatus
import app.bookdock.android.model.ReaderServiceException
import app.bookdock.android.model.ReaderTranslationValidator
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.TranslationChannel
import app.bookdock.android.model.TranslationEngineChoice
import app.bookdock.android.model.TranslationLanguage
import app.bookdock.android.model.TranslationPreferences
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPickerChevron
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class ReaderTranslationHost(
    val prefs: DevicePreferences,
    val serverProvider: () -> BookDockServer?,
    val account: ServerAccount?,
    val aiStore: app.bookdock.android.data.device.ReaderAiStore? = null,
)

private object SystemTranslationLauncher {
    fun open(context: Context, text: String, chooserTitle: String): Boolean {
        val query = text.trim()
        if (query.isEmpty()) return false
        val translateIntent = Intent(Intent.ACTION_TRANSLATE).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching {
            val resolved = context.packageManager.queryIntentActivities(translateIntent, 0)
            if (resolved.isNotEmpty()) {
                val chooser = Intent.createChooser(translateIntent, chooserTitle).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(chooser)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (launched) return true
        return SystemTextLookup.openProcessText(context, query, chooserTitle)
    }
}

private fun buildInstanceEngines(status: InstanceAIStatus): List<TranslationEngineChoice.Instance> =
    status.models.mapNotNull { model ->
        if (!model.isTranslationEligible) return@mapNotNull null
        TranslationEngineChoice.Instance(
            modelId = model.id,
            destinationId = model.destinationId!!,
            label = model.name,
            upstreamModelId = model.upstreamModelId,
            provider = model.provider,
            connectionName = model.connectionName,
        )
    }

private fun groupAIEngines(
    engines: List<TranslationEngineChoice>,
): List<Pair<String?, List<TranslationEngineChoice>>> {
    val ai = engines.filter { it != TranslationEngineChoice.System }
    val order = mutableListOf<String>()
    val map = LinkedHashMap<String, MutableList<TranslationEngineChoice>>()
    val ungrouped = mutableListOf<TranslationEngineChoice>()
    for (engine in ai) {
        val group = engine.groupName
        if (group != null) {
            if (group !in map) order += group
            map.getOrPut(group) { mutableListOf() }.add(engine)
        } else {
            ungrouped += engine
        }
    }
    val result = mutableListOf<Pair<String?, List<TranslationEngineChoice>>>()
    for (name in order) {
        val list = map[name].orEmpty()
        if (list.isNotEmpty()) result.add(name to list)
    }
    if (ungrouped.isNotEmpty()) result.add(null to ungrouped)
    return result
}

/**
 * Unified translation sheet mirroring iOS `ReaderTranslationSheet.swift`.
 * - System translation uses Android `ACTION_TRANSLATE` / `ACTION_PROCESS_TEXT` popup (Option A).
 * - Instance AI translation streams directly inside the card via NDJSON.
 * - Device AI engine slot is reserved for the upcoming device-local AI assistant subsystem.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderTranslationSheet(
    selectionText: String,
    serverBookId: String?,
    host: ReaderTranslationHost,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val sourceText = remember(selectionText) { selectionText.trim() }

    val systemTitle = stringResource(R.string.trans_system_title)
    val defaultAiTitle = stringResource(R.string.trans_default_ai)
    val textTooLongErr = stringResource(R.string.trans_text_too_long)
    val sourceUnavailableErr = stringResource(R.string.trans_source_unavailable)
    val savePrefsFailedErr = stringResource(R.string.trans_save_prefs_failed)

    val server = remember(host.account) { host.serverProvider() }
    val initialState = remember(host.account) {
        val savedId = host.prefs.loadTranslationEngineId()
        var lang = TranslationLanguage.fromStoredCode(host.prefs.loadTranslationTargetLang())
            ?: TranslationLanguage.SIMPLIFIED_CHINESE
        val list = mutableListOf<TranslationEngineChoice>(TranslationEngineChoice.System)
        runCatching { host.aiStore?.deviceOptions(host.account) }.getOrNull()?.forEach { opt ->
            val dest = opt.destination as? app.bookdock.android.model.ReaderAiDestination.Device ?: return@forEach
            list += TranslationEngineChoice.Device(
                connectionId = dest.connectionId,
                deviceModelId = dest.modelId,
                destinationId = dest.destinationId,
                label = opt.name,
                upstreamModelId = dest.upstreamId,
                connectionName = opt.connectionName,
            )
        }
        var selected: TranslationEngineChoice? = list.firstOrNull { it.id == savedId }
        var loadedAccount: ServerAccount? = null
        val cachedStatus = server?.cachedAIStatus
        val cachedPrefs = server?.cachedTranslationPreferences
        if (server != null && host.account != null && cachedStatus != null) {
            list += buildInstanceEngines(cachedStatus)
            loadedAccount = host.account
            if (selected == null && savedId.startsWith("instance:")) {
                val preferredId = if (savedId == TranslationEngineChoice.InstanceDefault.id &&
                    cachedPrefs?.channel?.modelId != null
                ) {
                    "instance:${cachedPrefs.channel.modelId}"
                } else savedId
                val preferred = list.firstOrNull { it.id == preferredId }
                if (preferred != null) {
                    selected = preferred
                    TranslationLanguage.fromStoredCode(cachedPrefs?.targetLang)?.let { lang = it }
                } else if (cachedPrefs != null) {
                    selected = list.firstOrNull { it.isInstance } ?: list.firstOrNull()
                }
            }
        }
        Triple(list, selected, lang to loadedAccount)
    }

    var engines by remember(host.account) { mutableStateOf<List<TranslationEngineChoice>>(initialState.first) }
    var selectedEngine by remember(host.account) { mutableStateOf(initialState.second) }
    var targetLang by remember(host.account) { mutableStateOf(initialState.third.first) }
    var loadedAccount by remember(host.account) { mutableStateOf(initialState.third.second) }
    var loadingEngines by remember(host.account) { mutableStateOf(initialState.second == null) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    var instanceStatusFailed by remember { mutableStateOf(false) }

    var translating by remember { mutableStateOf(false) }
    var translatedText by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var preferenceError by remember { mutableStateOf<String?>(null) }
    var preferenceWriteNonce by remember { mutableIntStateOf(0) }
    var systemUnavailable by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    var showEngineMenu by remember { mutableStateOf(false) }
    var showLangMenu by remember { mutableStateOf(false) }
    var attemptNonce by remember { mutableIntStateOf(0) }
    var translateJob by remember { mutableStateOf<Job?>(null) }
    var copiedJob by remember { mutableStateOf<Job?>(null) }

    fun displayLabel(engine: TranslationEngineChoice): String = when (engine) {
        TranslationEngineChoice.System -> systemTitle
        TranslationEngineChoice.InstanceDefault -> defaultAiTitle
        else -> engine.label
    }

    fun errorMessageFor(error: Throwable): String = when (error) {
        is ReaderServiceException.InvalidInput -> textTooLongErr
        is ReaderServiceException.Unavailable -> sourceUnavailableErr
        is ReaderServiceException.Instance -> error.serverMessage.ifBlank { sourceUnavailableErr }
        else -> error.message?.takeIf { it.isNotBlank() } ?: sourceUnavailableErr
    }

    fun cancelTranslation() {
        attemptNonce += 1
        translateJob?.cancel()
        translateJob = null
        translating = false
    }

    fun saveInstancePreferences() {
        val writeNonce = preferenceWriteNonce + 1
        preferenceWriteNonce = writeNonce
        preferenceError = null
        val engine = selectedEngine ?: return
        val account = loadedAccount ?: return
        val activeServer = server ?: return
        if (!engine.isInstance || activeServer.account != account) return
        val prefsPayload = TranslationPreferences(
            targetLang = targetLang.code,
            channel = TranslationChannel(kind = "ai", modelId = engine.modelId),
        )
        scope.launch {
            try {
                activeServer.saveTranslationPreferences(prefsPayload, account)
                if (preferenceWriteNonce == writeNonce &&
                    selectedEngine == engine &&
                    host.prefs.loadTranslationEngineId() == engine.id
                ) {
                    host.prefs.saveTranslationEngineId(TranslationEngineChoice.InstanceDefault.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (preferenceWriteNonce == writeNonce && activeServer.account == account) {
                    preferenceError = savePrefsFailedErr
                }
            }
        }
    }

    fun triggerTranslation() {
        cancelTranslation()
        copiedJob?.cancel()
        copied = false
        translatedText = ""
        errorMessage = null
        systemUnavailable = false
        val engine = selectedEngine ?: return
        if (engine == TranslationEngineChoice.System) return
        try {
            ReaderTranslationValidator.validateText(sourceText)
        } catch (e: Throwable) {
            errorMessage = errorMessageFor(e)
            return
        }
        val activeServer = server
        val account = if (engine.isInstance) loadedAccount else null
        if (engine.isInstance && (activeServer == null || account == null || activeServer.account != account)) {
            errorMessage = sourceUnavailableErr
            return
        }
        val thisAttempt = attemptNonce + 1
        attemptNonce = thisAttempt
        translating = true
        translateJob = scope.launch {
            try {
                when (engine) {
                    is TranslationEngineChoice.Instance, TranslationEngineChoice.InstanceDefault -> {
                        val destId = (engine as? TranslationEngineChoice.Instance)?.destinationId
                        val result = activeServer!!.translateStream(
                            text = sourceText,
                            bookId = serverBookId,
                            preferences = TranslationPreferences(
                                targetLang = targetLang.code,
                                channel = TranslationChannel(kind = "ai", modelId = engine.modelId),
                            ),
                            expectedAccount = account!!,
                            destinationId = destId,
                            onUpdate = { partial ->
                                if (attemptNonce == thisAttempt) {
                                    translatedText = partial
                                }
                            },
                        )
                        if (attemptNonce == thisAttempt) {
                            translatedText = result
                        }
                    }
                    is TranslationEngineChoice.Device -> {
                        val aiStore = host.aiStore ?: throw ReaderServiceException.Unavailable()
                        val conn = aiStore.deviceConfiguration().connections.firstOrNull {
                            it.id == engine.connectionId && it.destination == engine.destinationId
                        } ?: throw ReaderServiceException.Unavailable()
                        val upstream = engine.upstreamModelId ?: throw ReaderServiceException.Unavailable()
                        val result = aiStore.provider.streamTranslation(
                            connection = conn,
                            model = upstream,
                            text = sourceText,
                            targetLangLabel = targetLang.label,
                            onUpdate = { partial ->
                                if (attemptNonce == thisAttempt) {
                                    translatedText = partial
                                }
                            },
                        )
                        if (attemptNonce == thisAttempt) {
                            translatedText = result
                        }
                    }
                    TranslationEngineChoice.System -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (attemptNonce == thisAttempt) {
                    errorMessage = errorMessageFor(e)
                }
            } finally {
                if (attemptNonce == thisAttempt) {
                    translating = false
                    if (account != null && activeServer?.account != account) {
                        translatedText = ""
                        errorMessage = sourceUnavailableErr
                    }
                }
            }
        }
    }

    fun applyInstanceOptions(status: InstanceAIStatus, prefs: TranslationPreferences?, account: ServerAccount) {
        val savedId = host.prefs.loadTranslationEngineId()
        val deviceEngines = runCatching { host.aiStore?.deviceOptions(host.account) }.getOrNull()?.mapNotNull { opt ->
            val dest = opt.destination as? app.bookdock.android.model.ReaderAiDestination.Device ?: return@mapNotNull null
            TranslationEngineChoice.Device(
                connectionId = dest.connectionId,
                deviceModelId = dest.modelId,
                destinationId = dest.destinationId,
                label = opt.name,
                upstreamModelId = dest.upstreamId,
                connectionName = opt.connectionName,
            )
        }.orEmpty()
        val list = listOf<TranslationEngineChoice>(TranslationEngineChoice.System) + deviceEngines + buildInstanceEngines(status)
        loadedAccount = account
        engines = list

        val current = selectedEngine
        if (current != null && current.isInstance && current !in list) {
            selectedEngine = null
            errorMessage = null
            translatedText = ""
            cancelTranslation()
            return
        }
        if (selectedEngine == null && savedId.startsWith("instance:")) {
            val preferredId = if (savedId == TranslationEngineChoice.InstanceDefault.id &&
                prefs?.channel?.modelId != null
            ) {
                "instance:${prefs.channel.modelId}"
            } else savedId
            val preferred = list.firstOrNull { it.id == preferredId }
            if (preferred != null) {
                selectedEngine = preferred
                TranslationLanguage.fromStoredCode(prefs?.targetLang)?.let { targetLang = it }
                triggerTranslation()
            } else if (prefs != null) {
                selectedEngine = list.firstOrNull { it.isInstance } ?: list.firstOrNull()
                triggerTranslation()
            }
        }
    }

    LaunchedEffect(loadGeneration, host.account) {
        if (selectedEngine == null) loadingEngines = true
        try {
            val savedId = host.prefs.loadTranslationEngineId()
            if (selectedEngine == null && savedId == TranslationEngineChoice.System.id) {
                selectedEngine = TranslationEngineChoice.System
            }
            if (selectedEngine != null && selectedEngine != TranslationEngineChoice.System && translateJob == null && translatedText.isEmpty()) {
                triggerTranslation()
            }
            val activeServer = server ?: return@LaunchedEffect
            val account = host.account ?: return@LaunchedEffect
            val status = runCatching { activeServer.fetchAIStatus(force = loadGeneration > 0) }.getOrNull()
            if (activeServer.account != account) return@LaunchedEffect
            instanceStatusFailed = status == null
            if (status == null) return@LaunchedEffect
            val prefs = runCatching { activeServer.fetchTranslationPreferences(force = false) }.getOrNull()
            if (activeServer.account != account) return@LaunchedEffect
            instanceStatusFailed = prefs == null && savedId.startsWith("instance:")
            applyInstanceOptions(status, prefs, account)
        } finally {
            loadingEngines = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cancelTranslation()
            copiedJob?.cancel()
        }
    }

    val usesSystemPopup = selectedEngine == TranslationEngineChoice.System
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.68f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Toolbar: engine picker + Done
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box {
                    val engineA11y = stringResource(R.string.trans_engine_a11y)
                    val current = selectedEngine
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surfaceMuted)
                            .clickable(enabled = engines.isNotEmpty(), role = Role.Button) { showEngineMenu = true }
                            .semantics { contentDescription = engineA11y }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (current != null) {
                            Icon(
                                imageVector = if (current == TranslationEngineChoice.System) {
                                    Icons.Outlined.Translate
                                } else {
                                    Icons.Outlined.AutoAwesome
                                },
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Text(
                            text = current?.let(::displayLabel) ?: stringResource(R.string.trans_choose_source),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BookdockPickerChevron()
                    }
                    BookdockPopupMenu(
                        expanded = showEngineMenu,
                        onDismissRequest = { showEngineMenu = false },
                    ) {
                        if (engines.contains(TranslationEngineChoice.System)) {
                            BookdockMenuItem(
                                text = systemTitle,
                                selected = selectedEngine == TranslationEngineChoice.System,
                                onClick = {
                                    showEngineMenu = false
                                    if (selectedEngine != TranslationEngineChoice.System) {
                                        selectedEngine = TranslationEngineChoice.System
                                        host.prefs.saveTranslationEngineId(TranslationEngineChoice.System.id)
                                        triggerTranslation()
                                    }
                                },
                            )
                        }
                        val groups = remember(engines) { groupAIEngines(engines) }
                        groups.forEach { (groupName, items) ->
                            BookdockMenuDivider()
                            if (groupName != null && groups.size > 1) {
                                Text(
                                    text = groupName,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                                )
                            }
                            items.forEach { engine ->
                                BookdockMenuItem(
                                    text = displayLabel(engine),
                                    selected = engine == selectedEngine,
                                    onClick = {
                                        showEngineMenu = false
                                        if (selectedEngine != engine) {
                                            selectedEngine = engine
                                            host.prefs.saveTranslationEngineId(engine.id)
                                            saveInstancePreferences()
                                            triggerTranslation()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.action_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            // Main translation card
            BookdockGroupedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = BookdockShapeTokens.card,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        selectedEngine == null && loadingEngines -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.inkSecondary,
                                )
                                Text(
                                    text = stringResource(R.string.trans_loading_sources),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                        selectedEngine == null && errorMessage == null -> {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        if (instanceStatusFailed) R.string.trans_instance_load_failed
                                        else R.string.trans_source_unavailable,
                                    ),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                    textAlign = TextAlign.Center,
                                )
                                if (engines.isNotEmpty()) {
                                    Text(
                                        text = stringResource(R.string.trans_choose_available),
                                        fontSize = 13.5.sp,
                                        color = colors.inkSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                if (instanceStatusFailed) {
                                    OutlinedButton(
                                        onClick = { loadGeneration += 1 },
                                        shape = BookdockShapeTokens.control,
                                        border = BorderStroke(0.5.dp, colors.cardBorder),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                                    ) {
                                        Text(stringResource(R.string.trans_reload_sources), fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                        usesSystemPopup -> {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (systemUnavailable) {
                                    Text(
                                        text = stringResource(R.string.trans_system_unavailable),
                                        fontSize = 13.5.sp,
                                        color = colors.inkSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val ok = SystemTranslationLauncher.open(context, sourceText, systemTitle)
                                        systemUnavailable = !ok
                                    },
                                    enabled = sourceText.isNotEmpty(),
                                    shape = BookdockShapeTokens.control,
                                    border = BorderStroke(0.5.dp, colors.cardBorder),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Translate,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.trans_open_system),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                        translatedText.isNotEmpty() -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = translatedText,
                                        fontSize = 15.5.sp,
                                        lineHeight = 23.sp,
                                        color = colors.ink,
                                    )
                                }
                                if (translating) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 1.8.dp,
                                            color = colors.inkSecondary,
                                        )
                                        Text(
                                            text = stringResource(R.string.trans_translating),
                                            fontSize = 13.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                } else if (errorMessage != null) {
                                    Text(
                                        text = errorMessage.orEmpty(),
                                        fontSize = 13.sp,
                                        color = colors.inkSecondary,
                                    )
                                    TranslationRecoveryButtons(
                                        isInstance = selectedEngine?.isInstance == true,
                                        loadingEngines = loadingEngines,
                                        onRetry = { triggerTranslation() },
                                        onReload = { loadGeneration += 1 },
                                    )
                                }
                            }
                        }
                        translating -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.inkSecondary,
                                )
                                Text(
                                    text = stringResource(R.string.trans_translating),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                        errorMessage != null -> {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = errorMessage.orEmpty(),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                    textAlign = TextAlign.Center,
                                )
                                TranslationRecoveryButtons(
                                    isInstance = selectedEngine?.isInstance == true,
                                    loadingEngines = loadingEngines,
                                    onRetry = { triggerTranslation() },
                                    onReload = { loadGeneration += 1 },
                                )
                            }
                        }
                        else -> {
                            OutlinedButton(
                                onClick = { triggerTranslation() },
                                enabled = selectedEngine != null,
                                shape = BookdockShapeTokens.control,
                                border = BorderStroke(0.5.dp, colors.cardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                            ) {
                                Text(
                                    text = stringResource(R.string.trans_start),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }

                // Inline preference save failure row
                preferenceError?.let { prefErr ->
                    BookdockInsetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = prefErr,
                            fontSize = 12.5.sp,
                            color = colors.inkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.action_retry),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { saveInstancePreferences() }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                // Footer controls (hidden for external system popup)
                if (!usesSystemPopup) {
                    BookdockInsetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box {
                            val langA11y = stringResource(R.string.trans_target_lang_a11y)
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceMuted)
                                    .clickable(role = Role.Button) { showLangMenu = true }
                                    .semantics { contentDescription = langA11y }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = targetLang.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink,
                                    maxLines = 1,
                                )
                                BookdockPickerChevron()
                            }
                            BookdockPopupMenu(
                                expanded = showLangMenu,
                                onDismissRequest = { showLangMenu = false },
                            ) {
                                TranslationLanguage.entries.forEach { option ->
                                    BookdockMenuItem(
                                        text = option.label,
                                        selected = option == targetLang,
                                        onClick = {
                                            showLangMenu = false
                                            if (option != targetLang) {
                                                targetLang = option
                                                host.prefs.saveTranslationTargetLang(option.code)
                                                saveInstancePreferences()
                                                triggerTranslation()
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (translating) {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceMuted)
                                        .clickable(role = Role.Button) { cancelTranslation() }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Stop,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.trans_stop),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                    )
                                }
                            } else {
                                if (translatedText.isNotEmpty()) {
                                    val copyDesc = stringResource(R.string.trans_copy)
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText("Bookdock", translatedText))
                                                copied = true
                                                copiedJob?.cancel()
                                                copiedJob = scope.launch {
                                                    delay(1500)
                                                    copied = false
                                                }
                                            }
                                            .semantics { contentDescription = copyDesc },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                if (selectedEngine != null) {
                                    val retranslateDesc = stringResource(R.string.trans_retranslate)
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) { triggerTranslation() }
                                            .semantics { contentDescription = retranslateDesc },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Refresh,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun TranslationRecoveryButtons(
    isInstance: Boolean,
    loadingEngines: Boolean,
    onRetry: () -> Unit,
    onReload: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onRetry,
            shape = BookdockShapeTokens.control,
            border = BorderStroke(0.5.dp, colors.cardBorder),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
        ) {
            Text(stringResource(R.string.action_retry), fontSize = 13.5.sp)
        }
        if (isInstance) {
            OutlinedButton(
                onClick = onReload,
                enabled = !loadingEngines,
                shape = BookdockShapeTokens.control,
                border = BorderStroke(0.5.dp, colors.cardBorder),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
            ) {
                Text(stringResource(R.string.trans_reload_sources), fontSize = 13.5.sp)
            }
        }
    }
}
