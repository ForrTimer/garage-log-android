package com.garagelog.app.util

import com.garagelog.app.data.entity.MaintenanceScheduleEntity
import com.garagelog.app.ui.schedule.halfOf
import org.junit.Assert.assertEquals
import org.junit.Test

class SevereIntervalTest {

    private fun schedule(severeMiles: Int? = null, severeMonths: Int? = null) = MaintenanceScheduleEntity(
        id = "s", vehicleId = "v", taskName = "Oil change",
        intervalMiles = 10_000, intervalMonths = 12,
        lastDoneMileage = 100_000, lastDoneDate = "2099-01-01",
        severeIntervalMiles = severeMiles, severeIntervalMonths = severeMonths,
    )

    @Test
    fun `an item without a severe interval ignores severe duty`() {
        val plain = schedule()
        assertEquals(10_000, plain.effectiveIntervalMiles(severeDuty = true))
        assertEquals(12, plain.effectiveIntervalMonths(severeDuty = true))
        assertEquals(2_000, computeDueInfo(plain, currentMiles = 108_000, severeDuty = true).remainingMiles)
    }

    @Test
    fun `severe duty switches a marked item to its own interval`() {
        val marked = schedule(severeMiles = 5_000, severeMonths = 6)
        assertEquals(10_000, marked.effectiveIntervalMiles(severeDuty = false))
        assertEquals(5_000, marked.effectiveIntervalMiles(severeDuty = true))
        assertEquals(6, marked.effectiveIntervalMonths(severeDuty = true))
        assertEquals(-3_000, computeDueInfo(marked, currentMiles = 108_000, severeDuty = true).remainingMiles)
    }

    @Test
    fun `a limit left blank stays normal under severe duty`() {
        val milesOnly = schedule(severeMiles = 7_500)
        assertEquals(7_500, milesOnly.effectiveIntervalMiles(severeDuty = true))
        assertEquals(12, milesOnly.effectiveIntervalMonths(severeDuty = true))
    }

    @Test
    fun `interval text shows the severe interval beside or instead of the normal one`() {
        assertEquals("every 10,000 mi · every 12 mo", intervalText(schedule(), severeDuty = true))
        val marked = schedule(severeMiles = 5_000, severeMonths = 6)
        assertEquals("every 10,000 mi · every 12 mo · severe: 5,000 mi / 6 mo", intervalText(marked, severeDuty = false))
        assertEquals("every 5,000 mi · every 6 mo (severe duty)", intervalText(marked, severeDuty = true))
    }

    @Test
    fun `ticking severe conditions starts at half`() {
        assertEquals("5000", halfOf("10000"))
        assertEquals("1", halfOf("1"))
        assertEquals("", halfOf(""))
    }
}
