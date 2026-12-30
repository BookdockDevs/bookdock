package app.bookdock.android.reader

/** Only a foreground panel jump can start a timer when the body becomes visible. */
internal class AutomaticTimerBody {
    private var generation: Long? = null
    private var visible = false
    private var panelOpen = false
    private var jump: Pair<String, Double>? = null

    fun visible(reader: Long) = generation == reader && visible

    fun deferPanelJump(reader: Long, cfi: String, fraction: Double) {
        if (generation == reader && panelOpen) jump = cfi to fraction
    }

    fun update(reader: Long, visible: Boolean, panelOpen: Boolean): Pair<String, Double>? {
        if (generation != reader || (!visible && !panelOpen)) discardJump()
        generation = reader
        this.visible = visible
        this.panelOpen = panelOpen
        if (!visible) return null
        return jump.also { discardJump() }
    }

    fun discardJump() {
        jump = null
    }

    fun clear() {
        generation = null
        discardJump()
    }
}
