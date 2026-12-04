package com.garagelog.app.util

import com.garagelog.app.data.entity.MaintenanceScheduleEntity

enum class DueStatus { OK, DUE_SOON, OVERDUE, UNKNOWN }

/**
 * [remainingMiles] is exposed alongside the human-readable [label] so callers can sort a list of
 * schedules by actual urgency (soonest-due first) instead of just grouping by [status] — null
 * when there's no mileage basis to compute it from (no interval set, or no service history yet).
 */
data class ScheduleDueInfo(val status: DueStatus, val label: String, val remainingMiles: Int? = null)

private const val DUE_SOON_MILES_WINDOW = 500

/**
 * Pure due/overdue computation shared by the Dashboard badges and the Schedule screen.
 * [severeDuty] (the vehicle's) switches an item to its own severe interval, if it has one; items
 * without one keep their normal interval, since manuals shorten only some services.
 */
fun computeDueInfo(schedule: MaintenanceScheduleEntity, currentMiles: Int?, severeDuty: Boolean = false): ScheduleDueInfo {
    val effectiveIntervalMiles = schedule.effectiveIntervalMiles(severeDuty)
    val effectiveIntervalMonths = schedule.effectiveIntervalMonths(severeDuty)

    val mileageRemaining: Int? =
        if (effectiveIntervalMiles != null && schedule.lastDoneMileage != null && currentMiles != null) {
            (schedule.lastDoneMileage + effectiveIntervalMiles) - currentMiles
        } else null

    val dueDate: String? = if (effectiveIntervalMonths != null && schedule.lastDoneDate != null) {
        addMonthsToIso(schedule.lastDoneDate, effectiveIntervalMonths)
    } else null

    val dateOverdue = dueDate != null && isIsoDateOnOrBeforeToday(dueDate)
    val mileageOverdue = mileageRemaining != null && mileageRemaining <= 0
    val mileageDueSoon = mileageRemaining != null && mileageRemaining in 1..DUE_SOON_MILES_WINDOW

    return when {
        mileageOverdue || dateOverdue -> ScheduleDueInfo(
            DueStatus.OVERDUE,
            buildString {
                if (mileageOverdue) append("Overdue by ${formatMiles(-mileageRemaining)}")
                if (mileageOverdue && dateOverdue) append(" · ")
                if (dateOverdue) append("overdue since ${formatDate(dueDate)}")
            },
            mileageRemaining,
        )
        mileageDueSoon -> ScheduleDueInfo(DueStatus.DUE_SOON, "Due in ${formatMiles(mileageRemaining)}", mileageRemaining)
        mileageRemaining != null -> ScheduleDueInfo(
            DueStatus.OK,
            "Due in ${formatMiles(mileageRemaining)}" + (dueDate?.let { " (or by ${formatDate(it)})" } ?: ""),
            mileageRemaining,
        )
        dueDate != null -> ScheduleDueInfo(DueStatus.OK, "Due by ${formatDate(dueDate)}")
        schedule.intervalMiles == null && schedule.intervalMonths == null ->
            ScheduleDueInfo(DueStatus.UNKNOWN, "No interval set")
        else -> ScheduleDueInfo(DueStatus.UNKNOWN, "No service history yet — mark done once to start tracking")
    }
}

/**
 * How an item's interval reads everywhere it's shown: "every 10,000 mi · every 12 mo". An item
 * with a severe interval adds it ("· severe: 5,000 mi / 6 mo"), or, when [severeDuty] puts it in
 * use, shows that interval instead, marked "(severe duty)". Blank when no interval is set.
 */
fun intervalText(schedule: MaintenanceScheduleEntity, severeDuty: Boolean): String {
    fun every(miles: Int?, months: Int?) =
        listOfNotNull(miles?.let { "every ${formatMiles(it)}" }, months?.let { "every $it mo" }).joinToString(" · ")
    val normal = every(schedule.intervalMiles, schedule.intervalMonths)
    if (!schedule.hasSevereInterval) return normal
    val severeMiles = schedule.effectiveIntervalMiles(true)
    val severeMonths = schedule.effectiveIntervalMonths(true)
    if (severeDuty) return "${every(severeMiles, severeMonths)} (severe duty)"
    val severe = listOfNotNull(severeMiles?.let { formatMiles(it) }, severeMonths?.let { "$it mo" }).joinToString(" / ")
    return listOf(normal, "severe: $severe").filter { it.isNotBlank() }.joinToString(" · ")
}
