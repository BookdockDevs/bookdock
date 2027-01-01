package app.bookdock.android.reader

import kotlin.math.pow

internal class PageCurlAnimation(
    private val from: PageCurlMesh.Pose,
    returning: Boolean,
    commit: Boolean,
    durationSeconds: Double,
    val completion: () -> Unit,
) {
    private val endpoint = when {
        returning && !commit -> PageCurlMesh.hiddenReturningDisplacement
        !returning && commit -> 2f
        else -> 0f
    }
    private val exponent = if (commit) 2.4 else 2.2
    private val duration = (durationSeconds.coerceAtLeast(0.08) * 1_000_000_000).toLong()
    private var start: Long? = null
    var finished = false
        private set

    fun advance(frameTimeNanos: Long): PageCurlMesh.Pose {
        // Time spent waiting for the first display refresh is not part of the curl.
        val first = start ?: frameTimeNanos.also { start = it }
        val progress = ((frameTimeNanos - first).toDouble() / duration).coerceIn(0.0, 1.0)
        finished = progress >= 1.0
        val eased = (1.0 - (1.0 - progress).pow(exponent)).toFloat()
        return PageCurlMesh.Pose(
            from.displacementX + (endpoint - from.displacementX) * eased,
            from.displacementY * (1f - eased),
            from.grabY,
        )
    }
}
