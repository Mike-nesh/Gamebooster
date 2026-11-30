package com.thapp.gamebooster.core.util

import com.thapp.gamebooster.core.result.AppError
import com.thapp.gamebooster.core.result.OperationResult

object RangeValidator {

    const val MIN_RESOLUTION_SCALE_PERCENT = 50
    const val MAX_RESOLUTION_SCALE_PERCENT = 100

    const val MIN_SAFE_DENSITY_DPI = 120
    const val MAX_SAFE_DENSITY_DPI = 640

    const val MIN_TARGET_FPS = 30
    const val MAX_TARGET_FPS = 240

    const val MIN_ZRAM_MB = 64
    const val MAX_ZRAM_MB = 8192

    fun validateResolutionScale(scalePercent: Int) = validate(
        AppError.RangeField.RESOLUTION_SCALE, scalePercent, MIN_RESOLUTION_SCALE_PERCENT, MAX_RESOLUTION_SCALE_PERCENT,
    )

    fun validateDensityDpi(dpi: Int) = validate(AppError.RangeField.DENSITY_DPI, dpi, MIN_SAFE_DENSITY_DPI, MAX_SAFE_DENSITY_DPI)

    fun validateTargetFps(fps: Int) = validate(AppError.RangeField.TARGET_FPS, fps, MIN_TARGET_FPS, MAX_TARGET_FPS)

    fun validateZramSizeMb(sizeMb: Int) = validate(AppError.RangeField.ZRAM_MB, sizeMb, MIN_ZRAM_MB, MAX_ZRAM_MB)

    private fun validate(field: AppError.RangeField, value: Int, minimum: Int, maximum: Int): OperationResult<Int> =
        if (value in minimum..maximum) OperationResult.Success(value)
        else OperationResult.Failure(AppError.InvalidInput(field, value, minimum, maximum))
}
