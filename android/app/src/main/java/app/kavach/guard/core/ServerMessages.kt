package app.kavach.guard.core

import org.json.JSONObject

/** Messages the Kavach server sends to the app over wss://SERVER/app. */
sealed class ServerMessage {
    data class Risk(val level: String, val risk: Int, val reasonHi: String, val reasonEn: String, val callId: String?) : ServerMessage()
    data class Cut(val reasonHi: String, val reasonEn: String, val callId: String?) : ServerMessage()
    data class Hello(val familyId: String) : ServerMessage()
    /** The server is receiving the sound of the call. */
    object Joined : ServerMessage()
    object Pong : ServerMessage()
    data class Unknown(val raw: String) : ServerMessage()

    companion object {
        fun parse(raw: String): ServerMessage {
            val o = try { JSONObject(raw) } catch (e: Exception) { return Unknown(raw) }
            val callId = o.optString("callId", "").ifEmpty { null }
            return when (o.optString("type")) {
                "risk" -> {
                    val level = o.optString("level", "caution")
                    if (level != "caution" && level != "scam") Unknown(raw)
                    else Risk(level, o.optInt("risk", 0).coerceIn(0, 100), o.optString("reasonHi", ""), o.optString("reasonEn", ""), callId)
                }
                "cut" -> Cut(o.optString("reasonHi", ""), o.optString("reasonEn", ""), callId)
                "hello" -> Hello(o.optString("familyId", ""))
                "joined" -> Joined
                "pong" -> Pong
                else -> Unknown(raw)
            }
        }
    }
}
