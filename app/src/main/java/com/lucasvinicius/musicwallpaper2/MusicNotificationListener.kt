package com.lucasvinicius.musicwallpaper2

import android.service.notification.NotificationListenerService

class MusicNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        AodTriggerController.attach(this, "notification_listener")
    }

    override fun onListenerDisconnected() {
        AodTriggerController.detach("notification_listener")
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        AodTriggerController.detach("notification_listener")
        super.onDestroy()
    }
}
