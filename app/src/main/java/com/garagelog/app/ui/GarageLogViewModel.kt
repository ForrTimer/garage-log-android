package com.garagelog.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.garagelog.app.data.entity.IssueEntity
import com.garagelog.app.data.entity.LogEntryEntity
import com.garagelog.app.data.entity.MaintenanceScheduleEntity
import com.garagelog.app.data.entity.NotificationPrefsEntity
import com.garagelog.app.data.entity.VehicleEntity
import com.garagelog.app.data.onboarding.OnboardingState
import com.garagelog.app.data.onboarding.Tip
import com.garagelog.app.data.prefs.AppPrefs
import com.garagelog.app.data.prefs.ThemeMode
import com.garagelog.app.data.sync.SyncStatus
import com.garagelog.app.di.ServiceLocator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab { Dashboard, Log, Issues, Trends }

/**
 * Full-screen destinations that sit on top of the tab pager rather than being tabs themselves —
 * reached from the drawer or from a row on a tab. One sealed type rather than a flag per screen:
 * they're mutually exclusive by nature, and a bool each drifted out of sync as they multiplied.
 */
sealed interface SubScreen {
    /** [focusId]: a schedule item to scroll to and highlight (tapped from a vehicle card). */
    data class Schedule(val focusId: String? = null) : SubScreen
    data object Settings : SubScreen
    data object ManageVehicles : SubScreen
    data object Members : SubScreen
    data class Diagnosis(val issueId: String) : SubScreen
    /** [issueId] non-null = the follow-up thread on that issue's diagnosis. */
    data class Chat(val vehicleId: String, val issueId: String? = null) : SubScreen

    /** The vehicle filter in the header means nothing on these, so it's hidden for them. */
    val usesVehicleFilter: Boolean get() = this !is Settings && this !is ManageVehicles && this !is Members
}

data class GarageLogUiState(
    val vehicles: List<VehicleEntity> = emptyList(),
    val logs: List<LogEntryEntity> = emptyList(),
    val issues: List<IssueEntity> = emptyList(),
    val schedules: List<MaintenanceScheduleEntity> = emptyList(),
    val notificationPrefs: NotificationPrefsEntity = NotificationPrefsEntity(),
    val activeVehicleId: String? = null,
    val nav: NavHistory = NavHistory(),
) {
    val currentTab: AppTab get() = nav.here.tab
    val subScreen: SubScreen? get() = nav.here.subScreen

    fun vehicleName(id: String): String = vehicles.find { it.id == id }?.name ?: "Unknown"
    fun logsFor(vehicleId: String?): List<LogEntryEntity> = vehicleId?.let { id -> logs.filter { it.vehicleId == id } } ?: logs
    fun issuesFor(vehicleId: String?): List<IssueEntity> = vehicleId?.let { id -> issues.filter { it.vehicleId == id } } ?: issues
}

private data class RepoBundle(
    val vehicles: List<VehicleEntity>,
    val logs: List<LogEntryEntity>,
    val issues: List<IssueEntity>,
    val schedules: List<MaintenanceScheduleEntity>,
    val notificationPrefs: NotificationPrefsEntity,
)

/**
 * The app shell: where you are (tab, sub-screen, vehicle filter), the records every tab reads,
 * what this person may do in a shared garage, and sync status. Changing records is
 * [RecordsViewModel]'s job; Bob, account settings and the shared garage have their own.
 */
class GarageLogViewModel(private val locator: ServiceLocator) : ViewModel() {

    private val nav = MutableStateFlow(NavHistory())

    /** Every ViewModel's confirmations and errors, shown as toasts by GarageLogApp. */
    val messages: SharedFlow<String> = locator.userMessages.messages

    // True once the first real Room read has landed — distinct from uiState's synchronous
    // default value, so the splash screen can wait for actual data instead of dismissing
    // on the next frame regardless of whether anything has loaded yet.
    private val _isDataLoaded = MutableStateFlow(false)
    val isDataLoaded: StateFlow<Boolean> = _isDataLoaded

    val syncStatus: StateFlow<SyncStatus> = locator.syncStatusHolder.status

    /** The startup guide: intro cards and per-screen tips (see OnboardingStore). */
    val onboarding: StateFlow<OnboardingState> = locator.onboarding.state
    fun dismissIntro() = locator.onboarding.markIntroSeen()
    fun showIntroAgain() = locator.onboarding.showIntroAgain()
    fun dismissTip(tip: Tip) = locator.onboarding.markTipSeen(tip)
    fun resetTips() {
        locator.onboarding.resetTips()
        locator.userMessages.post("Tips are back at the top of each screen.")
    }

    /** Theme, vibration and sounds, on this phone only. */
    val appPrefs: StateFlow<AppPrefs> = locator.appPrefs.state
    fun setTheme(mode: ThemeMode) = locator.appPrefs.setTheme(mode)
    fun setVibration(on: Boolean) = locator.appPrefs.setVibration(on)
    fun setSounds(on: Boolean) = locator.appPrefs.setSounds(on)

    val access: StateFlow<Access> = locator.garageCloud.membership.map { Access(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, Access(locator.garageCloud.membership.value))

    private val repoBundle = combine(
        locator.vehicleRepository.observeAll(),
        locator.logRepository.observeAll(),
        locator.issueRepository.observeAll(),
        locator.scheduleRepository.observeAll(),
        locator.notificationPrefsRepository.observe(),
    ) { vehicles, logs, issues, schedules, prefs ->
        RepoBundle(vehicles, logs, issues, schedules, prefs)
    }

    init {
        viewModelScope.launch {
            repoBundle.first()
            _isDataLoaded.value = true
        }
    }

    val uiState: StateFlow<GarageLogUiState> = combine(repoBundle, nav) { bundle, nav ->
        GarageLogUiState(
            vehicles = bundle.vehicles,
            logs = bundle.logs,
            issues = bundle.issues,
            schedules = bundle.schedules,
            notificationPrefs = bundle.notificationPrefs,
            // A filter on a vehicle that's gone (deleted here, removed by a sync, a reset to demo
            // data) would show empty tabs; it falls back to "All" instead.
            activeVehicleId = nav.here.vehicleId?.takeIf { id -> bundle.vehicles.any { it.id == id } },
            nav = nav,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GarageLogUiState())

    fun selectVehicle(id: String?) {
        // On a chat the chips pick whose chat it is; "All" has no chat of its own, so it leaves it.
        val here = nav.value.here
        val open = here.subScreen
        if (open is SubScreen.Chat) {
            if (id != null && id != open.vehicleId) nav.update { it.replace(here.copy(subScreen = SubScreen.Chat(id))) }
            return
        }
        nav.update { it.replace(here.copy(vehicleId = id)) }
    }

    fun selectTab(tab: AppTab) = nav.update { it.go(it.here.copy(tab = tab, subScreen = null)) }

    private fun open(screen: SubScreen) = nav.update { it.go(it.here.copy(subScreen = screen)) }

    fun openSchedule(focusId: String? = null) = open(SubScreen.Schedule(focusId))
    fun openSettings() = open(SubScreen.Settings)
    fun openManageVehicles() = open(SubScreen.ManageVehicles)
    fun openMembers() = open(SubScreen.Members)
    fun openDiagnosis(issueId: String) = open(SubScreen.Diagnosis(issueId))
    fun openChat(vehicleId: String, issueId: String? = null) = open(SubScreen.Chat(vehicleId, issueId))

    /** Where a tapped notification leads, held until the app is on screen with its records loaded. */
    private val _pendingOpen = MutableStateFlow<SubScreen?>(null)
    val pendingOpen: StateFlow<SubScreen?> = _pendingOpen
    fun openWhenReady(screen: SubScreen) { _pendingOpen.value = screen }
    fun openPending() {
        val screen = _pendingOpen.value ?: return
        _pendingOpen.value = null
        // Back from a follow-up chat leads to the diagnosis it's about.
        if (screen is SubScreen.Chat && screen.issueId != null) openDiagnosis(screen.issueId)
        open(screen)
    }

    /** Back to the screen before this one (see [NavHistory]). */
    fun goBack() = nav.update { it.back() }

    /** Filters to [vehicleId] and switches to [tab] — e.g. tapping a dashboard stat. */
    fun openVehicleTab(vehicleId: String, tab: AppTab) = nav.update { it.go(Place(tab, vehicleId = vehicleId)) }

    /** Resets to the Home tab with no vehicle filter — cold start, app resume, and tapping Home. */
    fun resetToHome() { nav.value = NavHistory() }

    fun syncNow() = viewModelScope.launch { locator.requestSync() }

    companion object {
        val Factory = viewModelFactory { initializer { GarageLogViewModel(locator()) } }
    }
}
