package com.thapp.gamebooster.infrastructure.system_apis

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android Dynamic Performance Framework hints are available on API 31+.
 * The public adapter is loadable on API 24; the missing platform types are
 * isolated in the runtime-gated Api31 implementation.
 */
@Singleton
class AdpfHintSessionAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private var session: Any? = null

    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { Api31.isSupported(context) }.getOrDefault(false)

    val isSessionActive: Boolean
        get() = synchronized(this) { session != null }

    @Synchronized
    fun createSession(threadIds: IntArray, targetNanos: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            threadIds.isEmpty() || threadIds.any { it <= 0 } ||
            targetNanos <= 0L) return false
        closeSession()
        return runCatching {
            Api31.create(context, threadIds, targetNanos)
        }.getOrNull()?.let {
            session = it
            true
        } ?: false
    }

    @Synchronized
    fun reportActualWorkDuration(durationNanos: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            durationNanos <= 0L) return false
        val current = session ?: return false
        return runCatching { Api31.report(current, durationNanos) }.isSuccess
    }

    @Synchronized
    fun updateTargetDuration(durationNanos: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            durationNanos <= 0L) return false
        val current = session ?: return false
        return runCatching { Api31.update(current, durationNanos) }.isSuccess
    }

    @Synchronized
    fun closeSession() {
        val current = session
        session = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && current != null)
            runCatching { Api31.close(current) }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object Api31 {
        fun isSupported(context: Context): Boolean =
            context.getSystemService(PerformanceHintManager::class.java) != null

        fun create(context: Context, ids: IntArray, target: Long): Any? =
            context.getSystemService(PerformanceHintManager::class.java)
                ?.createHintSession(ids, target)

        fun report(session: Any, duration: Long) {
            (session as PerformanceHintManager.Session).reportActualWorkDuration(duration)
        }

        fun update(session: Any, duration: Long) {
            (session as PerformanceHintManager.Session).updateTargetWorkDuration(duration)
        }

        fun close(session: Any) {
            (session as PerformanceHintManager.Session).close()
        }
    }
}
