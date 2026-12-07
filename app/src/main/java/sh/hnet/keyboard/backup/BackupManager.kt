package sh.hnet.keyboard.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import sh.hnet.keyboard.BuildConfig
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.clipboard.Clip

/**
 * Backup and restore (SPEC §16.2), as Calculator's, Music's, Clock's and News's: writes a file the user picked and reads one back; a settings backup's restore replaces everything in it, a data backup's adds its words to the learned ones. Nothing is logged.
 */
class BackupManager(context: Context) {
    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val preferences = Preferences(app)
    private val stamps = app.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private val _lastBackup = MutableStateFlow(stamps.getLong(LAST_BACKUP, 0L).takeIf { it > 0 })

    /** When the last backup was saved on this phone; null before the first. Not a setting. */
    val lastBackup: StateFlow<Long?> = _lastBackup.asStateFlow()

    private val _lastDataBackup = MutableStateFlow(stamps.getLong(LAST_DATA_BACKUP, 0L).takeIf { it > 0 })

    /** When the last data backup (the learned words) was saved on this phone. */
    val lastDataBackup: StateFlow<Long?> = _lastDataBackup.asStateFlow()

    sealed interface Created {
        data class Saved(val fileName: String) : Created
        data class Failed(val fileName: String, val details: String) : Created
    }

    /** A picked file: checked ([check]), or not readable at all ([check] null, with [details]). */
    data class Picked(val fileName: String, val check: BackupCheck?, val details: String? = null)

    suspend fun create(uri: Uri): Created = save(uri, LAST_BACKUP, _lastBackup) {
        Backup.encode(Backup.of(preferences.settings.first(), preferences.oneHanded.first(), BuildConfig.VERSION_NAME.removePrefix("v"), BuildConfig.VERSION_CODE.toLong(), Instant.now().toString()))
    }

    /** The data backup: the learned words and pairs (the family's rule, owner 6 Dec 2026). Only once both could be read: a backup missing a part would look whole. */
    suspend fun createData(uri: Uri): Created {
        if (!dataReadable()) {
            // The picker made the file already: not left behind empty (review)
            val name = displayNameOff(uri)
            withContext(Dispatchers.IO) { removeDocument(uri) }
            return Created.Failed(name, "Learned words can't be read")
        }
        val learned = app as KeyboardApplication
        val words = learned.userWords.all()
        val pairs = learned.userPairs.all()
        // The pinned clips (owner, 7 Dec 2026); a history that can't be read refuses the backup as the learned words do, rather than one that looks whole without them (review)
        if (!clipsRead()) {
            val name = displayNameOff(uri)
            withContext(Dispatchers.IO) { removeDocument(uri) }
            return Created.Failed(name, "Clipboard history can't be read")
        }
        val clips = learned.clipHistory.all()
        return save(uri, LAST_DATA_BACKUP, _lastDataBackup) {
            DataBackup.encode(DataBackup.of(words, pairs, BuildConfig.VERSION_NAME.removePrefix("v"), BuildConfig.VERSION_CODE.toLong(), Instant.now().toString(), clips))
        }
    }

    private suspend fun displayNameOff(uri: Uri) = withContext(Dispatchers.IO) { displayName(uri) ?: uri.lastPathSegment.orEmpty() }

    /** Both the learned words and the pairs could be read: a data backup can be made or restored (the page asks before the picker; review). */
    suspend fun dataReadable(): Boolean = learnedRead().let { it.first && it.second }

    /** The clipboard history read (as the learned words, once for the process): whether it is there. */
    private suspend fun clipsRead(): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { done -> (app as KeyboardApplication).readClips { done.resume(it) } }
    }

    /** The learned words and pairs read (the app reads them once for the process): whether each part is there. */
    private suspend fun learnedRead(): Pair<Boolean, Boolean> = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { done -> (app as KeyboardApplication).readLearned { done.resume(it) } }
    }

    /** How a data restore ended: done, the learned words not readable here (nothing changed), or merged but not saved (kept in memory, saved again at the keyboard's next hide). */
    enum class DataRestored { DONE, UNREADABLE, NOT_SAVED }

    /** The backup's words and pairs added to the learned ones (owner, 6 Dec 2026), then saved: [DataRestored.DONE]; [DataRestored.UNREADABLE] where they can't be read here (nothing written over them); [DataRestored.NOT_SAVED] where merged but not saved. */
    suspend fun restoreData(backup: DataBackupFile): DataRestored {
        if (!dataReadable()) return DataRestored.UNREADABLE
        val learned = app as KeyboardApplication
        // Only the languages this version ships (review: another's words were listed as English (US) and never used)
        val shipped = withContext(Dispatchers.IO) { learned.layouts.index.languages.map { it.tag }.toSet() }
        val words = backup.learnedWords.filter { it.language in shipped }
        val pairs = backup.learnedPairs.filter { it.language in shipped }
        // On the main thread with the keyboard's learning: a word it learns meanwhile isn't lost (a few milliseconds for the largest lists)
        val saved = withContext(Dispatchers.Main) {
            learned.userWords.replace(DataBackup.mergeWords(learned.userWords.all(), words))
            learned.userPairs.replace(DataBackup.mergePairs(learned.userPairs.all(), pairs))
            suspendCancellableCoroutine { done -> learned.saveLearned { done.resume(it) } }
        }
        // The pinned clips, where the history can be read here; not read or not written, the restore says it wasn't saved whole (review)
        val clipsSaved = backup.pinnedClips.isEmpty() || (clipsRead() && withContext(Dispatchers.Main) {
            learned.clipHistory.mergePinned(backup.pinnedClips.map { Clip(it.text, it.time, pinned = true) })
            suspendCancellableCoroutine { done -> learned.saveClips { done.resume(it) } }
        })
        return if (saved && clipsSaved) DataRestored.DONE else DataRestored.NOT_SAVED
    }

    private suspend fun save(uri: Uri, stamp: String, last: MutableStateFlow<Long?>, text: suspend () -> String): Created = withContext(Dispatchers.IO) {
        val fileName = displayName(uri) ?: uri.lastPathSegment.orEmpty()
        try {
            val content = text()
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("No output")).use { it.write(content.toByteArray()) }
            val now = System.currentTimeMillis()
            stamps.edit { putLong(stamp, now) }
            last.value = now
            Created.Saved(fileName)
        } catch (e: CancellationException) {
            // Not a failure: the caller went away (review)
            throw e
        } catch (e: IOException) {
            removeDocument(uri)
            Created.Failed(fileName, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            removeDocument(uri)
            Created.Failed(fileName, e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            removeDocument(uri)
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
            // Only a data backup is ever large: anything else over the settings' limit isn't parsed at all, a large file of another kind would fill the memory as a JSON tree (review)
            if (bytes.size > MAX_SETTINGS_BYTES && !bytes.copyOf(minOf(bytes.size, HEAD_BYTES)).toString(Charsets.UTF_8).contains("\"${DataBackupFile.FORMAT}\"")) {
                return@withContext Picked(fileName, BackupCheck.NotOurs("Larger than ${MAX_SETTINGS_BYTES / 1_048_576} MB"))
            }
            val check = try {
                Backup.check(bytes.toString(Charsets.UTF_8))
            } catch (_: OutOfMemoryError) {
                BackupCheck.NotOurs("Too large to read")
            }
            Picked(fileName, check)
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

    /** The file the picker made, gone where a backup couldn't be written into it (review: an empty file stayed behind, "not a backup" when picked). */
    private fun removeDocument(uri: Uri) {
        // Only an empty one: a file picked to be written over and left whole by a failed open is the user's older backup (review)
        val size = runCatching { resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null } }.getOrNull()
        if (size == 0L) runCatching { DocumentsContract.deleteDocument(resolver, uri) }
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
        const val LAST_DATA_BACKUP = "last_data_backup"

        /** Far above any real backup: 20,000 learned words and 30,000 pairs are about 5 MB. */
        const val MAX_BYTES = 16 * 1_048_576

        /** The settings are a few hundred bytes: a larger file must be a data backup, said in its head. */
        const val MAX_SETTINGS_BYTES = 1_048_576

        /** Where a data backup's format is written: its first fields. */
        const val HEAD_BYTES = 1024
    }
}
