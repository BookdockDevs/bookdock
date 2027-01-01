package app.bookdock.android

import android.app.Application
import android.content.Context
import app.bookdock.android.reader.ReaderWebViewWarmup
import app.bookdock.android.reader.ReadingTimerNotification
import app.bookdock.android.reader.ResidentReaderSlot
import app.bookdock.android.ui.AppViewModel
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.svg.SvgDecoder

class BookdockApplication : Application(), SingletonImageLoader.Factory {
    val appViewModel: AppViewModel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppViewModel(this)
    }

    override fun onCreate() {
        super.onCreate()
        ReadingTimerNotification.clearOrphan(this)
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
