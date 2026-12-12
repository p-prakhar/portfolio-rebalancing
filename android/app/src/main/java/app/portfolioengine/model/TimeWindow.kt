package app.portfolioengine.model

import java.time.YearMonth

internal data class TimeWindow(val start: Double, val end: Double) {
    val span: Double get() = end - start

    fun fit(start: Double, span: Double): TimeWindow {
        val width = span.coerceIn(minOf(6.0, this.span), this.span)
        val left = start.coerceIn(this.start, end - width)
        return TimeWindow(left, left + width)
    }

    fun month(month: YearMonth): TimeWindow {
        val first = maxOf(start, month.atDay(1).toEpochDay().toDouble())
        val last = minOf(end, month.atEndOfMonth().toEpochDay().toDouble())
        return TimeWindow(first, last)
    }

    fun zoom(window: TimeWindow, previousFocus: Double, focus: Double, factor: Double): TimeWindow {
        if (!factor.isFinite() || factor <= 0) return window
        val anchor = window.start + window.span * previousFocus
        val width = (window.span / factor).coerceIn(minOf(6.0, span), span)
        return fit(anchor - width * focus, width)
    }
}

internal fun nearestChartDate(days: List<Long>, window: TimeWindow, fraction: Double): Int? {
    if (days.isEmpty()) return null
    val target = window.start + window.span * fraction.coerceIn(0.0, 1.0)
    var low = 0
    var high = days.size
    while (low < high) {
        val mid = (low + high) / 2
        if (days[mid] < target) low = mid + 1 else high = mid
    }
    val before = (low - 1).takeIf { it >= 0 && days[it] >= window.start && days[it] <= window.end }
    val after = low.takeIf { it < days.size && days[it] >= window.start && days[it] <= window.end }
    if (before == null || after == null) return before ?: after
    return if (target - days[before] <= days[after] - target) before else after
}
