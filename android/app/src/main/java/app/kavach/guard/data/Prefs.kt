package app.kavach.guard.data

import android.content.Context
import android.content.SharedPreferences
import app.kavach.guard.BuildConfig

/** Settings saved on the parent's phone (app-private SharedPreferences; see DECISIONS.md). */
class Prefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("kavach", Context.MODE_PRIVATE)

    var childName by str("childName", "")
    var childWhatsapp by str("childWhatsapp", "")
    var parentName by str("parentName", "")
    var parentPhone by str("parentPhone", "")
    /** The SIM Kavach protects (SimCards id). Empty: any SIM. */
    var simId by str("simId", "")
    var language by str("language", "hi")
    var serverUrl by str("serverUrl", BuildConfig.SERVER_URL)
    var consentAt by str("consentAt", "")
    var familyId by str("familyId", "")
    var deviceToken by str("deviceToken", "")
    var kavachLine by str("kavachLine", "")
    var dashboardUrl by str("dashboardUrl", "")
    var pin by str("pin", "")
    var setupDone by bool("setupDone", false)
    /** Master switch for auto-merge (signals keep working when off). */
    var autoMerge by bool("autoMerge", true)
    /** Dial the Kavach line from this phone (needs ISD) instead of Kavach calling this phone. */
    var dialOut by bool("dialOut", false)

    val registered get() = deviceToken.isNotEmpty() && familyId.isNotEmpty()
    val protectionReady get() = setupDone && consentAt.isNotEmpty() && registered

    fun wsUrl(): String = serverUrl.trimEnd('/').replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/app?token=$deviceToken"

    private fun str(key: String, def: String) = object : kotlin.properties.ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = p.getString(key, def) ?: def
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: String) { p.edit().putString(key, value).apply() }
    }

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = p.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) { p.edit().putBoolean(key, value).apply() }
    }
}
