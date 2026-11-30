package com.thapp.gamebooster.infrastructure.system_apis

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class DhizukuSuspendedAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun isPolicyOwner(): Boolean {
        return runCatching {
            val manager = context.getSystemService(DevicePolicyManager::class.java) ?: return false
            manager.isDeviceOwnerApp(context.packageName) || manager.isProfileOwnerApp(context.packageName)
        }.getOrDefault(false)
    }

    fun suspendPackages(
        admin: ComponentName,
        packages: Set<String>,
        suspended: Boolean,
    ): Set<String>? {
        if (!isPolicyOwner() || admin.packageName != context.packageName ||
            packages.isEmpty() || packages.any { it.isBlank() || it == context.packageName }
        ) return null
        return runCatching {
            val manager = context.getSystemService(DevicePolicyManager::class.java) ?: return null
            manager.setPackagesSuspended(admin, packages.toTypedArray(), suspended).toSet()
        }.getOrNull()
    }
}
