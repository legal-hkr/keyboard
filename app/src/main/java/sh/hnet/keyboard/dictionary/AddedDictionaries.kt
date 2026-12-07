package sh.hnet.keyboard.dictionary

import android.content.Context
import android.net.Uri
import android.os.UserManager
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.BitSet
import java.nio.channels.FileChannel
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A dictionary added from a file: the file's name as picked, when it was added (epoch milliseconds), and what its header says. */
data class AddedDictionary(val fileName: String, val added: Long, val description: String?, val date: Long?, val version: String?, val license: String?, val words: Int? = null) {
    /** Added from a word list (the number of its words). */
    val wordList: Boolean get() = words != null
}

/**
 * The dictionaries added from files (SPEC §3.12; owner, 6 Dec 2026: only for a language without a bundled one, one per language, removed before another is added): a `.dict` file in AOSP's format version 202, copied into the keyboard's credential-encrypted storage (`files/dictionaries/<language>.dict`, with what's known of it beside it), so it's there only once the phone was unlocked. Not in a backup (the user has the file). [changes] moves at every addition and removal, for the keyboard to build its suggestions again.
 */
class AddedDictionaries(context: Context) {
    private val app = context.applicationContext
    private val folder = File(app.filesDir, FOLDER)
    private val opened = HashMap<String, BinaryDictionary?>()
    private val _changes = MutableStateFlow(0)

    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** What can go wrong with a picked file, or that it went right. */
    sealed interface Added {
        data object Done : Added

        /** Not a dictionary this keyboard reads (another format or version, damaged, too large). */
        data class NotDictionary(val details: String) : Added

        /** A dictionary of another language (its header's `locale`): refused (owner, 6 Dec 2026). */
        data class OtherLanguage(val language: String) : Added

        /** Couldn't be read or copied (the provider, a full disk). */
        data class Failed(val details: String) : Added
    }

    private val _adding = MutableStateFlow<Set<String>>(emptySet())

    /** The languages whose dictionary is being added now (a word list takes seconds): their page shows Adding…, Add waits. */
    val adding: StateFlow<Set<String>> = _adding.asStateFlow()

    private fun claim(language: String): Boolean {
        var claimed = false
        _adding.update { set ->
            claimed = language !in set
            if (claimed) set + language else set
        }
        return claimed
    }

    private fun release(language: String) = _adding.update { it - language }

    /** Credential-encrypted storage is readable: the phone was unlocked since it started. */
    private val unlocked: Boolean get() = app.getSystemService(UserManager::class.java).isUserUnlocked

    /** The dictionary added for [language], mapped from its file and kept until it changes; null where none was added or before the first unlock. */
    @Synchronized
    fun open(language: String): BinaryDictionary? {
        if (!unlocked) return null
        if (language in opened) return opened[language]
        val file = dictionaryFile(language)
        val dictionary = if (!file.exists()) null else try {
            map(file)
        } catch (e: IOException) {
            Log.e(TAG, "Added dictionary can't be opened: ${e.javaClass.simpleName}")
            null
        } catch (e: DictionaryFormatException) {
            Log.e(TAG, "Added dictionary can't be read: ${e.message}")
            null
        }
        opened[language] = dictionary
        return dictionary
    }

    /** What's known of [language]'s added dictionary; null where none was added (or before the first unlock). */
    fun info(language: String): AddedDictionary? {
        val dictionary = open(language) ?: return null
        val stored = runCatching { json.decodeFromString(Stored.serializer(), infoFile(language).readText()) }.getOrNull()
        val attributes = dictionary.attributes
        return AddedDictionary(
            fileName = stored?.fileName ?: "$language.dict",
            added = stored?.added ?: dictionaryFile(language).lastModified(),
            description = attributes[BinaryDictionary.DESCRIPTION]?.takeIf { it.isNotBlank() },
            date = attributes["date"]?.toLongOrNull(),
            version = attributes["version"]?.takeIf { it.isNotBlank() },
            license = (attributes["license"] ?: attributes["License"])?.takeIf { it.isNotBlank() },
            words = attributes[WORD_LIST]?.toIntOrNull(),
        )
    }

    /** The languages with an added dictionary. */
    fun languages(): List<String> = if (!unlocked) emptyList() else folder.listFiles { file -> file.name.endsWith(".dict") }.orEmpty().map { it.name.removeSuffix(".dict") }.sorted()

    /**
     * Adds the dictionary in [uri] for [language]: copied first (at most [MAX_BYTES]), then checked where it lies – AOSP's format 202, its header's language [language], its words readable as far as a first walk goes – and only then put in place, so a refused file leaves nothing behind.
     */
    suspend fun add(language: String, uri: Uri): Added = withContext(Dispatchers.IO) {
        if (!unlocked) return@withContext Added.Failed("Locked")
        // One at a time for a language: two would share the temporary file, or the second replace the first without Remove (review)
        if (!claim(language)) return@withContext Added.Failed("Already adding")
        folder.mkdirs()
        val temporary = File(folder, "$language.tmp")
        try {
            val copied = (app.contentResolver.openInputStream(uri) ?: throw IOException("No input")).use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_BYTES) return@use false
                        output.write(buffer, 0, read)
                    }
                    true
                }
            }
            if (!copied) return@withContext Added.NotDictionary("Larger than ${MAX_BYTES / 1_048_576} MB")
            // Not a .dict: a word list, written as one where it lies (SPEC §3.12)
            if (!isBinary(temporary)) {
                if (temporary.length() > MAX_LIST_BYTES) return@withContext Added.NotDictionary("A word list larger than ${MAX_LIST_BYTES / 1_048_576} MB")
                when (val list = WordList.parse(temporary.readBytes())) {
                    is WordList.Parsed.NotList -> return@withContext Added.NotDictionary(list.details)
                    is WordList.Parsed.Words -> try {
                        temporary.writeBytes(DictionaryWriter.write(list.words, mapOf(
                            BinaryDictionary.LOCALE to language,
                            "date" to (System.currentTimeMillis() / 1000).toString(),
                            WORD_LIST to list.words.size.toString(),
                        ), list.flags))
                    } catch (e: IllegalArgumentException) {
                        // Past the format's limits (an array, an offset): a list too large, not a failing provider (review)
                        return@withContext Added.NotDictionary(e.message ?: "Too large")
                    }
                }
            }
            val refused = try {
                verify(map(temporary), language)
            } catch (e: DictionaryFormatException) {
                Added.NotDictionary(e.message ?: "Not a dictionary")
            }
            if (refused != null) return@withContext refused
            val name = displayName(uri) ?: uri.lastPathSegment.orEmpty()
            synchronized(this@AddedDictionaries) {
                if (!temporary.renameTo(dictionaryFile(language))) throw IOException("Not moved")
                opened.remove(language)
                _changes.update { it + 1 }
                // What's known of it beside it, as well as it goes: [info] makes do without (review: a failure here reported the dictionary, in place, as not added)
                runCatching { infoFile(language).writeText(json.encodeToString(Stored.serializer(), Stored(name, System.currentTimeMillis()))) }
            }
            Added.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Added.Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: SecurityException) {
            Added.Failed(e.javaClass.simpleName)
        } catch (e: RuntimeException) {
            // A provider's own refusal across Binder: reported, not a crash
            Added.Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (_: OutOfMemoryError) {
            // A list too large to turn into a dictionary here: refused, not the keyboard's process gone (review)
            Added.NotDictionary("Too large to read")
        } finally {
            temporary.delete()
            release(language)
        }
    }

    /** Removes [language]'s added dictionary; the keyboard types without one again. A mapped copy stays valid for whoever still reads it. */
    suspend fun remove(language: String): Boolean = withContext(Dispatchers.IO) {
        val removed = synchronized(this@AddedDictionaries) {
            opened.remove(language)
            infoFile(language).delete()
            (dictionaryFile(language).delete() || !dictionaryFile(language).exists()).also { _changes.update { it + 1 } }
        }
        removed
    }

    private fun dictionaryFile(language: String) = File(folder, "$language.dict")

    /** The file begins as an AOSP binary dictionary does (any version: a later one is refused as such, not read as text). */
    private fun isBinary(file: File): Boolean = file.inputStream().use { input ->
        val head = ByteArray(4)
        input.readNBytes(head, 0, 4) == 4 && ByteBuffer.wrap(head).int == BinaryDictionary.MAGIC
    }

    private fun infoFile(language: String) = File(folder, "$language.json")

    private fun map(file: File): BinaryDictionary = RandomAccessFile(file, "r").use { random ->
        BinaryDictionary.read(random.channel.map(FileChannel.MapMode.READ_ONLY, 0, random.length()))
    }


    /** The name the picker shows for [uri]; null when its provider doesn't say. */
    private fun displayName(uri: Uri): String? = try {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    @Serializable
    private data class Stored(val fileName: String, val added: Long)

    companion object {
        /**
         * Why [dictionary] can't be [language]'s, or null when it can: its header's language another (one without a `locale` is taken), or its trie unreadable or not a tree (all of it read once: a file that only looks like a dictionary, or a crafted one, fails here, not at the first letter typed). Pure.
         */
        fun verify(dictionary: BinaryDictionary, language: String): Added? {
            val locale = dictionary.attributes[BinaryDictionary.LOCALE]?.let { Locale.forLanguageTag(it.replace('_', '-')).language }
            return try {
                // The whole trie once, each array reached once (review: a file whose nodes share their children passed a walk of its first levels and could then hold a search for seconds at every word); a tree is read once, the file's size at most
                var visited = 0
                val reached = BitSet()
                // The bytes every node was read from: no node read twice, nor two overlapping (review: arrays starting inside another passed and were read in full again and again)
                val read = BitSet()
                val arrays = ArrayDeque(listOf(dictionary.rootArray))
                while (arrays.isNotEmpty()) {
                    val array = arrays.removeFirst()
                    if (reached.get(array)) throw DictionaryFormatException("Arrays reached twice")
                    reached.set(array)
                    for (node in dictionary.nodes(array)) {
                        visited++
                        val next = read.nextSetBit(node.position)
                        if (next in node.position until node.end) throw DictionaryFormatException("Nodes overlapping at ${node.position}")
                        read.set(node.position, node.end)
                        if (node.children >= 0) arrays += node.children
                    }
                }
                when {
                    visited == 0 -> Added.NotDictionary("No words")
                    !locale.isNullOrEmpty() && locale != language -> Added.OtherLanguage(locale)
                    else -> null
                }
            } catch (e: DictionaryFormatException) {
                Added.NotDictionary(e.message ?: "Not a dictionary")
            }
        }

        private const val FOLDER = "dictionaries"
        private const val TAG = "Keyboard"

        /** Far above a language's dictionary (AOSP's are 1 to 5 MB). */
        private const val MAX_BYTES = 64L * 1_048_576

        /** A word list is read whole: a few MB for a language (AOSP's German as a list is 2.5 MB). */
        private const val MAX_LIST_BYTES = 16L * 1_048_576

        /** The header attribute a dictionary written from a word list carries: its number of words. */
        private const val WORD_LIST = "wordList"

        private val json = Json { ignoreUnknownKeys = true }
    }
}
