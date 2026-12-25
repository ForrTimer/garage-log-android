package com.garagelog.app.di

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.room.Room
import androidx.work.WorkManager
import com.garagelog.app.data.ai.AiRepository
import com.garagelog.app.data.ai.AiRunHolder
import com.garagelog.app.data.ai.AiWorker
import com.garagelog.app.data.ai.BobAgent
import com.garagelog.app.data.ai.GarageMirror
import com.garagelog.app.data.ai.ManagedAgentsApi
import com.garagelog.app.data.auth.AuthManager
import com.garagelog.app.data.backup.BackupManager
import com.garagelog.app.data.catalog.VehicleCatalog
import com.garagelog.app.data.cloud.GarageCloud
import com.garagelog.app.data.cloud.GarageSync
import com.garagelog.app.data.cloud.LocalGarageData
import com.garagelog.app.data.db.ALL_MIGRATIONS
import com.garagelog.app.data.db.AppDatabase
import com.garagelog.app.data.onboarding.OnboardingStore
import com.garagelog.app.data.photo.PhotoStore
import com.garagelog.app.data.plus.BillingManager
import com.garagelog.app.data.plus.PlusRepository
import com.garagelog.app.data.prefs.AppPrefsStore
import com.garagelog.app.data.report.ReportExporter
import com.garagelog.app.data.report.VehicleReportBuilder
import com.garagelog.app.data.repository.IssueRepository
import com.garagelog.app.data.repository.LogRepository
import com.garagelog.app.data.repository.NotificationPrefsRepository
import com.garagelog.app.data.repository.PhotoRepository
import com.garagelog.app.data.repository.ScheduleRepository
import com.garagelog.app.data.repository.VehicleRepository
import com.garagelog.app.data.sync.DriveApiClient
import com.garagelog.app.data.sync.FileSyncStore
import com.garagelog.app.data.sync.SyncRepository
import com.garagelog.app.data.sync.SyncStatusHolder
import com.garagelog.app.data.sync.SyncWorker
import com.garagelog.app.notifications.MileageReminderScheduler
import com.garagelog.app.ui.UserMessages
import com.garagelog.app.widget.GarageLogWidget
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.tasks.await
import okhttp3.OkHttpClient

/**
 * Hand-rolled composition root — no DI framework needed for a single-user local app.
 */
class ServiceLocator(context: Context) {
    private val appContext = context.applicationContext

    private val database: AppDatabase = Room.databaseBuilder(
        appContext,
        AppDatabase::class.java,
        AppDatabase.DATABASE_NAME,
    ).addMigrations(*ALL_MIGRATIONS).build()

    val vehicleRepository = VehicleRepository(database.vehicleDao())
    val logRepository = LogRepository(database.logEntryDao())
    val issueRepository = IssueRepository(database.issueDao())
    val scheduleRepository = ScheduleRepository(database.maintenanceScheduleDao())
    val photoRepository = PhotoRepository(database.photoDao())
    val notificationPrefsRepository = NotificationPrefsRepository(database.notificationPrefsDao())

    val photoStore = PhotoStore(appContext)
    // One OkHttp client for the whole app: each one owns a connection pool and threads, so the
    // users below derive their own timeouts from it with newBuilder(), which shares them.
    private val httpClient = OkHttpClient()

    val vehicleCatalog = VehicleCatalog(httpClient)

    val backupManager = BackupManager(
        database = database,
        vehicleRepository = vehicleRepository,
        logRepository = logRepository,
        issueRepository = issueRepository,
        scheduleRepository = scheduleRepository,
        photoRepository = photoRepository,
        photoStore = photoStore,
    )

    val aiRunHolder = AiRunHolder()
    private val managedAgentsApi = ManagedAgentsApi(
        garageId = { garageCloud.membership.value.garageId },
        idToken = ::firebaseIdToken,
        httpClient = ManagedAgentsApi.withTimeouts(httpClient),
    )
    private val bobAgent = BobAgent(appContext, managedAgentsApi, aiRunHolder)
    val aiRepository = AiRepository(
        bob = bobAgent,
        mirror = GarageMirror(
            api = managedAgentsApi,
            storeIdOf = { BobAgent.DATA_STORE_ID },
            vehicleRepository = vehicleRepository,
            logRepository = logRepository,
            issueRepository = issueRepository,
            scheduleRepository = scheduleRepository,
            partialView = { garageCloud.membership.value.isStandard },
        ),
        diagnosisDao = database.aiDiagnosisDao(),
        chatDao = database.aiChatDao(),
        vehicleRepository = vehicleRepository,
        issueRepository = issueRepository,
        runHolder = aiRunHolder,
    )

    val reportExporter = ReportExporter(
        context = appContext,
        builder = VehicleReportBuilder(
            vehicleRepository = vehicleRepository,
            logRepository = logRepository,
            issueRepository = issueRepository,
            scheduleRepository = scheduleRepository,
            diagnosisDao = database.aiDiagnosisDao(),
        ),
    )

    val authManager = AuthManager(appContext)
    private val localGarageData = LocalGarageData(database, photoStore)
    val garageCloud = GarageCloud(
        context = appContext,
        vehicleRepository = vehicleRepository,
        logRepository = logRepository,
        issueRepository = issueRepository,
        scheduleRepository = scheduleRepository,
        localData = localGarageData,
    )
    private val driveApiClient = DriveApiClient(httpClient)
    val fileSyncStore = FileSyncStore(appContext)
    val syncStatusHolder = SyncStatusHolder()
    val userMessages = UserMessages()
    private val garageSync = GarageSync(
        context = appContext,
        database = database,
        cloud = garageCloud,
        localData = localGarageData,
        vehicleRepository = vehicleRepository,
        logRepository = logRepository,
        issueRepository = issueRepository,
        scheduleRepository = scheduleRepository,
        photoRepository = photoRepository,
        photoStore = photoStore,
        notificationPrefsRepository = notificationPrefsRepository,
        onNotificationPrefsPulled = { MileageReminderScheduler.reschedule(appContext, it) },
        cloudPhotos = { !plusRepository.state.value.locked },
    )

    /** Garage Log Plus as the server reports it (functions/plus.js), and buying it. */
    private val plusScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val plusRepository by lazy {
        PlusRepository(garageCloud.membership, plusScope)
    }
    val billingManager by lazy {
        BillingManager(
            context = appContext,
            membership = garageCloud.membership,
            idToken = ::firebaseIdToken,
            httpClient = httpClient,
            scope = plusScope,
        )
    }

    val syncRepository = SyncRepository(
        database = database,
        authManager = authManager,
        driveApi = driveApiClient,
        vehicleRepository = vehicleRepository,
        logRepository = logRepository,
        issueRepository = issueRepository,
        scheduleRepository = scheduleRepository,
        photoRepository = photoRepository,
        photoStore = photoStore,
        notificationPrefsRepository = notificationPrefsRepository,
        onNotificationPrefsPulled = { MileageReminderScheduler.reschedule(appContext, it) },
        statusHolder = syncStatusHolder,
        garageSync = garageSync,
        fileSyncStore = fileSyncStore,
    )

    private suspend fun firebaseIdToken(): String? =
        FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token

    fun enqueueDiagnosis(issueId: String, label: String) =
        AiWorker.enqueueDiagnosis(appContext, issueId, label)

    fun enqueueChat(vehicleId: String, issueId: String?, question: String, label: String) =
        AiWorker.enqueueChat(appContext, vehicleId, issueId, question, label)

    fun cancelAiWork(uniqueName: String) =
        WorkManager.getInstance(appContext).cancelUniqueWork(uniqueName)

    /** Fire-and-forget debounced sync request — safe to call after every mutation, signed in or not. */
    suspend fun requestSync() {
        SyncWorker.enqueueOneOff(appContext)
        // Piggyback the home-screen widget's refresh on the same "something changed" signal
        // every mutation already calls, rather than threading a widget update through every
        // individual save/delete call site.
        runCatching { GarageLogWidget().updateAll(appContext) }
    }

    init {
        // Test builds could once keep an Anthropic key on the phone. Nothing reads it now, so it goes.
        appContext.deleteSharedPreferences("garage_log_secrets")
    }

    val onboarding = OnboardingStore(appContext)
    val appPrefs = AppPrefsStore(appContext)

    /**
     * Runs on every launch but acts once: a fresh install (no vehicles, not in a shared garage)
     * gets the sample vehicles and the startup guide; an install that already had data is updated
     * quietly, with the guide marked as seen. In a shared garage an empty phone is waiting for its
     * first sync, so it gets neither samples nor a guide that talks about them.
     */
    suspend fun firstLaunchSetup() {
        if (onboarding.isInitialized) return
        val fresh = vehicleRepository.count() == 0 && garageCloud.membership.value.garageId == null
        if (fresh) backupManager.addSamples()
        onboarding.initialize(freshInstall = fresh)
    }

    suspend fun removeSampleData() = localGarageData.removeSamples()
}
