package com.thapp.gamebooster.ads.bridge

import com.google.android.ump.ConsentInformation
import com.thapp.gamebooster.ads.PrivacyConsentStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class UmpConsentPolicyTest {
    @Test fun unknownRequiredOrFutureStatusesNeverBecomeConsent() {
        for (status in listOf(ConsentInformation.ConsentStatus.UNKNOWN,
            ConsentInformation.ConsentStatus.REQUIRED, 999)) {
            assertEquals(PrivacyConsentStatus.UNKNOWN, UmpConsentPolicy.resolve(status, false))
            assertEquals(PrivacyConsentStatus.UNKNOWN, UmpConsentPolicy.resolve(status, true))
        }
    }

    @Test fun sdkReadinessIsRequiredEvenForObtainedConsent() {
        assertEquals(PrivacyConsentStatus.UNKNOWN,
            UmpConsentPolicy.resolve(ConsentInformation.ConsentStatus.OBTAINED, false))
        assertEquals(PrivacyConsentStatus.OBTAINED,
            UmpConsentPolicy.resolve(ConsentInformation.ConsentStatus.OBTAINED, true))
        assertEquals(PrivacyConsentStatus.NOT_REQUIRED,
            UmpConsentPolicy.resolve(ConsentInformation.ConsentStatus.NOT_REQUIRED, true))
    }
}
