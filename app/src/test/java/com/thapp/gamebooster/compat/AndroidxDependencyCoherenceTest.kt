package com.thapp.gamebooster.compat

import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Navigation 2.10+ links against Lifecycle 2.11's ViewModelStoreProvider.
 * Catches Gradle resolutionStrategy.force() downgrading the runtime classpath
 * even when compileClasspath accepts newer transitive AndroidX versions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34, 37])
class AndroidxDependencyCoherenceTest {
    @Test
    fun navigationRequiredLifecycleClassIsPackaged() {
        assertNotNull(Class.forName("androidx.lifecycle.viewmodel.ViewModelStoreProvider"))
    }
}
