package com.garagelog.app.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garagelog.app.data.db.AppDatabase
import com.garagelog.app.data.entity.IssueEntity
import com.garagelog.app.data.entity.LogEntryEntity
import com.garagelog.app.data.entity.MaintenanceScheduleEntity
import com.garagelog.app.data.entity.PhotoEntity
import com.garagelog.app.data.entity.PhotoOwnerType
import com.garagelog.app.data.entity.VehicleEntity
import com.garagelog.app.data.photo.PhotoStore
import com.garagelog.app.data.repository.IssueRepository
import com.garagelog.app.data.repository.LogRepository
import com.garagelog.app.data.repository.PhotoRepository
import com.garagelog.app.data.repository.ScheduleRepository
import com.garagelog.app.data.repository.VehicleRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Restoring a backup against a real (in-memory) database: it either fully works or changes nothing. */
@RunWith(AndroidJUnit4::class)
class BackupRestoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: AppDatabase
    private lateinit var vehicles: VehicleRepository
    private lateinit var logs: LogRepository
    private lateinit var issues: IssueRepository
    private lateinit var schedules: ScheduleRepository
    private lateinit var photos: PhotoRepository
    private lateinit var manager: BackupManager
    private lateinit var keptFile: File
    private lateinit var orphanFile: File

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        vehicles = VehicleRepository(db.vehicleDao())
        logs = LogRepository(db.logEntryDao())
        issues = IssueRepository(db.issueDao())
        schedules = ScheduleRepository(db.maintenanceScheduleDao())
        photos = PhotoRepository(db.photoDao())
        manager = BackupManager(db, vehicles, logs, issues, schedules, photos, PhotoStore(context))
        keptFile = File.createTempFile("kept", ".jpg", context.cacheDir)
        orphanFile = File.createTempFile("orphan", ".jpg", context.cacheDir)

        vehicles.upsert(
            VehicleEntity(
                id = "v1", name = "Truck", year = 2010, make = "GMC", model = "Sierra", engine = "", drivetrain = "", vin = "",
                color = "", miles = 200_000, milesDate = "2026-01-02", role = "", notes = "", photoPath = "/photo/of/truck.jpg",
            ),
        )
        logs.upsert(log("l1", "Oil change"))
        issues.upsert(IssueEntity(id = "i1", vehicleId = "v1", title = "Clunk", status = "Open", priority = "Normal", dateOpened = "2026-01-02", dateResolved = "", description = ""))
        schedules.upsert(
            MaintenanceScheduleEntity(
                id = "s1", vehicleId = "v1", taskName = "Tires", intervalMiles = 6000, intervalMonths = 6,
                lastDoneMileage = null, lastDoneDate = null,
            ),
        )
        photos.upsert(PhotoEntity("p1", PhotoOwnerType.LOG.name, "l1", keptFile.path, "2026-01-02"))
    }

    @After
    fun tearDown() {
        db.close()
        keptFile.delete()
        orphanFile.delete()
    }

    private fun log(id: String, task: String) = LogEntryEntity(
        id = id, vehicleId = "v1", date = "2026-01-02", mileage = 200_000, category = "Routine", task = task,
        cost = null, parts = "", notes = "",
    )

    private suspend fun export() = ByteArrayOutputStream().also { manager.exportToStream(it) }.toByteArray()

    /** Something newer than the backup, with a photo, that a restore should remove. */
    private suspend fun addNewerLog() {
        logs.upsert(log("l2", "Brakes"))
        photos.upsert(PhotoEntity("p2", PhotoOwnerType.LOG.name, "l2", orphanFile.path, "2026-02-02"))
    }

    @Test
    fun restoreBringsBackTheBackupAndKeepsItsPhotos() = runBlocking {
        val backup = export()
        addNewerLog()

        assertTrue(manager.importFromStream(ByteArrayInputStream(backup)).isSuccess)

        assertEquals(listOf("l1"), logs.getAll().map { it.id })
        assertEquals(listOf("i1"), issues.getAll().map { it.id })
        assertEquals(listOf("s1"), schedules.getAll().map { it.id })
        assertEquals("/photo/of/truck.jpg", vehicles.getAll().single().photoPath)
        assertEquals(listOf("p1"), photos.getAll().map { it.id })
        assertTrue(keptFile.exists())
        assertFalse(orphanFile.exists())
    }

    @Test
    fun aFailureHalfwayChangesNothing() = runBlocking {
        val backup = export()
        addNewerLog()
        // Schedules are written last, so everything before them has already been replaced by then.
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail BEFORE INSERT ON maintenance_schedules BEGIN SELECT RAISE(ABORT, 'disk full'); END",
        )

        assertTrue(manager.importFromStream(ByteArrayInputStream(backup)).isFailure)

        assertEquals(setOf("l1", "l2"), logs.getAll().map { it.id }.toSet())
        assertEquals(listOf("v1"), vehicles.getAll().map { it.id })
        assertEquals(listOf("i1"), issues.getAll().map { it.id })
        assertEquals(listOf("s1"), schedules.getAll().map { it.id })
        assertEquals(setOf("p1", "p2"), photos.getAll().map { it.id }.toSet())
        assertTrue(keptFile.exists() && orphanFile.exists())
    }

    @Test
    fun aFileThatIsNotABackupChangesNothing() = runBlocking {
        listOf("not json", "{}", """{"vehicles":[{"id":"x"""").forEach {
            assertTrue(manager.importFromStream(ByteArrayInputStream(it.toByteArray())).isFailure)
        }
        assertEquals(listOf("v1"), vehicles.getAll().map { it.id })
        assertEquals(listOf("l1"), logs.getAll().map { it.id })
    }
}