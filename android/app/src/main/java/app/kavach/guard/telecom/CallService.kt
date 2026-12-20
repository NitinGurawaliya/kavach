package app.kavach.guard.telecom

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import app.kavach.guard.data.DebugLog

/** Foreground service of type phoneCall while any call is active (keeps protection alive). */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(Notifications.ONGOING_ID, Notifications.ongoing(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
        } catch (e: Exception) {
            DebugLog.log("foreground service failed: ${e.javaClass.simpleName} ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, CallService::class.java))
            } catch (e: Exception) {
                DebugLog.log("could not start call service: ${e.javaClass.simpleName} ${e.message}")
            }
        }

        fun update(context: Context) {
            if (CallRepo.calls.isNotEmpty()) Notifications.refreshOngoing(context)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CallService::class.java))
        }
    }
}
