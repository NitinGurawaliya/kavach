package app.kavach.guard.telecom

import android.media.AudioManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import android.telephony.TelephonyManager
import app.kavach.guard.core.PhoneNumbers
import app.kavach.guard.core.Protection
import app.kavach.guard.data.Contacts
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs

/**
 * Kavach is the default phone app, so Telecom binds this service for every call.
 * Docs: https://developer.android.com/reference/android/telecom/InCallService
 */
class KavachInCallService : InCallService() {
    private val controllers = HashMap<Call, ProtectionController>()

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            DebugLog.log("call ${CallIds.of(call)} -> ${stateName(state)}")
            changed(call)
            if (state == Call.STATE_ACTIVE) logAudio()
        }
        override fun onDetailsChanged(call: Call, details: Call.Details) = changed(call, log = false)
        override fun onChildrenChanged(call: Call, children: MutableList<Call>) {
            DebugLog.log("call ${CallIds.of(call)} children=${children.map { CallIds.of(it) }}")
            changed(call)
        }
        override fun onParentChanged(call: Call, parent: Call?) {
            DebugLog.log("call ${CallIds.of(call)} parent=${parent?.let { CallIds.of(it) }}")
            changed(call)
        }
        override fun onConferenceableCallsChanged(call: Call, conferenceableCalls: MutableList<Call>) {
            DebugLog.log("call ${CallIds.of(call)} conferenceable=${conferenceableCalls.map { CallIds.of(it) }}")
            changed(call)
        }
    }

    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        CallRepo.service = this
        val prefs = Prefs(this)
        CallRepo.kavachLine = prefs.kavachLine
        val names = HashMap<String, String?>() // asked on every change of a call
        CallRepo.nameLookup = { n -> names.getOrPut(n) { Contacts.nameFor(this, n) } }
    }

    override fun onDestroy() {
        if (CallRepo.service === this) CallRepo.service = null
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallRepo.calls += call
        call.registerCallback(callback)
        val h = TelecomCallHandle(call)
        DebugLog.log("call added ${h.describe()} conference=${call.isConferenceCall()}")
        CallRepo.refresh()

        val handled = try {
            isJoinedLeg(call) || handleKavachCall(call) || run { handleProtection(call); false }
        } catch (e: Exception) {
            // Protection must never break the phone call itself.
            DebugLog.log("protect: error ${e.javaClass.simpleName} ${e.message}")
            false
        }

        if (handled) {
            // The parent never sees Kavach's own call ring. A second call they place themselves is shown.
            if (!call.isIncoming()) Notifications.openInCall(this)
        }
        else if (call.stateCompat() == Call.STATE_RINGING) Notifications.showIncoming(this, call)
        else Notifications.openInCall(this)
        CallService.start(this)
    }

    /**
     * Joining two calls on VoLTE adds new call objects for the same people. They never ring; they are
     * not new calls to protect, answer or refuse.
     */
    private fun isJoinedLeg(call: Call): Boolean {
        val merging = controllers.values.any { !it.finished && it.isJoining }
        if (!merging || call.stateCompat() == Call.STATE_RINGING) return false
        DebugLog.log("protect: ${CallIds.of(call)} belongs to the joined call")
        return true
    }

    /** Kavach calling this phone to listen: answer it for the call that is waiting, else refuse it. */
    private fun handleKavachCall(call: Call): Boolean {
        val line = Prefs(this).kavachLine
        if (!call.isIncoming() || line.isEmpty() || !PhoneNumbers.sameLine(call.number(), line)) return false
        val waiting = controllers.values.firstOrNull { it.awaitingKavachCall }
        if (waiting == null) {
            DebugLog.log("protect: the Kavach line called but no protected call is waiting: refused")
            call.reject(false, null)
            return true
        }
        waiting.onKavachCallAdded(call)
        DebugLog.log("protect: answering the Kavach line")
        call.answer(VideoProfile.STATE_AUDIO_ONLY)
        return true
    }

    private fun handleProtection(call: Call) {
        val prefs = Prefs(this)
        val number = call.number()
        // Our own outgoing call to the Kavach line: hand it to the controller waiting for it.
        if (!call.isIncoming() && prefs.kavachLine.isNotEmpty() && PhoneNumbers.same(number, prefs.kavachLine)) {
            val waiting = controllers.values.firstOrNull { it.awaitingKavachCall }
            if (waiting != null) waiting.onKavachCallAdded(call)
            else DebugLog.log("protect: call to the Kavach line with no protected call (test call?)")
            return
        }
        // Hidden "Merge test" screen: an outgoing call the owner placed on purpose.
        if (!call.isIncoming() && MergeTest.pendingNumber?.let { PhoneNumbers.same(it, number) } == true) {
            MergeTest.pendingNumber = null
            DebugLog.log("protect: merge test call to ${number.takeLast(4)}")
            controllers[call] = ProtectionController(this, call, mergeTest = true).also { it.onProtectedCallChanged() }
            return
        }
        if (call.isConferenceCall()) return
        val emergency = try {
            getSystemService(TelephonyManager::class.java).isEmergencyNumber(number)
        } catch (_: Exception) { false }
        val decision = Protection.decide(
            incoming = call.isIncoming(),
            number = number,
            contacts = Contacts.numberSet(this),
            isEmergency = emergency,
            kavachLine = prefs.kavachLine,
            setupDone = prefs.protectionReady,
        )
        if (call.isIncoming() && controllers.values.any { it.awaitingKavachCall }) {
            // Would explain a missing merge: the carrier changed the Kavach line's caller ID.
            DebugLog.log("protect: another call (*${number.takeLast(4)}) rang while waiting for the Kavach line")
        }
        DebugLog.log("protect: decision ${decision.name} (${decision.reason})")
        if (decision == Protection.Decision.PROTECT) {
            controllers[call] = ProtectionController(this, call).also { it.onProtectedCallChanged() }
        }
    }

    private fun changed(call: Call, log: Boolean = true) {
        CallRepo.refresh()
        controllers[call]?.onProtectedCallChanged()
        controllers.values.forEach { it.onAnyCallChanged() }
        val st = call.stateCompat()
        if (st == Call.STATE_ACTIVE || st == Call.STATE_DIALING) Notifications.cancelIncoming(this)
        CallService.update(this)
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        call.unregisterCallback(callback)
        DebugLog.log("call removed ${CallIds.of(call)}")
        CallRepo.forget(call)
        controllers.values.forEach { it.onAnyCallChanged() } // ends the ones whose call is over
        if (CallRepo.calls.isEmpty()) controllers.values.forEach { it.finish("no calls left") }
        controllers.values.removeAll { it.finished }
        if (CallRepo.calls.isEmpty()) {
            Notifications.cancelIncoming(this)
            CallService.stop(this)
        }
    }

    /** For "I cannot hear them": where the sound goes, and how loud. */
    private fun logAudio() {
        val a = CallRepo.audio.value ?: return
        val am = getSystemService(AudioManager::class.java)
        val vol = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
        DebugLog.log("audio: ${CallAudioState.audioRouteToString(a.route)} muted=${a.isMuted} call volume $vol/$max")
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        CallRepo.setAudio(audioState)
        logAudio()
    }
}

/** Hidden merge-test screen sets this before dialling. */
object MergeTest {
    @Volatile var pendingNumber: String? = null
}
