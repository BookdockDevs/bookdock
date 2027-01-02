package app.bookdock.android.ui.settings

import android.content.Context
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.DictionaryEngine
import app.bookdock.android.data.device.DictionaryServerGateway
import app.bookdock.android.data.device.DictionarySource
import app.bookdock.android.data.device.DictionaryStore
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryItem
import app.bookdock.android.model.DictionaryRuleFile
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.BookdockTextField
import app.bookdock.android.ui.reader.DictionaryErrorFormatter
import app.bookdock.android.ui.reader.DictionaryOutput
import app.bookdock.android.ui.reader.DictionaryResultView
import app.bookdock.android.ui.reader.buildDictionaryOutput
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

private const val DEFAULT_ONLINE_RULE_JSON = """{
  "kind": "online",
  "request": {
    "method": "GET",
    "url": "https://example.org/{{word}}"
  },
  "extract": {
    "mode": "css",
    "sections": [{ "selector": ".definition" }]
  }
}"""

/**
 * Dictionary creation and rule editor sheet mirroring iOS `DictionaryRuleEditor.swift`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DictionaryRuleEditorSheet(
    store: DictionaryStore,
    serverGateway: DictionaryServerGateway?,
    item: DictionaryItem?,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val invalidErrText = stringResource(R.string.dict_err_invalid)
    val context = LocalContext.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val editable = item == null || (item.mine && !item.isMdx)
    val initialFile = remember(item?.id) { item?.let { store.library.rules[it.id] } }

    var name by remember(item?.id) { mutableStateOf(item?.name.orEmpty()) }
    var external by remember(item?.id) { mutableStateOf(item?.kind == "external") }
    var url by remember(item?.id) {
        mutableStateOf(
            initialFile?.ruleJson?.optString("url", "").orEmpty(),
        )
    }
    var jsonText by remember(item?.id) {
        mutableStateOf(
            if (initialFile?.ruleJson?.optString("kind") == "online") {
                initialFile.prettyRuleJson()
            } else {
                DEFAULT_ONLINE_RULE_JSON
            },
        )
    }
    var shared by remember(item?.id) { mutableStateOf(item?.scope == "instance") }
    var relay by remember(item?.id) { mutableStateOf(item?.let(store::proxy) == true) }
    var testWord by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var previewOutput by remember { mutableStateOf<DictionaryOutput?>(null) }
    var busy by remember { mutableStateOf(false) }
    var expandedEditor by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun clearPreview() {
        previewOutput = null
        error = null
    }

    fun formatJson() {
        try {
            val obj = JSONObject(jsonText)
            jsonText = DictionaryRuleFile.canonicalPrettyJson(obj)
            error = null
        } catch (e: Exception) {
            error = e.message ?: invalidErrText
        }
    }

    fun submit(preview: Boolean) {
        if (busy) return
        activeJob?.cancel()
        busy = true
        error = null
        previewOutput = null
        activeJob = scope.launch {
            try {
                var title = name.trim()
                var file: DictionaryRuleFile? = null
                if (editable) {
                    val ruleObj: JSONObject = if (external) {
                        JSONObject()
                            .put("kind", "external")
                            .put("url", url.trim())
                    } else {
                        val raw = JSONObject(jsonText)
                        if (raw.has("rule") && !raw.isNull("rule")) {
                            val parsed = store.parseRules(jsonText.toByteArray(Charsets.UTF_8)).firstOrNull()
                                ?: throw DictionaryFailure.Invalid()
                            if (title.isEmpty()) title = parsed.name
                            parsed.ruleJson
                        } else {
                            raw
                        }
                    }
                    val envelope = JSONObject()
                        .put("version", 1)
                        .put("name", if (preview && title.isEmpty()) "Preview" else title)
                        .put("rule", ruleObj)
                    file = store.parseRules(envelope.toString().toByteArray(Charsets.UTF_8)).firstOrNull()
                        ?: throw DictionaryFailure.Invalid()
                    val expectedKind = if (external) "external" else "online"
                    if (file.ruleJson.optString("kind") != expectedKind) {
                        throw DictionaryFailure.Invalid()
                    }
                }
                if (preview && file != null) {
                    val startMs = System.currentTimeMillis()
                    val engine = DictionaryEngine(context, DictionarySource())
                    try {
                        val rawResult = if (relay && !external && serverGateway != null) {
                            serverGateway.testRule(file.ruleJson, testWord)
                        } else {
                            engine.direct(file.ruleJson, testWord, serverGateway?.instanceHost) {}
                        }
                        val elapsed = (System.currentTimeMillis() - startMs).toInt()
                        val withElapsed = rawResult.copy(elapsedMs = elapsed)
                        val rendered = buildDictionaryOutput(withElapsed, engine, mdx = false)
                        store.checkContext()
                        previewOutput = rendered
                    } finally {
                        if (previewOutput?.engine !== engine) {
                            engine.dispose()
                        }
                    }
                } else {
                    if (title.isEmpty() || title.length > 100) {
                        throw DictionaryFailure.Invalid()
                    }
                    store.save(
                        item = item,
                        name = title,
                        file = file,
                        shared = shared,
                        relay = relay && !external,
                    )
                    store.checkContext()
                    onSaved()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = DictionaryErrorFormatter.message(context, e, item)
            } finally {
                busy = false
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BookdockSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .imePadding()
                .navigationBarsPadding(),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = if (busy) colors.inkTertiary else colors.inkSecondary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = !busy, role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                Text(
                    text = stringResource(
                        if (item == null) R.string.dict_editor_new_title else R.string.dict_editor_edit_title,
                    ),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.inkSecondary,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.action_save),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { submit(preview = false) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (error != null) {
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = colors.destructive,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = error.orEmpty(),
                                fontSize = 13.sp,
                                color = colors.destructive,
                            )
                        }
                    }
                }

                // Type picker sits directly on the grouped canvas, never wrapped inside a card
                if (editable) {
                    BookdockSegmentedControl(
                        options = listOf(
                            stringResource(R.string.dict_editor_type_online),
                            stringResource(R.string.dict_editor_type_external),
                        ),
                        selectedIndex = if (external) 1 else 0,
                        onSelect = { index ->
                            external = index == 1
                            clearPreview()
                        },
                    )
                }

                // Basic info
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        BookdockTextField(
                            value = name,
                            onValueChange = { name = it },
                            placeholder = stringResource(R.string.dict_editor_name),
                            singleLine = true,
                            bordered = false,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                        if (!editable && item != null) {
                            val label = if (!item.domain.isNullOrBlank()) {
                                R.string.dict_editor_source to item.domain
                            } else if (item.fileNames.isNotEmpty()) {
                                R.string.dict_editor_files to item.fileNames.joinToString(", ")
                            } else null
                            if (label != null) {
                                BookdockInsetDivider(startIndent = 16.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(label.first),
                                        fontSize = 14.sp,
                                        color = colors.inkSecondary,
                                    )
                                    Text(
                                        text = label.second,
                                        fontSize = 14.sp,
                                        color = colors.ink,
                                    )
                                }
                            }
                        }
                    }
                }

                if (editable) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            if (external) {
                                Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                    BasicTextField(
                                        value = url,
                                        onValueChange = {
                                            url = it
                                            clearPreview()
                                        },
                                        textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                                        cursorBrush = SolidColor(colors.ink),
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.None,
                                            autoCorrectEnabled = false,
                                            keyboardType = KeyboardType.Uri,
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                        decorationBox = { inner ->
                                            if (url.isEmpty()) {
                                                Text(
                                                    text = "https://example.org/{{word}}",
                                                    fontSize = 15.sp,
                                                    color = colors.inkTertiary,
                                                )
                                            }
                                            inner()
                                        },
                                    )
                                }
                            } else {
                                Column {
                                    BasicTextField(
                                        value = jsonText,
                                        onValueChange = {
                                            jsonText = it
                                            clearPreview()
                                        },
                                        textStyle = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            color = colors.ink,
                                        ),
                                        cursorBrush = SolidColor(colors.ink),
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.None,
                                            autoCorrectEnabled = false,
                                            keyboardType = KeyboardType.Ascii,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 200.dp)
                                            .padding(14.dp),
                                    )
                                    BookdockInsetDivider(startIndent = 14.dp)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.dict_editor_format),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button) { formatJson() }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                        Text(
                                            text = stringResource(R.string.dict_editor_fullscreen),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable(role = Role.Button) { expandedEditor = true }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = stringResource(R.string.dict_editor_url_hint),
                            fontSize = 12.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }

                    if (!external && serverGateway != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Switch) {
                                            relay = !relay
                                            clearPreview()
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(R.string.dict_editor_relay),
                                        fontSize = 14.5.sp,
                                        color = colors.ink,
                                    )
                                    BookdockSwitch(
                                        checked = relay,
                                        onCheckedChange = {
                                            relay = it
                                            clearPreview()
                                        },
                                    )
                                }
                            }
                            Text(
                                text = stringResource(R.string.dict_editor_relay_footer),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        }
                    }

                    // Test preview
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.dict_editor_test_preview),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                BasicTextField(
                                    value = testWord,
                                    onValueChange = {
                                        testWord = it
                                        clearPreview()
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                                    cursorBrush = SolidColor(colors.ink),
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.None,
                                        autoCorrectEnabled = false,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                    decorationBox = { inner ->
                                        if (testWord.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.dict_editor_test_word),
                                                fontSize = 15.sp,
                                                color = colors.inkTertiary,
                                            )
                                        }
                                        inner()
                                    },
                                )
                                app.bookdock.android.ui.components.BookdockSecondaryButton(
                                    onClick = { submit(preview = true) },
                                    enabled = !busy && testWord.trim().isNotEmpty(),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.dict_editor_test_preview),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                            val output = previewOutput
                            if (output != null) {
                                BookdockInsetDivider()
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(if (output.markup != null) 240.dp else 110.dp),
                                ) {
                                    DictionaryResultView(
                                        output = output,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                        val ms = previewOutput?.result?.elapsedMs
                        if (ms != null) {
                            Text(
                                text = "$ms ms",
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        }
                    }
                }

                if (store.isOwner && item?.isLocal != true) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Switch) { shared = !shared }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.dict_editor_share_instance),
                                    fontSize = 14.5.sp,
                                    color = colors.ink,
                                )
                                BookdockSwitch(
                                    checked = shared,
                                    onCheckedChange = { shared = it },
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.dict_editor_share_instance_footer),
                            fontSize = 12.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (expandedEditor) {
        val fullState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        BookdockSheet(
            onDismissRequest = { expandedEditor = false },
            sheetState = fullState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.95f)
                    .imePadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "JSON",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                    Text(
                        text = stringResource(R.string.action_done),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { expandedEditor = false }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                BasicTextField(
                    value = jsonText,
                    onValueChange = {
                        jsonText = it
                        clearPreview()
                    },
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = colors.ink,
                    ),
                    cursorBrush = SolidColor(colors.ink),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(colors.surface)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                )
            }
        }
    }
}
