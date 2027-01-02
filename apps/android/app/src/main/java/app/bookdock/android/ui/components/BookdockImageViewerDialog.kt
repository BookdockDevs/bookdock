package app.bookdock.android.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import app.bookdock.android.R
import coil3.compose.AsyncImage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object ReaderImageExportUtils {
    fun detectImageMimeType(bytes: ByteArray): String = when {
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() -> "image/png"
        bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte() -> "image/webp"
        bytes.size >= 6 &&
            bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x38.toByte() -> "image/gif"
        else -> "image/jpeg"
    }

    fun fileExtension(mimeType: String?): String = when (mimeType?.lowercase()?.substringBefore(';')?.trim()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/avif" -> "avif"
        else -> "png"
    }

    fun formatImageFileName(
        bookTitle: String?,
        alt: String,
        title: String,
        sectionIndex: Int,
        mimeType: String?,
    ): String {
        fun sanitize(raw: String): String = raw
            .replace(Regex("""[\\/:*?"<>|]"""), "")
            .replace(Regex("""\s+"""), "_")
            .trim()

        val bookPart = bookTitle?.let(::sanitize).orEmpty()
        val rawLabel = alt.ifBlank { title }
        val isCover = sectionIndex == 0 || Regex("""cover|封面|titlepage""", RegexOption.IGNORE_CASE).containsMatchIn(rawLabel)
        var labelPart = sanitize(rawLabel)
        if (Regex("""^(image|img|pic|picture|cover|bookdock-image)$""", RegexOption.IGNORE_CASE).matches(labelPart)) {
            labelPart = ""
        }

        val parts = mutableListOf<String>()
        if (bookPart.isNotEmpty()) parts.add(bookPart)
        when {
            isCover -> parts.add(if (labelPart.isNotEmpty() && labelPart != "封面") "封面_$labelPart" else "封面")
            labelPart.isNotEmpty() -> parts.add(labelPart)
            else -> parts.add("插图_${(sectionIndex + 1).coerceAtLeast(1)}")
        }

        val base = parts.joinToString("_").take(80).ifBlank { "bookdock_image" }
        return "$base.${fileExtension(mimeType)}"
    }

    fun writeTempShareFile(context: Context, bytes: ByteArray, fileName: String): File {
        val dir = File(context.cacheDir, "image_share")
        dir.listFiles()?.forEach { it.delete() }
        dir.mkdirs()
        val safeName = fileName.ifBlank { "bookdock_image.png" }
        val file = File(dir, safeName)
        file.writeBytes(bytes)
        return file
    }

    fun shareImageFile(context: Context, file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.note-exports", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }

    fun decodeDownsampledBitmap(bytes: ByteArray, maxPixelSize: Int = 4096): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null
        var sampleSize = 1
        val maxDim = maxOf(width, height)
        while (maxDim / sampleSize > maxPixelSize) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
    }
}

@Composable
fun BookdockImageViewerDialog(
    imageBytes: ByteArray? = null,
    imageModel: Any? = null,
    mimeType: String? = null,
    caption: String? = null,
    contentDescription: String? = null,
    suggestedFileName: String? = null,
    saveButtonLabel: String? = null,
    savedToastMessage: String? = null,
    saveFailedToastMessage: String? = null,
    onExportImage: (suspend () -> Pair<File, String>?)? = null,
    onShowToast: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val defaultSaveLabel = saveButtonLabel ?: stringResource(R.string.reader_image_save)
    val defaultSavedText = savedToastMessage ?: stringResource(R.string.reader_image_saved)
    val defaultSaveFailedText = saveFailedToastMessage ?: stringResource(R.string.reader_image_save_failed)
    val defaultDescription = contentDescription ?: caption ?: stringResource(R.string.reader_image_title)

    var decodedBitmap by remember(imageBytes) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(imageBytes) {
        decodedBitmap = if (imageBytes != null && imageBytes.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                ReaderImageExportUtils.decodeDownsampledBitmap(imageBytes)
            }
        } else {
            null
        }
    }

    val resolvedMimeType = remember(imageBytes, mimeType) {
        mimeType?.takeIf { it.isNotBlank() }
            ?: imageBytes?.let(ReaderImageExportUtils::detectImageMimeType)
            ?: "image/png"
    }
    val resolvedFileName = remember(suggestedFileName, resolvedMimeType) {
        suggestedFileName?.takeIf { it.isNotBlank() }
            ?: "bookdock_image.${ReaderImageExportUtils.fileExtension(resolvedMimeType)}"
    }

    var showsControls by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var busy by remember { mutableStateOf(false) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    var pendingSaveBytes by remember { mutableStateOf<ByteArray?>(null) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }

    fun showFeedback(message: String, isError: Boolean = false) {
        feedbackMessage = message
        feedbackIsError = isError
        onShowToast?.invoke(message)
    }

    LaunchedEffect(feedbackMessage) {
        if (feedbackMessage != null) {
            delay(2000)
            feedbackMessage = null
        }
    }

    val canExport = onExportImage != null || (imageBytes != null && imageBytes.isNotEmpty()) || imageModel is File

    suspend fun resolveBytesForExport(): ByteArray? {
        if (imageBytes != null && imageBytes.isNotEmpty()) return imageBytes
        if (imageModel is File && imageModel.exists()) {
            return withContext(Dispatchers.IO) { runCatching { imageModel.readBytes() }.getOrNull() }
        }
        return null
    }

    val saveContract = remember(resolvedMimeType) { ActivityResultContracts.CreateDocument(resolvedMimeType) }
    val saveLauncher = rememberLauncherForActivityResult(contract = saveContract) { uri ->
        val file = pendingSaveFile
        val bytes = pendingSaveBytes
        pendingSaveFile = null
        pendingSaveBytes = null
        if (uri != null && (file != null || bytes != null)) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            if (file != null) {
                                file.inputStream().use { input -> input.copyTo(out) }
                            } else if (bytes != null) {
                                out.write(bytes)
                            }
                        } != null
                    }.getOrDefault(false)
                }
                if (ok) showFeedback(defaultSavedText) else showFeedback(defaultSaveFailedText, isError = true)
            }
        }
    }

    fun clampOffset(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1.01f || containerSize.width == 0 || containerSize.height == 0) {
            return Offset.Zero
        }
        val maxX = (containerSize.width * (targetScale - 1f)) * 0.5f
        val maxY = (containerSize.height * (targetScale - 1f)) * 0.5f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY),
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(onBack = onDismiss)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.95f))
                .onSizeChanged { containerSize = it }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { showsControls = !showsControls },
                        onDoubleTap = { tapOffset ->
                            if (scale > 1.05f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                val nextScale = 2.5f
                                val centerX = containerSize.width * 0.5f
                                val centerY = containerSize.height * 0.5f
                                val deltaX = (centerX - tapOffset.x) * (nextScale - 1f)
                                val deltaY = (centerY - tapOffset.y) * (nextScale - 1f)
                                scale = nextScale
                                offset = clampOffset(Offset(deltaX, deltaY), nextScale)
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4f)
                        val nextOffset = if (nextScale <= 1.01f) {
                            Offset.Zero
                        } else {
                            clampOffset(offset + pan, nextScale)
                        }
                        scale = nextScale
                        offset = nextOffset
                    }
                },
        ) {
            val imageModifier = Modifier
                .align(Alignment.Center)
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                }

            val bitmap = decodedBitmap
            when {
                bitmap != null -> {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = defaultDescription,
                        contentScale = ContentScale.Fit,
                        modifier = imageModifier,
                    )
                }
                imageModel != null -> {
                    AsyncImage(
                        model = imageModel,
                        contentDescription = defaultDescription,
                        contentScale = ContentScale.Fit,
                        modifier = imageModifier,
                    )
                }
            }

            AnimatedVisibility(
                visible = showsControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Box(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(16.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xD9242428))
                        .border(0.75.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            AnimatedVisibility(
                visible = showsControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    feedbackMessage?.let { msg ->
                        Text(
                            text = msg,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (feedbackIsError) Color(0xFFD93025).copy(alpha = 0.88f)
                                    else Color.Black.copy(alpha = 0.72f),
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }

                    if (!caption.isNullOrBlank()) {
                        Text(
                            text = caption,
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.92f),
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xD9242428))
                                .border(0.75.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }

                    if (canExport) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xD9242428))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                                    .clickable(enabled = !busy, role = Role.Button) {
                                        busy = true
                                        scope.launch {
                                            try {
                                                if (onExportImage != null) {
                                                    val exported = onExportImage()
                                                    if (exported != null) {
                                                        pendingSaveFile = exported.first
                                                        saveLauncher.launch(exported.second)
                                                    } else {
                                                        showFeedback(defaultSaveFailedText, isError = true)
                                                    }
                                                } else {
                                                    val bytes = resolveBytesForExport()
                                                    if (bytes != null) {
                                                        pendingSaveBytes = bytes
                                                        saveLauncher.launch(resolvedFileName)
                                                    } else {
                                                        showFeedback(defaultSaveFailedText, isError = true)
                                                    }
                                                }
                                            } catch (error: CancellationException) {
                                                throw error
                                            } catch (_: Exception) {
                                                showFeedback(defaultSaveFailedText, isError = true)
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Download,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = defaultSaveLabel,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0xD9242428))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                                    .clickable(enabled = !busy, role = Role.Button) {
                                        busy = true
                                        scope.launch {
                                            try {
                                                val fileToShare: File? = if (onExportImage != null) {
                                                    onExportImage()?.first
                                                } else {
                                                    val bytes = resolveBytesForExport()
                                                    if (bytes != null) {
                                                        withContext(Dispatchers.IO) {
                                                            ReaderImageExportUtils.writeTempShareFile(
                                                                context,
                                                                bytes,
                                                                resolvedFileName,
                                                            )
                                                        }
                                                    } else {
                                                        null
                                                    }
                                                }
                                                if (fileToShare != null) {
                                                    ReaderImageExportUtils.shareImageFile(
                                                        context,
                                                        fileToShare,
                                                        resolvedMimeType,
                                                    )
                                                } else {
                                                    showFeedback(defaultSaveFailedText, isError = true)
                                                }
                                            } catch (error: CancellationException) {
                                                throw error
                                            } catch (_: Exception) {
                                                showFeedback(defaultSaveFailedText, isError = true)
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.action_share),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
