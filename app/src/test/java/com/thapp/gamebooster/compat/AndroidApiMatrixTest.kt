package com.thapp.gamebooster.compat

import android.os.Build
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34, 37])
class AndroidApiMatrixTest {
    @Test fun dateApiAndSdkRangeAreValid() {
        assertTrue(Build.VERSION.SDK_INT in 24..37)
        assertTrue(LocalDate.parse("2026-11-17").year == 2026)
    }
}
