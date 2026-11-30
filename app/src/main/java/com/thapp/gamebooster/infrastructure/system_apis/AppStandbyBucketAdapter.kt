package com.thapp.gamebooster.infrastructure.system_apis

import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class AppStandbyBucketAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun readOwnBucket(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket
        }.getOrNull()
    }

    fun isOtherAppInactive(packageName: String): Boolean? {
        if (packageName.isBlank()) return null
        return runCatching {
            context.getSystemService(UsageStatsManager::class.java)?.isAppInactive(packageName)
        }.getOrNull()
    }

    fun isRestrictedBucketAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
}
