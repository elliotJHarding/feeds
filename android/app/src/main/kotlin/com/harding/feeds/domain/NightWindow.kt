package com.harding.feeds.domain

import com.harding.feeds.data.local.entity.BabyEntity
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * The baby's night: from [bedtime] to [wake], in local clock time. It is family data, stored on
 * the baby, so both parents see the same split.
 *
 * A nap is night sleep when it **starts** inside the window. The rule uses the start only, so a
 * parent can predict it at a glance: an 18:50 nap is a day nap under a 19:00 bedtime, however
 * long it runs.
 */
data class NightWindow(val bedtime: LocalTime, val wake: LocalTime) {

    fun contains(instant: Instant, zone: ZoneId): Boolean {
        val time = instant.atZone(zone).toLocalTime()
        // The usual night crosses midnight, so bedtime is later in the day than wake.
        return if (bedtime > wake) time >= bedtime || time < wake
        else time >= bedtime && time < wake
    }

    companion object {
        val Default = NightWindow(LocalTime.of(19, 0), LocalTime.of(7, 0))

        /** The baby's own window, with the default for any end a parent has not set. */
        fun of(baby: BabyEntity?): NightWindow = NightWindow(
            bedtime = baby?.bedtimeMinute?.let(::minuteToTime) ?: Default.bedtime,
            wake = baby?.wakeMinute?.let(::minuteToTime) ?: Default.wake,
        )
    }
}

/** The wire shape: minutes after local midnight. */
fun LocalTime.toMinuteOfDay(): Int = hour * 60 + minute

private fun minuteToTime(minute: Int): LocalTime = LocalTime.of(minute / 60, minute % 60)
