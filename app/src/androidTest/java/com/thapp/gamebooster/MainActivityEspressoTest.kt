package com.thapp.gamebooster

import android.R
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Main screen smoke test. Does not change Android settings or request root access. */
@RunWith(AndroidJUnit4::class)
class MainActivityEspressoTest {
    @get:Rule val activityRule = ActivityScenarioRule(MainActivity::class.java)

    @Test fun mainActivityDisplaysItsRootContent() {
        onView(withId(R.id.content)).check(matches(isDisplayed()))
    }
}
