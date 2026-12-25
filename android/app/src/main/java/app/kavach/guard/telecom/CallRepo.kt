package app.kavach.guard.telecom

import android.telecom.Call
import android.telecom.CallAudioState
import app.kavach.guard.core.CallTile
import app.kavach.guard.core.CallView
import app.kavach.guard.core.Dialer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the in-call screen shows. */
data class CallUi(
    val id: String,
    val number: String,
    val name: String?,
    val state: Int,
    val incoming: Boolean,
    val isConference: Boolean,
    val isKavachLine: Boolean,
    val connectedAt: Long,
    val parentId: String? = null,
    /** Android waits for the parent to choose a SIM. */
    val needsSim: Boolean = false,
    val canReplyByText: Boolean = false,
) {
    fun view() = CallView(id, number, state == Call.STATE_RINGING, state == Call.STATE_HOLDING, state == Call.STATE_DISCONNECTED, isConference, isKavachLine, parentId)
}

data class ProtectionUi(
    val active: Boolean = false,
    /** "merging", "listening" (merged), "signals" (merge failed / off) */
    val mode: String = "",
    val bannerLevel: String? = null,
    val risk: Int = 0,
    val reasonHi: String = "",
    val reasonEn: String = "",
)

/** Live calls known to Telecom, as observable state for the UI. Main thread only. */
object CallRepo {
    val calls = mutableListOf<Call>()
    private val _ui = MutableStateFlow<List<CallUi>>(emptyList())
    val ui: StateFlow<List<CallUi>> = _ui
    private val _protection = MutableStateFlow(ProtectionUi())
    val protection: StateFlow<ProtectionUi> = _protection
    private val _audio = MutableStateFlow<CallAudioState?>(null)
    val audio: StateFlow<CallAudioState?> = _audio

    var service: KavachInCallService? = null
    var kavachLine: String = ""
    var nameLookup: (String) -> String? = { null }
    private val connectedAt = HashMap<String, Long>()

    fun refresh() {
        _ui.value = calls.map { c ->
            val id = CallIds.of(c)
            val st = c.stateCompat()
            if (st == Call.STATE_ACTIVE && id !in connectedAt) {
                // Joining Kavach replaces the call object: keep counting from when the parent answered.
                val before = calls.filter { it !== c && it.number().isNotEmpty() && Dialer.sameNumber(it.number(), c.number()) }.mapNotNull { connectedAt[CallIds.of(it)] }.minOrNull()
                connectedAt[id] = before ?: System.currentTimeMillis()
            }
            CallUi(
                id = id,
                number = c.number(),
                name = c.number().takeIf { it.isNotEmpty() }?.let(nameLookup),
                state = st,
                incoming = c.isIncoming(),
                isConference = c.isConferenceCall(),
                isKavachLine = kavachLine.isNotEmpty() && app.kavach.guard.core.PhoneNumbers.sameLine(c.number(), kavachLine),
                connectedAt = connectedAt[id] ?: 0L,
                parentId = c.parent?.let { CallIds.of(it) },
                needsSim = st == Call.STATE_SELECT_PHONE_ACCOUNT,
                canReplyByText = c.details?.can(Call.Details.CAPABILITY_RESPOND_VIA_TEXT) == true,
            )
        }
    }

    fun setProtection(p: ProtectionUi) { _protection.value = p }
    fun updateProtection(f: (ProtectionUi) -> ProtectionUi) { _protection.value = f(_protection.value) }
    fun setAudio(a: CallAudioState?) { _audio.value = a }

    fun byId(id: String): Call? = calls.firstOrNull { CallIds.of(it) == id }

    /** The calls as the parent should see them. */
    fun tiles(): List<CallTile> = Dialer.tiles(_ui.value.map { it.view() })

    /** End one tile: the person, plus the conference and Kavach's line that go with them. */
    fun hangUp(tile: CallTile) {
        val call = byId(tile.id) ?: return
        (call.parent ?: call).disconnect()
        call.disconnect()
        // Kavach's line belongs to the protected call; the parent never sees it, so never leave it open alone.
        if (tiles().all { it.id == tile.id }) _ui.value.filter { it.isKavachLine }.forEach { byId(it.id)?.disconnect() }
    }

    /** Hold acts on the whole conference when the call is in one. */
    fun setHold(tile: CallTile, hold: Boolean) {
        val c = byId(tile.id)?.let { it.parent ?: it } ?: return
        if (hold) c.hold() else c.unhold()
    }

    /** Join the parent's own two calls. */
    fun merge(a: CallTile, b: CallTile) {
        val x = byId(a.id)?.let { it.parent ?: it } ?: return
        val y = byId(b.id)?.let { it.parent ?: it } ?: return
        when {
            x.conferenceableCalls.contains(y) -> x.conference(y)
            y.conferenceableCalls.contains(x) -> y.conference(x)
            x.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true -> x.mergeConference()
            else -> x.conference(y)
        }
    }

    fun forget(call: Call) {
        calls.remove(call)
        connectedAt.remove(CallIds.of(call))
        refresh()
    }
}
