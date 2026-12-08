package app.local1st.files.core.feedback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackTest {

    private fun opened(vararg days: Long): FeedbackTipState =
        days.fold(FeedbackTipState()) { state, day -> FeedbackTipPolicy.recordOpen(state, day) }

    @Test
    fun firstOpenRecordsTheDay() {
        val state = opened(100)
        assertEquals(100L, state.firstDay)
        assertEquals(100L, state.lastActiveDay)
        assertEquals(1, state.activeDays)
    }

    @Test
    fun sameDayCountsOnce() {
        val once = opened(100)
        assertSame(once, FeedbackTipPolicy.recordOpen(once, 100))
        assertEquals(2, opened(100, 100, 101, 101).activeDays)
    }

    @Test
    fun hiddenBeforeDaySeven() {
        val state = opened(100, 101, 102, 103)
        assertFalse(FeedbackTipPolicy.shouldShow(state, 106))
        assertTrue(FeedbackTipPolicy.shouldShow(state, 107))
    }

    @Test
    fun needsThreeDifferentDays() {
        val twoDays = opened(100, 100, 108)
        assertFalse(FeedbackTipPolicy.shouldShow(twoDays, 108))
        val threeDays = FeedbackTipPolicy.recordOpen(twoDays, 109)
        assertTrue(FeedbackTipPolicy.shouldShow(threeDays, 109))
    }

    @Test
    fun neverAgainOnceShown() {
        val state = opened(100, 103, 110).copy(shown = true)
        assertFalse(FeedbackTipPolicy.shouldShow(state, 200))
    }

    @Test
    fun nothingRecordedNeverShows() {
        assertFalse(FeedbackTipPolicy.shouldShow(FeedbackTipState(), 1000))
    }

    @Test
    fun clockSetBackDoesNotShow() {
        val state = opened(100, 101, 102)
        assertFalse(FeedbackTipPolicy.shouldShow(state, 90))
    }

    @Test
    fun linkOpensANewIssueWithTheDetailsBelowTheText() {
        val details = FeedbackLink.details("XFiles", "1.8.0", 95, "16", "Pixel 8")
        assertEquals("XFiles 1.8.0 (95) · Android 16 · Pixel 8", details)
        assertEquals(
            "https://github.com/Local1stDotApp/XFiles/issues/new?body=" +
                "%0A%0A---%0AXFiles%201.8.0%20%2895%29%20%C2%B7%20Android%2016%20%C2%B7%20Pixel%208",
            FeedbackLink.url(details),
        )
    }

    @Test
    fun printedAddressIsThePagesIssueList() {
        assertTrue(FeedbackLink.PAGE.startsWith("https://" + FeedbackLink.DISPLAY + "/"))
    }
}
