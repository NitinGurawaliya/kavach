package app.kavach.guard.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.BlockedNumberContract
import android.provider.BlockedNumberContract.BlockedNumbers
import android.provider.CallLog
import android.telecom.TelecomManager
import app.kavach.guard.core.Dialer
import app.kavach.guard.core.LogCall
import org.json.JSONArray
import org.json.JSONObject

/** The phone's own call history (CallLog). */
object CallHistory {
    fun canRead(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    fun recent(context: Context, max: Int = 500): List<LogCall> {
        if (!canRead(context)) return emptyList()
        val out = ArrayList<LogCall>()
        context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE, CallLog.Calls.DURATION),
            null, null, CallLog.Calls.DATE + " DESC",
        )?.use { c ->
            while (c.moveToNext() && out.size < max) {
                val type = when (c.getInt(3)) {
                    CallLog.Calls.OUTGOING_TYPE -> LogCall.Type.OUTGOING
                    CallLog.Calls.MISSED_TYPE -> LogCall.Type.MISSED
                    CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> LogCall.Type.REJECTED
                    CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> LogCall.Type.INCOMING
                    else -> continue // voicemail
                }
                out += LogCall(c.getLong(0), c.getString(1).orEmpty(), c.getLong(2), type, c.getLong(4))
            }
        }
        return out
    }

    fun delete(context: Context, ids: List<Long>) = change("delete") {
        context.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} IN (${ids.joinToString()})", null)
    }

    fun clear(context: Context) = change("clear") { context.contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null) }

    /** The missed calls have been seen: remove Android's notification. */
    @SuppressLint("MissingPermission") // allowed for the default phone app
    fun markSeen(context: Context) = change("mark seen") {
        context.getSystemService(TelecomManager::class.java).cancelMissedCallsNotification()
    }

    private fun change(what: String, f: () -> Unit) {
        try { f() } catch (e: SecurityException) { DebugLog.log("history: cannot $what: ${e.message}") }
    }
}

/** Android's own block list, shared with the messages app. Only the default phone app may change it. */
object BlockList {
    fun isBlocked(context: Context, number: String): Boolean = try {
        number.isNotEmpty() && BlockedNumberContract.isBlocked(context, number)
    } catch (_: Exception) { false }

    fun set(context: Context, number: String, blocked: Boolean): Boolean = try {
        if (blocked) {
            context.contentResolver.insert(BlockedNumbers.CONTENT_URI, ContentValues().apply { put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) })
        } else {
            BlockedNumberContract.unblock(context, number)
        }
        true
    } catch (e: Exception) {
        DebugLog.log("block list: ${e.javaClass.simpleName} ${e.message}")
        false
    }
}

/** What Kavach found on past calls, so the history can say "Scam stopped". Stays on this phone. */
object ProtectedCalls {
    data class Result(val number: String, val at: Long, val level: String, val cut: Boolean)

    private const val KEY = "protectedCalls"
    private const val MAX = 100
    private fun store(c: Context) = c.getSharedPreferences("kavach", Context.MODE_PRIVATE)

    @Synchronized
    fun add(context: Context, r: Result) {
        val all = (listOf(r) + all(context)).take(MAX)
        val json = JSONArray(all.map { JSONObject().put("n", it.number).put("t", it.at).put("l", it.level).put("c", it.cut) })
        store(context).edit().putString(KEY, json.toString()).apply()
    }

    fun all(context: Context): List<Result> = try {
        val a = JSONArray(store(context).getString(KEY, "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Result(it.getString("n"), it.getLong("t"), it.getString("l"), it.getBoolean("c")) } }
    } catch (_: Exception) { emptyList() }

    /** The result for one call in the history. The log has when it rang; the result has when it was answered. */
    fun find(all: List<Result>, call: LogCall): Result? =
        all.firstOrNull { Dialer.sameNumber(it.number, call.number) && it.at - call.at in -5_000..120_000 }
}
