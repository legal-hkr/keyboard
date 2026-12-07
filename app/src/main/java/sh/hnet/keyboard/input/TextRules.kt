package sh.hnet.keyboard.input

import java.text.BreakIterator
import kotlin.math.abs

/**
 * Rules over the text around the cursor, pure so they are tested without an editor: automatic capitals (SPEC §3.3), the double space's period (§3.9), what Delete removes (§3.10) and which characters belong to the word being typed.
 */
object TextRules {
    /** Sentence ends after which the next letter is a capital. */
    private const val SENTENCE_END = ".?!…"

    /** Opening marks a sentence may start with. */
    private const val OPENERS = "\"'„“‘‚«‹([{¿¡"

    /** Closing marks that may stand between a sentence's end and the space ("Tak.” Potem"). */
    private const val CLOSERS = "\"'”’»)]}"

    /**
     * Whether Shift goes to Once before the next letter. Only where the field asks for capitals (its `CAP_*` flags, as Android's own rules read them) and the setting is on; never in URL, e-mail or password fields. [before] is the text before the cursor (a few dozen characters are enough), null when the editor doesn't say.
     */
    fun capitalize(before: CharSequence?, field: Field, setting: Boolean): Boolean {
        if (!wantsCapitals(field, setting)) return false
        if (field.capCharacters) return true
        // Unknown text: the field's start is the likely case (a new, empty field)
        if (before == null) return true
        var i = before.length
        // Opening quotes and brackets just typed don't count, as in Android's own rules ("„Tak", "(Tak"; review)
        while (i > 0 && before[i - 1] in OPENERS) i--
        // The word just being typed doesn't get a capital in its middle
        if (i > 0 && !before[i - 1].isWhitespace()) return false
        while (i > 0 && before[i - 1].isWhitespace()) i--
        if (i == 0) return true
        if (field.capWords) return true
        // A paragraph's start
        if (before.substring(i, before.length).contains('\n')) return true
        while (i > 0 && before[i - 1] in CLOSERS) i--
        return i > 0 && before[i - 1] in SENTENCE_END
    }

    /** Whether automatic capitals can apply in [field] at all, before any text is read (asking the app for text costs a call to it). */
    fun wantsCapitals(field: Field, setting: Boolean): Boolean =
        setting && field.text && !field.url && !field.email && !field.password && (field.capCharacters || field.capWords || field.capSentences)

    /**
     * Whether a space typed now becomes ". " (SPEC §3.9): the character before the cursor is a space this keyboard just typed, after a word (a letter or digit, or a closing mark after one), and the field is plain text.
     */
    fun doubleSpacePeriod(before: CharSequence?, field: Field): Boolean {
        if (before == null || before.length < 2 || !field.text || field.url || field.email || field.password) return false
        if (before[before.length - 1] != ' ') return false
        var i = before.length - 2
        while (i >= 0 && before[i] in CLOSERS) i--
        return i >= 0 && before[i].isLetterOrDigit()
    }

    /** How many UTF-16 units Delete removes before the cursor: the last character as people see it (an emoji with its modifiers, a letter with its accents). */
    fun lastGraphemeLength(before: CharSequence): Int {
        if (before.isEmpty()) return 0
        val text = before.toString()
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(text)
        val end = iterator.last()
        val start = iterator.previous()
        return if (start == BreakIterator.DONE) end else end - start
    }

    /** How many UTF-16 units deleting a word removes: the spaces before the cursor, then the word (or the run of other characters) before them (SPEC §3.10). */
    fun lastWordLength(before: CharSequence): Int {
        var i = before.length
        while (i > 0 && before[i - 1].isWhitespace()) i--
        if (i > 0 && isWordChar(before[i - 1])) {
            // An apostrophe between letters is part of the word ("don’t"; review)
            while (i > 0 && (isWordChar(before[i - 1]) || (before[i - 1] in APOSTROPHES && i > 1 && isWordChar(before[i - 2])))) i--
        } else {
            while (i > 0 && !before[i - 1].isWhitespace() && !isWordChar(before[i - 1])) i--
        }
        return before.length - i
    }

    /** A letter, a digit or a combining mark: what words are made of (an apostrophe joins them inside a word, [continuesWord]). */
    /** A letter, digit or combining mark; not a variation selector (review: ❤️'s U+FE0F made the next word part of the emoji). */
    fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || (c.category == CharCategory.NON_SPACING_MARK && c !in '\uFE00'..'\uFE0F')

    private const val APOSTROPHES = "'’"

    /** The word that [before] ends with: word characters, an apostrophe only between two of them (`don't`); empty when it ends otherwise. */
    fun lastWord(before: String): String {
        var start = before.length
        while (start > 0) {
            val c = before[start - 1]
            when {
                isWordChar(c) -> start--
                c in APOSTROPHES && start >= 2 && start < before.length && isWordChar(before[start - 2]) -> start--
                else -> break
            }
        }
        return before.substring(start)
    }

    /** Whether [text] typed now continues the composing [word] rather than ending it. */
    fun continuesWord(word: String, text: String): Boolean {
        if (text.isEmpty()) return false
        if (text.all { isWordChar(it) }) return true
        // An apostrophe inside a word stays in it; at its start it's punctuation
        return word.isNotEmpty() && text.length == 1 && text[0] in APOSTROPHES
    }

    /** Where the cursor at [index] in [text] lands after [count] characters as people see them (negative: back), stopping at the text's ends; never inside an emoji or a letter with its accents (SPEC §9.2). */
    fun moveByGraphemes(text: CharSequence, index: Int, count: Int): Int {
        val string = text.toString()
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(string)
        var at = index.coerceIn(0, string.length)
        if (!iterator.isBoundary(at)) at = iterator.preceding(at).coerceAtLeast(0)
        repeat(abs(count)) {
            val next = if (count > 0) iterator.following(at) else iterator.preceding(at)
            if (next == BreakIterator.DONE) return at
            at = next
        }
        return at
    }
}
