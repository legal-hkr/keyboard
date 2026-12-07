package sh.hnet.keyboard.learn

import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/**
 * A word of the user's (SPEC §6.4): as it's written (a capital only where it belongs to the word), the language it was typed in, its kept uses, whether it's learned (offered and taken as a word) or only seen once so far, and when it was last used (epoch milliseconds).
 */
@Serializable
data class UserWord(val word: String, val language: String, val uses: Int, val learned: Boolean, val lastUsed: Long, val manual: Boolean = false)

/**
 * The words the keyboard learns from what the user types (SPEC §6.4, owner's choice of 6 Dec 2026): a word not in the dictionaries is learned on its second kept use, or at once when the user undoes its correction or picks it as typed; learned words are offered and never corrected away. Pure and thread-safe (the keyboard's thread records, the suggestions' thread reads); [changes] counts the changes, so the keyboard knows when to save.
 *
 * Kept small: at most [MAX_SEEN] words seen once (the least recently used go first), at most [MAX_LEARNED] learned ones.
 */
class UserWords {
    private val words = HashMap<Key, UserWord>()

    /** Changes since the start: the keyboard saves when it moved. */
    @Volatile
    var changes = 0L
        private set

    /** Called after every change (the Learned words page and the root's count follow the keyboard's learning; review). */
    @Volatile
    var onChange: (() -> Unit)? = null

    private fun changed() {
        changes++
        onChange?.invoke()
    }

    private data class Key(val language: String, val lower: String)

    private fun key(word: String, language: String) = Key(language, word.lowercase())

    /** A kept use of [word] typed in [language] at [now]; true when it became learned with it (its second use). */
    @Synchronized
    fun use(word: String, language: String, now: Long): Boolean {
        val key = key(word, language)
        val known = words[key]
        val uses = UserPairs.saturated(known?.uses ?: 0)
        val learned = known?.learned == true || uses >= USES_TO_LEARN
        words[key] = UserWord(known?.word ?: word, language, uses, learned, now, manual = known?.manual == true)
        changed()
        trim()
        return learned && known?.learned != true
    }

    /** [word] learned at once (its correction undone, or picked as typed). */
    @Synchronized
    fun learn(word: String, language: String, now: Long) {
        val key = key(word, language)
        val known = words[key]
        words[key] = UserWord(known?.word ?: word, language, maxOf(known?.uses ?: 0, USES_TO_LEARN), true, now, manual = known?.manual == true)
        changed()
        trim()
    }

    /** [word] added by hand on the Learned words page (SPEC §16.2): learned at once, marked as added. */
    @Synchronized
    fun add(word: String, language: String, now: Long) {
        val key = key(word, language)
        val known = words[key]
        // Spelled as the user typed it here: an addition by hand sets the word's capitals (review)
        words[key] = UserWord(word, language, maxOf(known?.uses ?: 0, USES_TO_LEARN), true, now, manual = true)
        changed()
        trim()
    }

    /**
     * [old] corrected by hand to [word] in [language] (the Learned words page; owner, 6 Dec 2026): its uses, learning and "Added manually" stay; a word already there in that form is joined with it (the most uses, either's mark).
     */
    @Synchronized
    fun edit(old: UserWord, word: String, language: String, now: Long) {
        words.remove(key(old.word, old.language))
        val key = key(word, language)
        val known = words[key]
        words[key] = UserWord(word, language, maxOf(old.uses, known?.uses ?: 0, USES_TO_LEARN), true, now, manual = old.manual || known?.manual == true)
        changed()
        trim()
    }

    /** [word] put back as it was (the page's Undo after a removal), unless a word took its place meanwhile (an edit into it; review). */
    @Synchronized
    fun restore(word: UserWord) {
        val key = key(word.word, word.language)
        if (key in words) return
        words[key] = word
        changed()
    }

    /** Every word forgotten (the page's Forget all learned words). */
    @Synchronized
    fun clear() {
        words.clear()
        changed()
    }

    /** [word] forgotten in [language]; true when it was learned. */
    @Synchronized
    fun remove(word: String, language: String): Boolean {
        val removed = words.remove(key(word, language)) ?: return false
        changed()
        return removed.learned
    }

    /** [word] (any capitals) is a learned word of [language]. */
    @Synchronized
    fun isLearned(word: String, language: String): Boolean = words[key(word, language)]?.learned == true

    /** The learned words of [language]. */
    @Synchronized
    fun learned(language: String): List<UserWord> {
        // Kept until a change: read at every letter typed, by each language's source (review: up to 21,000 entries copied each time)
        learnedCache[language]?.takeIf { it.first == changes }?.let { return it.second }
        val list = words.values.filter { it.learned && it.language == language }
        learnedCache[language] = changes to list
        return list
    }

    private val learnedCache = HashMap<String, Pair<Long, List<UserWord>>>()

    /** Every word, learned or seen, to be saved. */
    @Synchronized
    fun all(): List<UserWord> = words.values.toList()

    /** The words as saved, in place of these ([all] of an earlier run). */
    @Synchronized
    fun replace(list: List<UserWord>) {
        words.clear()
        for (word in list) if (word.word.isNotBlank() && word.uses > 0) words[key(word.word, word.language)] = word.copy(uses = word.uses.coerceAtMost(UserPairs.MAX_COUNT))
        changed()
        trim()
    }

    private fun trim() {
        // Counted in one pass without copies: run at every word typed (review); the sorting only when over a limit
        var seen = 0
        var learned = 0
        for (word in words.values) if (word.learned) learned++ else seen++
        if (seen > MAX_SEEN) words.values.filter { !it.learned }.sortedBy { it.lastUsed }.take(seen - MAX_SEEN).forEach { words.remove(key(it.word, it.language)) }
        if (learned > MAX_LEARNED) words.values.filter { it.learned }.sortedBy { it.lastUsed }.take(learned - MAX_LEARNED).forEach { words.remove(key(it.word, it.language)) }
    }

    companion object {
        /** Kept uses that make a word learned (SPEC §6.4). */
        const val USES_TO_LEARN = 2

        const val MAX_SEEN = 1_000
        const val MAX_LEARNED = 20_000

        /**
         * A learned word's frequency on the dictionaries' scale (0 to 255, about 20 steps a doubling): it starts as a common word (110) and rises with its uses, up to that of a very common one; so it's offered near its typos and beats rarer dictionary words.
         */
        fun frequencyOf(word: UserWord): Int = (110 + 20 * ln(word.uses.coerceAtLeast(1).toDouble()) / ln(2.0)).roundToInt().coerceAtMost(190)
    }
}
