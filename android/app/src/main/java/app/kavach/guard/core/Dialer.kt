package app.kavach.guard.core

/** Logic behind the phone screens, free of Android classes so it can be unit tested. */

/** One line of the phone's call history. */
data class LogCall(val id: Long, val number: String, val at: Long, val type: Type, val seconds: Long) {
    enum class Type { INCOMING, OUTGOING, MISSED, REJECTED }
}

/** Neighbouring calls with the same number, shown as one row: "Asha (3)". Newest first. */
data class LogGroup(val calls: List<LogCall>) {
    val first get() = calls.first()
    val number get() = first.number
}

/** A call as the in-call screen needs it. */
data class CallView(
    val id: String,
    val number: String,
    val ringing: Boolean,
    val holding: Boolean,
    val ended: Boolean,
    val isConference: Boolean,
    val isKavachLine: Boolean,
    val parentId: String?,
)

/** What the parent sees as one call: a person, or a conference of several people they joined themselves. */
data class CallTile(val id: String, val members: List<String>, val ringing: Boolean, val holding: Boolean) {
    val isGroup get() = members.size > 1
}

object Dialer {
    private const val SAME_CALL_MS = 60_000L

    /**
     * History rows. Kavach's own line is left out, and joining Kavach can make Android log the same
     * call twice, so entries for one number that overlap in time are shown once.
     */
    fun group(calls: List<LogCall>, kavachLine: String): List<LogGroup> {
        val out = ArrayList<MutableList<LogCall>>()
        for (c in calls.sortedByDescending { it.at }) {
            if (kavachLine.isNotEmpty() && PhoneNumbers.sameLine(c.number, kavachLine)) continue
            val last = out.lastOrNull()
            if (last != null && sameNumber(last.last().number, c.number)) {
                val newer = last.last()
                val overlaps = newer.type == c.type && c.type == LogCall.Type.INCOMING &&
                    newer.at - c.at < SAME_CALL_MS && c.at + c.seconds * 1000 >= newer.at - 2_000
                if (!overlaps) last += c
            } else {
                out += mutableListOf(c)
            }
        }
        return out.map { LogGroup(it) }
    }

    fun sameNumber(a: String, b: String): Boolean {
        if (a == b) return true
        val x = PhoneNumbers.tail(a)
        return x.length == 10 && x == PhoneNumbers.tail(b)
    }

    private const val T9 = "22233344455566677778889999"

    /** Does what was typed on the keypad match this contact, by number or by the letters on the keys? */
    fun matchesKeypad(typed: String, name: String, number: String): Boolean {
        val digits = typed.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        if (number.filter { it.isDigit() }.contains(digits)) return true
        return name.lowercase().split(' ', '-', '.').any { word ->
            word.map { if (it in 'a'..'z') T9[it - 'a'] else it }.joinToString("").startsWith(digits)
        }
    }

    fun matchesSearch(query: String, name: String, numbers: List<String>): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (name.contains(q, ignoreCase = true)) return true
        val digits = q.filter { it.isDigit() }
        return digits.length >= 2 && digits.length == q.count { !it.isWhitespace() && it != '+' && it != '-' } &&
            numbers.any { n -> n.filter { it.isDigit() }.contains(digits) }
    }

    /**
     * The calls to show. Kavach's line and the conference that holds it stay hidden: the parent sees
     * only the person they are talking to. While calls are being joined Android briefly has two
     * objects for that person; only the newest is shown.
     */
    fun tiles(calls: List<CallView>): List<CallTile> {
        val live = calls.filter { !it.ended }
        val people = live.filter { !it.isConference && !it.isKavachLine }
            .asReversed().distinctBy { if (it.number.isEmpty()) it.id else PhoneNumbers.tail(it.number) }.asReversed()
        val out = ArrayList<CallTile>()
        for ((parentId, members) in people.groupBy { it.parentId }) {
            val conference = live.firstOrNull { it.id == parentId }
            if (conference == null) {
                members.mapTo(out) { CallTile(it.id, listOf(it.id), it.ringing, it.holding) }
            } else {
                out += CallTile(if (members.size > 1) conference.id else members[0].id, members.map { it.id }, false, conference.holding)
            }
        }
        // Ringing first, then the call being talked on, then calls on hold.
        return out.sortedBy { if (it.ringing) 0 else if (!it.holding) 1 else 2 }
    }

    fun duration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    fun initials(name: String): String {
        val first = name.trim().firstOrNull() ?: return ""
        return if (first.isLetter()) first.uppercase() else ""
    }
}
