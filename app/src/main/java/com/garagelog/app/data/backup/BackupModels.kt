package com.garagelog.app.data.backup

import com.garagelog.app.data.entity.IssuePriority
import com.garagelog.app.data.entity.IssueStatus
import com.garagelog.app.data.entity.LogCategory
import kotlinx.serialization.Serializable

/**
 * Mirrors the PWA's flat backup JSON shape ({vehicles, logs, issues})
 * so an export from the old web app can still be imported here — extended with
 * maintenanceSchedules, additively, so older exports (missing that key) still parse.
 * `ignoreUnknownKeys` means an older export's buildPhases/buildSteps keys (from before the
 * Build tab was retired) are simply skipped on import rather than rejected.
 *
 * Numeric-looking fields are kept as String? rather than Int/Double because the PWA
 * itself stores them inconsistently (raw numbers in the original seed, but strings
 * pulled straight from <input> elements after any edit) — parsing leniently at the
 * point of use avoids rejecting a real-world export over that inconsistency.
 */
@Serializable
data class BackupData(
    val vehicles: List<BackupVehicle> = emptyList(),
    val logs: List<BackupLog> = emptyList(),
    val issues: List<BackupIssue> = emptyList(),
    val maintenanceSchedules: List<BackupSchedule> = emptyList(),
)

@Serializable
data class BackupVehicle(
    val id: String,
    val name: String = "",
    val year: String? = null,
    val make: String = "",
    val model: String = "",
    val engine: String = "",
    val drivetrain: String = "",
    val vin: String = "",
    val color: String = "",
    val miles: String? = null,
    val milesDate: String = "",
    val role: String = "",
    val notes: String = "",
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
)

@Serializable
data class BackupLog(
    val id: String,
    val vehicleId: String,
    val date: String = "",
    val mileage: String? = null,
    val category: String = LogCategory.Routine.name,
    val task: String = "",
    val cost: String? = null,
    val parts: String = "",
    val notes: String = "",
    val gallons: String? = null,
    val fullTank: Boolean = false,
    val missedFillUp: Boolean = false,
    val createdBy: String = "",
    val createdByName: String = "",
    val inProgress: Boolean = false,
)

@Serializable
data class BackupIssue(
    val id: String,
    val vehicleId: String,
    val title: String = "",
    val status: String = IssueStatus.Open.label,
    val priority: String = IssuePriority.Normal.label,
    val dateOpened: String = "",
    val dateResolved: String = "",
    val description: String = "",
    val createdBy: String = "",
    val createdByName: String = "",
)

@Serializable
data class BackupSchedule(
    val id: String,
    val vehicleId: String,
    val taskName: String = "",
    val intervalMiles: String? = null,
    val intervalMonths: String? = null,
    val lastDoneMileage: String? = null,
    val lastDoneDate: String? = null,
    val severeIntervalMiles: String? = null,
    val severeIntervalMonths: String? = null,
)
