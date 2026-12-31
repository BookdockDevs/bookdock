package app.bookdock.android.ui.interactions

import app.bookdock.android.ui.components.BookdockDelayedLoading
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ActivityItem
import app.bookdock.android.model.ActivityPage
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.LibraryActivityFilter
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

/**
 * Shared/personal library activity feed mirroring iOS `LibraryActivityView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryActivityScreen(
    library: ServerLibrary,
    loadPage: suspend (libraryId: String, filter: LibraryActivityFilter, cursor: String?, groupEventId: String?, force: Boolean) -> Result<ActivityPage>,
    peekCache: (libraryId: String, filter: LibraryActivityFilter) -> ActivityPage?,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onOpenDiscussion: (DiscussionTarget) -> Unit,
    onOpenCatalogWork: (workId: String, bookVersionId: String?, workTitle: String) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var filter by remember(library.id) { mutableStateOf(LibraryActivityFilter.ALL) }
    var items by remember(library.id) { mutableStateOf(peekCache(library.id, LibraryActivityFilter.ALL)?.items.orEmpty()) }
    var nextCursor by remember(library.id) { mutableStateOf(peekCache(library.id, LibraryActivityFilter.ALL)?.nextCursor) }
    var canManage by remember(library.id) { mutableStateOf(peekCache(library.id, LibraryActivityFilter.ALL)?.canManage == true) }
    var loaded by remember(library.id) { mutableStateOf(peekCache(library.id, LibraryActivityFilter.ALL) != null) }
    var loading by remember(library.id) { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun reload(targetFilter: LibraryActivityFilter, force: Boolean, userInitiated: Boolean = false) {
        scope.launch {
            if (userInitiated) refreshing = true else if (!loaded) loading = true
            errorMessage = null
            val res = loadPage(library.id, targetFilter, null, null, force)
            loading = false
            refreshing = false
            res.onSuccess { page ->
                if (targetFilter == LibraryActivityFilter.MANAGEMENT && !page.canManage) {
                    filter = LibraryActivityFilter.ALL
                    canManage = false
                    reload(LibraryActivityFilter.ALL, force = force)
                    return@onSuccess
                }
                if (targetFilter == filter) {
                    items = page.items
                    nextCursor = page.nextCursor
                    canManage = page.canManage
                    loaded = true
                }
            }.onFailure {
                if (targetFilter == filter) {
                    if (it is app.bookdock.android.data.server.ServerException && (it.deniesAccess || it.isPermissionOrMissing)) {
                        items = emptyList()
                        canManage = false
                        nextCursor = null
                        loaded = false
                    }
                    errorMessage = it.message
                    if (userInitiated && items.isNotEmpty()) it.message?.let(onShowToast)
                }
            }
        }
    }

    LaunchedEffect(library.id) { reload(filter, force = false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = colors.ink,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = stringResource(R.string.activity_library_title),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.size(40.dp))
        }

        // Filter capsules
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryActivityFilter.available(canManage).forEach { candidate ->
                val selected = filter == candidate
                val label = stringResource(
                    when (candidate) {
                        LibraryActivityFilter.ALL -> R.string.activity_filter_all
                        LibraryActivityFilter.IDEA -> R.string.activity_filter_idea
                        LibraryActivityFilter.REVIEW -> R.string.activity_filter_review
                        LibraryActivityFilter.CATALOG -> R.string.activity_filter_catalog
                        LibraryActivityFilter.MANAGEMENT -> R.string.activity_filter_management
                    },
                )
                Text(
                    text = label,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) colors.surface else colors.inkSecondary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) colors.ink else colors.surface)
                        .clickable(role = Role.Button) {
                            if (filter == candidate) return@clickable
                            filter = candidate
                            val cached = peekCache(library.id, candidate)
                            if (cached != null) {
                                items = cached.items
                                nextCursor = cached.nextCursor
                                canManage = cached.canManage
                                loaded = true
                            } else {
                                items = emptyList()
                                nextCursor = null
                                loaded = false
                            }
                            reload(candidate, force = false)
                        }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { reload(filter, force = true, userInitiated = true) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                !loaded && loading -> {
                    BookdockDelayedLoading {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = colors.inkSecondary, modifier = Modifier.size(26.dp))
                        }
                    }
                }
                errorMessage != null && items.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(errorMessage.orEmpty(), fontSize = 14.sp, color = colors.inkSecondary, textAlign = TextAlign.Center)
                        Spacer(modifier = Modifier.height(14.dp))
                        BookdockPillButton(onClick = { reload(filter, force = true) }) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }
                items.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Outlined.Newspaper, null, tint = colors.inkTertiary, modifier = Modifier.size(40.dp))
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(
                                if (filter == LibraryActivityFilter.ALL) R.string.activity_empty_title
                                else R.string.activity_empty_filtered_title,
                            ),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                if (filter == LibraryActivityFilter.ALL) R.string.activity_empty_desc
                                else R.string.activity_empty_filtered_desc,
                            ),
                            fontSize = 13.5.sp,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(items, key = { it.eventId }) { entry ->
                            ActivityCardView(
                                item = entry,
                                isLibraryScope = true,
                                libraryFilter = filter,
                                loadAvatarBytes = loadAvatarBytes,
                                loadGroupChildren = { libId, f, groupId ->
                                    loadPage(libId, f, null, groupId, true)
                                },
                                onOpenAuthor = onOpenAuthor,
                                onOpenDiscussion = onOpenDiscussion,
                                onOpenCatalogWork = onOpenCatalogWork,
                            )
                        }
                        if (nextCursor != null) {
                            item(key = "load-more") {
                                LaunchedEffect(nextCursor) {
                                    if (loadingMore) return@LaunchedEffect
                                    val cursor = nextCursor ?: return@LaunchedEffect
                                    val curFilter = filter
                                    loadingMore = true
                                    val res = loadPage(library.id, curFilter, cursor, null, true)
                                    loadingMore = false
                                    res.onSuccess { page ->
                                        if (curFilter == filter) {
                                            val existingIds = items.map { it.eventId }.toSet()
                                            items = items + page.items.filter { it.eventId !in existingIds }
                                            nextCursor = page.nextCursor
                                        }
                                    }.onFailure { it.message?.let(onShowToast) }
                                }
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, color = colors.inkSecondary, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
