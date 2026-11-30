package com.thapp.gamebooster.core.net

/**
 * Trusted flow classification supplied only AFTER UID/package policy
 * admission. No network class can be inferred from a port or IP address.
 *
 * BLOCKed packets never enter a network relay; the full TUN dispatcher
 * handles them locally. THROTTLE is charged only to its exact verified UID.
 */
sealed interface FlowQosClass {
    data object Denied : FlowQosClass
    /** Only for an explicitly BLOCKed UID verified against the OS. */
    data object Blocked : FlowQosClass
    data object Unmetered : FlowQosClass

    data class Limited(val uid: Int) : FlowQosClass {
        init {
            require(uid >= UidBandwidthLimiter.FIRST_APP_UID)
        }
    }
}
