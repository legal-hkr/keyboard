package sh.hnet.keyboard.input

import java.text.BreakIterator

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
        if (!setting || !field.text || field.url || field.email || field.password) return false
        if (field.capCharacters) return true
        if (!field.capWords && !field.capSentences) return false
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
    fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c.category == CharCategory.NON_SPACING_MARK

    private const val APOSTROPHES = "'’"

    /** Whether [text] typed now continues the composing [word] rather than ending it. */
    fun continuesWord(word: String, text: String): Boolean {
        if (text.isEmpty()) return false
        if (text.all { isWordChar(it) }) return true
        // An apostrophe inside a word stays in it; at its start it's punctuation
        return word.isNotEmpty() && text.length == 1 && text[0] in APOSTROPHES
    }
}
