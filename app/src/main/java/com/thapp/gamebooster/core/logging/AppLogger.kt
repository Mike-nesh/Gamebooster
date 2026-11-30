package com.thapp.gamebooster.core.logging

import android.util.Log
import com.thapp.gamebooster.BuildConfig
import javax.inject.Inject
import javax.inject.Singleton

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

data class LogEntry(
    val timestampMillis: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
)

@Singleton
class AppLogger @Inject constructor() {

    private val lock = Any()
    private val ringBuffer = ArrayDeque<LogEntry>(MAX_BUFFER_ENTRIES)

    fun d(tag: String, message: String) {
        record(LogLevel.DEBUG, tag, message, null)
    }

    fun i(tag: String, message: String) {
        record(LogLevel.INFO, tag, message, null)
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        record(LogLevel.WARN, tag, message, throwable)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        record(LogLevel.ERROR, tag, message, throwable)
    }

    fun recentEntries(): List<LogEntry> = synchronized(lock) {
        ringBuffer.toList()
    }

    fun clear() = synchronized(lock) {
        ringBuffer.clear()
    }

    private fun record(
        level: LogLevel,
        tag: String,
        message: String,
        throwable: Throwable?,
    ) {
        val safeTag = "$GLOBAL_PREFIX:$tag".take(MAX_TAG_LENGTH)
        val fullMessage = if (throwable != null) {
            "$message (${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()})"
        } else {
            message
        }

        synchronized(lock) {
            if (ringBuffer.size >= MAX_BUFFER_ENTRIES) {
                ringBuffer.removeFirst()
            }
            ringBuffer.addLast(
                LogEntry(
                    timestampMillis = System.currentTimeMillis(),
                    level = level,
                    tag = safeTag,
                    message = fullMessage,
                ),
            )
        }

        if (BuildConfig.DEBUG) {
            when (level) {
                LogLevel.DEBUG -> Log.d(safeTag, message, throwable)
                LogLevel.INFO -> Log.i(safeTag, message, throwable)
                LogLevel.WARN -> Log.w(safeTag, message, throwable)
                LogLevel.ERROR -> Log.e(safeTag, message, throwable)
            }
        }
    }

    private companion object {
        const val GLOBAL_PREFIX = "GB"
        const val MAX_TAG_LENGTH = 23
        const val MAX_BUFFER_ENTRIES = 120
    }
}
