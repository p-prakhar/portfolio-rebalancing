package app.portfolioengine

import app.portfolioengine.model.ReplayWindow
import app.portfolioengine.model.nearestReplayClose
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayWindowTest {
    @Test
    fun pinchAnchorsTheDateUnderTheFingers() {
        val bounds = ReplayWindow(0.0, 365.0)
        val zoomed = bounds.zoom(bounds, previousFocus = .25, focus = .25, factor = 2.0)
        assertEquals(91.25, zoomed.start + zoomed.span * .25, .001)
        assertEquals(182.5, zoomed.span, .001)
        val panned = bounds.zoom(zoomed, previousFocus = .25, focus = .45, factor = 1.0)
        assertEquals(91.25, panned.start + panned.span * .45, .001)
    }

    @Test
    fun panningStopsAtTheEndsAndPinchHasAMinimumRange() {
        val bounds = ReplayWindow(0.0, 365.0)
        val zoomed = bounds.zoom(bounds, previousFocus = 0.0, focus = .5, factor = 1000.0)
        assertEquals(ReplayWindow(0.0, 6.0), zoomed)
        val panned = bounds.zoom(ReplayWindow(350.0, 365.0), previousFocus = 1.0, focus = 0.0, factor = 1.0)
        assertEquals(ReplayWindow(350.0, 365.0), panned)
    }

    @Test
    fun monthClampsToTheAvailableHistory() {
        val first = LocalDate.of(2026, 3, 10).toEpochDay().toDouble()
        val last = LocalDate.of(2026, 4, 14).toEpochDay().toDouble()
        val bounds = ReplayWindow(first, last)
        assertEquals(ReplayWindow(first, first + 21), bounds.month(YearMonth.of(2026, 3)))
        assertEquals(ReplayWindow(last - 13, last), bounds.month(YearMonth.of(2026, 4)))
    }

    @Test
    fun scrubbingSnapsToTheNearestVisibleCloseAcrossMarketHolidays() {
        val dates = listOf(1L, 2L, 5L, 6L)
        assertEquals(2, nearestReplayClose(dates, ReplayWindow(2.0, 6.0), .6))
        assertEquals(1, nearestReplayClose(dates, ReplayWindow(1.0, 4.0), 1.0))
        assertEquals(2, nearestReplayClose(dates, ReplayWindow(4.0, 6.0), 0.0))
        assertNull(nearestReplayClose(dates, ReplayWindow(3.0, 4.0), .5))
    }
}
