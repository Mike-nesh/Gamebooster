package com.thapp.gamebooster.privileged.command

object CommandValidator {

    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    private val RESOLUTION_REGEX = Regex("^\\d{3,5}x\\d{3,5}$")
    private val DENSITY_REGEX = Regex("^\\d{3,4}$")
    private val UID_REGEX = Regex("^\\d{1,7}$")
    private val DNS_MODE_REGEX = Regex("^(off|opportunistic|hostname)$")
    private val HOSTNAME_REGEX = Regex(
        "^([a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)(\\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)+$",
    )
    private val TOUCH_TIMEOUT_KEY_REGEX = Regex("^(multi_press_timeout|long_press_timeout|key_tap_duration_threshold|key_tap_duration)$")
    private val ANGLE_DRIVER_VALUE_REGEX = Regex("^(angle|native|default)$")
    private val HWUI_RENDERER_REGEX = Regex("^(skiavk|skiagl|opengl)$")
    private val DOWNSCALE_FACTOR_REGEX = Regex("^(0\\.5|0\\.6|0\\.7|0\\.75|0\\.8|0\\.85|0\\.9|disable)$")
    private val STANDBY_BUCKET_REGEX = Regex("^(active|working_set|frequent|rare|restricted)$")
    private val APPOPS_OP_REGEX = Regex(
        "^(RUN_IN_BACKGROUND|RUN_ANY_IN_BACKGROUND|WAKE_LOCK|RECEIVE_BOOT_COMPLETED|POST_NOTIFICATION|RECORD_AUDIO|ACCESS_FINE_LOCATION)$",
    )
    private val APPOPS_MODE_REGEX = Regex("^(allow|ignore|deny|default)$")
    private val ZRAM_ALGO_REGEX = Regex("^(lz4|zstd|lzo|lzo-rle|deflate)$")
    private val TCP_CONGESTION_REGEX = Regex("^(bbr|westwood|cubic|reno)$")
    private val THP_MODE_REGEX = Regex("^(always|madvise|never)$")
    private val HEX_CPU_MASK_REGEX = Regex("^[0-9a-fA-F]{1,8}$")

    fun validateResolution(value: String): Boolean =
        value.length in 7..11 && RESOLUTION_REGEX.matches(value)

    fun validateDensity(value: String): Boolean =
        DENSITY_REGEX.matches(value) && value.toIntOrNull() in 120..1000

    fun validateUid(value: String): Boolean =
        UID_REGEX.matches(value)

    fun validatePackage(value: String): Boolean =
        value.length in 3..255 && PACKAGE_REGEX.matches(value)

    fun validatePrivateDnsMode(value: String): Boolean =
        DNS_MODE_REGEX.matches(value)

    fun validateHostname(value: String): Boolean =
        value.length in 4..253 && HOSTNAME_REGEX.matches(value.trim())

    fun validatePackageNotOwn(packageName: String, ownPackage: String): Boolean =
        validatePackage(packageName) && packageName != ownPackage

    fun validateTouchTimeoutMillis(timeoutMillis: Int): Boolean =
        timeoutMillis in MIN_TOUCH_TIMEOUT_MILLIS..MAX_TOUCH_TIMEOUT_MILLIS

    fun validateTouchSettingKey(key: String): Boolean =
        TOUCH_TIMEOUT_KEY_REGEX.matches(key)

    fun validateAngleDriverValue(driver: String): Boolean =
        ANGLE_DRIVER_VALUE_REGEX.matches(driver)

    fun validateHwuiRenderer(renderer: String): Boolean =
        HWUI_RENDERER_REGEX.matches(renderer)

    fun validateDownscaleFactor(factor: String): Boolean =
        DOWNSCALE_FACTOR_REGEX.matches(factor)

    fun validateStandbyBucket(bucket: String): Boolean =
        STANDBY_BUCKET_REGEX.matches(bucket)

    fun validateAppOp(op: String): Boolean =
        APPOPS_OP_REGEX.matches(op)

    fun validateAppOpMode(mode: String): Boolean =
        APPOPS_MODE_REGEX.matches(mode)

    fun validateRefreshRateHz(hz: Float): Boolean =
        !hz.isNaN() && hz in 24f..240f

    fun validateUserRotation(rotation: Int): Boolean =
        rotation in 0..3

    fun validateAnimationScale(scale: Float): Boolean =
        !scale.isNaN() && scale in 0f..5f

    fun validateScreenTimeoutMillis(timeoutMillis: Int): Boolean =
        timeoutMillis in 15_000..1_800_000

    fun validateBrightnessValue(brightness: Int): Boolean =
        brightness in 1..255

    fun validateZramAlgorithm(algo: String): Boolean =
        ZRAM_ALGO_REGEX.matches(algo.trim())

    fun validateTcpCongestion(algo: String): Boolean =
        TCP_CONGESTION_REGEX.matches(algo.trim())

    fun validateThpMode(mode: String): Boolean =
        THP_MODE_REGEX.matches(mode.trim())

    fun validateHexMask(mask: String): Boolean =
        HEX_CPU_MASK_REGEX.matches(mask.trim())

    fun validateRenicePriority(priority: Int): Boolean =
        priority in -20..19

    fun validateChargeThresholdPercent(percent: Int): Boolean =
        percent in 50..100

    fun rejectInjection(raw: String): Boolean {
        if (raw.any { ch -> ch == '\n' || ch == '\r' || ch == '\u0000' }) return true
        val forbidden = listOf(";", "&&", "||", "`", "$(", ">", "<", "|", "&")
        return forbidden.any { token -> raw.contains(token) }
    }

    const val MIN_TOUCH_TIMEOUT_MILLIS = 100
    const val MAX_TOUCH_TIMEOUT_MILLIS = 4000
    const val MIN_SAFE_TOUCH_TIMEOUT_MILLIS = 200
}
