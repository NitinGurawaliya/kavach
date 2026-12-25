package app.kavach.guard.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.VideoProfile
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kavach.guard.MainActivity
import app.kavach.guard.R
import app.kavach.guard.core.CallTile
import app.kavach.guard.core.Dialer
import app.kavach.guard.data.Contacts
import app.kavach.guard.data.Prefs
import app.kavach.guard.telecom.CallRepo
import app.kavach.guard.telecom.CallUi
import app.kavach.guard.telecom.Notifications
import app.kavach.guard.telecom.ProtectionUi
import app.kavach.guard.telecom.SimCards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Incoming and in-call screen; works over the lock screen. */
class InCallActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) // white clock and icons: this screen is always dark
        volumeControlStream = android.media.AudioManager.STREAM_VOICE_CALL // the volume keys change the call, not the ringtone
        setContent {
            KavachTheme(dark = true) {
                val calls by CallRepo.ui.collectAsState()
                val protection by CallRepo.protection.collectAsState()
                val audio by CallRepo.audio.collectAsState()
                LaunchedEffect(calls.isEmpty()) {
                    if (calls.isEmpty()) { delay(1200); if (CallRepo.calls.isEmpty()) finish() }
                }
                ScreenOffAtEar(calls, audio)
                InCallScreen(calls, protection, audio)
            }
        }
    }

    /** A volume key stops the ringing, as on any phone. The call keeps coming in. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (Notifications.silence(this)) return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

/** Turn the screen off while the phone is held to the ear, so a cheek cannot press buttons. */
@SuppressLint("WakelockTimeout") // released when the call ends or the sound moves to the speaker
@Composable
private fun ScreenOffAtEar(calls: List<CallUi>, audio: CallAudioState?) {
    val ctx = LocalContext.current
    val talking = calls.any { it.state == Call.STATE_ACTIVE || it.state == Call.STATE_DIALING } && calls.none { it.state == Call.STATE_RINGING && !it.isKavachLine }
    val on = talking && audio?.route == CallAudioState.ROUTE_EARPIECE
    DisposableEffect(on) {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val lock = if (on && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "kavach:ear").also { it.acquire() }
        } else null
        onDispose { if (lock?.isHeld == true) lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
    }
}

/** Who a tile is, kept after the call object is gone so "Call ended" can still say it. */
private data class Who(val name: String?, val number: String, val connectedAt: Long)

@Composable
fun InCallScreen(calls: List<CallUi>, protection: ProtectionUi, audio: CallAudioState?) {
    val ctx = LocalContext.current
    val tiles = remember(calls) { Dialer.tiles(calls.map { it.view() }) }
    val main = tiles.firstOrNull()
    val other = tiles.getOrNull(1)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }

    val groupName = stringResource(R.string.conference_call)
    fun who(t: CallTile): Who {
        val people = calls.filter { it.id in t.members }
        val p = people.firstOrNull()
        return if (t.isGroup) Who(groupName, people.joinToString { it.name ?: pretty(it.number) }, people.minOf { it.connectedAt }) else Who(p?.name, p?.number.orEmpty(), p?.connectedAt ?: 0)
    }
    var last by remember { mutableStateOf<Who?>(null) }
    val shown = main?.let { who(it) } ?: last
    LaunchedEffect(shown) { if (main != null) last = shown }

    val scam = protection.bannerLevel == "scam"
    val top = if (scam) Color(0xFF6B1210) else if (protection.active) Color(0xFF0B3B33) else Color(0xFF1E2A2E)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, Color(0xFF0E1312))))) {
        if (shown == null) return@Box
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (main != null && other != null) OtherCall(other, who(other), main.ringing, protection.mode == "merging")
            Spacer(Modifier.height(if (other == null) 28.dp else 14.dp))

            val state = calls.firstOrNull { it.id == main?.id || it.id == main?.members?.firstOrNull() }?.state
            val status = when {
                main == null -> stringResource(R.string.call_ended)
                main.ringing -> stringResource(R.string.incoming_call)
                state == Call.STATE_DIALING || state == Call.STATE_CONNECTING || state == Call.STATE_NEW || state == Call.STATE_SELECT_PHONE_ACCOUNT -> stringResource(R.string.calling)
                main.holding && protection.active && protection.mode == "merging" -> stringResource(R.string.protect_merging)
                main.holding -> stringResource(R.string.on_hold)
                shown.connectedAt > 0 -> Dialer.duration((now - shown.connectedAt) / 1000)
                else -> ""
            }
            Text(status, style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.8f))
            Text(
                shown.name ?: if (shown.number.isEmpty()) stringResource(R.string.unknown_number) else pretty(shown.number),
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineLarge, color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (shown.name != null) Text(if (main?.isGroup == true) shown.number else pretty(shown.number), color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            else if (shown.number.isNotEmpty()) Text(stringResource(R.string.not_in_contacts), color = Color(0xFFFFD27A))

            if (protection.active) ProtectionPill(protection)
            protection.bannerLevel?.takeIf { it != "safe" }?.let { RiskBanner(it, protection) }

            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (protection.bannerLevel == null || protection.bannerLevel == "safe") {
                    val photo by produceState<String?>(null, shown.number) { value = withContext(Dispatchers.IO) { Contacts.photoFor(ctx, shown.number) } }
                    if (!keypadOpen.value) Avatar(shown.name, shown.number, photo, 128.dp)
                }
            }
            when {
                main == null -> Unit
                main.ringing -> IncomingButtons(main, other, calls.firstOrNull { it.id == main.id }, shown)
                else -> Controls(main, other, protection, audio, state)
            }
        }
    }
    calls.firstOrNull { it.needsSim }?.let { SimPicker(it) }
}

/** The keypad replaces the picture while it is open. */
private val keypadOpen = mutableStateOf(false)

/** The second call: on hold, or the one being talked on while another rings. */
@Composable
private fun OtherCall(t: CallTile, who: Who, ringing: Boolean, busy: Boolean) {
    Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = RoundedCornerShape(18.dp), color = Color.White.copy(alpha = 0.12f), contentColor = Color.White) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Ico(if (t.holding) R.drawable.ic_pause else R.drawable.ic_ear)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(who.name ?: pretty(who.number), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(if (t.holding) R.string.on_hold else R.string.current_call), style = MaterialTheme.typography.bodySmall)
            }
            if (!ringing && t.holding) TextButton({ CallRepo.setHold(t, false) }, enabled = !busy) { Text(stringResource(R.string.swap), color = Color.White) }
        }
    }
}

@Composable
private fun ProtectionPill(p: ProtectionUi) {
    val text = when (p.mode) {
        "listening" -> R.string.protect_listening
        "merging" -> R.string.protect_merging
        else -> R.string.protect_signals
    }
    Row(
        Modifier.padding(top = 14.dp).clip(CircleShape).background(Color(0xFF00695C)).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ico(R.drawable.ic_shield, null, Modifier.size(20.dp), Color.White)
        Text(stringResource(text), Modifier.padding(start = 9.dp), color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun RiskBanner(level: String, p: ProtectionUi) {
    val scam = level == "scam"
    val ink = if (scam) Color.White else Color(0xFF2B1D00)
    val hindi = Prefs(LocalContext.current).language != "en"
    Column(Modifier.fillMaxWidth().padding(top = 16.dp).clip(RoundedCornerShape(22.dp)).background(if (scam) DangerRed else CautionAmber).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ico(R.drawable.ic_warning, null, Modifier.size(32.dp), ink)
            Text(stringResource(if (scam) R.string.scam_title else R.string.caution_title), Modifier.padding(start = 12.dp), color = ink, style = MaterialTheme.typography.headlineMedium)
        }
        val reason = if (hindi) p.reasonHi.ifEmpty { p.reasonEn } else p.reasonEn.ifEmpty { p.reasonHi }
        if (reason.isNotEmpty()) Text(reason, Modifier.padding(top = 10.dp), color = ink, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun IncomingButtons(main: CallTile, other: CallTile?, call: CallUi?, who: Who) {
    val ctx = LocalContext.current
    var replies by remember { mutableStateOf(false) }
    if (who.name == null && Prefs(ctx).protectionReady) {
        Text(stringResource(R.string.will_protect), Modifier.padding(bottom = 22.dp), color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center)
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 34.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
        RoundButton(R.drawable.ic_call_end, stringResource(R.string.reject), DangerRed, 78.dp) { CallRepo.byId(main.id)?.reject(false, null) }
        if (call?.canReplyByText == true && who.number.isNotEmpty()) RoundButton(R.drawable.ic_message, stringResource(R.string.message), Color.White.copy(alpha = 0.18f), 62.dp) { replies = true }
        RoundButton(R.drawable.ic_call, stringResource(if (other != null) R.string.answer_hold else R.string.answer), SafeGreen, 78.dp) {
            CallRepo.byId(main.id)?.answer(VideoProfile.STATE_AUDIO_ONLY)
        }
    }
    if (replies) {
        AlertDialog(
            onDismissRequest = { replies = false },
            title = { Text(stringResource(R.string.reply_title)) },
            text = {
                Column {
                    for (id in listOf(R.string.reply_1, R.string.reply_2, R.string.reply_3)) {
                        val text = stringResource(id)
                        Text(text, Modifier.fillMaxWidth().clickable { replies = false; CallRepo.byId(main.id)?.reject(true, text) }.padding(vertical = 13.dp))
                    }
                    Text(stringResource(R.string.reply_own), Modifier.fillMaxWidth().clickable {
                        replies = false
                        CallRepo.byId(main.id)?.reject(false, null)
                        openMessage(ctx, who.number)
                    }.padding(vertical = 13.dp), color = MaterialTheme.colorScheme.primary)
                }
            },
            confirmButton = { TextButton({ replies = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Controls(main: CallTile, other: CallTile?, protection: ProtectionUi, audio: CallAudioState?, state: Int?) {
    val ctx = LocalContext.current
    val svc = CallRepo.service
    val tone = rememberDialTone()
    val connected = state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING
    val merging = protection.active && protection.mode == "merging" // Kavach is using hold and join right now
    var digits by remember(main.id) { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { keypadOpen.value = false } }

    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(30.dp), color = Color.White.copy(alpha = 0.08f), contentColor = Color.White) {
        if (keypadOpen.value) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(digits.ifEmpty { " " }, fontSize = 26.sp, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                KeyGrid({ k ->
                    digits += k
                    tone(k)
                    CallRepo.byId(main.members[0])?.let { c -> c.playDtmfTone(k); android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ c.stopDtmfTone() }, 200) }
                })
                TextButton({ keypadOpen.value = false }) { Text(stringResource(R.string.hide_keypad), color = Color.White) }
            }
        } else {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val muted = audio?.isMuted == true
                    Toggle(R.drawable.ic_mic_off, stringResource(R.string.mute), muted) { svc?.setMuted(!muted) }
                    Toggle(R.drawable.ic_dialpad, stringResource(R.string.tab_keypad), false, enabled = connected) { keypadOpen.value = true }
                    AudioButton(audio)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Toggle(R.drawable.ic_add_call, stringResource(R.string.add_call), false, enabled = connected && !merging && other == null) {
                        ctx.startActivity(Intent(Intent.ACTION_DIAL).setClass(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    Toggle(R.drawable.ic_pause, stringResource(R.string.hold), main.holding, enabled = connected && !merging) { CallRepo.setHold(main, !main.holding) }
                    if (other != null) Toggle(R.drawable.ic_merge, stringResource(R.string.merge), false, enabled = connected && !merging) { CallRepo.merge(main, other) }
                    else Toggle(R.drawable.ic_contacts, stringResource(R.string.tab_contacts), false, enabled = true) {
                        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(22.dp))
    RoundButton(R.drawable.ic_call_end, stringResource(R.string.end_call), DangerRed, 74.dp, width = 116.dp) { CallRepo.hangUp(main) }
    Spacer(Modifier.height(16.dp))
}

/** Speaker on/off; with a Bluetooth headset connected, a list to choose from. */
@Suppress("DEPRECATION") // CallEndpoint needs Android 14; these work on every version
@Composable
private fun AudioButton(audio: CallAudioState?) {
    var menu by remember { mutableStateOf(false) }
    val route = audio?.route ?: CallAudioState.ROUTE_EARPIECE
    val bluetooth = (audio?.supportedRouteMask ?: 0) and CallAudioState.ROUTE_BLUETOOTH != 0
    fun go(r: Int) { menu = false; CallRepo.service?.setAudioRoute(r) }
    Box {
        Toggle(
            when (route) {
                CallAudioState.ROUTE_BLUETOOTH -> R.drawable.ic_bluetooth
                CallAudioState.ROUTE_WIRED_HEADSET -> R.drawable.ic_headset
                else -> R.drawable.ic_volume
            },
            stringResource(if (route == CallAudioState.ROUTE_BLUETOOTH) R.string.bluetooth else R.string.speaker),
            route == CallAudioState.ROUTE_SPEAKER || route == CallAudioState.ROUTE_BLUETOOTH,
        ) {
            if (bluetooth) menu = true
            else go(if (route == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.phone_earpiece)) }, { go(CallAudioState.ROUTE_WIRED_OR_EARPIECE) }, leadingIcon = { Ico(R.drawable.ic_ear) })
            DropdownMenuItem({ Text(stringResource(R.string.speaker)) }, { go(CallAudioState.ROUTE_SPEAKER) }, leadingIcon = { Ico(R.drawable.ic_volume) })
            DropdownMenuItem({ Text(stringResource(R.string.bluetooth)) }, { go(CallAudioState.ROUTE_BLUETOOTH) }, leadingIcon = { Ico(R.drawable.ic_bluetooth) })
        }
    }
}

@Composable
private fun Toggle(icon: Int, label: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.width(96.dp).alpha(if (enabled) 1f else 0.38f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(62.dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = 0.14f)).clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Ico(icon, label, Modifier.size(28.dp), if (on) Color(0xFF17201E) else Color.White) }
        Text(label, Modifier.padding(top = 7.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RoundButton(icon: Int, label: String, color: Color, height: Dp, width: Dp = height, onClick: () -> Unit) {
    Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.width(width).height(height).clip(CircleShape).background(color).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
            Ico(icon, label, Modifier.size(34.dp), Color.White)
        }
        Text(label, Modifier.padding(top = 8.dp), color = Color.White, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}

/** Two SIMs and no default for calls: Android asks the phone app which one to use. */
@Composable
private fun SimPicker(call: CallUi) {
    val ctx = LocalContext.current
    val sims = remember { SimCards.list(ctx) }
    AlertDialog(
        onDismissRequest = { CallRepo.byId(call.id)?.disconnect() },
        title = { Text(stringResource(R.string.choose_sim)) },
        text = {
            Column {
                for (s in sims) {
                    Row(
                        Modifier.fillMaxWidth().clickable { SimCards.handle(ctx, s.id)?.let { CallRepo.byId(call.id)?.phoneAccountSelected(it, false) } }.padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ico(R.drawable.ic_sim)
                        Text(s.label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton({ CallRepo.byId(call.id)?.disconnect() }) { Text(stringResource(R.string.cancel)) } },
    )
}
