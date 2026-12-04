package com.garagelog.app.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "maintenance_schedules")
data class MaintenanceScheduleEntity(
    @PrimaryKey val id: String,
    val vehicleId: String,
    val taskName: String,
    val intervalMiles: Int?,
    val intervalMonths: Int?,
    val lastDoneMileage: Int?,
    val lastDoneDate: String?,
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    /**
     * The shorter interval this item follows when its vehicle is under severe duty (any severe
     * condition ticked on the vehicle). Both null = no severe interval, so the item keeps its normal
     * one either way; just one null = that limit stays normal under severe duty.
     */
    val severeIntervalMiles: Int? = null,
    val severeIntervalMonths: Int? = null,
) {
    /** "Severe conditions" was ticked on this item. */
    val hasSevereInterval: Boolean
        get() = severeIntervalMiles != null || severeIntervalMonths != null

    /** True when the vehicle's severe duty actually changes this item's intervals. */
    fun usesSevere(severeDuty: Boolean): Boolean = severeDuty && hasSevereInterval

    fun effectiveIntervalMiles(severeDuty: Boolean): Int? =
        if (usesSevere(severeDuty)) severeIntervalMiles ?: intervalMiles else intervalMiles

    fun effectiveIntervalMonths(severeDuty: Boolean): Int? =
        if (usesSevere(severeDuty)) severeIntervalMonths ?: intervalMonths else intervalMonths
}
