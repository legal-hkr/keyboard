package sh.hnet.keyboard.learn

import kotlinx.serialization.Serializable

/** A pair of words the user typed one after the other in a sentence (SPEC §6.4): the first and the second as written, their language, how often, when last (epoch milliseconds). */
@Serializable
data class UserPair(val first: String, val second: String, val language: String, val count: Int, val lastUsed: Long)

/**
 * The pairs of words the user types, for next-word prediction from them (owner, 6 Dec 2026: no dictionary has pairs under a license the project takes, the user's own typing has): a pair is predicted after the first word once it was typed [USES_TO_PREDICT] times. Pure and thread-safe, as [UserWords]; at most [MAX_PAIRS], the least recently used going first.
 *
 * Kept in the order last recorded (the eldest goes, no sorting; reading a pair for a prediction doesn't refresh it) and indexed by the first word, so a prediction reads only that word's pairs (review: every space scanned and sorted them all).
 */
class UserPairs {
    // In the order last recorded (put moves a pair to the end); reading one for a prediction doesn't make it recent (review: shown pairs never aged)
    private val pairs = LinkedHashMap<Key, UserPair>()
    private val byFirst = HashMap<First, MutableSet<Key>>()

    @Volatile
    var changes = 0L
        private set

    private data class First(val language: String, val first: String)

    private data class Key(val language: String, val first: String, val second: String) {
        val head get() = First(language, first)
    }

    private fun key(first: String, second: String, language: String) = Key(language, first.lowercase(), second.lowercase())

    /** [first] followed by [second] once more, typed in [language] at [now]. */
    @Synchronized
    fun record(first: String, second: String, language: String, now: Long) {
        if (first.isBlank() || second.isBlank()) return
        val key = key(first, second, language)
        val known = pairs[key]
        put(key, UserPair(known?.first ?: first, known?.second ?: second, language, saturated(known?.count ?: 0), now))
        changes++
        trim()
    }

    /** One count of [first] followed by [second] taken back (the second word replaced where it stood, so it wasn't a pair after all); [lastUsed] its time before that count, where known (review: a rejected glide still raised the pair by recency). */
    @Synchronized
    fun unrecord(first: String, second: String, language: String, lastUsed: Long? = null) {
        val key = key(first, second, language)
        val known = pairs[key] ?: return
        if (known.count <= 1) {
            drop(key)
        } else {
            val restored = known.copy(count = known.count - 1, lastUsed = lastUsed ?: known.lastUsed)
            if (lastUsed == null) {
                pairs[key] = restored
            } else {
                // Its place among the recent ones by its time (review: it stayed the most recent, the last to go): before the pairs used since, which keep their order; no sorting (review: 30,000 on the main thread)
                val later = pairs.entries.filter { it.key != key && it.value.lastUsed > lastUsed }.map { it.key to it.value }
                pairs.remove(key)
                for ((k, _) in later) pairs.remove(k)
                pairs[key] = restored
                for ((k, v) in later) pairs[k] = v
            }
        }
        changes++
    }

    /** When [first] followed by [second] was last typed in [language]; null where it never was. */
    @Synchronized
    fun lastUsed(first: String, second: String, language: String): Long? = pairs[key(first, second, language)]?.lastUsed

    /** The words predicted after [first] in [languages] (typed [USES_TO_PREDICT] times or more), the most frequent first, then the most recent; at most [limit]. */
    @Synchronized
    fun next(first: String, languages: List<String>, limit: Int): List<String> {
        val lower = first.lowercase()
        return languages.flatMap { language -> byFirst[First(language, lower)].orEmpty().mapNotNull { pairs[it] } }
            .filter { it.count >= USES_TO_PREDICT }
            .sortedWith(compareByDescending<UserPair> { it.count }.thenByDescending { it.lastUsed })
            .map { it.second }
            .distinctBy { it.lowercase() }
            .take(limit)
    }

    /** How often [second] followed [first] in [languages] (any capitals). */
    @Synchronized
    fun count(first: String, second: String, languages: List<String>): Int = languages.sumOf { language -> pairs[key(first, second, language)]?.count ?: 0 }

    /** [second] no longer predicted after [first] in any of [languages]. */
    @Synchronized
    fun remove(first: String, second: String, languages: List<String>) {
        for (language in languages) if (drop(key(first, second, language))) changes++
    }

    /** Every pair with [word] in [language] forgotten (the word itself removed). */
    @Synchronized
    fun removeWord(word: String, language: String) {
        val lower = word.lowercase()
        val gone = pairs.keys.filter { it.language == language && (it.first == lower || it.second == lower) }
        gone.forEach(::drop)
        if (gone.isNotEmpty()) changes++
    }

    /**
     * [old] corrected to [word] in every pair of [language] it's in (the word edited on the Learned words page); the pairs keep their language (review: the other word of a pair is that language's) and their places by recency; a pair already there in the new form adds its count.
     */
    @Synchronized
    fun rename(old: String, word: String, language: String) {
        val lower = old.lowercase()
        if (pairs.keys.none { it.language == language && (it.first == lower || it.second == lower) }) return
        val renamed = LinkedHashMap<Key, UserPair>()
        for ((key, pair) in pairs) {
            val moves = key.language == language && (key.first == lower || key.second == lower)
            val next = if (!moves) pair else pair.copy(first = if (key.first == lower) word else pair.first, second = if (key.second == lower) word else pair.second)
            val newKey = if (!moves) key else key(next.first, next.second, language)
            val known = renamed[newKey]
            renamed[newKey] = if (known == null) next else next.copy(count = known.count + next.count, lastUsed = maxOf(known.lastUsed, next.lastUsed))
        }
        // Built again in the same order (the eldest first), so nothing jumps ahead in the trimming
        pairs.clear()
        byFirst.clear()
        for ((key, pair) in renamed) put(key, pair)
        changes++
    }

    /** Every pair forgotten (with the learned words). */
    @Synchronized
    fun clear() {
        pairs.clear()
        byFirst.clear()
        changes++
    }

    /** Every pair, the least recently used first. */
    @Synchronized
    fun all(): List<UserPair> = pairs.values.toList()

    @Synchronized
    fun replace(list: List<UserPair>) {
        pairs.clear()
        byFirst.clear()
        for (pair in list.sortedBy { it.lastUsed }) if (pair.first.isNotBlank() && pair.second.isNotBlank() && pair.count > 0) put(key(pair.first, pair.second, pair.language), pair.copy(count = pair.count.coerceAtMost(MAX_COUNT)))
        changes++
        trim()
    }

    private fun put(key: Key, pair: UserPair) {
        // Taken out and put back: the most recent at the end
        pairs.remove(key)
        pairs[key] = pair
        byFirst.getOrPut(key.head) { HashSet() } += key
    }

    private fun drop(key: Key): Boolean {
        if (pairs.remove(key) == null) return false
        byFirst[key.head]?.let { keys ->
            keys -= key
            if (keys.isEmpty()) byFirst.remove(key.head)
        }
        return true
    }

    private fun trim() {
        while (pairs.size > MAX_PAIRS) drop(pairs.keys.first())
    }

    companion object {
        /** Times a pair is typed before it's predicted (owner, 6 Dec 2026). */
        const val USES_TO_PREDICT = 2

        const val MAX_PAIRS = 30_000

        /** A count stops here (review: a hand-edited backup's Int.MAX_VALUE turned negative and lost the pair). */
        const val MAX_COUNT = 1_000_000

        internal fun saturated(count: Int) = if (count >= MAX_COUNT) MAX_COUNT else count + 1
    }
}
