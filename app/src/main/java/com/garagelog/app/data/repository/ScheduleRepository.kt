package com.garagelog.app.data.repository

import com.garagelog.app.data.dao.MaintenanceScheduleDao
import com.garagelog.app.data.entity.MaintenanceScheduleEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

class ScheduleRepository(private val dao: MaintenanceScheduleDao) {
    fun observeAll(): Flow<List<MaintenanceScheduleEntity>> = dao.observeAll().distinctUntilChanged()
    suspend fun getById(id: String): MaintenanceScheduleEntity? = dao.getById(id)
    suspend fun getAll(): List<MaintenanceScheduleEntity> = dao.getAll()
    suspend fun getAllForSync(): List<MaintenanceScheduleEntity> = dao.getAllForSync()
    suspend fun upsert(schedule: MaintenanceScheduleEntity) = dao.upsert(schedule)
    suspend fun softDelete(id: String) = dao.softDeleteById(id, System.currentTimeMillis())
    suspend fun softDeleteForVehicle(vehicleId: String) = dao.softDeleteForVehicle(vehicleId, System.currentTimeMillis())
    suspend fun deleteAll() = dao.deleteAll()
}
