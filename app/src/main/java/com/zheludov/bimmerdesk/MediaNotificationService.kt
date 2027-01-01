// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class MediaNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaManager.init(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        MediaManager.refreshSessions(applicationContext)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        MediaManager.refreshSessions(applicationContext)
    }
}