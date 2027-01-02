package app.bookdock.android.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ProfilePreferences
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.interactions.UserAvatarCircle
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Account / local profile editor, privacy toggles, avatar upload/remove, and password change,
 * mirroring iOS `AccountProfileView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountProfileScreen(
    isSignedIn: Boolean,
    initialName: String,
    initialBio: String,
    initialAvatarKey: String?,
    localAvatarBytes: ByteArray?,
    privacyPrefs: ProfilePreferences,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    onSaveProfile: suspend (name: String, bio: String) -> Result<Pair<String, String>>,
    onUploadAvatar: suspend (ByteArray) -> Result<Pair<String?, ByteArray?>>,
    onRemoveAvatar: suspend () -> Result<Unit>,
    onUpdatePrivacy: suspend (isPublic: Boolean?, showStats: Boolean?, showShowcase: Boolean?, showActivity: Boolean?) -> Result<ProfilePreferences>,
    onChangePassword: suspend (oldPassword: String, newPassword: String) -> Result<Unit>,
    onRefreshServerProfile: suspend () -> Result<Triple<String, String, String?>>,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onPasswordChanged: () -> Unit = onBack,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var username by remember(isSignedIn, initialName) { mutableStateOf(initialName) }
    var bio by remember(isSignedIn, initialBio) { mutableStateOf(initialBio) }
    var savedUsername by remember(isSignedIn, initialName) { mutableStateOf(initialName) }
    var savedBio by remember(isSignedIn, initialBio) { mutableStateOf(initialBio) }
    var avatarKey by remember(isSignedIn, initialAvatarKey) { mutableStateOf(initialAvatarKey) }
    var avatarBytes by remember(isSignedIn, localAvatarBytes) { mutableStateOf(localAvatarBytes) }
    var privacy by remember(privacyPrefs) { mutableStateOf(privacyPrefs) }

    var avatarMenuOpen by remember { mutableStateOf(false) }
    var savingProfile by remember { mutableStateOf(false) }
    var updatingAvatar by remember { mutableStateOf(false) }
    var updatingPrivacy by remember { mutableStateOf(false) }
    var showChangePassword by remember { mutableStateOf(false) }
    var confirmingDiscard by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val savedLocalMsg = stringResource(R.string.profile_saved_local)
    val savedAccountMsg = stringResource(R.string.profile_saved_account)
    val avatarUpdatedMsg = stringResource(R.string.profile_avatar_updated)
    val avatarRemovedMsg = stringResource(R.string.profile_avatar_removed)
    val passwordChangedMsg = stringResource(R.string.profile_password_changed)

    val hasChanges = username.trim() != savedUsername.trim() || bio.trim() != savedBio.trim()
    val canSave = hasChanges && !savingProfile && bio.trim().length <= 500 &&
        (!isSignedIn || username.trim().isNotEmpty())
    val hasCustomAvatar = if (isSignedIn) !avatarKey.isNullOrBlank() else avatarBytes != null

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        updatingAvatar = true
        errorMessage = null
        scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            }
            if (raw == null || raw.isEmpty()) {
                updatingAvatar = false
                return@launch
            }
            val res = onUploadAvatar(raw)
            updatingAvatar = false
            res.onSuccess { (newKey, newBytes) ->
                avatarKey = newKey
                avatarBytes = newBytes
                onShowToast(avatarUpdatedMsg)
            }.onFailure { if (it !is CancellationException) errorMessage = it.message }
        }
    }

    LaunchedEffect(isSignedIn) {
        if (isSignedIn) {
            onRefreshServerProfile().onSuccess { (n, b, k) ->
                if (!hasChanges) {
                    username = n
                    bio = b
                    savedUsername = n
                    savedBio = b
                }
                avatarKey = k
            }
        }
    }

    fun attemptBack() {
        if (hasChanges) confirmingDiscard = true else onBack()
    }
    BackHandler(enabled = hasChanges) { confirmingDiscard = true }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding(),
    ) {
        // Nav bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasChanges) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = colors.ink,
                    modifier = Modifier
                        .clickable(enabled = !savingProfile, role = Role.Button) { confirmingDiscard = true }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = ::attemptBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.action_back),
                        tint = colors.ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.profile_account_title),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            if (savingProfile) {
                Box(modifier = Modifier.padding(end = 10.dp)) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = colors.inkSecondary, modifier = Modifier.size(18.dp))
                }
            } else {
                Text(
                    text = stringResource(R.string.action_save),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSave) Color(0xFF0A84FF) else colors.inkTertiary,
                    modifier = Modifier
                        .clickable(enabled = canSave, role = Role.Button) {
                            val name = username.trim()
                            val bioVal = bio.trim()
                            savingProfile = true
                            errorMessage = null
                            scope.launch {
                                val res = onSaveProfile(name, bioVal)
                                savingProfile = false
                                res.onSuccess { (finalName, finalBio) ->
                                    username = finalName
                                    bio = finalBio
                                    savedUsername = finalName
                                    savedBio = finalBio
                                    onShowToast(if (isSignedIn) savedAccountMsg else savedLocalMsg)
                                }.onFailure { if (it !is CancellationException) errorMessage = it.message }
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // Avatar section
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    UserAvatarCircle(
                        name = username.ifBlank { stringResource(R.string.profile_default_reader) },
                        avatarKey = if (isSignedIn) avatarKey else null,
                        size = 88.dp,
                        overrideBytes = avatarBytes,
                        loadAvatarBytes = loadAvatarBytes,
                    )
                    if (updatingAvatar) {
                        Box(
                            modifier = Modifier
                                .size(88.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                Box {
                    Text(
                        text = stringResource(R.string.profile_change_avatar),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF0A84FF),
                        modifier = Modifier
                            .clickable(enabled = !updatingAvatar, role = Role.Button) {
                                if (hasCustomAvatar) {
                                    avatarMenuOpen = true
                                } else {
                                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    BookdockPopupMenu(expanded = avatarMenuOpen, onDismissRequest = { avatarMenuOpen = false }) {
                        BookdockMenuItem(
                            text = stringResource(R.string.profile_pick_photo),
                            onClick = {
                                avatarMenuOpen = false
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                        )
                        BookdockMenuItem(
                            text = stringResource(R.string.profile_remove_avatar),
                            destructive = true,
                            onClick = {
                                avatarMenuOpen = false
                                updatingAvatar = true
                                errorMessage = null
                                scope.launch {
                                    val res = onRemoveAvatar()
                                    updatingAvatar = false
                                    res.onSuccess {
                                        avatarKey = null
                                        avatarBytes = null
                                        onShowToast(avatarRemovedMsg)
                                    }.onFailure { if (it !is CancellationException) errorMessage = it.message }
                                }
                            },
                        )
                    }
                }
            }

            // Username / Display name
            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(if (isSignedIn) R.string.profile_username else R.string.profile_display_name),
                        fontSize = 15.sp,
                        color = colors.ink,
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        if (username.isEmpty()) {
                            Text(
                                text = stringResource(if (isSignedIn) R.string.profile_username else R.string.profile_default_reader),
                                fontSize = 15.sp,
                                color = colors.inkTertiary,
                            )
                        }
                        BasicTextField(
                            value = username,
                            onValueChange = { username = it },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 15.sp, color = colors.ink, textAlign = TextAlign.End),
                            cursorBrush = SolidColor(colors.ink),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Bio section
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.profile_bio_section),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        if (bio.isEmpty()) {
                            Text(
                                text = stringResource(R.string.profile_bio_placeholder),
                                fontSize = 15.sp,
                                color = colors.inkTertiary,
                            )
                        }
                        BasicTextField(
                            value = bio,
                            onValueChange = { bio = it },
                            minLines = 3,
                            maxLines = 5,
                            textStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = colors.ink),
                            cursorBrush = SolidColor(colors.ink),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Text(
                    text = "${bio.length} / 500",
                    fontSize = 11.5.sp,
                    color = if (bio.length > 500) colors.destructive else colors.inkTertiary,
                    textAlign = TextAlign.End,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                )
            }

            if (isSignedIn) {
                // Privacy section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.profile_privacy_section),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        fun patchPrivacy(
                            isPublic: Boolean? = null,
                            showStats: Boolean? = null,
                            showShowcase: Boolean? = null,
                            showActivity: Boolean? = null,
                        ) {
                            if (updatingPrivacy) return
                            updatingPrivacy = true
                            errorMessage = null
                            scope.launch {
                                val res = onUpdatePrivacy(isPublic, showStats, showShowcase, showActivity)
                                updatingPrivacy = false
                                res.onSuccess { privacy = it }
                                    .onFailure { if (it !is CancellationException) errorMessage = it.message }
                            }
                        }
                        PrivacyToggleRow(
                            title = stringResource(R.string.profile_privacy_public),
                            checked = privacy.isPublic,
                            enabled = !updatingPrivacy,
                            onCheckedChange = { patchPrivacy(isPublic = it) },
                        )
                        BookdockInsetDivider()
                        PrivacyToggleRow(
                            title = stringResource(R.string.profile_privacy_stats),
                            checked = privacy.showPublicStats,
                            enabled = privacy.isPublic && !updatingPrivacy,
                            onCheckedChange = { patchPrivacy(showStats = it) },
                        )
                        BookdockInsetDivider()
                        PrivacyToggleRow(
                            title = stringResource(R.string.profile_privacy_showcase),
                            checked = privacy.showPublicShowcase,
                            enabled = privacy.isPublic && !updatingPrivacy,
                            onCheckedChange = { patchPrivacy(showShowcase = it) },
                        )
                        BookdockInsetDivider()
                        PrivacyToggleRow(
                            title = stringResource(R.string.profile_privacy_activity),
                            checked = privacy.showPublicActivity,
                            enabled = privacy.isPublic && !updatingPrivacy,
                            onCheckedChange = { patchPrivacy(showActivity = it) },
                        )
                    }
                    Text(
                        text = stringResource(R.string.profile_privacy_footer),
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }

                // Security section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.profile_security_section),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { showChangePassword = true }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.profile_change_password),
                                fontSize = 15.sp,
                                color = colors.ink,
                            )
                        }
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage.orEmpty(),
                    fontSize = 13.sp,
                    color = colors.destructive,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (confirmingDiscard) {
        BookdockDialog(
            onDismissRequest = { confirmingDiscard = false },
            title = stringResource(R.string.profile_discard_title),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.profile_discard_cancel),
                onLeadingClick = { confirmingDiscard = false },
                trailingText = stringResource(R.string.profile_discard_confirm),
                onTrailingClick = { confirmingDiscard = false; onBack() },
                trailingDestructive = true,
            )
        }
    }

    if (showChangePassword) {
        var oldPw by remember { mutableStateOf("") }
        var newPw by remember { mutableStateOf("") }
        var confirmPw by remember { mutableStateOf("") }
        var savingPw by remember { mutableStateOf(false) }
        var pwError by remember { mutableStateOf<String?>(null) }
        val mismatch = confirmPw.isNotEmpty() && newPw != confirmPw
        val canSubmitPw = oldPw.isNotEmpty() && newPw.isNotEmpty() && newPw == confirmPw && !savingPw

        BookdockSheet(
            onDismissRequest = { if (!savingPw) showChangePassword = false },
            containerColor = colors.groupedCanvas,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .padding(bottom = 24.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !savingPw, role = Role.Button) { showChangePassword = false }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.action_cancel),
                            fontSize = 15.sp,
                            color = colors.ink,
                        )
                    }
                    Text(
                        text = stringResource(R.string.profile_change_password),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canSubmitPw, role = Role.Button) {
                                savingPw = true
                                pwError = null
                                scope.launch {
                                    val res = onChangePassword(oldPw, newPw)
                                    savingPw = false
                                    res.onSuccess {
                                        showChangePassword = false
                                        onShowToast(passwordChangedMsg)
                                        onPasswordChanged()
                                    }.onFailure { pwError = it.message }
                                }
                            }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.action_save),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canSubmitPw) Color(0xFF0A84FF) else colors.inkTertiary,
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        PasswordRow(stringResource(R.string.profile_password_current), oldPw) { oldPw = it }
                        BookdockInsetDivider()
                        PasswordRow(stringResource(R.string.profile_password_new), newPw) { newPw = it }
                        BookdockInsetDivider()
                        PasswordRow(stringResource(R.string.profile_password_confirm), confirmPw) { confirmPw = it }
                    }
                    if (mismatch) {
                        Text(
                            text = stringResource(R.string.profile_password_mismatch),
                            fontSize = 12.5.sp,
                            color = colors.destructive,
                        )
                    }
                    if (!pwError.isNullOrBlank()) {
                        Text(text = pwError.orEmpty(), fontSize = 12.5.sp, color = colors.destructive)
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacyToggleRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            color = if (enabled) colors.ink else colors.inkTertiary,
            modifier = Modifier.weight(1f),
        )
        BookdockSwitch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PasswordRow(placeholder: String, value: String, onValueChange: (String) -> Unit) {
    val colors = BookdockTheme.colors
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        if (value.isEmpty()) {
            Text(text = placeholder, fontSize = 15.sp, color = colors.inkTertiary)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
            cursorBrush = SolidColor(colors.ink),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
