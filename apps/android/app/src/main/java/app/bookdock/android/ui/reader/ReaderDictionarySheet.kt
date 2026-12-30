package app.bookdock.android.ui.reader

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.bookdock.android.data.device.DictionaryServerGateway
import app.bookdock.android.data.device.DictionaryStore
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryResult
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPickerChevron
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.settings.DictionariesSettingsScreen
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Reader dictionary lookup sheet mirroring iOS `ReaderDictionarySheet.swift`.
 * Supports local MDX bundles, online extraction rules (direct or relayed),
 * external links, in-card `entry://` navigation history, pronunciation playback,
 * and Android `ACTION_PROCESS_TEXT` system dictionary fallback.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderDictionarySheet(
    selection: String,
    store: DictionaryStore,
    exportTempRoot: File,
    serverGateway: DictionaryServerGateway? = null,
    onDismiss: () -> Unit,
) {
    val wordTooLongText = stringResource(R.string.dict_word_too_long)
    val context = LocalContext.current
    val colors = BookdockTheme.colors
    val normalizedSelection = remember(selection) {
        selection.trim().replace(Regex("""\s+"""), " ")
    }
    var history by remember(normalizedSelection) { mutableStateOf(listOf(normalizedSelection)) }
    val word = history.lastOrNull().orEmpty()

    var enabledItems by remember(store) { mutableStateOf(store.enabledItems) }
    var selectedId by remember(store) {
        val last = store.last
        mutableStateOf(
            if (last != null && (last == "system" || store.enabledItems.any { it.id == last })) {
                last
            } else {
                store.enabledItems.firstOrNull()?.id
            },
        )
    }
    var output by remember { mutableStateOf<DictionaryOutput?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var fallbackUrl by remember { mutableStateOf<String?>(null) }
    var systemUnavailable by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(true) }
    var refreshLibrary by remember { mutableStateOf(true) }
    var requestNonce by remember { mutableIntStateOf(0) }
    var showSourceMenu by remember { mutableStateOf(false) }
    var showManageSettings by remember { mutableStateOf(false) }

    val currentItem = enabledItems.firstOrNull { it.id == selectedId }
    val isSystemSelected = selectedId == "system" || (selectedId != null && currentItem == null)
    val sourceTitle = when {
        isSystemSelected -> stringResource(R.string.dict_system_title)
        currentItem != null -> currentItem.name
        else -> stringResource(R.string.dict_single_title)
    }
    val systemTitle = stringResource(R.string.dict_system_title)

    fun startLookup(refresh: Boolean = false) {
        refreshLibrary = refresh
        output = null
        failure = null
        fallbackUrl = null
        systemUnavailable = false
        pending = true
        requestNonce += 1
    }

    fun selectSystemAndOpen() {
        selectedId = "system"
        store.rememberLast("system")
        startLookup()
    }

    LaunchedEffect(requestNonce, showManageSettings) {
        if (showManageSettings) return@LaunchedEffect
        val thisNonce = requestNonce
        try {
            if (word.isEmpty() || word.length > 500) {
                throw DictionaryFailure.Validation(wordTooLongText)
            }
            if (selectedId == null) {
                selectedId = store.last
            }
            if (selectedId == "system") {
                val opened = SystemTextLookup.openProcessText(context, word, systemTitle)
                systemUnavailable = !opened
                if (refreshLibrary) {
                    launch { runCatching { store.load(); enabledItems = store.enabledItems } }
                }
                return@LaunchedEffect
            }
            if (refreshLibrary && store.enabledItems.isEmpty()) {
                store.load()
                enabledItems = store.enabledItems
            }
            if (requestNonce != thisNonce) return@LaunchedEffect
            if (store.enabledItems.none { it.id == selectedId }) {
                selectedId = store.enabledItems.firstOrNull()?.id ?: "system"
            }
            if (selectedId == "system") {
                val opened = SystemTextLookup.openProcessText(context, word, systemTitle)
                systemUnavailable = !opened
                return@LaunchedEffect
            }
            val item = store.enabledItems.firstOrNull { it.id == selectedId } ?: return@LaunchedEffect
            if (refreshLibrary && store.enabledItems.isNotEmpty()) {
                launch {
                    runCatching {
                        store.load()
                        enabledItems = store.enabledItems
                    }
                }
            }
            val engine = store.engineFor(item)
            val result = store.lookup(item, word, engine) { link ->
                if (requestNonce == thisNonce) {
                    fallbackUrl = DictionaryResult(externalUrl = link).safeExternalUrl()
                }
            }
            val built = buildDictionaryOutput(result, engine, mdx = item.isMdx)
            store.checkContext()
            if (requestNonce != thisNonce) return@LaunchedEffect
            output = built
            store.rememberLast(item.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (requestNonce != thisNonce) return@LaunchedEffect
            failure = DictionaryErrorFormatter.message(context, e, currentItem)
            DictionaryErrorFormatter.fallbackUrl(e)?.let { fallbackUrl = it }
        } finally {
            if (requestNonce == thisNonce) pending = false
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Toolbar: Source picker pill + Done
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box {
                    val chooseSourceDesc = stringResource(R.string.dict_choose_source)
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surfaceMuted)
                            .clickable(role = Role.Button) { showSourceMenu = true }
                            .semantics { contentDescription = chooseSourceDesc }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = sourceTitle,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        BookdockPickerChevron()
                    }
                    BookdockPopupMenu(
                        expanded = showSourceMenu,
                        onDismissRequest = { showSourceMenu = false },
                    ) {
                        if (enabledItems.isNotEmpty()) {
                            enabledItems.forEach { item ->
                                BookdockMenuItem(
                                    text = item.name,
                                    selected = item.id == selectedId,
                                    onClick = {
                                        showSourceMenu = false
                                        selectedId = item.id
                                        startLookup()
                                    },
                                )
                            }
                            BookdockMenuDivider()
                        }
                        BookdockMenuItem(
                            text = stringResource(R.string.dict_system_title),
                            selected = isSystemSelected,
                            onClick = {
                                showSourceMenu = false
                                selectSystemAndOpen()
                            },
                        )
                        BookdockMenuDivider()
                        BookdockMenuItem(
                            text = stringResource(R.string.dict_manage),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                showSourceMenu = false
                                showManageSettings = true
                            },
                        )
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

            // Main definition card
            BookdockGroupedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                shape = BookdockShapeTokens.card,
            ) {
                // Card header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (history.size > 1) {
                        val backDesc = stringResource(R.string.action_back)
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceMuted)
                                .clickable(role = Role.Button) {
                                    history = history.dropLast(1)
                                    startLookup()
                                }
                                .semantics { contentDescription = backDesc },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = word,
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val headword = output?.result?.headword
                        if (!headword.isNullOrBlank() && headword != word) {
                            Text(
                                text = headword,
                                fontSize = 13.5.sp,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val extLink = output?.result?.safeExternalUrl()
                    if (output?.markup != null && extLink != null) {
                        val openDesc = stringResource(R.string.dict_open_in_browser)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    SystemTextLookup.openExternalUrl(context, extLink)
                                }
                                .semantics { contentDescription = openDesc },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                BookdockInsetDivider(startIndent = 14.dp)

                // Card body
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        pending -> {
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
                                    text = stringResource(R.string.dict_looking_up),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                        isSystemSelected -> {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (systemUnavailable) {
                                    Text(
                                        text = stringResource(R.string.dict_system_unavailable),
                                        fontSize = 13.5.sp,
                                        color = colors.inkSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        val ok = SystemTextLookup.openProcessText(context, word, systemTitle)
                                        systemUnavailable = !ok
                                    },
                                    enabled = word.isNotEmpty(),
                                    shape = BookdockShapeTokens.control,
                                    border = BorderStroke(0.5.dp, colors.cardBorder),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                                ) {
                                    Text(
                                        text = stringResource(R.string.dict_open_system),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                        failure != null -> {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = failure.orEmpty(),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                    textAlign = TextAlign.Center,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    OutlinedButton(
                                        onClick = { startLookup(refresh = true) },
                                        shape = BookdockShapeTokens.control,
                                        border = BorderStroke(0.5.dp, colors.cardBorder),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.action_retry),
                                            fontSize = 14.sp,
                                        )
                                    }
                                    val fb = fallbackUrl
                                    if (fb != null) {
                                        OutlinedButton(
                                            onClick = { SystemTextLookup.openExternalUrl(context, fb) },
                                            shape = BookdockShapeTokens.control,
                                            border = BorderStroke(0.5.dp, colors.cardBorder),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp),
                                            )
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                text = stringResource(R.string.dict_open_in_browser),
                                                fontSize = 14.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        output != null -> {
                            DictionaryResultView(
                                output = output!!,
                                domain = currentItem?.domain,
                                showInlineLink = false,
                                onNavigate = { target ->
                                    if (target != word) {
                                        val nextHistory = if (history.size >= 20) {
                                            history.take(1) + history.drop(2) + target
                                        } else {
                                            history + target
                                        }
                                        history = nextHistory
                                        startLookup()
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        else -> {
                            Text(
                                text = stringResource(R.string.dict_not_found),
                                fontSize = 14.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    if (showManageSettings) {
        val settingsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        BookdockSheet(
            onDismissRequest = {
                showManageSettings = false
                enabledItems = store.enabledItems
                startLookup(refresh = true)
            },
            sheetState = settingsSheetState,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f),
            ) {
                DictionariesSettingsScreen(
                    store = store,
                    exportTempRoot = exportTempRoot,
                    serverGateway = serverGateway,
                    backLabel = null,
                    onBack = {
                        showManageSettings = false
                        enabledItems = store.enabledItems
                        startLookup(refresh = true)
                    },
                )
            }
        }
    }
}
