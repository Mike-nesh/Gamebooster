package com.thapp.gamebooster.domain.models

data class VipEntitlement(
    val expiresAtMillis: Long,
    val verifiedAtMillis: Long,
    val receiptIdentifier: String,
) {
    init {
        require(expiresAtMillis >= 0L)
        require(verifiedAtMillis >= 0L)
        require(receiptIdentifier.isNotBlank())
    }

    fun isActiveAt(trustedNowMillis: Long): Boolean =
        trustedNowMillis >= verifiedAtMillis && trustedNowMillis < expiresAtMillis
}
