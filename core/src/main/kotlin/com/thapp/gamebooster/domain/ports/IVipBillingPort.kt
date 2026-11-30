package com.thapp.gamebooster.domain.ports

import com.thapp.gamebooster.domain.models.VipEntitlement

interface IVipBillingPort {
    suspend fun currentVerifiedEntitlement(): VipEntitlement?
    suspend fun confirmRewardReceipt(receiptIdentifier: String): VipEntitlement?
}
