package app.bookdock.android.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.ReadingOrderSync
import app.bookdock.android.data.device.DeviceBookImporter
import app.bookdock.android.data.device.DeviceTocPattern
import app.bookdock.android.data.device.DeviceTocRule
import app.bookdock.android.data.device.DeviceTocSelection
import app.bookdock.android.data.device.DeviceTxtChapter
import app.bookdock.android.data.device.InstanceTocRule
import app.bookdock.android.data.device.ReadingRuleValidationException
import app.bookdock.android.data.device.ReadingRulesStore
import app.bookdock.android.data.device.RuleResource
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.settings.TocRuleEditorSheet
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private sealed interface RebuildMode {
    data object Auto : RebuildMode
    data class Rule(val id: String) : RebuildMode
    data object Custom : RebuildMode
}

private data class RebuildRuleOption(
    val id: String,
    val name: String,
    val patterns: List<DeviceTocPattern>,
)

/**
 * TXT chapter rebuild sheet mirroring iOS `BookTocRebuildSheet` (`Features/Library/BookTocRebuildSheet.swift`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookTocRebuildSheet(
    item: LibraryBookItem,
    store: ReadingRulesStore,
    importer: DeviceBookImporter,
    orderSync: ReadingOrderSync,
    account: ServerAccount?,
    serverProvider: () -> BookDockServer?,
    isOwner: Boolean,
    onApplied: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val isDevice = item is LibraryBookItem.Device
    val customRuleLabel = stringResource(R.string.toc_rule_custom_label)
    val opFailedMsg = stringResource(R.string.toc_rule_operation_failed)

    var rules by remember { mutableStateOf<List<RebuildRuleOption>>(emptyList()) }
    var loadingRules by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf<RebuildMode>(RebuildMode.Auto) }
    var customPatterns by remember { mutableStateOf(listOf(DeviceTocPattern(level = 1, regex = ""))) }
    var showCustomEditor by remember { mutableStateOf(false) }
    var ruleListRevision by remember { mutableIntStateOf(0) }

    var previewRequestSeq by remember { mutableIntStateOf(0) }
    var previewing by remember { mutableStateOf(true) }
    var previewReady by remember { mutableStateOf(false) }
    var previewChapters by remember { mutableStateOf<List<DeviceTxtChapter>>(emptyList()) }
    var totalChapters by remember { mutableIntStateOf(0) }
    var currentTotalChapters by remember { mutableIntStateOf(0) }
    var isFallback by remember { mutableStateOf(false) }
    var previewedDeviceSelection by remember { mutableStateOf<DeviceTocSelection?>(null) }
    var applying by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val hasValidCustomPatterns = customPatterns.any { it.regex.trim().isNotEmpty() }
    val canApply = previewReady && !applying

    val levelCounts = remember(previewChapters) {
        previewChapters.groupingBy { it.level }.eachCount().toSortedMap().entries.toList()
    }

    fun requestPreview(nextMode: RebuildMode) {
        mode = nextMode
        errorMessage = null
        previewReady = false
        previewedDeviceSelection = null
        previewChapters = emptyList()
        totalChapters = 0
        currentTotalChapters = 0
        isFallback = false
        previewing = nextMode != RebuildMode.Custom || hasValidCustomPatterns
        if (previewing) previewRequestSeq += 1
    }

    fun showRules(remote: List<InstanceTocRule>) {
        val selectedId = (mode as? RebuildMode.Rule)?.id
        val previous = rules.firstOrNull { it.id == selectedId }
        rules = if (isDevice) {
            val device = store.seededDeviceRules()
            val local = ReadingRulesStore.deduplicatedLocalToc(device.toc, remote)
            val merged = ReadingRulesStore.mergedRules(
                device = local.filter { it.enabled || it.id in device.uploadedToc }
                    .map { RebuildRuleOption(it.id, it.name, it.patterns) },
                accountRules = remote.filter { it.enabled }
                    .map { RebuildRuleOption(it.id, it.name, it.patterns) },
                uploads = device.uploadedToc,
                account = account,
                idOf = { it.id },
            )
            store.orderedRules(merged, RuleResource.TOC, account, orderSync) { it.id }
        } else {
            remote.filter { it.enabled }.map { RebuildRuleOption(it.id, it.name, it.patterns) }
        }
        if (selectedId != null) {
            val current = rules.firstOrNull { it.id == selectedId }
            if (current == null || current != previous) {
                requestPreview(if (current == null) RebuildMode.Auto else RebuildMode.Rule(selectedId))
            }
        }
    }

    fun buildDeviceSelection(): DeviceTocSelection = when (val m = mode) {
        RebuildMode.Auto -> DeviceTocSelection(patterns = null, label = null, auto = true)
        is RebuildMode.Rule -> {
            val opt = rules.firstOrNull { it.id == m.id }
            DeviceTocSelection(patterns = opt?.patterns, label = opt?.name, auto = false)
        }
        RebuildMode.Custom -> DeviceTocSelection(patterns = customPatterns, label = customRuleLabel, auto = false)
    }

    fun buildServerFields(): JSONObject = when (val m = mode) {
        RebuildMode.Auto -> JSONObject().put("tocRuleId", JSONObject.NULL)
        is RebuildMode.Rule -> JSONObject().put("tocRuleId", m.id)
        RebuildMode.Custom -> JSONObject().put(
            "customPatterns",
            JSONArray().apply { customPatterns.forEach { put(it.toJson()) } },
        )
    }

    LaunchedEffect(account) {
        val server = serverProvider()
        val cached = account?.let { store.cachedTocRules(it) }.orEmpty()
        showRules(cached)
        if (previewRequestSeq == 0) requestPreview(mode)
        if (server == null || account == null) return@LaunchedEffect
        loadingRules = rules.isEmpty()
        val revSnapshot = ruleListRevision
        try {
            val remote = server.tocRules()
            if (serverProvider() === server && server.account == account && revSnapshot == ruleListRevision) {
                store.saveCatalogJson(
                    RuleResource.TOC,
                    account,
                    JSONArray().apply { remote.forEach { put(it.toJson()) } },
                )
                showRules(remote)
            }
        } catch (e: ServerException) {
            if (e.isPermissionOrMissing && serverProvider() === server && server.account == account && revSnapshot == ruleListRevision) {
                showRules(emptyList())
            }
        } catch (_: Exception) {
            // Keep cached + device rules usable.
        } finally {
            loadingRules = false
        }
    }

    LaunchedEffect(previewRequestSeq) {
        val seq = previewRequestSeq
        if (seq == 0) return@LaunchedEffect
        previewing = true
        try {
            when (item) {
                is LibraryBookItem.Device -> {
                    val selection = buildDeviceSelection()
                    val chapters = importer.convertTxt(item.book.id, selection, apply = false)
                    if (seq != previewRequestSeq) return@LaunchedEffect
                    previewedDeviceSelection = selection
                    previewChapters = chapters
                    totalChapters = chapters.size
                    previewReady = true
                }
                is LibraryBookItem.Server -> {
                    val server = serverProvider() ?: throw ReadingRuleValidationException.Unavailable()
                    val fields = buildServerFields()
                        .put("limit", 1000)
                        .put("offset", 0)
                    val response = server.rebuildServerToc(
                        bookId = item.book.id,
                        libraryId = item.book.sharedLibraryId,
                        workId = if (item.book.sharedLibraryId != null) item.book.id else null,
                        linkId = item.book.libraryVersionLinkId,
                        preview = true,
                        fields = fields,
                    )
                    if (seq != previewRequestSeq || serverProvider() !== server || server.account != account) return@LaunchedEffect
                    val parsed = ReadingRulesStore.parseServerTocPreview(response)
                    previewChapters = parsed.chapters
                    totalChapters = parsed.totalChapters
                    currentTotalChapters = parsed.currentTotalChapters
                    isFallback = parsed.fallback
                    previewReady = true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (seq == previewRequestSeq) errorMessage = e.message ?: opFailedMsg
        } finally {
            if (seq == previewRequestSeq) previewing = false
        }
    }

    BookdockSheet(
        onDismissRequest = { if (!applying) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = if (applying) colors.inkTertiary else colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(CircleShape)
                        .clickable(enabled = !applying, role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Text(
                    text = stringResource(R.string.toc_rebuild_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    text = stringResource(if (applying) R.string.toc_rebuild_applying else R.string.toc_rebuild_apply),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canApply) Color(0xFF007AFF) else colors.inkTertiary,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(CircleShape)
                        .clickable(enabled = canApply, role = Role.Button) {
                            scope.launch {
                                errorMessage = null
                                applying = true
                                try {
                                    when (item) {
                                        is LibraryBookItem.Device -> {
                                            val selection = previewedDeviceSelection
                                                ?: throw ReadingRuleValidationException.InvalidInput()
                                            importer.convertTxt(item.book.id, selection, apply = true)
                                        }
                                        is LibraryBookItem.Server -> {
                                            val server = serverProvider()
                                                ?: throw ReadingRuleValidationException.Unavailable()
                                            server.rebuildServerToc(
                                                bookId = item.book.id,
                                                libraryId = item.book.sharedLibraryId,
                                                workId = if (item.book.sharedLibraryId != null) item.book.id else null,
                                                linkId = item.book.libraryVersionLinkId,
                                                preview = false,
                                                fields = buildServerFields(),
                                            )
                                        }
                                    }
                                    onApplied()
                                    onDismiss()
                                } catch (e: Exception) {
                                    errorMessage = e.message ?: opFailedMsg
                                } finally {
                                    applying = false
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Mode selection section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.toc_rebuild_mode_section),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    BookdockGroupedCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            RebuildRuleRow(
                                title = stringResource(R.string.toc_rebuild_auto),
                                subtitle = stringResource(R.string.toc_rebuild_auto_subtitle),
                                selected = mode == RebuildMode.Auto,
                                enabled = !applying,
                                onClick = { requestPreview(RebuildMode.Auto) },
                            )
                            if (loadingRules && rules.isEmpty()) {
                                BookdockInsetDivider(startIndent = 16.dp)
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                }
                            } else {
                                rules.forEach { option ->
                                    BookdockInsetDivider(startIndent = 16.dp)
                                    RebuildRuleRow(
                                        title = option.name,
                                        selected = mode == RebuildMode.Rule(option.id),
                                        enabled = !applying,
                                        onClick = { requestPreview(RebuildMode.Rule(option.id)) },
                                    )
                                }
                            }
                            BookdockInsetDivider(startIndent = 16.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(enabled = !applying, role = Role.Button) {
                                        showCustomEditor = true
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = stringResource(R.string.toc_rebuild_custom),
                                        fontSize = 15.sp,
                                        color = colors.ink,
                                    )
                                    if (hasValidCustomPatterns) {
                                        Text(
                                            text = stringResource(R.string.toc_rebuild_custom_levels_fmt, customPatterns.size),
                                            fontSize = 12.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                }
                                if (mode == RebuildMode.Custom) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.inkTertiary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Preview section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.toc_rebuild_preview_section),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                        )
                        if (totalChapters > 0) {
                            Text(
                                text = if (currentTotalChapters > 0) {
                                    stringResource(R.string.toc_rebuild_count_compare_fmt, currentTotalChapters, totalChapters)
                                } else {
                                    stringResource(R.string.toc_rebuild_count_fmt, totalChapters)
                                },
                                fontSize = 12.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                color = colors.inkSecondary,
                            )
                        }
                    }
                    if (levelCounts.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            levelCounts.forEach { (level, count) ->
                                Text(
                                    text = "L$level: $count",
                                    fontSize = 11.5.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    color = colors.inkSecondary,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceMuted)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    BookdockGroupedCard {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            when {
                                previewing -> {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    }
                                }
                                previewChapters.isEmpty() -> {
                                    Text(
                                        text = stringResource(R.string.toc_rebuild_no_preview),
                                        fontSize = 14.sp,
                                        color = colors.inkSecondary,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                                else -> {
                                    if (isFallback) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.WarningAmber,
                                                contentDescription = null,
                                                tint = Color(0xFFD97706),
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = stringResource(R.string.toc_rebuild_fallback_warning),
                                                fontSize = 12.5.sp,
                                                color = Color(0xFFD97706),
                                            )
                                        }
                                        BookdockInsetDivider(startIndent = 16.dp)
                                    }
                                    previewChapters.forEachIndexed { index, ch ->
                                        if (index > 0) BookdockInsetDivider(startIndent = 16.dp)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = ch.title,
                                                fontSize = 14.sp,
                                                color = colors.ink,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(start = ((ch.level - 1).coerceAtLeast(0) * 14).dp),
                                            )
                                            ch.wordCount?.let { wc ->
                                                Text(
                                                    text = stringResource(R.string.toc_rebuild_word_count_fmt, wc),
                                                    fontSize = 12.sp,
                                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                                    color = colors.inkSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage ?: "",
                        fontSize = 13.sp,
                        color = colors.destructive,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showCustomEditor) {
        TocRuleEditorSheet(
            initialPatterns = customPatterns,
            allowBookCustomOnly = true,
            reusableRuleTitle = stringResource(
                if (isDevice) R.string.toc_rule_save_device else R.string.toc_rule_save_global,
            ),
            initialAvailability = if (!isDevice && isOwner) "user" else null,
            onDismiss = { showCustomEditor = false },
            onTestPatterns = { patterns ->
                when (item) {
                    is LibraryBookItem.Device -> {
                        importer.convertTxt(
                            item.book.id,
                            DeviceTocSelection(patterns = patterns, label = customRuleLabel, auto = false),
                            apply = false,
                        )
                    }
                    is LibraryBookItem.Server -> {
                        val server = serverProvider() ?: throw ReadingRuleValidationException.Unavailable()
                        val response = server.rebuildServerToc(
                            bookId = item.book.id,
                            libraryId = item.book.sharedLibraryId,
                            workId = if (item.book.sharedLibraryId != null) item.book.id else null,
                            linkId = item.book.libraryVersionLinkId,
                            preview = true,
                            fields = JSONObject()
                                .put("customPatterns", JSONArray().apply { patterns.forEach { put(it.toJson()) } })
                                .put("limit", 1000)
                                .put("offset", 0),
                        )
                        ReadingRulesStore.parseServerTocPreview(response).chapters
                    }
                }
            },
            onSave = { name, patterns, saveAsGlobal, availability ->
                if (!saveAsGlobal || name.isNullOrBlank()) {
                    customPatterns = patterns
                    requestPreview(RebuildMode.Custom)
                } else {
                    val option = if (isDevice) {
                        val created = DeviceTocRule(
                            id = UUID.randomUUID().toString(),
                            name = name.trim(),
                            enabled = true,
                            patterns = patterns,
                        )
                        withContext(Dispatchers.IO) {
                            store.editDeviceRules { it.copy(toc = it.toc + created) }
                        }
                        RebuildRuleOption(created.id, created.name, created.patterns)
                    } else {
                        val server = serverProvider() ?: throw ReadingRuleValidationException.Unavailable()
                        val created = server.createTocRule(
                            name = name.trim(),
                            patterns = patterns,
                            enabled = true,
                            availability = availability,
                        )
                        ruleListRevision += 1
                        RebuildRuleOption(created.id, created.name, created.patterns)
                    }
                    if (rules.none { it.id == option.id }) rules = rules + option
                    requestPreview(RebuildMode.Rule(option.id))
                }
            },
        )
    }
}

@Composable
private fun RebuildRuleRow(
    title: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
