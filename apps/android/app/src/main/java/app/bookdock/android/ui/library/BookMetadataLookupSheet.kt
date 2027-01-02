package app.bookdock.android.ui.library

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.MetadataLookupDraft
import app.bookdock.android.model.MetadataLookupProvider
import app.bookdock.android.model.MetadataLookupSelection
import app.bookdock.android.model.MetadataSearchCandidate
import app.bookdock.android.model.MetadataSearchResult
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private data class LookupSnapshot(val savedAt: Long, val result: MetadataSearchResult)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BookMetadataLookupSheet(
    initialQuery: String,
    initialProvider: String? = null,
    initialWeReadScope: String = "all",
    initialReplaceExisting: Boolean = false,
    initialApplyCover: Boolean? = null,
    currentDraft: MetadataLookupDraft,
    limited: Boolean,
    providers: List<MetadataLookupProvider>,
    icons: Map<String, ByteArray>,
    onSearch: suspend (provider: String, query: String, weReadScope: String?) -> MetadataSearchResult,
    formatLookupError: (Throwable) -> String,
    onFetchDetail: suspend (MetadataSearchCandidate) -> MetadataSearchCandidate?,
    onFetchCover: suspend (candidate: MetadataSearchCandidate, url: String) -> ByteArray?,
    onPrefsChanged: (provider: String, weReadScope: String, replaceExisting: Boolean, applyCover: Boolean) -> Unit = { _, _, _, _ -> },
    onApply: (MetadataLookupSelection) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snapshots = remember { LruCache<Triple<String, String?, String>, LookupSnapshot>(12) }
    val covers = remember { LruCache<Triple<String, Boolean, String>, ByteArray>(40) }
    var direct by remember { mutableStateOf<Boolean?>(null) }

    suspend fun cover(candidate: MetadataSearchCandidate, url: String): ByteArray? {
        val execution = candidate.execution ?: return null
        if (execution.grant?.isValid() == false) return null
        val key = Triple(candidate.provider, execution.direct, url)
        return covers.get(key) ?: onFetchCover(candidate, url)?.also { covers.put(key, it) }
    }
    val detailFallbackNoticeText = stringResource(R.string.metadata_detail_fallback_notice)

    var query by remember { mutableStateOf(initialQuery) }
    var selectedProvider by remember { mutableStateOf(initialProvider ?: "douban") }
    var weReadScope by remember { mutableStateOf(initialWeReadScope) }
    var results by remember { mutableStateOf<List<MetadataSearchCandidate>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var loadingDetailId by remember { mutableStateOf<String?>(null) }
    var selectedDetail by remember { mutableStateOf<MetadataSearchCandidate?>(null) }
    var detailFallbackNotice by remember { mutableStateOf<String?>(null) }
    var replaceExisting by remember { mutableStateOf(initialReplaceExisting) }
    var applyCover by remember { mutableStateOf(initialApplyCover ?: (!limited && !currentDraft.hasCover)) }
    var applying by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var detailJob by remember { mutableStateOf<Job?>(null) }

    fun persistPrefs() {
        onPrefsChanged(selectedProvider, weReadScope, replaceExisting, applyCover)
    }

    fun dismissSheet() {
        if (applying) return
        searchJob?.cancel()
        detailJob?.cancel()
        onDismiss()
    }

    fun runSearch(force: Boolean = false) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        searchJob?.cancel()
        searchJob = null
        detailJob?.cancel()
        detailJob = null
        loadingDetailId = null
        searching = true
        searched = false
        searchError = null
        direct = null
        results = emptyList()
        val targetProvider = selectedProvider
        val targetScope = if (targetProvider == "weread") weReadScope else null
        persistPrefs()
        val key = Triple(targetProvider, targetScope, trimmed)
        val snapshot = snapshots.get(key)
        if (!force && snapshot != null && android.os.SystemClock.elapsedRealtime() - snapshot.savedAt < 30_000L &&
            snapshot.result.execution.grant?.isValid() != false
        ) {
            results = snapshot.result.candidates
            direct = snapshot.result.execution.direct
            searched = true
            searching = false
            return
        }
        val jobRef = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val current = coroutineContext[Job]
            try {
                val found = onSearch(targetProvider, trimmed, targetScope)
                if (searchJob === current) {
                    snapshots.put(key, LookupSnapshot(android.os.SystemClock.elapsedRealtime(), found))
                    results = found.candidates
                    direct = found.execution.direct
                    searched = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (searchJob === current) {
                    searchError = formatLookupError(e)
                    searched = true
                }
            } finally {
                if (searchJob === current) {
                    searching = false
                }
            }
        }
        searchJob = jobRef
        jobRef.start()
    }

    LaunchedEffect(Unit) {
        persistPrefs()
        if (query.trim().isNotEmpty() && providers.isNotEmpty()) {
            runSearch()
        }
    }

    fun openCandidate(candidate: MetadataSearchCandidate) {
        val providerMeta = providers.firstOrNull { it.id == candidate.provider }
        val needsDetail = candidate.provider in setOf("douban", "weread", "qidian") ||
            (providerMeta?.isPersonal == true && providerMeta.hasDetail)
        detailJob?.cancel()
        if (!needsDetail) {
            loadingDetailId = null
            detailFallbackNotice = null
            selectedDetail = candidate
            return
        }
        loadingDetailId = candidate.id
        detailFallbackNotice = null
        val jobRef = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val current = coroutineContext[Job]
            try {
                val detail = onFetchDetail(candidate)
                if (detailJob === current) {
                    selectedDetail = if (detail != null) candidate.merging(detail) else candidate
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (detailJob === current) {
                    detailFallbackNotice = detailFallbackNoticeText
                    selectedDetail = candidate
                }
            } finally {
                if (detailJob === current) {
                    loadingDetailId = null
                }
            }
        }
        detailJob = jobRef
        jobRef.start()
    }

    BackHandler(enabled = selectedDetail != null) {
        if (!applying) {
            detailJob?.cancel()
            selectedDetail = null
        }
    }

    BookdockSheet(
        onDismissRequest = ::dismissSheet,
    ) {
        val focus = LocalFocusManager.current
        val listState = androidx.compose.runtime.key(results) { rememberLazyListState() }
        fun submitSearch(force: Boolean = true) {
            focus.clearFocus()
            runSearch(force)
        }
        val detail = selectedDetail
        if (detail != null) {
            fun shouldApplyText(value: String?, current: String, exact: Boolean = false): Boolean {
                val raw = value ?: return false
                if (raw.trim().isEmpty()) return false
                val differs = if (exact) raw != current else raw.trim() != current.trim()
                return differs && (replaceExisting || current.trim().isEmpty())
            }

            fun shouldApplyList(values: List<String>, current: List<String>): Boolean {
                val clean = values.map { it.trim() }.filter { it.isNotEmpty() }
                if (clean.isEmpty()) return false
                val cleanCur = current.map { it.trim() }.filter { it.isNotEmpty() }
                return clean != cleanCur && (replaceExisting || cleanCur.isEmpty())
            }

            val shouldApplyCategory = !detail.category.isNullOrBlank() &&
                currentDraft.categoryPath != listOf(detail.category.trim()) &&
                (replaceExisting || currentDraft.categoryPath.isEmpty())
            val shouldApplyTags = detail.tags.any { it.trim().isNotEmpty() && it.trim() !in currentDraft.tags }
            val willApplyCover = !limited && applyCover && !detail.coverUrl.isNullOrBlank()

            val applicableCount = buildList {
                if (willApplyCover) add(1)
                if (shouldApplyText(detail.title, currentDraft.title)) add(1)
                if (shouldApplyList(detail.authors, currentDraft.authors)) add(1)
                if (shouldApplyText(detail.description, currentDraft.description, exact = true)) add(1)
                if (shouldApplyCategory) add(1)
                if (shouldApplyTags) add(1)
                if (!limited) {
                    if (shouldApplyText(detail.publisher, currentDraft.publisher)) add(1)
                    if (shouldApplyText(detail.published, currentDraft.published)) add(1)
                    if (shouldApplyText(detail.language, currentDraft.language)) add(1)
                    if (shouldApplyText(detail.isbn, currentDraft.isbn)) add(1)
                    if (shouldApplyText(detail.series, currentDraft.series) ||
                        shouldApplyText(detail.seriesIndex, currentDraft.seriesIndex)
                    ) add(1)
                    if (shouldApplyList(detail.subjects, currentDraft.subjects)) add(1)
                }
            }.size

            Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
                // Detail header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !applying, role = Role.Button) { selectedDetail = null },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.action_back),
                            tint = colors.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.metadata_detail_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    if (detail.sourceUrl.startsWith("http")) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(detail.sourceUrl)))
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.OpenInBrowser,
                                contentDescription = stringResource(R.string.metadata_open_source_page),
                                tint = colors.ink,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    if (!detailFallbackNotice.isNullOrBlank()) {
                        Text(
                            text = detailFallbackNotice.orEmpty(),
                            fontSize = 12.5.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.ink.copy(alpha = 0.06f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        MetadataCandidateCover(
                            candidate = detail,
                            onFetchCover = ::cover,
                            modifier = Modifier
                                .size(width = 84.dp, height = 118.dp)
                                .clip(RoundedCornerShape(10.dp)),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = detail.title,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                lineHeight = 24.sp,
                            )
                            if (detail.authors.isNotEmpty()) {
                                Text(
                                    text = detail.authors.joinToString("、"),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                )
                            }
                            val subtitle = listOfNotNull(
                                detail.publisher?.takeIf { it.isNotBlank() },
                                detail.published?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (subtitle.isNotEmpty()) {
                                Text(
                                    text = subtitle,
                                    fontSize = 12.sp,
                                    color = colors.inkTertiary,
                                )
                            }
                            if (!detail.category.isNullOrBlank() || detail.tags.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 4.dp),
                                ) {
                                    detail.category?.takeIf { it.isNotBlank() }?.let { cat ->
                                        Text(
                                            text = cat,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(colors.ink.copy(alpha = 0.08f))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                    detail.tags.take(4).forEach { tag ->
                                        Text(
                                            text = tag,
                                            fontSize = 11.5.sp,
                                            color = colors.inkSecondary,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(colors.ink.copy(alpha = 0.05f))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                    if (detail.tags.size > 4) {
                                        Text(
                                            text = "+${detail.tags.size - 4}",
                                            fontSize = 11.5.sp,
                                            color = colors.inkTertiary,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(colors.ink.copy(alpha = 0.05f))
                                                .padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!limited) {
                        val metaPairs = buildList {
                            detail.publisher?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.detail_info_publisher) to it) }
                            detail.published?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.detail_metric_published) to it) }
                            detail.isbn?.takeIf { it.isNotBlank() }?.let { add("ISBN" to it) }
                            detail.language?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.detail_metric_language) to it) }
                            detail.series?.takeIf { it.isNotBlank() }?.let { s ->
                                val v = if (!detail.seriesIndex.isNullOrBlank()) "$s (${detail.seriesIndex})" else s
                                add(stringResource(R.string.metadata_field_series) to v)
                            }
                            detail.subjects.takeIf { it.isNotEmpty() }?.let { subs ->
                                add(stringResource(R.string.detail_subjects) to subs.joinToString("、"))
                            }
                        }
                        if (metaPairs.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(BookdockShapeTokens.card)
                                    .background(colors.surface)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                metaPairs.forEach { (label, value) ->
                                    Row(modifier = Modifier.fillMaxWidth()) {
                                        Text(
                                            text = label,
                                            fontSize = 13.sp,
                                            color = colors.inkSecondary,
                                            modifier = Modifier.width(82.dp),
                                        )
                                        Text(
                                            text = value,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    detail.description?.trim()?.takeIf { it.isNotEmpty() }?.let { desc ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.detail_description),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.inkSecondary,
                            )
                            Text(
                                text = desc,
                                fontSize = 14.5.sp,
                                lineHeight = 22.sp,
                                color = colors.ink,
                            )
                        }
                    }
                }

                // Bottom apply bar
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LookupCheckOption(
                        label = stringResource(R.string.metadata_overwrite_existing),
                        checked = replaceExisting,
                        enabled = !applying,
                        onClick = {
                            replaceExisting = !replaceExisting
                            persistPrefs()
                        },
                    )
                    if (!limited && !detail.coverUrl.isNullOrBlank()) {
                        LookupCheckOption(
                            label = stringResource(R.string.metadata_update_cover),
                            checked = applyCover,
                            enabled = !applying,
                            onClick = {
                                applyCover = !applyCover
                                persistPrefs()
                            },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(if (applicableCount > 0 && !applying) colors.ink else colors.ink.copy(alpha = 0.14f))
                            .clickable(enabled = applicableCount > 0 && !applying, role = Role.Button) {
                                applying = true
                                scope.launch {
                                    var coverBytes: ByteArray? = null
                                    var coverFailed = false
                                    if (willApplyCover && !detail.coverUrl.isNullOrBlank()) {
                                        coverBytes = cover(detail, detail.coverUrl)
                                        if (coverBytes == null) coverFailed = true
                                    }
                                    val applySeries = !limited && (
                                        shouldApplyText(detail.series, currentDraft.series) ||
                                            shouldApplyText(detail.seriesIndex, currentDraft.seriesIndex)
                                        )
                                    onApply(
                                        MetadataLookupSelection(
                                            title = if (shouldApplyText(detail.title, currentDraft.title)) detail.title else null,
                                            authors = if (shouldApplyList(detail.authors, currentDraft.authors)) detail.authors else null,
                                            description = if (shouldApplyText(detail.description, currentDraft.description, exact = true)) detail.description else null,
                                            publisher = if (!limited && shouldApplyText(detail.publisher, currentDraft.publisher)) detail.publisher else null,
                                            published = if (!limited && shouldApplyText(detail.published, currentDraft.published)) detail.published else null,
                                            language = if (!limited && shouldApplyText(detail.language, currentDraft.language)) detail.language else null,
                                            isbn = if (!limited && shouldApplyText(detail.isbn, currentDraft.isbn)) detail.isbn else null,
                                            series = if (applySeries) detail.series else null,
                                            seriesIndex = if (applySeries) detail.seriesIndex else null,
                                            subjects = if (!limited && shouldApplyList(detail.subjects, currentDraft.subjects)) detail.subjects else null,
                                            category = if (shouldApplyCategory) detail.category else null,
                                            tags = if (shouldApplyTags) detail.tags else null,
                                            coverBytes = coverBytes,
                                            coverDownloadFailed = coverFailed,
                                        ),
                                    )
                                    applying = false
                                }
                            }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (applying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.canvas,
                            )
                        } else {
                            Text(
                                text = if (applicableCount > 0) {
                                    stringResource(R.string.metadata_apply_count, applicableCount)
                                } else {
                                    stringResource(R.string.metadata_up_to_date)
                                },
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (applicableCount > 0) colors.canvas else colors.inkSecondary,
                            )
                        }
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
                BookDetailSheetHeader(
                    title = stringResource(R.string.metadata_lookup_title),
                    trailingText = stringResource(R.string.action_cancel),
                    onTrailingClick = ::dismissSheet,
                )

                // Search bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.ink.copy(alpha = 0.06f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(17.dp),
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                        cursorBrush = SolidColor(colors.ink),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.metadata_search_hint),
                                    fontSize = 15.sp,
                                    color = colors.inkTertiary,
                                )
                            }
                            inner()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    if (query.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.action_clear),
                            tint = colors.inkTertiary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { query = "" },
                        )
                    }
                }

                // Provider strip
                if (providers.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        providers.forEach { option ->
                            val selected = selectedProvider == option.id
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) colors.ink else colors.ink.copy(alpha = 0.06f))
                                    .clickable(role = Role.Tab) {
                                        if (selectedProvider != option.id) {
                                            selectedProvider = option.id
                                            persistPrefs()
                                            if (query.trim().isNotEmpty()) submitSearch(force = false)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ProviderIcon(option.id, icons[option.id], Modifier.size(14.dp))
                                    Text(
                                    text = option.label,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (selected) colors.canvas else colors.ink,
                                    )
                                }
                            }
                        }
                    }
                }

                if (selectedProvider == "weread") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(colors.ink.copy(alpha = 0.06f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        listOf("all" to R.string.metadata_scope_all, "ebooks" to R.string.metadata_scope_ebooks).forEach { (id, labelRes) ->
                            val selected = weReadScope == id
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (selected) colors.surface else colors.canvas.copy(alpha = 0f))
                                    .clickable {
                                        if (weReadScope != id) {
                                            weReadScope = id
                                            if (query.trim().isNotEmpty()) submitSearch(force = false)
                                        }
                                    }
                                    .padding(vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) colors.ink else colors.inkSecondary,
                                )
                            }
                        }
                    }
                }

                direct?.let { isDirect ->
                    Text(
                        text = stringResource(if (isDirect) R.string.metadata_direct else R.string.metadata_gateway),
                        color = colors.inkSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline, modifier = Modifier.padding(top = 4.dp))

                when {
                    searching -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                                color = colors.ink,
                            )
                        }
                    }

                    searchError != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                        ) {
                            Text(
                                text = stringResource(R.string.metadata_search_failed),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                            Text(
                                text = searchError.orEmpty(),
                                fontSize = 13.5.sp,
                                color = colors.inkSecondary,
                            )
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.ink)
                                    .clickable { submitSearch() }
                                    .padding(horizontal = 20.dp, vertical = 9.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.action_retry),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.canvas,
                                )
                            }
                        }
                    }

                    results.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                        ) {
                            Icon(
                                imageVector = if (searched) Icons.Outlined.Search else Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(30.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (searched) R.string.metadata_no_results else R.string.metadata_enter_query,
                                ),
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                            Text(
                                text = stringResource(
                                    if (searched) R.string.metadata_no_results_hint else R.string.metadata_enter_query_hint,
                                ),
                                fontSize = 13.5.sp,
                                color = colors.inkSecondary,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) {
                            items(results, key = { "${it.provider}:${it.id}" }) { item ->
                                val isLoading = loadingDetailId == item.id
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = loadingDetailId == null) {
                                            focus.clearFocus()
                                            openCandidate(item)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    MetadataCandidateCover(
                                        candidate = item,
                                        onFetchCover = ::cover,
                                        modifier = Modifier
                                            .size(width = 46.dp, height = 64.dp)
                                            .clip(RoundedCornerShape(6.dp)),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            text = item.title,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (item.authors.isNotEmpty()) {
                                            Text(
                                                text = item.authors.joinToString("、"),
                                                fontSize = 13.sp,
                                                color = colors.inkSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        val metaLine = listOfNotNull(
                                            item.publisher?.takeIf { it.isNotBlank() },
                                            item.published?.takeIf { it.isNotBlank() },
                                        ).joinToString(" · ")
                                        if (metaLine.isNotEmpty()) {
                                            Text(
                                                text = metaLine,
                                                fontSize = 12.sp,
                                                color = colors.inkTertiary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        item.description?.trim()?.takeIf { it.isNotEmpty() }?.let { desc ->
                                            Text(
                                                text = desc,
                                                fontSize = 12.sp,
                                                color = colors.inkSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (isLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp).padding(top = 4.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.ink,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.inkTertiary,
                                            modifier = Modifier.size(18.dp).padding(top = 4.dp),
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    color = colors.hairline,
                                    modifier = Modifier.padding(start = 74.dp),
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
private fun LookupCheckOption(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = if (checked) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (checked) colors.ink else colors.inkSecondary,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = label,
            fontSize = 13.sp,
            color = colors.ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun MetadataCandidateCover(
    candidate: MetadataSearchCandidate,
    onFetchCover: suspend (MetadataSearchCandidate, String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    var bytes by remember(candidate) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(candidate) {
        val url = candidate.coverUrl?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        bytes = onFetchCover(candidate, url)
    }
    val bitmap = remember(bytes) {
        bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
    }
    Box(
        modifier = modifier.background(colors.ink.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.Book,
                contentDescription = null,
                tint = colors.inkTertiary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
