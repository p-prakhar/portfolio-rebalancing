package app.portfolioengine

import app.portfolioengine.model.TimeWindow
import app.portfolioengine.model.nearestChartDate
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeWindowTest {
    @Test
    fun pinchAnchorsTheDateUnderTheFingers() {
        val bounds = TimeWindow(0.0, 365.0)
        val zoomed = bounds.zoom(bounds, previousFocus = .25, focus = .25, factor = 2.0)
        assertEquals(91.25, zoomed.start + zoomed.span * .25, .001)
        assertEquals(182.5, zoomed.span, .001)
        val panned = bounds.zoom(zoomed, previousFocus = .25, focus = .45, factor = 1.0)
        assertEquals(91.25, panned.start + panned.span * .45, .001)
    }

    @Test
    fun panningStopsAtTheEndsAndPinchHasAMinimumRange() {
        val bounds = TimeWindow(0.0, 365.0)
        val zoomed = bounds.zoom(bounds, previousFocus = 0.0, focus = .5, factor = 1000.0)
        assertEquals(TimeWindow(0.0, 6.0), zoomed)
        val panned = bounds.zoom(TimeWindow(350.0, 365.0), previousFocus = 1.0, focus = 0.0, factor = 1.0)
        assertEquals(TimeWindow(350.0, 365.0), panned)
    }

    @Test
    fun monthClampsToTheAvailableHistory() {
        val first = LocalDate.of(2026, 3, 10).toEpochDay().toDouble()
        val last = LocalDate.of(2026, 4, 14).toEpochDay().toDouble()
        val bounds = TimeWindow(first, last)
        assertEquals(TimeWindow(first, first + 21), bounds.month(YearMonth.of(2026, 3)))
        assertEquals(TimeWindow(last - 13, last), bounds.month(YearMonth.of(2026, 4)))
    }

    @Test
    fun scrubbingSnapsToTheNearestVisibleCloseAcrossMarketHolidays() {
        val dates = listOf(1L, 2L, 5L, 6L)
        assertEquals(2, nearestChartDate(dates, TimeWindow(2.0, 6.0), .6))
        assertEquals(1, nearestChartDate(dates, TimeWindow(1.0, 4.0), 1.0))
        assertEquals(2, nearestChartDate(dates, TimeWindow(4.0, 6.0), 0.0))
        assertNull(nearestChartDate(dates, TimeWindow(3.0, 4.0), .5))
    }
}
