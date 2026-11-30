package com.thapp.gamebooster.infrastructure.system_apis

import android.content.Context
import android.os.Process
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class HiddenBinderReflectionAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun hasSystemUid(): Boolean = Process.myUid() == Process.SYSTEM_UID

    fun canAccessHiddenActivityManager(): Boolean =
        hasSystemUid() && context.packageName == "android"
}
