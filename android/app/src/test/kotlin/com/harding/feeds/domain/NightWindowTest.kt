package com.harding.feeds.domain

import com.harding.feeds.data.local.entity.BabyEntity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which clock times are night. Bedtime is inside the night and wake time is not, so a nap that
 * starts at exactly 07:00 under a 07:00 wake is a day nap.
 */
class NightWindowTest {

    private val zone: ZoneId = ZoneId.of("Europe/London")
    private val sevenToSeven = NightWindow(LocalTime.of(19, 0), LocalTime.of(7, 0))

    private fun at(hour: Int, minute: Int = 0): Instant =
        LocalDate.of(2026, 11, 6).atTime(hour, minute).atZone(zone).toInstant()

    @Test
    fun `a night that crosses midnight holds the evening and the early morning`() {
        assertTrue(sevenToSeven.contains(at(19), zone))
        assertTrue(sevenToSeven.contains(at(23, 30), zone))
        assertTrue(sevenToSeven.contains(at(3), zone))
        assertTrue(sevenToSeven.contains(at(6, 59), zone))
    }

    @Test
    fun `the day between wake and bedtime is not night`() {
        assertFalse(sevenToSeven.contains(at(7), zone))
        assertFalse(sevenToSeven.contains(at(13), zone))
        assertFalse(sevenToSeven.contains(at(18, 59), zone))
    }

    /** A parent on night shifts could set a window that does not cross midnight. */
    @Test
    fun `a night that does not cross midnight still works`() {
        val earlyHours = NightWindow(LocalTime.of(0, 30), LocalTime.of(8, 0))

        assertTrue(earlyHours.contains(at(2), zone))
        assertFalse(earlyHours.contains(at(23), zone))
    }

    @Test
    fun `a baby with no window set gets the default`() {
        assertEquals(NightWindow.Default, NightWindow.of(baby(bedtimeMinute = null, wakeMinute = null)))
        assertEquals(NightWindow.Default, NightWindow.of(null))
    }

    @Test
    fun `a baby's own window is read from minutes after midnight`() {
        val window = NightWindow.of(baby(bedtimeMinute = 19 * 60 + 30, wakeMinute = 6 * 60 + 45))

        assertEquals(NightWindow(LocalTime.of(19, 30), LocalTime.of(6, 45)), window)
        assertEquals(19 * 60 + 30, window.bedtime.toMinuteOfDay())
    }

    private fun baby(bedtimeMinute: Int?, wakeMinute: Int?) =
        BabyEntity(id = 1L, name = "Baby", dateOfBirth = null, bedtimeMinute, wakeMinute)
}
