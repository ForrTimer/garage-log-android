package com.garagelog.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds sync bookkeeping (updatedAt/deleted on every table, driveFileId on photos) without
 * touching existing data — the phone this shipped to already has real seed edits on it.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val syncedTables = listOf("vehicles", "log_entries", "issues", "build_phases", "maintenance_schedules", "photos")
        for (table in syncedTables) {
            db.execSQL("ALTER TABLE $table ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE $table ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
        }
        db.execSQL("ALTER TABLE photos ADD COLUMN driveFileId TEXT DEFAULT NULL")
    }
}

/**
 * Adds severe-duty condition flags to vehicles, bucket criteria to build phases, the new
 * build_steps checklist table, and the single-row notification_prefs settings table.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val severeDutyColumns = listOf(
            "severeDustyAreas", "severeTowing", "severeExtendedIdling", "severeLowSpeedColdWeather",
            "severeHeavyCityTrafficHot", "severeMountainousHot", "severeFrequentTowing", "severeDeepWater",
        )
        for (column in severeDutyColumns) {
            db.execSQL("ALTER TABLE vehicles ADD COLUMN $column INTEGER NOT NULL DEFAULT 0")
        }

        db.execSQL("ALTER TABLE build_phases ADD COLUMN priorityFilter TEXT DEFAULT NULL")
        db.execSQL("ALTER TABLE build_phases ADD COLUMN budgetCap REAL DEFAULT NULL")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS build_steps (
                id TEXT NOT NULL PRIMARY KEY,
                vehicleId TEXT NOT NULL,
                phaseId TEXT,
                title TEXT NOT NULL,
                notes TEXT NOT NULL,
                priority TEXT NOT NULL,
                status TEXT NOT NULL,
                estimatedCost REAL,
                actualCost REAL,
                `order` INTEGER NOT NULL,
                manualPhaseOverride INTEGER NOT NULL DEFAULT 0,
                updatedAt INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS notification_prefs (
                id TEXT NOT NULL PRIMARY KEY,
                enabled INTEGER NOT NULL DEFAULT 0,
                cadence TEXT NOT NULL DEFAULT 'Weekly',
                hour INTEGER NOT NULL DEFAULT 9,
                minute INTEGER NOT NULL DEFAULT 0,
                dayOfWeek INTEGER NOT NULL DEFAULT 2,
                dayOfMonth INTEGER NOT NULL DEFAULT 1,
                month INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
    }
}

/** Adds an optional cover-photo path to vehicles, shown on the Dashboard tile. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE vehicles ADD COLUMN photoPath TEXT DEFAULT NULL")
    }
}

/** Links a Routine log entry to the maintenance schedule item it fulfills, so saving it can reset that item's due mileage/date. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE log_entries ADD COLUMN fulfillsScheduleId TEXT DEFAULT NULL")
    }
}

/**
 * Adds Fuel/Mileage log-entry support (gallons + full-tank flag, for the Trends tab's MPG chart)
 * and drops the Build tab entirely — retired in favor of that same Trends tab, which absorbs
 * cost-over-mileage in its place. Build data isn't migrated anywhere; it's just gone.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE log_entries ADD COLUMN gallons REAL DEFAULT NULL")
        db.execSQL("ALTER TABLE log_entries ADD COLUMN fullTank INTEGER NOT NULL DEFAULT 0")
        db.execSQL("DROP TABLE IF EXISTS build_phases")
        db.execSQL("DROP TABLE IF EXISTS build_steps")
        db.execSQL("DELETE FROM photos WHERE ownerType = 'BUILD_STEP'")
    }
}

/**
 * Adds local storage for the Claude AI features: one saved diagnosis per issue, and the
 * ask-anything chat history per vehicle. Purely additive — no existing table is touched.
 *
 * Neither table carries updatedAt/deleted because neither is synced to Drive or included in the
 * JSON backup: both are regenerable from data that already syncs, and chat history in particular
 * would bloat every snapshot for little benefit.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_diagnoses (
                issueId TEXT NOT NULL PRIMARY KEY,
                vehicleId TEXT NOT NULL,
                content TEXT NOT NULL,
                sourcesJson TEXT NOT NULL,
                model TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                milesAtRun INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_chat_messages (
                id TEXT NOT NULL PRIMARY KEY,
                vehicleId TEXT NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                sourcesJson TEXT NOT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }
}

/**
 * Lets a chat message belong to one issue's follow-up conversation rather than the vehicle-wide
 * thread. Null (every existing row) keeps its current meaning: a general question about the vehicle.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE ai_chat_messages ADD COLUMN issueId TEXT DEFAULT NULL")
    }
}

/**
 * Gives the reminder settings row a last-write-wins stamp so it can ride along in Drive sync.
 * 0 (the existing row) means "never edited since sync learned about it", so any synced copy wins.
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE notification_prefs ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
    }
}

/** Structured vehicle specs (trim, body, transmission, engine details). Additive; all blank/null. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf("trim", "bodyStyle", "cabStyle", "bedLength", "transmissionType", "fuelType", "aspiration").forEach {
            db.execSQL("ALTER TABLE vehicles ADD COLUMN $it TEXT NOT NULL DEFAULT ''")
        }
        db.execSQL("ALTER TABLE vehicles ADD COLUMN transmissionSpeeds INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE vehicles ADD COLUMN cylinders INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE vehicles ADD COLUMN displacementL REAL DEFAULT NULL")
    }
}

/** Who first saved each log entry and issue (Firebase uid), for Standard members' permissions. Additive. */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE log_entries ADD COLUMN createdBy TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE issues ADD COLUMN createdBy TEXT NOT NULL DEFAULT ''")
    }
}

/** A fuel entry can say a fill-up before it went unlogged, which breaks the MPG chain there. Additive. */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE log_entries ADD COLUMN missedFillUp INTEGER NOT NULL DEFAULT 0")
    }
}

/** Logs can be "in progress", and logs and issues carry a short stamp of who added them. Additive. */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE log_entries ADD COLUMN createdByName TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE log_entries ADD COLUMN inProgress INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE issues ADD COLUMN createdByName TEXT NOT NULL DEFAULT ''")
    }
}

/**
 * Schedule items can carry their own severe-duty interval. Before this, any severe condition on a
 * vehicle halved every item; existing items start with none, so nothing changes until one is set.
 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE maintenance_schedules ADD COLUMN severeIntervalMiles INTEGER")
        db.execSQL("ALTER TABLE maintenance_schedules ADD COLUMN severeIntervalMonths INTEGER")
    }
}

/**
 * Photos sync through the shared garage (build step 5), where the rules need to know who added
 * each one. Existing photos start blank; the first garage sync stamps them as this phone's.
 */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE photos ADD COLUMN createdBy TEXT NOT NULL DEFAULT ''")
    }
}

/** Every step from version 1 to the current schema, for ServiceLocator's database builder. */
val ALL_MIGRATIONS = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_5_6,
    MIGRATION_6_7,
    MIGRATION_7_8,
    MIGRATION_8_9,
    MIGRATION_9_10,
    MIGRATION_10_11,
    MIGRATION_11_12,
    MIGRATION_12_13,
    MIGRATION_13_14,
    MIGRATION_14_15,
)
