package com.thapp.gamebooster.infrastructure.system_apis

import android.app.NotificationManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class DndPolicyAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun currentFilter(): Int? =
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
        }.getOrNull()

    fun setWithUserGrantedPolicyAccess(filter: Int): Boolean {
        if (filter !in setOf(
            NotificationManager.INTERRUPTION_FILTER_ALL,
            NotificationManager.INTERRUPTION_FILTER_PRIORITY,
            NotificationManager.INTERRUPTION_FILTER_ALARMS,
            NotificationManager.INTERRUPTION_FILTER_NONE,
        )) return false
        return runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            if (!manager.isNotificationPolicyAccessGranted) return false
            manager.setInterruptionFilter(filter)
            manager.currentInterruptionFilter == filter
        }.getOrDefault(false)
    }
}
