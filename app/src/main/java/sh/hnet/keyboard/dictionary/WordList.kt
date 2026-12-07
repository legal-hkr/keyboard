package sh.hnet.keyboard.dictionary

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * A plain word list added as a dictionary (SPEC §3.12): UTF-8 text, a word a line, optionally its frequency after a tab, spaces, a comma or a semicolon (`word<TAB>frequency`); empty lines and lines starting with `#` skipped; AOSP's own `.combined` lists read as such. Frequencies on the dictionaries' scale (0 to 255) are taken as they are; larger ones (counts of uses) are brought onto it keeping their order and ratios (owner, 6 Dec 2026: glide typing will use them): the most frequent [TOP], [STEPS] less a halving. A list without frequencies gives every word [UNKNOWN]; a word without one in a list with them gets the list's lowest. Pure.
 */
object WordList {
    /** The most frequent word's frequency where a list's are counts: about the top of AOSP's lists ("der" 216, "the" 230). */
    private const val TOP = 220

    /** Frequency steps a halving of the count, as the dictionaries' scale has it (about 15 to 20). */
    private const val STEPS = 18

    /** Every word's frequency in a list without any: a common word's. */
    private const val UNKNOWN = 128

    /** At most this many words, far above a language's dictionary (AOSP's German has 205,888). */
    const val MAX_WORDS = 600_000

    /** Lines that aren't a word (and its frequency) a list may have before it isn't one: a binary file read as text has many. */
    private const val MAX_BAD_SHARE = 0.01

    /** …and at least this many in any list. */
    private const val MAX_BAD_LINES = 5.0

    sealed interface Parsed {
        /** The words with their frequencies on the dictionaries' scale, and the flags AOSP's lists give some ([DictionaryWriter.POSSIBLY_OFFENSIVE], [DictionaryWriter.NOT_A_WORD]). */
        data class Words(val words: Map<String, Int>, val flags: Map<String, Int> = emptyMap()) : Parsed

        data class NotList(val details: String) : Parsed
    }

    fun parse(bytes: ByteArray): Parsed {
        val text = try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            return Parsed.NotList("Not UTF-8 text")
        }
        val read = LinkedHashMap<String, Double?>()
        val flags = HashMap<String, Int>()
        var bad = 0
        var lines = 0
        val all = text.removePrefix("\uFEFF").lineSequence()
        // AOSP's own word lists (`.combined`, the bundled dictionaries' source): a "dictionary=…" header, then " word=der,f=216,…" lines (review: they were taken as words whole)
        val combined = all.firstOrNull { it.isNotBlank() }?.startsWith("dictionary=") == true
        for (raw in all) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (combined) {
                // The header and a word's own lines below it (pairs, shortcuts) aren't words
                if (!raw.startsWith(" ") || raw.startsWith("  ")) continue
                lines++
                val fields = line.split(',').mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
                val word = fields["word"]
                val frequency = fields["f"]?.toDoubleOrNull()
                if (word == null || frequency == null || frequency !in 0.0..255.0 || !isWord(word)) {
                    bad++
                } else {
                    read[word] = maxOf(read[word] ?: 0.0, frequency)
                    // Kept as AOSP marks them (review: possibly offensive words were offered, its misspellings taken as words)
                    var flag = 0
                    if (fields["possibly_offensive"] == "true") flag = flag or DictionaryWriter.POSSIBLY_OFFENSIVE
                    if (fields["not_a_word"] == "true") flag = flag or DictionaryWriter.NOT_A_WORD
                    if (flag != 0) flags[word] = flag
                }
                if (read.size > MAX_WORDS) return Parsed.NotList("More than $MAX_WORDS words")
                continue
            }
            lines++
            // A tab, spaces, a comma or a semicolon between the word and its frequency (a CSV export too)
            val fields = line.split('\t', ' ', ',', ';').filter { it.isNotEmpty() }
            // Separators alone (an empty CSV row): a bad line, not the whole list refused (review)
            if (fields.isEmpty()) {
                bad++
                continue
            }
            val word = fields[0]
            val frequency = fields.getOrNull(1)?.toDoubleOrNull()
            if (fields.size > 2 || (fields.size == 2 && (frequency == null || frequency < 0 || frequency.isNaN() || frequency.isInfinite())) || !isWord(word)) {
                bad++
                continue
            }
            val known = read[word]
            read[word] = if (known == null) frequency else maxOf(known, frequency ?: known)
            if (read.size > MAX_WORDS) return Parsed.NotList("More than $MAX_WORDS words")
        }
        if (read.isEmpty()) return Parsed.NotList("No words")
        // A few bad lines are let go in a short list made by hand (review: one phrase refused a list of fifty)
        if (bad > maxOf(lines * MAX_BAD_SHARE, MAX_BAD_LINES)) return Parsed.NotList("$bad of $lines lines aren't a word")
        return Parsed.Words(scaled(read), flags)
    }

    /** A word as the keyboard learns them: no whitespace or control characters, at most a dictionary's longest. */
    private fun isWord(word: String): Boolean = word.codePointCount(0, word.length) <= BinaryDictionary.MAX_WORD_LENGTH &&
        word.codePoints().noneMatch { Character.isWhitespace(it) || Character.isISOControl(it) || it == 0xFFFD || it == '='.code || Character.getType(it) == Character.UNASSIGNED.toInt() }

    private fun scaled(read: Map<String, Double?>): Map<String, Int> {
        val given = read.values.filterNotNull()
        if (given.isEmpty()) return read.mapValues { UNKNOWN }
        val onScale = given.all { it <= 255.0 && it == Math.floor(it) }
        val most = given.max()
        val scaled = read.mapValues { (_, value) ->
            value?.let {
                when {
                    onScale -> it.toInt()
                    it <= 0.0 -> 0
                    else -> (TOP + STEPS * ln(it / most) / ln(2.0)).roundToInt().coerceIn(1, 255)
                }
            }
        }
        val lowest = scaled.values.filterNotNull().min()
        return scaled.mapValues { it.value ?: lowest }
    }
}
