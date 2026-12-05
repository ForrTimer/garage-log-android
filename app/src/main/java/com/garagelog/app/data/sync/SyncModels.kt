package com.garagelog.app.data.sync

import com.garagelog.app.data.entity.IssueEntity
import com.garagelog.app.data.entity.LogEntryEntity
import com.garagelog.app.data.entity.MaintenanceScheduleEntity
import com.garagelog.app.data.entity.NotificationPrefsEntity
import com.garagelog.app.data.entity.PhotoEntity
import com.garagelog.app.data.entity.VehicleEntity
import kotlinx.serialization.Serializable
import java.io.File

/**
 * The single JSON snapshot pushed to/pulled from Drive's appDataFolder. Deliberately separate
 * from the manual-backup DTOs in data/backup — that's a point-in-time export for the owner;
 * this is an ongoing merge format and carries the sync bookkeeping fields (updatedAt/deleted)
 * the backup format has no business knowing about. Photos are NOT included here — their bytes
 * live as separate Drive files, reconciled by SyncRepository via appProperties tags, not by
 * this snapshot (only their existence needs to be knowable, and Drive's file listing already
 * gives us that).
 */
@Serializable
data class SyncSnapshot(
    val vehicles: List<SyncVehicle> = emptyList(),
    val logs: List<SyncLog> = emptyList(),
    val issues: List<SyncIssue> = emptyList(),
    val schedules: List<SyncSchedule> = emptyList(),
    /** Null in snapshots written before reminder settings were synced; the local row then stands. */
    val notificationPrefs: SyncNotificationPrefs? = null,
)

/** The single reminder-settings row. No id/tombstone: there's exactly one, and it's never deleted. */
@Serializable
data class SyncNotificationPrefs(
    val enabled: Boolean,
    val cadence: String,
    val hour: Int,
    val minute: Int,
    val dayOfWeek: Int,
    val dayOfMonth: Int,
    val month: Int,
    val updatedAt: Long,
)

fun NotificationPrefsEntity.toSync() = SyncNotificationPrefs(
    enabled = enabled, cadence = cadence, hour = hour, minute = minute, dayOfWeek = dayOfWeek,
    dayOfMonth = dayOfMonth, month = month, updatedAt = updatedAt,
)

fun SyncNotificationPrefs.toEntity() = NotificationPrefsEntity(
    enabled = enabled, cadence = cadence, hour = hour, minute = minute, dayOfWeek = dayOfWeek,
    dayOfMonth = dayOfMonth, month = month, updatedAt = updatedAt,
)

interface Syncable {
    val id: String
    val updatedAt: Long
    val deleted: Boolean
}

@Serializable
data class SyncVehicle(
    override val id: String,
    val name: String,
    val year: Int?,
    val make: String,
    val model: String,
    val engine: String,
    val drivetrain: String,
    val vin: String,
    val color: String,
    val miles: Int?,
    val milesDate: String,
    val role: String,
    val notes: String,
    val sortOrder: Int,
    // Severe-duty flags were missing here until v10, so every sync reset them to false via
    // toEntity()'s defaults — the same shape of bug that used to wipe vehicle photos.
    val severeDustyAreas: Boolean = false,
    val severeTowing: Boolean = false,
    val severeExtendedIdling: Boolean = false,
    val severeLowSpeedColdWeather: Boolean = false,
    val severeHeavyCityTrafficHot: Boolean = false,
    val severeMountainousHot: Boolean = false,
    val severeFrequentTowing: Boolean = false,
    val severeDeepWater: Boolean = false,
    val trim: String = "",
    val bodyStyle: String = "",
    val cabStyle: String = "",
    val bedLength: String = "",
    val transmissionType: String = "",
    val transmissionSpeeds: Int? = null,
    val cylinders: Int? = null,
    val displacementL: Double? = null,
    val fuelType: String = "",
    val aspiration: String = "",
    /**
     * Shared garage only: which picture is the vehicle's display photo, as the name of its image in
     * Cloud Storage (garages/{g}/vehicles/{id}/{photoKey}.jpg). "" means no photo. null means the
     * record was written before vehicle photos were shared, so it says nothing about the photo and
     * each phone keeps its own.
     */
    val photoKey: String? = null,
    override val updatedAt: Long,
    override val deleted: Boolean,
) : Syncable

@Serializable
data class SyncLog(
    override val id: String,
    val vehicleId: String,
    val date: String,
    val mileage: Int?,
    val category: String,
    val task: String,
    val cost: Double?,
    val parts: String,
    val notes: String,
    val fulfillsScheduleId: String? = null,
    val gallons: Double? = null,
    val fullTank: Boolean = false,
    val missedFillUp: Boolean = false,
    val createdBy: String = "",
    val createdByName: String = "",
    val inProgress: Boolean = false,
    override val updatedAt: Long,
    override val deleted: Boolean,
) : Syncable

@Serializable
data class SyncIssue(
    override val id: String,
    val vehicleId: String,
    val title: String,
    val status: String,
    val priority: String,
    val dateOpened: String,
    val dateResolved: String,
    val description: String,
    val createdBy: String = "",
    val createdByName: String = "",
    override val updatedAt: Long,
    override val deleted: Boolean,
) : Syncable

@Serializable
data class SyncSchedule(
    override val id: String,
    val vehicleId: String,
    val taskName: String,
    val intervalMiles: Int?,
    val intervalMonths: Int?,
    val lastDoneMileage: Int?,
    val lastDoneDate: String?,
    override val updatedAt: Long,
    override val deleted: Boolean,
    val severeIntervalMiles: Int? = null,
    val severeIntervalMonths: Int? = null,
) : Syncable

fun VehicleEntity.toSync() = SyncVehicle(
    id = id, name = name, year = year, make = make, model = model, engine = engine, drivetrain = drivetrain,
    vin = vin, color = color, miles = miles, milesDate = milesDate, role = role, notes = notes,
    sortOrder = sortOrder, updatedAt = updatedAt, deleted = deleted,
    severeDustyAreas = severeDustyAreas, severeTowing = severeTowing, severeExtendedIdling = severeExtendedIdling,
    severeLowSpeedColdWeather = severeLowSpeedColdWeather, severeHeavyCityTrafficHot = severeHeavyCityTrafficHot,
    severeMountainousHot = severeMountainousHot, severeFrequentTowing = severeFrequentTowing, severeDeepWater = severeDeepWater,
    trim = trim, bodyStyle = bodyStyle, cabStyle = cabStyle, bedLength = bedLength,
    transmissionType = transmissionType, transmissionSpeeds = transmissionSpeeds, cylinders = cylinders,
    displacementL = displacementL, fuelType = fuelType, aspiration = aspiration,
    // A display photo's file is named by a fresh id when it's picked, so its name is its key.
    photoKey = photoPath?.let { File(it).nameWithoutExtension }.orEmpty(),
)

fun SyncVehicle.toEntity() = VehicleEntity(
    id = id, name = name, year = year, make = make, model = model, engine = engine, drivetrain = drivetrain,
    vin = vin, color = color, miles = miles, milesDate = milesDate, role = role, notes = notes,
    sortOrder = sortOrder, updatedAt = updatedAt, deleted = deleted,
    severeDustyAreas = severeDustyAreas, severeTowing = severeTowing, severeExtendedIdling = severeExtendedIdling,
    severeLowSpeedColdWeather = severeLowSpeedColdWeather, severeHeavyCityTrafficHot = severeHeavyCityTrafficHot,
    severeMountainousHot = severeMountainousHot, severeFrequentTowing = severeFrequentTowing, severeDeepWater = severeDeepWater,
    trim = trim, bodyStyle = bodyStyle, cabStyle = cabStyle, bedLength = bedLength,
    transmissionType = transmissionType, transmissionSpeeds = transmissionSpeeds, cylinders = cylinders,
    displacementL = displacementL, fuelType = fuelType, aspiration = aspiration,
)

fun LogEntryEntity.toSync() = SyncLog(
    id = id, vehicleId = vehicleId, date = date, mileage = mileage, category = category, task = task,
    cost = cost, parts = parts, notes = notes, fulfillsScheduleId = fulfillsScheduleId,
    gallons = gallons, fullTank = fullTank, missedFillUp = missedFillUp, createdBy = createdBy,
    createdByName = createdByName, inProgress = inProgress, updatedAt = updatedAt, deleted = deleted,
)

fun SyncLog.toEntity() = LogEntryEntity(
    id = id, vehicleId = vehicleId, date = date, mileage = mileage, category = category, task = task,
    cost = cost, parts = parts, notes = notes, fulfillsScheduleId = fulfillsScheduleId,
    gallons = gallons, fullTank = fullTank, missedFillUp = missedFillUp, createdBy = createdBy,
    createdByName = createdByName, inProgress = inProgress, updatedAt = updatedAt, deleted = deleted,
)

fun IssueEntity.toSync() = SyncIssue(
    id = id, vehicleId = vehicleId, title = title, status = status, priority = priority,
    dateOpened = dateOpened, dateResolved = dateResolved, description = description,
    createdBy = createdBy, createdByName = createdByName, updatedAt = updatedAt, deleted = deleted,
)

fun SyncIssue.toEntity() = IssueEntity(
    id = id, vehicleId = vehicleId, title = title, status = status, priority = priority,
    dateOpened = dateOpened, dateResolved = dateResolved, description = description,
    createdBy = createdBy, createdByName = createdByName, updatedAt = updatedAt, deleted = deleted,
)

fun MaintenanceScheduleEntity.toSync() = SyncSchedule(
    id = id, vehicleId = vehicleId, taskName = taskName, intervalMiles = intervalMiles,
    intervalMonths = intervalMonths, lastDoneMileage = lastDoneMileage, lastDoneDate = lastDoneDate,
    updatedAt = updatedAt, deleted = deleted,
    severeIntervalMiles = severeIntervalMiles, severeIntervalMonths = severeIntervalMonths,
)

fun SyncSchedule.toEntity() = MaintenanceScheduleEntity(
    id = id, vehicleId = vehicleId, taskName = taskName, intervalMiles = intervalMiles,
    intervalMonths = intervalMonths, lastDoneMileage = lastDoneMileage, lastDoneDate = lastDoneDate,
    updatedAt = updatedAt, deleted = deleted,
    severeIntervalMiles = severeIntervalMiles, severeIntervalMonths = severeIntervalMonths,
)

/** Whole-record last-write-wins merge: newer `updatedAt` wins outright, including tombstones. */
fun <T : Syncable> mergeById(local: List<T>, remote: List<T>): List<T> {
    val byId = LinkedHashMap<String, T>()
    for (item in local) byId[item.id] = item
    for (item in remote) {
        val existing = byId[item.id]
        if (existing == null || item.updatedAt > existing.updatedAt) {
            byId[item.id] = item
        }
    }
    return byId.values.toList()
}

/**
 * An attachment photo's record in the shared garage (build step 5). The image itself is in Cloud
 * Storage at garages/{g}/photos/{id}.jpg; [vehicleId] is the vehicle of the log or issue it's
 * attached to, which is what firestore.rules and a Standard member's pulls go by.
 */
@Serializable
data class SyncPhoto(
    override val id: String,
    val ownerType: String,
    val ownerId: String,
    val vehicleId: String,
    val addedDate: String,
    val createdBy: String = "",
    override val updatedAt: Long,
    override val deleted: Boolean,
) : Syncable

fun PhotoEntity.toSync(vehicleId: String) = SyncPhoto(
    id = id, ownerType = ownerType, ownerId = ownerId, vehicleId = vehicleId, addedDate = addedDate,
    createdBy = createdBy, updatedAt = updatedAt, deleted = deleted,
)

/** [filePath] is where the image is (or will be, once downloaded) on this phone. */
fun SyncPhoto.toEntity(filePath: String, driveFileId: String?) = PhotoEntity(
    id = id, ownerType = ownerType, ownerId = ownerId, filePath = filePath, addedDate = addedDate,
    driveFileId = driveFileId, updatedAt = updatedAt, deleted = deleted, createdBy = createdBy,
)
