package app.kavach.guard

import app.kavach.guard.core.*
import org.junit.Assert.*
import org.junit.Test

class PhoneNumbersTest {
    @Test fun normalisesIndianFormats() {
        assertEquals("+919876543210", PhoneNumbers.normalize("98765 43210"))
        assertEquals("+919876543210", PhoneNumbers.normalize("098765-43210"))
        assertEquals("+919876543210", PhoneNumbers.normalize("+91 98765 43210"))
        assertEquals("+919876543210", PhoneNumbers.normalize("919876543210"))
        assertEquals("+919876543210", PhoneNumbers.normalize("tel:+919876543210"))
        assertEquals("+442079460958", PhoneNumbers.normalize("0044 20 7946 0958"))
        assertEquals("", PhoneNumbers.normalize("100"))
        assertEquals("", PhoneNumbers.normalize(null))
        assertTrue(PhoneNumbers.same("09876543210", "+919876543210"))
    }
}

class ProtectionTest {
    private val contacts = Protection.contactSet(listOf("098765 43210", "+1 202 555 0123", "Mummy 2"))
    private fun d(incoming: Boolean = true, number: String? = "+917000000001", emergency: Boolean = false, setup: Boolean = true) =
        Protection.decide(incoming, number, contacts, emergency, "+15550001111", setup)

    @Test fun protectsOnlyIncomingUnknownNumbers() {
        assertEquals(Protection.Decision.PROTECT, d())
        assertEquals(Protection.Decision.SKIP_OUTGOING, d(incoming = false))
        assertEquals(Protection.Decision.SKIP_EMERGENCY, d(number = "112", emergency = true))
        assertEquals(Protection.Decision.SKIP_CONTACT, d(number = "+919876543210"))
        assertEquals(Protection.Decision.SKIP_CONTACT, d(number = "9876543210"))
        assertEquals(Protection.Decision.SKIP_CONTACT, d(number = "+12025550123"))
        assertEquals(Protection.Decision.SKIP_KAVACH_LINE, d(number = "+1 555 000 1111"))
        assertEquals(Protection.Decision.SKIP_NO_SETUP, d(setup = false))
        assertEquals(Protection.Decision.PROTECT, d(number = null)) // hidden caller id
    }
}

class ServerMessageTest {
    @Test fun parsesRiskCutAndJunk() {
        val r = ServerMessage.parse("""{"type":"risk","level":"scam","risk":91,"reasonHi":"फ़ोन काटिए","reasonEn":"Hang up","callId":"ab12"}""")
        assertEquals(ServerMessage.Risk("scam", 91, "फ़ोन काटिए", "Hang up", "ab12"), r)
        val c = ServerMessage.parse("""{"type":"cut","reasonHi":"काट दी गई","reasonEn":"cut"}""")
        assertEquals(ServerMessage.Cut("काट दी गई", "cut", null), c)
        assertTrue(ServerMessage.parse("""{"type":"risk","level":"weird"}""") is ServerMessage.Unknown)
        assertTrue(ServerMessage.parse("not json") is ServerMessage.Unknown)
        assertEquals(ServerMessage.Joined, ServerMessage.parse("""{"type":"joined","callId":"ab12"}"""))
        for (shown in listOf("+12605297181", "0012605297181", "12605297181", "2605297181")) {
            assertTrue(shown, PhoneNumbers.sameLine(shown, "+12605297181"))
        }
        assertFalse(PhoneNumbers.sameLine("+917000012345", "+12605297181"))
        assertFalse(PhoneNumbers.sameLine("", "+12605297181"))
        assertEquals(ServerMessage.Pong, ServerMessage.parse("""{"type":"pong"}"""))
        assertEquals(100, (ServerMessage.parse("""{"type":"risk","level":"caution","risk":400}""") as ServerMessage.Risk).risk)
    }
}

class AppPackagesTest {
    @Test fun knowsBankingAndRemoteApps() {
        assertTrue(AppPackages.isBanking("com.phonepe.app"))
        assertTrue(AppPackages.isRemote("com.anydesk.anydeskandroid"))
        assertFalse(AppPackages.isRemote("com.whatsapp"))
        assertEquals("AnyDesk", AppPackages.label("com.anydesk.anydeskandroid"))
    }
}
