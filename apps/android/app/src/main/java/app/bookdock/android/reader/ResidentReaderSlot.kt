package app.bookdock.android.reader

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import app.bookdock.android.model.ReadingProgress

// Compare the saved server version, never a server timestamp against the device clock.
internal fun canResumePosition(cfi: String, displayedVersion: Long?, progress: ReadingProgress?): Boolean {
    if (progress == null || progress.effectiveCfi == cfi) return true
    val incomingVersion = progress.updatedAtMs ?: return false
    return displayedVersion != null && incomingVersion <= displayedVersion
}

/** Main-thread cache for a single detached reader. Opening still checks access and revision. */
object ResidentReaderSlot {

    // Avoid holding a WebView when the system has little reclaimable memory.
    fun isMemoryTight(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            ?: return false
        val info = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.lowMemory || info.availMem < 600L * 1024 * 1024
    }

    data class Parked(
        val view: PublicationWebView,
        val bookKey: String,
        val ready: ReaderBridgeEvent.Ready,
        val position: ReaderBridgeEvent.Relocate,
        val displayedProgressVersion: Long?,
        val replacementRulesJson: String? = null,
        val bookmarkState: app.bookdock.android.model.BookmarkState = app.bookdock.android.model.BookmarkState(),
        val mediaOverlayState: MediaOverlayState = MediaOverlayState(),
    )

    private var parked: Parked? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    val occupied: Boolean get() = parked != null

    fun park(reader: Parked) {
        release()
        val view = reader.view
        // AndroidView may still own the child after its holder leaves composition.
        (view.parent as? ViewGroup)?.removeView(view)
        if (isMemoryTight(view.context)) {
            view.cancelPendingNetworkRequests()
            view.stopLoading()
            view.destroy()
            return
        }
        ReaderWebViewWarmup.release()
        view.prepareForPark()
        parked = reader
        mainHandler.postDelayed({ release() }, 5 * 60_000L)
    }

    fun take(
        context: Context,
        key: String,
        source: PublicationSource,
        progress: ReadingProgress?,
        expectedReplacementRulesJson: String? = null,
    ): Parked? {
        val candidate = parked ?: return null
        // Manifest equality includes the live server connection. A newer position or changed replacements must win.
        if (candidate.view.context !== context || candidate.bookKey != key ||
            candidate.view.source != source ||
            (expectedReplacementRulesJson != null && candidate.replacementRulesJson != expectedReplacementRulesJson) ||
            !canResumePosition(candidate.position.cfi, candidate.displayedProgressVersion, progress) ||
            isMemoryTight(context)
        ) {
            release()
            return null
        }
        mainHandler.removeCallbacksAndMessages(null)
        parked = null
        return candidate
    }

    internal fun releaseIfMatches(view: PublicationWebView) {
        if (parked?.view === view) release()
    }

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        parked?.let { current ->
            current.view.cancelPendingNetworkRequests()
            current.view.stopLoading()
            current.view.destroy()
        }
        parked = null
    }

    /** Mirrors the iOS memory-warning release: the slot is the first thing to go. */
    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) release()
    }
}
