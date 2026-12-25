package com.garagelog.app.data.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Where the personal sync snapshot (garage-log-sync.json, a [SyncSnapshot]) lives. SyncRepository
 * merges with each connected store the same way: read, merge last-write-wins, write back.
 * Photos are a Drive-only extra (DriveApiClient); a store only carries the records.
 */
interface SnapshotStore {
    /** For error messages: "Google Drive", "Sync file". */
    val label: String

    /** The stored snapshot JSON, or null if there isn't one yet. */
    suspend fun read(): String?

    suspend fun write(content: String)
}

/** The original Drive appDataFolder snapshot, unchanged in behaviour: one store per sync pass (one token). */
class DriveSnapshotStore(
    private val driveApi: DriveApiClient,
    private val accessToken: String,
    private val fileName: String,
) : SnapshotStore {
    override val label = "Google Drive"
    private var existingFileId: String? = null

    override suspend fun read(): String? {
        val existing = driveApi.findFileByName(accessToken, fileName) ?: return null
        existingFileId = existing.id
        return driveApi.downloadText(accessToken, existing.id)
    }

    override suspend fun write(content: String) {
        val id = existingFileId
        if (id != null) {
            driveApi.updateTextFile(accessToken, id, content)
        } else {
            existingFileId = driveApi.createTextFile(accessToken, fileName, content)
        }
    }
}

/** Plain checks on a chosen file's text, kept off Android so they're unit-tested. */
object SyncFileFormat {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * True for an empty file (new) or a sync snapshot. The sync snapshot always has a "schedules"
     * key (encodeDefaults); the manual export (BackupData) has "maintenanceSchedules" instead. This
     * stops sync from overwriting an export file, or anything else, picked by mistake.
     */
    fun isUsable(text: String): Boolean {
        if (text.isBlank()) return true
        val obj: JsonObject = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return false
        return "schedules" in obj && "maintenanceSchedules" !in obj
    }
}

/**
 * A sync file the person picks with Android's file picker, so it can live in any storage app that
 * shows up there (OneDrive, Google Drive, a Nextcloud or Proton Drive app, the phone itself) with
 * no developer accounts or SDKs: the storage app does the uploading. Two phones that pick the same
 * cloud file keep each other up to date, the same merge as Drive. Records only, no photos.
 */
class FileSyncStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _file = MutableStateFlow(load())
    /** The connected file, or null. */
    val file: StateFlow<SyncFileInfo?> = _file.asStateFlow()

    /**
     * Keeps access to [uri] across restarts. Call with the picker's result (CreateDocument or
     * OpenDocument). Fails, without connecting, if it's not a sync file or can't be kept.
     */
    suspend fun connect(uri: Uri): Result<SyncFileInfo> = runCatching {
        val resolver = appContext.contentResolver
        try {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: SecurityException) {
            throw IllegalStateException(
                "That storage app only lends the file for a moment, so Garage Log couldn't keep syncing to it. " +
                    "Try a different app, or save a backup file instead.",
                e,
            )
        }
        val existing = withContext(Dispatchers.IO) { readText(uri) }
        if (!SyncFileFormat.isUsable(existing)) {
            releaseQuietly(uri)
            throw IllegalStateException(
                "That file isn't a Garage Log sync file (a backup file is brought back with Restore instead). " +
                    "Pick a sync file, or create a new one.",
            )
        }
        _file.value?.let { if (it.uri != uri) releaseQuietly(it.uri) }
        val info = SyncFileInfo(uri, displayName(uri) ?: "Garage Log sync file")
        prefs.edit { putString(KEY_URI, uri.toString()).putString(KEY_NAME, info.name) }
        _file.value = info
        info
    }

    fun disconnect() {
        _file.value?.let { releaseQuietly(it.uri) }
        prefs.edit { remove(KEY_URI).remove(KEY_NAME) }
        _file.value = null
    }

    /** The store for this sync pass, or null when no file is connected. */
    fun store(): SnapshotStore? = _file.value?.let { Store(it.uri) }

    private inner class Store(private val uri: Uri) : SnapshotStore {
        override val label = "Sync file"

        override suspend fun read(): String? = withContext(Dispatchers.IO) {
            val text = try {
                readText(uri)
            } catch (e: SecurityException) {
                throw IllegalStateException("Garage Log lost access to the sync file. Choose it again in Settings.", e)
            }
            check(SyncFileFormat.isUsable(text)) { "The sync file was replaced by something else. Choose it again in Settings." }
            text.ifBlank { null }
        }

        override suspend fun write(content: String) = withContext(Dispatchers.IO) {
            val resolver = appContext.contentResolver
            // "wt" = write + truncate. Some providers only know "w"; without truncation a shorter
            // snapshot would leave the old file's tail behind, so only fall back when "wt" is refused.
            val stream = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
                ?: resolver.openOutputStream(uri, "w")
                ?: error("Couldn't open the sync file for writing.")
            stream.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        }
    }

    private fun readText(uri: Uri): String =
        appContext.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("Couldn't open the sync file.")

    private fun displayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun releaseQuietly(uri: Uri) {
        runCatching {
            appContext.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    private fun load(): SyncFileInfo? {
        val uri = prefs.getString(KEY_URI, null)?.let(Uri::parse) ?: return null
        return SyncFileInfo(uri, prefs.getString(KEY_NAME, null) ?: "Garage Log sync file")
    }

    companion object {
        private const val PREFS_NAME = "garage_log_file_sync"
        private const val KEY_URI = "uri"
        private const val KEY_NAME = "name"
        const val SUGGESTED_NAME = "garage-log-sync.json"
        const val MIME_TYPE = "application/json"
    }
}

data class SyncFileInfo(val uri: Uri, val name: String)
