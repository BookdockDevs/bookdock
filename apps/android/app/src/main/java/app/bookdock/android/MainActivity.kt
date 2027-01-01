package app.bookdock.android

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.core.os.LocaleListCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewStartUpConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import app.bookdock.android.model.AppLanguage
import app.bookdock.android.reader.ReaderWebViewWarmup
import app.bookdock.android.ui.AppViewModel
import app.bookdock.android.ui.RootScreen

class MainActivity : AppCompatActivity() {
    private val viewModel: AppViewModel
        get() = (application as BookdockApplication).appViewModel
    private var appLanguage by mutableStateOf(AppLanguage.SYSTEM)

    private var libraryReady = false
    private var loggedBooks = false

    private fun logStartup(stage: String) {
        val elapsed = SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        Log.i("BookdockStartup", "$stage +$elapsed ms")
    }

    private fun onLibraryFrame(hasBooks: Boolean) {
        libraryReady = true
        if (hasBooks && !loggedBooks) {
            loggedBooks = true
            logStartup("library books")
        }
        scheduleStandby()
    }

    private fun scheduleStandby() {
        if (!libraryReady || !providerReady) return
        Looper.myQueue().addIdleHandler {
            if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                viewModel.state.value.activeReader == null
            ) ReaderWebViewWarmup.prewarm(applicationContext)
            false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        setContent {
            RootScreen(
                viewModel = viewModel,
                appLanguage = appLanguage,
                onSetAppLanguage = ::changeAppLanguage,
                onLibraryFrame = ::onLibraryFrame,
            )
        }
        window.decorView.doOnPreDraw {
            logStartup("first pre-draw")
            Looper.myQueue().addIdleHandler {
                if (!isFinishing && !isDestroyed && !webViewStartupRequested) {
                    webViewStartupRequested = true
                    warmUpWebView()
                }
                false
            }
        }
    }

    @androidx.annotation.OptIn(WebViewCompat.ExperimentalAsyncStartUp::class)
    private fun warmUpWebView() {
        // Start the provider, then warm a hidden standby reader WebView once the provider is
        // ready; creating a WebView during a provider update would block the main thread.
        val config = WebViewStartUpConfig.Builder(Dispatchers.IO.asExecutor()).build()
        try {
            WebViewCompat.startUpWebView(applicationContext, config) {
                Handler(Looper.getMainLooper()).post {
                    providerReady = true
                    scheduleStandby()
                }
            }
        } catch (_: RuntimeException) {
            webViewStartupRequested = false
            // A missing or updating WebView provider must not prevent library access.
        }
    }

    private companion object {
        var webViewStartupRequested = false
        var providerReady = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onResume() {
        super.onResume()
        scheduleStandby()
        refreshAppLanguage()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshAppLanguage()
    }

    override fun onDestroy() {
        app.bookdock.android.reader.ResidentReaderSlot.release()
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val deepLink = app.bookdock.android.widget.BookDockDeepLink.parse(intent.data)
            if (deepLink != null) {
                intent.action = Intent.ACTION_MAIN
                intent.data = null
                viewModel.handleDeepLink(deepLink)
                return
            }
        }
        val uris = extractImportUris(intent)
        if (uris.isNotEmpty()) {
            intent?.action = Intent.ACTION_MAIN
            intent?.data = null
            intent?.removeExtra(Intent.EXTRA_STREAM)
            viewModel.importDeviceUris(uris)
        }
    }

    private fun extractImportUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java),
            )
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat
                .getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                .orEmpty()
            else -> emptyList()
        }
    }

    private fun changeAppLanguage(language: AppLanguage) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language.languageTag))
        appLanguage = language
    }

    private fun refreshAppLanguage() {
        val languageTag = AppCompatDelegate.getApplicationLocales()[0]?.toLanguageTag()
        appLanguage = AppLanguage.entries.firstOrNull { it.languageTag == languageTag } ?: AppLanguage.SYSTEM
    }
}
