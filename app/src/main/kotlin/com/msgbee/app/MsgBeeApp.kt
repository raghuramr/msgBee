package com.msgbee.app

import android.app.Application
import com.msgbee.app.data.Prefs
import com.msgbee.app.data.Repository
import com.msgbee.app.sms.Messenger
import com.msgbee.app.sms.Notifications

/** The few long-lived objects, created once per process. */
class MsgBeeApp : Application() {
    val prefs by lazy { Prefs(this) }
    val repository by lazy { Repository(this, prefs) }
    val messenger by lazy { Messenger(this, prefs) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
    }
}

val android.content.Context.bee get() = applicationContext as MsgBeeApp
