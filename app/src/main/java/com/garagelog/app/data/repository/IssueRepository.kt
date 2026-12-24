package com.garagelog.app.data.repository

import com.garagelog.app.data.dao.IssueDao
import com.garagelog.app.data.entity.IssueEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

class IssueRepository(private val dao: IssueDao) {
    fun observeAll(): Flow<List<IssueEntity>> = dao.observeAll().distinctUntilChanged()
    suspend fun getById(id: String): IssueEntity? = dao.getById(id)
    suspend fun getAll(): List<IssueEntity> = dao.getAll()
    suspend fun getAllForSync(): List<IssueEntity> = dao.getAllForSync()
    suspend fun upsert(issue: IssueEntity) = dao.upsert(issue)
    suspend fun softDelete(id: String) = dao.softDeleteById(id, System.currentTimeMillis())
    suspend fun softDeleteForVehicle(vehicleId: String) = dao.softDeleteForVehicle(vehicleId, System.currentTimeMillis())
    suspend fun deleteAll() = dao.deleteAll()
}
