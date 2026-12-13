package com.garagelog.app.data.sync

import androidx.room.withTransaction
import com.garagelog.app.data.auth.AuthManager
import com.garagelog.app.data.cloud.GarageSync
import com.garagelog.app.data.db.AppDatabase
import com.garagelog.app.data.entity.NotificationPrefsEntity
import com.garagelog.app.data.entity.PhotoEntity
import com.garagelog.app.data.photo.PhotoStore
import com.garagelog.app.data.repository.IssueRepository
import com.garagelog.app.data.repository.LogRepository
import com.garagelog.app.data.repository.NotificationPrefsRepository
import com.garagelog.app.data.repository.PhotoRepository
import com.garagelog.app.data.repository.ScheduleRepository
import com.garagelog.app.data.repository.VehicleRepository
import com.garagelog.app.util.todayIso
import java.io.File
import kotlinx.serialization.json.Json

private const val SNAPSHOT_FILE_NAME = "garage-log-sync.json"
private const val PHOTO_KIND_KEY = "kind"
private const val PHOTO_KIND_VALUE = "photo"

class SyncRepository(
    private val database: AppDatabase,
    private val authManager: AuthManager,
    private val driveApi: DriveApiClient,
    private val vehicleRepository: VehicleRepository,
    private val logRepository: LogRepository,
    private val issueRepository: IssueRepository,
    private val scheduleRepository: ScheduleRepository,
    private val photoRepository: PhotoRepository,
    private val photoStore: PhotoStore,
    private val notificationPrefsRepository: NotificationPrefsRepository,
    /** The reminder alarm is per-device OS state, so a pulled settings change must re-arm it here. */
    private val onNotificationPrefsPulled: (NotificationPrefsEntity) -> Unit,
    private val statusHolder: SyncStatusHolder,
    /** In a shared garage, records sync through Firestore instead of the Drive snapshot. */
    private val garageSync: GarageSync,
    /** A second, optional place for the same snapshot: a file in any storage app (OneDrive etc.). */
    private val fileSyncStore: FileSyncStore? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Pulls + merges + pushes everything in one pass. Silently no-ops if neither Drive nor a sync file is connected. */
    suspend fun sync() {
        if (garageSync.isActive) {
            syncGarage()
            return
        }
        val token = authManager.getValidAccessToken()
        val fileStore = fileSyncStore?.store()
        if (token == null && fileStore == null) return
        statusHolder.onSyncStarted()
        runCatching {
            if (token != null) {
                syncData(DriveSnapshotStore(driveApi, token, SNAPSHOT_FILE_NAME))
                syncPhotos(token)
            }
            // After Drive, so the file also gets what Drive just brought in (and Drive gets the
            // file's changes on the next pass).
            if (fileStore != null) {
                runCatching { syncData(fileStore) }
                    .onFailure { throw IllegalStateException("${fileStore.label}: ${it.message}", it) }
            }
        }.onSuccess {
            statusHolder.onSyncSucceeded()
        }.onFailure { error ->
            statusHolder.onSyncFailed(error.message)
        }
    }

    /** Records and attachment photos both go through the garage (photos in Cloud Storage). */
    private suspend fun syncGarage() {
        statusHolder.onSyncStarted()
        try {
            garageSync.sync()
            statusHolder.onSyncSucceeded()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            statusHolder.onSyncFailed(e.message)
        }
    }

    private suspend fun syncData(store: SnapshotStore) {
        // A failed download now fails the sync instead of being read as "empty" and overwritten.
        val remoteSnapshot = store.read()?.let { text ->
            runCatching { json.decodeFromString(SyncSnapshot.serializer(), text) }
                .getOrDefault(SyncSnapshot())
        } ?: SyncSnapshot()

        val localVehicles = vehicleRepository.getAllForSync()
        val localPhotoPathById = localVehicles.associate { it.id to it.photoPath }

        val localSnapshot = SyncSnapshot(
            vehicles = localVehicles.map { it.toSync() },
            logs = logRepository.getAllForSync().map { it.toSync() },
            issues = issueRepository.getAllForSync().map { it.toSync() },
            schedules = scheduleRepository.getAllForSync().map { it.toSync() },
        )

        // Same last-write-wins rule as mergeById, for the one settings record.
        val localPrefs = notificationPrefsRepository.get().toSync()
        val pulledPrefs = remoteSnapshot.notificationPrefs?.takeIf { it.updatedAt > localPrefs.updatedAt }

        val merged = SyncSnapshot(
            vehicles = mergeById(localSnapshot.vehicles, remoteSnapshot.vehicles),
            logs = mergeById(localSnapshot.logs, remoteSnapshot.logs),
            issues = mergeById(localSnapshot.issues, remoteSnapshot.issues),
            schedules = mergeById(localSnapshot.schedules, remoteSnapshot.schedules),
            notificationPrefs = pulledPrefs ?: localPrefs,
        )

        // Applying the merge one row at a time meant one Room write per entity — each of which
        // individually invalidates and re-triggers every observing Flow, which cascades into a
        // full GarageLogUiState recompute+recomposition via the ViewModel's combine(). For a
        // vehicle with years of log history that's dozens of writes firing in a tight sequential
        // loop on every single sync (which runs after nearly every mutation in the app), which is
        // what read as the whole app "freezing" for a second or two after any save. Wrapping the
        // whole merge in one transaction makes it one write, one invalidation, one recompute —
        // and is more correct besides: a mid-sync process death used to leave some entity types
        // merged and others not.
        database.withTransaction {
            // photoPath isn't part of SyncVehicle at all (this device's own display photo isn't
            // synced across devices, same as PhotoEntity attachments per the class doc above) — so
            // SyncVehicle.toEntity() always defaults it to null. Without restoring it here, every
            // single sync (fired after nearly every write in the app) silently wiped the vehicle's
            // photo back to null a few seconds after it was picked, since the DB row itself really
            // was overwritten with photoPath = null on each merge. This was the actual root cause of
            // the "photo disappears" bug — the picker/copy-timing fixes before this were all correct
            // but couldn't have worked, since the very next sync undid them regardless.
            merged.vehicles.forEach { vehicleRepository.upsert(it.toEntity().copy(photoPath = localPhotoPathById[it.id])) }
            merged.logs.forEach { logRepository.upsert(it.toEntity()) }
            merged.issues.forEach { issueRepository.upsert(it.toEntity()) }
            merged.schedules.forEach { scheduleRepository.upsert(it.toEntity()) }
            pulledPrefs?.let { notificationPrefsRepository.upsert(it.toEntity()) }
        }
        pulledPrefs?.let { onNotificationPrefsPulled(it.toEntity()) }

        store.write(json.encodeToString(SyncSnapshot.serializer(), merged))
    }

    private suspend fun syncPhotos(token: String) {
        val localPhotos = photoRepository.getAllForSync()
        val localById = localPhotos.associateBy { it.id }

        // Push: local tombstones with a still-live Drive copy get deleted remotely, and any
        // never-uploaded live photo gets uploaded.
        for (photo in localPhotos) {
            if (photo.deleted) {
                if (photo.driveFileId != null) {
                    runCatching { driveApi.deleteFile(token, photo.driveFileId) }
                    photoRepository.upsert(photo.copy(driveFileId = null))
                }
                continue
            }
            if (photo.driveFileId == null) {
                val localFile = File(photo.filePath)
                if (localFile.exists()) {
                    val newFileId = runCatching {
                        driveApi.uploadPhoto(token, localFile, photo.id, photo.ownerType, photo.ownerId)
                    }.getOrNull()
                    if (newFileId != null) photoRepository.upsert(photo.copy(driveFileId = newFileId))
                }
            }
        }

        // Pull: any Drive photo we've never seen locally at all gets downloaded.
        val remotePhotoFiles = driveApi.listFilesByProperty(token, PHOTO_KIND_KEY, PHOTO_KIND_VALUE)
        for (remoteFile in remotePhotoFiles) {
            val photoId = remoteFile.appProperties["photoId"] ?: continue
            val ownerType = remoteFile.appProperties["ownerType"] ?: continue
            val ownerId = remoteFile.appProperties["ownerId"] ?: continue
            if (localById.containsKey(photoId)) continue // already known here, whether live or tombstoned

            val destFile = photoStore.fileForPhotoId(photoId)
            val downloaded = runCatching { driveApi.downloadToFile(token, remoteFile.id, destFile) }.isSuccess
            if (downloaded) {
                photoRepository.upsert(
                    PhotoEntity(
                        id = photoId,
                        ownerType = ownerType,
                        ownerId = ownerId,
                        filePath = destFile.absolutePath,
                        addedDate = todayIso(),
                        driveFileId = remoteFile.id,
                        updatedAt = System.currentTimeMillis(),
                        deleted = false,
                    ),
                )
            }
        }
    }
}
