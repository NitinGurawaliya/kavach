package app.kavach.guard.ui

import android.content.Intent
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.kavach.guard.telecom.CallUi
import app.kavach.guard.telecom.ProtectionUi

/** Shows the in-call screen with made-up calls, for screenshots: am start -n .../.ui.GalleryActivity -e state scam */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        val state = intent.getStringExtra("state")
        if (state == "cut") { startActivity(Intent(this, CutActivity::class.java)); finish(); return }
        val caller = CallUi("c1", "+917000012345", null, Call.STATE_ACTIVE, true, false, false, System.currentTimeMillis() - 42_000)
        val friend = CallUi("c2", "+919800000001", "Asha Sharma", Call.STATE_HOLDING, false, false, false, System.currentTimeMillis() - 90_000)
        val protection = when (state) {
            "scam" -> ProtectionUi(true, "listening", "scam", 85, "यह कॉल धोखा लग रही है। OTP या पैसे मत दीजिए।", "The caller asked for a bank OTP. Do not share it.")
            "caution" -> ProtectionUi(true, "listening", "caution", 45, "सावधान रहिए। अभी कोई जानकारी मत दीजिए।", "The caller says your account will be blocked.")
            "listening" -> ProtectionUi(true, "listening")
            else -> ProtectionUi()
        }
        val calls = when (state) {
            "two" -> listOf(caller, friend)
            "waiting" -> listOf(caller, friend.copy(state = Call.STATE_RINGING, connectedAt = 0))
            else -> listOf(caller)
        }
        setContent {
            KavachTheme(dark = true) { InCallScreen(calls, protection, CallAudioState(false, CallAudioState.ROUTE_SPEAKER, CallAudioState.ROUTE_WIRED_OR_EARPIECE or CallAudioState.ROUTE_SPEAKER)) }
        }
    }
}
