package com.thapp.gamebooster.monitor.profiling

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.ProfilingManager
import android.os.ProfilingResult
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Optional local diagnostic capture. No capture and no data upload without
 * explicit diagnostics opt-in from the caller. Only API 35+ is supported.
 */
object GameboosterSystemProfiler {
    fun requestTrace(
        context: Context,
        diagnosticsOptIn: Boolean,
        onComplete: (successful: Boolean, localFilePath: String?) -> Unit,
    ): Boolean {
        if (!diagnosticsOptIn || Build.VERSION.SDK_INT < 35) return false
        return Api35.request(context, onComplete)
    }

    @RequiresApi(35)
    private object Api35 {
        fun request(
            context: Context,
            onComplete: (Boolean, String?) -> Unit,
        ): Boolean {
            val service = context.getSystemService(ProfilingManager::class.java)
                ?: return false
            return runCatching {
                service.requestProfiling(
                    ProfilingManager.PROFILING_TYPE_SYSTEM_TRACE,
                    Bundle.EMPTY,
                    "gamebooster-trace",
                    null,
                    ContextCompat.getMainExecutor(context),
                ) { result ->
                    onComplete(
                        result.errorCode == ProfilingResult.ERROR_NONE,
                        result.resultFilePath.takeIf {
                            result.errorCode == ProfilingResult.ERROR_NONE
                        },
                    )
                }
                true
            }.getOrElse {
                onComplete(false, null)
                false
            }
        }
    }
}
