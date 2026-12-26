package app.bookdock.android

import android.app.Application
import app.bookdock.android.ui.AppViewModel

class BookdockApplication : Application() {
    val appViewModel: AppViewModel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AppViewModel(this)
    }
}
