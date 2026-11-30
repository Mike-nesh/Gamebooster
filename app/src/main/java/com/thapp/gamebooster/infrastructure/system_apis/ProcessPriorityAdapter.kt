package com.thapp.gamebooster.infrastructure.system_apis

import android.os.Process
import javax.inject.Inject

class ProcessPriorityAdapter @Inject constructor() {
    fun raiseCallingThreadForDisplay(): Boolean =
        runCatching {
            Process.setThreadPriority(Process.myTid(), Process.THREAD_PRIORITY_DISPLAY)
        }.isSuccess

    fun restoreCallingThreadDefault(): Boolean =
        runCatching {
            Process.setThreadPriority(Process.myTid(), Process.THREAD_PRIORITY_DEFAULT)
        }.isSuccess
}
