package sh.hnet.keyboard.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import java.io.IOException
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import sh.hnet.keyboard.BuildConfig
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.Preferences

/**
 * Backup and restore (SPEC §16.2), as Calculator's, Music's, Clock's and News's: writes a file the user picked and reads one back; a restore replaces everything in it. Nothing is logged.
 */
class BackupManager(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val preferences = Preferences(app)
    private val stamps = app.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val _lastBackup = MutableStateFlow(stamps.getLong(LAST_BACKUP, 0L).takeIf { it > 0 })

    /** When the last backup was saved on this phone; null before the first. Not a setting. */
    val lastBackup: StateFlow<Long?> = _lastBackup.asStateFlow()

    sealed interface Created {
        data class Saved(val fileName: String) : Created
        data class Failed(val fileName: String, val details: String) : Created
    }

    /** A picked file: checked ([check]), or not readable at all ([check] null, with [details]). */
    data class Picked(val fileName: String, val check: BackupCheck?, val details: String? = null)

    suspend fun create(uri: Uri): Created = withContext(Dispatchers.IO) {
        val fileName = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        try {
            val backup = Backup.of(preferences.settings.first(), preferences.oneHanded.first(), BuildConfig.VERSION_NAME.removePrefix("v"), BuildConfig.VERSION_CODE.toLong(), Instant.now().toString())
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("No output")).use { it.write(Backup.encode(backup).toByteArray()) }
            val now = System.currentTimeMillis()
            stamps.edit { putLong(LAST_BACKUP, now) }
            _lastBackup.value = now
            Created.Saved(fileName)
        } catch (e: CancellationException) {
            // Not a failure: the caller went away (review)
            throw e
        } catch (e: IOException) {
            Created.Failed(fileName, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            Created.Failed(fileName, e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            // A provider's own refusal across Binder (a mode it doesn't support): reported, not a crash (review)
            Created.Failed(fileName, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        }
    }

    /** Reads the picked file once and checks it; nothing changes yet. */
    suspend fun read(uri: Uri): Picked = withContext(Dispatchers.IO) {
        val fileName = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        try {
            val bytes = (resolver.openInputStream(uri) ?: throw IOException("No input")).use { input ->
                val read = input.readNBytes(MAX_BYTES + 1)
                if (read.size > MAX_BYTES) return@withContext Picked(fileName, BackupCheck.NotOurs("Larger than ${MAX_BYTES / 1_048_576} MB"))
                read
            }
            Picked(fileName, Backup.check(bytes.toString(Charsets.UTF_8)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Picked(fileName, null, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            Picked(fileName, null, e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            Picked(fileName, null, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        }
    }

    /** Replaces the keyboard's settings, languages and one-handed mode with the backup's; what it leaves out returns to its default. False when it can't be written. */
    suspend fun restore(backup: BackupFile): Boolean = withContext(Dispatchers.IO) {
        // The layout index may be read here for the first time (an asset): off the main thread (review)
        val shipped = (app as KeyboardApplication).layouts.index.languages.associate { it.tag to it.layouts.toSet() }
        preferences.replace { settings, oneHanded ->
            val restored = Backup.restored(backup, Restored(settings, oneHanded), shipped)
            restored.settings to restored.oneHanded
        }
    }

    /** The name the picker shows for [uri]; null when its provider doesn't say. Never logged. */
    private fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val LAST_BACKUP = "last_backup"

        /** Far above any real backup: the settings are a few hundred bytes. */
        const val MAX_BYTES = 1_048_576
    }
}
