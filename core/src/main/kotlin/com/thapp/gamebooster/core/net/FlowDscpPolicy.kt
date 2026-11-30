package com.thapp.gamebooster.core.net

/**
 * A protected socket may optionally request a best-effort CS1/LE-class
 * hint for VERIFIED background/THROTTLE traffic only.
 *
 * No DSCP hint is ever assigned for unmetered/game traffic. The hint
 * does NOT guarantee Wi-Fi WMM, modem priorities, QoS or a smaller ping:
 * routers and OEM drivers may ignore or rewrite traffic class.
 *
 * This helper never modifies system-wide interfaces or socket defaults.
 */
object FlowDscpPolicy {
    const val BACKGROUND_CS1_TOS = 0x20

    fun socketHint(
        classification: FlowQosClass,
        userOptedIn: Boolean,
    ): Int? = when {
        !userOptedIn -> null
        classification is FlowQosClass.Limited -> BACKGROUND_CS1_TOS
        else -> null
    }
}
