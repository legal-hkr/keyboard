package sh.hnet.keyboard.dictionary

import java.nio.ByteBuffer
import java.util.PriorityQueue

/** A word of a dictionary: as spelled there (capitals included), its frequency (0 to 255) and its flags. */
data class DictionaryWord(
    val word: String,
    val frequency: Int,
    val possiblyOffensive: Boolean = false,
    val notAWord: Boolean = false,
)

/** A dictionary file this version can't read: not one, a format it doesn't know, or damaged. */
class DictionaryFormatException(message: String) : Exception(message)

/**
 * An AOSP binary dictionary, format version 2 (202): the keyboard's bundled dictionaries (`dictionaries/build.py`) and the ones added from files are this format, LatinIME's static one (its FormatSpec, Apache 2.0, gives the layout). Read in place from [buffer] (a mapped asset or file), nothing copied; pure Kotlin, safe for several threads (every read is absolute).
 *
 * The words are a Patricia trie of PtNode arrays: each node holds one or more characters, a frequency when a word ends there, the address of its children's array and the word's pairs (the words likely to follow it). Every address is checked, so a damaged file throws [DictionaryFormatException] rather than reading elsewhere.
 */
class BinaryDictionary private constructor(private val buffer: ByteBuffer, val attributes: Map<String, String>, private val root: Int, private val codePoints: IntArray?) {
    /** The dictionary's language as its header says ("pl", "en_US"). */
    val locale: String? get() = attributes[LOCALE]

    /** Its name as its header says ("Polski"). */
    val description: String? get() = attributes[DESCRIPTION]

    /** A node of the trie: where it starts and ends in the file, its characters, its word's frequency (-1 where no word ends) and flags, its children's array (-1 where none) and where its shortcuts and pairs start (-1 where none). */
    class Node(
        val position: Int,
        val codePoints: IntArray,
        val frequency: Int,
        val flags: Int,
        val children: Int,
        val shortcuts: Int,
        val pairs: Int,
        val end: Int,
    ) {
        val isWord: Boolean get() = frequency >= 0

        val possiblyOffensive: Boolean get() = flags and FLAG_POSSIBLY_OFFENSIVE != 0

        val notAWord: Boolean get() = flags and FLAG_NOT_A_WORD != 0
    }

    /** The trie's top array. */
    val rootArray: Int get() = root

    /** The nodes of the array at [array], in their order (by first character). */
    fun nodes(array: Int): List<Node> {
        var position = array
        val count = readCount(position).also { position += countSize(it) }
        val nodes = ArrayList<Node>(count)
        repeat(count) {
            val node = readNode(position)
            nodes += node
            position = node.end
        }
        return nodes
    }

    /** [text] as a word of the dictionary, exactly as spelled (capitals and diacritics included); null when it isn't one. */
    fun word(text: String): DictionaryWord? {
        val node = find(text) ?: return null
        return if (node.isWord) wordOf(text, node) else null
    }

    /** The words that begin with [prefix] (as spelled), the most frequent first, at most [limit]. */
    fun completions(prefix: String, limit: Int): List<DictionaryWord> {
        if (limit <= 0) return emptyList()
        val target = prefix.codePoints().toArray()
        val best = PriorityQueue<DictionaryWord>(compareBy { it.frequency })
        val visited = HashSet<Int>()
        // The node where the prefix ends (possibly in its middle) and the word up to that node's end
        var array = root
        var matched = 0
        var depth = 1
        val word = StringBuilder()
        while (matched < target.size) {
            val node = nodes(array).firstOrNull { it.codePoints[0] == target[matched] } ?: return emptyList()
            for (codePoint in node.codePoints) {
                if (matched < target.size && codePoint != target[matched]) return emptyList()
                word.appendCodePoint(codePoint)
                matched++
            }
            if (matched >= target.size) {
                collect(node, word.toString(), best, limit, depth, visited)
                return best.sortedByDescending { it.frequency }
            }
            if (node.children < 0) return emptyList()
            array = node.children
            depth++
        }
        // An empty prefix: every word
        for (node in nodes(root)) collect(node, String(node.codePoints, 0, node.codePoints.size), best, limit, 1, visited)
        return best.sortedByDescending { it.frequency }
    }

    /**
     * The words equal to [text] once both are folded by [fold] (a character to its search form: lower case and without diacritics finds "żółw" from "zolw" and "Warszawa" from "warszawa"), the most frequent first. The trie is pruned as it goes, so only the branches that still match are read.
     */
    fun matching(text: String, fold: (Int) -> Int): List<DictionaryWord> {
        val target = text.codePoints().map(fold).toArray()
        val found = ArrayList<DictionaryWord>()
        val visited = HashSet<Long>()
        fun visit(array: Int, matched: Int, word: String) {
            if (!visited.add((array.toLong() shl 32) or matched.toLong())) throw DictionaryFormatException("Array $array reached twice")
            for (node in nodes(array)) {
                var at = matched
                var fits = true
                for (codePoint in node.codePoints) {
                    if (at >= target.size || fold(codePoint) != target[at]) {
                        fits = false
                        break
                    }
                    at++
                }
                if (!fits) continue
                val spelled = word + String(node.codePoints, 0, node.codePoints.size)
                if (at == target.size) {
                    if (node.isWord) found += wordOf(spelled, node)
                } else if (node.children >= 0) {
                    visit(node.children, at, spelled)
                }
            }
        }
        if (target.isNotEmpty()) visit(root, 0, "")
        return found.sortedByDescending { it.frequency }
    }

    /**
     * The words likely to follow [text] (its pairs), at most [limit], in the file's order: the bundled dictionaries keep a word's pairs the most frequent first (`dictionaries/pairs.py`), so the first ones are the likeliest next words (owner, 7 Dec 2026: ordered by the pairs' scores, rare set phrases led). Their frequency is the pair's, as the file approximates it. Only the first [limit] are read: a word's list can be long (Polish "i": 41,447).
     */
    fun nextWords(text: String, limit: Int = Int.MAX_VALUE, accept: (DictionaryWord) -> Boolean = { true }): List<DictionaryWord> {
        val node = find(text)?.takeIf { it.isWord && it.pairs >= 0 } ?: return emptyList()
        val next = ArrayList<DictionaryWord>()
        // A file that doesn't say its pairs are sorted (one added by the user: AOSP's, HeliBoard's): all of them read and sorted by their frequency (review)
        val sorted = attributes[PAIRS_SORTED] == "1"
        forEachPair(node) { target, steps ->
            wordAt(target)?.let { (spelled, targetNode) ->
                val found = wordOf(spelled, targetNode).copy(frequency = pairFrequency(targetNode.frequency, steps))
                if (accept(found)) next += found
            }
            !sorted || next.size < limit
        }
        return if (sorted) next else next.sortedByDescending { it.frequency }.take(limit)
    }

    /** [first]'s pairs as their second words' places in the file with their frequency steps, to look many second words up in ([pairFrequency]); empty where it has none. Read once for a word before the cursor: its list can be long. */
    fun pairsOf(first: String): Map<Int, Int> {
        val node = find(first)?.takeIf { it.isWord && it.pairs >= 0 } ?: return emptyMap()
        val pairs = HashMap<Int, Int>()
        forEachPair(node) { address, steps ->
            pairs[address] = steps
            true
        }
        return pairs
    }

    /** [second]'s frequency in [pairs] ([pairsOf] a first word: their pair's, as the file approximates it); null where the first word has no pair to it. Matched by the second word's place in the file, no word read for each pair. */
    fun pairFrequency(pairs: Map<Int, Int>, second: String): Int? {
        if (pairs.isEmpty()) return null
        val target = find(second)?.takeIf { it.isWord } ?: return null
        return pairs[target.position]?.let { pairFrequency(target.frequency, it) }
    }

    /** Each pair of [node]: its second word's address and its frequency steps, while [visit] says go on. */
    private inline fun forEachPair(node: Node, visit: (Int, Int) -> Boolean) {
        var position = node.pairs
        var guard = MAX_PAIRS
        while (guard-- > 0) {
            val flags = u8(position)
            position += 1
            val size = (flags and MASK_PAIR_ADDRESS) shr 4
            if (size == 0) throw DictionaryFormatException("Pair without an address at $position")
            val offset = uint(position, size)
            val target = if (flags and FLAG_PAIR_NEGATIVE != 0) position - offset else position + offset
            position += size
            if (!visit(target, flags and MASK_PAIR_FREQUENCY)) return
            if (flags and FLAG_HAS_NEXT == 0) return
        }
        throw DictionaryFormatException("Pairs without an end at ${node.pairs}")
    }

    /**
     * The words [text] is always corrected to: its whitelisted shortcuts (LatinIME's probability 15; AOSP's English list has 99, "ill" to "I'll", "im" to "I'm"). Shortcuts of a lower probability are left out.
     */
    fun corrections(text: String): List<String> {
        val node = find(text)?.takeIf { it.isWord && it.shortcuts >= 0 } ?: return emptyList()
        val found = ArrayList<String>()
        var position = node.shortcuts + SHORTCUT_SIZE_FIELD
        var guard = MAX_PAIRS
        while (guard-- > 0) {
            val flags = u8(position)
            position += 1
            val target = StringBuilder()
            while (true) {
                val codePoint = char(position, table = false)
                position += charSize(position)
                if (codePoint < 0) break
                target.appendCodePoint(codePoint)
                if (target.length > MAX_WORD_LENGTH * 2) throw DictionaryFormatException("Shortcut without an end at $position")
            }
            if (flags and MASK_PAIR_FREQUENCY == WHITELIST) found += target.toString()
            if (flags and FLAG_HAS_NEXT == 0) break
        }
        return found
    }

    /** Every word, in the trie's order (by characters), to [action]. */
    fun forEachWord(action: (DictionaryWord) -> Unit) {
        val visited = HashSet<Int>()
        fun visit(array: Int, word: String, depth: Int) {
            if (depth > MAX_WORD_LENGTH) throw DictionaryFormatException("Words deeper than $MAX_WORD_LENGTH")
            // A trie reaches each array once: two nodes sharing children is a damaged (or crafted) file, whose walk could take forever (review)
            if (!visited.add(array)) throw DictionaryFormatException("Array $array reached twice")
            for (node in nodes(array)) {
                val spelled = word + String(node.codePoints, 0, node.codePoints.size)
                if (node.isWord) action(wordOf(spelled, node))
                if (node.children >= 0) visit(node.children, spelled, depth + 1)
            }
        }
        visit(root, "", 0)
    }

    /** The node where [text] ends exactly, a word or not; null when no word goes through it. */
    private fun find(text: String): Node? {
        val target = text.codePoints().toArray()
        if (target.isEmpty()) return null
        var array = root
        var matched = 0
        while (true) {
            val node = nodes(array).firstOrNull { it.codePoints[0] == target[matched] } ?: return null
            for (codePoint in node.codePoints) {
                if (matched >= target.size || codePoint != target[matched]) return null
                matched++
            }
            if (matched == target.size) return node
            if (node.children < 0) return null
            array = node.children
        }
    }

    /**
     * The word whose node starts at [position], with that node, LatinIME's way: an array's own nodes come before all of their descendants, and a node's descendants lie between its children's array and the next node's, so the search descends the node with the last children before the position.
     */
    private fun wordAt(position: Int): Pair<String, Node>? {
        val word = StringBuilder()
        var array = root
        repeat(MAX_WORD_LENGTH) {
            var candidate: Node? = null
            for (node in nodes(array)) {
                if (node.position == position) {
                    for (codePoint in node.codePoints) word.appendCodePoint(codePoint)
                    return if (node.isWord) word.toString() to node else null
                }
                if (node.children in 0..position) candidate = node
            }
            val descend = candidate ?: return null
            for (codePoint in descend.codePoints) word.appendCodePoint(codePoint)
            array = descend.children
        }
        return null
    }

    /** [node]'s words into [best]; [depth] counts nodes from the root, [visited] the arrays read (each once in a trie). */
    private fun collect(node: Node, spelled: String, best: PriorityQueue<DictionaryWord>, limit: Int, depth: Int, visited: HashSet<Int>) {
        if (depth > MAX_WORD_LENGTH) throw DictionaryFormatException("Words deeper than $MAX_WORD_LENGTH")
        if (node.isWord) {
            best += wordOf(spelled, node)
            if (best.size > limit) best.poll()
        }
        if (node.children >= 0) {
            if (!visited.add(node.children)) throw DictionaryFormatException("Array ${node.children} reached twice")
            for (child in nodes(node.children)) collect(child, spelled + String(child.codePoints, 0, child.codePoints.size), best, limit, depth + 1, visited)
        }
    }

    private fun wordOf(spelled: String, node: Node) = DictionaryWord(spelled, node.frequency, node.possiblyOffensive, node.notAWord)

    private fun readNode(start: Int): Node {
        var position = start
        val flags = u8(position)
        position += 1
        val chars: IntArray
        if (flags and FLAG_MULTIPLE_CHARS != 0) {
            val list = ArrayList<Int>()
            while (true) {
                val codePoint = char(position)
                position += charSize(position)
                if (codePoint < 0) break
                list += codePoint
                if (list.size > MAX_WORD_LENGTH) throw DictionaryFormatException("Characters without an end at $start")
            }
            if (list.isEmpty()) throw DictionaryFormatException("A node without characters at $start")
            chars = list.toIntArray()
        } else {
            val codePoint = char(position)
            if (codePoint < 0) throw DictionaryFormatException("A node without characters at $start")
            position += charSize(position)
            chars = intArrayOf(codePoint)
        }
        val terminal = flags and FLAG_TERMINAL != 0
        val frequency = if (terminal) u8(position).also { position += 1 } else -1
        val childrenSize = when (flags and MASK_CHILDREN_ADDRESS) {
            CHILDREN_ONE_BYTE -> 1
            CHILDREN_TWO_BYTES -> 2
            CHILDREN_THREE_BYTES -> 3
            else -> 0
        }
        val children = if (childrenSize > 0) {
            val field = position
            (field + uint(field, childrenSize)).also { position += childrenSize; check(it, start) }
        } else -1
        var shortcuts = -1
        if (terminal && flags and FLAG_HAS_SHORTCUTS != 0) {
            // The size counts its own two bytes
            shortcuts = position
            val size = uint(position, SHORTCUT_SIZE_FIELD)
            if (size < SHORTCUT_SIZE_FIELD + 2) throw DictionaryFormatException("Shortcut list of $size bytes at $position")
            position += size
        }
        var pairs = -1
        if (terminal && flags and FLAG_HAS_PAIRS != 0) {
            pairs = position
            // A long list's end, once found, is kept: a frequent word's node is read in nearly every search, its pairs skipped one by one each time (Polish "i": 41,447)
            val known = pairEnds[pairs]
            if (known != null) {
                position = known
            } else {
                var guard = MAX_PAIRS
                var count = 0
                while (true) {
                    if (guard-- <= 0) throw DictionaryFormatException("Pairs without an end at $pairs")
                    val pairFlags = u8(position)
                    position += 1 + ((pairFlags and MASK_PAIR_ADDRESS) shr 4)
                    count++
                    if (pairFlags and FLAG_HAS_NEXT == 0) break
                }
                if (count >= LONG_PAIR_LIST) pairEnds[pairs] = position
            }
        }
        check(position, start)
        return Node(start, chars, frequency, flags, children, shortcuts, pairs, position)
    }

    /** The ends of long pair lists already skipped, by their start (read by the suggestions' thread and the main one). */
    private val pairEnds = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    private fun readCount(position: Int): Int {
        val first = u8(position)
        return if (first and 0x80 != 0) ((first and 0x7F) shl 8) or u8(position + 1) else first
    }

    private fun countSize(count: Int) = if (count > 0x7F) 2 else 1

    /** A character at [position]: one byte from 0x20 (through the code point table where the file has one and [table] allows it: not for shortcuts, as LatinIME), three below it; -1 for the terminator. */
    private fun char(position: Int, table: Boolean = true): Int {
        val first = u8(position)
        return when {
            first == CHARACTERS_TERMINATOR -> -1
            first < MIN_ONE_BYTE_CHARACTER -> uint(position, 3).also { if (!Character.isValidCodePoint(it)) throw DictionaryFormatException("Character $it at $position") }
            table && codePoints != null -> codePoints.getOrNull(first - MIN_ONE_BYTE_CHARACTER) ?: throw DictionaryFormatException("Character $first outside the table")
            else -> first
        }
    }

    private fun charSize(position: Int): Int {
        val first = u8(position)
        return if (first < MIN_ONE_BYTE_CHARACTER && first != CHARACTERS_TERMINATOR) 3 else 1
    }

    private fun u8(position: Int): Int {
        if (position < 0 || position >= buffer.limit()) throw DictionaryFormatException("Address $position outside the file")
        return buffer.get(position).toInt() and 0xFF
    }

    private fun uint(position: Int, size: Int): Int {
        var value = 0
        for (i in 0 until size) value = (value shl 8) or u8(position + i)
        return value
    }

    private fun check(position: Int, at: Int) {
        if (position < 0 || position > buffer.limit()) throw DictionaryFormatException("Address $position outside the file (at $at)")
    }

    companion object {
        const val LOCALE = "locale"

        /** A header attribute of the bundled dictionaries (`pairs.py combine`): each word's pairs are the most frequent first. */
        const val PAIRS_SORTED = "pairs_sorted"
        const val DESCRIPTION = "description"
        private const val CODE_POINT_TABLE = "codePointTable"

        internal const val MAGIC = 0x9BC13AFE.toInt()
        const val VERSION = 202

        private const val MASK_CHILDREN_ADDRESS = 0xC0
        private const val CHILDREN_ONE_BYTE = 0x40
        private const val CHILDREN_TWO_BYTES = 0x80
        private const val CHILDREN_THREE_BYTES = 0xC0
        private const val FLAG_MULTIPLE_CHARS = 0x20
        private const val FLAG_TERMINAL = 0x10
        private const val FLAG_HAS_SHORTCUTS = 0x08
        private const val FLAG_HAS_PAIRS = 0x04
        private const val FLAG_NOT_A_WORD = 0x02
        private const val FLAG_POSSIBLY_OFFENSIVE = 0x01

        private const val FLAG_HAS_NEXT = 0x80
        private const val FLAG_PAIR_NEGATIVE = 0x40
        private const val MASK_PAIR_ADDRESS = 0x30
        private const val MASK_PAIR_FREQUENCY = 0x0F
        private const val SHORTCUT_SIZE_FIELD = 2
        private const val WHITELIST = 15

        private const val CHARACTERS_TERMINATOR = 0x1F
        private const val MIN_ONE_BYTE_CHARACTER = 0x20
        private const val MAX_FREQUENCY = 255
        private const val MAX_PAIR_STEPS = 15

        /** LatinIME's own limit of a word's length. */
        const val MAX_WORD_LENGTH = 48

        /** At most this many pairs a word: a guard against a damaged list without its end (the file's bounds are checked too), far above LatinIME's 10,000 – the bundled Polish "i" has 41,447 (owner, 7 Dec 2026: no limit on the pairs at first). */
        private const val MAX_PAIRS = 200_000

        /** A pair list this long has its end kept ([pairEnds]): a few thousand words of a dictionary at most. */
        private const val LONG_PAIR_LIST = 64

        /** A dictionary without words or attributes: a language without a dictionary searches its learned words alone through it (SPEC §3.12). */
        val EMPTY: BinaryDictionary by lazy {
            val bytes = ByteBuffer.allocate(13)
            bytes.putInt(0, MAGIC).putShort(4, VERSION.toShort()).putShort(6, 0).putInt(8, 12).put(12, 0)
            read(bytes)
        }

        /** Reads the header of the dictionary in [buffer]; the words are read when asked for. */
        fun read(buffer: ByteBuffer): BinaryDictionary {
            if (buffer.limit() < 12 || buffer.getInt(0) != MAGIC) throw DictionaryFormatException("Not a dictionary")
            val version = buffer.getShort(4).toInt() and 0xFFFF
            if (version != VERSION) throw DictionaryFormatException("Format version $version")
            val headerSize = buffer.getInt(8)
            if (headerSize < 12 || headerSize > buffer.limit()) throw DictionaryFormatException("Header of $headerSize bytes")
            val attributes = LinkedHashMap<String, String>()
            var position = 12
            while (position < headerSize) {
                val (key, afterKey) = headerString(buffer, position, headerSize)
                val (value, afterValue) = headerString(buffer, afterKey, headerSize)
                attributes[key] = value
                position = afterValue
            }
            val table = attributes[CODE_POINT_TABLE]?.codePoints()?.toArray()
            return BinaryDictionary(buffer, attributes, headerSize, table)
        }

        /** A header string: characters in the file's format without a table, up to the terminator. */
        private fun headerString(buffer: ByteBuffer, start: Int, end: Int): Pair<String, Int> {
            val text = StringBuilder()
            var position = start
            while (true) {
                if (position >= end) throw DictionaryFormatException("Header string without an end at $start")
                val first = buffer.get(position).toInt() and 0xFF
                when {
                    first == CHARACTERS_TERMINATOR -> return text.toString() to position + 1
                    first < MIN_ONE_BYTE_CHARACTER -> {
                        if (position + 3 > end) throw DictionaryFormatException("Header character cut at $position")
                        val codePoint = ((first shl 16) or ((buffer.get(position + 1).toInt() and 0xFF) shl 8) or (buffer.get(position + 2).toInt() and 0xFF))
                        if (!Character.isValidCodePoint(codePoint)) throw DictionaryFormatException("Header character $codePoint")
                        text.appendCodePoint(codePoint)
                        position += 3
                    }
                    else -> {
                        text.appendCodePoint(first)
                        position += 1
                    }
                }
            }
        }

        /** A pair's frequency from its second word's own and the steps above it the file keeps (LatinIME's discretization: 16.5 steps up to 255, the middle of the step). */
        internal fun pairFrequency(unigram: Int, steps: Int): Int {
            val step = (MAX_FREQUENCY - unigram) / (1.5f + MAX_PAIR_STEPS)
            return (unigram + step * (steps.coerceIn(0, MAX_PAIR_STEPS) + 1)).toInt().coerceIn(0, MAX_FREQUENCY)
        }
    }
}
