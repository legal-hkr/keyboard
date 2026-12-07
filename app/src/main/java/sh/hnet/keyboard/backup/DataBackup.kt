package sh.hnet.keyboard.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import sh.hnet.keyboard.clipboard.Clip
import sh.hnet.keyboard.clipboard.ClipHistory
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.learn.UserPair
import sh.hnet.keyboard.learn.UserPairs
import sh.hnet.keyboard.learn.UserWord

/**
 * The keyboard's data backup (the family's rule, owner 6 Dec 2026: settings and data in separate files, data being what the user typed or the app learned): the learned words and the pairs predicted from (seen once, a word or a pair isn't in it). Plain JSON, not encrypted (owner): the Backup page says so. A restore adds to what's there, never replaces. Pure Kotlin, unit-tested.
 */
@Serializable
data class DataBackupFile(
    val format: String = FORMAT,
    val formatVersion: Int = FORMAT_VERSION,
    val appVersion: String,
    val appVersionCode: Long,
    /** ISO 8601, UTC. */
    val createdAt: String,
    val learnedWords: List<BackupWord> = emptyList(),
    val learnedPairs: List<BackupPair> = emptyList(),
    /** The clipboard's pinned items (owner, 7 Dec 2026: kept by the user, so theirs; the recent ones stay on the phone). */
    val pinnedClips: List<BackupClip> = emptyList(),
) {
    companion object {
        const val FORMAT = "sh.hnet.keyboard.data"
        const val FORMAT_VERSION = 1
    }
}

/** A learned word: as written, its language, its uses, when last used (epoch milliseconds), added by hand. */
@Serializable
data class BackupWord(val word: String, val language: String, val uses: Int = 2, val lastUsed: Long = 0, val manual: Boolean = false)

/** A pinned clipboard item: its text, when it was copied (epoch milliseconds). */
@Serializable
data class BackupClip(val text: String, val time: Long = 0)

/** A pair: the two words as written, their language, how often, when last. */
@Serializable
data class BackupPair(val first: String, val second: String, val language: String, val count: Int = 2, val lastUsed: Long = 0)

object DataBackup {
    fun encode(file: DataBackupFile): String = Backup.json.encodeToString(DataBackupFile.serializer(), file)

    fun of(words: List<UserWord>, pairs: List<UserPair>, appVersion: String, appVersionCode: Long, createdAt: String, clips: List<Clip> = emptyList()) = DataBackupFile(
        appVersion = appVersion,
        appVersionCode = appVersionCode,
        createdAt = createdAt,
        learnedWords = words.filter { it.learned }.map { BackupWord(it.word, it.language, it.uses, it.lastUsed, it.manual) },
        learnedPairs = pairs.filter { it.count >= UserPairs.USES_TO_PREDICT }.map { BackupPair(it.first, it.second, it.language, it.count, it.lastUsed) },
        pinnedClips = clips.filter { it.pinned }.map { BackupClip(it.text, it.time) },
    )

    /** One word, as the keyboard learns them: not empty, no whitespace (a line break would be typed with it; review), no longer than a dictionary's words. */
    private fun word(text: String) = text.isNotBlank() && text.none(Char::isWhitespace) && text.codePointCount(0, text.length) <= BinaryDictionary.MAX_WORD_LENGTH

    /** The file's own fields decoded, each word and pair on its own: one that can't be read is left out, not the file (as the settings' backup). */
    internal fun decode(root: JsonObject): DataBackupFile {
        fun <T> entries(key: String, read: (JsonElement) -> T?): List<T> =
            ((root[key]?.takeIf { it != JsonNull }) as? JsonArray).orEmpty().mapNotNull { entry -> runCatching { read(entry) }.getOrNull() }
        val head = JsonObject(root - setOf("learnedWords", "learnedPairs", "pinnedClips"))
        val file = try {
            Backup.json.decodeFromJsonElement(DataBackupFile.serializer(), head)
        } catch (e: IllegalArgumentException) {
            throw SerializationException(e.message ?: "Malformed backup")
        }
        // Counts brought into range (review: a hand-edited Int.MAX_VALUE turned negative at the next use and lost the word)
        return file.copy(
            learnedWords = entries("learnedWords") { Backup.json.decodeFromJsonElement(BackupWord.serializer(), it) }.filter { word(it.word) && it.language.isNotBlank() && it.uses > 0 }.map { it.copy(uses = it.uses.coerceAtMost(UserPairs.MAX_COUNT)) },
            learnedPairs = entries("learnedPairs") { Backup.json.decodeFromJsonElement(BackupPair.serializer(), it) }.filter { word(it.first) && word(it.second) && it.language.isNotBlank() && it.count > 0 }.map { it.copy(count = it.count.coerceAtMost(UserPairs.MAX_COUNT)) },
            pinnedClips = entries("pinnedClips") { Backup.json.decodeFromJsonElement(BackupClip.serializer(), it) }.filter { it.text.isNotEmpty() && it.text.length <= ClipHistory.MAX_LENGTH },
        )
    }

    /**
     * The learned words with the backup's added (owner, 6 Dec 2026): a word in both keeps the larger count of uses, the later use and "Added manually" from either; restoring the same file twice changes nothing more. The current spelling stays.
     */
    fun mergeWords(current: List<UserWord>, backup: List<BackupWord>): List<UserWord> {
        val merged = LinkedHashMap<Pair<String, String>, UserWord>()
        for (word in current) merged[word.language to word.word.lowercase()] = word
        for (word in backup) {
            val key = word.language to word.word.lowercase()
            val known = merged[key]
            merged[key] = if (known == null) UserWord(word.word, word.language, maxOf(word.uses, 2), true, word.lastUsed, word.manual)
            else known.copy(uses = maxOf(known.uses, word.uses), learned = true, lastUsed = maxOf(known.lastUsed, word.lastUsed), manual = known.manual || word.manual)
        }
        return merged.values.toList()
    }

    /** The pairs with the backup's added, as the words: the larger count, the later use. */
    fun mergePairs(current: List<UserPair>, backup: List<BackupPair>): List<UserPair> {
        val merged = LinkedHashMap<Triple<String, String, String>, UserPair>()
        for (pair in current) merged[Triple(pair.language, pair.first.lowercase(), pair.second.lowercase())] = pair
        for (pair in backup) {
            val key = Triple(pair.language, pair.first.lowercase(), pair.second.lowercase())
            val known = merged[key]
            merged[key] = if (known == null) UserPair(pair.first, pair.second, pair.language, pair.count, pair.lastUsed)
            else known.copy(count = maxOf(known.count, pair.count), lastUsed = maxOf(known.lastUsed, pair.lastUsed))
        }
        return merged.values.toList()
    }
}
