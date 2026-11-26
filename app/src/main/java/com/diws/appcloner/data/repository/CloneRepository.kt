package com.diws.appcloner.data.repository

import com.diws.appcloner.data.db.CloneRecordDao
import com.diws.appcloner.data.model.CloneRecord
import kotlinx.coroutines.flow.Flow

/**
 * Wraps CloneRecordDao and will later coordinate with the
 * APK extraction / modification / signing pipeline (Phases 3-6).
 *
 * For Phase 1 it only exposes database CRUD.
 */
class CloneRepository(private val dao: CloneRecordDao) {

    fun observeClones(): Flow<List<CloneRecord>> = dao.observeAll()

    suspend fun insertClone(record: CloneRecord): Long = dao.insert(record)

    suspend fun updateClone(record: CloneRecord) = dao.update(record)

    suspend fun deleteClone(id: Int) = dao.deleteById(id)
}
