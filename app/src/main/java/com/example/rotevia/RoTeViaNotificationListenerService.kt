package com.example.rotevia

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.domain.rotevia.RoTeViaLocalStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

data class CapturedNotification(
    val packageName: String,
    val title: String,
    val text: String,
    val timestampMs: Long
)

/**
 * Strictly blacklist-filtered notification listener for Layer 1 (`rotevia_native` `read_notifications`).
 */
class RoTeViaNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        refreshFromActiveNotifications()
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val statusBarNotification = sbn ?: return
        val pkg = statusBarNotification.packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return
        val localStore = RoTeViaLocalStore.getInstance(applicationContext)
        if (localStore.isPackageBlacklisted(pkg)) {
            return
        }
        val extras = statusBarNotification.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        recordNotification(
            CapturedNotification(
                packageName = pkg,
                title = title,
                text = text,
                timestampMs = statusBarNotification.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
        )
    }

    private fun refreshFromActiveNotifications() {
        val localStore = RoTeViaLocalStore.getInstance(applicationContext)
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        active.forEach { sbn ->
            val pkg = sbn.packageName?.trim().orEmpty()
            if (pkg.isNotEmpty() && !localStore.isPackageBlacklisted(pkg)) {
                val extras = sbn.notification?.extras ?: return@forEach
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                    ?.toString()?.trim().orEmpty()
                if (title.isNotEmpty() || text.isNotEmpty()) {
                    recordNotification(
                        CapturedNotification(
                            packageName = pkg,
                            title = title,
                            text = text,
                            timestampMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                    )
                }
            }
        }
    }

    companion object {
        private const val MAX_BUFFER = 40
        private val buffer = CopyOnWriteArrayList<CapturedNotification>()
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isPermissionEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?: return false
            val target = ComponentName(context, RoTeViaNotificationListenerService::class.java).flattenToString()
            return flat.split(':').any { it.equals(target, ignoreCase = true) || it.contains(context.packageName) }
        }

        fun recordNotification(entry: CapturedNotification) {
            buffer.add(0, entry)
            while (buffer.size > MAX_BUFFER) {
                buffer.removeAt(buffer.size - 1)
            }
        }

        fun clearBuffer() {
            buffer.clear()
        }

        fun getRecentNotificationsFiltered(blacklist: Set<String>): List<CapturedNotification> {
            val lowerBlacklist = blacklist.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            return buffer.filter { entry ->
                entry.packageName.trim().lowercase() !in lowerBlacklist
            }
        }
    }
}
