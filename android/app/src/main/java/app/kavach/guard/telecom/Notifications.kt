package app.kavach.guard.telecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.telecom.Call
import android.telecom.VideoProfile
import app.kavach.guard.R
import app.kavach.guard.data.DebugLog
import app.kavach.guard.ui.InCallActivity

/**
 * Incoming-call notification with a full-screen intent (shown as heads-up when the phone is
 * in use), and the ongoing-call notification for the foreground service. Pattern from the
 * InCallService docs ("Showing the Incoming Call Notification").
 */
object Notifications {
    private const val CH_INCOMING = "incoming_calls"
    private const val CH_ONGOING = "ongoing_calls"
    private const val INCOMING_ID = 41
    const val ONGOING_ID = 42

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val incoming = NotificationChannel(CH_INCOMING, context.getString(R.string.channel_incoming), NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(true)
        }
        val ongoing = NotificationChannel(CH_ONGOING, context.getString(R.string.channel_ongoing), NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(incoming)
        nm.createNotificationChannel(ongoing)
    }

    private fun inCallIntent(context: Context, code: Int): PendingIntent {
        val i = Intent(context, InCallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun action(context: Context, act: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(context, code, Intent(context, CallActionReceiver::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE)

    fun showIncoming(context: Context, call: Call) {
        createChannels(context)
        val number = call.number()
        val who = CallRepo.nameLookup(number) ?: number.ifEmpty { context.getString(R.string.unknown_number) }
        val n = Notification.Builder(context, CH_INCOMING)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(context.getString(R.string.incoming_call))
            .setContentText(who)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setFullScreenIntent(inCallIntent(context, 1), true)
            .setContentIntent(inCallIntent(context, 2))
            .addAction(Notification.Action.Builder(null, context.getString(R.string.answer), action(context, CallActionReceiver.ANSWER, 3)).build())
            .addAction(Notification.Action.Builder(null, context.getString(R.string.reject), action(context, CallActionReceiver.REJECT, 4)).build())
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT // keep ringing
        context.getSystemService(NotificationManager::class.java).notify(INCOMING_ID, n)
    }

    fun cancelIncoming(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(INCOMING_ID)
    }

    fun openInCall(context: Context) {
        try {
            context.startActivity(Intent(context, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            DebugLog.log("could not open in-call screen: ${e.message}")
        }
    }

    fun ongoing(context: Context): Notification {
        createChannels(context)
        val protecting = CallRepo.protection.value.active
        return Notification.Builder(context, CH_ONGOING)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(context.getString(if (protecting) R.string.protecting_call else R.string.ongoing_call))
            .setContentIntent(inCallIntent(context, 5))
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.end_call), action(context, CallActionReceiver.HANGUP, 6)).build())
            .build()
    }

    fun refreshOngoing(context: Context) {
        try {
            context.getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing(context))
        } catch (_: SecurityException) { /* notifications not allowed */ }
    }
}

/** Answer / Reject / Hang up from the notification. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ringing = CallRepo.calls.firstOrNull { it.stateCompat() == Call.STATE_RINGING }
        when (intent.action) {
            ANSWER -> {
                ringing?.answer(VideoProfile.STATE_AUDIO_ONLY)
                Notifications.openInCall(context)
            }
            REJECT -> ringing?.reject(false, null)
            HANGUP -> CallRepo.calls.lastOrNull()?.disconnect()
        }
        Notifications.cancelIncoming(context)
    }

    companion object {
        const val ANSWER = "app.kavach.guard.ANSWER"
        const val REJECT = "app.kavach.guard.REJECT"
        const val HANGUP = "app.kavach.guard.HANGUP"
    }
}
