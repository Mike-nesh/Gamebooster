package com.thapp.gamebooster.core.result

sealed interface AppError {

    val message: String

    val cause: Throwable?

    data class PermissionMissing(
        override val message: String,
        val permission: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class PrivilegedUnavailable(
        override val message: String,
        val requiredMode: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class NotSupported(
        override val message: String,
        val feature: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class CommandFailed(
        override val message: String,
        val command: String,
        val exitCode: Int,
        val stderr: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class VerificationFailed(
        override val message: String,
        val expected: String,
        val observed: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class Timeout(
        override val message: String,
        val timeoutMillis: Long,
        override val cause: Throwable? = null,
    ) : AppError

    enum class RangeField { RESOLUTION_SCALE, DENSITY_DPI, TARGET_FPS, ZRAM_MB }

    data class InvalidInput(
        val field: RangeField,
        val value: Int,
        val minimum: Int,
        val maximum: Int,
        override val cause: Throwable? = null,
    ) : AppError {
        override val message: String get() = "${this.field.name}=$value [$minimum..$maximum]"
    }

    data class Cancelled(
        override val message: String,
        override val cause: Throwable? = null,
    ) : AppError

    data class Unknown(
        override val message: String,
        override val cause: Throwable? = null,
    ) : AppError
}
