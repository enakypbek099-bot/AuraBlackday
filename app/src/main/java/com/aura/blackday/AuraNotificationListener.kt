package com.aura.blackday

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Читает входящие уведомления и кладёт их в MarqueeQueue для бегущей строки в игре. */
class AuraNotificationListener : NotificationListenerService() {

    override fun onCreate() {
        super.onCreate()
        PrefsStore.init(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        PrefsStore.init(this)
        if (!PrefsStore.marqueeOn) return
        if (n.packageName == packageName || n.isOngoing) return

        val nt = n.notification ?: return
        if (nt.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        when (nt.category) {
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM -> return
        }

        val ex = nt.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty().trim()
        if (title.isEmpty() && text.isEmpty()) return

        val body = if (title.isNotEmpty() && text.isNotEmpty()) "$title: $text" else title + text
        val pm = packageManager
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(n.packageName, 0)).toString() }
            .getOrDefault(n.packageName)

        MarqueeQueue.push(MarqueeMsg(MarqueeQueue.kindOf(n.packageName), label, body.take(140)))
    }
}
