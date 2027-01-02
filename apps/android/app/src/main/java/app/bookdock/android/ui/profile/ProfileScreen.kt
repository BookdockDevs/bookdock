package app.bookdock.android.ui.profile

import app.bookdock.android.model.archiveWordMetric
import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.components.BookdockLoadFailure
import app.bookdock.android.ui.loadFailureMessage
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ActivityPage
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.DeviceBookReview
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.PersonalActivityFilter
import app.bookdock.android.model.ProfileReadingBook
import app.bookdock.android.model.ProfileReadingSummary
import app.bookdock.android.model.ReaderProfile
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.markdownPlainTextExcerpt
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.interactions.ActivityCardView
import app.bookdock.android.ui.interactions.DiscussionTarget
import app.bookdock.android.ui.interactions.StarRatingView
import app.bookdock.android.ui.interactions.UserAvatarCircle
import app.bookdock.android.ui.library.BookCoverView
import app.bookdock.android.ui.reader.formatRelativeIdeaTime
import app.bookdock.android.ui.theme.BookdockTheme
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * User profile page supporting both standalone local mode and server own/public mode,
 * mirroring iOS `ProfileView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    isOwnProfile: Boolean,
    isLocalMode: Boolean,
    userId: String?,
    initialAuthor: InteractionAuthor?,
    localDisplayName: String,
    localBio: String,
    localAvatarBytes: ByteArray?,
    loadLocalSummary: suspend () -> ProfileReadingSummary,
    localBooks: List<app.bookdock.android.model.DeviceBook>,
    readerOpen: Boolean,
    showHidden: Boolean,
    localReadingBooks: List<LibraryBookItem>,
    loadLocalReviews: () -> List<Pair<LibraryBookItem, DeviceBookReview>>,
    loadProfile: suspend (userId: String, force: Boolean) -> Result<ReaderProfile>,
    peekProfile: (userId: String) -> ReaderProfile?,
    loadActivity: suspend (userId: String, filter: PersonalActivityFilter, cursor: String?, force: Boolean) -> Result<ActivityPage>,
    peekActivity: (userId: String, filter: PersonalActivityFilter) -> ActivityPage?,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    modifier: Modifier = Modifier,
    peekCover: CoverPeek? = null,
    loadCover: CoverLoad? = null,
    resolveServerBook: ((ProfileReadingBook) -> LibraryBookItem)? = null,
    showcaseCard: (@Composable (item: LibraryBookItem, onTap: () -> Unit) -> Unit)? = null,
    accountScopeKey: String? = null,
    onOpenAccountSettings: () -> Unit,
    onOpenBook: (LibraryBookItem) -> Unit,
    onOpenServerBook: (ProfileReadingBook) -> Unit,
    onOpenDiscussion: (DiscussionTarget) -> Unit,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
) {
    val errorContext = LocalContext.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val english = LocalConfiguration.current.locales.get(0)?.language == "en"

    var profile by remember(userId) { mutableStateOf(userId?.let(peekProfile)) }
    var loadingProfile by remember(userId) { mutableStateOf(false) }
    var profileError by remember(userId) { mutableStateOf<String?>(null) }

    var activityFilter by remember(userId) { mutableStateOf(PersonalActivityFilter.ALL) }
    var activities by remember(userId) {
        mutableStateOf(userId?.let { peekActivity(it, PersonalActivityFilter.ALL)?.items }.orEmpty())
    }
    var activityNextCursor by remember(userId) {
        mutableStateOf(userId?.let { peekActivity(it, PersonalActivityFilter.ALL)?.nextCursor })
    }
    var activityLoaded by remember(userId) {
        mutableStateOf(userId?.let { peekActivity(it, PersonalActivityFilter.ALL) != null } == true)
    }
    var activityError by remember(userId) { mutableStateOf<String?>(null) }
    var activityRequest by remember(userId) { mutableIntStateOf(0) }
    var activityLoadingMore by remember(userId) { mutableStateOf(false) }
    var activityFilterMenu by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var localSummary by remember(isLocalMode, showHidden) { mutableStateOf<ProfileReadingSummary?>(null) }
    var localRefresh by remember { mutableIntStateOf(0) }
    if (isLocalMode && !readerOpen) {
        LaunchedEffect(localBooks, showHidden, localRefresh) {
            try {
                localSummary = loadLocalSummary()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error.message?.let(onShowToast)
            } finally {
                refreshing = false
            }
        }
    }
    var localReviews by remember { mutableStateOf<List<Pair<LibraryBookItem, DeviceBookReview>>>(emptyList()) }

    fun reloadActivity(targetFilter: PersonalActivityFilter, force: Boolean) {
        val uid = userId ?: return
        val request = ++activityRequest
        activityError = null
        scope.launch {
            val res = loadActivity(uid, targetFilter, null, force)
            if (request != activityRequest || targetFilter != activityFilter) return@launch
            res.onSuccess { page ->
                if (targetFilter == activityFilter) {
                    activities = page.items
                    activityNextCursor = page.nextCursor
                    activityLoaded = true
                }
            }.onFailure {
                if (it is app.bookdock.android.data.server.ServerException && (it.deniesAccess || it.isPermissionOrMissing)) {
                    activities = emptyList()
                    activityNextCursor = null
                    activityLoaded = false
                }
                val message = errorContext.loadFailureMessage(it)
                if (!activityLoaded) activityError = message else if (force) onShowToast(message)
            }
        }
    }

    fun reloadAll(force: Boolean, userInitiated: Boolean = false) {
        if (isLocalMode) {
            localReviews = loadLocalReviews()
            if (userInitiated) {
                refreshing = true
                localRefresh++
            }
            return
        }
        val uid = userId ?: return
        scope.launch {
            if (userInitiated) refreshing = true else if (profile == null) loadingProfile = true
            profileError = null
            val res = loadProfile(uid, force)
            loadingProfile = false
            refreshing = false
            res.onSuccess { profile = it }
                .onFailure {
                    if (it is app.bookdock.android.data.server.ServerException && (it.deniesAccess || it.isPermissionOrMissing)) {
                        profile = null
                        activities = emptyList()
                        activityLoaded = false
                    }
                    val message = errorContext.loadFailureMessage(it)
                    if (profile == null) profileError = message else if (userInitiated) onShowToast(message)
                }
            if (profile != null) reloadActivity(activityFilter, force)
        }
    }

    LaunchedEffect(userId, isLocalMode) { reloadAll(force = false) }

    val navTitle = if (!isOwnProfile) {
        profile?.author?.name ?: initialAuthor?.name ?: stringResource(R.string.profile_title)
    } else {
        stringResource(R.string.profile_title)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .padding(top = app.bookdock.android.ui.stableStatusTopPadding())
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        // Nav bar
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
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.action_back),
                    tint = colors.ink,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = navTitle,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isOwnProfile) {
                val desc = stringResource(R.string.profile_privacy_settings)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onOpenAccountSettings)
                        .semantics { contentDescription = desc },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Settings, null, tint = colors.ink, modifier = Modifier.size(20.dp))
                }
            } else {
                Spacer(modifier = Modifier.size(40.dp))
            }
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { reloadAll(force = true, userInitiated = true) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (isLocalMode) {
                    item(key = "local-hero") {
                        ProfileHeroCard(
                            name = localDisplayName,
                            bio = localBio,
                            avatarKey = null,
                            avatarOverride = localAvatarBytes,
                            badgeText = null,
                            loadAvatarBytes = loadAvatarBytes,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    localSummary?.let { summary ->
                        item(key = "local-stats") {
                            ProfileStatsGrid(
                                summary = summary,
                                english = english,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }
                    if (localReadingBooks.isNotEmpty()) {
                        item(key = "local-showcase") {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                ProfileSectionHeader(
                                    text = stringResource(R.string.archive_reading_now),
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    localReadingBooks.forEach { item ->
                                        if (showcaseCard != null) {
                                            showcaseCard(item) { onOpenBook(item) }
                                        } else {
                                            ShowcaseBookCard(
                                                item = item,
                                                title = item.title,
                                                author = item.displayAuthor.orEmpty(),
                                                progress = item.progressPercent,
                                                accountScopeKey = accountScopeKey,
                                                peekCover = peekCover,
                                                loadCover = loadCover,
                                                onClick = { onOpenBook(item) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item(key = "local-reviews-title") {
                        ProfileSectionHeader(
                            text = stringResource(R.string.review_section_title),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    if (localReviews.isEmpty()) {
                        item(key = "local-reviews-empty") {
                            BookdockGroupedCard(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                shape = BookdockShapeTokens.card,
                            ) {
                                Text(
                                    text = stringResource(R.string.review_empty_prompt),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    } else {
                        items(localReviews, key = { it.first.stableId }) { (book, review) ->
                            BookdockGroupedCard(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                shape = BookdockShapeTokens.card,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenBook(book) }
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = book.title,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        review.rating?.let { StarRatingView(rating = it, starSize = 12.dp) }
                                    }
                                    if (review.title.isNotEmpty()) {
                                        Text(review.title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1)
                                    }
                                    val excerpt = markdownPlainTextExcerpt(review.body, review.bodyFormat, 140)
                                    if (excerpt.isNotEmpty()) {
                                        Text(excerpt, fontSize = 12.5.sp, color = colors.inkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(
                                        text = formatRelativeIdeaTime(review.updatedAt, discussion = false),
                                        fontSize = 11.sp,
                                        color = colors.inkTertiary,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val p = profile
                    when {
                        p != null -> {
                            item(key = "hero") {
                                ProfileHeroCard(
                                    name = p.author.name,
                                    bio = p.author.bio.orEmpty(),
                                    avatarKey = p.author.avatarKey,
                                    avatarOverride = null,
                                    badgeText = joinedBadgeText(p.author.createdAt),
                                    loadAvatarBytes = loadAvatarBytes,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                            if (!isOwnProfile && p.visibility == "private") {
                                item(key = "private") {
                                    BookdockGroupedCard(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        shape = BookdockShapeTokens.card,
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(Icons.Outlined.Lock, null, tint = colors.inkSecondary, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = stringResource(R.string.profile_private_notice),
                                                fontSize = 14.sp,
                                                color = colors.inkSecondary,
                                            )
                                        }
                                    }
                                }
                            } else {
                                if ((isOwnProfile || p.showStats) && p.summary != null) {
                                    item(key = "stats") {
                                        ProfileStatsGrid(
                                            summary = p.summary,
                                            english = english,
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        )
                                    }
                                }
                                if ((isOwnProfile || p.showShowcase) && p.currentlyReading.isNotEmpty()) {
                                    item(key = "showcase") {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            ProfileSectionHeader(
                                                text = stringResource(R.string.archive_reading_now),
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                            )
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState())
                                                    .padding(horizontal = 16.dp),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                p.currentlyReading.forEach { book ->
                                                    val item = resolveServerBook?.invoke(book)
                                                        ?: LibraryBookItem.Server(
                                                            ServerBook(
                                                                id = book.id,
                                                                title = book.title,
                                                                authors = listOfNotNull(book.author),
                                                                format = book.format,
                                                                coverKey = book.coverKey,
                                                                progressPercent = book.progress,
                                                            ),
                                                        )
                                                    if (isOwnProfile && showcaseCard != null) {
                                                        showcaseCard(item) { onOpenServerBook(book) }
                                                    } else {
                                                        ShowcaseBookCard(
                                                            item = item,
                                                            title = book.title,
                                                            author = book.author.orEmpty(),
                                                            progress = book.progress,
                                                            accountScopeKey = accountScopeKey,
                                                            peekCover = peekCover,
                                                            loadCover = loadCover,
                                                            onClick = { onOpenServerBook(book) },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (isOwnProfile || p.showPublicActivity) {
                                    item(key = "activity-header") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            ProfileSectionHeader(text = stringResource(R.string.profile_activity_title))
                                            Spacer(modifier = Modifier.weight(1f))
                                            Box {
                                                Text(
                                                    text = stringResource(
                                                        when (activityFilter) {
                                                            PersonalActivityFilter.ALL -> R.string.activity_filter_all
                                                            PersonalActivityFilter.IDEA -> R.string.activity_filter_idea
                                                            PersonalActivityFilter.REVIEW -> R.string.activity_filter_review
                                                        },
                                                    ),
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = colors.inkSecondary,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(colors.surface)
                                                        .clickable(role = Role.Button) { activityFilterMenu = true }
                                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                                )
                                                BookdockPopupMenu(
                                                    expanded = activityFilterMenu,
                                                    onDismissRequest = { activityFilterMenu = false },
                                                ) {
                                                    PersonalActivityFilter.entries.forEach { candidate ->
                                                        BookdockMenuItem(
                                                            text = stringResource(
                                                                when (candidate) {
                                                                    PersonalActivityFilter.ALL -> R.string.activity_filter_all
                                                                    PersonalActivityFilter.IDEA -> R.string.activity_filter_idea
                                                                    PersonalActivityFilter.REVIEW -> R.string.activity_filter_review
                                                                },
                                                            ),
                                                            selected = activityFilter == candidate,
                                                            onClick = {
                                                                activityFilterMenu = false
                                                                if (activityFilter != candidate) {
                                                                    activityFilter = candidate
                                                                    val cached = userId?.let { peekActivity(it, candidate) }
                                                                    if (cached != null) {
                                                                        activities = cached.items
                                                                        activityNextCursor = cached.nextCursor
                                                                        activityLoaded = true
                                                                    } else {
                                                                        activities = emptyList()
                                                                        activityNextCursor = null
                                                                        activityLoaded = false
                                                                    }
                                                                    reloadActivity(candidate, force = false)
                                                                }
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    when {
                                        !activityLoaded -> {
                                            item(key = "activity-loading") {
                                                val error = activityError
                                                if (error == null) BookdockSkeleton(SkeletonLayout.ACTIVITY)
                                                else BookdockLoadFailure(error) { reloadActivity(activityFilter, true) }
                                            }
                                        }
                                        activities.isEmpty() -> {
                                            item(key = "activity-empty") {
                                                BookdockGroupedCard(
                                                    modifier = Modifier.padding(horizontal = 16.dp),
                                                    shape = BookdockShapeTokens.card,
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.activity_empty_title),
                                                        fontSize = 14.sp,
                                                        color = colors.inkSecondary,
                                                        textAlign = TextAlign.Center,
                                                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                                                    )
                                                }
                                            }
                                        }
                                        else -> {
                                            items(activities, key = { it.eventId }) { entry ->
                                                ActivityCardView(
                                                    item = entry,
                                                    isLibraryScope = false,
                                                    loadAvatarBytes = loadAvatarBytes,
                                                    onOpenAuthor = onOpenAuthor,
                                                    onOpenDiscussion = onOpenDiscussion,
                                                    modifier = Modifier.padding(horizontal = 16.dp),
                                                )
                                            }
                                            if (activityNextCursor != null) {
                                                item(key = "activity-more") {
                                                    LaunchedEffect(activityNextCursor) {
                                                        val uid = userId ?: return@LaunchedEffect
                                                        val cursor = activityNextCursor ?: return@LaunchedEffect
                                                        if (activityLoadingMore) return@LaunchedEffect
                                                        val f = activityFilter
                                                        activityLoadingMore = true
                                                        val res = loadActivity(uid, f, cursor, true)
                                                        activityLoadingMore = false
                                                        res.onSuccess { page ->
                                                            if (f == activityFilter) {
                                                                val ids = activities.map { it.eventId }.toSet()
                                                                activities = activities + page.items.filter { it.eventId !in ids }
                                                                activityNextCursor = page.nextCursor
                                                            }
                                                        }
                                                    }
                                                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                                        CircularProgressIndicator(strokeWidth = 2.dp, color = colors.inkSecondary, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        loadingProfile || (profileError == null && initialAuthor == null && userId != null) -> {
                            item(key = "loading") { BookdockSkeleton(SkeletonLayout.PROFILE) }
                        }
                        profileError != null -> {
                            item(key = "error") {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(profileError.orEmpty(), fontSize = 14.sp, color = colors.inkSecondary, textAlign = TextAlign.Center)
                                    BookdockPillButton(onClick = { reloadAll(force = true) }) {
                                        Text(stringResource(R.string.action_retry))
                                    }
                                }
                            }
                        }
                        initialAuthor != null -> {
                            item(key = "initial-hero") {
                                ProfileHeroCard(
                                    name = initialAuthor.name,
                                    bio = "",
                                    avatarKey = initialAuthor.avatarKey,
                                    avatarOverride = null,
                                    badgeText = null,
                                    loadAvatarBytes = loadAvatarBytes,
                                    modifier = Modifier.padding(horizontal = 16.dp),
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
private fun ProfileHeroCard(
    name: String,
    bio: String,
    avatarKey: String?,
    avatarOverride: ByteArray?,
    badgeText: String?,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    BookdockGroupedCard(modifier = modifier, shape = BookdockShapeTokens.card) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                UserAvatarCircle(
                    name = name,
                    avatarKey = avatarKey,
                    size = 64.dp,
                    overrideBytes = avatarOverride,
                    loadAvatarBytes = loadAvatarBytes,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = name,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!badgeText.isNullOrBlank()) {
                        Text(text = badgeText, fontSize = 12.sp, color = colors.inkSecondary)
                    }
                }
            }
            if (bio.isNotBlank()) {
                Text(text = bio, fontSize = 14.sp, lineHeight = 20.sp, color = colors.inkSecondary)
            }
        }
    }
}

@Composable
private fun ProfileSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = BookdockTheme.colors.inkSecondary,
        modifier = modifier.padding(horizontal = 2.dp),
    )
}

@Composable
private fun ProfileStatsGrid(
    summary: ProfileReadingSummary,
    english: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val durationText = remember(summary.totalSeconds, english) {
        buildStatSegmentsText(durationSegments(summary.totalSeconds, english), colors.ink, colors.inkSecondary)
    }
    val wordsText = remember(summary.totalWordsRead, english) {
        val words = archiveWordMetric(summary.totalWordsRead, english)
        buildStatSegmentsText(listOf(words.value to true, words.unit.orEmpty() to false), colors.ink, colors.inkSecondary)
    }
    val booksText = remember(summary.totalBooks, english) {
        buildStatSegmentsText(
            if (english) listOf("${summary.totalBooks}" to true)
            else listOf("${summary.totalBooks}" to true, "本" to false),
            colors.ink,
            colors.inkSecondary,
        )
    }
    val finishedText = remember(summary.finishedBooks, english) {
        buildStatSegmentsText(
            if (english) listOf("${summary.finishedBooks}" to true)
            else listOf("${summary.finishedBooks}" to true, "本" to false),
            colors.ink,
            colors.inkSecondary,
        )
    }
    val daysText = remember(summary.totalDays, english) {
        buildStatSegmentsText(
            listOf("${summary.totalDays}" to true, (if (english) "days" else "天") to false),
            colors.ink,
            colors.inkSecondary,
        )
    }
    val streakText = remember(summary.currentStreak, english) {
        buildStatSegmentsText(
            listOf("${summary.currentStreak}" to true, (if (english) "days" else "天") to false),
            colors.ink,
            colors.inkSecondary,
        )
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ProfileSectionHeader(text = stringResource(R.string.profile_overview))
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProfileStatTile(
                title = stringResource(R.string.profile_stat_total_time),
                value = durationText,
                icon = Icons.Outlined.Schedule,
                tint = Color(0xFF34C759),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            ProfileStatTile(
                title = stringResource(R.string.profile_stat_words_read),
                value = wordsText,
                icon = Icons.Outlined.Description,
                tint = Color(0xFF5856D6),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProfileStatTile(
                title = stringResource(R.string.profile_stat_books_read),
                value = booksText,
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                tint = Color(0xFFAF52DE),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            ProfileStatTile(
                title = stringResource(R.string.profile_stat_books_finished),
                value = finishedText,
                icon = Icons.Outlined.CheckCircle,
                tint = Color(0xFFFF2D55),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProfileStatTile(
                title = stringResource(R.string.profile_stat_reading_days),
                value = daysText,
                icon = Icons.Outlined.CalendarToday,
                tint = Color(0xFF007AFF),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
            ProfileStatTile(
                title = stringResource(R.string.profile_stat_streak),
                value = streakText,
                subtitle = stringResource(R.string.profile_stat_longest_fmt, summary.longestStreak),
                icon = Icons.Outlined.LocalFireDepartment,
                tint = Color(0xFFFF9500),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

private fun buildStatSegmentsText(
    segments: List<Pair<String, Boolean>>,
    numberColor: Color,
    unitColor: Color,
): AnnotatedString = buildAnnotatedString {
    segments.forEachIndexed { idx, (text, isNumber) ->
        if (isNumber) {
            withStyle(
                SpanStyle(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = numberColor,
                    fontFeatureSettings = "tnum",
                ),
            ) {
                append(text)
            }
        } else {
            if (idx > 0) append(" ")
            withStyle(
                SpanStyle(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    color = unitColor,
                ),
            ) {
                append(text)
            }
            if (idx < segments.lastIndex) append(" ")
        }
    }
}

private fun durationSegments(seconds: Int, english: Boolean): List<Pair<String, Boolean>> {
    val totalMinutes = max(0, seconds / 60)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) {
        if (minutes > 0) {
            listOf(
                "$hours" to true,
                (if (english) "h" else "小时") to false,
                "$minutes" to true,
                (if (english) "m" else "分") to false,
            )
        } else {
            listOf("$hours" to true, (if (english) "h" else "小时") to false)
        }
    } else {
        listOf("$minutes" to true, (if (english) "min" else "分钟") to false)
    }
}

@Composable
private fun ProfileStatTile(
    title: String,
    value: AnnotatedString,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val colors = BookdockTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = colors.surface,
        contentColor = colors.ink,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(tint.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
                }
            }
            Text(
                text = value,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Reserve the subtitle line on every tile so all 6 overview cards share one height (matches iOS ProfileView).
            Text(
                text = subtitle ?: " ",
                fontSize = 11.sp,
                color = if (subtitle != null) colors.inkTertiary else Color.Transparent,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ShowcaseBookCard(
    item: LibraryBookItem,
    title: String,
    author: String,
    progress: Double,
    accountScopeKey: String?,
    peekCover: CoverPeek?,
    loadCover: CoverLoad?,
    onClick: (() -> Unit)? = null,
    overrideCoverBytes: ByteArray? = null,
) {
    val colors = BookdockTheme.colors
    val clamped = progress.coerceIn(0.0, 100.0)
    val coverIdentity = item.coverIdentity(accountScopeKey)
    var loadedCoverBytes by remember(item.stableId, coverIdentity, overrideCoverBytes != null) {
        mutableStateOf(if (overrideCoverBytes != null) null else peekCover?.invoke(item, CoverTier.SMALL))
    }
    var coverLoadFinished by remember(item.stableId, coverIdentity, overrideCoverBytes != null) {
        mutableStateOf(overrideCoverBytes != null || loadedCoverBytes != null || !item.hasConfirmedCover)
    }
    LaunchedEffect(item.stableId, coverIdentity, overrideCoverBytes != null) {
        if (overrideCoverBytes == null && loadedCoverBytes == null && loadCover != null) {
            loadedCoverBytes = runCatching { loadCover(item, CoverTier.SMALL) }.getOrNull()
        }
        coverLoadFinished = true
    }
    val coverBytes = overrideCoverBytes ?: loadedCoverBytes
    Surface(
        modifier = Modifier.width(244.dp).height(94.dp),
        shape = RoundedCornerShape(14.dp),
        color = colors.surface,
        contentColor = colors.ink,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCoverView(
                title = title,
                author = author.ifBlank { null },
                format = item.format,
                paletteSeed = item.paletteSeed,
                customPaletteId = item.customPaletteId,
                coverBytes = coverBytes,
                displayMode = CoverDisplayMode.CROP_2X3,
                compact = true,
                tier = CoverTier.SMALL,
                coverIdentity = coverIdentity,
                showQuietPlaceholder = item.hasConfirmedCover && !coverLoadFinished,
                modifier = Modifier
                    .width(48.dp)
                    .height(68.dp),
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (author.isNotBlank()) {
                    Text(
                        text = author,
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(colors.ink.copy(alpha = if (colors.isDark) 0.16f else 0.10f)),
                    ) {
                        if (clamped > 0.0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth((clamped / 100.0).toFloat())
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(colors.ink),
                            )
                        }
                    }
                    Text(
                        text = "${clamped.roundToInt()}%",
                        fontSize = 11.sp,
                        color = colors.inkSecondary,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
    }
}

@Composable
private fun joinedBadgeText(createdAtMs: Long?): String? {
    if (createdAtMs == null || createdAtMs <= 0L) return null
    val days = max(0L, (System.currentTimeMillis() - createdAtMs) / 86_400_000L).toInt()
    return if (days <= 0) stringResource(R.string.profile_joined_today)
    else stringResource(R.string.profile_joined_days_fmt, days)
}
