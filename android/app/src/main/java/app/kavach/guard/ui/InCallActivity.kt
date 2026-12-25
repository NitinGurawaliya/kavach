package app.kavach.guard.ui

import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.VideoProfile
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kavach.guard.R
import app.kavach.guard.telecom.CallRepo
import app.kavach.guard.telecom.CallUi
import app.kavach.guard.telecom.Notifications
import app.kavach.guard.telecom.ProtectionUi
import kotlinx.coroutines.delay

/** Incoming and in-call screen. Big buttons, big text, works over the lock screen. */
class InCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = android.media.AudioManager.STREAM_VOICE_CALL // the volume keys change the call, not the ringtone
        setContent {
            KavachTheme {
                val calls by CallRepo.ui.collectAsState()
                val protection by CallRepo.protection.collectAsState()
                val audio by CallRepo.audio.collectAsState()
                LaunchedEffect(calls.isEmpty()) {
                    if (calls.isEmpty()) { delay(800); if (CallRepo.calls.isEmpty()) finish() }
                }
                InCallScreen(calls, protection, audio)
            }
        }
    }
}

@Composable
private fun InCallScreen(calls: List<CallUi>, protection: ProtectionUi, audio: CallAudioState?) {
    // The parent's call: hide the Kavach line and conference wrappers from them.
    val main = calls.firstOrNull { !it.isKavachLine && !it.isConference && it.state != Call.STATE_DISCONNECTED }
        ?: calls.firstOrNull { !it.isKavachLine } ?: return
    val ringing = main.state == Call.STATE_RINGING
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF1C1917)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(16.dp))
        Text(
            main.name ?: main.number.ifEmpty { stringResource(R.string.unknown_number) },
            color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
        if (main.name != null) Text(main.number, color = Color(0xFFD6D3D1), fontSize = 22.sp)
        val status = when (main.state) {
            Call.STATE_RINGING -> stringResource(R.string.incoming_call)
            Call.STATE_DIALING, Call.STATE_CONNECTING -> stringResource(R.string.calling)
            Call.STATE_HOLDING -> if (protection.active && protection.mode == "merging") stringResource(R.string.protect_merging) else stringResource(R.string.on_hold)
            else -> if (main.connectedAt > 0) timer(now - main.connectedAt) else ""
        }
        Text(status, color = Color(0xFFD6D3D1), fontSize = 26.sp)

        if (protection.active) ProtectionBadge(protection)
        protection.bannerLevel?.let { RiskBanner(it, protection) }

        Spacer(Modifier.weight(1f))
        if (ringing) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RoundButton("✖", stringResource(R.string.reject), DangerRed) { CallRepo.byId(main.id)?.reject(false, null) }
                RoundButton("📞", stringResource(R.string.answer), SafeGreen) {
                    CallRepo.byId(main.id)?.answer(VideoProfile.STATE_AUDIO_ONLY)
                }
            }
        } else {
            val svc = CallRepo.service
            val muted = audio?.isMuted == true
            val speaker = audio?.route == CallAudioState.ROUTE_SPEAKER
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RoundButton(if (muted) "🔇" else "🎙️", stringResource(if (muted) R.string.unmute else R.string.mute), Color(0xFF44403C)) {
                    svc?.setMuted(!muted)
                }
                RoundButton("🔊", stringResource(if (speaker) R.string.speaker_off else R.string.speaker), if (speaker) KavachOrange else Color(0xFF44403C)) {
                    svc?.setAudioRoute(if (speaker) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
                }
            }
            Spacer(Modifier.height(10.dp))
            RoundButton("📵", stringResource(R.string.end_call), DangerRed, big = true) {
                // End the parent's call; if merged, the conference holds both legs.
                val c = CallRepo.byId(main.id)
                (c?.parent ?: c)?.disconnect()
                CallRepo.calls.filter { CallRepo.ui.value.any { u -> u.isKavachLine && CallRepo.byId(u.id) === it } }.forEach { it.disconnect() }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

private fun timer(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

@Composable
private fun ProtectionBadge(p: ProtectionUi) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF14532D)).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.protecting_badge), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        val sub = when (p.mode) {
            "listening" -> R.string.protect_listening
            "merging" -> R.string.protect_merging
            else -> R.string.protect_signals
        }
        Text(stringResource(sub), color = Color(0xFFBBF7D0), fontSize = 17.sp)
    }
}

@Composable
private fun RiskBanner(level: String, p: ProtectionUi) {
    val scam = level == "scam"
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (scam) DangerRed else Color(0xFFF59E0B)).padding(16.dp),
    ) {
        Text(
            "⚠️ " + stringResource(if (scam) R.string.scam_title else R.string.caution_title),
            color = if (scam) Color.White else Color.Black, fontSize = 28.sp, fontWeight = FontWeight.Bold,
        )
        Text(p.reasonHi.ifEmpty { p.reasonEn }, color = if (scam) Color.White else Color.Black, fontSize = 22.sp)
    }
}

@Composable
private fun RoundButton(icon: String, label: String, color: Color, big: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(if (big) 104.dp else 88.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Text(icon, fontSize = if (big) 44.sp else 36.sp) }
        Text(label, color = Color.White, fontSize = 20.sp, modifier = Modifier.padding(top = 6.dp))
    }
}
