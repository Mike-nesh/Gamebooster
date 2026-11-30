package com.thapp.gamebooster.infrastructure.system_apis

import android.os.Build
import android.view.Surface
import javax.inject.Inject

class DisplayFrameRateAdapter @Inject constructor() {
    fun requestFrameRate(surface: Surface, framesPerSecond: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            !framesPerSecond.isFinite() || framesPerSecond < 0f || framesPerSecond > 360f ||
            !surface.isValid
        ) return false
        return runCatching {
            surface.setFrameRate(
                framesPerSecond,
                Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
            )
        }.isSuccess
    }
}
