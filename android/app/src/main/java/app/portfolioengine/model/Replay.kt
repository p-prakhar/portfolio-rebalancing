package app.portfolioengine.model

import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONArray
import org.json.JSONObject

internal data class ReplayWindow(val start: Double, val end: Double) {
    val span: Double get() = end - start

    fun fit(start: Double, span: Double): ReplayWindow {
        val width = span.coerceIn(minOf(6.0, this.span), this.span)
        val left = start.coerceIn(this.start, end - width)
        return ReplayWindow(left, left + width)
    }

    fun month(month: YearMonth): ReplayWindow {
        val first = maxOf(start, month.atDay(1).toEpochDay().toDouble())
        val last = minOf(end, month.atEndOfMonth().toEpochDay().toDouble())
        return ReplayWindow(first, last)
    }

    fun zoom(window: ReplayWindow, previousFocus: Double, focus: Double, factor: Double): ReplayWindow {
        if (!factor.isFinite() || factor <= 0) return window
        val anchor = window.start + window.span * previousFocus
        val width = (window.span / factor).coerceIn(minOf(6.0, span), span)
        return fit(anchor - width * focus, width)
    }
}

internal fun nearestReplayClose(days: List<Long>, window: ReplayWindow, fraction: Double): Int? {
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

internal data class ReplaySeries(val name: String, val values: List<Double?>, val summary: JSONObject?)

internal data class ReplayData(
    val dates: List<LocalDate>,
    val baseline: ReplaySeries,
    val strategies: List<ReplaySeries>,
    val active: String,
    val shortened: Boolean,
    val events: JSONObject?,
) {
    val days = dates.map(LocalDate::toEpochDay)
    val bounds = ReplayWindow(days.first().toDouble(), days.last().toDouble())
    val months = dates.map(YearMonth::from).distinct()
    val initialValue = baseline.values.first()!!
    val initialStrategy = strategies.indexOfFirst { it.name == active }.coerceAtLeast(0)

    fun event(strategy: ReplaySeries, date: LocalDate): String =
        events.obj(strategy.name).str(date.toString())

    companion object {
        fun from(json: JSONObject?): ReplayData? {
            val dates = json.strings("dates").map(LocalDate::parse)
            if (dates.size < 2 || !dates.zipWithNext().all { (a, b) -> a < b }) return null
            val series = json.obj("series") ?: return null
            val summary = json.objects("summary").associateBy { it.str("name") }
            fun read(name: String): ReplaySeries {
                val values = series.optJSONArray(name) ?: JSONArray()
                return ReplaySeries(name, List(dates.size) { i -> values.optDouble(i).takeIf(Double::isFinite) }, summary[name])
            }
            val baseline = read(json.str("baseline"))
            if ((baseline.values.firstOrNull() ?: 0.0) <= 0) return null
            val strategies = json.strings("strategies").map(::read)
            if (strategies.isEmpty()) return null
            return ReplayData(dates, baseline, strategies, json.str("active"), json.bool("shortened"), json.obj("events"))
        }
    }
}
