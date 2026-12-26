package app.bookdock.android

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.core.os.LocaleListCompat
import app.bookdock.android.model.AppLanguage
import app.bookdock.android.ui.AppViewModel
import app.bookdock.android.ui.RootScreen

class MainActivity : AppCompatActivity() {
    private val viewModel: AppViewModel
        get() = (application as BookdockApplication).appViewModel
    private var appLanguage by mutableStateOf(AppLanguage.SYSTEM)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        setContent {
            RootScreen(
                viewModel = viewModel,
                appLanguage = appLanguage,
                onSetAppLanguage = ::changeAppLanguage,
            )
        }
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
        refreshAppLanguage()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshAppLanguage()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }

    private fun handleIncomingIntent(intent: Intent?) {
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
