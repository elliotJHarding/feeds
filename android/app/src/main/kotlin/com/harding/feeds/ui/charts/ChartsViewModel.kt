package com.harding.feeds.ui.charts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harding.feeds.di.AppContainer
import com.harding.feeds.domain.NightWindow
import com.harding.feeds.ui.components.EventFilter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Chart state: the window, the filter, the trend series, and the day view of each day.
 *
 * The series themselves are pure functions in ChartSeries.kt, where the tests can reach them.
 * This class only holds the two choices and wires Room to them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChartsViewModel(container: AppContainer) : ViewModel() {

    /**
     * How far back the charts look, and how the captions name that span. Null days is all history,
     * back to the first logged event.
     *
     * A window longer than the screen holds scrolls sideways, at no less than the column width
     * that 30 days gets on a phone: about 11dp against a 5dp mark. See [DayColumns].
     */
    enum class Window(val days: Long?, val label: String, val span: String) {
        /** The day view: one day against the usual day. See DaySeries.kt. */
        DAY(1, "1d", "the last day"),
        WEEK(7, "7d", "the last 7 days"),
        FORTNIGHT(14, "14d", "the last 14 days"),
        MONTH(30, "30d", "the last 30 days"),
        ALL(null, "All", "all history"),
    }

    private val zone: ZoneId = ZoneId.systemDefault()

    private val windowState = MutableStateFlow(Window.DAY)
    val window: StateFlow<Window> = windowState.asStateFlow()

    private val filterState = MutableStateFlow(EventFilter.BOTH)
    val filter: StateFlow<EventFilter> = filterState.asStateFlow()

    fun selectWindow(next: Window) {
        windowState.value = next
    }

    fun selectFilter(next: EventFilter) {
        filterState.value = next
    }

    private val night = container.babyRepository.babies().map { NightWindow.of(it.firstOrNull()) }

    val data: StateFlow<ChartData> = windowState
        .flatMapLatest { window ->
            val days = window.days?.let(::lastDays)
            val from = days?.let(::from) ?: Instant.EPOCH
            val to = to(lastDays(1))
            combine(
                container.feedRepository.feedsBetween(from, to),
                container.napRepository.napsBetween(from, to),
                night,
            ) { feeds, naps, night ->
                val starts = feeds.map { it.startTime } + naps.map { it.startTime }
                buildChartData(days ?: daysSince(starts.minOrNull()), feeds, naps, Instant.now(), zone, night)
            }
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            emptyChartData(lastDays(14)),
        )

    /** Today's view draws a "now" line and counts "so far", so it moves on once a minute. */
    private val minutes = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    /** The day view's pages. It has its own span of days, so it does not follow the window. */
    val days: StateFlow<DayViews> = dayViewDates(LocalDate.now(zone)).let { days ->
        combine(
            container.napRepository.napsBetween(from(days), to(days)),
            night,
            minutes,
        ) { naps, night, _ -> buildDayViews(naps, night, zone, Instant.now()) }
    }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            DayViews(emptyList(), dayAxis(NightWindow.Default)),
        )

    /**
     * One day of slack on the leading edge. Both range queries filter on startTime alone, so a
     * nap that began the night before the window would otherwise vanish from the first column -
     * and a nap is hours long, so the hole would show. The day view needs the same night for the
     * first day's wake-up.
     */
    private fun from(days: List<LocalDate>) = days.first().minusDays(1).atStartOfDay(zone).toInstant()

    private fun to(days: List<LocalDate>) = days.last().plusDays(1).atStartOfDay(zone).toInstant()

    private fun lastDays(count: Long): List<LocalDate> =
        LocalDate.now(zone).let { today -> (count - 1 downTo 0L).map(today::minusDays) }

    /** Every day from the one [first] falls on to today. With nothing logged, today alone. */
    private fun daysSince(first: Instant?): List<LocalDate> {
        val today = LocalDate.now(zone)
        val start = first?.atZone(zone)?.toLocalDate()?.coerceAtMost(today) ?: today
        return generateSequence(start) { it.plusDays(1) }.takeWhile { it <= today }.toList()
    }
}
