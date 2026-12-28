package app.bookdock.android.ui.reader

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.bookdock.android.R
import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.model.ReaderContentImage
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.theme.BookdockTheme
import coil3.compose.AsyncImage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

internal class IdeaImages(val directory: File, val server: () -> BookDockServer?) {
    private val remoteCache = object : LruCache<String, ByteArray>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size.coerceAtLeast(1)
    }

    suspend fun loadRemote(id: String): ByteArray {
        val activeServer = requireNotNull(server())
        val cacheKey = "${activeServer.account.hashCode()}:$id"
        remoteCache.get(cacheKey)?.let { return it }
        val bytes = activeServer.ideaImage(id)
        check(activeServer === server())
        remoteCache.put(cacheKey, bytes)
        return bytes
    }

    fun file(image: ReaderContentImage) = File(directory, UUID.fromString(image.id).toString())

    fun stage(resolver: ContentResolver, uri: Uri): ReaderContentImage {
        val bytes = requireNotNull(resolver.openInputStream(uri)).use { input ->
            val data = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(data.size() + count <= 5242880)
                data.write(buffer, 0, count)
            }
            data.toByteArray()
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val mime = options.outMimeType
        require(mime in listOf("image/jpeg", "image/png", "image/webp"))
        require(options.outHeight > 0 && options.outWidth in 1..(40000000 / options.outHeight))
        if (mime != "image/jpeg") {
            val png = mime == "image/png"
            val buffer = java.nio.ByteBuffer.wrap(bytes).order(
                if (png) java.nio.ByteOrder.BIG_ENDIAN else java.nio.ByteOrder.LITTLE_ENDIAN,
            )
            var offset = if (png) 8 else 12
            while (offset <= bytes.size - 8) {
                val length = buffer.getInt(if (png) offset else offset + 4)
                val type = String(bytes, if (png) offset + 4 else offset, 4, Charsets.US_ASCII)
                require(length in 0..bytes.size && type != (if (png) "acTL" else "ANIM"))
                offset += length + if (png) 12 else 8 + length % 2
                if (png && type == "IEND") break
            }
            require(offset <= bytes.size)
        }
        options.inJustDecodeBounds = false
        options.inSampleSize = maxOf(1, maxOf(options.outWidth, options.outHeight) / 128)
        requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)).recycle()
        val id = UUID.randomUUID().toString()
        val image = ReaderContentImage(id, "image.${mime.substringAfter('/')}", mime, bytes.size.toLong())
        directory.mkdirs()
        val target = file(image)
        try {
            target.writeBytes(bytes)
        } catch (error: Exception) {
            target.delete()
            throw error
        }
        return image
    }
}

internal class ImageDraft(val store: IdeaImages, initial: List<ReaderContentImage>) {
    var images by mutableStateOf(initial)
    private val staged = mutableSetOf<ReaderContentImage>()
    private var disposed = false
    private var writing = false

    fun add(image: ReaderContentImage) {
        if (disposed || images.size >= 9) store.file(image).delete() else {
            staged.add(image)
            images += image
        }
    }

    fun remove(image: ReaderContentImage) {
        images -= image
        if (staged.remove(image)) store.file(image).delete()
    }

    fun dispose() {
        disposed = true
        if (!writing) staged.forEach { store.file(it).delete() }
    }

    suspend fun persist(write: suspend () -> Unit) {
        writing = true
        try {
            write()
            staged.clear()
        } finally {
            writing = false
            if (disposed) dispose()
        }
    }
}

@Composable
internal fun ImageEditor(draft: ImageDraft, enabled: Boolean, busy: Boolean, processing: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }
    val receive: (List<Uri>) -> Unit = { uris ->
        scope.launch {
            processing(true)
            error = uris.size > 9 - draft.images.size
            try {
                for (uri in uris.take(9 - draft.images.size)) {
                    ensureActive()
                    withContext(NonCancellable) {
                        try {
                            draft.add(withContext(Dispatchers.IO) { draft.store.stage(context.contentResolver, uri) })
                        } catch (_: Exception) { error = true }
                    }
                }
            } finally { processing(false) }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9), receive)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), receive)
    IdeaStrip(draft.store, draft.images, size = 68, remove = if (enabled && !busy) draft::remove else null)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        IconButton(enabled = enabled && !busy && draft.images.size < 9, onClick = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Outlined.AddPhotoAlternate, stringResource(R.string.idea_image_add_photo), tint = BookdockTheme.colors.inkSecondary)
        }
        IconButton(enabled = enabled && !busy && draft.images.size < 9, onClick = {
            files.launch(arrayOf("image/jpeg", "image/png", "image/webp"))
        }, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Outlined.FolderOpen, stringResource(R.string.idea_image_add_file), tint = BookdockTheme.colors.inkSecondary)
        }
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BookdockTheme.colors.inkSecondary)
        if (draft.images.isNotEmpty()) Text("${draft.images.size}/9", fontSize = 12.sp, color = BookdockTheme.colors.inkSecondary)
    }
    if (error) {
        Text(
            text = stringResource(R.string.idea_image_limit_hint),
            fontSize = 12.sp,
            color = BookdockTheme.colors.destructive,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
internal fun IdeaStrip(store: IdeaImages, images: List<ReaderContentImage>?, size: Int = 64,
                       limit: Int = Int.MAX_VALUE, overflow: (() -> Unit)? = null, remove: ((ReaderContentImage) -> Unit)? = null) {
    if (images.isNullOrEmpty()) return
    val colors = BookdockTheme.colors
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        images.take(limit).forEachIndexed { index, image -> key(store, image.id) {
            var model by remember { mutableStateOf<Any?>(null) }
            var failed by remember { mutableStateOf(false) }
            var retry by remember { mutableIntStateOf(0) }
            var full by remember { mutableStateOf(false) }
            LaunchedEffect(retry) {
                failed = false
                try {
                    model = if (image.url == null) store.file(image) else store.loadRemote(image.id)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
            }
            Box(Modifier.padding(top = if (remove != null) 6.dp else 0.dp, end = if (remove != null) 6.dp else 0.dp)) {
                Box(
                    Modifier
                        .size(size.dp)
                        .clip(ContinuousRoundedCornerShape(8.dp))
                        .background(colors.surfaceMuted)
                        .border(0.5.dp, colors.cardBorder, ContinuousRoundedCornerShape(8.dp))
                        .clickable {
                            if (index == limit - 1 && images.size > limit && overflow != null) overflow()
                            else if (failed) { model = null; retry++ } else if (model != null) full = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        failed -> Icon(Icons.Outlined.Refresh, stringResource(R.string.idea_image_retry), tint = colors.inkSecondary)
                        model == null -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.inkSecondary)
                        else -> AsyncImage(
                            model,
                            stringResource(R.string.idea_image_item_fmt, index + 1),
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            onError = { failed = true },
                        )
                    }
                    if (index == limit - 1 && images.size > limit) {
                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                            Text("+${images.size - limit}", color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
                if (remove != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 5.dp, y = (-5).dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.72f))
                            .border(1.dp, colors.surface, CircleShape)
                            .clickable { remove(image) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.idea_image_remove), Modifier.size(12.dp), tint = Color.White)
                    }
                }
            }
            if (full) Dialog({ full = false }, DialogProperties(usePlatformDefaultWidth = false)) {
                Box(Modifier.fillMaxSize().background(Color.Black).clickable { full = false }) {
                    AsyncImage(model, stringResource(R.string.idea_image_view), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    IconButton({ full = false }, Modifier.align(Alignment.TopEnd).statusBarsPadding()) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.action_close), tint = Color.White)
                    }
                }
            }
        } }
    }
}
