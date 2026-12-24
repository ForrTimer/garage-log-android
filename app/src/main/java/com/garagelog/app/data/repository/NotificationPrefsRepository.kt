package com.garagelog.app.data.repository

import com.garagelog.app.data.dao.NotificationPrefsDao
import com.garagelog.app.data.entity.NotificationPrefsEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class NotificationPrefsRepository(private val dao: NotificationPrefsDao) {
    fun observe(): Flow<NotificationPrefsEntity> = dao.observe().map { it ?: NotificationPrefsEntity() }.distinctUntilChanged()
    suspend fun get(): NotificationPrefsEntity = dao.get() ?: NotificationPrefsEntity()
    suspend fun upsert(prefs: NotificationPrefsEntity) = dao.upsert(prefs)
}
