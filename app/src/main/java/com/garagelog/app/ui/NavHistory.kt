package com.garagelog.app.ui

/** One place in the app: a tab, or a full screen opened over it, with the vehicle filter as it was left. */
data class Place(
    val tab: AppTab = AppTab.Dashboard,
    val subScreen: SubScreen? = null,
    val vehicleId: String? = null,
) {
    val isHome: Boolean get() = tab == AppTab.Dashboard && subScreen == null

    /** The same screen, whatever the vehicle filter (or, for a full screen, the tab beneath it). */
    fun sameScreenAs(other: Place): Boolean =
        subScreen == other.subScreen && (subScreen != null || tab == other.tab)
}

/**
 * Where the person is and how they got there, so Back returns to the screen before this one.
 *
 * Home is where Back ends: arriving there forgets the trail, and Back from any other screen with
 * no trail left goes to Home. A screen appears in the trail once, so going round in circles
 * doesn't have to be undone lap by lap.
 */
data class NavHistory(val here: Place = Place(), val past: List<Place> = emptyList()) {

    val canGoBack: Boolean get() = !here.isHome

    fun go(place: Place): NavHistory = when {
        place.isHome -> NavHistory(place)
        place.sameScreenAs(here) -> copy(here = place)
        else -> NavHistory(place, (past + here).filterNot { it.sameScreenAs(place) })
    }

    fun back(): NavHistory = past.lastOrNull()?.let { NavHistory(it, past.dropLast(1)) } ?: NavHistory()

    /** Changes the current place without adding a step to go back through. */
    fun replace(place: Place): NavHistory = copy(here = place)

    /** Whether [screen] is showing or waiting behind the current one. */
    fun isOpen(screen: SubScreen): Boolean = here.subScreen == screen || past.any { it.subScreen == screen }
}
