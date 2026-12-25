package app.kavach.guard.telecom

import android.telecom.Call
import android.telecom.CallAudioState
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
)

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
            if (st == Call.STATE_ACTIVE && id !in connectedAt) connectedAt[id] = System.currentTimeMillis()
            CallUi(
                id = id,
                number = c.number(),
                name = c.number().takeIf { it.isNotEmpty() }?.let(nameLookup),
                state = st,
                incoming = c.isIncoming(),
                isConference = c.isConferenceCall(),
                isKavachLine = kavachLine.isNotEmpty() && app.kavach.guard.core.PhoneNumbers.sameLine(c.number(), kavachLine),
                connectedAt = connectedAt[id] ?: 0L,
            )
        }
    }

    fun setProtection(p: ProtectionUi) { _protection.value = p }
    fun updateProtection(f: (ProtectionUi) -> ProtectionUi) { _protection.value = f(_protection.value) }
    fun setAudio(a: CallAudioState?) { _audio.value = a }

    fun byId(id: String): Call? = calls.firstOrNull { CallIds.of(it) == id }

    fun forget(call: Call) {
        calls.remove(call)
        connectedAt.remove(CallIds.of(call))
        refresh()
    }
}
