package app.bookdock.android.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

import app.bookdock.android.R
import app.bookdock.android.model.AppLanguage
import app.bookdock.android.model.BookImportDestination
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPickerChevron
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.BookdockCollapsingTopBar
import app.bookdock.android.ui.TabReselectionEffect
import app.bookdock.android.ui.components.HeaderOffset
import app.bookdock.android.ui.components.collapsedFractionOf
import app.bookdock.android.ui.components.rememberCollapsingHeaderScrollConnection
import app.bookdock.android.ui.components.rememberContentUnderTopBar
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import coil3.compose.AsyncImage

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    reselection: Flow<Unit>? = null,
    state: AppUiState,
    appLanguage: AppLanguage,
    onSetAppLanguage: (AppLanguage) -> Unit,
    onOpenConnect: () -> Unit,
    onSyncNow: () -> Unit,
    onDiscardFailedSyncOps: () -> Unit = {},
    onSignOut: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onOpenSampleBook: () -> Unit,
    onOpenStorageManagement: () -> Unit = {},
    onOpenThirdPartyServices: () -> Unit = {},
    onOpenTts: () -> Unit = {},
    onOpenAi: () -> Unit = {},
    onOpenDictionaries: () -> Unit = {},
    onOpenTocRules: () -> Unit = {},
    onOpenReplacements: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onSetDefaultImportDestination: (BookImportDestination) -> Unit = {},
    onSetNormalizeTitle: (Boolean) -> Unit = {},
    onSetTrashAutoCleanDays: (Int) -> Unit = {},
    active: Boolean = true,
    peekAvatar: () -> ByteArray? = { null },
    loadAvatar: suspend () -> ByteArray? = { null },
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showClearFailedConfirm by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val settingsScrollState = rememberScrollState()
    val maxTitleHeightPx = with(density) { 40.dp.toPx() }
    val headerCollapse = remember { HeaderOffset(0f) }
    TabReselectionEffect(reselection) {
        launch { headerCollapse.animateTo(0f) }
        settingsScrollState.animateScrollTo(0)
    }
    val collapseFraction = collapsedFractionOf(headerCollapse, maxTitleHeightPx)
    val contentUnderBar = rememberContentUnderTopBar(settingsScrollState)
    val headerScrollConnection = rememberCollapsingHeaderScrollConnection(headerCollapse, maxTitleHeightPx)
    val topBarHazeState = rememberHazeState()
    val statusTopPadding = app.bookdock.android.ui.stableStatusTopPadding()
    val headerHeight = statusTopPadding + 48.dp + with(density) { (maxTitleHeightPx - headerCollapse.value).toDp() }

    Box(
        modifier = modifier.fillMaxSize().background(colors.groupedCanvas),
        contentAlignment = Alignment.TopCenter,
    ) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .hazeSource(topBarHazeState)
            .nestedScroll(headerScrollConnection)
            .verticalScroll(settingsScrollState)
            .padding(top = headerHeight + 12.dp * (1f - collapseFraction))
            .padding(horizontal = app.bookdock.android.ui.components.BookdockSpacing.pageHorizontal),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 720.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Section 1: Account
        BookdockGroupedCard {
            val account = state.connectedAccount
            if (account == null) {
                val localName = state.localProfile.displayName.ifBlank { stringResource(R.string.profile_default_reader) }
                val localBio = state.localProfile.bio.trim()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onOpenProfile)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (state.localAvatarBytes != null && state.localAvatarBytes.isNotEmpty()) {
                        AsyncImage(
                            model = state.localAvatarBytes,
                            contentDescription = localName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(54.dp).clip(CircleShape),
                        )
                    } else {
                        Box(
                            modifier = Modifier.size(54.dp).clip(CircleShape).background(colors.surfaceMuted),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = localName.take(1).uppercase(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = localName,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = localBio.ifEmpty { stringResource(R.string.profile_view_home) },
                            fontSize = 13.5.sp,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                BookdockInsetDivider(startIndent = 16.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 58.dp)
                        .clickable(role = Role.Button, onClick = onOpenConnect)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.connect_server),
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                        Text(
                            text = stringResource(R.string.connect_server_subtitle),
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                val displayName = state.accountProfile?.title ?: account.userId
                val bio = state.accountProfile?.bio?.trim().orEmpty()
                val avatarKey = state.accountProfile?.avatarKey ?: state.accountProfile?.avatarUrl
                var avatarBytes by remember(account.scopeKey, avatarKey) { mutableStateOf(peekAvatar()) }
                LaunchedEffect(active, account.scopeKey, avatarKey) {
                    if (active && avatarBytes == null) {
                        avatarBytes = loadAvatar()
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onOpenProfile)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (avatarBytes != null && avatarBytes!!.isNotEmpty()) {
                        AsyncImage(
                            model = avatarBytes,
                            contentDescription = displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceMuted),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = displayName.take(1).uppercase(),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = displayName,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (bio.isNotEmpty()) {
                            Text(
                                text = bio,
                                fontSize = 13.5.sp,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.profile_view_home),
                                fontSize = 13.5.sp,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                // Mirror current iOS SettingsView: hide persistent sync status row; only surface when rejected sync ops need attention.
                if (state.syncStatus.rejectedCount > 0) {
                    BookdockInsetDivider(startIndent = 16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.sync_status),
                                fontSize = 15.sp,
                                color = colors.ink,
                            )
                            Text(
                                text = stringResource(
                                    R.string.sync_attention_fmt,
                                    state.syncStatus.rejectedCount,
                                    state.syncStatus.pendingCount,
                                ),
                                fontSize = 12.5.sp,
                                color = colors.destructive,
                            )
                        }
                        Text(
                            text = stringResource(R.string.sync_now),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surfaceMuted)
                                .clickable(role = Role.Button, onClick = onSyncNow)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    BookdockInsetDivider(startIndent = 16.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .clickable(role = Role.Button) { showClearFailedConfirm = true }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.sync_clear_failed),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.destructive,
                        )
                    }
                }
            }
        }

        // Section 2: General (clean, icon-free rows mirroring iOS SettingsView).
        SettingsSection(title = stringResource(R.string.section_general)) {
            SettingsChoiceRow(
                title = stringResource(R.string.appearance_label),
                options = ThemeMode.entries,
                current = state.appThemeMode,
                label = { stringResource(it.appearanceLabel) },
                onSelect = onSetThemeMode,
            )
            BookdockInsetDivider(startIndent = 16.dp)
            SettingsChoiceRow(
                title = stringResource(R.string.language_label),
                options = AppLanguage.entries,
                current = appLanguage,
                label = { stringResource(it.label) },
                onSelect = onSetAppLanguage,
            )
            BookdockInsetDivider(startIndent = 16.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenStorageManagement)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.storage_management),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val totalBytes = state.totalStorageBytes
                    if (state.storageResolved || totalBytes > 0L) {
                        Text(
                            text = Formatter.formatShortFileSize(context, totalBytes),
                            fontSize = 13.5.sp,
                            color = colors.inkSecondary,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Section 2.2: Library (mirrors iOS SettingsView librarySection)
        SettingsSection(title = stringResource(R.string.section_library)) {
            if (state.allowsServerUpload) {
                SettingsChoiceRow(
                    title = stringResource(R.string.settings_default_import_dest),
                    options = BookImportDestination.entries,
                    current = state.defaultImportDestination,
                    label = {
                        stringResource(
                            if (it == BookImportDestination.DEVICE) R.string.settings_import_device
                            else R.string.settings_import_server,
                        )
                    },
                    onSelect = onSetDefaultImportDestination,
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.settings_default_import_dest),
                        fontSize = 14.5.sp,
                        color = colors.ink,
                    )
                    Text(
                        text = stringResource(R.string.settings_import_device),
                        fontSize = 13.5.sp,
                        color = colors.inkSecondary,
                    )
                }
            }
            BookdockInsetDivider(startIndent = 14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Switch) { onSetNormalizeTitle(!state.normalizeTitle) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.settings_normalize_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                BookdockSwitch(
                    checked = state.normalizeTitle,
                    onCheckedChange = onSetNormalizeTitle,
                )
            }
            BookdockInsetDivider(startIndent = 14.dp)
            SettingsChoiceRow(
                title = stringResource(R.string.settings_trash_auto_clean),
                options = listOf(0, 7, 30),
                current = state.trashAutoCleanDays,
                label = { days ->
                    when (days) {
                        0 -> stringResource(R.string.settings_trash_never)
                        7 -> stringResource(R.string.settings_trash_7_days)
                        else -> stringResource(R.string.settings_trash_30_days)
                    }
                },
                onSelect = onSetTrashAutoCleanDays,
            )
            BookdockInsetDivider(startIndent = 14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenThirdPartyServices)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.third_party_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Section 2.5: Reading (mirrors iOS SettingsView reading section order: TTS, Dictionaries, Replacements, Chapter Rules)
        SettingsSection(title = stringResource(R.string.section_reading)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenTts)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.speech_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            BookdockInsetDivider(startIndent = 14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenAi)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.ai_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            BookdockInsetDivider(startIndent = 14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenDictionaries)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.dict_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            BookdockInsetDivider(startIndent = 14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenReplacements)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.replacements_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            BookdockInsetDivider(startIndent = 14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenTocRules)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.toc_rules_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        // Section: About
        val appVersion = remember(context) {
            runCatching {
                val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
                pkg.versionName.orEmpty()
            }.getOrDefault("")
        }
        BookdockGroupedCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .clickable(role = Role.Button, onClick = onOpenAbout)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.about_title),
                    fontSize = 14.5.sp,
                    color = colors.ink,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (appVersion.isNotBlank()) {
                        val normalized = if (appVersion.startsWith("v")) appVersion else "v$appVersion"
                        Text(
                            text = normalized,
                            fontSize = 13.5.sp,
                            color = colors.inkSecondary,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        // Section 3: Developer / Sample
        SettingsSection(title = stringResource(R.string.section_developer)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClick = onOpenSampleBook)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.sample_book),
                    fontSize = 15.sp,
                    color = colors.ink,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Standalone grouped Sign Out card (mirrors iOS SettingsView logoutSection).
        if (state.isConnected) {
            BookdockGroupedCard {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { showSignOutConfirm = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.sign_out),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.destructive,
                    )
                }
            }
        }

        Spacer(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(20.dp + 54.dp),
        )
    }
    }
        BookdockCollapsingTopBar(
            title = stringResource(R.string.tab_settings),
            collapseFraction = collapseFraction,
            contentUnderBar = contentUnderBar,
            background = colors.groupedCanvas,
            hazeState = topBarHazeState,
            modifier = Modifier.align(Alignment.TopCenter),
            trailing = {
            if (state.connectedAccount != null) {
                val bellLabel = if (state.unreadNotificationCount > 0) {
                    stringResource(R.string.notifications_unread_a11y_fmt, state.unreadNotificationCount)
                } else {
                    stringResource(R.string.notifications_title)
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onOpenNotifications),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = bellLabel,
                        tint = colors.ink,
                        modifier = Modifier.size(22.dp),
                    )
                    if (state.unreadNotificationCount > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 8.dp, end = 8.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Color(0xFFFF3B30)),
                        )
                    }
                }
            }
            },
        )
    }

    if (showClearFailedConfirm) {
        BookdockDialog(
            onDismissRequest = { showClearFailedConfirm = false },
            title = stringResource(R.string.sync_clear_failed_title),
            message = stringResource(R.string.sync_clear_failed_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { showClearFailedConfirm = false },
                trailingText = stringResource(R.string.sync_clear_failed),
                onTrailingClick = {
                    showClearFailedConfirm = false
                    onDiscardFailedSyncOps()
                },
                trailingDestructive = true,
            )
        }
    }

    if (showSignOutConfirm) {
        BookdockDialog(
            onDismissRequest = { showSignOutConfirm = false },
            title = stringResource(R.string.sign_out_confirm_title),
            message = stringResource(R.string.sign_out_confirm_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { showSignOutConfirm = false },
                trailingText = stringResource(R.string.sign_out),
                onTrailingClick = {
                    showSignOutConfirm = false
                    onSignOut()
                },
                trailingDestructive = true,
            )
        }
    }
}

@Composable
private fun <T> SettingsChoiceRow(
    title: String,
    options: List<T>,
    current: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    val colors = BookdockTheme.colors
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(role = Role.Button) { expanded = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 14.5.sp,
            color = colors.ink,
        )
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = label(current),
                    fontSize = 13.5.sp,
                    color = colors.inkSecondary,
                )
                BookdockPickerChevron()
            }
            Box(Modifier.align(Alignment.BottomEnd)) {
                BookdockPopupMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    options.forEach { option ->
                        BookdockMenuItem(
                            text = label(option),
                            selected = option == current,
                            onClick = {
                                expanded = false
                                onSelect(option)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = BookdockTheme.colors.inkSecondary,
            modifier = Modifier.padding(start = 10.dp),
        )
        BookdockGroupedCard(content = content)
    }
}

private val ThemeMode.appearanceLabel: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.appearance_system
        ThemeMode.LIGHT -> R.string.appearance_light
        ThemeMode.DARK -> R.string.appearance_dark
    }

private val AppLanguage.label: Int
    get() = when (this) {
        AppLanguage.SYSTEM -> R.string.language_system
        AppLanguage.CHINESE -> R.string.language_chinese
        AppLanguage.ENGLISH -> R.string.language_english
    }
