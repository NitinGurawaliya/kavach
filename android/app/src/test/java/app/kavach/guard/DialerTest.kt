package app.kavach.guard

import app.kavach.guard.core.CallView
import app.kavach.guard.core.Dialer
import app.kavach.guard.core.LogCall
import app.kavach.guard.core.LogCall.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialerTest {
    private val line = "+12605297181"
    private fun log(id: Long, number: String, at: Long, type: Type = Type.INCOMING, seconds: Long = 0) = LogCall(id, number, at, type, seconds)

    @Test fun historyHidesKavachAndGroupsRepeats() {
        val g = Dialer.group(
            listOf(
                log(1, "+919800000001", 9_000_000), log(2, line, 8_500_000), log(3, "09800000001", 8_000_000, Type.MISSED),
                log(4, "+919800000002", 7_000_000), log(5, "+919800000001", 6_000_000),
            ), line,
        )
        assertEquals(listOf(listOf(1L, 3L), listOf(4L), listOf(5L)), g.map { r -> r.calls.map { it.id } })
    }

    @Test fun aCallLoggedTwiceBecauseKavachJoinedIsShownOnce() {
        // Rang at 0 s and talked 8 s, then the joined object starts at 8 s.
        val g = Dialer.group(listOf(log(2, "9800000001", 1_008_000, seconds = 14), log(1, "+919800000001", 1_000_000, seconds = 8)), line)
        assertEquals(1, g.single().calls.size)
    }

    @Test fun keypadFindsByNumberAndByLetters() {
        assertTrue(Dialer.matchesKeypad("5282", "Kavach", "+919800000001")) // K A V A
        assertTrue(Dialer.matchesKeypad("7427", "Asha Sharma", "1")) // second word: S H A R
        assertTrue(Dialer.matchesKeypad("98000", "अंकित", "+91 98000 00001"))
        assertFalse(Dialer.matchesKeypad("99", "Asha", "+919800000001"))
        assertFalse(Dialer.matchesKeypad("", "Asha", "1"))
    }

    @Test fun searchByNameOrNumber() {
        assertTrue(Dialer.matchesSearch("ash", "Asha", emptyList()))
        assertTrue(Dialer.matchesSearch("98000 0", "Asha", listOf("+91 98000-00001")))
        assertFalse(Dialer.matchesSearch("ravi", "Asha", listOf("+919800000001")))
    }

    private fun call(id: String, number: String, parent: String? = null, ringing: Boolean = false, holding: Boolean = false, conf: Boolean = false, ended: Boolean = false) =
        CallView(id, number, ringing, holding, ended, conf, number == line, parent)

    @Test fun theParentNeverSeesKavachOrTheConference() {
        val t = Dialer.tiles(listOf(call("c3", "+917000012345", "c5"), call("c4", line, "c5"), call("c5", "", conf = true))).single()
        assertEquals("c3", t.id)
        assertFalse(t.isGroup)
    }

    @Test fun oneTileWhileJoiningReplacesTheCall() {
        val t = Dialer.tiles(listOf(call("c1", "+917000012345", holding = true), call("c2", line), call("c3", "7000012345", "c5"), call("c5", "", conf = true)))
        assertEquals(listOf("c3"), t.map { it.id })
    }

    @Test fun holdOnTheConferenceCountsForThePersonInIt() {
        val t = Dialer.tiles(listOf(call("c3", "1111111111", "c5"), call("c4", line, "c5"), call("c5", "", conf = true, holding = true), call("c6", "2222222222")))
        assertEquals(listOf("c6" to false, "c3" to true), t.map { it.id to it.holding })
    }

    @Test fun ringingComesFirstAndOwnConferencesAreGroups() {
        val t = Dialer.tiles(listOf(call("a", "1111111111", "p"), call("b", "2222222222", "p"), call("p", "", conf = true), call("r", "3333333333", ringing = true), call("x", "4444444444", ended = true)))
        assertEquals(listOf("r", "p"), t.map { it.id })
        assertEquals(listOf("a", "b"), t[1].members)
    }

    @Test fun durations() {
        assertEquals("0:07", Dialer.duration(7))
        assertEquals("1:02:03", Dialer.duration(3723))
    }
}
