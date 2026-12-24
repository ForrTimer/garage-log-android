package com.garagelog.app.data.repository

import com.garagelog.app.data.dao.PhotoDao
import com.garagelog.app.data.entity.PhotoEntity
import kotlinx.coroutines.flow.Flow

class PhotoRepository(private val dao: PhotoDao) {
    suspend fun getAll(): List<PhotoEntity> = dao.getAll()
    suspend fun getAllForSync(): List<PhotoEntity> = dao.getAllForSync()
    fun observeForOwner(ownerType: String, ownerId: String): Flow<List<PhotoEntity>> =
        dao.observeForOwner(ownerType, ownerId)
    suspend fun getForOwner(ownerType: String, ownerId: String): List<PhotoEntity> =
        dao.getForOwner(ownerType, ownerId)
    suspend fun upsert(photo: PhotoEntity) = dao.upsert(photo)
    suspend fun softDelete(id: String) = dao.softDeleteById(id, System.currentTimeMillis())
    suspend fun softDeleteForOwner(ownerType: String, ownerId: String) =
        dao.softDeleteForOwner(ownerType, ownerId, System.currentTimeMillis())
    suspend fun softDeleteForVehicle(vehicleId: String) = dao.softDeleteForVehicle(vehicleId, System.currentTimeMillis())
    suspend fun stampUnowned(uid: String) = dao.stampUnowned(uid)
    suspend fun deleteAll() = dao.deleteAll()
}
