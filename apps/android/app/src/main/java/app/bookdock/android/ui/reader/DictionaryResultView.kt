package app.bookdock.android.ui.reader

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.bookdock.android.R
import app.bookdock.android.data.device.DictionaryEngineRunner
import app.bookdock.android.data.device.DictionarySource
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.DictionaryFailure
import app.bookdock.android.model.DictionaryItem
import app.bookdock.android.model.DictionaryResult
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class DictionaryOutput(
    val id: String = UUID.randomUUID().toString(),
    val result: DictionaryResult,
    val markup: String?,
    val engine: DictionaryEngineRunner,
)

suspend fun buildDictionaryOutput(
    result: DictionaryResult,
    engine: DictionaryEngineRunner,
    mdx: Boolean,
): DictionaryOutput {
    val html = result.html
    val matched = !html.isNullOrEmpty() && (if (mdx) result.headword != null else result.status == "matched")
    val markup = if (matched) {
        val raw = engine.runRaw("render", JSONObject().put("html", html).put("mdx", mdx))
        val unwrapped = runCatching { JSONArray("[$raw]").getString(0) }.getOrNull()
        unwrapped?.let(::rewriteDictionaryLinksForNative)
    } else {
        null
    }
    return DictionaryOutput(result = result, markup = markup, engine = engine)
}

/**
 * Rewrites sanitized `data-dictionary-entry` and `data-sound-src` anchors produced by
 * `dictionary-document.ts` into custom href schemes so the rendering WebView can keep
 * `javaScriptEnabled = false` completely disabled.
 */
internal fun rewriteDictionaryLinksForNative(html: String): String {
    val anchorRegex = Regex("""<a\b([^>]*)>""", RegexOption.IGNORE_CASE)
    val entryAttrRegex = Regex("""data-dictionary-entry\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    val soundAttrRegex = Regex("""data-sound-src\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    val hrefAttrRegex = Regex("""\bhref\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)""", RegexOption.IGNORE_CASE)

    return anchorRegex.replace(html) { match ->
        val attrs = match.groupValues[1]
        val entryMatch = entryAttrRegex.find(attrs)
        val soundMatch = soundAttrRegex.find(attrs)
        val targetHref = when {
            entryMatch != null -> {
                val raw = unescapeHtmlAttr(entryMatch.groupValues[1].ifEmpty { entryMatch.groupValues[2] })
                "bookdock-entry://lookup?word=" + URLEncoder.encode(raw, "UTF-8")
            }
            soundMatch != null -> {
                val raw = unescapeHtmlAttr(soundMatch.groupValues[1].ifEmpty { soundMatch.groupValues[2] })
                "bookdock-sound://play?src=" + URLEncoder.encode(raw, "UTF-8")
            }
            else -> return@replace match.value
        }
        val replaced = if (hrefAttrRegex.containsMatchIn(attrs)) {
            hrefAttrRegex.replace(attrs, """href="$targetHref"""")
        } else {
            """$attrs href="$targetHref""""
        }
        "<a$replaced>"
    }
}

private fun unescapeHtmlAttr(value: String): String = value
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&#x27;", "'")

internal object DictionaryErrorFormatter {
    fun message(context: Context, error: Throwable, current: DictionaryItem?): String = when (error) {
        is DictionaryFailure.Timeout, is java.io.InterruptedIOException -> context.getString(R.string.dict_err_timeout)
        is DictionaryFailure.Invalid -> context.getString(R.string.dict_err_invalid)
        is DictionaryFailure.Changed -> context.getString(R.string.dict_err_changed)
        is DictionaryFailure.Offline -> context.getString(R.string.dict_err_offline)
        is DictionaryFailure.TooLarge -> context.getString(R.string.dict_err_too_large)
        is DictionaryFailure.Unavailable -> context.getString(R.string.dict_err_unavailable)
        is DictionaryFailure.Validation -> error.detail
        is ServerException.Api -> when {
            error.code == "DICTIONARY_CHANGED" -> context.getString(R.string.dict_err_changed)
            error.code == "DICTIONARY_TIMEOUT" -> context.getString(R.string.dict_err_timeout)
            error.code == "DICTIONARY_INVALID" && current?.kind == "online" ->
                context.getString(R.string.dict_err_online_invalid)
            !error.serverMessage.isNullOrBlank() -> error.serverMessage
            else -> context.getString(R.string.dict_err_unavailable)
        }
        else -> error.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.dict_err_unavailable)
    }

    fun fallbackUrl(error: Throwable): String? {
        val api = error as? ServerException.Api ?: return null
        val details = api.details ?: return null
        return DictionaryResult.fromJson(details).safeExternalUrl()
    }
}

internal object SystemTextLookup {
    fun openProcessText(context: Context, text: String, chooserTitle: String): Boolean {
        val query = text.trim()
        if (query.isEmpty()) return false
        val intent = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, query)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun openExternalUrl(context: Context, url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank()) return false
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}

@Composable
fun DictionaryResultView(
    output: DictionaryOutput,
    domain: String? = null,
    showInlineLink: Boolean = true,
    onNavigate: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = BookdockTheme.colors
    val markup = output.markup
    val link = output.result.safeExternalUrl()

    when {
        markup != null -> {
            Column(modifier = modifier.fillMaxSize()) {
                DictionaryDefinitionWebView(
                    outputId = output.id,
                    markup = markup,
                    engine = output.engine,
                    onNavigate = onNavigate,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                if (showInlineLink && link != null) {
                    BookdockInsetDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { SystemTextLookup.openExternalUrl(context, link) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.dict_open_in_browser),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                }
            }
        }
        link != null -> {
            val host = domain ?: runCatching { Uri.parse(link).host }.getOrNull()
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (!host.isNullOrBlank()) {
                    Text(
                        text = host,
                        fontSize = 13.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                OutlinedButton(
                    onClick = { SystemTextLookup.openExternalUrl(context, link) },
                    shape = BookdockShapeTokens.control,
                    border = BorderStroke(0.5.dp, colors.cardBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.ink),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.dict_open_in_browser),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        else -> {
            Box(
                modifier = modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.dict_not_found),
                    fontSize = 14.sp,
                    color = colors.inkSecondary,
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DictionaryDefinitionWebView(
    outputId: String,
    markup: String,
    engine: DictionaryEngineRunner,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val playerHolder = remember(outputId) { DictionarySoundPlayer() }
    val webViewHolder = remember(outputId) { arrayOfNulls<WebView>(1) }

    val fgHex = remember(colors.ink) { toCssHex(colors.ink.toArgb()) }
    val subHex = remember(colors.inkSecondary) { toCssHex(colors.inkSecondary.toArgb()) }
    val accentHex = remember(colors.ink) { toCssHex(colors.ink.toArgb()) }
    val themedMarkup = remember(markup, fgHex, subHex, accentHex) {
        val overrideStyle = "<style>html,body{background:transparent!important;color:$fgHex!important;font-size:15px!important;line-height:1.6!important}h3{color:$subHex!important}a{color:$accentHex!important}</style>"
        if (markup.contains("</head>", ignoreCase = true)) {
            markup.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$overrideStyle</head>")
        } else {
            overrideStyle + markup
        }
    }

    DisposableEffect(outputId) {
        onDispose {
            playerHolder.stopAndRelease()
            webViewHolder[0]?.let { view ->
                view.stopLoading()
                view.destroy()
            }
            webViewHolder[0] = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                        val uri = request.url ?: return true
                        when (uri.scheme) {
                            "bookdock-entry" -> {
                                val word = uri.getQueryParameter("word").orEmpty().trim()
                                if (word.isNotEmpty() && word.length <= 500) {
                                    view?.post { onNavigate(word) }
                                }
                            }
                            "bookdock-sound" -> {
                                val src = uri.getQueryParameter("src").orEmpty()
                                val key = extractDictResourceKey(runCatching { Uri.parse(src) }.getOrNull())
                                if (key != null) {
                                    playerHolder.play(scope, engine, key)
                                }
                            }
                        }
                        return true
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest,
                    ): WebResourceResponse? {
                        val uri = request.url ?: return null
                        if (!uri.scheme.equals("dict-resource", ignoreCase = true)) return null
                        val key = extractDictResourceKey(uri)
                            ?: return WebResourceResponse("text/plain", "UTF-8", 400, "Bad Request", emptyMap(), null)
                        return try {
                            val bytes = runBlocking(Dispatchers.IO) { engine.resource(key) }
                            val ext = key.substringAfterLast('.', "").lowercase()
                            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                                ?: "application/octet-stream"
                            WebResourceResponse(mime, null, 200, "OK", emptyMap(), ByteArrayInputStream(bytes))
                        } catch (_: CancellationException) {
                            null
                        } catch (_: Exception) {
                            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)
                        }
                    }
                }
                loadDataWithBaseURL(null, themedMarkup, "text/html", "UTF-8", null)
                webViewHolder[0] = this
            }
        },
        update = { view ->
            if (view.tag != themedMarkup) {
                view.tag = themedMarkup
                view.loadDataWithBaseURL(null, themedMarkup, "text/html", "UTF-8", null)
            }
        },
    )
}

private fun extractDictResourceKey(uri: Uri?): String? {
    if (uri == null || !uri.scheme.equals("dict-resource", ignoreCase = true) || uri.host != "local") {
        return null
    }
    val key = uri.getQueryParameter("key") ?: return null
    val len = key.toByteArray(Charsets.UTF_8).size
    return if (key.isNotEmpty() && len <= DictionarySource.MAX_RESOURCE_KEY_BYTES) key else null
}

private fun toCssHex(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

private class DictionarySoundPlayer {
    private var job: Job? = null
    private var player: MediaPlayer? = null

    fun play(scope: kotlinx.coroutines.CoroutineScope, engine: DictionaryEngineRunner, key: String) {
        stopAndRelease()
        job = scope.launch {
            val data = try {
                withContext(Dispatchers.IO) { engine.resource(key) }
            } catch (_: Exception) {
                return@launch
            }
            if (data.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                runCatching {
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        setDataSource(InMemoryMediaDataSource(data))
                        setOnCompletionListener { releaseSafely(it) }
                        setOnErrorListener { media, _, _ ->
                            releaseSafely(media)
                            true
                        }
                        prepare()
                        start()
                    }
                    player = mp
                }
            }
        }
    }

    private fun releaseSafely(target: MediaPlayer) {
        if (player === target) player = null
        runCatching {
            target.stop()
        }
        runCatching { target.release() }
    }

    fun stopAndRelease() {
        job?.cancel()
        job = null
        player?.let { mp ->
            player = null
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
    }
}

private class InMemoryMediaDataSource(private val data: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= data.size) return -1
        val start = position.toInt()
        val count = minOf(size, data.size - start)
        System.arraycopy(data, start, buffer, offset, count)
        return count
    }

    override fun getSize(): Long = data.size.toLong()
    override fun close() {}
}
