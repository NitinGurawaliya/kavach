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
import app.kavach.guard.core.Cancellable
import app.kavach.guard.core.MergeHost
import app.kavach.guard.core.MergeStateMachine
import app.kavach.guard.core.ServerMessage
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs
import app.kavach.guard.net.LiveLink
import app.kavach.guard.net.ServerApi
import app.kavach.guard.signals.SignalSampler
import app.kavach.guard.ui.CutActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One protected call: reports it to the server, merges the Kavach line (fail-safe),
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
    private var finished = false
    val handle = TelecomCallHandle(call)
    val merge: MergeStateMachine = MergeStateMachine(object : MergeHost {
        override fun log(msg: String) = DebugLog.log(msg)
        override fun placeKavachCall() = placeKavachLineCall()
        override fun schedule(delayMs: Long, action: () -> Unit): Cancellable {
            val r = Runnable(action)
            main.postDelayed(r, delayMs)
            return object : Cancellable { override fun cancel() = main.removeCallbacks(r) }
        }
        override fun now(): Long = SystemClock.elapsedRealtime()
        override fun allCalls(): List<CallHandle> = CallRepo.calls.map { TelecomCallHandle(it) }
        override fun onMerged(conference: CallHandle?) {
            CallRepo.updateProtection { it.copy(mode = "listening") }
            scope.launch(Dispatchers.IO) { api.note(callId, "merged", merge.lastMethod ?: "") }
        }
        override fun onFailed(reason: String) {
            CallRepo.updateProtection { it.copy(mode = "signals") }
            scope.launch(Dispatchers.IO) { api.note(callId, "merge_failed", reason) }
        }
    })

    val awaitingKavachCall get() = merge.phase == MergeStateMachine.Phase.PLACING

    /** Called on every state change of the protected call. */
    fun onProtectedCallChanged() {
        val st = call.stateCompat()
        if (!started && st == Call.STATE_ACTIVE) begin()
        if (st == Call.STATE_DISCONNECTED) finish("call ended")
        merge.onStateChanged()
    }

    private fun begin() {
        started = true
        val startedAt = System.currentTimeMillis()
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
        }

        sampler = SignalSampler(context, startedAt) { s -> scope.launch(Dispatchers.IO) { api.signal(callId, s) } }.also { it.start() }

        if (canMerge) {
            // Give the server ~1 s to record calls/start before the Twilio leg arrives (pairing).
            main.postDelayed({ if (!finished) merge.start(handle) }, 800)
        } else {
            val why = when {
                prefs.kavachLine.isEmpty() -> "impossible (no Kavach line number)"
                !simOk -> "skipped (call is on the other SIM)"
                else -> "switched off"
            }
            DebugLog.log("protect: auto-merge $why: signals-only mode")
        }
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

    /** InCallService saw a new outgoing call to the Kavach line. */
    fun onKavachCallAdded(kavach: Call) = merge.onKavachCallAdded(TelecomCallHandle(kavach))

    fun onAnyCallChanged() = merge.onStateChanged()

    private fun onServerMessage(m: ServerMessage) {
        if (finished) return
        when (m) {
            is ServerMessage.Risk -> CallRepo.updateProtection {
                it.copy(bannerLevel = m.level, risk = m.risk, reasonHi = m.reasonHi, reasonEn = m.reasonEn)
            }
            is ServerMessage.Cut -> cut(m)
            else -> Unit
        }
    }

    private fun cut(m: ServerMessage.Cut) {
        DebugLog.log("protect: CUT from server: ${m.reasonEn}")
        if (mergeTest) {
            DebugLog.log("protect: merge test call, not cutting")
            return
        }
        // Hang up everything: the conference (if merged), the scam call and the Kavach line.
        call.parent?.disconnect()
        call.disconnect()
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
            if (c !== call && app.kavach.guard.core.PhoneNumbers.same(c.number(), line) && c.stateCompat() != Call.STATE_DISCONNECTED) {
                DebugLog.log("protect: hanging up the Kavach line ${CallIds.of(c)}")
                c.disconnect()
            }
        }
    }

    fun finish(why: String) {
        if (finished) return
        finished = true
        DebugLog.log("protect: finished ($why)")
        merge.stop()
        // Never leave the parent on a conference with only the (silent) Kavach line.
        hangUpKavachLine()
        sampler?.stop()
        link?.close()
        val id = callId
        CoroutineScope(Dispatchers.IO).launch { if (started) api.endCall(id) }
        CallRepo.setProtection(ProtectionUi())
        scope.cancel()
    }
}
