package app.bookdock.android.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Scope-isolated draft for reordering a resource list in edit mode,
 * mirroring iOS `ResourceOrderDraft` (`Features/ResourceOrdering.swift`).
 */
class ResourceOrderDraft {
    private var ids: List<String>? = null
    private var scope: String? = null

    fun <T> arranged(items: List<T>, scope: String, idOf: (T) -> String): List<T> {
        val draftIds = ids ?: return items
        if (this.scope != scope) return items
        val byId = LinkedHashMap<String, T>(items.size)
        for (item in items) {
            byId.putIfAbsent(idOf(item), item)
        }
        return reordered(items.map(idOf), draftIds).mapNotNull { byId[it] }
    }

    fun move(current: List<String>, fromIndex: Int, toIndex: Int, scope: String) {
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val next = current.toMutableList()
        val moved = next.removeAt(fromIndex)
        next.add(toIndex, moved)
        ids = next
        this.scope = scope
    }

    fun finish(current: List<String>, scope: String): List<String>? {
        val draftIds = ids
        val draftScope = this.scope
        clear()
        if (draftScope != scope || draftIds == null) return null
        val next = reordered(current, draftIds)
        return if (next == current) null else next
    }

    fun clear() {
        ids = null
        scope = null
    }

    companion object {
        /**
         * Exact port of iOS `ResourceOrderDraft.reordered(_:using:)`:
         * keeps positions of IDs not present in [preference] intact while
         * permuting only the subset present in both lists.
         */
        fun reordered(current: List<String>, preference: List<String>): List<String> {
            val unplaced = current.toMutableSet()
            val ordered = preference.filter { unplaced.remove(it) }
            val moved = ordered.toSet()
            val remaining = ordered.iterator()
            return current.map { id ->
                if (id in moved && remaining.hasNext()) remaining.next() else id
            }
        }
    }
}

/**
 * Persistent pending queue for account resource order synchronization,
 * mirroring iOS `ReadingOrderSync` (`Features/ResourceOrdering.swift`).
 */
class ReadingOrderSync(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class RetryState(val delayMs: Long, val afterMs: Long?)

    private val lock = Any()
    private val pending = loadPending().toMutableMap()
    private val running = mutableSetOf<String>()
    private val writers = mutableMapOf<String, suspend (List<String>) -> Unit>()
    private val retryStates = mutableMapOf<String, RetryState>()

    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors: StateFlow<Map<String, String>> = _errors.asStateFlow()

    private val _pendingOrders = MutableStateFlow(pending.toMap())
    val pendingOrders: StateFlow<Map<String, List<String>>> = _pendingOrders.asStateFlow()

    private val _receipts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val receipts: StateFlow<Map<String, Int>> = _receipts.asStateFlow()

    fun hasPending(key: String): Boolean = synchronized(lock) { key in pending }

    fun pendingOrder(key: String): List<String>? = synchronized(lock) { pending[key] }

    fun enqueue(ids: List<String>, key: String, write: suspend (List<String>) -> Unit) {
        synchronized(lock) {
            pending[key] = ids
            retryStates.remove(key)
            persist()
        }
        start(key, manually = true, write = write)
    }

    fun retry(key: String, write: suspend (List<String>) -> Unit) {
        start(key, manually = true, write = write)
    }

    fun resumeIfDue(
        key: String,
        immediately: Boolean = false,
        write: suspend (List<String>) -> Unit,
    ) {
        val shouldStart = synchronized(lock) {
            if (key !in pending) return@synchronized false
            val state = retryStates[key]
            if (state != null) {
                val after = state.afterMs ?: return@synchronized false
                if (!immediately && System.currentTimeMillis() < after) return@synchronized false
            }
            true
        }
        if (shouldStart) {
            start(key, manually = false, write = write)
        }
    }

    fun clearScope(scopePrefix: String) {
        val prefix = "$scopePrefix."
        val removedKeys = synchronized(lock) {
            val keys = pending.keys.filter { it.startsWith(prefix) }
            keys.forEach {
                pending.remove(it)
                writers.remove(it)
                retryStates.remove(it)
            }
            if (keys.isNotEmpty()) persist()
            keys
        }
        if (removedKeys.isNotEmpty()) {
            _errors.update { it - removedKeys.toSet() }
        }
    }

    private fun start(key: String, manually: Boolean, write: suspend (List<String>) -> Unit) {
        val launch = synchronized(lock) {
            if (key !in pending) return@synchronized false
            writers[key] = write
            if (!running.add(key)) return@synchronized false
            if (manually) {
                _errors.update { it - key }
            }
            true
        }
        if (!launch) return
        scope.launch {
            while (true) {
                val (ids, writer) = synchronized(lock) {
                    val currentIds = pending[key]
                    val currentWriter = writers[key]
                    if (currentIds == null || currentWriter == null) {
                        running.remove(key)
                        writers.remove(key)
                        return@launch
                    }
                    currentIds to currentWriter
                }
                try {
                    writer(ids)
                    synchronized(lock) {
                        retryStates.remove(key)
                        if (pending[key] == ids) {
                            pending.remove(key)
                            persist()
                        }
                    }
                    _errors.update { it - key }
                    _receipts.update { current -> current + (key to (current[key] ?: 0) + 1) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    synchronized(lock) {
                        running.remove(key)
                        writers.remove(key)
                    }
                    throw e
                } catch (e: Exception) {
                    val transient = (e as? app.bookdock.android.data.server.ServerException)?.let { se ->
                        se.isTransportFailure ||
                            (se is app.bookdock.android.data.server.ServerException.Api &&
                                (se.httpStatus in setOf(401, 409, 429) || se.httpStatus >= 500))
                    } ?: (e is java.io.IOException)
                    val shouldContinue = synchronized(lock) {
                        if (pending[key] != ids) {
                            true
                        } else {
                            val nextDelay = ((retryStates[key]?.delayMs ?: INITIAL_DELAY_MS) * 2L).coerceAtMost(MAX_DELAY_MS)
                            retryStates[key] = RetryState(
                                delayMs = nextDelay,
                                afterMs = if (transient) System.currentTimeMillis() + nextDelay else null,
                            )
                            running.remove(key)
                            writers.remove(key)
                            false
                        }
                    }
                    if (shouldContinue) continue
                    _errors.update { it + (key to (e.message ?: "Sync failed")) }
                    return@launch
                }
            }
        }
    }

    private fun loadPending(): Map<String, List<String>> {
        val raw = prefs.getString(KEY_PENDING, null) ?: return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                obj.keys().forEach { key ->
                    val arr = obj.optJSONArray(key) ?: return@forEach
                    put(key, List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() })
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun persist() {
        val snapshot = pending.toMap()
        val obj = JSONObject()
        snapshot.forEach { (key, ids) -> obj.put(key, JSONArray(ids)) }
        prefs.edit { putString(KEY_PENDING, obj.toString()) }
        _pendingOrders.value = snapshot
    }

    companion object {
        private const val PREFS_NAME = "bookdock_reading_order_sync"
        private const val KEY_PENDING = "pending_orders"
        private const val INITIAL_DELAY_MS = 4_000L
        private const val MAX_DELAY_MS = 60_000L

        fun key(scope: String, resource: String): String = "$scope.$resource"
    }
}
