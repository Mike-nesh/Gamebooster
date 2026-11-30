package com.thapp.gamebooster.infrastructure.monetization

import com.thapp.gamebooster.ads.backend.RewardReceiptCache
import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiptStorageIdentifiersTest {
    @Test
    fun preservesEncryptedCacheFileAndAndroidKeyStoreAlias() {
        assertEquals("reward_receipt_v2.bin", RewardReceiptCache.FILE_NAME)
        assertEquals("gb_reward_receipt_cache_v2", AesReceiptVault.KEY_ALIAS)
        assertEquals(65_536, AesReceiptVault.MAX_ENVELOPE_BYTES)
    }
}
