package com.smsorganizer

import android.app.Application
import com.smsorganizer.relay.RelaySettings
import com.smsorganizer.sms.Notifier

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        if (RelaySettings.enabled(this)) RelaySettings.start(this)
    }
}
