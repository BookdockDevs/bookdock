package app.bookdock.android.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Confined to the view model's main dispatcher. A disappearing screen only
// cancels its own wait, so another subscriber can still reuse the same read.
internal class ArchiveReadCache<K, V : Any>(
    private val limit: Int,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class Entry<V>(val value: V, val saved: Long)
    private val entries = LinkedHashMap<K, Entry<V>>(limit, 0.75f, true)
    private val pending = mutableMapOf<K, Deferred<V>>()

    fun peek(key: K): V? = entries[key]?.value

    fun fresh(key: K): V? = entries[key]?.takeIf { now() - it.saved < 60_000L }?.value

    fun put(key: K, value: V) {
        entries[key] = Entry(value, now())
        if (entries.size > limit) entries.remove(entries.keys.first())
    }

    fun remove(key: K) {
        entries.remove(key)
        pending.remove(key)?.cancel()
    }

    fun clear() {
        entries.clear()
        val jobs = pending.values.toList()
        pending.clear()
        jobs.forEach { it.cancel() }
    }

    suspend fun read(scope: CoroutineScope, key: K, fetch: suspend () -> V): V {
        fresh(key)?.let { return it }
        pending[key]?.let { return it.await() }
        val task = scope.async(start = CoroutineStart.LAZY) {
            val result = fetch()
            currentCoroutineContext().ensureActive()
            put(key, result)
            result
        }
        pending[key] = task
        task.invokeOnCompletion { if (pending[key] === task) pending.remove(key) }
        return task.await()
    }
}
