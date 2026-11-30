package com.thapp.gamebooster.session.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisibleActivityTrackerTest {
    @Test fun olderInstanceStopDoesNotBecomeAConfidentRemovalOfTheNewInstance() {
        val tracker = VisibleActivityTracker()
        tracker.resumed("game", "game/Main", 10L)
        tracker.paused("game/Main")
        tracker.resumed("game", "game/Main", 20L)
        tracker.stopped("game/Main")
        assertTrue(tracker.hasAmbiguousVisibility("game"))
        assertNull(tracker.foreground())
        assertFalse(tracker.isVisible("game")) // Unknown is not presented as confirmed visible.
    }

    @Test fun ordinaryPauseKeepsVisibilityUntilStop() {
        val tracker = VisibleActivityTracker()
        tracker.resumed("game", "game/Main", 10L)
        tracker.paused("game/Main")
        assertTrue(tracker.isVisible("game"))
        assertNull(tracker.foreground())
        tracker.stopped("game/Main")
        assertFalse(tracker.isVisible("game"))
        assertFalse(tracker.hasAmbiguousVisibility("game"))
    }

    @Test fun ambiguousOldComponentDoesNotHideAFreshResumeFromAnotherPackage() {
        val tracker = VisibleActivityTracker()
        tracker.resumed("old", "old/Main", 10L)
        tracker.stopped("old/Main")
        tracker.resumed("new", "new/Main", 20L)
        assertEquals("new" to 20L, tracker.foreground())
    }

    @Test fun shutdownBoundaryClearsResumedAndAmbiguousActivities() {
        val tracker = VisibleActivityTracker()
        tracker.resumed("old", "old/Main", 10L)
        tracker.stopped("old/Main")
        tracker.resumed("game", "game/Main", 20L)
        tracker.clear()
        assertNull(tracker.foreground())
        assertFalse(tracker.isVisible("game"))
        assertFalse(tracker.hasAmbiguousVisibility("old"))
    }

    @Test fun twoResumedPackagesDoNotProduceAnExclusiveForeground() {
        val tracker = VisibleActivityTracker()
        tracker.resumed("left", "left/Main", 10L)
        tracker.resumed("right", "right/Main", 20L)
        assertNull(tracker.foreground())
        assertTrue(tracker.isVisible("left"))
        assertTrue(tracker.isVisible("right"))
    }
}
