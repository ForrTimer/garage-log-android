package com.garagelog.app.data.sync

import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncFileFormatTest {

    @Test
    fun `a new empty file is usable`() {
        assertTrue(SyncFileFormat.isUsable(""))
        assertTrue(SyncFileFormat.isUsable("  \n"))
    }

    @Test
    fun `a snapshot written the way SyncRepository writes it is usable`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val text = json.encodeToString(SyncSnapshot.serializer(), SyncSnapshot())
        assertTrue(SyncFileFormat.isUsable(text))
    }

    @Test
    fun `a manual export file is refused so sync never overwrites it`() {
        assertFalse(SyncFileFormat.isUsable("""{"vehicles":[],"logs":[],"issues":[],"maintenanceSchedules":[]}"""))
        // An old web-app export without schedules at all.
        assertFalse(SyncFileFormat.isUsable("""{"vehicles":[],"logs":[],"issues":[]}"""))
    }

    @Test
    fun `anything that isn't a JSON object is refused`() {
        assertFalse(SyncFileFormat.isUsable("hello"))
        assertFalse(SyncFileFormat.isUsable("[1,2,3]"))
        assertFalse(SyncFileFormat.isUsable("""{"vehicles": ["""))
    }
}
