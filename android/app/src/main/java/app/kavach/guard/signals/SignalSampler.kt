package app.kavach.guard.signals

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import app.kavach.guard.core.AppPackages
import app.kavach.guard.data.DebugLog

/**
 * While a protected call is active, samples every 5 s and reports changes (PLAN.md §4.5):
 * call_duration_min, banking_app_foreground, remote_app_foreground, remote_app_installed_during_call.
 * Foreground app comes from UsageStatsManager events (needs Usage access, granted in setup).
 */
class SignalSampler(
    private val context: Context,
    private val startedAt: Long,
    private val send: (Map<String, Any>) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val remoteAtStart = installedRemoteApps()
    private var last: Map<String, Any> = emptyMap()
    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try { sample() } catch (e: Exception) { DebugLog.log("signals: sample failed ${e.message}") }
            handler.postDelayed(this, 5_000)
        }
    }

    fun start() {
        running = true
        DebugLog.log("signals: started; remote apps already installed: ${remoteAtStart.ifEmpty { setOf("none") }}")
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private fun sample() {
        val fg = foregroundPackage()
        val newRemote = installedRemoteApps() - remoteAtStart
        val s = linkedMapOf<String, Any>(
            "call_duration_min" to ((System.currentTimeMillis() - startedAt) / 60_000L).toInt(),
            "banking_app_foreground" to AppPackages.isBanking(fg),
            "remote_app_foreground" to AppPackages.isRemote(fg),
            "remote_app_installed_during_call" to newRemote.isNotEmpty(),
        )
        AppPackages.label(fg)?.let { s["foreground_app"] = it }
        newRemote.firstOrNull()?.let { s["installed_app"] = AppPackages.label(it) ?: it }
        if (s != last) {
            last = s
            DebugLog.log("signals: $s")
            send(s)
        }
    }

    /** Most recent app to come to the foreground in the last 10 minutes. */
    private fun foregroundPackage(): String? {
        val um = usage ?: return null
        val now = System.currentTimeMillis()
        val events = um.queryEvents(now - 10 * 60_000L, now)
        val e = UsageEvents.Event()
        var pkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) pkg = e.packageName
        }
        return pkg
    }

    private fun installedRemoteApps(): Set<String> {
        val pm = context.packageManager
        return AppPackages.REMOTE.keys.filter {
            try { pm.getPackageInfo(it, 0); true } catch (_: PackageManager.NameNotFoundException) { false }
        }.toSet()
    }

    companion object {
        fun hasUsageAccess(context: Context): Boolean {
            val ops = context.getSystemService(android.app.AppOpsManager::class.java)
            val mode = ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
            return mode == android.app.AppOpsManager.MODE_ALLOWED
        }
    }
}
