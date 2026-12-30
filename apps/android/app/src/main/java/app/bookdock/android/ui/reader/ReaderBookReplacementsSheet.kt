package app.bookdock.android.ui.reader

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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.ReaderReplacementRule
import app.bookdock.android.model.ReaderChapter
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwipeAction
import app.bookdock.android.ui.components.BookdockSwipeActionRow
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.settings.ReplacementBadgeTone
import app.bookdock.android.ui.settings.ReplacementRuleBadge
import app.bookdock.android.ui.settings.ReplacementRuleDraft
import app.bookdock.android.ui.settings.ReplacementRuleEditorSheet
import app.bookdock.android.ui.settings.ReplacementRuleMatchPreview
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

/**
 * In-reader book replacements management sheet mirroring iOS `ReaderBookReplacementsView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderBookReplacementsSheet(
    bookId: String,
    isServerBook: Boolean = true,
    rules: List<ReaderReplacementRule>,
    chapters: List<ReaderChapter>,
    matchCounts: Map<String, Int>,
    readerReady: Boolean,
    canEditBookRules: Boolean,
    canPublishToInstance: Boolean,
    onToggleOverride: suspend (ReaderReplacementRule, Boolean?) -> Unit,
    onToggleBookRule: suspend (ReaderReplacementRule, Boolean) -> Unit,
    onSaveRule: suspend (ReaderReplacementRule?, ReplacementRuleDraft) -> Unit,
    onDeleteRule: suspend (ReaderReplacementRule) -> Unit,
    onJumpToPoint: (String, Int?, String?) -> Unit,
    onLoadCounts: suspend () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val opFailedMsg = stringResource(R.string.toc_rule_operation_failed)

    var busy by remember { mutableStateOf(false) }
    var creatingNew by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<ReaderReplacementRule?>(null) }
    var pendingDelete by remember { mutableStateOf<ReaderReplacementRule?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val chapterIndexByHref = remember(chapters) {
        buildMap {
            chapters.forEachIndexed { idx, ch -> putIfAbsent(ch.href, idx) }
        }
    }
    val bookRules = remember(rules) {
        rules.filter { it.matchType == "pattern" && !it.bookId.isNullOrEmpty() }
            .sortedByDescending { it.createdAt ?: 0L }
    }
    val globalRules = remember(rules) {
        rules.filter { it.matchType == "pattern" && it.bookId.isNullOrEmpty() }
            .sortedByDescending { it.createdAt ?: 0L }
    }
    val pointRules = remember(rules, chapterIndexByHref) {
        rules.filter { it.matchType == "point" }
            .sortedWith(
                compareBy<ReaderReplacementRule> { it.spineHref?.let { h -> chapterIndexByHref[h] } ?: Int.MAX_VALUE }
                    .thenBy { it.createdAt ?: 0L },
            )
    }
    val existingGroups = remember(globalRules) {
        globalRules.mapNotNull { it.group?.trim()?.takeIf(String::isNotEmpty) }.distinct().sorted()
    }
    val effectiveCount = remember(rules) {
        rules.count { it.isEffectivelyEnabled && (it.matchType != "point" || it.locationAvailable != false) }
    }
    val countSignature = remember(rules) {
        rules.filter { it.matchType == "pattern" && !it.pattern.isNullOrEmpty() }
            .map { "${it.id}|${it.pattern}|${it.isRegex}|${it.applyTo}" }
            .sorted()
            .joinToString("\n")
    }

    LaunchedEffect(readerReady, countSignature) {
        if (readerReady) onLoadCounts()
    }

    fun runMutation(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            errorMessage = null
            try {
                block()
            } catch (e: Exception) {
                errorMessage = e.message ?: opFailedMsg
            } finally {
                busy = false
            }
        }
    }

    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.88f).navigationBarsPadding(),
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.action_back),
                        tint = colors.ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.replacements_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                    if (effectiveCount > 0) {
                        ReplacementRuleBadge(
                            text = effectiveCount.toString(),
                            tone = ReplacementBadgeTone.NEUTRAL,
                        )
                    }
                }
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp).padding(end = 4.dp),
                            strokeWidth = 2.dp,
                            color = colors.inkSecondary,
                        )
                    }
                    if (canEditBookRules) {
                        BookdockIconButton(
                            icon = Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.replacement_new),
                            enabled = !busy,
                            onClick = { creatingNew = true },
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (errorMessage != null) {
                    Text(errorMessage ?: "", fontSize = 13.sp, color = colors.destructive, modifier = Modifier.padding(horizontal = 4.dp))
                }

                if (rules.isEmpty()) {
                    BookdockGroupedCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.replacements_empty),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                            )
                            Text(
                                text = stringResource(R.string.replacements_empty_hint),
                                fontSize = 13.sp,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }

                val deleteLabel = stringResource(R.string.action_delete)
                if (bookRules.isNotEmpty()) {
                    SectionBlock(title = stringResource(R.string.replacement_section_book)) {
                        bookRules.forEachIndexed { idx, rule ->
                            if (idx > 0) BookdockInsetDivider(startIndent = 16.dp)
                            val effective = rule.isEffectivelyEnabled
                            val count = if (effective) matchCounts[rule.id] else null
                            val title = rule.name?.trim()?.takeIf(String::isNotEmpty)
                            BookdockSwipeActionRow(
                                trailingAction = if (canEditBookRules) {
                                    BookdockSwipeAction(label = deleteLabel, background = colors.destructive) {
                                        pendingDelete = rule
                                    }
                                } else null,
                                enabled = !busy,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .clickable(enabled = canEditBookRules, role = Role.Button) { editingRule = rule }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f).alpha(if (effective) 1f else 0.55f),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        if (title != null) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                if (count != null) {
                                                    ReplacementRuleBadge(stringResource(R.string.replacement_match_count_fmt, count))
                                                }
                                            }
                                            ReplacementRuleMatchPreview(
                                                original = rule.pattern.orEmpty(),
                                                replacement = rule.replacement,
                                                effective = effective,
                                                monospaced = true,
                                            )
                                        } else {
                                            ReplacementRuleMatchPreview(
                                                original = rule.pattern.orEmpty(),
                                                replacement = rule.replacement,
                                                effective = effective,
                                                monospaced = true,
                                            )
                                            if (count != null) {
                                                ReplacementRuleBadge(stringResource(R.string.replacement_match_count_fmt, count))
                                            }
                                        }
                                    }
                                    BookdockSwitch(
                                        checked = effective,
                                        onCheckedChange = { checked -> runMutation { onToggleBookRule(rule, checked) } },
                                        enabled = canEditBookRules && !busy,
                                    )
                                }
                            }
                        }
                    }
                }

                if (globalRules.isNotEmpty()) {
                    SectionBlock(title = stringResource(R.string.replacement_section_global)) {
                        globalRules.forEachIndexed { idx, rule ->
                            if (idx > 0) BookdockInsetDivider(startIndent = 16.dp)
                            val effective = rule.isEffectivelyEnabled
                            val isMine = rule.mine ?: true
                            val isShared = rule.availability == "instance" || !isMine
                            val editable = canEditBookRules && isMine
                            val count = if (effective) matchCounts[rule.id] else null
                            val title = rule.name?.trim()?.takeIf(String::isNotEmpty)
                            val statusText = stringResource(
                                when {
                                    rule.hasOverride == true && effective -> R.string.replacement_book_on
                                    rule.hasOverride == true && !effective -> R.string.replacement_book_off
                                    rule.enabled -> R.string.replacement_global_on
                                    else -> R.string.replacement_global_off
                                },
                            )
                            BookdockSwipeActionRow(
                                trailingAction = if (editable) {
                                    BookdockSwipeAction(label = deleteLabel, background = colors.destructive) {
                                        pendingDelete = rule
                                    }
                                } else null,
                                enabled = !busy,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .clickable(enabled = editable, role = Role.Button) { editingRule = rule }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f).alpha(if (effective) 1f else 0.55f),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        if (title != null) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                ReplacementRuleBadge(
                                                    text = statusText,
                                                    tone = if (rule.hasOverride == true && effective) ReplacementBadgeTone.EMPHASIS else ReplacementBadgeTone.NEUTRAL,
                                                )
                                                if (count != null) {
                                                    ReplacementRuleBadge(stringResource(R.string.replacement_match_count_fmt, count))
                                                }
                                                if (isShared) {
                                                    ReplacementRuleBadge(stringResource(R.string.reader_font_instance_shared))
                                                }
                                            }
                                            ReplacementRuleMatchPreview(
                                                original = rule.pattern.orEmpty(),
                                                replacement = rule.replacement,
                                                effective = effective,
                                                monospaced = true,
                                            )
                                        } else {
                                            ReplacementRuleMatchPreview(
                                                original = rule.pattern.orEmpty(),
                                                replacement = rule.replacement,
                                                effective = effective,
                                                monospaced = true,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                                ReplacementRuleBadge(
                                                    text = statusText,
                                                    tone = if (rule.hasOverride == true && effective) ReplacementBadgeTone.EMPHASIS else ReplacementBadgeTone.NEUTRAL,
                                                )
                                                if (count != null) {
                                                    ReplacementRuleBadge(stringResource(R.string.replacement_match_count_fmt, count))
                                                }
                                                if (isShared) {
                                                    ReplacementRuleBadge(stringResource(R.string.reader_font_instance_shared))
                                                }
                                            }
                                        }
                                    }
                                    BookdockSwitch(
                                        checked = effective,
                                        onCheckedChange = { checked ->
                                            runMutation { onToggleOverride(rule, rule.nextOverrideValue(checked)) }
                                        },
                                        enabled = !busy,
                                    )
                                }
                            }
                        }
                    }
                }

                if (pointRules.isNotEmpty()) {
                    SectionBlock(title = stringResource(R.string.replacement_section_point)) {
                        pointRules.forEachIndexed { idx, rule ->
                            if (idx > 0) BookdockInsetDivider(startIndent = 16.dp)
                            val unresolved = rule.locationAvailable == false
                            val effective = rule.enabled && !unresolved
                            val chapterTitle = rule.spineHref?.let { href -> chapters.firstOrNull { it.href == href }?.title }
                            BookdockSwipeActionRow(
                                trailingAction = if (canEditBookRules) {
                                    BookdockSwipeAction(label = deleteLabel, background = colors.destructive) {
                                        pendingDelete = rule
                                    }
                                } else null,
                                enabled = !busy,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .clickable(enabled = canEditBookRules, role = Role.Button) { editingRule = rule }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f).alpha(if (effective) 1f else 0.55f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        ReplacementRuleMatchPreview(
                                            original = rule.originalText ?: rule.pattern.orEmpty(),
                                            replacement = rule.replacement,
                                            effective = effective,
                                        )
                                        if (chapterTitle != null || unresolved) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                if (chapterTitle != null && rule.spineHref != null && !unresolved) {
                                                    Row(
                                                        modifier = Modifier
                                                            .clip(CircleShape)
                                                            .background(colors.surfaceMuted)
                                                            .clickable(enabled = readerReady, role = Role.Button) {
                                                                onJumpToPoint(rule.spineHref, rule.textOffset, rule.replacement)
                                                            }
                                                            .padding(horizontal = 8.dp, vertical = 2.5.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                    ) {
                                                        Text(
                                                            text = chapterTitle,
                                                            fontSize = 11.5.sp,
                                                            color = colors.inkSecondary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Icon(
                                                            imageVector = Icons.Rounded.NorthEast,
                                                            contentDescription = null,
                                                            tint = colors.inkSecondary,
                                                            modifier = Modifier.size(11.dp),
                                                        )
                                                    }
                                                } else if (chapterTitle != null) {
                                                    ReplacementRuleBadge(chapterTitle)
                                                }
                                                if (unresolved) {
                                                    ReplacementRuleBadge(stringResource(R.string.replacement_invalid_badge), tone = ReplacementBadgeTone.DANGER)
                                                }
                                            }
                                        }
                                    }
                                    BookdockSwitch(
                                        checked = effective,
                                        onCheckedChange = { checked -> runMutation { onToggleBookRule(rule, checked) } },
                                        enabled = canEditBookRules && !unresolved && !busy,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    pendingDelete?.let { target ->
        BookdockDialog(
            onDismissRequest = { pendingDelete = null },
            title = stringResource(R.string.replacement_delete_title),
            message = target.name?.takeIf(String::isNotBlank) ?: target.pattern ?: target.originalText.orEmpty(),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    pendingDelete = null
                    runMutation { onDeleteRule(target) }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(text = stringResource(R.string.action_cancel), onClick = { pendingDelete = null })
        }
    }

    if (creatingNew) {
        ReplacementRuleEditorSheet(
            initial = null,
            bookId = bookId,
            existingGroups = existingGroups,
            canPublishToInstance = canPublishToInstance,
            onDismiss = { creatingNew = false },
            onSave = { draft -> onSaveRule(null, draft) },
        )
    }

    editingRule?.let { target ->
        val isServerGlobalOnDeviceBook = !isServerBook && target.bookId.isNullOrEmpty() && target.mine != null
        val isDeviceRule = !isServerBook && target.mine == null
        ReplacementRuleEditorSheet(
            initial = target,
            bookId = if (isServerGlobalOnDeviceBook) null else bookId,
            existingGroups = existingGroups,
            canPublishToInstance = canPublishToInstance && !isDeviceRule,
            onDismiss = { editingRule = null },
            onSave = { draft -> onSaveRule(target, draft) },
        )
    }
}

@Composable
private fun SectionBlock(
    title: String,
    content: @Composable () -> Unit,
) {
    val colors = BookdockTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.inkSecondary,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        BookdockGroupedCard {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}
