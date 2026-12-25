package com.garagelog.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavHistoryTest {
    private val home = Place()
    private val log = Place(AppTab.Log)
    private val issues = Place(AppTab.Issues)
    private fun over(tab: AppTab, screen: SubScreen) = Place(tab, screen)

    private fun visit(vararg places: Place) = places.fold(NavHistory()) { nav, place -> nav.go(place) }

    @Test
    fun `members opened from settings goes back to settings, then home`() {
        val settings = over(AppTab.Dashboard, SubScreen.Settings)
        val nav = visit(settings, over(AppTab.Dashboard, SubScreen.Members))
        assertEquals(settings, nav.back().here)
        assertEquals(home, nav.back().back().here)
        assertFalse(nav.back().back().canGoBack)
    }

    @Test
    fun `tabs go back in the order they were visited`() {
        val nav = visit(log, issues, over(AppTab.Issues, SubScreen.Diagnosis("i1")), over(AppTab.Issues, SubScreen.Chat("v1", "i1")))
        val trail = generateSequence(nav) { if (it.canGoBack) it.back() else null }.map { it.here }.toList()
        assertEquals(
            listOf(over(AppTab.Issues, SubScreen.Chat("v1", "i1")), over(AppTab.Issues, SubScreen.Diagnosis("i1")), issues, log, home),
            trail,
        )
    }

    @Test
    fun `going round in circles does not grow the trail`() {
        val nav = visit(log, issues, log, issues, log)
        assertEquals(listOf(home, issues), nav.past)
    }

    @Test
    fun `home ends the trail`() {
        val nav = visit(log, issues, home)
        assertTrue(nav.past.isEmpty())
        assertFalse(nav.canGoBack)
    }

    @Test
    fun `back restores the vehicle filter the screen was left with`() {
        val nav = visit(log.copy(vehicleId = "truck"), issues.copy(vehicleId = "truck")).let { it.replace(it.here.copy(vehicleId = "car")) }
        assertEquals("truck", nav.back().here.vehicleId)
    }

    @Test
    fun `a screen with no trail behind it goes back to home`() {
        assertEquals(home, NavHistory(here = log).back().here)
    }

    @Test
    fun `settings counts as open while members is over it`() {
        val nav = visit(over(AppTab.Dashboard, SubScreen.Settings), over(AppTab.Dashboard, SubScreen.Members))
        assertTrue(nav.isOpen(SubScreen.Settings))
        assertFalse(nav.back().back().isOpen(SubScreen.Settings))
    }
}
