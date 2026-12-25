package app.kavach.guard.net

import android.util.Log
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Plain HTTPS JSON calls to the Kavach server. Blocking: call from Dispatchers.IO.
 * Errors never throw: they return null/false and are logged, so a server outage never
 * breaks the parent's phone call.
 */
class ServerApi(private val prefs: Prefs) {

    data class Registration(val familyId: String, val deviceToken: String, val kavachLineNumber: String, val dashboardUrl: String)

    fun register(): Registration? {
        val body = JSONObject()
            .put("childName", prefs.childName)
            .put("childWhatsapp", prefs.childWhatsapp)
            .put("parentName", prefs.parentName)
            .put("parentPhone", prefs.parentPhone)
            .put("language", prefs.language)
            .put("consentAt", prefs.consentAt)
        val r = post("/api/families", body, auth = false) ?: return null
        return Registration(
            r.optString("familyId"), r.optString("deviceToken"),
            r.optString("kavachLineNumber"), r.optString("dashboardUrl"),
        ).takeIf { it.deviceToken.isNotEmpty() }
    }

    /** @return server callId, or null if the server could not be reached */
    fun startCall(otherNumber: String, test: Boolean = false): String? =
        post("/api/calls/start", JSONObject().put("otherNumber", otherNumber).put("startedAt", System.currentTimeMillis()).put("test", test))
            ?.optString("callId")?.ifEmpty { null }

    /** Ask Kavach to call this phone; the app then answers and merges that call. */
    fun join(callId: String): Boolean = post("/api/calls/join", JSONObject().put("callId", callId)) != null

    fun signal(callId: String?, signals: Map<String, Any>): Boolean {
        val s = JSONObject()
        for ((k, v) in signals) s.put(k, v)
        return post("/api/calls/signal", JSONObject().put("callId", callId ?: "").put("signals", s)) != null
    }

    fun note(callId: String?, event: String, detail: String = ""): Boolean =
        post("/api/calls/note", JSONObject().put("callId", callId ?: "").put("event", event).put("detail", detail)) != null

    fun endCall(callId: String?): Boolean = post("/api/calls/end", JSONObject().put("callId", callId ?: "")) != null

    fun debugLog(entries: List<DebugLog.Entry>): Boolean {
        val arr = JSONArray()
        for (e in entries) arr.put(JSONObject().put("t", e.t).put("msg", e.msg))
        return post("/api/debug/log", JSONObject().put("entries", arr), quiet = true) != null
    }

    private fun post(path: String, body: JSONObject, auth: Boolean = true, quiet: Boolean = false): JSONObject? {
        val url = prefs.serverUrl.trimEnd('/') + path
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("content-type", "application/json")
                if (auth) setRequestProperty("authorization", "Bearer ${prefs.deviceToken}")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                if (!quiet) DebugLog.log("server $path -> HTTP $code ${text.take(120)}") else Log.w("Kavach", "server $path -> $code")
                null
            } else JSONObject(text.ifEmpty { "{}" })
        } catch (e: Exception) {
            if (!quiet) DebugLog.log("server $path failed: ${e.javaClass.simpleName} ${e.message}") else Log.w("Kavach", "server $path failed: $e")
            null
        } finally {
            conn?.disconnect()
        }
    }
}
