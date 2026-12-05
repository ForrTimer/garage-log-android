package com.garagelog.app.data.cloud

import android.content.Context
import androidx.core.content.edit
import androidx.room.withTransaction
import com.garagelog.app.data.db.AppDatabase
import android.net.Uri
import com.garagelog.app.data.entity.NotificationPrefsEntity
import com.garagelog.app.data.entity.PhotoOwnerType
import com.garagelog.app.data.photo.PhotoStore
import com.garagelog.app.data.repository.PhotoRepository
import com.garagelog.app.data.sync.SyncPhoto
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storageMetadata
import java.io.File
import com.garagelog.app.data.repository.IssueRepository
import com.garagelog.app.data.repository.LogRepository
import com.garagelog.app.data.repository.NotificationPrefsRepository
import com.garagelog.app.data.repository.ScheduleRepository
import com.garagelog.app.data.repository.VehicleRepository
import com.garagelog.app.data.sync.SyncIssue
import com.garagelog.app.data.sync.SyncLog
import com.garagelog.app.data.sync.SyncNotificationPrefs
import com.garagelog.app.data.sync.SyncSchedule
import com.garagelog.app.data.sync.SyncVehicle
import com.garagelog.app.data.sync.Syncable
import com.garagelog.app.data.sync.toEntity
import com.garagelog.app.data.sync.toSync
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Two-way sync between Room and the shared garage in Firestore. Replaces the Drive snapshot for
 * anyone in a garage; the merge rule is the one Drive used — per record, the newer `updatedAt`
 * wins, tombstones included — applied per document instead of per snapshot file.
 *
 * Each run pulls, then pushes:
 * - **Pull** what changed since this device last looked, by `serverUpdatedAt`: a server timestamp
 *   set on every write. Pulling by the server's clock rather than `updatedAt` (each device's own
 *   clock) means a device whose clock runs behind can't write something another device's cursor
 *   has already passed.
 * - **Push** rows edited here since the last push (`updatedAt` above a per-collection cursor),
 *   skipping any that just arrived in the pull, so a pulled change isn't echoed straight back.
 *
 * A Standard member pulls only their vehicles' records and pushes vehicles and schedules as the
 * field-masked updates firestore.rules allows (odometer; "last done"). Their pulls can't use the
 * timestamp cursor: `vehicleId in [...]` plus a range on another field needs a composite index,
 * and at family scale fetching their few vehicles' records whole is cheaper than managing one.
 *
 * Two people editing the same record within one sync's window (between this device's pull and its
 * push) is settled by `updatedAt` too: each push is a transaction that won't overwrite a newer copy.
 */
class GarageSync(
    context: Context,
    private val database: AppDatabase,
    private val cloud: GarageCloud,
    private val localData: LocalGarageData,
    private val vehicleRepository: VehicleRepository,
    private val logRepository: LogRepository,
    private val issueRepository: IssueRepository,
    private val scheduleRepository: ScheduleRepository,
    private val photoRepository: PhotoRepository,
    private val photoStore: PhotoStore,
    private val notificationPrefsRepository: NotificationPrefsRepository,
    private val onNotificationPrefsPulled: (NotificationPrefsEntity) -> Unit,
    /**
     * False in a free garage once Plus is enforced: photos then stay on the phone and in Drive,
     * and the storage rules would refuse the upload anyway (design doc: Tier split).
     */
    private val cloudPhotos: () -> Boolean = { true },
) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseFirestore.getInstance()
    private val storage = FirebaseStorage.getInstance()
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Per collection, this run's pulled documents that have no server stamp yet. */
    private val unstamped = mutableMapOf<String, Set<String>>()

    /** True when this device is in a garage and signed in to Firebase, i.e. sync() has work to do. */
    val isActive: Boolean
        get() = auth.currentUser != null && cloud.membership.value.garageId != null

    suspend fun sync() {
        val uid = auth.currentUser?.uid ?: return
        val garageId = cloud.membership.value.garageId ?: return

        // Re-read membership every run: an admin may have changed this person's role or vehicles,
        // what Standard members may do, or removed them.
        val member = db.document("garages/$garageId/members/$uid").get(Source.SERVER).await()
        val role = member.getString("role")
        if (role == null) {
            // Removed. A Standard member's copy of someone else's vehicles goes with them; an
            // admin's records stay (they may have brought most of them).
            if (cloud.membership.value.isStandard) localData.clearAll()
            cloud.forgetGarage()
            error("You're no longer a member of the shared garage.")
        }
        val vehicleIds = member.stringList("vehicleIds")
        val garage = db.document("garages/$garageId").get(Source.SERVER).await()
        val permissions = StandardPermissions.from(garage.get("standardPermissions") as? Map<*, *>)
        cloud.updateAccess(role, vehicleIds, permissions)
        val scope = if (role == GarageCloud.ROLE_ADMIN) Scope.All else Scope.Vehicles(vehicleIds)
        // A vehicle an admin took away leaves this phone, records and all.
        if (scope is Scope.Vehicles) localData.keepOnlyVehicles(vehicleIds)

        // Pull everything first, apply it in one transaction (one Room invalidation, one UI
        // recompute — the lesson from the Drive sync's row-at-a-time freeze), then push.
        val pulled = Pulled(
            vehicles = pull(garageId, GarageCloud.VEHICLES, scope, SyncVehicle.serializer()),
            schedules = pull(garageId, GarageCloud.SCHEDULES, scope, SyncSchedule.serializer()),
            logs = pull(garageId, GarageCloud.LOGS, scope, SyncLog.serializer()),
            issues = pull(garageId, GarageCloud.ISSUES, scope, SyncIssue.serializer()),
            photos = pull(garageId, GarageCloud.PHOTOS, scope, SyncPhoto.serializer()),
        )
        apply(pulled)
        // Entries from before "added by" stamps get this person's now, and go up with this push.
        localData.stampOwnEntries(uid, cloud.currentStamp, isOwner = garage.getString("createdBy") == uid)
        photoRepository.stampUnowned(uid)

        // What a Standard member may write on vehicles and schedules; null = whole records.
        val vehicleMask = if (scope is Scope.Vehicles && !permissions.editVehicles) VEHICLE_MASK else null
        val scheduleMask = if (scope is Scope.Vehicles && !permissions.editSchedules) SCHEDULE_MASK else null
        // Display photos picked before they were shared go up once, from an admin's phone.
        val photosSharedKey = "vehicle_photos_shared_$garageId"
        if (scope is Scope.All && !prefs.getBoolean(photosSharedKey, false)) {
            val now = System.currentTimeMillis()
            vehicleRepository.getAllForSync().filter { it.photoPath != null && !it.deleted }
                .forEach { vehicleRepository.upsert(it.copy(updatedAt = now)) }
        }
        val localVehicles = vehicleRepository.getAllForSync().associateBy { it.id }
        push(garageId, GarageCloud.VEHICLES, localVehicles.values.map { it.toSync() }, pulled.vehicles, scope, SyncVehicle.serializer(), vehicleMask,
            restore = { remote ->
                val here = localVehicles[remote.id]?.photoPath
                val path = displayPhotoPath(remote, here)
                if (here != null && here != path) photoStore.delete(here)
                vehicleRepository.upsert(remote.toEntity().copy(photoPath = path))
            },
            // Only an admin's phone sets the garage's display photos (Standard pushes leave photoKey out).
            beforeWrite = { vehicle ->
                val path = localVehicles[vehicle.id]?.photoPath
                if (scope is Scope.All && !vehicle.photoKey.isNullOrEmpty() && path != null) uploadVehiclePhoto(garageId, vehicle, File(path))
            },
        ) { it.id }
        if (scope is Scope.All) prefs.edit { putBoolean(photosSharedKey, true) }
        push(garageId, GarageCloud.SCHEDULES, scheduleRepository.getAllForSync().map { it.toSync() }, pulled.schedules, scope, SyncSchedule.serializer(), scheduleMask,
            restore = { scheduleRepository.upsert(it.toEntity()) }) { it.vehicleId }
        push(garageId, GarageCloud.LOGS, logRepository.getAllForSync().map { it.toSync() }, pulled.logs, scope, SyncLog.serializer(), null,
            restore = { logRepository.upsert(it.toEntity()) }) { it.vehicleId }
        push(garageId, GarageCloud.ISSUES, issueRepository.getAllForSync().map { it.toSync() }, pulled.issues, scope, SyncIssue.serializer(), null,
            restore = { issueRepository.upsert(it.toEntity()) }) { it.vehicleId }
        pushPhotos(garageId, pulled.photos, scope)
        downloadMissingPhotos(garageId)
        downloadMissingVehiclePhotos(garageId)

        syncNotificationPrefs(uid)
    }

    private sealed interface Scope {
        data object All : Scope
        data class Vehicles(val ids: List<String>) : Scope
    }

    private data class Pulled(
        val vehicles: List<SyncVehicle>,
        val schedules: List<SyncSchedule>,
        val logs: List<SyncLog>,
        val issues: List<SyncIssue>,
        val photos: List<SyncPhoto>,
    )

    private suspend fun <T> pull(garageId: String, collection: String, scope: Scope, serializer: KSerializer<T>): List<T> {
        val ref = db.collection("garages/$garageId/$collection")
        val docs: List<DocumentSnapshot> = when (scope) {
            Scope.All -> {
                val cursor = pullCursor(garageId, collection)
                val query = if (cursor == null) ref else ref.whereGreaterThan(SERVER_UPDATED_AT, cursor)
                val result = query.get(Source.SERVER).await().documents
                // Documents written before sync existed (the first upload) carry no server stamp, so
                // no cursor can ever pass them; the push below re-sends them once to stamp them.
                unstamped[collection] = result.filter { it.getTimestamp(SERVER_UPDATED_AT) == null }.map { it.id }.toSet()
                android.util.Log.d("GarageSync", "pull $collection since $cursor: ${result.size} docs, ${unstamped[collection]?.size} unstamped")
                result.mapNotNull { it.getTimestamp(SERVER_UPDATED_AT) }.maxOrNull()?.let { setPullCursor(garageId, collection, it) }
                result
            }
            // Firestore caps an `in` at 30 values.
            is Scope.Vehicles -> scope.ids.chunked(30).flatMap { chunk ->
                val field = if (collection == GarageCloud.VEHICLES) FieldPath.documentId() else FieldPath.of("vehicleId")
                ref.whereIn(field, chunk).get(Source.SERVER).await().documents
            }
        }
        return docs.mapNotNull { doc -> doc.data?.let { decode(it, serializer) } }
    }

    private suspend fun apply(pulled: Pulled) {
        val localVehicles = vehicleRepository.getAllForSync().associateBy { it.id }
        val localSchedules = scheduleRepository.getAllForSync().associateBy { it.id }
        val localLogs = logRepository.getAllForSync().associateBy { it.id }
        val localIssues = issueRepository.getAllForSync().associateBy { it.id }
        val localPhotos = photoRepository.getAllForSync().associateBy { it.id }
        val goneFiles = mutableListOf<String>()
        database.withTransaction {
            // toEntity() leaves photoPath null (the bug that ate vehicle photos under Drive sync);
            // the record's photoKey decides it instead. See displayPhotoPath.
            pulled.vehicles.newerThan(localVehicles.mapValues { it.value.updatedAt }).forEach {
                val here = localVehicles[it.id]?.photoPath
                val path = displayPhotoPath(it, here)
                if (here != null && here != path) goneFiles += here
                vehicleRepository.upsert(it.toEntity().copy(photoPath = path))
            }
            pulled.schedules.newerThan(localSchedules.mapValues { it.value.updatedAt }).forEach { scheduleRepository.upsert(it.toEntity()) }
            pulled.logs.newerThan(localLogs.mapValues { it.value.updatedAt }).forEach { logRepository.upsert(it.toEntity()) }
            pulled.issues.newerThan(localIssues.mapValues { it.value.updatedAt }).forEach { issueRepository.upsert(it.toEntity()) }
            pulled.photos.newerThan(localPhotos.mapValues { it.value.updatedAt }).forEach { remote ->
                val here = localPhotos[remote.id]
                val path = here?.filePath ?: photoStore.fileForPhotoId(remote.id).absolutePath
                if (remote.deleted) goneFiles += path
                photoRepository.upsert(remote.toEntity(path, here?.driveFileId))
            }
        }
        goneFiles.forEach { photoStore.delete(it) }
    }

    private fun <T : Syncable> List<T>.newerThan(local: Map<String, Long>): List<T> =
        filter { remote -> local[remote.id]?.let { remote.updatedAt > it } ?: true }

    /**
     * [vehicleOf] gives the vehicle a record belongs to (a vehicle's own id for vehicles), for
     * scoping a Standard member's pushes. [mask] is the fields a Standard member may write on this
     * collection, or null if they may write whole records.
     *
     * Edits go one at a time, not batched. The rules may refuse a Standard member's write (an admin
     * switched a permission off while this phone had an edit waiting), and a refused batch would
     * refuse everything with it, every sync, forever. A refused record, or one someone else has
     * since saved a newer copy of, is put back the way the garage has it via [restore], so the
     * phone shows what's true instead of an edit that will never land.
     */
    private suspend fun <T : Syncable> push(
        garageId: String,
        collection: String,
        local: List<T>,
        justPulled: List<T>,
        scope: Scope,
        serializer: KSerializer<T>,
        mask: List<String>?,
        restore: suspend (T) -> Unit,
        /** Runs before each record is written: a photo's image goes up before its record does. */
        beforeWrite: suspend (T) -> Unit = {},
        vehicleOf: (T) -> String,
    ) {
        val cursorKey = "push_${garageId}_$collection"
        val cursor = prefs.getLong(cursorKey, 0L)
        val arrived = justPulled.associate { it.id to it.updatedAt }
        val changed = local.filter { it.updatedAt > cursor }
        // Only an admin may write whole records, so only an admin's device restamps.
        val restamp = if (scope is Scope.All) unstamped[collection].orEmpty() else emptySet()
        if (changed.isEmpty() && restamp.isEmpty()) return

        val toSend = (changed.filter { arrived[it.id] != it.updatedAt } + local.filter { it.id in restamp })
            .distinctBy { it.id }
            .filter { scope !is Scope.Vehicles || vehicleOf(it) in scope.ids }
        val ref = db.collection("garages/$garageId/$collection")
        fun fieldsOf(record: T) =
            json.encodeToJsonElement(serializer, record).toFirestore().asMap() + (SERVER_UPDATED_AT to FieldValue.serverTimestamp())

        // Records only being restamped (never edited since the first upload) can't be racing
        // anyone's edit, so the admin's first restamp of everything still goes in plain batches.
        val changedIds = changed.mapTo(HashSet()) { it.id }
        val edited = toSend.filter { it.id in changedIds }
        if (scope is Scope.All) {
            (toSend - edited.toSet()).chunked(BATCH_SIZE).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { record -> beforeWrite(record); batch.set(ref.document(record.id), fieldsOf(record)) }
                batch.commit().await()
            }
        }
        // Each edit is a transaction that writes only if the garage's copy isn't newer. Someone
        // else may have saved the same record after this run's pull; without the check, whoever
        // pushed last won even with the older edit. When theirs is newer, it replaces the edit
        // here instead: the same rule the pull uses.
        edited.forEach { record ->
            val doc = ref.document(record.id)
            beforeWrite(record)
            try {
                val newerThere = db.runTransaction { tx ->
                    val there = tx.get(doc)
                    val theirs = there.getLong("updatedAt")
                    if (there.exists() && theirs != null && theirs > record.updatedAt) return@runTransaction there.data
                    when {
                        mask != null -> tx.update(doc, fieldsOf(record).filterKeys { it in mask || it == SERVER_UPDATED_AT })
                        // Their vehicles' sort order is their own phone's business, and a vehicle
                        // is only ever deleted by an admin.
                        // Display photos are set from an admin's phone.
                        scope is Scope.Vehicles && collection == GarageCloud.VEHICLES ->
                            tx.update(doc, fieldsOf(record) - "sortOrder" - "deleted" - "photoKey")
                        else -> tx.set(doc, fieldsOf(record))
                    }
                    null
                }.await()
                newerThere?.let { decode(it, serializer) }?.let {
                    android.util.Log.d("GarageSync", "$collection/${record.id} is newer in the garage; keeping that")
                    restore(it)
                }
            } catch (e: FirebaseFirestoreException) {
                if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
                android.util.Log.d("GarageSync", "refused $collection/${record.id}; restoring the garage's copy")
                doc.get(Source.SERVER).await().data?.let { decode(it, serializer) }?.let { restore(it) }
            }
        }
        // Everything considered this run is now either in the garage or came from it.
        changed.maxOfOrNull { it.updatedAt }?.let { prefs.edit { putLong(cursorKey, it) } }
    }

    /**
     * Attachment photos (build step 5). The record goes through [push] like a log's, and each live
     * photo's image goes up to Cloud Storage just before its record, so a record in the garage
     * always has its image there. A photo whose image isn't on this phone isn't sent.
     */
    private suspend fun pushPhotos(garageId: String, justPulled: List<SyncPhoto>, scope: Scope) {
        if (!cloudPhotos()) return
        val logVehicles = logRepository.getAllForSync().associate { it.id to it.vehicleId }
        val issueVehicles = issueRepository.getAllForSync().associate { it.id to it.vehicleId }
        val photos = photoRepository.getAllForSync().associateBy { it.id }
        val local = photos.values.mapNotNull { photo ->
            val vehicleId = when (photo.ownerType) {
                PhotoOwnerType.LOG.name -> logVehicles[photo.ownerId]
                PhotoOwnerType.ISSUE.name -> issueVehicles[photo.ownerId]
                else -> null
            } ?: return@mapNotNull null
            if (!photo.deleted && !File(photo.filePath).exists()) return@mapNotNull null
            photo.toSync(vehicleId)
        }
        push(
            garageId, GarageCloud.PHOTOS, local, justPulled, scope, SyncPhoto.serializer(), null,
            restore = { remote ->
                val here = photos[remote.id]
                photoRepository.upsert(remote.toEntity(here?.filePath ?: photoStore.fileForPhotoId(remote.id).absolutePath, here?.driveFileId))
            },
            beforeWrite = { photo ->
                if (!photo.deleted) {
                    imageRef(garageId, photo.id)
                        .putFile(Uri.fromFile(File(photos.getValue(photo.id).filePath)), storageMetadata { contentType = "image/jpeg" })
                        .await()
                }
            },
        ) { it.vehicleId }
    }

    /**
     * Photos whose record came from the garage but whose image isn't on this phone yet. One that
     * fails is tried again next sync rather than failing the whole sync.
     */
    private suspend fun downloadMissingPhotos(garageId: String) {
        photoRepository.getAllForSync().filter { !it.deleted && !File(it.filePath).exists() }.forEach { photo ->
            val dest = photoStore.fileForPhotoId(photo.id)
            try {
                imageRef(garageId, photo.id).getFile(dest).await()
                if (photo.filePath != dest.absolutePath) photoRepository.upsert(photo.copy(filePath = dest.absolutePath))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.d("GarageSync", "photo ${photo.id} not downloaded: ${(e as? StorageException)?.errorCode ?: e.message}")
                dest.delete()
            }
        }
    }

    private fun imageRef(garageId: String, photoId: String) = storage.reference.child("garages/$garageId/photos/$photoId.jpg")

    /**
     * Where a vehicle's display photo lives on this phone once [remote] is applied. [here] is this
     * phone's current one. A record from before photos were shared (null photoKey) leaves it alone;
     * "" means the garage has none. Otherwise it's the key's file, which
     * [downloadMissingVehiclePhotos] fetches if it isn't here yet.
     */
    private fun displayPhotoPath(remote: SyncVehicle, here: String?): String? = when (val key = remote.photoKey) {
        null -> here
        "" -> null
        else -> photoStore.fileForPhotoId(key).absolutePath
    }

    private fun vehicleImageRef(garageId: String, vehicleId: String, key: String) =
        storage.reference.child("garages/$garageId/vehicles/$vehicleId/$key.jpg")

    /** Uploads a display photo unless the garage already has it (a photo's key never changes). */
    private suspend fun uploadVehiclePhoto(garageId: String, vehicle: SyncVehicle, file: File) {
        if (!file.exists() || !cloudPhotos()) return
        val ref = vehicleImageRef(garageId, vehicle.id, vehicle.photoKey ?: return)
        try {
            ref.metadata.await()
            return
        } catch (e: StorageException) {
            if (e.errorCode != StorageException.ERROR_OBJECT_NOT_FOUND) throw e
        }
        ref.putFile(Uri.fromFile(file), storageMetadata { contentType = "image/jpeg" }).await()
    }

    /** Display photos the garage named that aren't on this phone yet. A failure waits for next sync. */
    private suspend fun downloadMissingVehiclePhotos(garageId: String) {
        vehicleRepository.getAllForSync().filter { !it.deleted && it.photoPath != null && !File(it.photoPath).exists() }.forEach { vehicle ->
            val dest = File(vehicle.photoPath!!)
            try {
                vehicleImageRef(garageId, vehicle.id, dest.nameWithoutExtension).getFile(dest).await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.d("GarageSync", "vehicle photo ${vehicle.id} not downloaded: ${(e as? StorageException)?.errorCode ?: e.message}")
                dest.delete()
            }
        }
    }

    /** Reminder settings are per person, not per garage: users/{uid}/private/notificationPrefs. */
    private suspend fun syncNotificationPrefs(uid: String) {
        val ref = db.document("users/$uid/private/notificationPrefs")
        val local = notificationPrefsRepository.get().toSync()
        val remote = ref.get(Source.SERVER).await().data?.let { decode(it, SyncNotificationPrefs.serializer()) }
        when {
            remote != null && remote.updatedAt > local.updatedAt -> {
                notificationPrefsRepository.upsert(remote.toEntity())
                onNotificationPrefsPulled(remote.toEntity())
            }
            remote == null || local.updatedAt > remote.updatedAt ->
                ref.set(json.encodeToJsonElement(SyncNotificationPrefs.serializer(), local).toFirestore().asMap(), SetOptions.merge()).await()
        }
    }

    private fun <T> decode(data: Map<String, Any?>, serializer: KSerializer<T>): T? =
        runCatching { json.decodeFromJsonElement(serializer, data.toJson()) }.getOrNull()

    private fun pullCursor(garageId: String, collection: String): Timestamp? {
        val seconds = prefs.getLong("pull_${garageId}_${collection}_s", -1L)
        if (seconds < 0) return null
        return Timestamp(seconds, prefs.getInt("pull_${garageId}_${collection}_n", 0))
    }

    private fun setPullCursor(garageId: String, collection: String, at: Timestamp) {
        prefs.edit {
            putLong("pull_${garageId}_${collection}_s", at.seconds)
            putInt("pull_${garageId}_${collection}_n", at.nanoseconds)
        }
    }

    companion object {
        const val SERVER_UPDATED_AT = "serverUpdatedAt"
        private const val PREFS_NAME = "garage_log_cloud_sync"
        private const val BATCH_SIZE = 400
        // Must match what firestore.rules lets a Standard member change.
        private val VEHICLE_MASK = listOf("miles", "milesDate", "updatedAt")
        private val SCHEDULE_MASK = listOf("lastDoneMileage", "lastDoneDate", "updatedAt")
    }
}

@Suppress("UNCHECKED_CAST")
private fun Any?.asMap(): Map<String, Any?> = this as Map<String, Any?>

/** Firestore's maps back to kotlinx JSON. Timestamps (serverUpdatedAt) aren't model fields; dropped. */
private fun Any?.toJson(): JsonElement = when (this) {
    null -> JsonNull
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is Map<*, *> -> JsonObject(
        entries.filter { it.value !is Timestamp }.associate { it.key.toString() to it.value.toJson() },
    )
    is List<*> -> JsonArray(map { it.toJson() })
    else -> JsonNull
}
