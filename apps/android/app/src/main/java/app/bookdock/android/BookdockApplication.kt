package app.bookdock.android

import android.app.Application
import android.content.Context
import app.bookdock.android.reader.ReaderWebViewWarmup
import app.bookdock.android.reader.ReadingTimerNotification
import app.bookdock.android.reader.ResidentReaderSlot
import app.bookdock.android.ui.AppViewModel
import app.bookdock.android.widget.WidgetSyncManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.svg.SvgDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BookdockApplication : Application(), SingletonImageLoader.Factory {
    private val widgetRestoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val appViewModel: AppViewModel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppViewModel(this)
    }

    override fun onCreate() {
        super.onCreate()
        app.bookdock.android.data.server.ReadingSyncFailurePolicy.initialize(this)
        ReadingTimerNotification.clearOrphan(this)
        // Re-render placed widgets on cold start so app upgrades never stay stuck on initialLayout.
        widgetRestoreScope.launch {
            WidgetSyncManager.updateAllWidgets(this@BookdockApplication)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Mirror the iOS memory-warning release: standby first, then the parked reader.
        ReaderWebViewWarmup.onTrimMemory(level)
        ResidentReaderSlot.onTrimMemory(level)
    }

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(SvgDecoder.Factory())
            }
            .build()
}
