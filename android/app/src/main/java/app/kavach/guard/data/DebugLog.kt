package app.kavach.guard.data

import android.content.Context
import android.util.Log
import app.kavach.guard.net.ServerApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every merge step, call state change and error. Shown on the in-app Debug log screen and
 * uploaded to POST /api/debug/log so the owner can read it on the family dashboard.
 */
object DebugLog {
    data class Entry(val t: Long, val msg: String)

    private const val MAX = 800
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries
    private val pending = ArrayList<Entry>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var uploading = false
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun log(msg: String) {
        val e = Entry(System.currentTimeMillis(), msg)
        Log.i("Kavach", msg)
        synchronized(this) {
            val list = (_entries.value + e)
            _entries.value = if (list.size > MAX) list.takeLast(MAX) else list
            pending += e
        }
        scheduleUpload()
    }

    fun format(e: Entry) = "${fmt.format(Date(e.t))}  ${e.msg}"

    fun asText(): String = _entries.value.joinToString("\n") { format(it) }

    fun clear() { _entries.value = emptyList() }

    private fun scheduleUpload() {
        val ctx = appContext ?: return
        synchronized(this) {
            if (uploading) return
            uploading = true
        }
        scope.launch {
            delay(1500) // batch a burst of lines
            val batch: List<Entry>
            synchronized(this@DebugLog) {
                batch = ArrayList(pending)
                pending.clear()
                uploading = false
            }
            val prefs = Prefs(ctx)
            if (!prefs.registered || batch.isEmpty()) return@launch
            val ok = ServerApi(prefs).debugLog(batch)
            if (!ok) synchronized(this@DebugLog) {
                // Keep them for the next try, but don't grow without bound.
                pending.addAll(0, batch.takeLast(200))
            }
        }
    }
}
