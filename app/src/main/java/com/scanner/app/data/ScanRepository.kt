package com.scanner.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/** Single source of truth for scan metadata + storage. */
class ScanRepository(
    context: Context,
    private val database: ScannerDatabase = ScannerDatabase.get(context),
) {
    private val storage = ScanStorage(context)
    private val scanDao = database.scanDao()
    private val artifactDao = database.artifactDao()

    fun observeScans(): Flow<List<ScanEntity>> = scanDao.observeAll()
    fun observeScan(id: String): Flow<ScanEntity?> = scanDao.observe(id)
    fun observeArtifacts(scanId: String): Flow<List<ArtifactEntity>> =
        artifactDao.observeForScan(scanId)

    suspend fun scan(id: String): ScanEntity? = withContext(Dispatchers.IO) { scanDao.find(id) }

    suspend fun latestScan(): ScanEntity? = withContext(Dispatchers.IO) { scanDao.latest() }

    /** Creates the DB row + folders for a new scan and returns it. */
    suspend fun createScan(name: String = storage.defaultName()): ScanEntity =
        withContext(Dispatchers.IO) {
            val id = storage.newScanId()
            val now = System.currentTimeMillis()
            val entity = ScanEntity(
                id = id,
                name = name,
                createdAt = now,
                updatedAt = now,
                status = ScanStatus.SCANNING,
                sessionDir = storage.sessionDir(id).absolutePath,
                exportDir = storage.exportDir(id).absolutePath,
            )
            scanDao.upsert(entity)
            entity
        }

    suspend fun update(scan: ScanEntity) = withContext(Dispatchers.IO) {
        scanDao.update(scan.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun rename(id: String, name: String) = withContext(Dispatchers.IO) {
        scanDao.rename(id, name, System.currentTimeMillis())
    }

    suspend fun setFavorite(id: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        scanDao.setFavorite(id, favorite, System.currentTimeMillis())
    }

    suspend fun deleteScan(id: String) = withContext(Dispatchers.IO) {
        artifactDao.deleteForScan(id)
        scanDao.delete(id)
        storage.deleteScan(id)
    }

    /** Persists exported artifacts and computes total scan size. */
    suspend fun recordArtifacts(scanId: String, files: List<File>) = withContext(Dispatchers.IO) {
        val artifacts = files.filter { it.exists() }.map { file ->
            ArtifactEntity(
                scanId = scanId,
                path = file.absolutePath,
                format = file.extension.uppercase(),
                bytes = file.length(),
                createdAt = System.currentTimeMillis(),
            )
        }
        artifactDao.insertAll(artifacts)
        val total = File(storage.exportDir(scanId).absolutePath).walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
        scanDao.find(scanId)?.let { scanDao.update(it.copy(sizeBytes = total)) }
        artifacts
    }

    suspend fun artifactsFor(scanId: String): List<ArtifactEntity> =
        withContext(Dispatchers.IO) { artifactDao.listForScan(scanId) }

    fun thumbnailFor(scan: ScanEntity): File = storage.thumbnail(scan.id)

    fun totalBytes(): Long = storage.totalBytes()
}
