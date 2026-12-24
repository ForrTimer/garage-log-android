package com.garagelog.app.data.repository

import com.garagelog.app.data.dao.VehicleDao
import com.garagelog.app.data.entity.VehicleEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

class VehicleRepository(private val dao: VehicleDao) {
    fun observeAll(): Flow<List<VehicleEntity>> = dao.observeAll().distinctUntilChanged()
    suspend fun getById(id: String): VehicleEntity? = dao.getById(id)
    suspend fun getAll(): List<VehicleEntity> = dao.getAll()
    suspend fun getAllForSync(): List<VehicleEntity> = dao.getAllForSync()
    suspend fun count(): Int = dao.count()
    suspend fun upsert(vehicle: VehicleEntity) = dao.upsert(vehicle)
    suspend fun softDelete(id: String) = dao.softDeleteById(id, System.currentTimeMillis())
    suspend fun deleteAll() = dao.deleteAll()

    suspend fun bumpMileageIfHigher(vehicleId: String, mileage: Int, date: String) =
        dao.bumpMileageIfHigher(vehicleId, mileage, date, System.currentTimeMillis())
}
