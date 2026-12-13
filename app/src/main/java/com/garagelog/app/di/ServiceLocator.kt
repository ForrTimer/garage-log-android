package com.garagelog.app.di

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.room.Room
import androidx.work.WorkManager
import com.garagelog.app.data.ai.AiKeyStore
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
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
import com.garagelog.app.data.db.AppDatabase
import com.garagelog.app.data.db.MIGRATION_10_11
import com.garagelog.app.data.db.MIGRATION_11_12
import com.garagelog.app.data.db.MIGRATION_12_13
import com.garagelog.app.data.db.MIGRATION_13_14
import com.garagelog.app.data.db.MIGRATION_14_15
import com.garagelog.app.data.db.MIGRATION_1_2
import com.garagelog.app.data.db.MIGRATION_2_3
import com.garagelog.app.data.db.MIGRATION_3_4
import com.garagelog.app.data.db.MIGRATION_4_5
import com.garagelog.app.data.db.MIGRATION_5_6
import com.garagelog.app.data.db.MIGRATION_6_7
import com.garagelog.app.data.db.MIGRATION_7_8
import com.garagelog.app.data.db.MIGRATION_8_9
import com.garagelog.app.data.db.MIGRATION_9_10
import com.garagelog.app.data.onboarding.OnboardingStore
import com.garagelog.app.data.photo.PhotoStore
import com.garagelog.app.data.report.ReportExporter
import com.garagelog.app.data.report.VehicleReportBuilder
import com.garagelog.app.data.repository.IssueRepository
import com.garagelog.app.data.repository.LogRepository
import com.garagelog.app.data.repository.NotificationPrefsRepository
import com.garagelog.app.data.repository.PhotoRepository
import com.garagelog.app.data.repository.RoomIssueRepository
import com.garagelog.app.data.repository.RoomLogRepository
import com.garagelog.app.data.repository.RoomNotificationPrefsRepository
import com.garagelog.app.data.repository.RoomPhotoRepository
import com.garagelog.app.data.repository.RoomScheduleRepository
import com.garagelog.app.data.repository.RoomVehicleRepository
import com.garagelog.app.data.repository.ScheduleRepository
import com.garagelog.app.data.repository.VehicleRepository
import com.garagelog.app.data.sync.DriveApiClient
import com.garagelog.app.data.sync.SyncRepository
import com.garagelog.app.data.sync.SyncStatusHolder
import com.garagelog.app.data.sync.SyncWorker
import com.garagelog.app.notifications.MileageReminderScheduler
import com.garagelog.app.ui.UserMessages
import com.garagelog.app.widget.GarageLogWidget
import okhttp3.OkHttpClient

/**
 * Hand-rolled composition root — no DI framework needed for a single-user local app.
 * Everything downstream depends on the repository interfaces, not on Room directly,
 * so a future sync-aware repository can be substituted here without touching UI code.
 */
class ServiceLocator(context: Context) {
    private val appContext = context.applicationContext

    private val database: AppDatabase = Room.databaseBuilder(
        appContext,
        AppDatabase::class.java,
        AppDatabase.DATABASE_NAME,
    ).addMigrations(
        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
        MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15,
    ).build()

    val vehicleRepository: VehicleRepository = RoomVehicleRepository(database.vehicleDao())
    val logRepository: LogRepository = RoomLogRepository(database.logEntryDao())
    val issueRepository: IssueRepository = RoomIssueRepository(database.issueDao())
    val scheduleRepository: ScheduleRepository = RoomScheduleRepository(database.maintenanceScheduleDao())
    val photoRepository: PhotoRepository = RoomPhotoRepository(database.photoDao())
    val notificationPrefsRepository: NotificationPrefsRepository = RoomNotificationPrefsRepository(database.notificationPrefsDao())

    val photoStore = PhotoStore(appContext)
    // One OkHttp client for the whole app: each one owns a connection pool and threads, so the
    // users below derive their own timeouts from it with newBuilder(), which shares them.
    private val httpClient = OkHttpClient()

    val vehicleCatalog = VehicleCatalog(httpClient)

    val backupManager = BackupManager(
        vehicleRepository = vehicleRepository,
        logRepository = logRepository,
        issueRepository = issueRepository,
        scheduleRepository = scheduleRepository,
        photoRepository = photoRepository,
        photoStore = photoStore,
    )

    val aiKeyStore = AiKeyStore(appContext)
    val aiRunHolder = AiRunHolder()
    private val managedAgentsApi = ManagedAgentsApi(
        keyStore = aiKeyStore,
        viaGarage = { garageCloud.membership.value.garageId != null },
        garageId = { garageCloud.membership.value.garageId },
        idToken = { FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token },
        httpClient = ManagedAgentsApi.withTimeouts(httpClient),
    )
    private val bobAgent = BobAgent(appContext, managedAgentsApi, aiRunHolder)
    val aiRepository = AiRepository(
        bob = bobAgent,
        mirror = GarageMirror(
            api = managedAgentsApi,
            storeIdOf = { bobAgent.dataStoreId },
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
    val fileSyncStore = com.garagelog.app.data.sync.FileSyncStore(appContext)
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
    private val plusScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    val plusRepository: com.garagelog.app.data.plus.PlusRepository by lazy {
        com.garagelog.app.data.plus.PlusRepository(garageCloud.membership, plusScope)
    }
    val billingManager: com.garagelog.app.data.plus.BillingManager by lazy {
        com.garagelog.app.data.plus.BillingManager(
            context = appContext,
            membership = garageCloud.membership,
            idToken = { FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token },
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

    val onboarding = OnboardingStore(appContext)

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
