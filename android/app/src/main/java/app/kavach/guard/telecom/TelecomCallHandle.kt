package app.kavach.guard.telecom

import android.os.Build
import android.telecom.Call
import app.kavach.guard.core.CallHandle
import app.kavach.guard.core.CallState
import java.util.WeakHashMap

/** Stable short ids for android.telecom.Call objects (Telecom gives no public id). */
object CallIds {
    private val ids = WeakHashMap<Call, String>()
    private var next = 1
    @Synchronized fun of(call: Call): String = ids.getOrPut(call) { "c${next++}" }
}

@Suppress("DEPRECATION")
fun Call.stateCompat(): Int = if (Build.VERSION.SDK_INT >= 31) details.state else state

fun Call.number(): String = details?.handle?.schemeSpecificPart.orEmpty()

fun Call.isIncoming(): Boolean = details?.callDirection == Call.Details.DIRECTION_INCOMING

fun Call.isConferenceCall(): Boolean = details?.hasProperty(Call.Details.PROPERTY_CONFERENCE) == true

fun mapState(s: Int): CallState = when (s) {
    Call.STATE_NEW -> CallState.NEW
    Call.STATE_CONNECTING, Call.STATE_SELECT_PHONE_ACCOUNT, Call.STATE_PULLING_CALL -> CallState.CONNECTING
    Call.STATE_DIALING -> CallState.DIALING
    Call.STATE_RINGING -> CallState.RINGING
    Call.STATE_ACTIVE -> CallState.ACTIVE
    Call.STATE_HOLDING -> CallState.HOLDING
    Call.STATE_DISCONNECTING -> CallState.DISCONNECTING
    Call.STATE_DISCONNECTED -> CallState.DISCONNECTED
    else -> CallState.OTHER
}

fun stateName(s: Int): String = mapState(s).name

/** Adapter so the pure-Kotlin MergeStateMachine can drive a real Telecom call. */
class TelecomCallHandle(val call: Call) : CallHandle {
    override val id: String get() = CallIds.of(call)
    override val number: String get() = call.number()
    override val state: CallState get() = mapState(call.stateCompat())
    override val canMergeConference: Boolean get() = call.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true
    override val isConference: Boolean get() = call.isConferenceCall()
    override val parentId: String? get() = call.parent?.let { CallIds.of(it) }
    override fun conferenceableIds(): List<String> = call.conferenceableCalls.map { CallIds.of(it) }
    override fun childIds(): List<String> = call.children.map { CallIds.of(it) }
    override fun describe(): String {
        val d = call.details
        val caps = d?.let { Call.Details.capabilitiesToString(it.callCapabilities) } ?: "-"
        return "$id[${state.name} ${if (call.isIncoming()) "in" else "out"} ${call.number().takeLast(4).padStart(4, '*')} caps=$caps]"
    }
    override fun hold() = call.hold()
    override fun unhold() = call.unhold()
    override fun disconnect() = call.disconnect()
    override fun conference(other: CallHandle) = call.conference((other as TelecomCallHandle).call)
    override fun mergeConference() = call.mergeConference()
}
