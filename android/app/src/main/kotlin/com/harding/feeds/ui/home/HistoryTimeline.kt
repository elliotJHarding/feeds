package com.harding.feeds.ui.home

import com.harding.feeds.data.local.entity.FeedEntity
import com.harding.feeds.data.local.entity.NapEntity
import com.harding.feeds.domain.NightWindow
import com.harding.feeds.ui.charts.sleepDay
import com.harding.feeds.ui.components.EventFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One row-group in the day timeline. Feeds arrive grouped into sessions (see
 * [groupIntoSessions]); a nap stands alone, because only one event runs at a time so a nap is
 * never part of a feeding session.
 */
sealed interface TimelineItem {
    /** The item's position in the day: the start of its newest record. */
    val anchor: Instant

    data class Feeding(val session: FeedSession) : TimelineItem {
        // Feeds inside a session are newest-first.
        override val anchor: Instant get() = session.feeds.first().startTime
    }

    /** [isNight] is fixed when the day is built, from the baby's [NightWindow]. */
    data class Napping(val nap: NapEntity, val isNight: Boolean) : TimelineItem {
        override val anchor: Instant get() = nap.startTime
    }
}

/**
 * One day of history. [items] is what the list renders. [feeds] drives the feed totals in the
 * header, and [naps] drives the awake gaps; the nap totals read [items], which carries the
 * night split.
 *
 * [awake] is the day's total of finished wake windows, by the day chart's rule (see
 * [com.harding.feeds.ui.charts.sleepDay]), so the header and the chart give one number. That rule
 * leaves out a morning wake-up that was not logged, rather than count the night as awake.
 */
data class DayHistory(
    val date: LocalDate,
    val feeds: List<FeedEntity>,
    val naps: List<NapEntity>,
    val items: List<TimelineItem>,
    val awake: Duration = Duration.ZERO,
)

/**
 * Interleaves feeding sessions and naps, newest first.
 *
 * Ordering is by each item's own anchor, so nothing here assumes feeds and naps do not
 * overlap: the one-at-a-time rule governs live starts, but a hand-edited time can still cross,
 * and such an item simply sorts by its own start. Ties put the session first - the sort is
 * stable and sessions are added first - so a nap that starts exactly when a session does reads
 * as following it.
 */
fun buildTimeline(
    sessions: List<FeedSession>,
    naps: List<NapEntity>,
    isNight: (NapEntity) -> Boolean = { false },
): List<TimelineItem> =
    (sessions.map(TimelineItem::Feeding) + naps.map { TimelineItem.Napping(it, isNight(it)) })
        .sortedByDescending { it.anchor }

/**
 * Groups feeds and naps into days by the local date of their start, newest day first.
 *
 * A nap that crosses midnight belongs wholly to the day it started, which is also where its
 * whole duration counts in that day's header. Splitting it would put two rows on screen for
 * one record, both opening the same edit sheet, and break the list's one-row-one-record rule.
 */
fun buildDayHistory(
    feeds: List<FeedEntity>,
    naps: List<NapEntity>,
    zone: ZoneId = ZoneId.systemDefault(),
    night: NightWindow = NightWindow.Default,
    now: Instant = Instant.now(),
): List<DayHistory> {
    val feedsByDay = feeds.groupBy { it.startTime.atZone(zone).toLocalDate() }
    val napsByDay = naps.groupBy { it.startTime.atZone(zone).toLocalDate() }

    return (feedsByDay.keys + napsByDay.keys)
        .sortedDescending()
        .map { date ->
            val dayFeeds = feedsByDay[date].orEmpty().sortedByDescending { it.startTime }
            val dayNaps = napsByDay[date].orEmpty().sortedByDescending { it.startTime }
            DayHistory(
                date = date,
                feeds = dayFeeds,
                naps = dayNaps,
                items = buildTimeline(groupIntoSessions(dayFeeds), dayNaps) {
                    night.contains(it.startTime, zone)
                },
                awake = Duration.ofMinutes(
                    sleepDay(date, naps, night, zone, now).wakeWindows.sumOf { it.length }.toLong(),
                ),
            )
        }
}

/**
 * Narrows a day to one filter, or drops it entirely when nothing matches - otherwise the list
 * fills with bare day headers over nothing.
 *
 * The unmatched list is emptied too, because the header counts read from [DayHistory.feeds] and
 * [DayHistory.naps]: leaving them populated would print "5 feeds" above a nap-only list.
 */
fun DayHistory.filtered(filter: EventFilter): DayHistory? {
    val narrowed = when (filter) {
        EventFilter.BOTH -> this
        EventFilter.FEEDS -> copy(naps = emptyList(), items = items.filterIsInstance<TimelineItem.Feeding>())
        EventFilter.NAPS -> copy(feeds = emptyList(), items = items.filterIsInstance<TimelineItem.Napping>())
    }
    return narrowed.takeIf { it.items.isNotEmpty() }
}

fun List<DayHistory>.filtered(filter: EventFilter): List<DayHistory> =
    mapNotNull { it.filtered(filter) }

/**
 * How long the baby was awake before each nap, keyed by nap id: this nap's start minus the
 * next-older nap's end. It runs over every day at once, so the gap into the first sleep of a
 * day still finds its predecessor in the day before.
 *
 * This is end-to-start, unlike the start-to-start feed gap. The useful number for sleep is time
 * awake, which is what an overtired window works from. An older nap still in progress has no
 * end, and an overlap or a sub-minute gap is not a gap, so none of those gets an entry.
 */
fun awakeGapsBefore(days: List<DayHistory>): Map<String, Duration> = buildMap {
    days.flatMap { it.naps }.zipWithNext { newer, older ->
        val olderEnd = older.endTime ?: return@zipWithNext
        val awake = Duration.between(olderEnd, newer.startTime)
        if (awake >= Duration.ofMinutes(1)) put(newer.id, awake)
    }
}
