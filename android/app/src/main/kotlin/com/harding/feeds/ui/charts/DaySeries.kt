package com.harding.feeds.ui.charts

import com.harding.feeds.data.local.entity.NapEntity
import com.harding.feeds.domain.NightWindow
import com.harding.feeds.domain.toMinuteOfDay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/**
 * The day view: one day's naps and wake windows against the baby's usual day.
 *
 * Three rules carry it, and each one comes from the real data rather than from taste:
 *
 * - **Usual means the median.** A 3-minute nap or a day with a hole in the logging moves a mean
 *   a long way and a median hardly at all.
 * - **A nap is compared by its time of day, not by its order.** A baby has 3 to 7 day naps, so one
 *   extra catnap shifts every later nap by one place. [matchNaps] pairs each nap with the usual
 *   nap nearest in time instead, and a nap with none near it is an extra.
 * - **The morning wake-up is often not logged.** A parent logs the night up to the last feed, and
 *   the next record is the first nap. That gap is not a wake window, so [sleepDay] leaves the
 *   wake-up unknown rather than report one of nine hours.
 */

/** A stretch of one day, in minutes after that day's midnight. A bedtime after midnight runs past 1440. */
data class Span(val start: Int, val end: Int) {
    val length: Int get() = end - start
}

/** One day's sleep as the day view reads it. */
data class SleepDay(
    val date: LocalDate,
    /** The end of the night's sleep, or null when it is not logged. */
    val woke: Int?,
    /** The day naps, in time order. */
    val naps: List<Span>,
    /** True while the last nap still runs. Its end is then now. */
    val napping: Boolean,
    /** The start of the night's first sleep, or null when it is not logged yet. */
    val bed: Int?,
    /** The night sleeps that start on this day: the early morning and the evening. */
    val nights: List<Span> = emptyList(),
) {
    /** The awake stretches with a logged edge at both ends. Two naps that overlap leave none. */
    val wakeWindows: List<Span>
        get() = buildList {
            val first = naps.firstOrNull()
            val last = naps.lastOrNull()
            if (woke != null && first != null) add(Span(woke, first.start))
            naps.zipWithNext { a, b -> add(Span(a.end, b.start)) }
            if (bed != null && last != null && !napping) add(Span(last.end, bed))
        }.filter { it.length > 0 }
}

/** One usual nap: the median start, end and length over the days with the usual nap count. */
data class UsualNap(val span: Span, val length: Int, val awakeBefore: Int?)

data class UsualDay(
    val naps: List<UsualNap>,
    val woke: Int?,
    val bed: Int?,
    val awakeBeforeBed: Int?,
)

/** A day's headline numbers, in minutes. */
data class DayStats(val daySleep: Int, val nightSleep: Int, val awake: Int)

data class NapComparison(val span: Span, val usual: UsualNap?, val inProgress: Boolean)

/**
 * A wake window, with the usual length of the same window. [usual] is null unless both ends are
 * matched to neighbouring usual events, because the window after an extra catnap is not the
 * window that usually comes there.
 */
data class WakeComparison(val span: Span, val usual: Int?, val open: Boolean)

data class DayView(
    val day: SleepDay,
    /** Null when the other days are too few to show a usual pattern. */
    val usual: UsualDay?,
    val naps: List<NapComparison>,
    val wakes: List<WakeComparison>,
    /** Minutes after midnight now, on today's view only. */
    val now: Int?,
    val stats: DayStats,
    /** The usual days' median of each number, cut at now on today's view. */
    val usualStats: DayStats?,
)

/** The days a parent can page through, and the time range the chart shows for all of them. */
data class DayViews(val days: List<DayView>, val axis: Span)

/**
 * The earliest the night's last sleep can end and still be the morning wake-up: this long before
 * the night window's wake time. A sleep that ends earlier is a night feed, and a log that stops
 * there leaves the real wake-up unknown.
 */
val MORNING_REACH: Duration = Duration.ofHours(3)

/** How far a nap can start from a usual nap and still be that nap. */
const val MATCH_REACH_MINUTES = 90

/** A usual pattern needs this many days with the usual nap count. */
const val MIN_TYPICAL_DAYS = 3

/**
 * The usual day for a date comes from this many days before it. A pattern at four months moves
 * week by week, so a short span gives the truer usual, and 14 real days held 8 with the usual nap
 * count. Only days before count: a day is never measured against what came after it.
 */
const val USUAL_DAYS = 14L

/** How far back a parent can page. */
const val DAY_PAGES = 30L

/** The dates [buildDayViews] needs naps for: the pages, and the usual days before the first. */
fun dayViewDates(today: LocalDate): List<LocalDate> =
    (DAY_PAGES - 1 + USUAL_DAYS downTo 0L).map(today::minusDays)

fun buildDayViews(naps: List<NapEntity>, night: NightWindow, zone: ZoneId, now: Instant): DayViews {
    val today = now.atZone(zone).toLocalDate()
    val axis = dayAxis(night)
    val days = dayViewDates(today).map { sleepDay(it, naps, night, zone, now) }
    val views = days.withIndex().toList().takeLast(DAY_PAGES.toInt()).map { (i, day) ->
        val usualDays = days.subList((i - USUAL_DAYS.toInt()).coerceAtLeast(0), i)
        val nowMinute = if (day.date == today) minuteOfDay(now, today, zone) else null
        buildDayView(day, usualDays, nowMinute, openUntil = axis.end)
    }
    return DayViews(views, axis)
}

/**
 * From an hour before wake time to an hour after bedtime. A day nap starts inside that range by
 * definition, and one range for every day keeps the chart still when a parent swipes between days.
 */
fun dayAxis(night: NightWindow): Span {
    val wake = night.wake.toMinuteOfDay()
    val bedtime = night.bedtime.toMinuteOfDay().let { if (it < wake) it + MINUTES_PER_DAY else it }
    return Span((wake - 60).coerceAtLeast(0), bedtime + 60)
}

fun sleepDay(
    date: LocalDate,
    naps: List<NapEntity>,
    night: NightWindow,
    zone: ZoneId,
    now: Instant,
): SleepDay {
    val (dayNaps, others) = naps.sortedBy { it.startTime }
        .partition { it.startTime.atZone(zone).toLocalDate() == date && !night.contains(it.startTime, zone) }
    val nightSleeps = others.filter { night.contains(it.startTime, zone) }
    val first = dayNaps.firstOrNull()
    val last = dayNaps.lastOrNull()
    val midnight = date.atStartOfDay(zone).toInstant()
    val wakeTime = date.atTime(night.wake).atZone(zone).toInstant()
    val bedtime = date.atTime(night.bedtime).atZone(zone).toInstant()
    val nextWakeTime = date.plusDays(1).atTime(night.wake).atZone(zone).toInstant()

    // The last night sleep to end before the day starts. Without a day nap to bound it, the day
    // starts at bedtime at the latest, so the evening's own sleep is never the wake-up.
    val woke = nightSleeps
        .mapNotNull { it.endTime }
        .filter { it >= midnight && it <= (first?.startTime ?: bedtime) }
        .maxOrNull()
        ?.takeIf { it >= wakeTime - MORNING_REACH }

    val napping = last != null && last.endTime == null
    val bed = if (napping) null else nightSleeps
        .map { it.startTime }
        .firstOrNull { it >= (last?.endTime ?: wakeTime) && it < nextWakeTime }

    fun minute(t: Instant) = minuteOfDay(t, date, zone)
    return SleepDay(
        date = date,
        woke = woke?.let(::minute),
        naps = dayNaps.map { Span(minute(it.startTime), minute(it.endTime ?: now)) },
        napping = napping,
        bed = bed?.let(::minute),
        nights = nightSleeps
            .filter { it.startTime.atZone(zone).toLocalDate() == date }
            .map { Span(minute(it.startTime), minute(it.endTime ?: now)) },
    )
}

/**
 * [openUntil] is the last minute a wake window can still be open. Later than that, the baby is in
 * bed and bed is not logged yet, so an open window would count the evening as awake.
 */
fun buildDayView(day: SleepDay, usualDays: List<SleepDay>, now: Int?, openUntil: Int = Int.MAX_VALUE): DayView {
    // A day with no naps logged is a hole in the logging, not a day without sleep.
    val logged = usualDays.filter { it.naps.isNotEmpty() }
    val usual = usualDay(logged)
    val match = usual?.let { matchNaps(day.naps, it.naps) } ?: List(day.naps.size) { null }
    val until = now ?: Int.MAX_VALUE
    val wakes = wakeComparisons(day, match, usual, now?.takeIf { it <= openUntil })
    return DayView(
        day = day,
        usual = usual,
        naps = day.naps.mapIndexed { i, span ->
            NapComparison(span, match[i]?.let { usual!!.naps[it] }, day.napping && i == day.naps.lastIndex)
        },
        wakes = wakes,
        now = now,
        // The wake window still open on today is awake time too, and only [wakes] holds it.
        stats = day.stats(until).copy(awake = wakes.sumOf { it.span.length }),
        usualStats = logged.takeIf { it.isNotEmpty() }?.let { days ->
            val stats = days.map { it.stats(until) }
            DayStats(
                daySleep = stats.map { it.daySleep }.median(),
                nightSleep = stats.map { it.nightSleep }.median(),
                awake = stats.map { it.awake }.median(),
            )
        },
    )
}

/**
 * The usual day, from the days that have the usual nap count. On those days nap 2 is the same
 * nap every time, so the median of each position is a real nap. Null when such days are too few.
 */
fun usualDay(days: List<SleepDay>): UsualDay? {
    val count = days.map { it.naps.size }.takeIf { it.isNotEmpty() }?.lowerMedian() ?: return null
    val typical = days.filter { it.naps.size == count }
    if (count == 0 || typical.size < MIN_TYPICAL_DAYS) return null

    val naps = (0 until count).map { i ->
        UsualNap(
            span = Span(typical.map { it.naps[i].start }.median(), typical.map { it.naps[i].end }.median()),
            length = typical.map { it.naps[i].length }.median(),
            awakeBefore = typical
                .mapNotNull { day -> (if (i == 0) day.woke else day.naps[i - 1].end)?.let { day.naps[i].start - it } }
                .filter { it > 0 }
                .medianOrNull(),
        )
    }
    return UsualDay(
        naps = naps,
        woke = days.mapNotNull { it.woke }.medianOrNull(),
        bed = days.mapNotNull { it.bed }.medianOrNull(),
        awakeBeforeBed = typical
            .mapNotNull { day -> day.bed?.let { it - day.naps.last().end } }
            .filter { it > 0 }
            .medianOrNull(),
    )
}

/**
 * Which usual nap each of the day's naps is: an index into [usual], or null for an extra nap.
 *
 * The pairing keeps time order, so two naps never share a usual nap and never cross. Of those
 * pairings it takes the one with the least total difference in start time. An extra nap costs
 * [MATCH_REACH_MINUTES], so a nap pairs whenever a free usual nap starts within reach.
 */
fun matchNaps(naps: List<Span>, usual: List<UsualNap>): List<Int?> {
    val reach = MATCH_REACH_MINUTES
    fun gap(i: Int, j: Int) = abs(naps[i].start - usual[j].span.start)

    // cost[i][j]: the best pairing of the first i naps with the first j usual naps.
    val cost = Array(naps.size + 1) { i -> IntArray(usual.size + 1) { if (it == 0) i * reach else 0 } }
    for (i in 1..naps.size) for (j in 1..usual.size) {
        cost[i][j] = minOf(
            cost[i - 1][j] + reach,
            cost[i][j - 1],
            if (gap(i - 1, j - 1) <= reach) cost[i - 1][j - 1] + gap(i - 1, j - 1) else Int.MAX_VALUE,
        )
    }

    val match = arrayOfNulls<Int>(naps.size)
    var i = naps.size
    var j = usual.size
    while (i > 0) {
        when {
            j > 0 && gap(i - 1, j - 1) <= reach && cost[i][j] == cost[i - 1][j - 1] + gap(i - 1, j - 1) -> {
                match[i - 1] = j - 1
                i--
                j--
            }
            j > 0 && cost[i][j] == cost[i][j - 1] -> j--
            else -> i--
        }
    }
    return match.toList()
}

/** A day's numbers from what happened before [until], so today compares fairly with the other days. */
fun SleepDay.stats(until: Int = Int.MAX_VALUE) = DayStats(
    daySleep = naps.minutesBefore(until),
    nightSleep = nights.minutesBefore(until),
    awake = wakeWindows.minutesBefore(until),
)

private fun List<Span>.minutesBefore(until: Int): Int =
    filter { it.start < until }.sumOf { minOf(it.end, until) - it.start }

private fun wakeComparisons(day: SleepDay, match: List<Int?>, usual: UsualDay?, now: Int?): List<WakeComparison> {
    // An edge of a wake window, with its place in the usual day: -1 is the wake-up, the nap
    // count is bedtime, and null is an extra nap.
    class Edge(val start: Int, val end: Int, val slot: Int?)

    fun usualBetween(from: Int?, to: Int?): Int? {
        if (usual == null || from == null || to == null || to != from + 1) return null
        return if (to == usual.naps.size) usual.awakeBeforeBed else usual.naps[to].awakeBefore
    }

    val edges = buildList {
        day.woke?.let { add(Edge(it, it, -1)) }
        day.naps.forEachIndexed { i, nap -> add(Edge(nap.start, nap.end, match[i])) }
        day.bed?.let { add(Edge(it, it, usual?.naps?.size)) }
    }
    val closed = edges.zipWithNext { a, b -> WakeComparison(Span(a.end, b.start), usualBetween(a.slot, b.slot), open = false) }
    val last = edges.lastOrNull()
    val open = if (now != null && last != null && !day.napping && day.bed == null) {
        WakeComparison(Span(last.end, now), usualBetween(last.slot, last.slot?.plus(1)), open = true)
    } else {
        null
    }
    return (closed + listOfNotNull(open)).filter { it.span.length > 0 }
}

private fun minuteOfDay(t: Instant, date: LocalDate, zone: ZoneId): Int =
    Duration.between(date.atStartOfDay(zone).toInstant(), t).toMinutes().toInt()

private fun List<Int>.medianOrNull(): Int? = if (isEmpty()) null else median()

/** The middle value, or the mean of the two middle values. */
private fun List<Int>.median(): Int = sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

/** The lower middle value: a count stays a count that some day really had. */
private fun List<Int>.lowerMedian(): Int = sorted()[(size - 1) / 2]
