package app.kavach.guard

import app.kavach.guard.core.*
import org.junit.Assert.*
import org.junit.Test

class FakeCall(override val id: String, var st: CallState = CallState.ACTIVE, override val number: String = "") : CallHandle {
    override val state get() = st
    override var canMergeConference = true
    override var isConference = false
    override var parentId: String? = null
    val children = mutableListOf<String>()
    val actions = mutableListOf<String>()
    var onConference: ((CallHandle) -> Unit)? = null
    var onMerge: (() -> Unit)? = null
    var throwOnConference = false
    override fun conferenceableIds() = emptyList<String>()
    override fun childIds() = children.toList()
    override fun describe() = "$id/$st"
    override fun hold() { actions += "hold"; st = CallState.HOLDING }
    override fun unhold() { actions += "unhold"; st = CallState.ACTIVE }
    override fun disconnect() { actions += "disconnect"; st = CallState.DISCONNECTED }
    override fun conference(other: CallHandle) {
        actions += "conference(${other.id})"
        if (throwOnConference) throw IllegalStateException("not supported")
        onConference?.invoke(other)
    }
    override fun mergeConference() { actions += "mergeConference"; onMerge?.invoke() }
}

open class FakeHost : MergeHost {
    var t = 0L
    val logs = mutableListOf<String>()
    val calls = mutableListOf<CallHandle>()
    var placed = 0
    var merged = false
    var failed: String? = null
    private data class Timer(val at: Long, val action: () -> Unit, var cancelled: Boolean = false)
    private val timers = mutableListOf<Timer>()
    override fun log(msg: String) { logs += msg }
    override fun placeKavachCall() { placed++ }
    override fun schedule(delayMs: Long, action: () -> Unit): Cancellable {
        val tm = Timer(t + delayMs, action); timers += tm
        return object : Cancellable { override fun cancel() { tm.cancelled = true } }
    }
    override fun now() = t
    override fun allCalls() = calls.toList()
    override fun onMerged(conference: CallHandle?) { merged = true }
    override fun onFailed(reason: String) { failed = reason }
    fun advance(ms: Long) {
        val end = t + ms
        while (true) {
            val next = timers.filter { !it.cancelled && it.at <= end }.minByOrNull { it.at } ?: break
            t = next.at; next.cancelled = true; next.action()
        }
        t = end
    }
}

class MergeStateMachineTest {
    private fun setup(): Triple<FakeHost, FakeCall, MergeStateMachine> {
        val host = FakeHost()
        val scam = FakeCall("scam")
        host.calls += scam
        return Triple(host, scam, MergeStateMachine(host))
    }

    private fun mergeInto(host: FakeHost, a: FakeCall, b: FakeCall) {
        val conf = FakeCall("conf").apply { isConference = true; children += listOf(a.id, b.id) }
        a.parentId = "conf"; b.parentId = "conf"
        host.calls += conf
    }

    @Test fun mergesWithFirstMethodWhenItWorks() {
        val (host, scam, m) = setup()
        m.start(scam)
        assertEquals(1, host.placed)
        val k = FakeCall("kavach", CallState.DIALING)
        host.calls += k
        k.onConference = { mergeInto(host, k, scam) }
        m.onKavachCallAdded(k)
        scam.st = CallState.HOLDING // Telecom auto-holds
        k.st = CallState.ACTIVE
        m.onStateChanged()
        assertEquals(MergeStateMachine.Phase.MERGED, m.phase)
        assertTrue(host.merged)
        assertEquals(listOf("conference(scam)"), k.actions)
        assertTrue(scam.actions.isEmpty())
    }

    @Test fun holdsTheCallIfTelecomDoesNot() {
        val (host, scam, m) = setup()
        m.start(scam)
        val k = FakeCall("kavach", CallState.DIALING); host.calls += k
        m.onKavachCallAdded(k)
        host.advance(1_300)
        assertEquals(listOf("hold"), scam.actions)
    }

    @Test fun fallsThroughToSecondAndThirdMethods() {
        val (host, scam, m) = setup()
        m.start(scam)
        val k = FakeCall("kavach", CallState.DIALING); host.calls += k
        k.throwOnConference = true // method a) throws
        m.onKavachCallAdded(k)
        scam.st = CallState.HOLDING
        k.st = CallState.ACTIVE
        m.onStateChanged()
        host.advance(100)
        assertEquals("b) scamCall.conference(kavachCall)", m.lastMethod)
        // b) creates a conference with only the scam call; c) mergeConference completes it.
        scam.onConference = {
            val conf = FakeCall("conf").apply { isConference = true; children += "scam" }
            scam.parentId = "conf"; host.calls += conf
            conf.onMerge = { conf.children += "kavach"; k.parentId = "conf"; m.onStateChanged() }
        }
        // re-run b) by simulating that it did nothing the first time: advance to attempt c)
        host.advance(2_100)
        assertTrue(m.lastMethod!!.startsWith("c)"))
    }

    @Test fun failSafeAfterTimeoutDisconnectsKavachAndUnholdsParent() {
        val (host, scam, m) = setup()
        m.start(scam)
        val k = FakeCall("kavach", CallState.DIALING); host.calls += k
        m.onKavachCallAdded(k)
        scam.st = CallState.HOLDING
        k.st = CallState.ACTIVE
        m.onStateChanged() // nothing ever merges
        host.advance(12_001)
        assertEquals(MergeStateMachine.Phase.FAILED, m.phase)
        assertTrue(k.actions.contains("disconnect"))
        assertTrue(scam.actions.contains("unhold"))
        assertEquals(CallState.ACTIVE, scam.st)
        assertNotNull(host.failed)
        assertTrue(host.logs.any { it.contains("FAILED") })
    }

    @Test fun failSafeWhenKavachLineNeverAnswers() {
        val (host, scam, m) = setup()
        m.start(scam)
        val k = FakeCall("kavach", CallState.DIALING); host.calls += k
        m.onKavachCallAdded(k)
        host.advance(1_300) // we hold the parent
        host.advance(25_000)
        assertEquals(MergeStateMachine.Phase.FAILED, m.phase)
        assertEquals(CallState.ACTIVE, scam.st)
        assertEquals(CallState.DISCONNECTED, k.st)
    }

    @Test fun kavachDropsBeforeMergeIsAFailureAndParentIsRestored() {
        val (host, scam, m) = setup()
        m.start(scam)
        val k = FakeCall("kavach", CallState.DIALING); host.calls += k
        m.onKavachCallAdded(k)
        scam.st = CallState.HOLDING
        k.st = CallState.DISCONNECTED
        m.onStateChanged()
        assertEquals(MergeStateMachine.Phase.FAILED, m.phase)
        assertEquals(CallState.ACTIVE, scam.st)
    }

    @Test fun protectedCallEndingAbortsAndHangsUpKavach() {
        val (host, scam, m) = setup()
        m.start(scam)
        val k = FakeCall("kavach", CallState.DIALING); host.calls += k
        m.onKavachCallAdded(k)
        scam.st = CallState.DISCONNECTED
        m.onStateChanged()
        assertEquals(MergeStateMachine.Phase.ABORTED, m.phase)
        assertEquals(CallState.DISCONNECTED, k.st)
    }

    @Test fun placeCallThrowingFailsSafely() {
        val host = object : FakeHost() {}
        val scam = FakeCall("scam"); host.calls += scam
        val m = MergeStateMachine(object : MergeHost by host {
            override fun placeKavachCall() = throw SecurityException("no CALL_PHONE")
        })
        m.start(scam)
        assertEquals(MergeStateMachine.Phase.FAILED, m.phase)
        assertEquals(CallState.ACTIVE, scam.st)
    }

    @Test fun kavachCallingThisPhoneIsMergedAfterItSettles() {
        val host = FakeHost()
        val scam = FakeCall("scam"); host.calls += scam
        val m = MergeStateMachine(host, settleMs = 1_500)
        m.start(scam)
        val k = FakeCall("kavach", CallState.RINGING); host.calls += k
        k.onConference = { mergeInto(host, k, scam) }
        m.onKavachCallAdded(k)
        host.advance(1_300)
        assertTrue("answering holds the first call, not us", scam.actions.isEmpty())
        scam.st = CallState.HOLDING
        k.st = CallState.ACTIVE
        m.onStateChanged()
        host.advance(1_400)
        assertTrue(k.actions.isEmpty())
        host.advance(200)
        assertEquals(MergeStateMachine.Phase.MERGED, m.phase)
    }

    @Test fun serverUnableToCallLeavesTheParentsCallAlone() {
        val (host, scam, m) = setup()
        m.start(scam)
        m.kavachUnavailable("daily limit")
        assertEquals(MergeStateMachine.Phase.FAILED, m.phase)
        assertEquals("daily limit", host.failed)
        assertTrue(scam.actions.isEmpty())
        // A late call from Kavach is not picked up any more.
        m.onKavachCallAdded(FakeCall("late", CallState.RINGING))
        assertNull(m.kavach)
    }

    /** Exactly what a Jio phone did on 25 Dec 2026: both calls were replaced when they were joined. */
    private fun joiningOnJio(conferenceComes: Boolean): Triple<FakeHost, FakeCall, MergeStateMachine> {
        val host = FakeHost()
        val scam = FakeCall("c1", number = "+917000012345"); host.calls += scam
        val m = MergeStateMachine(host, settleMs = 1_500)
        m.start(scam)
        val k = FakeCall("c2", CallState.RINGING, "+12605297181"); host.calls += k
        m.onKavachCallAdded(k)
        scam.st = CallState.HOLDING; k.st = CallState.ACTIVE
        m.onStateChanged()
        host.advance(5_600)
        if (conferenceComes) {
            host.calls += FakeCall("c3", number = "7000012345")
            host.calls += FakeCall("c4", number = "+12605297181")
            host.calls += FakeCall("c5").apply { isConference = true }
        }
        scam.st = CallState.DISCONNECTED
        m.onStateChanged()
        return Triple(host, scam, m)
    }

    @Test fun joiningThatReplacesBothCallsIsAMerge() {
        val (host, _, m) = joiningOnJio(conferenceComes = true)
        assertEquals("not over yet", MergeStateMachine.Phase.MERGING, m.phase)
        host.advance(50)
        (host.calls.last() as FakeCall).children += listOf("c3", "c4")
        m.onStateChanged()
        assertEquals(MergeStateMachine.Phase.MERGED, m.phase)
        assertEquals(listOf("c3", "c4", "c5"), listOf(m.scam!!.id, m.kavach!!.id, m.conference!!.id))
        assertTrue(host.calls.filterIsInstance<FakeCall>().none { "disconnect" in it.actions })
        host.advance(20_000)
        assertEquals(MergeStateMachine.Phase.MERGED, m.phase)
    }

    @Test fun callerHangingUpWhileJoiningStillEndsIt() {
        val (host, _, m) = joiningOnJio(conferenceComes = false)
        host.advance(2_600)
        assertEquals(MergeStateMachine.Phase.ABORTED, m.phase)
        assertEquals(CallState.DISCONNECTED, m.kavach!!.state)
    }

    @Test fun doesNotStartOnANonActiveCall() {
        val (host, _, m) = setup()
        m.start(FakeCall("ringing", CallState.RINGING))
        assertEquals(0, host.placed)
        assertEquals(MergeStateMachine.Phase.FAILED, m.phase)
    }
}
