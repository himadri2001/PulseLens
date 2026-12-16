package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MeasurementSessionDao {
  @Query("SELECT * FROM measurement_sessions ORDER BY timestampMs DESC")
  fun getAllSessions(): Flow<List<MeasurementSessionEntity>>

  @Query("SELECT * FROM measurement_sessions WHERE id = :id")
  fun getSessionById(id: Long): Flow<MeasurementSessionEntity?>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertSession(session: MeasurementSessionEntity): Long

  @Query("UPDATE measurement_sessions SET syncedToHealthConnect = 1 WHERE id = :id")
  suspend fun markSyncedToHealthConnect(id: Long)

  @Query("UPDATE measurement_sessions SET tag = :tag, notes = :notes WHERE id = :id")
  suspend fun updateTagAndNotes(id: Long, tag: String, notes: String)

  @Query("DELETE FROM measurement_sessions WHERE id = :id")
  suspend fun deleteSessionById(id: Long)

  @Query("DELETE FROM measurement_sessions")
  suspend fun deleteAllSessions()
}
