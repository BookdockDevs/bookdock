package app.bookdock.android.reader

import kotlin.math.abs
import kotlin.math.hypot

internal object PageCurlGesture {
    class Intent(private val slop: Float, private val density: Float) {
        private var previousX = 0f
        private var previousY = 0f
        private var previousTime = 0L
        private var horizontalStep = 0f
        var vertical = false
            private set
        private var anchor = 0f
        var reversed = false
            private set

        fun claim(dx: Float, dy: Float, x: Float, y: Float, time: Long): Float? {
            if (vertical) return null
            val stepX = dx - previousX
            val stepY = dy - previousY
            val clear = abs(stepX) >= density && abs(stepX) > abs(stepY) * 1.5f
            val coherent = clear && stepX * horizontalStep > 0 && time - previousTime in 0..80
            horizontalStep = if (clear) stepX else 0f
            previousX = dx
            previousY = dy
            previousTime = time
            val candidate = direction(dx, dy, x, y, slop, density)
            val corner = (y < 0.30f && dy > 0 || y > 0.70f && dy < 0) &&
                (x > 0.68f && dx < -density || x < 0.32f && dx > density)
            if (!corner && abs(dy) >= slop && abs(dy) > abs(dx)) {
                vertical = true
                return null
            }
            if (candidate == null) return null
            val inward = x > 0.82f && dx < 0 || x < 0.18f && dx > 0
            return if (corner || (inward || coherent) && abs(dx) > abs(dy) * 1.5f ||
                abs(dx) >= 2 * slop && abs(dx) > abs(dy)
            ) candidate else null
        }

        // Pulling back cancels the selected direction. Resuming requires another full slop.
        fun track(distance: Float) {
            if (reversed) {
                anchor = minOf(anchor, distance)
                if (distance - anchor < slop) return
            } else {
                anchor = maxOf(anchor, distance)
                if (anchor - distance < slop) return
            }
            reversed = !reversed
            anchor = distance
        }
    }

    // Movement and velocity arrive in physical pixels. Origin coordinates are viewport fractions.
    fun direction(dx: Float, dy: Float, x: Float, y: Float, slop: Float, density: Float): Float? {
        if (hypot(dx, dy) < slop) return null
        val outward = (x > 0.72f && dx > 0f) || (x < 0.28f && dx < 0f)
        // Do not grab the opposite page on the first few samples of an edge tap.
        if (outward && abs(dx) < 2f * slop) return null
        if (abs(dx) >= abs(dy) * 0.75f) return if (dx > 0f) 1f else -1f
        val corner = (y < 0.30f && dy > 0f) || (y > 0.70f && dy < 0f)
        return when {
            corner && x > 0.68f && dx < -density -> -1f
            corner && x < 0.32f && dx > density -> 1f
            else -> null
        }
    }

    fun suppressTap(x: Float, dx: Float, dy: Float, velocityX: Float, slop: Float, density: Float): Boolean {
        if (hypot(dx, dy) >= slop) return true
        val speed = velocityX / density
        return (x > 0.72f && (dx > 1.5f * density || speed > 80f)) ||
            (x < 0.28f && (dx < -1.5f * density || speed < -80f))
    }
}
