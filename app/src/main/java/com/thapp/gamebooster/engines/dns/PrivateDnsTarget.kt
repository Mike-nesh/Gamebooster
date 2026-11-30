package com.thapp.gamebooster.engines.dns

/** One definition for the value we write and the value we must read back. */
internal object PrivateDnsTarget {
    private val hostname = Regex(
        "^([a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)(\\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)+$",
    )

    fun isValidHostname(value: String): Boolean = value.length in 4..253 && hostname.matches(value)

    fun specifier(mode: PrivateDnsMode, requested: String?): String? =
        if (mode == PrivateDnsMode.HOSTNAME) requested?.trim() else null

    fun matches(state: PrivateDnsState, mode: PrivateDnsMode, specifier: String?): Boolean =
        state.readable && mode != PrivateDnsMode.UNKNOWN && state.mode == mode &&
            state.rawSpecifierValue == specifier &&
            (if (mode == PrivateDnsMode.HOSTNAME) specifier?.let(::isValidHostname) == true else specifier == null)
}
