package app.portfolioengine.model

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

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
