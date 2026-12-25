package app.kavach.guard.core

/**
 * Auto-merge of the Kavach line into a protected call (PLAN.md §4.4).
 *
 * Pure Kotlin: Android's android.telecom.Call is wrapped by [CallHandle] (see
 * telecom/TelecomCallHandle.kt), so this whole flow runs in JVM unit tests with fakes.
 *
 * Flow:
 *  start(scam)  -> host gets a Kavach line call going: the server calls this phone (the host answers
 *                  it), or this phone dials the line
 *  Kavach call added -> remember it; if the scam call is not on hold after a moment, hold it
 *  Kavach call ACTIVE -> try, in order, stopping at the first that produces a conference:
 *      a) kavach.conference(scam)   b) scam.conference(kavach)   c) conferenceCall.mergeConference()
 *  Success = a conference containing both calls appears within [mergeTimeoutMs] of the
 *  Kavach call becoming active.
 *  On VoLTE the joined conference brings NEW call objects for both people and the two original calls
 *  disconnect (seen on a real Jio phone). So a call disappearing while merging is not the end of it:
 *  wait [replaceGraceMs] for a conference, then carry on with the new calls.
 *  Fail safe (timeout, exception, Kavach line not answering, Kavach call dropped):
 *      disconnect the Kavach call, unhold the parent's call, continue in signals-only mode.
 *  The parent is never left on hold or cut off by a failed merge.
 */
enum class CallState { NEW, CONNECTING, DIALING, RINGING, ACTIVE, HOLDING, DISCONNECTING, DISCONNECTED, OTHER }

interface CallHandle {
    val id: String
    val number: String
    val state: CallState
    /** Details.CAPABILITY_MERGE_CONFERENCE on this call */
    val canMergeConference: Boolean
    /** Details.PROPERTY_CONFERENCE: this call is a conference parent */
    val isConference: Boolean
    /** id of the conference this call is a child of, or null */
    val parentId: String?
    fun conferenceableIds(): List<String>
    fun childIds(): List<String>
    fun describe(): String
    fun hold()
    fun unhold()
    fun disconnect()
    fun conference(other: CallHandle)
    fun mergeConference()
}

interface Cancellable { fun cancel() }

interface MergeHost {
    fun log(msg: String)
    /**
     * Get the Kavach line on a second call, incoming or outgoing. The host reports it via
     * [MergeStateMachine.onKavachCallAdded], or [MergeStateMachine.kavachUnavailable] if it cannot come.
     */
    fun placeKavachCall()
    fun schedule(delayMs: Long, action: () -> Unit): Cancellable
    fun now(): Long
    /** All calls Telecom currently knows (to find a conference parent). */
    fun allCalls(): List<CallHandle>
    fun onMerged(conference: CallHandle?)
    fun onFailed(reason: String)
}

class MergeStateMachine(
    private val host: MergeHost,
    val mergeTimeoutMs: Long = 12_000,
    val dialTimeoutMs: Long = 25_000,
    val holdGraceMs: Long = 1_200,
    val attemptWaitMs: Long = 2_000,
    /** Pause between Kavach's call becoming active and the first merge attempt. */
    val settleMs: Long = 0,
    val replaceGraceMs: Long = 2_500,
) {
    enum class Phase { IDLE, PLACING, KAVACH_DIALING, MERGING, MERGED, FAILED, ABORTED }

    var phase = Phase.IDLE
        private set
    var scam: CallHandle? = null
        private set
    var kavach: CallHandle? = null
        private set
    var lastMethod: String? = null
        private set

    /** The joined call, once merged. */
    var conference: CallHandle? = null
        private set

    private var vanished = false
    private var startedAt = 0L
    private var activeAt = 0L
    private val timers = mutableListOf<Cancellable>()
    private var attempt = 0

    private fun log(msg: String) {
        val t = if (startedAt > 0) "+${host.now() - startedAt}ms " else ""
        host.log("merge $t$msg")
    }

    private fun later(ms: Long, action: () -> Unit) {
        timers += host.schedule(ms) { if (!isFinished()) action() }
    }

    fun isFinished() = phase == Phase.MERGED || phase == Phase.FAILED || phase == Phase.ABORTED

    /** The parent answered: the protected call is ACTIVE. */
    fun start(scamCall: CallHandle) {
        if (phase != Phase.IDLE) { log("start ignored, phase=$phase"); return }
        scam = scamCall
        startedAt = host.now()
        log("start: protected call ${scamCall.describe()}")
        if (scamCall.state != CallState.ACTIVE) {
            log("protected call is ${scamCall.state}, not ACTIVE: not merging")
            fail("protected call not active")
            return
        }
        phase = Phase.PLACING
        try {
            host.placeKavachCall()
            log("asked for the Kavach line")
        } catch (e: Throwable) {
            fail("placeCall threw ${e.javaClass.simpleName}: ${e.message}")
            return
        }
        later(dialTimeoutMs) {
            if (phase == Phase.PLACING || phase == Phase.KAVACH_DIALING) fail("Kavach line did not answer within ${dialTimeoutMs / 1000}s")
        }
    }

    /** The Kavach line will not come (server unreachable, daily limit, ...). */
    fun kavachUnavailable(reason: String) {
        if (phase == Phase.PLACING) fail(reason)
    }

    /** Telecom added the Kavach-line call. */
    fun onKavachCallAdded(call: CallHandle) {
        if (phase != Phase.PLACING) { log("Kavach call added in phase $phase (ignored)"); return }
        kavach = call
        phase = Phase.KAVACH_DIALING
        log("Kavach call added: ${call.describe()}; protected call is ${scam?.state}")
        later(holdGraceMs) {
            val s = scam ?: return@later
            // Answering a second call holds the first one by itself.
            if (phase == Phase.KAVACH_DIALING && s.state == CallState.ACTIVE && call.state != CallState.RINGING) {
                log("Telecom did not hold the protected call: calling hold()")
                safely("hold") { s.hold() }
            }
        }
        onStateChanged()
    }

    /** Any call changed state, details, children or conferenceable calls. */
    fun onStateChanged() {
        if (isFinished() || phase == Phase.IDLE) return
        val s = scam ?: return
        val k = kavach

        if (k != null && isMerged()) {
            succeed()
            return
        }
        if (phase == Phase.MERGING && (s.state == CallState.DISCONNECTED || k?.state == CallState.DISCONNECTED)) {
            if (!vanished) {
                vanished = true
                log("a call disappeared while merging: waiting for the conference that may replace it")
                later(replaceGraceMs) {
                    if (s.state == CallState.DISCONNECTED) abort("protected call ended") else fail("Kavach call disconnected before merge")
                }
            }
            return
        }
        if (s.state == CallState.DISCONNECTED) {
            log("protected call ended during merge")
            abort("protected call ended")
            return
        }
        if (k != null && k.state == CallState.DISCONNECTED && phase != Phase.MERGED) {
            fail("Kavach call disconnected before merge")
            return
        }
        if (k == null) return

        if (phase == Phase.KAVACH_DIALING && k.state == CallState.ACTIVE) {
            phase = Phase.MERGING
            activeAt = host.now()
            log("Kavach call ACTIVE. protected=${s.state} canMerge(k)=${k.canMergeConference} canMerge(s)=${s.canMergeConference} conferenceable(k)=${k.conferenceableIds()} conferenceable(s)=${s.conferenceableIds()}")
            later(settleMs + mergeTimeoutMs) { fail("not merged within ${mergeTimeoutMs / 1000}s of the Kavach line answering") }
            if (settleMs > 0) later(settleMs) { nextAttempt() } else nextAttempt()
        }
    }

    private fun nextAttempt() {
        if (phase != Phase.MERGING || vanished) return
        val s = scam ?: return
        val k = kavach ?: return
        attempt += 1
        when (attempt) {
            1 -> {
                lastMethod = "a) kavachCall.conference(scamCall)"
                log("try $lastMethod")
                safely("conference") { k.conference(s) }
            }
            2 -> {
                lastMethod = "b) scamCall.conference(kavachCall)"
                log("try $lastMethod")
                safely("conference") { s.conference(k) }
            }
            3 -> {
                val conf = findConference()
                if (conf != null) {
                    lastMethod = "c) conferenceCall.mergeConference()"
                    log("try $lastMethod on ${conf.describe()} canMerge=${conf.canMergeConference}")
                    safely("mergeConference") { conf.mergeConference() }
                } else {
                    // Some phones expose merge only on the active call itself.
                    lastMethod = "c) kavachCall.mergeConference()"
                    log("no conference call exists; try $lastMethod")
                    safely("mergeConference") { k.mergeConference() }
                }
            }
            else -> { log("all merge methods tried; waiting for the timeout"); return }
        }
        later(attemptWaitMs) {
            if (phase == Phase.MERGING && !isMerged()) {
                log("no conference after $lastMethod")
                nextAttempt()
            }
        }
        onStateChanged()
    }

    private fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            log("$what threw ${e.javaClass.simpleName}: ${e.message}")
            if (phase == Phase.MERGING) {
                // Move on to the next method straight away.
                later(50) { nextAttempt() }
            }
        }
    }

    private fun findConference(): CallHandle? =
        host.allCalls().firstOrNull { it.isConference && it.state != CallState.DISCONNECTED }

    /** Both calls are children of the same conference. */
    fun isMerged(): Boolean {
        val s = scam ?: return false
        val k = kavach ?: return false
        if (s.parentId != null && s.parentId == k.parentId) return true
        val kids = findConference()?.childIds() ?: return false
        // While we are merging, a conference of two is ours even if its calls are new objects.
        return (s.id in kids && k.id in kids) || (phase == Phase.MERGING && kids.size >= 2)
    }

    /** Continue with the calls inside the conference if they replaced the original ones. */
    private fun adopt(conf: CallHandle) {
        conference = conf
        val kids = conf.childIds()
        val s = scam ?: return
        val k = kavach ?: return
        if (s.id in kids && k.id in kids) return
        val inside = host.allCalls().filter { it.id in kids }
        val newKavach = inside.firstOrNull { PhoneNumbers.sameLine(it.number, k.number) }
            ?: inside.firstOrNull { !PhoneNumbers.sameLine(it.number, s.number) } ?: return
        val newScam = inside.firstOrNull { it.id != newKavach.id } ?: return
        log("calls were replaced: protected ${s.id} -> ${newScam.id}, Kavach ${k.id} -> ${newKavach.id}")
        scam = newScam
        kavach = newKavach
    }

    private fun succeed() {
        findConference()?.let { adopt(it) }
        phase = Phase.MERGED
        cancelTimers()
        val ms = if (activeAt > 0) host.now() - activeAt else -1
        log("MERGED with ${lastMethod ?: "telecom auto-merge"} (${ms}ms after Kavach answered)")
        host.onMerged(findConference())
    }

    private fun fail(reason: String) {
        if (isFinished()) return
        phase = Phase.FAILED
        cancelTimers()
        log("FAILED: $reason. Fail-safe: disconnect Kavach line, unhold parent's call, signals-only mode")
        kavach?.let { k -> if (k.state != CallState.DISCONNECTED) try { k.disconnect() } catch (e: Throwable) { log("disconnect threw ${e.message}") } }
        restoreParentCall()
        host.onFailed(reason)
    }

    private fun restoreParentCall() {
        val s = scam ?: return
        if (s.state == CallState.HOLDING) {
            try { s.unhold(); log("unhold() protected call") } catch (e: Throwable) { log("unhold threw ${e.message}") }
        }
        // Telecom may only unhold after the Kavach call is gone: check again.
        host.schedule(1_000) {
            if (s.state == CallState.HOLDING) {
                host.log("merge fail-safe: protected call still on hold after 1s, unhold() again")
                try { s.unhold() } catch (e: Throwable) { host.log("unhold threw ${e.message}") }
            }
        }
    }

    private fun abort(reason: String) {
        phase = Phase.ABORTED
        cancelTimers()
        log("ABORTED: $reason")
        kavach?.let { k -> if (k.state != CallState.DISCONNECTED) try { k.disconnect() } catch (_: Throwable) {} }
        host.onFailed(reason)
    }

    /** The protected call is over (or the app was told to cut it). */
    fun stop() {
        cancelTimers()
        if (!isFinished()) { phase = Phase.ABORTED; log("stopped") }
    }

    private fun cancelTimers() {
        timers.forEach { it.cancel() }
        timers.clear()
    }
}
