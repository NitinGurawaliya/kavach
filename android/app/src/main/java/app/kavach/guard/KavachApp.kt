package app.kavach.guard

import android.app.Application
import app.kavach.guard.data.DebugLog
import app.kavach.guard.data.Prefs
import app.kavach.guard.telecom.CallRepo
import app.kavach.guard.telecom.Notifications

class KavachApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DebugLog.init(this)
        Notifications.createChannels(this)
        CallRepo.kavachLine = Prefs(this).kavachLine
    }
}
