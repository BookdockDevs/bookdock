package app.bookdock.android.data.server

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

internal class ReaderRequestScheduler(
    context: CoroutineContext = Dispatchers.IO,
    private val maxConcurrent: Int = 6,
    private val maxBackground: Int = 2,
) {
    enum class Priority { FOREGROUND, BACKGROUND }

    interface Key<T>

    private class Read<T>(val key: Key<T>) {
        val result = CompletableDeferred<T>()
        val consumers = mutableMapOf<Any, Priority>()
        lateinit var job: Job
        var runningAs: Priority? = null
    }

    private val scope = CoroutineScope(context + SupervisorJob())
    private val lock = Any()
    private val reads = mutableMapOf<Key<*>, Read<*>>()
    private val queued = mutableListOf<Read<*>>()
    private var closed = false
    private var running = 0
    private var runningBackground = 0

    suspend fun <T> read(key: Key<T>, priority: Priority, fetch: suspend () -> T): T {
        coroutineContext.ensureActive()
        val consumer = Any()
        val read = synchronized(lock) {
            if (closed) throw CancellationException("Reader connection closed")
            // Each concrete key has a single declared response type.
            @Suppress("UNCHECKED_CAST")
            val existing = reads[key] as Read<T>?
            val request = existing ?: Read(key).also { register(it, fetch) }
            request.consumers[consumer] = priority
            startQueued()
            request
        }
        try {
            return read.result.await()
        } finally {
            synchronized(lock) {
                read.consumers.remove(consumer)
                if (read.consumers.isEmpty() && reads[read.key] === read) {
                    reads.remove(read.key)
                    queued.remove(read)
                    read.job.cancel()
                }
                startQueued()
            }
        }
    }

    fun close() {
        synchronized(lock) {
            closed = true
            val requests = reads.values.toList()
            reads.clear()
            queued.clear()
            requests.forEach { it.job.cancel() }
        }
    }

    private fun <T> register(read: Read<T>, fetch: suspend () -> T) {
        reads[read.key] = read
        queued += read
        read.job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                read.result.complete(fetch())
            } catch (error: Exception) {
                read.result.completeExceptionally(error)
            }
        }
        read.job.invokeOnCompletion { error ->
            synchronized(lock) {
                if (reads[read.key] === read) reads.remove(read.key)
                read.runningAs?.let {
                    running--
                    if (it == Priority.BACKGROUND) runningBackground--
                }
                startQueued()
            }
            if (error != null) read.result.completeExceptionally(error)
        }
    }

    private fun startQueued() {
        while (running < maxConcurrent) {
            val foreground = queued.firstOrNull { Priority.FOREGROUND in it.consumers.values }
            val next = foreground ?: nextBackground() ?: return
            queued.remove(next)
            next.runningAs = if (foreground != null) Priority.FOREGROUND else Priority.BACKGROUND
            running++
            if (foreground == null) runningBackground++
            next.job.start()
        }
    }

    private fun nextBackground(): Read<*>? {
        if (runningBackground >= maxBackground || running > runningBackground) return null
        // A foreground consumer can join a prefetch that has already started.
        if (reads.values.any { it.runningAs == Priority.BACKGROUND && Priority.FOREGROUND in it.consumers.values }) {
            return null
        }
        return queued.firstOrNull()
    }
}
