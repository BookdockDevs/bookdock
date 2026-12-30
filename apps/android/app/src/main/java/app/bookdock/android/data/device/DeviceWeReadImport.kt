package app.bookdock.android.data.device

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.edit
import app.bookdock.android.model.ArchiveImportBook
import app.bookdock.android.model.ArchiveImportPreview
import app.bookdock.android.model.ArchiveScope
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReadingImportSource
import app.bookdock.android.model.WeReadImportChannel
import app.bookdock.android.model.WeReadSessionStatus
import java.io.IOException
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class DeviceWeReadException(val code: String, val apiCode: Int? = null) : IOException(code)

data class DeviceWeReadCredential(
    val vid: String,
    val skey: String,
    val updatedAt: Long,
)

/**
 * Encrypts the device-local WeRead web login credential (`wr_vid`, `wr_skey`) using an
 * AES-256-GCM key in Android Keystore, mirroring iOS `DeviceWeReadCredentials`.
 */
class DeviceWeReadCredentialStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    fun load(): DeviceWeReadCredential? = synchronized(lock) {
        val encoded = prefs.getString(KEY_CREDENTIAL, null) ?: return null
        return runCatching {
            val combined = Base64.getDecoder().decode(encoded)
            if (combined.size < 2) return@runCatching null
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen == 0 || combined.size <= 1 + ivLen + GCM_TAG_BITS / 8) return@runCatching null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ct = combined.copyOfRange(1 + ivLen, combined.size)
            val key = readKey() ?: return@runCatching null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val obj = JSONObject(String(cipher.doFinal(ct), Charsets.UTF_8))
            val vid = obj.optString("vid").takeIf { it.isNotBlank() } ?: return@runCatching null
            val skey = obj.optString("skey").takeIf { it.isNotBlank() } ?: return@runCatching null
            DeviceWeReadCredential(vid = vid, skey = skey, updatedAt = obj.optLong("updatedAt", 0L))
        }.getOrNull()
    }

    fun save(credential: DeviceWeReadCredential) = synchronized(lock) {
        val payload = JSONObject()
            .put("vid", credential.vid)
            .put("skey", credential.skey)
            .put("updatedAt", credential.updatedAt)
            .toString()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, readKey() ?: generateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ct.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
        prefs.edit { putString(KEY_CREDENTIAL, Base64.getEncoder().encodeToString(combined)) }
    }

    fun clear() = synchronized(lock) {
        prefs.edit { remove(KEY_CREDENTIAL) }
    }

    private fun readKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        return ks.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "bookdock_weread_session"
        const val KEY_CREDENTIAL = "credential"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "bookdock_weread_session_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}

/**
 * Device-local WeRead QR login, book list, and reading-history import mirroring
 * iOS `DeviceWeReadImport.swift`.
 */
class DeviceWeReadImport(
    private val credentialStore: DeviceWeReadCredentialStore,
    private val historyImport: DeviceHistoryImport,
    private val vault: DeviceVaultDatabase,
    private val domainBridge: NativeDomainBridge,
    private val skillKeyProvider: () -> String? = { null },
) {
    data class QRChallenge(
        val uid: String,
        val confirmUrl: String,
        val cookies: Map<String, String>,
    )

    data class ImportIdentity(
        val channel: WeReadImportChannel,
        val dataset: String,
    ) {
        fun entryId(bookId: String): String = "weread:${channel.rawValue}:$dataset:$bookId"
    }

    data class Catalog(
        val preview: ArchiveImportPreview,
        val identity: ImportIdentity,
        val notebookIds: Set<String>,
    )

    data class ImportResult(
        val imported: Set<String>,
        val failures: Map<String, Exception>,
        val emptyCount: Int,
    )

    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun verifySession(): WeReadSessionStatus = withContext(Dispatchers.IO) {
        val initial = credentialStore.load()
            ?: return@withContext WeReadSessionStatus(configured = false, valid = false)
        var current = initial
        try {
            val req = Request.Builder()
                .url("https://weread.qq.com/api/user/notebook")
                .get()
                .apply { applyWebHeaders(this, current) }
                .build()
            client.newCall(req).execute().use { res ->
                current = absorbRotation(res, current)
                if (res.code == 401) {
                    return@withContext WeReadSessionStatus(true, current.vid, current.updatedAt, false)
                }
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext WeReadSessionStatus(true, current.vid, current.updatedAt, null)
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                    ?: return@withContext WeReadSessionStatus(true, current.vid, current.updatedAt, null)
                val code = errCode(json)
                val valid = when (code) {
                    -2012, -2010 -> false
                    0 -> true
                    else -> null
                }
                WeReadSessionStatus(true, current.vid, current.updatedAt, valid)
            }
        } catch (_: Exception) {
            WeReadSessionStatus(true, current.vid, current.updatedAt, null)
        }
    }

    suspend fun startQRLogin(): QRChallenge = withContext(Dispatchers.IO) {
        val jar = linkedMapOf<String, String>()
        val response = loginPost("/web/login/getuid", JSONObject(), jar)
        val uid = response.optString("uid").takeIf { it.isNotBlank() && it.length <= 256 }
            ?: throw DeviceWeReadException("invalid_response")
        val confirmUrl = "$WEREAD_ORIGIN/web/confirm".toHttpUrl().newBuilder()
            .addQueryParameter("pf", "2")
            .addQueryParameter("uid", uid)
            .build()
            .toString()
        QRChallenge(uid = uid, confirmUrl = confirmUrl, cookies = jar.toMap())
    }

    suspend fun finishQRLogin(challenge: QRChallenge): WeReadSessionStatus = withContext(Dispatchers.IO) {
        val jar = challenge.cookies.toMutableMap()
        val deadline = System.currentTimeMillis() + 115_000L
        var info: JSONObject? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            if (System.currentTimeMillis() >= deadline) {
                throw DeviceWeReadException("timeout")
            }
            val resp = loginPost("/web/login/getinfo", JSONObject().put("uid", challenge.uid), jar)
            val candidate = resp.optJSONObject("info") ?: resp
            if (candidate.has("vid") && !candidate.isNull("vid")) {
                info = candidate
                break
            }
            if (!candidate.has("scan") || candidate.isNull("scan")) {
                throw DeviceWeReadException("login_failed")
            }
            delay(700L)
        }

        val vidString = optStringOrNumber(info, "vid")
            ?: throw DeviceWeReadException("login_failed")
        val skey = optStringOrNumber(info, "skey")
            ?: throw DeviceWeReadException("login_failed")
        val code = optStringOrNumber(info, "code")
            ?: throw DeviceWeReadException("login_failed")

        val webLoginBody = JSONObject(info.toString()).apply {
            remove("redirect_uri")
            remove("expireMode")
            remove("pf")
            put("fp", "")
        }
        loginPost("/web/login/weblogin", webLoginBody, jar)

        val initBody = JSONObject()
            .put("vid", vidString)
            .put("pf", 0)
            .put("skey", skey)
            .put("rt", code)
        loginPost("/web/login/session/init", initBody, jar)

        currentCoroutineContext().ensureActive()
        val finalVid = jar["wr_vid"]?.takeIf { it.isNotBlank() }
            ?: throw DeviceWeReadException("login_failed")
        val finalSkey = jar["wr_skey"]?.takeIf { it.isNotBlank() }
            ?: throw DeviceWeReadException("login_failed")
        val now = System.currentTimeMillis()
        credentialStore.save(DeviceWeReadCredential(vid = finalVid, skey = finalSkey, updatedAt = now))
        WeReadSessionStatus(configured = true, vid = finalVid, updatedAt = now, valid = true)
    }

    fun disconnectSession() {
        credentialStore.clear()
    }

    suspend fun fetchBookList(channel: WeReadImportChannel): Catalog = withContext(Dispatchers.IO) {
        val identity = currentIdentity(channel)
        val existingIds = historyImport.entries().map { it.id }.toSet()
        val mountedIds = vault.getAllMountedArchiveIds("weread:")

        data class BookInfo(
            val title: String,
            val author: String?,
            val coverUrl: String?,
            val notes: Int,
            val reviews: Int,
            var lastReadAt: Long?,
            val lastNoteAt: Long?,
        )

        val booksById = linkedMapOf<String, BookInfo>()
        var cursor: Int? = null
        val seenCursors = mutableSetOf<Int>()
        for (pageIdx in 0 until MAX_PAGES) {
            ensureCurrent(identity)
            val params = JSONObject().put("api_name", "/user/notebooks").put("count", 100).apply {
                if (cursor != null) put("lastSort", cursor)
            }
            val page = callApi(identity, params)
            val notebooks = page.optJSONArray("books")
                ?: throw DeviceWeReadException("invalid_response")
            for (i in 0 until notebooks.length()) {
                val row = notebooks.optJSONObject(i) ?: continue
                val bookObj = row.optJSONObject("book") ?: continue
                val bookId = optStringOrNumber(bookObj, "bookId") ?: continue
                val title = optStringOrNumber(bookObj, "title") ?: continue
                val author = optStringOrNumber(bookObj, "author")
                val cover = optStringOrNumber(bookObj, "cover")
                val noteCount = optInt(row, "noteCount") ?: 0
                val reviewCount = optInt(row, "reviewCount") ?: 0
                val sortTime = optInt(row, "sort")?.toLong()?.times(1000L)
                booksById[bookId] = BookInfo(title, author, cover, noteCount, reviewCount, null, sortTime)
            }
            if (optInt(page, "hasMore") != 1) {
                cursor = null
                break
            }
            val lastRow = if (notebooks.length() > 0) notebooks.optJSONObject(notebooks.length() - 1) else null
            val next = lastRow?.let { optInt(it, "sort") }
            if (next == null || !seenCursors.add(next)) {
                throw DeviceWeReadException("invalid_response")
            }
            cursor = next
        }
        if (cursor != null) throw DeviceWeReadException("invalid_response")
        val notebookIds = booksById.keys.toSet()

        if (channel == WeReadImportChannel.WEB) {
            ensureCurrent(identity)
            val shelfPayload = callWebApi(JSONObject().put("api_name", "/shelf/sync"))
            val shelfBooks = shelfPayload.optJSONArray("books")
                ?: throw DeviceWeReadException("invalid_response")
            val readTimes = mutableMapOf<String, Long>()
            val progresses = shelfPayload.optJSONArray("bookProgress")
            if (progresses != null) {
                for (i in 0 until progresses.length()) {
                    val prog = progresses.optJSONObject(i) ?: continue
                    val bid = optStringOrNumber(prog, "bookId") ?: continue
                    val u = optInt(prog, "updateTime") ?: 0
                    if (u > 0) readTimes[bid] = u.toLong() * 1000L
                }
            }
            for (i in 0 until shelfBooks.length()) {
                val row = shelfBooks.optJSONObject(i) ?: continue
                val bookId = optStringOrNumber(row, "bookId") ?: continue
                val title = optStringOrNumber(row, "title") ?: continue
                if (optInt(row, "type") == 3) continue
                val readAt = readTimes[bookId] ?: optInt(row, "readUpdateTime")?.toLong()?.times(1000L)
                val existing = booksById[bookId]
                if (existing != null) {
                    if (existing.lastReadAt == null) existing.lastReadAt = readAt
                } else {
                    booksById[bookId] = BookInfo(
                        title = title,
                        author = optStringOrNumber(row, "author"),
                        coverUrl = optStringOrNumber(row, "cover"),
                        notes = 0,
                        reviews = 0,
                        lastReadAt = readAt,
                        lastNoteAt = null,
                    )
                }
            }
        }

        ensureCurrent(identity)
        val items = booksById.entries.map { (bookId, info) ->
            val entryId = identity.entryId(bookId)
            val mounted = entryId in mountedIds
            val status = when {
                mounted -> "mounted"
                entryId in existingIds -> "imported"
                else -> "new"
            }
            val hasAny = info.notes > 0 || info.reviews > 0 || channel == WeReadImportChannel.WEB
            ArchiveImportBook(
                bookKey = bookId,
                title = info.title,
                author = info.author,
                coverUrl = info.coverUrl,
                status = status,
                notes = info.notes,
                reviews = 0,
                durationFacts = 0,
                lastReadAt = info.lastReadAt,
                lastNoteAt = info.lastNoteAt,
                selectable = hasAny && !mounted,
            )
        }
        Catalog(
            preview = ArchiveImportPreview(
                previewId = null,
                source = ReadingImportSource.WEREAD,
                scope = ArchiveScope.ALL,
                items = items,
            ),
            identity = identity,
            notebookIds = notebookIds,
        )
    }

    suspend fun importBooks(
        catalog: Catalog,
        scope: ArchiveScope,
        bookKeys: List<String>,
    ): ImportResult = withContext(Dispatchers.IO) {
        val identity = catalog.identity
        val itemsByKey = catalog.preview.items.associateBy { it.bookKey }
        val imported = mutableSetOf<String>()
        val failures = linkedMapOf<String, Exception>()
        var emptyCount = 0
        val entries = mutableListOf<DeviceHistoryImport.Entry>()

        for (bookId in bookKeys.toSet().sorted()) {
            val item = itemsByKey[bookId]
            if (item == null || !item.selectable) {
                throw DeviceWeReadException("invalid_response")
            }
            try {
                val entry = fetchEntry(item, identity, scope, hasNotebook = bookId in catalog.notebookIds)
                if (entry != null) {
                    entries.add(entry)
                    imported.add(bookId)
                } else {
                    emptyCount += 1
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: DeviceWeReadException) {
                ensureCurrent(identity)
                if (e.code == "auth_expired" || e.code == "invalid_key" || e.code == "identity_changed") throw e
                failures[bookId] = e
            } catch (e: Exception) {
                ensureCurrent(identity)
                failures[bookId] = e
            }
        }

        ensureCurrent(identity)
        if (entries.isNotEmpty()) {
            val mounted = vault.getAllMountedArchiveIds("weread:")
            entries.removeAll { it.id in mounted }
            for (bookId in bookKeys) {
                if (identity.entryId(bookId) in mounted) {
                    imported.remove(bookId)
                    failures[bookId] = DeviceWeReadException("mounted")
                }
            }
        }
        if (entries.isNotEmpty()) {
            historyImport.apply(
                preview = DeviceHistoryImport.Preview(entries = entries, skipped = 0),
                selectedIds = entries.map { it.id }.toSet(),
                scope = scope,
            )
        }
        ImportResult(imported = imported, failures = failures, emptyCount = emptyCount)
    }

    private suspend fun fetchEntry(
        item: ArchiveImportBook,
        identity: ImportIdentity,
        scope: ArchiveScope,
        hasNotebook: Boolean,
    ): DeviceHistoryImport.Entry? {
        val bookId = item.bookKey
        val entryId = identity.entryId(bookId)
        val marks = mutableListOf<ReaderMark>()
        val timeMap = mutableMapOf<String, DeviceHistoryImport.UndatedTime>()

        if (scope != ArchiveScope.TIME && hasNotebook) {
            val chapterTitles = mutableMapOf<Int, String>()
            val bmPayload = callApi(identity, JSONObject().put("api_name", "/book/bookmarklist").put("bookId", bookId))
            val chapters = bmPayload.optJSONArray("chapters")
            if (chapters != null) {
                for (i in 0 until chapters.length()) {
                    val ch = chapters.optJSONObject(i) ?: continue
                    val uid = optInt(ch, "chapterUid") ?: continue
                    val title = optStringOrNumber(ch, "title") ?: continue
                    chapterTitles[uid] = title
                }
            }
            val updated = bmPayload.optJSONArray("updated")
            if (updated == null && (item.notes > 0 || (bmPayload.has("updated") && !bmPayload.isNull("updated")))) {
                throw DeviceWeReadException("invalid_response")
            }
            if (updated != null) {
                for (i in 0 until updated.length()) {
                    val row = updated.optJSONObject(i) ?: continue
                    val hl = domainBridge.normalizeWereadHighlight(row)
                    val text = hl.optString("markText")
                    if (text.isEmpty()) continue
                    val identityText = optStringOrNumber(row, "markText") ?: text
                    val bmId = optStringOrNumber(row, "bookmarkId") ?: DeviceHistoryImport.hashParts(listOf(bookId, identityText))
                    val chUid = if (hl.has("chapterUid") && !hl.isNull("chapterUid")) hl.optInt("chapterUid") else null
                    val chName = if (hl.has("chapterName") && !hl.isNull("chapterName")) hl.optString("chapterName").takeIf { it.isNotBlank() } else null
                    val chIdx = if (hl.has("chapterIdx") && !hl.isNull("chapterIdx")) hl.optInt("chapterIdx") else null
                    val color = if (hl.has("color") && !hl.isNull("color")) hl.optString("color").ifBlank { "yellow" } else "yellow"
                    val createdAt = if (hl.has("createTime") && !hl.isNull("createTime")) hl.optLong("createTime") * 1000L else null
                    marks.add(
                        ReaderMark(
                            id = "$entryId:hl:$bmId",
                            type = ReaderMarkType.HIGHLIGHT,
                            text = text,
                            chapter = chUid?.let { chapterTitles[it] } ?: chName,
                            style = "highlight",
                            color = color,
                            locationAvailable = false,
                            createdAt = createdAt,
                            updatedAt = createdAt,
                            importChapterIndex = chIdx,
                        ),
                    )
                }
            }

            var cursor: Int? = null
            val seenCursors = mutableSetOf<Int>()
            for (pageIdx in 0 until MAX_PAGES) {
                val params = JSONObject()
                    .put("api_name", "/review/list/mine")
                    .put("bookid", bookId)
                    .put("count", 50)
                    .apply { if (cursor != null) put("synckey", cursor) }
                val page = callApi(identity, params)
                val reviews = page.optJSONArray("reviews")
                    ?: throw DeviceWeReadException("invalid_response")
                for (i in 0 until reviews.length()) {
                    val wrapper = reviews.optJSONObject(i) ?: continue
                    val row = wrapper.optJSONObject("review") ?: wrapper
                    val rev = domainBridge.normalizeWereadReview(row)
                    if (!rev.optBoolean("isThought", false)) continue
                    val content = rev.optString("content")
                    val abs = if (rev.has("abstract") && !rev.isNull("abstract")) rev.optString("abstract").takeIf { it.isNotEmpty() } else null
                    val displayText = abs ?: content
                    if (displayText.isEmpty()) continue
                    val identityContent = optStringOrNumber(row, "content").orEmpty()
                    val identityText = optStringOrNumber(row, "abstract") ?: identityContent
                    val revId = optStringOrNumber(row, "reviewId")
                        ?: DeviceHistoryImport.hashParts(listOf(bookId, identityText, identityContent))
                    val chUid = if (rev.has("chapterUid") && !rev.isNull("chapterUid")) rev.optInt("chapterUid") else null
                    val chName = if (rev.has("chapterName") && !rev.isNull("chapterName")) rev.optString("chapterName").takeIf { it.isNotBlank() } else null
                    val chIdx = if (rev.has("chapterIdx") && !rev.isNull("chapterIdx")) rev.optInt("chapterIdx") else null
                    val createdAt = if (rev.has("createTime") && !rev.isNull("createTime")) rev.optLong("createTime") * 1000L else null
                    marks.add(
                        ReaderMark(
                            id = "$entryId:thought:$revId",
                            type = ReaderMarkType.NOTE,
                            text = displayText,
                            note = content.takeIf { it.isNotEmpty() },
                            chapter = chName ?: chUid?.let { chapterTitles[it] },
                            style = "highlight",
                            color = "yellow",
                            locationAvailable = false,
                            createdAt = createdAt,
                            updatedAt = createdAt,
                            importChapterIndex = chIdx,
                        ),
                    )
                }
                if (optInt(page, "hasMore") != 1) {
                    cursor = null
                    break
                }
                val next = optInt(page, "synckey")
                if (next == null || !seenCursors.add(next)) {
                    throw DeviceWeReadException("invalid_response")
                }
                cursor = next
            }
            if (cursor != null) throw DeviceWeReadException("invalid_response")
        }

        if (scope != ArchiveScope.NOTES && identity.channel == WeReadImportChannel.WEB) {
            val seconds = fetchWebReadInfo(bookId, identity)
            if (seconds > 0) {
                timeMap[entryId] = DeviceHistoryImport.UndatedTime(seconds = seconds, lastReadAt = item.lastReadAt)
            }
        }
        if (marks.isEmpty() && timeMap.isEmpty()) return null
        return DeviceHistoryImport.Entry(id = entryId, title = item.title, author = item.author, marks = marks, time = timeMap)
    }

    private suspend fun currentIdentity(channel: WeReadImportChannel): ImportIdentity = when (channel) {
        WeReadImportChannel.SKILL -> {
            val key = skillKeyProvider()?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw DeviceWeReadException("missing_key")
            ImportIdentity(channel = channel, dataset = DeviceHistoryImport.hashParts(listOf(key)))
        }
        WeReadImportChannel.WEB -> {
            val cred = credentialStore.load()
                ?: throw DeviceWeReadException("auth_expired")
            ImportIdentity(channel = channel, dataset = DeviceHistoryImport.hashParts(listOf(cred.vid)))
        }
    }

    private suspend fun callApi(identity: ImportIdentity, params: JSONObject): JSONObject {
        ensureCurrent(identity)
        val payload = when (identity.channel) {
            WeReadImportChannel.SKILL -> {
                val key = skillKeyProvider()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw DeviceWeReadException("missing_key")
                callGateway(key, params)
            }
            WeReadImportChannel.WEB -> callWebApi(params)
        }
        ensureCurrent(identity)
        return payload
    }

    private fun callGateway(key: String, params: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("https://i.weread.qq.com/api/agent/gateway")
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $key")
            .post(params.toString().toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(request).execute().use { res ->
            if (res.code == 401 || res.code == 403) throw DeviceWeReadException("invalid_key")
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw DeviceWeReadException("invalid_response")
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw DeviceWeReadException("invalid_response")
            val code = errCode(json)
            if (code != 0) throw DeviceWeReadException("api_error", code)
            return json
        }
    }

    private suspend fun ensureCurrent(identity: ImportIdentity) {
        currentCoroutineContext().ensureActive()
        if (currentIdentity(identity.channel) != identity) {
            throw DeviceWeReadException("identity_changed")
        }
    }

    private suspend fun callWebApi(params: JSONObject): JSONObject {
        val initial = credentialStore.load()
            ?: throw DeviceWeReadException("auth_expired")
        val apiName = params.optString("api_name")
        val builder = Request.Builder()
        when (apiName) {
            "/user/notebooks" -> {
                val url = "https://weread.qq.com/api/user/notebook".toHttpUrl().newBuilder().apply {
                    if (params.has("count")) addQueryParameter("count", params.optInt("count").toString())
                    if (params.has("lastSort")) addQueryParameter("lastSort", params.optInt("lastSort").toString())
                }.build()
                builder.url(url).get()
            }
            "/book/bookmarklist" -> {
                val url = "https://i.weread.qq.com/book/bookmarklist".toHttpUrl().newBuilder()
                    .addQueryParameter("bookId", params.optString("bookId"))
                    .addQueryParameter("type", "1")
                    .build()
                builder.url(url).get()
            }
            "/review/list/mine" -> {
                val url = "https://weread.qq.com/web/review/list".toHttpUrl().newBuilder()
                    .addQueryParameter("bookId", params.optString("bookid"))
                    .addQueryParameter("listType", "11")
                    .addQueryParameter("mine", "1")
                    .addQueryParameter("syncKey", params.optInt("synckey", 0).toString())
                    .addQueryParameter("count", params.optInt("count", 50).toString())
                    .build()
                builder.url(url).get()
            }
            "/shelf/sync" -> {
                val body = JSONObject().put("userVid", initial.vid).put("synckey", 0)
                    .toString().toRequestBody(JSON_MEDIA)
                builder.url("https://i.weread.qq.com/shelf/sync").post(body)
            }
            else -> throw DeviceWeReadException("invalid_response")
        }
        applyWebHeaders(builder, initial)
        client.newCall(builder.build()).execute().use { res ->
            absorbRotation(res, initial)
            if (res.code == 401) throw DeviceWeReadException("auth_expired")
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw DeviceWeReadException("invalid_response")
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw DeviceWeReadException("invalid_response")
            val code = errCode(json)
            if (code == -2012 || code == -2010) {
                throw DeviceWeReadException("auth_expired")
            }
            if (code != 0) throw DeviceWeReadException("api_error", code)
            return json
        }
    }

    private suspend fun fetchWebReadInfo(bookId: String, identity: ImportIdentity): Int {
        ensureCurrent(identity)
        val initial = credentialStore.load()
            ?: throw DeviceWeReadException("auth_expired")
        val endpoint = domainBridge.wereadReadInfoEndpoint()
        val url = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("bookId", bookId)
            .addQueryParameter("readingDetail", "1")
            .addQueryParameter("readingBookIndex", "1")
            .build()
        val req = Request.Builder().url(url).get().apply { applyWebHeaders(this, initial) }.build()
        val json = client.newCall(req).execute().use { res ->
            absorbRotation(res, initial)
            if (res.code == 401) throw DeviceWeReadException("auth_expired")
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw DeviceWeReadException("invalid_response")
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw DeviceWeReadException("invalid_response")
            val code = errCode(parsed)
            if (code == -2012 || code == -2010) {
                throw DeviceWeReadException("auth_expired")
            }
            if (code != 0) throw DeviceWeReadException("api_error", code)
            parsed
        }
        ensureCurrent(identity)
        return domainBridge.wereadUndatedTotal(json)
    }

    private fun loginPost(path: String, body: JSONObject, jar: MutableMap<String, String>): JSONObject {
        val url = (WEREAD_ORIGIN + path).toHttpUrl()
        val builder = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .header("Accept", "application/json, text/plain, */*")
            .header("Origin", WEREAD_ORIGIN)
            .header("Referer", "$WEREAD_ORIGIN/")
            .header("User-Agent", WEB_USER_AGENT)
        if (jar.isNotEmpty()) {
            builder.header("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }
        client.newCall(builder.build()).execute().use { res ->
            for (cookie in Cookie.parseAll(url, res.headers)) {
                if (cookie.name.isNotEmpty() && cookie.value.isNotEmpty()) jar[cookie.name] = cookie.value
            }
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw DeviceWeReadException("login_failed")
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw DeviceWeReadException("login_failed")
            val code = errCode(json)
            if (code != 0) throw DeviceWeReadException("api_error", code)
            return json
        }
    }

    private fun applyWebHeaders(builder: Request.Builder, cred: DeviceWeReadCredential) {
        builder
            .header("Cookie", "wr_vid=${cred.vid}; wr_skey=${cred.skey}")
            .header("Referer", "$WEREAD_ORIGIN/")
            .header("Origin", WEREAD_ORIGIN)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
    }

    private fun absorbRotation(response: okhttp3.Response, expected: DeviceWeReadCredential): DeviceWeReadCredential {
        val current = credentialStore.load() ?: return expected
        if (current != expected) return current
        val jar = mutableMapOf<String, String>()
        for (cookie in Cookie.parseAll(response.request.url, response.headers)) {
            if (cookie.name.isNotEmpty() && cookie.value.isNotEmpty()) jar[cookie.name] = cookie.value
        }
        val rotatedVid = jar["wr_vid"]
        if (rotatedVid != null && rotatedVid != expected.vid) return expected
        val rotatedSkey = jar["wr_skey"]
        if (!rotatedSkey.isNullOrEmpty() && rotatedSkey != expected.skey) {
            val next = expected.copy(skey = rotatedSkey, updatedAt = System.currentTimeMillis())
            credentialStore.save(next)
            return next
        }
        return expected
    }

    private fun errCode(json: JSONObject): Int =
        optInt(json, "errCode") ?: optInt(json, "errcode") ?: 0

    private fun optInt(json: JSONObject, key: String): Int? {
        if (!json.has(key) || json.isNull(key)) return null
        val v = json.opt(key)
        return when (v) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    private fun optStringOrNumber(json: JSONObject, key: String): String? {
        if (!json.has(key) || json.isNull(key)) return null
        val v = json.opt(key)
        return when (v) {
            is String -> v.trim().takeIf { it.isNotEmpty() }
            is Number -> v.toString()
            else -> null
        }
    }

    private companion object {
        const val WEREAD_ORIGIN = "https://weread.qq.com"
        const val WEB_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
        const val MAX_PAGES = 400
        val JSON_MEDIA = "application/json; charset=UTF-8".toMediaType()
    }
}
