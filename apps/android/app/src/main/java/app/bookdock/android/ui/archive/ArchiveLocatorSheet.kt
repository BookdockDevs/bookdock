package app.bookdock.android.ui.archive

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.LocalArchiveMount
import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveLocatorItem
import app.bookdock.android.model.ArchiveLocatorMatch
import app.bookdock.android.model.ArchiveLocatorReport
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Matches iOS `ArchiveLocatorSheet.swift`:
 * - Step 1: search books in library (30s cache per query, local device or server).
 * - Step 2: compute match preview report, filter by 4 match states, confirm dialog, mount.
 */
private fun LibraryBookItem.rawBookId(): String = when (this) {
    is LibraryBookItem.Device -> book.id
    is LibraryBookItem.Server -> book.id
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveLocatorSheet(
    archiveId: String,
    initialTitle: String,
    isLocal: Boolean,
    cover: ArchiveCover,
    onSearchTargets: suspend (query: String, isLocal: Boolean, excludeArchiveId: String?) -> List<LibraryBookItem>,
    onComputeReport: suspend (archiveId: String, target: LibraryBookItem, isLocal: Boolean) -> Pair<ArchiveLocatorReport, LocalArchiveMount.Preview?>,
    onMount: suspend (archiveId: String, targetBookId: String, report: ArchiveLocatorReport, localPreview: LocalArchiveMount.Preview?, isLocal: Boolean) -> Unit,
    onMounted: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scopeCoroutine = rememberCoroutineScope()

    var search by remember { mutableStateOf(initialTitle) }
    var books by remember { mutableStateOf<List<LibraryBookItem>>(emptyList()) }
    val searchCache = remember { mutableStateMapOf<String, Pair<List<LibraryBookItem>, Long>>() }
    var selectedTarget by remember { mutableStateOf<LibraryBookItem?>(null) }
    var report by remember { mutableStateOf<ArchiveLocatorReport?>(null) }
    var localPreview by remember { mutableStateOf<LocalArchiveMount.Preview?>(null) }
    var filter by remember { mutableStateOf<ArchiveLocatorMatch?>(null) }
    var loading by remember { mutableStateOf(true) }
    var mounting by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val resources = androidx.compose.ui.platform.LocalResources.current
    val loadFailedMsg = stringResource(R.string.archive_load_failed)
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var retryTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(search, retryTick) {
        val key = search.trim().lowercase()
        val cached = searchCache[key]
        if (cached != null && System.currentTimeMillis() - cached.second < 30_000L) {
            books = cached.first
            loading = false
            return@LaunchedEffect
        }
        errorMessage = null
        delay(250L)
        loading = true
        try {
            val found = onSearchTargets(search, isLocal, if (isLocal) null else archiveId)
            searchCache[key] = found to System.currentTimeMillis()
            books = found
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorMessage = resources.archiveTransferError(e, loadFailedMsg)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(selectedTarget?.rawBookId(), retryTick) {
        val target = selectedTarget ?: return@LaunchedEffect
        report = null
        localPreview = null
        errorMessage = null
        loading = true
        try {
            val (built, preview) = onComputeReport(archiveId, target, isLocal)
            report = built
            localPreview = preview
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorMessage = resources.archiveTransferError(e, loadFailedMsg)
        } finally {
            loading = false
        }
    }

    BackHandler(enabled = selectedTarget != null && !mounting) {
        selectedTarget = null
        report = null
        localPreview = null
        errorMessage = null
    }

    val accent = ArchiveTheme.chartAccent(colors.isDark)
    BookdockSheet(onDismissRequest = { if (!mounting) onDismiss() }) {
        AnimatedContent(
            targetState = selectedTarget,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.9f),
            label = "archiveLocatorStep",
        ) { target ->
            if (target == null) {
                Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.action_cancel), color = colors.ink)
                        }
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(if (isLocal) R.string.archive_link_local_book else R.string.archive_link_book),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(64.dp))
                    }

                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text(stringResource(R.string.archive_import_search_hint), fontSize = 14.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            loading && books.isEmpty() -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.inkSecondary)
                                    Text(stringResource(R.string.archive_locator_searching), fontSize = 13.sp, color = colors.inkSecondary)
                                }
                            }
                            errorMessage != null -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(errorMessage.orEmpty(), fontSize = 14.sp, color = colors.inkSecondary)
                                    TextButton(onClick = { retryTick += 1 }) {
                                        Text(stringResource(R.string.action_retry), color = accent)
                                    }
                                }
                            }
                            books.isEmpty() -> {
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.archive_locator_empty), fontSize = 14.sp, color = colors.inkSecondary)
                                }
                            }
                            else -> {
                                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                                    items(books, key = { it.stableId }) { book ->
                                        val stat = ArchiveBookStat(
                                            bookId = book.rawBookId(),
                                            title = book.title,
                                            author = book.authorNames.joinToString(" / "),
                                            durationSeconds = 0,
                                            isDevice = book is LibraryBookItem.Device,
                                            format = book.format,
                                        )
                                        val subtitle = buildList {
                                            book.authorNames.takeIf { it.isNotEmpty() }?.let { add(it.joinToString(" / ")) }
                                            add(book.format.uppercase())
                                        }.joinToString(" · ")
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    report = null
                                                    localPreview = null
                                                    filter = null
                                                    errorMessage = null
                                                    loading = true
                                                    selectedTarget = book
                                                }
                                                .padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            cover(stat, book, Modifier.width(34.dp))
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(book.title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (subtitle.isNotBlank()) {
                                                    Text(subtitle, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = colors.inkTertiary, modifier = Modifier.size(18.dp))
                                        }
                                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 62.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val stat = ArchiveBookStat(
                    bookId = target.rawBookId(),
                    title = target.title,
                    author = target.authorNames.joinToString(" / "),
                    durationSeconds = 0,
                    isDevice = target is LibraryBookItem.Device,
                    format = target.format,
                )
                val subtitle = buildList {
                    target.authorNames.takeIf { it.isNotEmpty() }?.let { add(it.joinToString(" / ")) }
                    add(target.format.uppercase())
                }.joinToString(" · ")

                Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            enabled = !mounting,
                            onClick = {
                                selectedTarget = null
                                report = null
                                localPreview = null
                                errorMessage = null
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.action_back), tint = colors.ink)
                        }
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(R.string.archive_locator_preview_title),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                        }
                        Spacer(modifier = Modifier.width(48.dp))
                    }

                    BookdockGroupedCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            cover(stat, target, Modifier.width(40.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(target.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (subtitle.isNotBlank()) {
                                    Text(subtitle, fontSize = 12.sp, color = colors.inkSecondary)
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            loading -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.inkSecondary)
                                    Text(stringResource(R.string.archive_locator_matching), fontSize = 13.sp, color = colors.inkSecondary)
                                }
                            }
                            errorMessage != null -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(errorMessage.orEmpty(), fontSize = 14.sp, color = colors.inkSecondary)
                                    TextButton(onClick = { retryTick += 1 }) {
                                        Text(stringResource(R.string.action_retry), color = accent)
                                    }
                                }
                            }
                            report != null -> {
                                val currentReport = report!!
                                val filtered = currentReport.items.filter { filter == null || it.state == filter }
                                Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(horizontal = 16.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        LocatorStatChip(
                                            label = stringResource(R.string.archive_import_filter_all),
                                            count = currentReport.items.size,
                                            tint = accent,
                                            selected = filter == null,
                                            onClick = { filter = null },
                                        )
                                        ArchiveLocatorMatch.entries.forEach { m ->
                                            LocatorStatChip(
                                                label = matchLabel(m),
                                                count = currentReport.items.count { it.state == m },
                                                tint = matchTint(m, colors.isDark),
                                                selected = filter == m,
                                                onClick = { filter = m },
                                            )
                                        }
                                    }
                                    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                                    when {
                                        currentReport.items.isEmpty() -> Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                                            Text(stringResource(R.string.archive_locator_no_notes), fontSize = 14.sp, color = colors.inkSecondary)
                                        }
                                        filtered.isEmpty() -> Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                                            Text(stringResource(R.string.archive_locator_filtered_empty), fontSize = 14.sp, color = colors.inkSecondary)
                                        }
                                        else -> LazyColumn(modifier = Modifier.fillMaxWidth()) {
                                            items(filtered, key = { it.recordId }) { item ->
                                                LocatorItemRow(item = item, isDark = colors.isDark)
                                                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(start = 48.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                    val canMount = report?.targetBookVersionId == target.rawBookId() && !loading && !mounting && errorMessage == null
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (canMount) accent else colors.surfaceMuted)
                                .clickable(enabled = canMount) { confirming = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (mounting) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                    Text(stringResource(R.string.archive_locator_mounting), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.archive_locator_confirm),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (canMount) Color.White else colors.inkTertiary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirming) {
        val target = selectedTarget
        val currentReport = report
        BookdockDialog(
            onDismissRequest = { confirming = false },
            title = stringResource(R.string.archive_locator_confirm),
            message = stringResource(R.string.archive_locator_confirm_msg),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.archive_locator_confirm),
                emphasized = true,
                onClick = {
                    confirming = false
                    if (target == null || currentReport == null || mounting) return@BookdockDialogAction
                    mounting = true
                    errorMessage = null
                    scopeCoroutine.launch {
                        try {
                            onMount(archiveId, target.rawBookId(), currentReport, localPreview, isLocal)
                            onMounted()
                            onDismiss()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (e: Exception) {
                            report = null
                            localPreview = null
                            errorMessage = resources.archiveTransferError(e, loadFailedMsg)
                        } finally {
                            mounting = false
                        }
                    }
                },
            )
            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            BookdockDialogAction(text = stringResource(R.string.action_cancel), onClick = { confirming = false })
        }
    }
}

@Composable
private fun LocatorStatChip(
    label: String,
    count: Int,
    tint: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) tint else colors.surface)
            .border(0.5.dp, if (selected) Color.Transparent else colors.hairline, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = count.toString(),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color.White else colors.ink,
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) Color.White.copy(alpha = 0.9f) else colors.inkSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun LocatorItemRow(item: ArchiveLocatorItem, isDark: Boolean) {
    val colors = BookdockTheme.colors
    val isIdea = item.kind == "idea"
    val markTint = when (item.color?.lowercase()) {
        "yellow", "amber" -> Color(0xFFF59E0B)
        "green" -> Color(0xFF22C55E)
        "blue" -> Color(0xFF3B82F6)
        "pink", "red" -> Color(0xFFEC4899)
        "purple" -> Color(0xFFA855F7)
        else -> colors.inkSecondary
    }
    val stateTint = matchTint(item.state, isDark)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceMuted),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isIdea) Icons.Outlined.ChatBubbleOutline else Icons.Outlined.Edit,
                contentDescription = null,
                tint = markTint,
                modifier = Modifier.size(12.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = item.text,
                fontSize = 14.sp,
                color = colors.ink,
                textDecoration = if (item.style == "underline") TextDecoration.Underline else TextDecoration.None,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            val ch = item.chapter ?: item.sourceChapter
            if (!ch.isNullOrBlank()) {
                Text(ch, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(stateTint.copy(alpha = 0.12f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(matchLabel(item.state), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = stateTint)
        }
    }
}

@Composable
private fun matchLabel(match: ArchiveLocatorMatch): String = stringResource(
    when (match) {
        ArchiveLocatorMatch.LOCATED -> R.string.archive_locator_match_located
        ArchiveLocatorMatch.AMBIGUOUS -> R.string.archive_locator_match_ambiguous
        ArchiveLocatorMatch.MISSING -> R.string.archive_locator_match_missing
        ArchiveLocatorMatch.CONFLICT -> R.string.archive_locator_match_conflict
    },
)

private fun matchTint(match: ArchiveLocatorMatch, isDark: Boolean): Color = when (match) {
    ArchiveLocatorMatch.LOCATED -> if (isDark) Color(0xFF4ADE80) else Color(0xFF16A34A)
    ArchiveLocatorMatch.AMBIGUOUS -> if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    ArchiveLocatorMatch.MISSING -> Color(0xFF9CA3AF)
    ArchiveLocatorMatch.CONFLICT -> if (isDark) Color(0xFFF87171) else Color(0xFFDC2626)
}
