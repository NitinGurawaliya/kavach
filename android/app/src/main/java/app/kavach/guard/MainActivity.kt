package app.kavach.guard

import android.app.LocaleManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kavach.guard.data.Prefs
import app.kavach.guard.ui.HomeScreen
import app.kavach.guard.ui.KavachTheme
import app.kavach.guard.ui.SettingsScreen
import app.kavach.guard.ui.SetupFlow

/** Launcher and dialer (ACTION_DIAL / tel: links). Shows setup until it is done. */
class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)
    private var dialNumber by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLanguage()
        dialNumber = numberFrom(intent)
        setContent {
            KavachTheme {
                val prefs = Prefs(this)
                var setupDone by androidx.compose.runtime.remember { mutableStateOf(prefs.setupDone) }
                var settings by androidx.compose.runtime.remember { mutableStateOf(false) }
                when {
                    !setupDone -> SetupFlow(resumeTick) { setupDone = true; applyLanguage() }
                    settings -> SettingsScreen(onClose = { settings = false }, onRedoSetup = { prefs.setupDone = false; settings = false; setupDone = false })
                    else -> HomeScreen(dialNumber) { settings = true }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        dialNumber = numberFrom(intent)
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    private fun numberFrom(i: Intent?): String = i?.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart.orEmpty()

    /** Parent's language (Hindi by default) for the whole app, via per-app locale (Android 13+). */
    private fun applyLanguage() {
        if (Build.VERSION.SDK_INT < 33) return
        val lang = Prefs(this).language
        val lm = getSystemService(LocaleManager::class.java)
        val want = LocaleList.forLanguageTags(if (lang == "en") "en" else "hi")
        if (lm.applicationLocales != want) lm.applicationLocales = want
    }
}
