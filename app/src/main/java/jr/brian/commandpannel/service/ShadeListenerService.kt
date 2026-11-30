package jr.brian.commandpannel.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import jr.brian.commandpannel.system.SystemShadeRepository

/**
 * The System Shade's notification listener (#117). The system binds it once notification access is allowed (by root,
 * [jr.brian.commandpannel.privileged.PermissionGranter.ensureNotificationListener], or by the user). It only passes
 * events on: [SystemShadeRepository] decides what to read and when. While the shade is off, the repository revokes
 * the access it granted or asks the system to unbind this service, so nothing arrives.
 */
class ShadeListenerService : NotificationListenerService() {

    private val repository get() = SystemShadeRepository.get(applicationContext)

    override fun onListenerConnected() = repository.onListenerConnected(this)

    override fun onListenerDisconnected() = repository.onListenerDisconnected(this)

    override fun onNotificationPosted(sbn: StatusBarNotification?) = repository.onNotificationsChanged()

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = repository.onNotificationsChanged()

    override fun onDestroy() {
        repository.onListenerDisconnected(this)
        super.onDestroy()
    }
}
