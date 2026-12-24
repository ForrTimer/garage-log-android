package com.garagelog.app.data.ai

import com.garagelog.app.data.entity.IssueEntity
import com.garagelog.app.data.entity.IssueStatus
import com.garagelog.app.data.entity.LogEntryEntity
import com.garagelog.app.data.entity.MaintenanceScheduleEntity
import com.garagelog.app.data.entity.VehicleEntity
import com.garagelog.app.util.computeDueInfo
import com.garagelog.app.util.intervalText
import com.garagelog.app.util.fillUpMpg
import com.garagelog.app.util.vehicleSpecLines

/**
 * Turns what the app already knows about a vehicle into the text Bob reads: the files mirrored
 * into his data memory store ([GarageMirror]) and the vehicle line on a schedule request.
 *
 * Deliberately excludes the VIN: it identifies the vehicle and its owner, and web search is
 * enabled on these requests, so it could end up in a third-party search query. Year/make/model/
 * engine is what actually drives TSB and common-fault relevance anyway.
 */
object GarageContext {

    /** The vehicle written into a request that has no saved records to point at (a schedule suggestion). */
    fun vehicleProfile(vehicle: VehicleEntity): String = buildString {
        appendLine("## Vehicle")
        appendLine(identity(vehicle))
        append(details(vehicle))
    }.trim()

    /** Specs, odometer, notes, severe-duty use and fuel economy, one per line. Never the VIN (see class doc). */
    internal fun details(vehicle: VehicleEntity, logs: List<LogEntryEntity> = emptyList()): String = buildString {
        vehicleSpecLines(vehicle, includePersonal = false).forEach { (label, value) -> appendLine("$label: $value") }
        vehicle.miles?.let { appendLine("Current odometer: $it miles (as of ${vehicle.milesDate.ifBlank { "unknown date" }})") }
        vehicle.role.blankToNull()?.let { appendLine("Role: $it") }
        vehicle.notes.blankToNull()?.let { appendLine("Owner notes: $it") }
        severeDutyConditions(vehicle).takeIf { it.isNotEmpty() }?.let {
            appendLine("Severe-duty use: ${it.joinToString(", ")} (owner-reported; OEM guidance is to halve service intervals)")
        }
        fuelEconomy(logs)?.let { appendLine(it) }
    }

    internal fun scheduleLine(schedule: MaintenanceScheduleEntity, vehicle: VehicleEntity): String {
        val due = computeDueInfo(schedule, vehicle.miles, vehicle.isSevereDuty)
        val interval = intervalText(schedule, vehicle.isSevereDuty).ifEmpty { "no interval" }
        val lastDone = if (schedule.lastDoneDate != null || schedule.lastDoneMileage != null) {
            "last done ${schedule.lastDoneDate ?: "?"} at ${schedule.lastDoneMileage?.toString() ?: "?"} mi"
        } else {
            "never recorded"
        }
        return "${schedule.taskName} (every $interval) — $lastDone — ${due.status}: ${due.label}"
    }

    /** The issue under diagnosis, stated separately from the profile's open-issues list. */
    fun issueDetail(issue: IssueEntity): String = buildString {
        appendLine("## The issue to diagnose")
        appendLine("Title: ${issue.title}")
        appendLine("Status: ${IssueStatus.fromLabel(issue.status).label}")
        appendLine("Priority: ${issue.priority}")
        appendLine("Opened: ${issue.dateOpened.ifBlank { "unknown" }}")
        if (issue.description.isBlank()) {
            appendLine("Description: (the owner did not write a description — work from the title)")
        } else {
            appendLine("Description: ${issue.description}")
        }
    }.trim()

    fun identity(vehicle: VehicleEntity): String {
        val spec = listOfNotNull(
            vehicle.year?.toString(),
            vehicle.make.blankToNull(),
            vehicle.model.blankToNull(),
        ).joinToString(" ").ifEmpty { "unspecified vehicle" }
        return if (vehicle.name.isNotBlank() && vehicle.name != spec) "${vehicle.name} — $spec" else spec
    }

    internal fun serviceLine(entry: LogEntryEntity): String = buildString {
        append(entry.date)
        entry.mileage?.let { append(" @ $it mi") }
        append(" — [${entry.category}] ${entry.task.ifBlank { "(no task)" }}")
        if (entry.inProgress) append(" — IN PROGRESS (started, not finished yet)")
        entry.parts.blankToNull()?.let { append(" — parts: $it") }
        entry.cost?.let { append(" — \$${"%.2f".format(it)}") }
        entry.notes.blankToNull()?.let { append(" — notes: $it") }
    }

    internal fun issueLine(issue: IssueEntity): String = buildString {
        append(issue.title)
        append(" [${IssueStatus.fromLabel(issue.status).label}")
        append(", ${issue.priority}]")
        if (issue.dateOpened.isNotBlank()) append(" opened ${issue.dateOpened}")
        issue.description.blankToNull()?.let { append(" — $it") }
    }

    /** A downward MPG trend is a real diagnostic signal, so it's worth a line in every profile. */
    internal fun fuelEconomy(logs: List<LogEntryEntity>): String? {
        val fillUps = fillUpMpg(logs)
        if (fillUps.isEmpty()) return null
        val recent = fillUps.takeLast(5)
        val average = recent.map { it.mpg }.average()
        return buildString {
            append("Recent fuel economy: ${"%.1f".format(average)} mpg average over ${recent.size} full-tank fill-up(s)")
            if (fillUps.size > recent.size) {
                val earlier = fillUps.dropLast(recent.size).map { it.mpg }.average()
                append(" (earlier history averaged ${"%.1f".format(earlier)} mpg)")
            }
        }
    }

    internal fun severeDutyConditions(vehicle: VehicleEntity): List<String> = buildList {
        if (vehicle.severeDustyAreas) add("dusty areas")
        if (vehicle.severeTowing) add("towing")
        if (vehicle.severeFrequentTowing) add("frequent towing")
        if (vehicle.severeExtendedIdling) add("extended idling")
        if (vehicle.severeLowSpeedColdWeather) add("low-speed cold-weather driving")
        if (vehicle.severeHeavyCityTrafficHot) add("heavy city traffic in heat")
        if (vehicle.severeMountainousHot) add("mountainous driving in heat")
        if (vehicle.severeDeepWater) add("deep water crossings")
    }

    private fun String.blankToNull(): String? = takeIf { it.isNotBlank() }
}
