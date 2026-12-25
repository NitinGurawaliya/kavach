package app.kavach.guard.telecom

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.TelecomManager
import app.kavach.guard.core.CallHandle
import app.kavach.guard.core.CallState
import app.kavach.guard.core.Cancellable
import app.kavach.guard.core.MergeHost
import app.kavach.guard.core.MergeStateMachine
import app.kavach.guard.core.ServerMessage
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs
import app.kavach.guard.data.ProtectedCalls
import app.kavach.guard.net.LiveLink
import app.kavach.guard.net.ServerApi
import app.kavach.guard.signals.SignalSampler
import app.kavach.guard.ui.CutActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One protected call: reports it to the server, gets the Kavach line on a second call (Kavach calls
 * this phone, so the parent needs no ISD or balance) and merges it (fail-safe),
 * samples on-device signals, keeps the live link open and obeys risk / cut messages.
 *
 * @param mergeTest the hidden "Merge test" screen: an outgoing call the owner placed on purpose.
 */
class ProtectionController(
    private val context: Context,
    val call: Call,
    private val mergeTest: Boolean = false,
) {
    private val prefs = Prefs(context)
    private val api = ServerApi(prefs)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var callId: String? = null
    private var link: LiveLink? = null
    private var sampler: SignalSampler? = null
    private var started = false
    var finished = false
        private set
    private var startedAt = 0L
    private var wasCut = false
    /** Calls merged / server receiving the sound: only both together mean Kavach is listening. */
    private var merged = false
    private var joined = false
    private var tonesStarted = false
    private val dialOut = prefs.dialOut
    val handle = TelecomCallHandle(call)
    val merge: MergeStateMachine = MergeStateMachine(object : MergeHost {
        override fun log(msg: String) = DebugLog.log(msg)
        override fun placeKavachCall() = if (dialOut) placeKavachLineCall() else requestKavachCall()
        override fun schedule(delayMs: Long, action: () -> Unit): Cancellable {
            val r = Runnable(action)
            main.postDelayed(r, delayMs)
            return object : Cancellable { override fun cancel() = main.removeCallbacks(r) }
        }
        override fun now(): Long = SystemClock.elapsedRealtime()
        override fun allCalls(): List<CallHandle> = CallRepo.calls.map { TelecomCallHandle(it) }
        override fun onMerged(conference: CallHandle?) {
            merged = true
            showIfListening()
            scope.launch(Dispatchers.IO) { api.note(callId, "merged", merge.lastMethod ?: "") }
        }
        override fun onFailed(reason: String) {
            CallRepo.updateProtection { it.copy(mode = "signals") }
            // Not on [scope]: finish() below cancels it.
            val id = callId
            CoroutineScope(Dispatchers.IO).launch { api.note(id, "merge_failed", reason) }
            main.post { endIfOver() }
        }
    }, dialTimeoutMs = if (dialOut) 25_000 else 50_000, settleMs = if (dialOut) 0 else 1_500)

    val awaitingKavachCall get() = merge.phase == MergeStateMachine.Phase.PLACING

    /** Kavach's call is connected and being joined, or already is. */
    val isJoining get() = merge.phase == MergeStateMachine.Phase.MERGING || merge.phase == MergeStateMachine.Phase.MERGED

    /** Called on every state change of the protected call. */
    fun onProtectedCallChanged() {
        val st = call.stateCompat()
        if (!started && st == Call.STATE_ACTIVE) begin()
        merge.onStateChanged()
        endIfOver()
    }

    /** The parent's call as it is now: joining can replace the original call object. */
    private fun currentCall(): Call = (merge.scam as? TelecomCallHandle)?.call ?: call

    private fun endIfOver() {
        if (finished || merge.phase == MergeStateMachine.Phase.MERGING) return // a call may be being replaced
        if (currentCall().stateCompat() == Call.STATE_DISCONNECTED || merge.conference?.state == CallState.DISCONNECTED) finish("call ended")
    }

    private fun begin() {
        started = true
        startedAt = System.currentTimeMillis()
        DebugLog.log("protect: ${if (mergeTest) "MERGE TEST" else "protected call"} answered ${handle.describe()}")
        // The Kavach line can only be merged on the SIM that has the call.
        val simOk = SimCards.isChosen(context, prefs.simId, call.details?.accountHandle)
        val canMerge = prefs.autoMerge && simOk && prefs.kavachLine.isNotEmpty()
        CallRepo.setProtection(ProtectionUi(active = true, mode = if (canMerge) "merging" else "signals"))
        CallService.start(context)

        scope.launch {
            callId = withContext(Dispatchers.IO) { api.startCall(call.number(), test = mergeTest) }
            DebugLog.log("protect: server callId=${callId ?: "(server unreachable)"}")
            link = LiveLink(prefs.wsUrl()) { msg -> main.post { onServerMessage(msg) } }.also { it.open() }
            // After calls/start, so the server can tell which call the Kavach line belongs to.
            if (canMerge) merge.start(handle)
        }

        sampler = SignalSampler(context, startedAt) { s -> scope.launch(Dispatchers.IO) { api.signal(callId, s) } }.also { it.start() }

        if (!canMerge) {
            val why = when {
                prefs.kavachLine.isEmpty() -> "impossible (no Kavach line number)"
                !simOk -> "skipped (call is on the other SIM)"
                else -> "switched off"
            }
            DebugLog.log("protect: auto-merge $why: signals-only mode")
        }
    }

    private fun requestKavachCall() {
        val id = callId
        if (id == null) {
            scope.launch { merge.kavachUnavailable("server unreachable") }
            return
        }
        scope.launch {
            // The network sometimes does not deliver a second call to a busy phone: ask again.
            for (attempt in 1..JOIN_ATTEMPTS) {
                if (!awaitingKavachCall) return@launch
                if (attempt > 1) DebugLog.log("protect: Kavach's call did not arrive, asking again ($attempt/$JOIN_ATTEMPTS)")
                val ok = withContext(Dispatchers.IO) { api.join(id) }
                if (!ok && attempt == 1) {
                    merge.kavachUnavailable("the server could not call this phone")
                    return@launch
                }
                delay(JOIN_WAIT_MS)
            }
        }
    }

    private fun showIfListening() {
        if (merged && joined) CallRepo.updateProtection { it.copy(mode = "listening") }
    }

    /**
     * Twilio trial accounts play a notice and wait for a key before connecting. Press one until the
     * server hears the call; on a paid account the server joins at once and this stops.
     */
    private fun pressKey(left: Int) {
        if (finished || joined || left == 0) return
        val k = (merge.kavach as? TelecomCallHandle)?.call
        if (k != null && k.stateCompat() == Call.STATE_ACTIVE) {
            DebugLog.log("protect: Kavach is not listening yet, pressing 1")
            k.playDtmfTone('1')
            main.postDelayed({ k.stopDtmfTone() }, 250)
        }
        main.postDelayed({ pressKey(left - 1) }, 2_500)
    }

    private fun placeKavachLineCall() {
        if (context.checkSelfPermission(android.Manifest.permission.CALL_PHONE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("CALL_PHONE permission not granted")
        }
        val tm = context.getSystemService(TelecomManager::class.java)
        val extras = Bundle()
        // Use the same SIM as the protected call, so the carrier can conference them.
        call.details?.accountHandle?.let { extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
        tm.placeCall(Uri.fromParts("tel", prefs.kavachLine, null), extras)
    }

    /** InCallService saw the Kavach line's call (incoming, or outgoing when dialling out). */
    fun onKavachCallAdded(kavach: Call) = merge.onKavachCallAdded(TelecomCallHandle(kavach))

    fun onAnyCallChanged() {
        merge.onStateChanged()
        endIfOver()
        val k = (merge.kavach as? TelecomCallHandle)?.call ?: return
        val st = k.stateCompat()
        if (!dialOut && !tonesStarted && st == Call.STATE_ACTIVE) {
            tonesStarted = true
            main.postDelayed({ pressKey(6) }, 700)
        }
        if (merged && !finished && st == Call.STATE_DISCONNECTED) {
            merged = false
            DebugLog.log("protect: the Kavach line left (time limit?), signals only from here")
            CallRepo.updateProtection { it.copy(mode = "signals") }
        }
    }

    private fun onServerMessage(m: ServerMessage) {
        if (finished) return
        when (m) {
            is ServerMessage.Risk -> CallRepo.updateProtection {
                it.copy(bannerLevel = m.level, risk = m.risk, reasonHi = m.reasonHi, reasonEn = m.reasonEn)
            }
            is ServerMessage.Cut -> cut(m)
            is ServerMessage.Joined -> {
                joined = true
                DebugLog.log("protect: the server hears the call")
                showIfListening()
            }
            else -> Unit
        }
    }

    private fun cut(m: ServerMessage.Cut) {
        DebugLog.log("protect: CUT from server: ${m.reasonEn}")
        if (mergeTest) {
            DebugLog.log("protect: merge test call, not cutting")
            return
        }
        wasCut = true
        // Hang up everything: the conference (if merged), the scam call and the Kavach line.
        val now = currentCall()
        (merge.conference as? TelecomCallHandle)?.call?.disconnect()
        now.parent?.disconnect()
        now.disconnect()
        hangUpKavachLine()
        val i = Intent(context, CutActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(CutActivity.EXTRA_REASON_HI, m.reasonHi)
            .putExtra(CutActivity.EXTRA_REASON_EN, m.reasonEn)
        context.startActivity(i)
        finish("cut by Kavach")
    }

    private fun hangUpKavachLine() {
        val line = prefs.kavachLine
        if (line.isEmpty()) return
        for (c in CallRepo.calls.toList()) {
            if (c !== call && c !== currentCall() && app.kavach.guard.core.PhoneNumbers.sameLine(c.number(), line) && c.stateCompat() != Call.STATE_DISCONNECTED) {
                DebugLog.log("protect: hanging up the Kavach line ${CallIds.of(c)}")
                c.disconnect()
            }
        }
    }

    fun finish(why: String) {
        if (finished) return
        finished = true
        DebugLog.log("protect: finished ($why)")
        if (started && !mergeTest) {
            val level = if (wasCut) "scam" else CallRepo.protection.value.bannerLevel ?: "safe"
            ProtectedCalls.add(context, ProtectedCalls.Result(call.number(), startedAt, level, wasCut))
        }
        merge.stop()
        // Never leave the parent on a conference with only the (silent) Kavach line.
        hangUpKavachLine()
        merge.conference?.let { conf ->
            // Some networks keep the empty conference open.
            main.postDelayed({ if (conf.state != CallState.DISCONNECTED && conf.childIds().isEmpty()) conf.disconnect() }, 3_000)
        }
        sampler?.stop()
        link?.close()
        val id = callId
        CoroutineScope(Dispatchers.IO).launch { if (started) api.endCall(id) }
        CallRepo.setProtection(ProtectionUi())
        scope.cancel()
    }

    private companion object {
        const val JOIN_ATTEMPTS = 3
        const val JOIN_WAIT_MS = 14_000L
    }
}
