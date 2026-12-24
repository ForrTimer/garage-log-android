package com.garagelog.app.data.repository

import com.garagelog.app.data.dao.LogEntryDao
import com.garagelog.app.data.entity.LogEntryEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

class LogRepository(private val dao: LogEntryDao) {
    fun observeAll(): Flow<List<LogEntryEntity>> = dao.observeAll().distinctUntilChanged()
    suspend fun getById(id: String): LogEntryEntity? = dao.getById(id)
    suspend fun getAll(): List<LogEntryEntity> = dao.getAll()
    suspend fun getAllForSync(): List<LogEntryEntity> = dao.getAllForSync()
    suspend fun upsert(entry: LogEntryEntity) = dao.upsert(entry)
    suspend fun softDelete(id: String) = dao.softDeleteById(id, System.currentTimeMillis())
    suspend fun softDeleteForVehicle(vehicleId: String) = dao.softDeleteForVehicle(vehicleId, System.currentTimeMillis())
    suspend fun deleteAll() = dao.deleteAll()
}
