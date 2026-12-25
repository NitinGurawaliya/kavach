package app.kavach.guard.telecom

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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

    /**
     * @param silent the parent pressed a volume key: keep the notification, stop the ringing
     * @param plain without Android's call style. Android 15 can throw a call-style notification away
     *   without telling the app ("Cannot fix notification" in its log), and then the phone never rings.
     *   So this checks shortly after, and sends the plain one if it is missing.
     */
    fun showIncoming(context: Context, call: Call, silent: Boolean = false, plain: Boolean = Build.VERSION.SDK_INT < 31) {
        createChannels(context)
        val number = call.number()
        val who = CallRepo.nameLookup(number) ?: number.ifEmpty { context.getString(R.string.unknown_number) }
        val answer = action(context, CallActionReceiver.ANSWER, 3)
        val reject = action(context, CallActionReceiver.REJECT, 4)
        val b = Notification.Builder(context, if (silent) CH_ONGOING else CH_INCOMING)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(who)
            .setContentText(context.getString(R.string.incoming_call))
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setFullScreenIntent(inCallIntent(context, 1), true)
            .setContentIntent(inCallIntent(context, 2))
        if (!plain) {
            b.setStyle(Notification.CallStyle.forIncomingCall(Person.Builder().setName(who).setImportant(true).build(), reject, answer))
        } else {
            b.addAction(Notification.Action.Builder(null, context.getString(R.string.answer), answer).build())
            b.addAction(Notification.Action.Builder(null, context.getString(R.string.reject), reject).build())
        }
        val n = b.build()
        if (!silent) n.flags = n.flags or Notification.FLAG_INSISTENT // keep ringing
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.notify(INCOMING_ID, n)
            DebugLog.log("incoming notification: sent, allowed=${nm.areNotificationsEnabled()} plain=$plain silent=$silent")
            if (!plain) Handler(Looper.getMainLooper()).postDelayed({
                val ringing = call in CallRepo.calls && call.stateCompat() == Call.STATE_RINGING
                if (ringing && nm.activeNotifications.none { it.id == INCOMING_ID }) {
                    DebugLog.log("incoming notification: Android dropped it")
                    showIncoming(context, call, silenced, plain = true)
                }
            }, 400)
        } catch (e: RuntimeException) {
            DebugLog.log("incoming notification: ${e.javaClass.simpleName} ${e.message}")
        }
        silenced = silent
    }

    private var silenced = false

    /** Stop the ringing. False if nothing is ringing, so the volume key keeps its normal job. */
    fun silence(context: Context): Boolean {
        val call = CallRepo.calls.firstOrNull { it.stateCompat() == Call.STATE_RINGING } ?: return false
        if (silenced) return false
        showIncoming(context, call, silent = true)
        return true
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
            HANGUP -> CallRepo.tiles().firstOrNull()?.let { CallRepo.hangUp(it) }
        }
        Notifications.cancelIncoming(context)
    }

    companion object {
        const val ANSWER = "app.kavach.guard.ANSWER"
        const val REJECT = "app.kavach.guard.REJECT"
        const val HANGUP = "app.kavach.guard.HANGUP"
    }
}
