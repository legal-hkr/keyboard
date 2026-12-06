package sh.hnet.keyboard.suggest

import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.dictionary.DictionaryFormatException
import sh.hnet.keyboard.dictionary.Folding

/**
 * A word a search found: as the dictionary spells it, its frequency (0 to 255), what it costs to get from the typed word to it (in frequency steps, [Costs]), and whether it goes on past what was typed (a completion: "dzięk" to "dziękuję").
 */
data class Candidate(
    val word: String,
    val frequency: Int,
    val cost: Int,
    val completion: Boolean,
    val possiblyOffensive: Boolean = false,
    /** What the typed letters themselves cost: the whole [cost] of a whole word, a completion's cost before its added letters (0: the typed word begins the candidate exactly). */
    val typedCost: Int = cost,
    /** One of the user's learned words, no dictionary's. */
    val learned: Boolean = false,
)

/**
 * The price of each difference between the typed word and a dictionary word, in the dictionaries' frequency steps (0 to 255, a logarithmic scale), so a candidate's score is its frequency less its cost. Tuned by the suggestion tests on the bundled dictionaries; values from the typing of keyboards in general: a missing diacritic is nearly free ("zolw" for "żółw"), a neighboring key is a common slip, a far one is rare.
 */
object Costs {
    /** The typed letter without the dictionary's diacritic ("z" for "ż"): hardly a difference, many type without them. */
    const val MISSING_DIACRITIC = 2

    /** Another diacritic on the same letter ("ź" for "ż"), or one where the dictionary has none. */
    const val OTHER_DIACRITIC = 35

    /** A neighboring key ([Proximity]). */
    const val NEIGHBOR = 55

    /** Any other letter. */
    const val SUBSTITUTION = 95

    /** A letter typed that the word doesn't have. */
    const val EXTRA = 75

    /** A letter of the word that wasn't typed. */
    const val MISSING = 75

    /** A doubled letter typed once ("helo" for "hello"), or a letter typed twice that the word has once. */
    const val DOUBLE = 20

    /** Two letters typed the other way round ("teh"). */
    const val SWAP = 50

    /** Each letter of a completion past what was typed. */
    const val COMPLETION = 14

    /** At most this many letters past what was typed. */
    const val MAX_COMPLETION_LETTERS = 10
}

/**
 * Searches a dictionary's trie for the words close to a typed one (SPEC §6.2): a weighted Damerau–Levenshtein distance computed a row per letter down the trie ([Costs], neighbors by [Proximity], diacritics and capitals by [Folding]), pruned where every alignment is already over the budget, so only the branches near the typed word are read. Capitals cost nothing here; the suggester decides what they mean.
 */
class TrieSearch(private val dictionary: BinaryDictionary, proximity: Proximity) {
    private val measure = Measure(proximity)

    /**
     * The best [limit] candidates for [typed] (cheapest first among equals, by frequency less cost) within [budget] of edits; completions when [completions] and [typed] has at least two letters.
     */
    fun search(typed: String, budget: Int, completions: Boolean, limit: Int): List<Candidate> {
        val letters = typed.codePoints().map { Character.toLowerCase(it) }.toArray()
        if (letters.isEmpty()) return emptyList()
        val folded = IntArray(letters.size) { Folding.fold(letters[it]) }
        val withCompletions = completions && letters.size >= 2
        val found = HashMap<String, Candidate>()
        // Row j: the cheapest alignment of the trie's path with the first j typed letters
        val first = IntArray(letters.size + 1) { it * Costs.EXTRA }
        val word = StringBuilder()
        var visited = 0
        var truncated = false

        // The whole typed word aligned at some depth: the cheapest such [prefix] and the depth it was at, for completions
        fun visit(array: Int, previous: IntArray, beforePrevious: IntArray?, previousLetter: Int, prefix: Int, prefixDepth: Int, depth: Int) {
            if (depth > BinaryDictionary.MAX_WORD_LENGTH) throw DictionaryFormatException("Words deeper than ${BinaryDictionary.MAX_WORD_LENGTH}")
            for (node in dictionary.nodes(array)) {
                if (++visited > MAX_NODES) {
                    truncated = true
                    return
                }
                var row = previous
                var before = beforePrevious
                var last = previousLetter
                var best = prefix
                var bestDepth = prefixDepth
                var level = depth
                var alive = true
                val mark = word.length
                for (codePoint in node.codePoints) {
                    if (truncated) return
                    val next = measure.nextRow(row, before, last, codePoint, letters, folded)
                    word.appendCodePoint(codePoint)
                    level++
                    before = row
                    row = next
                    last = Character.toLowerCase(codePoint)
                    if (row[letters.size] < best) {
                        best = row[letters.size]
                        bestDepth = level
                    }
                    // A swap reaches back two rows: a branch the next letter could still swap into stays (review: "ot" never reached "to")
                    val editsAlive = row.min() <= budget || before.min() + Costs.SWAP <= budget
                    val completionAlive = withCompletions && best <= budget && level - bestDepth <= Costs.MAX_COMPLETION_LETTERS
                    if (!editsAlive && !completionAlive) {
                        alive = false
                        break
                    }
                }
                if (alive) {
                    // AOSP's "not a word" entries (misspellings kept for its whitelist) are never offered
                    if (node.isWord && !node.notAWord) {
                        val exact = row[letters.size]
                        val completed = if (withCompletions && level > bestDepth) best + (level - bestDepth) * Costs.COMPLETION else Int.MAX_VALUE
                        val cost = minOf(exact, completed)
                        if (cost <= budget + (if (completed < exact) Costs.MAX_COMPLETION_LETTERS * Costs.COMPLETION else 0)) {
                            val text = word.toString()
                            val candidate = Candidate(text, node.frequency, cost, completed < exact, node.possiblyOffensive, if (completed < exact) best else exact)
                            val known = found[text]
                            if (known == null || known.cost > cost) found[text] = candidate
                        }
                    }
                    if (node.children >= 0) visit(node.children, row, before, last, best, bestDepth, level)
                }
                word.setLength(mark)
            }
        }
        visit(dictionary.rootArray, first, null, -1, first[letters.size], 0, 0)
        // A search cut short has read only part of the trie, in its order: nothing to be confident about (review)
        if (truncated) return emptyList()
        return found.values.sortedWith(compareByDescending<Candidate> { it.frequency - it.cost }.thenBy { it.cost }).take(limit)
    }

    private companion object {
        /** A search reads at most this many nodes: the budget prunes well before (a guard against a pathological file). */
        const val MAX_NODES = 400_000
    }
}

/**
 * The distance between a typed word and a word, a row a letter ([Costs]; [TrieSearch] shares its rows down the trie): for words not in a trie, the learned ones (a few thousand at most, measured one by one).
 */
class Measure(private val proximity: Proximity) {
    /** [word] as a candidate for [typed] (lower case typed letters: [letters], their search forms: [folded]) within [budget], a completion where [completions]; null when it's farther. */
    fun candidate(word: String, frequency: Int, letters: IntArray, folded: IntArray, budget: Int, completions: Boolean): Candidate? {
        var row = IntArray(letters.size + 1) { it * Costs.EXTRA }
        var before: IntArray? = null
        var last = -1
        var best = row[letters.size]
        var bestDepth = 0
        var level = 0
        for (codePoint in word.codePoints().toArray()) {
            val next = nextRow(row, before, last, codePoint, letters, folded)
            before = row
            row = next
            last = Character.toLowerCase(codePoint)
            level++
            if (row[letters.size] < best) {
                best = row[letters.size]
                bestDepth = level
            }
            val editsAlive = row.min() <= budget || before.min() + Costs.SWAP <= budget
            val completionAlive = completions && best <= budget && level - bestDepth <= Costs.MAX_COMPLETION_LETTERS
            if (!editsAlive && !completionAlive) return null
        }
        val exact = row[letters.size]
        val completed = if (completions && level > bestDepth) best + (level - bestDepth) * Costs.COMPLETION else Int.MAX_VALUE
        val cost = minOf(exact, completed)
        if (cost > budget + (if (completed < exact) Costs.MAX_COMPLETION_LETTERS * Costs.COMPLETION else 0)) return null
        return Candidate(word, frequency, cost, completed < exact, typedCost = if (completed < exact) best else exact)
    }

    /** The next row of the distance for the trie's letter [codePoint], from the row before ([row]) and the one before that ([before], for a swap with [last]). */
    internal fun nextRow(row: IntArray, before: IntArray?, last: Int, codePoint: Int, letters: IntArray, folded: IntArray): IntArray {
        val lower = Character.toLowerCase(codePoint)
        val fold = Folding.fold(lower)
        val next = IntArray(row.size)
        // A letter the word doubles, typed once: the second of the pair is missing cheaply
        val missing = if (last >= 0 && lower == last) Costs.DOUBLE else Costs.MISSING
        next[0] = row[0] + missing
        for (j in 1 until row.size) {
            val typed = letters[j - 1]
            // A letter typed twice that the word has once
            val extra = if (j >= 2 && typed == letters[j - 2]) Costs.DOUBLE else Costs.EXTRA
            var cost = minOf(row[j - 1] + substitution(typed, folded[j - 1], lower, fold), row[j] + missing, next[j - 1] + extra)
            if (before != null && j >= 2 && last >= 0 && lower == letters[j - 2] && last == typed) {
                cost = minOf(cost, before[j - 2] + Costs.SWAP)
            }
            next[j] = cost
        }
        return next
    }

    /** What typing [typed] (search form [typedFold]) for the dictionary's [letter] ([letterFold]) costs. */
    private fun substitution(typed: Int, typedFold: Int, letter: Int, letterFold: Int): Int = when {
        typed == letter -> 0
        typedFold == letterFold -> if (typed == typedFold) Costs.MISSING_DIACRITIC else Costs.OTHER_DIACRITIC
        proximity.adjacent(typedFold, letterFold) -> Costs.NEIGHBOR
        else -> Costs.SUBSTITUTION
    }

}
