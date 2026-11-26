package com.diws.appcloner.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.diws.appcloner.data.model.CloneRecord
import kotlinx.coroutines.flow.Flow

@Dao
interface CloneRecordDao {

    @Query("SELECT * FROM clone_records ORDER BY clonedAt DESC")
    fun observeAll(): Flow<List<CloneRecord>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: CloneRecord): Long

    @Update
    suspend fun update(record: CloneRecord)

    @Query("DELETE FROM clone_records WHERE id = :id")
    suspend fun deleteById(id: Int)

    @Query("SELECT * FROM clone_records WHERE clonedPackage = :packageName LIMIT 1")
    suspend fun findByClonedPackage(packageName: String): CloneRecord?
}
