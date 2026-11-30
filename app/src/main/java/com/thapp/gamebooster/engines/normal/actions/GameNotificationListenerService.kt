package com.thapp.gamebooster.engines.normal.actions

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.thapp.gamebooster.engines.normal.storage.NormalPreferencesStore
import com.thapp.gamebooster.engines.whitelist.NeverOptimizeList
import com.thapp.gamebooster.session.GameSessionManager
import com.thapp.gamebooster.session.SessionState
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class GameNotificationListenerService : NotificationListenerService() {
    @Inject lateinit var sessions: GameSessionManager
    @Inject lateinit var whitelist: NeverOptimizeList
    @Inject lateinit var store: NormalPreferencesStore

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn ?: return
        if (!store.getBoolean(KEY_HIDE_NOTIFICATIONS, false)) return
        val active = sessions.sessionState.value as? SessionState.Active ?: return
        val pkg = notification.packageName ?: return
        if (pkg == active.packageName || whitelist.isExempt(pkg) || notification.isOngoing) return
        runCatching { cancelNotification(notification.key) }
    }

    companion object {
        const val KEY_HIDE_NOTIFICATIONS = "normal_n2_hide_notifications"

        fun isPermissionGranted(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            val component = ComponentName(context, GameNotificationListenerService::class.java).flattenToString()
            return flat.split(":").any { it.equals(component, ignoreCase = true) }
        }
    }
}
