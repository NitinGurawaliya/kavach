package app.kavach.guard.telecom

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import app.kavach.guard.core.PhoneNumbers
import app.kavach.guard.data.DebugLog

/** @param number E.164, or empty: many Indian SIMs do not store their own number. */
data class SimCard(val id: String, val label: String, val number: String)

/** The SIMs in this phone, as Telecom calling accounts (the same handles calls carry). */
object SimCards {
    fun idOf(h: PhoneAccountHandle): String = h.componentName.flattenToShortString() + "|" + h.id

    @SuppressLint("MissingPermission") // refusals are caught: the list is then empty
    fun list(context: Context): List<SimCard> = try {
        val tm = context.getSystemService(TelecomManager::class.java)
        tm.callCapablePhoneAccounts.mapNotNull { h ->
            val account = tm.getPhoneAccount(h) ?: return@mapNotNull null
            if (!account.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION)) return@mapNotNull null
            Triple(h, account.label?.toString().orEmpty(), slot(context, h))
        }.sortedBy { it.third ?: Int.MAX_VALUE }.mapIndexed { i, (h, name, slot) ->
            val title = "SIM ${(slot ?: i) + 1}"
            SimCard(idOf(h), if (name.isBlank()) title else "$title · $name", number(tm, h))
        }
    } catch (e: SecurityException) {
        DebugLog.log("sim: cannot list SIMs: ${e.message}")
        emptyList()
    }

    /** The calling account for a [SimCard.id]. */
    @SuppressLint("MissingPermission")
    fun handle(context: Context, id: String): PhoneAccountHandle? = try {
        context.getSystemService(TelecomManager::class.java).callCapablePhoneAccounts.firstOrNull { idOf(it) == id }
    } catch (_: SecurityException) { null }

    @SuppressLint("MissingPermission")
    private fun number(tm: TelecomManager, h: PhoneAccountHandle): String = try {
        PhoneNumbers.normalize(tm.getLine1Number(h))
    } catch (_: SecurityException) { "" }

    @SuppressLint("MissingPermission")
    private fun slot(context: Context, h: PhoneAccountHandle): Int? {
        if (Build.VERSION.SDK_INT < 30) return null
        return try {
            val sub = context.getSystemService(TelephonyManager::class.java).getSubscriptionId(h)
            SubscriptionManager.getSlotIndex(sub).takeIf { it >= 0 }
        } catch (_: SecurityException) { null }
    }

    /**
     * May Kavach's line be added to a call on this SIM? Only on the SIM chosen in setup. If that
     * SIM is no longer in the phone (or none was chosen), any SIM will do rather than none.
     */
    fun isChosen(context: Context, chosenId: String, callSim: PhoneAccountHandle?): Boolean {
        if (chosenId.isEmpty() || callSim == null || idOf(callSim) == chosenId) return true
        return list(context).none { it.id == chosenId }
    }
}
