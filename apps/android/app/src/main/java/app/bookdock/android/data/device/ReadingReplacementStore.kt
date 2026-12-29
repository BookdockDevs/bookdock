package app.bookdock.android.data.device

import app.bookdock.android.data.server.BookDockServer
import app.bookdock.android.data.server.ServerException
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.sha256Hex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class OpeningReplacementRules {
    private val cached = CompletableDeferred<String>()
    private var refreshed: String? = null
    private var frozen: String? = null

    fun publishCached(rules: String) {
        cached.complete(rules)
    }

    @Synchronized
    fun publishRefresh(rules: String) {
        refreshed = rules
    }

    suspend fun freeze(): String {
        val initial = cached.await()
        return synchronized(this) {
            frozen ?: (refreshed ?: initial).also { frozen = it }
        }
    }
}

internal class ReadingReplacementStore(private val filesDir: File) {
    suspend fun open(
        content: ReadingContent,
        server: BookDockServer?,
        account: ServerAccount?,
        offline: Boolean,
        opening: OpeningReplacementRules,
    ) = withContext(Dispatchers.IO) {
        val bookId = (content as? ReadingContent.Server)?.bookId
        val cache = account?.let { cacheFile(it, content) }
        val cached = cache?.let { readJson { JSONArray(it.readText()) } }
        val device = if (content is ReadingContent.Device) {
            readJson { JSONObject(File(filesDir, "reading-rules.json").readText()) }
        } else null

        fun snapshot(rules: JSONArray?): String = effectiveRules(content, rules, device).toString()

        opening.publishCached(snapshot(cached))
        if (server == null || account == null || cache == null || offline) return@withContext
        try {
            val rules = server.replacementRules(bookId)
            currentCoroutineContext().ensureActive()
            if (server.account != account) return@withContext
            // Device books keep the cached globals for this opening, as on iOS.
            if (content is ReadingContent.Server) opening.publishRefresh(snapshot(rules))
            writeCache(cache, rules)
        } catch (error: ServerException) {
            if (server.account != account || error.isUnauthorized) {
                opening.publishRefresh(snapshot(null))
            } else if (error.isPermissionOrMissing) {
                opening.publishRefresh(snapshot(null))
                cache.delete()
            }
        }
    }

    suspend fun exportRules(content: ReadingContent.Device, server: BookDockServer?, account: ServerAccount?): String {
        val globals = server?.replacementRules(null)
        check(server?.account == account)
        val file = File(filesDir, "reading-rules.json")
        return effectiveRules(content, globals, if (file.exists()) JSONObject(file.readText()) else null).toString()
    }

    internal fun cacheFile(account: ServerAccount, content: ReadingContent): File {
        val key = if (content is ReadingContent.Server) {
            sha256Hex("${content.bookId}\u0000${content.revisionId}")
        } else "globals"
        return File(filesDir, "replacement-cache/${account.scopeKey}/$key.json")
    }

    private fun writeCache(file: File, rules: JSONArray) {
        try {
            Files.createDirectories(file.parentFile!!.toPath())
            val temporary = Files.createTempFile(file.parentFile!!.toPath(), "rules-", ".tmp")
            try {
                Files.write(temporary, rules.toString().toByteArray(Charsets.UTF_8))
                Files.move(temporary, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temporary)
            }
        } catch (_: IOException) {
            // Reading can still use the fetched rules if the cache cannot be written.
        }
    }

    private inline fun <T> readJson(read: () -> T): T? = try {
        read()
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    companion object {
        internal fun effectiveRules(
            content: ReadingContent,
            accountRules: JSONArray?,
            deviceRules: JSONObject?,
        ): JSONArray {
            val result = JSONArray()
            fun add(rules: JSONArray?, bookId: String?, globalOnly: Boolean, overrides: JSONObject? = null) {
                if (rules == null) return
                for (index in 0 until rules.length()) {
                    val original = rules.optJSONObject(index) ?: continue
                    val id = original.optString("id")
                    val scope = (original.opt("bookId") as? String).orEmpty()
                    val pattern = original.optString("matchType") == "pattern"
                    val global = pattern && scope.isEmpty()
                    if (id.isEmpty() || (!global && (globalOnly || scope.isEmpty() || scope != bookId))) continue
                    val enabled = if (content is ReadingContent.Device) {
                        (if (global) overrides?.opt(id) as? Boolean else null) ?: original.optBoolean("enabled")
                    } else {
                        original.opt("effectiveEnabled") as? Boolean ?: original.optBoolean("enabled")
                    }
                    if (!enabled) continue
                    when (original.optString("matchType")) {
                        "pattern" -> if ((original.opt("pattern") as? String).isNullOrEmpty()) continue
                        "point" -> {
                            if (!original.optBoolean("locationAvailable", true)) continue
                            val revision = original.opt("revisionId") as? String
                            if (revision != null && revision != content.revisionId) continue
                            if (content is ReadingContent.Device && revision == null) continue
                        }
                        else -> continue
                    }
                    result.put(JSONObject(original.toString()).put("effectiveEnabled", true))
                }
            }
            when (content) {
                is ReadingContent.Device -> {
                    val overrides = deviceRules?.optJSONObject("overrides")?.optJSONObject(content.bookKey)
                    add(accountRules, null, globalOnly = true, overrides = overrides)
                    add(deviceRules?.optJSONArray("replacements"), content.bookId, globalOnly = false, overrides = overrides)
                }
                is ReadingContent.Server -> add(accountRules, content.bookId, globalOnly = false)
                ReadingContent.BundledSample -> Unit
            }
            return result
        }
    }
}
