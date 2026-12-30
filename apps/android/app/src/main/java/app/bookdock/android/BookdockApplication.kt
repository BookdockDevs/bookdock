package app.bookdock.android

import android.app.Application
import android.content.Context
import app.bookdock.android.ui.AppViewModel
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.svg.SvgDecoder

class BookdockApplication : Application(), SingletonImageLoader.Factory {
    val appViewModel: AppViewModel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppViewModel(this)
    }

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(SvgDecoder.Factory())
            }
            .build()
}
