package com.scanner.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ScanDao {

    @Query("SELECT * FROM scans ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ScanEntity>>

    @Query("SELECT * FROM scans WHERE id = :id")
    fun observe(id: String): Flow<ScanEntity?>

    @Query("SELECT * FROM scans WHERE id = :id")
    suspend fun find(id: String): ScanEntity?

    @Query("SELECT * FROM scans ORDER BY createdAt DESC LIMIT 1")
    suspend fun latest(): ScanEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(scan: ScanEntity)

    @Update
    suspend fun update(scan: ScanEntity)

    @Query("UPDATE scans SET name = :name, updatedAt = :updatedAt WHERE id = :id")
    suspend fun rename(id: String, name: String, updatedAt: Long)

    @Query("UPDATE scans SET favorite = :favorite, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean, updatedAt: Long)

    @Query("DELETE FROM scans WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM scans")
    fun observeCount(): Flow<Int>
}

@Dao
interface ArtifactDao {

    @Query("SELECT * FROM artifacts WHERE scanId = :scanId ORDER BY createdAt ASC")
    fun observeForScan(scanId: String): Flow<List<ArtifactEntity>>

    @Query("SELECT * FROM artifacts WHERE scanId = :scanId ORDER BY createdAt ASC")
    suspend fun listForScan(scanId: String): List<ArtifactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(artifacts: List<ArtifactEntity>)

    @Query("DELETE FROM artifacts WHERE scanId = :scanId")
    suspend fun deleteForScan(scanId: String)
}
