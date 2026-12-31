package app.bookdock.android.data.server

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job

/**
 * Monotonic, generation-guarded in-memory cache with in-flight coalescing,
 * mirroring iOS `SessionReadCache` and fixing the `force = true` pending race.
 */
internal class SessionReadCache<T : Any>(
    private val maxAgeMs: Long,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var value: T? = null
    private var savedAtMs: Long? = null
    private var pending: Deferred<T>? = null
    private var generation: Long = 0L

    @Synchronized
    fun peek(): T? = value

    @Synchronized
    fun invalidate(discard: Boolean = false) {
        generation++
        val old = pending
        pending = null
        savedAtMs = null
        if (discard) value = null
        old?.cancel()
    }

    @Synchronized
    fun store(result: T) {
        invalidate()
        value = result
        savedAtMs = nowMs()
    }

    suspend fun read(force: Boolean = false, fetch: suspend () -> T): T {
        val expected: Long
        val request = synchronized(this) {
            if (!force) {
                val saved = savedAtMs
                if (saved != null && nowMs() - saved < maxAgeMs) value?.let { return it }
            } else if (pending != null) {
                // Advance generation and replace any stale in-flight read on force refresh.
                generation++
                val old = pending
                pending = null
                old?.cancel()
            }
            expected = generation
            pending ?: CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) {
                val job = currentCoroutineContext()[Job]
                val result = try {
                    fetch()
                } catch (error: ServerException.Api) {
                    synchronized(this@SessionReadCache) {
                        if (pending === job && error.httpStatus in setOf(401, 403, 404)) {
                            value = null
                            savedAtMs = null
                        }
                    }
                    throw error
                }
                synchronized(this@SessionReadCache) {
                    if (pending !== job) throw CancellationException("invalidated")
                    value = result
                    savedAtMs = nowMs()
                }
                result
            }.also { task ->
                pending = task
                task.invokeOnCompletion {
                    synchronized(this) { if (pending === task) pending = null }
                }
            }
        }
        val result = request.await()
        synchronized(this) {
            if (generation != expected) throw CancellationException("invalidated")
        }
        return result
    }
}

/**
 * Bounded LRU variant of [SessionReadCache] keyed by request identity,
 * mirroring iOS `KeyedSessionCache`.
 */
internal class KeyedSessionCache<K : Any, V : Any>(
    private val maxAgeMs: Long,
    private val maxEntries: Int,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private class Entry<V : Any> {
        var value: V? = null
        var savedAtMs: Long? = null
        var pending: Deferred<V>? = null
        var generation: Long = 0L
    }

    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean {
            if (size <= maxEntries) return false
            val removed = eldest?.value ?: return false
            return removed.pending == null
        }
    }

    @Synchronized
    fun peek(key: K): V? = entries[key]?.value

    @Synchronized
    fun invalidate(key: K, discard: Boolean = false) {
        val entry = entries[key] ?: return
        entry.generation++
        val old = entry.pending
        entry.pending = null
        entry.savedAtMs = null
        if (discard) {
            entry.value = null
            entries.remove(key)
        }
        old?.cancel()
    }

    @Synchronized
    fun invalidateAll(discard: Boolean = false) {
        entries.keys.toList().forEach { invalidate(it, discard) }
    }

    @Synchronized
    fun store(key: K, result: V) {
        val entry = entries.getOrPut(key) { Entry() }
        entry.generation++
        val old = entry.pending
        entry.pending = null
        entry.value = result
        entry.savedAtMs = nowMs()
        old?.cancel()
    }

    suspend fun read(key: K, force: Boolean = false, fetch: suspend () -> V): V {
        val entry: Entry<V>
        val expected: Long
        val request = synchronized(this) {
            val current = entries.getOrPut(key) { Entry() }
            entry = current
            if (!force) {
                val saved = current.savedAtMs
                if (saved != null && nowMs() - saved < maxAgeMs) current.value?.let { return it }
            } else if (current.pending != null) {
                current.generation++
                val old = current.pending
                current.pending = null
                old?.cancel()
            }
            expected = current.generation
            current.pending ?: CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) {
                val job = currentCoroutineContext()[Job]
                val result = try {
                    fetch()
                } catch (error: ServerException.Api) {
                    synchronized(this@KeyedSessionCache) {
                        if (current.pending === job && error.httpStatus in setOf(401, 403, 404)) {
                            current.value = null
                            current.savedAtMs = null
                            entries.remove(key)
                        }
                    }
                    throw error
                }
                synchronized(this@KeyedSessionCache) {
                    if (current.pending !== job) throw CancellationException("invalidated")
                    current.value = result
                    current.savedAtMs = nowMs()
                }
                result
            }.also { task ->
                current.pending = task
                task.invokeOnCompletion {
                    synchronized(this) { if (current.pending === task) current.pending = null }
                }
            }
        }
        val result = request.await()
        synchronized(this) {
            if (entry.generation != expected) throw CancellationException("invalidated")
        }
        return result
    }
}
