package com.example.data

import kotlinx.coroutines.flow.Flow

class SessionRepository(private val dao: MeasurementSessionDao) {
  val allSessions: Flow<List<MeasurementSessionEntity>> = dao.getAllSessions()

  fun getSessionById(id: Long): Flow<MeasurementSessionEntity?> = dao.getSessionById(id)

  suspend fun saveSession(session: MeasurementSessionEntity): Long = dao.insertSession(session)

  suspend fun markSyncedToHealthConnect(id: Long) = dao.markSyncedToHealthConnect(id)

  suspend fun updateTagAndNotes(id: Long, tag: String, notes: String) =
    dao.updateTagAndNotes(id, tag, notes)

  suspend fun deleteSession(id: Long) = dao.deleteSessionById(id)

  suspend fun clearAll() = dao.deleteAllSessions()
}
