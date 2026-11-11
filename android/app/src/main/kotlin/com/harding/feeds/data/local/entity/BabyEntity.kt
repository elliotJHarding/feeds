package com.harding.feeds.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDate

@Entity(tableName = "babies")
data class BabyEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val dateOfBirth: LocalDate?,
    /** Start of the night, in minutes after local midnight. Null until a parent sets it. */
    val bedtimeMinute: Int? = null,
    /** End of the night, in minutes after local midnight. Null until a parent sets it. */
    val wakeMinute: Int? = null,
)
