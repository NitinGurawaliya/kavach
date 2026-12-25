package app.kavach.guard

import android.app.LocaleManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.kavach.guard.data.Prefs
import app.kavach.guard.ui.DialRequest
import app.kavach.guard.ui.HomeScreen
import app.kavach.guard.ui.KavachTheme
import app.kavach.guard.ui.SettingsScreen
import app.kavach.guard.ui.SetupFlow

/** Launcher and dialer (ACTION_DIAL / tel: links). Shows setup until it is done. */
class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)
    private var dial by mutableStateOf(DialRequest())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyLanguage()
        if (savedInstanceState == null) dialFrom(intent)
        setContent {
            KavachTheme {
                val prefs = Prefs(this)
                var setupDone by remember { mutableStateOf(prefs.setupDone) }
                var redo by remember { mutableStateOf(false) }
                var settings by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(dial.seq) { if (dial.seq > 0) { settings = false; redo = false } }
                when {
                    // Protection stays on while setup is repeated, and Back leaves everything as it was.
                    !setupDone || redo -> {
                        BackHandler(redo) { redo = false }
                        SetupFlow(resumeTick) { setupDone = true; redo = false; settings = false; applyLanguage() }
                    }
                    settings -> SettingsScreen(resumeTick, onClose = { settings = false }, onRedoSetup = { redo = true }, onLanguage = { applyLanguage() })
                    else -> HomeScreen(dial, resumeTick) { settings = true }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        dialFrom(intent)
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    /** A tel: link, or "Add call", which opens the keypad empty. */
    private fun dialFrom(i: Intent?) {
        val number = i?.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
        if (number != null || i?.action == Intent.ACTION_DIAL) dial = DialRequest(dial.seq + 1, number.orEmpty())
    }

    /** Parent's language (Hindi by default) for the whole app, via per-app locale (Android 13+). */
    private fun applyLanguage() {
        if (Build.VERSION.SDK_INT < 33) return
        val lang = Prefs(this).language
        val lm = getSystemService(LocaleManager::class.java)
        val want = LocaleList.forLanguageTags(if (lang == "en") "en" else "hi")
        if (lm.applicationLocales != want) lm.applicationLocales = want
    }
}
