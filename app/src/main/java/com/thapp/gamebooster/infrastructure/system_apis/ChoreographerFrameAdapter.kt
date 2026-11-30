package com.thapp.gamebooster.infrastructure.system_apis

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import javax.inject.Inject
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class ChoreographerFrameAdapter @Inject constructor() {
    fun observeOwnUiFrames(): Flow<Long> = callbackFlow {
        val handler = Handler(Looper.getMainLooper())
        var choreographer: Choreographer? = null
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (trySend(frameTimeNanos).isSuccess) {
                    choreographer?.postFrameCallback(this)
                }
            }
        }
        handler.post {
            choreographer = Choreographer.getInstance()
            choreographer?.postFrameCallback(callback)
        }
        awaitClose {
            handler.post { choreographer?.removeFrameCallback(callback) }
        }
    }
}
