package app.bookdock.android.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Build
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import app.bookdock.android.R
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.components.BookdockSecondaryButton
import app.bookdock.android.ui.components.BookdockShadowPreset
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.components.bookdockShadow
import app.bookdock.android.ui.theme.BookdockTheme
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.*

private val backgrounds = listOf("#ffffff", "#f9f6f0", "#fbf3ef", "#f1f6ef", "#eef4fa", "#1c1917", "#1f2a52", "#586c8a")
private val swatchResIds = listOf(
    R.string.share_card_bg_white,
    R.string.share_card_bg_cream,
    R.string.share_card_bg_pink,
    R.string.share_card_bg_green,
    R.string.share_card_bg_blue,
    R.string.share_card_bg_black,
    R.string.share_card_bg_navy,
    R.string.share_card_bg_slate,
)
private val templateResIds = listOf(
    R.string.share_card_tpl_classic,
    R.string.share_card_tpl_calendar,
    R.string.share_card_tpl_ink,
    R.string.share_card_tpl_letter,
    R.string.share_card_tpl_brocade,
)
private val brands = listOf("Bookdock", "书坞", "隐藏")
private val brandLabelResIds = listOf(0, R.string.share_card_brand_zh, R.string.share_card_brand_off)
private val brandMenuLabelResIds = listOf(0, R.string.share_card_brand_zh, R.string.share_card_brand_hidden)
internal data class ShareCardStyle(val template: Int, val paper: Int, val font: String, val brand: Int)

internal fun cardText(text: String, limit: Int): String {
    val trimmed = text.trim()
    return if (trimmed.codePointCount(0, trimmed.length) <= limit) trimmed
    else trimmed.substring(0, trimmed.offsetByCodePoints(0, limit)) + "……"
}

internal fun renderCard(
    title: String, author: String?, mark: ReaderMark, reader: String, avatar: Bitmap?,
    style: ShareCardStyle, face: Typeface, include: Boolean,
): Bitmap {
    val template = style.template
    val center = template == 1
    val dark = style.paper >= 5
    val ink = (if (!dark) "#1c1917" else if (style.paper == 7) "#f8fafc" else "#f5f5f4").toColorInt()
    val sub = (if (!dark) "#57534e" else if (style.paper == 7) "#e2e8f0" else "#d6d3d1").toColorInt()
    val muted = (if (style.paper == 7) "#aebdd4" else "#8c857e").toColorInt()
    val margin = listOf(38, 40, 36, 50, 42)[template]
    val width = 440 - 2 * margin
    val idea = !mark.note.isNullOrBlank()
    val body = if (idea) mark.note!!.trim() else mark.text.trim()
    val count = body.codePointCount(0, body.length)
    val baseSize: Float
    val bodyLeading: Float
    val bodyTrackingRatio: Float
    when {
        count <= 60 -> {
            baseSize = 23f
            bodyLeading = 1.68f
            bodyTrackingRatio = 0.02f
        }
        count <= 160 -> {
            baseSize = 18.5f
            bodyLeading = 1.76f
            bodyTrackingRatio = 0.005f
        }
        count <= 320 -> {
            baseSize = 16f
            bodyLeading = 1.80f
            bodyTrackingRatio = 0f
        }
        else -> {
            baseSize = 14f
            bodyLeading = 1.82f
            bodyTrackingRatio = 0f
        }
    }
    val size = baseSize + if (idea) listOf(0f, .9f, 1.8f, .9f, 1.8f)[template] else 0f
    val blocks = mutableListOf<(Canvas) -> Unit>()
    var y = 0f
    fun bar(x: Float, w: Float, h: Float, color: Int = muted) {
        val top = y
        blocks += { it.drawRect(x, top, x + w, top + h, Paint().apply { this.color = color }) }
    }
    fun line(value: String?, fontSize: Float, color: Int = ink, gap: Int = 0, inset: Int = 0,
             bold: Boolean = false, end: Boolean = false, leading: Float = 1.12f, tracking: Float = 0f, mono: Boolean = false) {
        if (value.isNullOrBlank()) return
        y += gap
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSize * 3
            this.color = color
            typeface = if (mono) Typeface.MONOSPACE else if (bold) Typeface.create(face, Typeface.BOLD) else face
            letterSpacing = tracking / fontSize
        }
        val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, (width - inset) * 3)
            .setAlignment(when { end -> Layout.Alignment.ALIGN_OPPOSITE; center -> Layout.Alignment.ALIGN_CENTER
                else -> Layout.Alignment.ALIGN_NORMAL })
            .setIncludePad(true).setLineSpacing(0f, leading).build()
        val top = y
        blocks += { canvas ->
            canvas.withTranslation(inset.toFloat(), top) {
                scale(1f / 3, 1f / 3)
                layout.draw(this)
            }
        }
        y += layout.height / 3f
    }
    val chapter = mark.chapter?.trim()?.takeIf { it.isNotEmpty() }
    val topTitle = template == 4 || (template == 2 && !idea)
    if (center) {
        val today = LocalDate.now()
        for (x in 0 until width step 10) bar(x.toFloat(), 5f, 1f)
        line(today.dayOfMonth.toString(), 104f, gap = 28, bold = true)
        line("${today.month.name} ${today.year}", 22f, gap = 10, bold = true, tracking = 4.5f)
        line("星期" + "一二三四五六日"[today.dayOfWeek.value - 1], 12f, sub, 8, tracking = 2.4f)
        y += 26
        bar(width / 2f - 21, 42f, 2f)
        y += 32
    }
    fun inkBar(top: Float) {
        blocks += { canvas ->
            val h = 6.5f
            val w = width.toFloat()
            val layer = canvas.saveLayer(0f, top - 1f, w, top + h + 1f, null)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, top + h / 2f, w, top + h / 2f,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(ink, 0),
                        ColorUtils.setAlphaComponent(ink, 230),
                        ColorUtils.setAlphaComponent(ink, 230),
                        ColorUtils.setAlphaComponent(ink, 0),
                    ),
                    floatArrayOf(0f, 0.14f, 0.86f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(0f, top, w, top + h, h / 2f, h / 2f, paint)
            paint.shader = null
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            val offsets = listOf(
                Triple(.04f, .2f, 1.5f), Triple(.09f, .8f, 1f), Triple(.15f, .45f, 2f), Triple(.21f, .1f, 1f),
                Triple(.27f, .6f, 1.5f), Triple(.33f, .9f, 1f), Triple(.39f, .3f, 2f), Triple(.46f, .7f, 1f),
                Triple(.52f, .15f, 1.5f), Triple(.58f, .5f, 1f), Triple(.64f, .85f, 2f), Triple(.70f, .35f, 1.5f),
                Triple(.76f, .65f, 1f), Triple(.82f, .2f, 2f), Triple(.88f, .55f, 1.5f), Triple(.94f, .8f, 1f),
            )
            offsets.forEach { (ox, oy, r) ->
                canvas.drawCircle(ox * w, top + oy * h, r, paint)
            }
            paint.xfermode = null
            canvas.restoreToCount(layer)
        }
    }
    if (template == 2) { inkBar(y); y += 34 }
    if (topTitle) {
        val top = y
        val inset = if (template == 4) 18f else 0f
        val titleColumns = title.codePoints().toArray().toList().chunked(10).asReversed()
        val authorColumns = author.orEmpty().codePoints().toArray().toList().chunked(10).asReversed()
        val nameX = inset + titleColumns.size * 34f + 10f
        if (nameX + maxOf(authorColumns.size, 1) * 20f <= width) {
            val nameHeight = minOf(author.orEmpty().codePointCount(0, author.orEmpty().length), 10) * 18f
            val titleHeight = minOf(title.codePointCount(0, title.length), 10) * 35f
            y += maxOf(titleHeight, nameHeight + if (template == 2) 46f else 0f)
            val bottom = y
            blocks += { canvas ->
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
                fun columns(text: List<List<Int>>, left: Float, size: Float, advance: Float, tint: Int) {
                    paint.color = tint
                    paint.textSize = size
                    paint.typeface = if (size == 28f) Typeface.create(face, Typeface.BOLD) else face
                    text.forEachIndexed { col, points ->
                        points.forEachIndexed { row, code ->
                            canvas.drawText(String(Character.toChars(code)), left + size / 2 + col * (size + 6),
                                top + row * advance - paint.ascent(), paint)
                        }
                    }
                }
                columns(titleColumns, inset, 28f, 35f, ink)
                columns(authorColumns, nameX, 14f, 18f, sub)
                if (template == 4) {
                    paint.color = muted
                    canvas.drawRect(0f, top, 2f, bottom, paint)
                } else {
                    val stamp = author?.takeIf { it.isNotBlank() } ?: "书坞"
                    val sealTop = top + nameHeight + 10
                    paint.color = 0xffbd3830.toInt()
                    canvas.drawRoundRect(nameX, sealTop, nameX + 19, sealTop + 36, 2f, 2f, paint)
                    paint.color = 0xfffffaf0.toInt()
                    paint.typeface = Typeface.SERIF
                    paint.textSize = 10.5f
                    stamp.codePoints().limit(2).toArray().forEachIndexed { row, code ->
                        canvas.drawText(String(Character.toChars(code)), nameX + 9.5f, sealTop + 14 + row * 13, paint)
                    }
                }
            }
        } else {
            // Keep exceptionally long metadata inside the export bounds.
            line(title, 22f, bold = true)
            line(author, 13f, sub, 6)
        }
        y += if (idea) 28 else 36
    }
    if (idea && !center) {
        val portrait = template == 0 || template == 3
        val stacked = template == 0
        val top = y
        if (portrait) blocks += { canvas ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = muted }
            canvas.drawCircle(21f, top + 21, 21f, paint)
            if (avatar != null) {
                canvas.withClip(Path().apply { addCircle(21f, top + 21, 21f, Path.Direction.CW) }) {
                    drawBitmap(avatar, null, RectF(0f, top, 42f, top + 42), paint)
                }
            } else {
                paint.color = android.graphics.Color.WHITE
                paint.textSize = 17f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(reader.take(1), 21f, top + 27, paint)
            }
        }
        val dateText = mark.createdAt?.takeIf { it > 0 }?.let {
            val zDate = Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
            if (template == 2) "写于 ${formatChineseShareDate(zDate)}"
            else "写于 " + zDate.format(DateTimeFormatter.ofPattern("yyyy/M/d"))
        }
        if (stacked) {
            y = top + 54f
            line(reader, 20f, bold = true)
            line(dateText, 13.5f, sub, gap = 5)
            y += 32
        } else {
            val inset = if (portrait) 54 else 0
            line(reader, if (portrait) 17.5f else 20f, bold = true, inset = inset)
            line(dateText, if (portrait) 12.5f else 13.5f, sub, gap = if (portrait) 3 else 8, inset = inset)
            if (portrait) y = maxOf(top + 42, y)
            if (template == 2 || template == 3) {
                y += 24
                bar(0f, width.toFloat(), .5f, ColorUtils.setAlphaComponent(muted, 102))
                y += 24
            } else {
                y += 24
            }
        }
    }
    cardText(body, 600).lines().map { it.trim() }.filter { it.isNotBlank() }.forEachIndexed { index, text ->
        line(text, size, gap = if (index == 0) 0 else (size * 0.82f).toInt(), leading = bodyLeading, tracking = size * bodyTrackingRatio)
    }
    if (idea && include && mark.text.isNotBlank()) {
        y += 28
        val quoteTop = y
        blocks += { canvas ->
            val qPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted
                this.style = Paint.Style.FILL
            }
            val startX = if (center) (width - 17f) / 2f else 0f
            listOf(0f, 9.5f).forEach { dx ->
                val x = startX + dx
                val qPath = Path().apply {
                    // Opening double-quote teardrop matching SF Symbol `quote.opening`.
                    addCircle(x + 3.4f, quoteTop + 8.6f, 3.4f, Path.Direction.CW)
                    moveTo(x + 0.1f, quoteTop + 8.1f)
                    cubicTo(x + 0.1f, quoteTop + 3.6f, x + 2.4f, quoteTop + 1.0f, x + 6.2f, quoteTop + 0.2f)
                    cubicTo(x + 6.6f, quoteTop + 0.1f, x + 6.9f, quoteTop + 0.6f, x + 6.5f, quoteTop + 1.0f)
                    cubicTo(x + 4.4f, quoteTop + 2.4f, x + 3.7f, quoteTop + 3.9f, x + 3.9f, quoteTop + 5.5f)
                    lineTo(x + 0.1f, quoteTop + 8.1f)
                    close()
                }
                canvas.drawPath(qPath, qPaint)
            }
        }
        y += 12f
        line(cardText(mark.text, 200), 15.5f, sub, gap = 10, leading = 1.48f)
    }
    if (topTitle) line(chapter, 13f, sub, 20) else {
        if (chapter != null) {
            y += 28
            val titleText = "$title · $chapter"
            val builder = android.text.SpannableStringBuilder(titleText)
            builder.setSpan(
                android.text.style.StyleSpan(Typeface.BOLD),
                0,
                title.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                android.text.style.AbsoluteSizeSpan((14.5f * 3).toInt()),
                0,
                title.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                android.text.style.ForegroundColorSpan(ink),
                0,
                title.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                android.text.style.AbsoluteSizeSpan((12f * 3).toInt()),
                title.length,
                titleText.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            builder.setSpan(
                android.text.style.ForegroundColorSpan(ColorUtils.setAlphaComponent(sub, 173)),
                title.length,
                titleText.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 14.5f * 3
                this.color = ink
                typeface = face
            }
            val layout = StaticLayout.Builder.obtain(builder, 0, builder.length, paint, width * 3)
                .setAlignment(if (center) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(true)
                .setLineSpacing(0f, 1.15f)
                .build()
            val top = y
            blocks += { canvas ->
                canvas.withTranslation(0f, top) {
                    scale(1f / 3, 1f / 3)
                    layout.draw(this)
                }
            }
            y += layout.height / 3f
        } else {
            line(title, 14.5f, gap = 28, bold = true)
        }
        line(author, 12f, sub, 5)
    }
    if (template == 2 && !idea) { y += 24; inkBar(y); y += 7 }
    if (style.brand != 2) {
        y += 24
        if (idea) bar(0f, width.toFloat(), .5f)
        line(brands[style.brand].uppercase(), 10.5f, muted, if (idea) 14 else 0,
            end = !center && template != 3 && !(template in listOf(2, 4) && idea), tracking = 2.4f, mono = true)
    }
    if (template == 2 && idea) { y += 12; inkBar(y); y += 7 }
    val padding = listOf(70, 80, 88, 116, 84)[template]
    val height = maxOf(listOf(340, 360, 360, 350, 360)[template], kotlin.math.ceil(y + padding).toInt())
    require(height <= 4800)
    val bitmap = createBitmap(1320, height * 3)
    val canvas = Canvas(bitmap)
    canvas.withClip(continuousCardPath(1320f, height * 3f)) {
        drawColor(backgrounds[style.paper].toColorInt())
        scale(3f, 3f)
        if (template == 3) {
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ink
                this.style = Paint.Style.STROKE
                strokeWidth = 1.5f
                alpha = 224
            }
            drawRect(20f, 20f, 420f, height - 20f, border)
            border.strokeWidth = .75f
            border.alpha = 128
            drawRect(26f, 26f, 414f, height - 26f, border)
        }
        val offset = (height - y) / 2 + if (template == 0) 7 else 0
        translate(margin.toFloat(), offset)
        blocks.forEach { it(this) }
    }
    return bitmap
}

// Visually tuned to 11.dp because Kyant0/Shapes G2 continuous curves extend further
// along the edge than SwiftUI's scaled 18pt card corner; keeps preview and export identical.
private val ShareCardCornerRadius = 11.dp

private fun continuousCardPath(w: Float, h: Float): Path {
    val outline = ContinuousRoundedCornerShape(ShareCardCornerRadius).createOutline(
        size = Size(w, h),
        layoutDirection = LayoutDirection.Ltr,
        density = Density(3f),
    )
    return when (outline) {
        is Outline.Generic -> outline.path.asAndroidPath()
        is Outline.Rounded -> Path().apply {
            addRoundRect(RectF(0f, 0f, w, h), 33f, 33f, Path.Direction.CW)
        }
        is Outline.Rectangle -> Path().apply {
            addRect(0f, 0f, w, h, Path.Direction.CW)
        }
    }
}

private suspend fun LazyListState.scrollItemToCenter(index: Int, animate: Boolean) {
    if (index < 0) return
    val info = layoutInfo
    val total = info.totalItemsCount
    if (total == 0) return
    val target = index.coerceIn(0, total - 1)
    val viewportWidth = info.viewportEndOffset - info.viewportStartOffset
    if (viewportWidth <= 0) return
    val visible = info.visibleItemsInfo.firstOrNull { it.index == target }
    val delta = if (visible != null) {
        (visible.offset + visible.size / 2) - (info.viewportStartOffset + viewportWidth / 2)
    } else {
        if (animate) animateScrollToItem(target) else scrollToItem(target)
        val refreshed = layoutInfo
        val item = refreshed.visibleItemsInfo.firstOrNull { it.index == target } ?: return
        val refreshedWidth = refreshed.viewportEndOffset - refreshed.viewportStartOffset
        (item.offset + item.size / 2) - (refreshed.viewportStartOffset + refreshedWidth / 2)
    }
    if (delta != 0) {
        if (animate) animateScrollBy(delta.toFloat()) else scrollBy(delta.toFloat())
    }
}

private fun formatChineseShareDate(date: LocalDate): String {
    val digits = charArrayOf('〇', '一', '二', '三', '四', '五', '六', '七', '八', '九')
    val year = date.year.toString().map { digits[it - '0'] }.joinToString("")
    fun twoDigit(n: Int): String = when {
        n < 10 -> digits[n].toString()
        n == 10 -> "十"
        n < 20 -> "十${digits[n - 10]}"
        n % 10 == 0 -> "${digits[n / 10]}十"
        else -> "${digits[n / 10]}十${digits[n % 10]}"
    }
    return "${year}年${twoDigit(date.monthValue)}月${twoDigit(date.dayOfMonth)}日"
}

private fun isWoffFont(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    val magic = String(bytes, 0, 4, Charsets.US_ASCII)
    return magic == "wOFF" || magic == "wOF2"
}

private fun isWoffFontHeader(file: File): Boolean = runCatching {
    val header = ByteArray(4)
    val read = file.inputStream().use { it.read(header) }
    read == 4 && isWoffFont(header)
}.getOrDefault(false)

private fun Bitmap.writePng(stream: OutputStream?) {
    requireNotNull(stream).use { check(compress(Bitmap.CompressFormat.PNG, 100, it)) }
}

private suspend fun sharePng(context: Context, bitmap: Bitmap, name: String) {
    val file = withContext(Dispatchers.IO) {
        val root = File(context.cacheDir, "note-exports").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        root.listFiles()?.forEach { entry ->
            if (entry.lastModified() < cutoff) entry.deleteRecursively()
        }
        val dir = File(root, UUID.randomUUID().toString()).apply { mkdirs() }
        File(dir, name).also { bitmap.writePng(it.outputStream()) }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderShareSheet(
    title: String, author: String?, mark: ReaderMark, reader: String, loadAvatar: suspend () -> ByteArray?,
    fonts: List<String>,
    loadFont: suspend (String) -> ByteArray?,
    loadFontFile: (suspend (String) -> Pair<String, File>?)? = null,
    fontLabel: (String) -> String = { it },
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("reader-share", Context.MODE_PRIVATE) }
    val choices = (listOf("sans-serif") + fonts).distinct()
    var style by remember { mutableStateOf(ShareCardStyle(prefs.getInt("template", 0), prefs.getInt("paper", 1),
        prefs.getString("font", null)?.takeIf { it in choices } ?: "sans-serif", prefs.getInt("brand", 0))) }
    val templateListState = rememberLazyListState()
    val swatchListState = rememberLazyListState()
    val fontCache = remember { mutableMapOf<String, Typeface>() }
    var cachedAvatar by remember(reader) { mutableStateOf<Bitmap?>(null) }
    var avatarLoaded by remember(reader) { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var savingImage by remember { mutableStateOf(false) }
    var sharingImage by remember { mutableStateOf(false) }
    val busy = savingImage || sharingImage
    var retry by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    val safe = title.filterNot { it in "\\/:*?\"<>|" }.trim().take(60).ifEmpty { "book" }
    val name = "书摘-$safe-${LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)}.png"
    val resolver = context.contentResolver
    var pending by remember { mutableStateOf<Bitmap?>(null) }
    val exportFailedMsg = stringResource(R.string.share_card_export_failed)
    val savedMsg = stringResource(R.string.share_card_saved)

    fun hapticSelection() {
        val code = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
        view.performHapticFeedback(code)
    }

    fun hapticSuccess() {
        val code = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        view.performHapticFeedback(code)
    }

    LaunchedEffect(Unit) {
        templateListState.scrollItemToCenter(style.template, animate = false)
        swatchListState.scrollItemToCenter(style.paper, animate = false)
    }
    LaunchedEffect(style.template) {
        templateListState.scrollItemToCenter(style.template, animate = true)
    }
    LaunchedEffect(style.paper) {
        swatchListState.scrollItemToCenter(style.paper, animate = true)
    }

    fun export(isSave: Boolean, task: suspend () -> Unit) {
        if (busy) return
        message = ""
        if (isSave) savingImage = true else sharingImage = true
        scope.launch {
            try { task() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = exportFailedMsg }
            finally { if (isSave) savingImage = false else sharingImage = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val selected = pending
        pending = null
        if (uri != null && selected != null) export(isSave = true) {
            withContext(Dispatchers.IO) { selected.writePng(resolver.openOutputStream(uri)) }
            saved = true
            hapticSuccess()
            delay(1800)
            saved = false
        }
    }
    LaunchedEffect(style, retry) {
        message = ""
        saved = false
        failed = false
        prefs.edit {
            putInt("template", style.template)
            putInt("paper", style.paper)
            putString("font", style.font)
            putInt("brand", style.brand)
        }
        try {
            val needAvatar = !mark.note.isNullOrBlank() && style.template in listOf(0, 3)
            val avatar = if (needAvatar) {
                if (!avatarLoaded) {
                    cachedAvatar = withContext(Dispatchers.IO) {
                        runCatching { loadAvatar() }.getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    }
                    avatarLoaded = true
                }
                cachedAvatar
            } else null
            bitmap = withContext(Dispatchers.Default) {
                val systemFace = Typeface.create("sans-serif", Typeface.NORMAL)
                val face = fontCache[style.font] ?: run {
                    if (style.font == "sans-serif") {
                        fontCache[style.font] = systemFace
                        systemFace
                    } else {
                        // Match iOS ShareCardFontResolver: load local files directly to avoid
                        // duplicating multi-tens-of-MB CJK fonts in heap, and fall back to the
                        // system font instead of failing the whole preview when unavailable.
                        val loaded = runCatching {
                            val local = loadFontFile?.invoke(style.font)
                            if (local != null) {
                                val (mime, file) = local
                                if (mime.lowercase().contains("woff") || isWoffFontHeader(file)) {
                                    systemFace
                                } else {
                                    Typeface.Builder(file).build() ?: systemFace
                                }
                            } else {
                                val bytes = loadFont(style.font) ?: return@runCatching null
                                if (isWoffFont(bytes)) {
                                    systemFace
                                } else {
                                    val file = File.createTempFile("share-font", ".tmp", context.cacheDir)
                                    try {
                                        file.writeBytes(bytes)
                                        Typeface.Builder(file).build() ?: systemFace
                                    } finally {
                                        file.delete()
                                    }
                                }
                            }
                        }.getOrNull()
                        if (loaded != null) {
                            fontCache[style.font] = loaded
                            loaded
                        } else {
                            systemFace
                        }
                    }
                }
                renderCard(title, author, mark, reader, avatar, style, face, include = true)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    BookdockSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier.fillMaxHeight(.94f).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                BookdockIconButton(
                    icon = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(if (copied) R.string.share_card_copied else R.string.share_card_copy_text),
                    onClick = {
                        val text = listOfNotNull(
                            mark.note,
                            mark.text,
                            listOfNotNull(title, mark.chapter).filter { it.isNotBlank() }.joinToString(" · "),
                        ).filter { it.isNotBlank() }.joinToString("\n\n")
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, text))
                        copied = true
                        hapticSuccess()
                        scope.launch {
                            delay(1600)
                            copied = false
                        }
                    },
                    iconSize = 19.dp,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
                Text(
                    text = stringResource(R.string.share_card_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    text = stringResource(R.string.action_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = dismiss)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            val image = bitmap
            val previewDesc = stringResource(R.string.share_card_preview)
            val cardShape = remember { ContinuousRoundedCornerShape(ShareCardCornerRadius) }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    image != null -> Image(
                        bitmap = image.asImageBitmap(),
                        contentDescription = previewDesc,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(image.width.toFloat() / image.height)
                            .bookdockShadow(
                                shape = cardShape,
                                preset = BookdockShadowPreset.Card,
                            )
                            .clip(cardShape),
                    )
                    failed -> BookdockSecondaryButton(onClick = { retry++ }) {
                        Text(stringResource(R.string.share_card_render_failed), fontSize = 14.sp)
                    }
                    else -> CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 2.5.dp,
                        color = colors.inkSecondary,
                    )
                }
            }

            if (message.isNotEmpty()) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Text(
                    text = message,
                    fontSize = 13.sp,
                    color = if (message == savedMsg) colors.inkSecondary else colors.destructive,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .navigationBarsPadding()
                    .padding(top = 12.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LazyRow(
                    state = templateListState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    itemsIndexed(templateResIds) { i, labelRes ->
                        val active = i == style.template
                        BookdockPillButton(
                            onClick = {
                                if (style.template != i) {
                                    style = style.copy(template = i)
                                    hapticSelection()
                                }
                            },
                            modifier = Modifier.height(30.dp),
                            selected = active,
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }

                // Match iOS: color swatches scroll inside the left flexible zone while font & watermark stay pinned on the right.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LazyRow(
                        state = swatchListState,
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        itemsIndexed(backgrounds) { i, hex ->
                            val isSelected = i == style.paper
                            val isDarkPaper = i >= 5
                            val swatchLabel = stringResource(swatchResIds[i])
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .border(
                                        width = if (isSelected) 1.75.dp else 0.dp,
                                        color = if (isSelected) colors.ink else Color.Transparent,
                                        shape = CircleShape,
                                    )
                                    .clickable(role = Role.RadioButton) {
                                        if (style.paper != i) {
                                            style = style.copy(paper = i)
                                            hapticSelection()
                                        }
                                    }
                                    .semantics {
                                        contentDescription = swatchLabel
                                        selected = isSelected
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color(hex.toColorInt()))
                                        .border(
                                            width = 0.75.dp,
                                            color = colors.ink.copy(alpha = if (isDarkPaper) 0.28f else 0.14f),
                                            shape = CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = null,
                                            tint = if (isDarkPaper) Color.White else Color(0xFF1C1917),
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .height(18.dp)
                            .background(colors.hairline),
                    )

                    var fontMenu by remember { mutableStateOf(false) }
                    val currentFontLabel = if (style.font == "sans-serif") {
                        stringResource(R.string.share_card_font_system)
                    } else {
                        fontLabel(style.font)
                    }
                    Box {
                        BookdockPillButton(
                            onClick = { fontMenu = true },
                            modifier = Modifier.height(26.dp).widthIn(max = 128.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Outlined.TextFields, null, Modifier.size(12.dp))
                            Text(currentFontLabel, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        BookdockPopupMenu(expanded = fontMenu, onDismissRequest = { fontMenu = false }) {
                            choices.forEach { font ->
                                val itemLabel = if (font == "sans-serif") {
                                    stringResource(R.string.share_card_font_system)
                                } else {
                                    fontLabel(font)
                                }
                                BookdockMenuItem(
                                    text = itemLabel,
                                    selected = style.font == font,
                                    onClick = {
                                        fontMenu = false
                                        style = style.copy(font = font)
                                    },
                                )
                            }
                        }
                    }

                    var brandMenu by remember { mutableStateOf(false) }
                    val brandLabel = if (style.brand == 0) brands[0] else stringResource(brandLabelResIds[style.brand])
                    Box {
                        BookdockPillButton(
                            onClick = { brandMenu = true },
                            modifier = Modifier.height(26.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Icon(Icons.Outlined.Verified, null, Modifier.size(12.dp))
                            Text(brandLabel, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                        BookdockPopupMenu(expanded = brandMenu, onDismissRequest = { brandMenu = false }) {
                            brands.indices.forEach { index ->
                                val itemLabel = if (index == 0) brands[0] else stringResource(brandMenuLabelResIds[index])
                                BookdockMenuItem(
                                    text = itemLabel,
                                    selected = style.brand == index,
                                    onClick = {
                                        brandMenu = false
                                        style = style.copy(brand = index)
                                    },
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BookdockSecondaryButton(
                        onClick = {
                            if (image != null) {
                                if (Build.VERSION.SDK_INT < 29) {
                                    pending = image
                                    save.launch(name)
                                } else {
                                    export(isSave = true) {
                                        withContext(Dispatchers.IO) {
                                            val values = ContentValues().apply {
                                                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                                                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                                                put(MediaStore.Images.Media.IS_PENDING, 1)
                                            }
                                            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
                                            try {
                                                image.writePng(resolver.openOutputStream(uri))
                                                values.clear()
                                                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                                                check(resolver.update(uri, values, null, null) == 1)
                                            } catch (e: Exception) {
                                                resolver.delete(uri, null, null)
                                                throw e
                                            }
                                        }
                                        saved = true
                                        hapticSuccess()
                                        delay(1800)
                                        saved = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !busy && image != null,
                    ) {
                        if (savingImage) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.ink)
                        } else {
                            Icon(
                                imageVector = if (saved) Icons.Outlined.Check else Icons.Outlined.Download,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(if (saved) R.string.share_card_saved else R.string.share_card_save_image),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    BookdockPrimaryButton(
                        onClick = {
                            if (image != null) export(isSave = false) { sharePng(context, image, name) }
                        },
                        modifier = Modifier.weight(1f),
                        enabled = !busy && image != null,
                    ) {
                        if (sharingImage) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.surface)
                        } else {
                            Icon(Icons.Outlined.Share, null, Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.share_card_share_image),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}
