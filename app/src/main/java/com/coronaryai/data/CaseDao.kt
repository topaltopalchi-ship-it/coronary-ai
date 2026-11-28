package com.coronaryai.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CaseDao {
    @Insert
    suspend fun insert(entity: CaseEntity): Long

    @Query("SELECT * FROM cases ORDER BY createdAtEpochMillis DESC")
    fun observeCases(): Flow<List<CaseEntity>>

    @Query("SELECT * FROM cases WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): CaseEntity?

    @Query("UPDATE cases SET reportStatus = :status WHERE id = :id")
    suspend fun updateReportStatus(id: Long, status: String)
}
