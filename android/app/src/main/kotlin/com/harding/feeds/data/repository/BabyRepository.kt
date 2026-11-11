package com.harding.feeds.data.repository

import com.harding.feeds.client.apis.BabiesApi
import com.harding.feeds.client.models.BabyDto
import com.harding.feeds.data.local.dao.BabyDao
import com.harding.feeds.data.local.entity.BabyEntity
import com.harding.feeds.data.remote.bodyOrThrow
import com.harding.feeds.data.remote.toEntity
import com.harding.feeds.domain.NightWindow
import com.harding.feeds.domain.toMinuteOfDay
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/**
 * Babies read from the local cache (kept fresh by the sync engine). Creating a baby and setting
 * its night window are online steps, not offline-first writes like feeds: both are rare, and a
 * parent sees at once whether the change saved.
 */
class BabyRepository(
    private val babyDao: BabyDao,
    private val babiesApi: BabiesApi,
) {

    fun babies(): Flow<List<BabyEntity>> = babyDao.babies()

    suspend fun createBaby(name: String, dateOfBirth: LocalDate?): BabyEntity {
        val created = babiesApi.createBaby(BabyDto(name = name, dateOfBirth = dateOfBirth))
            .bodyOrThrow()
            .toEntity()
        babyDao.upsertAll(listOf(created))
        return created
    }

    /** The update is a whole-baby replace, so it sends the name and birth date back unchanged. */
    suspend fun setNightWindow(baby: BabyEntity, window: NightWindow) {
        val changes = BabyDto(
            name = baby.name,
            dateOfBirth = baby.dateOfBirth,
            bedtimeMinute = window.bedtime.toMinuteOfDay(),
            wakeMinute = window.wake.toMinuteOfDay(),
        )
        val updated = babiesApi.updateBaby(baby.id, changes).bodyOrThrow().toEntity()
        babyDao.upsertAll(listOf(updated))
    }
}
