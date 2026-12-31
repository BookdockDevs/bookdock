package app.bookdock.android.ui.library

import app.bookdock.android.data.server.ServerException
import app.bookdock.android.ui.loadFailureMessage
import androidx.compose.ui.platform.LocalContext
import app.bookdock.android.ui.components.BookdockDelayedLoading
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PeopleOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.LibraryInvitePreview
import app.bookdock.android.model.ServerLibrary
import app.bookdock.android.model.extractInviteToken
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogTextField
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

/**
 * Discover and join public or password-protected shared libraries, or join via
 * an invite link/token, mirroring iOS `LibraryDiscoverySheet.swift`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryDiscoverySheet(
    initialLibraries: List<ServerLibrary>,
    onShowToast: (String) -> Unit,
    instanceUrl: String?,
    onDismiss: () -> Unit,
    onLoadDiscoverable: suspend () -> Result<List<ServerLibrary>>,
    onPreviewInvite: suspend (String) -> Result<LibraryInvitePreview>,
    onJoinByInvite: suspend (String, LibraryInvitePreview) -> Result<ServerLibrary>,
    onJoinLibrary: suspend (ServerLibrary, String?) -> Result<ServerLibrary>,
    onEnterLibrary: (ServerLibrary) -> Unit,
) {
    val errorContext = LocalContext.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var search by remember { mutableStateOf("") }
    var libraries by remember { mutableStateOf(initialLibraries) }
    var refreshing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var joiningId by remember { mutableStateOf<String?>(null) }
    var passwordTarget by remember { mutableStateOf<ServerLibrary?>(null) }
    var passwordInput by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(initialLibraries.isNotEmpty()) }

    var inviteInput by remember { mutableStateOf("") }
    var invitePreview by remember { mutableStateOf<LibraryInvitePreview?>(null) }
    var previewedToken by remember { mutableStateOf<String?>(null) }
    var previewingInvite by remember { mutableStateOf(false) }
    var joiningInvite by remember { mutableStateOf(false) }
    var inviteError by remember { mutableStateOf<String?>(null) }

    val parsedToken = remember(inviteInput, instanceUrl) {
        extractInviteToken(inviteInput, instanceUrl)
    }

    val filteredLibraries = remember(libraries, search) {
        val q = search.trim()
        if (q.isEmpty()) libraries
        else libraries.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.description?.contains(q, ignoreCase = true) == true
        }
    }

    val wrongPassword = stringResource(R.string.discovery_wrong_password)
    val invalidInvite = stringResource(R.string.discovery_bad_invite)
    fun errorText(error: Throwable): String = when ((error as? ServerException.Api)?.code) {
        "INVALID_LIBRARY_PASSWORD" -> wrongPassword
        "INVITE_CODE_INVALID" -> invalidInvite
        else -> errorContext.loadFailureMessage(error, R.string.toc_rule_operation_failed)
    }

    suspend fun reload() {
        loading = true
        loadError = null
        onLoadDiscoverable()
            .onSuccess { libraries = it; loaded = true }
            .onFailure {
                if (it is ServerException && it.deniesAccess) {
                    libraries = emptyList()
                    loaded = false
                }
                val message = errorContext.loadFailureMessage(it)
                if (!loaded) loadError = message else if (refreshing) onShowToast(message)
            }
        loading = false
        refreshing = false
    }

    fun lookupInvite() {
        val token = parsedToken ?: return
        if (previewingInvite || joiningInvite) return
        previewingInvite = true
        inviteError = null
        scope.launch {
            onPreviewInvite(token)
                .onSuccess {
                    if (extractInviteToken(inviteInput, instanceUrl) != token) return@onSuccess
                    invitePreview = it
                    previewedToken = token
                }
                .onFailure { if (extractInviteToken(inviteInput, instanceUrl) == token) inviteError = errorText(it) }
            previewingInvite = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    BookdockSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.discovery_title),
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }

            // Search bar (pill shape matching iOS .searchable)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
                BasicTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    textStyle = TextStyle(color = colors.ink, fontSize = 15.sp),
                    cursorBrush = SolidColor(colors.ink),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (search.isEmpty()) {
                            Text(
                                text = stringResource(R.string.discovery_search_placeholder),
                                color = colors.inkTertiary,
                                fontSize = 15.sp,
                            )
                        }
                        inner()
                    },
                )
            }

            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { refreshing = true; scope.launch { reload() } },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp),
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Invite section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.discovery_invite_section),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(start = 14.dp),
                    )
                    BookdockGroupedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Link,
                                contentDescription = null,
                                tint = colors.inkSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                            BasicTextField(
                                value = inviteInput,
                                enabled = !joiningInvite,
                                onValueChange = {
                                    inviteInput = it
                                    inviteError = null
                                    invitePreview = null
                                    previewedToken = null
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { lookupInvite() }),
                                textStyle = TextStyle(color = colors.ink, fontSize = 14.5.sp),
                                cursorBrush = SolidColor(colors.ink),
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    if (inviteInput.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.discovery_invite_placeholder),
                                            color = colors.inkTertiary,
                                            fontSize = 14.sp,
                                        )
                                    }
                                    inner()
                                },
                            )
                            TextButton(
                                enabled = !joiningInvite && !previewingInvite && parsedToken != null,
                                onClick = { lookupInvite() },
                            ) {
                                if (previewingInvite) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Text(
                                        text = stringResource(R.string.discovery_lookup),
                                        color = if (parsedToken != null) colors.ink else colors.inkTertiary,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                        val invalidLink = inviteInput.contains("://") && parsedToken == null
                        if (inviteError != null || invalidLink) {
                            BookdockInsetDivider(startIndent = 14.dp)
                            Text(
                                text = inviteError ?: stringResource(R.string.directory_invite_instance),
                                color = colors.destructive,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                        val preview = invitePreview
                        val token = previewedToken
                        if (preview != null && token != null && token == parsedToken) {
                            BookdockInsetDivider(startIndent = 14.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preview.libraryName,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                    )
                                    if (!preview.description.isNullOrBlank()) {
                                        Text(
                                            text = preview.description,
                                            fontSize = 12.5.sp,
                                            color = colors.inkSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(top = 2.dp),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.discovery_work_count_fmt, preview.workCount),
                                            fontSize = 12.sp,
                                            color = colors.inkTertiary,
                                        )
                                        if (preview.memberCount > 0) {
                                            Text(
                                                text = stringResource(R.string.discovery_member_count_fmt, preview.memberCount),
                                                fontSize = 12.sp,
                                                color = colors.inkTertiary,
                                            )
                                        }
                                    }
                                }
                                TextButton(
                                    enabled = !joiningInvite,
                                    onClick = {
                                        if (extractInviteToken(inviteInput, instanceUrl) != token) return@TextButton
                                        if (preview.alreadyMember) {
                                            onEnterLibrary(preview.library())
                                            onDismiss()
                                            return@TextButton
                                        }
                                        joiningInvite = true
                                        scope.launch {
                                            onJoinByInvite(token, preview)
                                                .onSuccess { joined ->
                                                    onEnterLibrary(joined)
                                                    onDismiss()
                                                }
                                                .onFailure { inviteError = errorText(it) }
                                            joiningInvite = false
                                        }
                                    },
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (preview.alreadyMember) R.string.discovery_enter else R.string.discovery_join,
                                        ),
                                        color = colors.ink,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }

                // Discover list section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.discovery_libraries_section),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(start = 14.dp),
                    )
                    BookdockGroupedCard {
                        when {
                            loading && !loaded -> {
                                BookdockDelayedLoading {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Text(
                                            text = stringResource(R.string.loading),
                                            fontSize = 14.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                }
                            }
                            loadError != null && libraries.isEmpty() -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = loadError.orEmpty(),
                                        fontSize = 13.5.sp,
                                        color = colors.inkSecondary,
                                    )
                                    TextButton(onClick = { scope.launch { reload() } }) {
                                        Text(text = stringResource(R.string.action_retry), color = colors.ink)
                                    }
                                }
                            }
                            filteredLibraries.isEmpty() -> {
                                Text(
                                    text = stringResource(if (search.isBlank()) R.string.discovery_empty else R.string.discovery_no_results),
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                            else -> {
                                filteredLibraries.forEachIndexed { index, lib ->
                                    if (index > 0) BookdockInsetDivider(startIndent = 46.dp)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (lib.visibility == "password") Icons.Outlined.Lock else Icons.Outlined.PeopleOutline,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(19.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = lib.name,
                                                fontSize = 15.sp,
                                                color = colors.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (!lib.description.isNullOrBlank()) {
                                                Text(
                                                    text = lib.description,
                                                    fontSize = 12.5.sp,
                                                    color = colors.inkSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(top = 2.dp),
                                            ) {
                                                VisibilityBadge(visibility = lib.visibility)
                                                Text(
                                                    text = stringResource(R.string.discovery_work_count_fmt, lib.workCount),
                                                    fontSize = 12.sp,
                                                    color = colors.inkTertiary,
                                                )
                                            }
                                        }
                                        if (joiningId == lib.id) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            TextButton(
                                                onClick = {
                                                    if (lib.isJoined) {
                                                        onEnterLibrary(lib)
                                                        onDismiss()
                                                    } else if (lib.visibility == "password") {
                                                        passwordInput = ""
                                                        passwordError = null
                                                        passwordTarget = lib
                                                    } else {
                                                        joiningId = lib.id
                                                        scope.launch {
                                                            onJoinLibrary(lib, null)
                                                                .onSuccess { joined ->
                                                                    libraries = libraries.map { if (it.id == lib.id) joined else it }
                                                                }
                                                                .onFailure { onShowToast(errorText(it)) }
                                                            joiningId = null
                                                        }
                                                    }
                                                },
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        if (lib.isJoined) R.string.discovery_enter else R.string.discovery_join,
                                                    ),
                                                    color = colors.ink,
                                                    fontWeight = FontWeight.Medium,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    val pwTarget = passwordTarget
    if (pwTarget != null) {
        BookdockDialog(
            onDismissRequest = { passwordTarget = null },
            title = stringResource(R.string.discovery_password_title_fmt, pwTarget.name),
            message = passwordError,
        ) {
            BookdockDialogTextField(
                value = passwordInput,
                onValueChange = {
                    passwordInput = it
                    passwordError = null
                },
                isPassword = true,
                placeholder = stringResource(R.string.discovery_password_placeholder),
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.discovery_join),
                emphasized = true,
                enabled = passwordInput.isNotEmpty() && joiningId == null,
                onClick = {
                    joiningId = pwTarget.id
                    scope.launch {
                        onJoinLibrary(pwTarget, passwordInput)
                            .onSuccess { joined ->
                                libraries = libraries.map { if (it.id == pwTarget.id) joined else it }
                                passwordTarget = null
                            }
                            .onFailure { passwordError = errorText(it) }
                        joiningId = null
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { passwordTarget = null },
            )
        }
    }

}

@Composable
private fun VisibilityBadge(visibility: String?) {
    val colors = BookdockTheme.colors
    val labelRes = if (visibility == "password") {
        R.string.discovery_visibility_password
    } else {
        R.string.discovery_visibility_public
    }
    Text(
        text = stringResource(labelRes),
        fontSize = 11.sp,
        color = colors.inkSecondary,
        modifier = Modifier
            .background(colors.groupedCanvas, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}
