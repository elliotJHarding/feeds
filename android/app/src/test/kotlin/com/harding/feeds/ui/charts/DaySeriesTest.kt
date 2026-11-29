package com.harding.feeds.ui.charts

import com.harding.feeds.data.local.SyncState
import com.harding.feeds.data.local.entity.NapEntity
import com.harding.feeds.domain.NightWindow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The day view's three rules: usual is the median, a nap is compared by its time of day, and a
 * night log that stops early leaves the wake-up unknown.
 *
 * Most tests build a [SleepDay] straight from clock times, because the rules are about the day's
 * shape. The [sleepDay] tests build it from naps, because that is where the night edges come from.
 * The night window is the default, 19:00 to 07:00, and the zone is UTC.
 */
class DaySeriesTest {

    private val zone: ZoneId = ZoneId.of("UTC")
    private val date: LocalDate = LocalDate.of(2026, 11, 4)
    private val night = NightWindow.Default

    /** Three days with the same four naps: enough for a usual day. */
    private val fourNapDays = listOf(
        day(woke = "07:00", "09:00-09:40", "11:50-12:40", "14:30-15:00", "17:00-17:40", bed = "19:40"),
        day(woke = "07:20", "09:20-10:00", "12:00-12:45", "14:40-15:10", "17:10-17:50", bed = "19:50"),
        day(woke = "07:10", "09:10-09:50", "11:40-12:30", "14:20-14:50", "16:50-17:30", bed = "20:00"),
    )

    @Test
    fun `the night sleep that ends near morning is the wake-up, and the first after the naps is bed`() {
        val day = sleepDay(
            date,
            listOf(
                nap(on(-1, "19:45"), on(0, "02:30")),
                nap(on(0, "02:50"), on(0, "07:05")),
                nap(on(0, "09:00"), on(0, "09:40")),
                nap(on(0, "19:30"), on(1, "01:00")),
            ),
            night, zone, now = on(1, "12:00"),
        )

        assertEquals(minutes("07:05"), day.woke)
        assertEquals(listOf(span("09:00-09:40")), day.naps)
        assertEquals(minutes("19:30"), day.bed)
        // The night sleeps that start on the day, the evening one past midnight included.
        assertEquals(spans("02:50-07:05") + Span(minutes("19:30"), 25 * 60), day.nights)
    }

    /** The real data has this on most days: the log stops at a night feed, then the first nap. */
    @Test
    fun `a night log that stops at midnight leaves the wake-up unknown rather than a nine-hour wake window`() {
        val day = sleepDay(
            date,
            listOf(nap(on(-1, "20:00"), on(0, "00:24")), nap(on(0, "08:53"), on(0, "09:39"))),
            night, zone, now = on(1, "12:00"),
        )

        assertNull(day.woke)
        assertEquals(emptyList<Span>(), day.wakeWindows)
    }

    @Test
    fun `the usual day is the median of each nap over the days with the usual nap count`() {
        val withCatnap = day(woke = "06:00", "08:00-08:30", "10:00-10:10", "11:00-11:30", "13:00-13:20", "16:00-16:30")

        val usual = usualDay(fourNapDays + withCatnap)!!

        assertEquals(span("09:10-09:50"), usual.naps[0].span)
        assertEquals(listOf(40, 50, 30, 40), usual.naps.map { it.length })
        assertEquals(listOf(120, 120, 110, 120), usual.naps.map { it.awakeBefore })
        // The wake-up does not depend on the nap count, so every day counts, the 06:00 one too.
        assertEquals(minutes("07:05"), usual.woke)
        assertEquals(120, usual.awakeBeforeBed)
    }

    @Test
    fun `too few days with the usual nap count give no usual day`() {
        assertNull(usualDay(fourNapDays.take(2)))
    }

    @Test
    fun `an extra catnap is an extra, and the naps after it still match their usual naps`() {
        val usual = usualDay(fourNapDays)!!

        val match = matchNaps(spans("09:05-09:45", "12:10-12:55", "13:40-13:55", "14:35-15:05", "17:20-18:00"), usual.naps)

        assertEquals(listOf(0, 1, null, 2, 3), match)
    }

    @Test
    fun `a skipped nap leaves its usual nap without a partner`() {
        val usual = usualDay(fourNapDays)!!

        assertEquals(listOf(0, 1, 3), matchNaps(spans("09:00-09:40", "11:40-13:00", "16:30-17:30"), usual.naps))
    }

    @Test
    fun `a wake window is compared only between neighbouring usual events`() {
        val day = day(woke = "07:00", "09:00-09:40", "11:40-12:30", "13:40-13:55", "14:40-15:10", "17:00-17:40", bed = "19:40")

        val view = buildDayView(day, fourNapDays, now = null)

        assertEquals(
            listOf(120, 120, null, null, 120, 120),
            view.wakes.map { it.usual },
        )
        assertEquals(listOf(120, 120, 70, 45, 110, 120), view.wakes.map { it.span.length })
    }

    @Test
    fun `today compares against the other days up to the same clock time`() {
        val today = day(woke = "07:00", "09:00-09:45", "11:50-12:30")

        val view = buildDayView(today, fourNapDays, now = minutes("13:30"))

        // Awake counts the window still open at 13:30: 2h before the first nap, 2h05m between, 1h now.
        assertEquals(DayStats(daySleep = 85, nightSleep = 0, awake = 305), view.stats)
        assertEquals(DayStats(daySleep = 90, nightSleep = 0, awake = 290), view.usualStats)
        assertEquals(WakeComparison(span("12:30-13:30"), usual = 110, open = true), view.wakes.last())
    }

    /** At 21:48 he is in bed and bed is not logged yet. "Awake 4h so far" would be wrong. */
    @Test
    fun `after bedtime a wake window is no longer open`() {
        val today = day(woke = "07:00", "09:00-09:45", "17:00-17:30")

        val view = buildDayView(today, fourNapDays, now = minutes("21:48"), openUntil = minutes("20:00"))

        assertEquals(listOf(false, false), view.wakes.map { it.open })
    }

    @Test
    fun `the usual day comes from the two weeks before the day, never from the days after it`() {
        // Four naps a day for the last 14 days, and nothing logged before them.
        val naps = (1L..14L).flatMap { back -> napsOn(-back, "09:00", "12:00", "14:30", "17:00") }

        val views = buildDayViews(naps, night, zone, now = on(0, "21:00"))

        assertEquals(DAY_PAGES.toInt(), views.days.size)
        assertEquals(date, views.days.last().day.date)
        assertEquals(4, views.days.last().usual!!.naps.size)
        // 15 days back, every logged day comes after it, so it has no usual day.
        assertNull(views.days[views.days.lastIndex - 15].usual)
    }

    @Test
    fun `the chart runs from an hour before wake time to an hour after bedtime`() {
        assertEquals(span("06:00-20:00"), dayAxis(night))
    }

    // -----------------------------------------------------------------------------------------

    private fun day(woke: String?, vararg naps: String, bed: String? = null) = SleepDay(
        date = date,
        woke = woke?.let(::minutes),
        naps = spans(*naps),
        napping = false,
        bed = bed?.let(::minutes),
    )

    private fun spans(vararg spans: String) = spans.map(::span)

    /** "09:00-09:40" as minutes after midnight. */
    private fun span(text: String) = text.split("-").let { (a, b) -> Span(minutes(a), minutes(b)) }

    private fun minutes(clock: String) = clock.split(":").let { (h, m) -> h.toInt() * 60 + m.toInt() }

    /** A clock time on [date] plus [days]. */
    private fun on(days: Long, clock: String): Instant =
        date.plusDays(days).atStartOfDay(zone).plusMinutes(minutes(clock).toLong()).toInstant()

    /** A 30-minute nap at each clock time, on [date] plus [days]. */
    private fun napsOn(days: Long, vararg starts: String) =
        starts.map { nap(on(days, it), on(days, it).plusSeconds(30 * 60)) }

    private fun nap(start: Instant, end: Instant?) = NapEntity(
        id = UUID.randomUUID().toString(),
        babyId = 1,
        startTime = start,
        endTime = end,
        createdBy = null,
        createdAt = null,
        updatedAt = null,
        syncState = SyncState.SYNCED,
    )
}
