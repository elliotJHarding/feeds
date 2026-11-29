package com.harding.feeds.ui.home

import com.harding.feeds.client.models.FeedType
import com.harding.feeds.client.models.Side
import com.harding.feeds.data.local.SyncState
import com.harding.feeds.data.local.entity.FeedEntity
import com.harding.feeds.data.local.entity.NapEntity
import com.harding.feeds.domain.NightWindow
import com.harding.feeds.ui.components.EventFilter
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared day timeline: feeding sessions and naps interleaved, newest first, and the filter
 * that narrows it. Pure functions, so the rules are tested without Compose.
 */
class HistoryTimelineTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    /** 2026-07-23, so the clock times below read as they do in the app. */
    private fun at(hour: Int, minute: Int = 0): Instant = on(23, hour, minute)

    private fun on(dayOfJuly: Int, hour: Int, minute: Int = 0): Instant =
        LocalDate.of(2026, 7, dayOfJuly).atTime(hour, minute).atZone(zone).toInstant()

    @Test
    fun `a nap between two sessions lands between them`() {
        val days = buildDayHistory(
            feeds = listOf(feed(at(9), at(9, 10)), feed(at(14), at(14, 12))),
            naps = listOf(nap(at(11), at(12, 30))),
            zone = zone,
        )

        val day = days.single()
        assertEquals(3, day.items.size)
        assertTrue(day.items[0] is TimelineItem.Feeding)   // 14:00
        assertTrue(day.items[1] is TimelineItem.Napping)   // 11:00
        assertTrue(day.items[2] is TimelineItem.Feeding)   // 09:00
    }

    @Test
    fun `an in-progress nap sorts by its start`() {
        val days = buildDayHistory(
            feeds = listOf(feed(at(9), at(9, 10))),
            naps = listOf(nap(at(11), end = null)),
            zone = zone,
        )

        val day = days.single()
        assertTrue(day.items.first() is TimelineItem.Napping)
    }

    /**
     * The one-at-a-time rule governs live starts, not hand-edits, so an overlap is legal input.
     * It must simply sort by its own anchor rather than assume it cannot happen.
     */
    @Test
    fun `a nap overlapping a session still sorts by its own start`() {
        val days = buildDayHistory(
            feeds = listOf(feed(at(9), at(10, 30))),
            naps = listOf(nap(at(10), at(11))),
            zone = zone,
        )

        val day = days.single()
        assertEquals(2, day.items.size)
        assertTrue(day.items[0] is TimelineItem.Napping)   // 10:00
        assertTrue(day.items[1] is TimelineItem.Feeding)   // 09:00
    }

    @Test
    fun `identical anchors put the session first`() {
        val days = buildDayHistory(
            feeds = listOf(feed(at(9), at(9, 10))),
            naps = listOf(nap(at(9), at(10))),
            zone = zone,
        )

        val day = days.single()
        assertTrue(day.items[0] is TimelineItem.Feeding)
        assertTrue(day.items[1] is TimelineItem.Napping)
    }

    @Test
    fun `a day of naps with no feeds still renders`() {
        val days = buildDayHistory(feeds = emptyList(), naps = listOf(nap(at(13), at(14))), zone = zone)

        val day = days.single()
        assertTrue(day.feeds.isEmpty())
        assertEquals(1, day.items.size)
    }

    /**
     * A nap that crosses midnight belongs wholly to the day it started - one record, one row,
     * one edit sheet.
     */
    @Test
    fun `a midnight-spanning nap lands wholly on its start day`() {
        val evening = at(19, 30)
        val morning = LocalDate.of(2026, 7, 24).atTime(6, 40).atZone(zone).toInstant()

        val days = buildDayHistory(feeds = emptyList(), naps = listOf(nap(evening, morning)), zone = zone)

        val day = days.single()
        assertEquals(LocalDate.of(2026, 7, 23), day.date)
        assertEquals(1, day.naps.size)
    }

    @Test
    fun `empty input gives an empty timeline`() {
        assertTrue(buildDayHistory(emptyList(), emptyList(), zone).isEmpty())
        assertTrue(buildTimeline(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `days run newest first`() {
        val yesterday = LocalDate.of(2026, 7, 22).atTime(9, 0).atZone(zone).toInstant()

        val days = buildDayHistory(
            feeds = listOf(feed(yesterday, yesterday.plusSeconds(600)), feed(at(9), at(9, 10))),
            naps = emptyList(),
            zone = zone,
        )

        assertEquals(listOf(LocalDate.of(2026, 7, 23), LocalDate.of(2026, 7, 22)), days.map { it.date })
    }

    // The filter

    @Test
    fun `the feeds filter keeps only sessions, and empties the nap list behind the header`() {
        val day = buildDayHistory(
            feeds = listOf(feed(at(9), at(9, 10))),
            naps = listOf(nap(at(11), at(12))),
            zone = zone,
        ).single()

        val filtered = day.filtered(EventFilter.FEEDS)!!

        assertEquals(1, filtered.items.size)
        assertTrue(filtered.items.single() is TimelineItem.Feeding)
        assertTrue(filtered.naps.isEmpty())
    }

    @Test
    fun `the naps filter keeps only naps, and empties the feed list behind the header`() {
        val day = buildDayHistory(
            feeds = listOf(feed(at(9), at(9, 10))),
            naps = listOf(nap(at(11), at(12))),
            zone = zone,
        ).single()

        val filtered = day.filtered(EventFilter.NAPS)!!

        assertEquals(1, filtered.items.size)
        assertTrue(filtered.items.single() is TimelineItem.Napping)
        assertTrue(filtered.feeds.isEmpty())
    }

    /** Otherwise the list fills with bare day headers over nothing. */
    @Test
    fun `a day with nothing matching the filter drops out entirely`() {
        val days = buildDayHistory(
            feeds = listOf(feed(at(9), at(9, 10))),
            naps = emptyList(),
            zone = zone,
        )

        assertTrue(days.filtered(EventFilter.NAPS).isEmpty())
        assertEquals(1, days.filtered(EventFilter.FEEDS).size)
        assertEquals(1, days.filtered(EventFilter.BOTH).size)
    }

    // Night sleep

    @Test
    fun `a nap that starts inside the night window is night sleep`() {
        val day = buildDayHistory(
            feeds = emptyList(),
            naps = listOf(nap(at(13), at(14)), nap(at(19, 15), on(24, 2))),
            zone = zone,
            night = NightWindow.Default,
        ).single()

        val (evening, afternoon) = day.items.filterIsInstance<TimelineItem.Napping>()
        assertTrue(evening.isNight)
        assertFalse(afternoon.isNight)
    }

    // Awake gaps

    /**
     * Awake time runs from one nap's end to the next nap's start, across the day boundary: the
     * night's last sleep is on yesterday, and the morning's first nap still finds it.
     */
    @Test
    fun `awake time runs from each nap's end to the next nap's start, across days`() {
        val lastNight = nap(on(22, 19), at(6, 30))
        val morning = nap(at(9), at(9, 45))
        val afternoon = nap(at(13), at(14, 30))
        val days = buildDayHistory(emptyList(), listOf(lastNight, morning, afternoon), zone)

        val awake = awakeGapsBefore(days)

        assertEquals(Duration.ofMinutes(150), awake[morning.id])
        assertEquals(Duration.ofMinutes(195), awake[afternoon.id])
        assertEquals(2, awake.size)
    }

    @Test
    fun `no awake gap after a nap still in progress, or across an overlap`() {
        val inProgress = nap(at(9), end = null)
        val afterInProgress = nap(at(11), at(12))
        val overlapping = nap(at(11, 30), at(13))
        val days = buildDayHistory(emptyList(), listOf(inProgress, afterInProgress, overlapping), zone)

        assertTrue(awakeGapsBefore(days).isEmpty())
    }

    /** The header's total is the day chart's: wake-up to first nap, between naps, last nap to bed. */
    @Test
    fun `a day's awake total runs from the wake-up to bed`() {
        val naps = listOf(
            nap(on(22, 19), at(6, 30)),
            nap(at(9), at(9, 45)),
            nap(at(13), at(14, 30)),
            nap(at(19, 15), on(24, 6)),
        )

        val today = buildDayHistory(emptyList(), naps, zone, NightWindow.Default).first { it.date.dayOfMonth == 23 }

        assertEquals(Duration.ofMinutes(150 + 195 + 285), today.awake)
    }

    // Fixtures

    private fun feed(start: Instant, end: Instant?) = FeedEntity(
        id = UUID.randomUUID().toString(),
        babyId = 1L,
        type = FeedType.bREAST,
        side = Side.l,
        amountMl = null,
        startTime = start,
        endTime = end,
        createdBy = null,
        createdAt = null,
        updatedAt = null,
        syncState = SyncState.SYNCED,
    )

    private fun nap(start: Instant, end: Instant?) = NapEntity(
        id = UUID.randomUUID().toString(),
        babyId = 1L,
        startTime = start,
        endTime = end,
        createdBy = null,
        createdAt = null,
        updatedAt = null,
        syncState = SyncState.SYNCED,
    )
}
