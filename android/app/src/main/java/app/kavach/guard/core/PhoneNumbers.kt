package app.kavach.guard.core

/**
 * Phone numbers to E.164, India (+91) by default. Same rules as server/src/phone.js,
 * so the app and the server compare numbers the same way.
 */
object PhoneNumbers {
    fun normalize(raw: String?, defaultCc: String = "91"): String {
        if (raw.isNullOrBlank()) return ""
        val s = raw.trim().removePrefix("tel:").removePrefix("whatsapp:")
        val plus = s.startsWith("+")
        var digits = s.filter { it.isDigit() }
        if (digits.isEmpty()) return ""
        if (plus) return if (digits.length >= 8) "+$digits" else ""
        if (digits.startsWith("00")) return "+" + digits.substring(2)
        if (digits.length == 11 && digits.startsWith("0")) digits = digits.substring(1)
        if (digits.length == 10) return "+$defaultCc$digits"
        if (digits.length == 12 && digits.startsWith(defaultCc)) return "+$digits"
        return if (digits.length >= 8) "+$digits" else ""
    }

    /** Last 10 digits: a fallback match for contacts saved without a country code. */
    fun tail(raw: String?): String = raw.orEmpty().filter { it.isDigit() }.takeLast(10)

    fun same(a: String?, b: String?): Boolean {
        val x = normalize(a)
        return x.isNotEmpty() && x == normalize(b)
    }

    /** Like [same], but also when the carrier shows a foreign caller without its country code. */
    fun sameLine(a: String?, line: String?): Boolean = same(a, line) || (tail(line).length == 10 && tail(a) == tail(line))
}

/** Which calls Kavach protects: only incoming calls from numbers that aren't saved contacts. */
object Protection {
    enum class Decision(val reason: String) {
        PROTECT("incoming call from an unknown number"),
        SKIP_OUTGOING("outgoing call made by the parent"),
        SKIP_EMERGENCY("emergency number"),
        SKIP_CONTACT("caller is a saved contact"),
        SKIP_KAVACH_LINE("this is the Kavach line itself"),
        SKIP_NO_SETUP("Kavach is not set up / no consent"),
        SKIP_HIDDEN_NUMBER_OFF("hidden number"),
    }

    /**
     * @param contacts normalised E.164 numbers (and 10-digit tails) of the parent's contacts
     * @param protectHidden protect calls with no caller id (default true: scammers hide numbers)
     */
    fun decide(
        incoming: Boolean,
        number: String?,
        contacts: Set<String>,
        isEmergency: Boolean,
        kavachLine: String?,
        setupDone: Boolean,
        protectHidden: Boolean = true,
    ): Decision {
        if (!setupDone) return Decision.SKIP_NO_SETUP
        if (!incoming) return Decision.SKIP_OUTGOING
        if (isEmergency) return Decision.SKIP_EMERGENCY
        val e164 = PhoneNumbers.normalize(number)
        if (e164.isEmpty()) return if (protectHidden) Decision.PROTECT else Decision.SKIP_HIDDEN_NUMBER_OFF
        if (kavachLine != null && PhoneNumbers.same(e164, kavachLine)) return Decision.SKIP_KAVACH_LINE
        if (e164 in contacts || PhoneNumbers.tail(e164) in contacts) return Decision.SKIP_CONTACT
        return Decision.PROTECT
    }

    /** Build the lookup set from raw contact numbers. */
    fun contactSet(rawNumbers: Iterable<String>): Set<String> {
        val out = HashSet<String>()
        for (n in rawNumbers) {
            val e = PhoneNumbers.normalize(n)
            if (e.isNotEmpty()) out += e
            val t = PhoneNumbers.tail(n)
            if (t.length == 10) out += t
        }
        return out
    }
}
