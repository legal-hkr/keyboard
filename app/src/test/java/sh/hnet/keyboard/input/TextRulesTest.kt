package sh.hnet.keyboard.input

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextRulesTest {
    private val sentences = Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 0)
    private val words = Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, 0)
    private val plain = Field.of(InputType.TYPE_CLASS_TEXT, 0)

    @Test
    fun `capitals at a sentence's start where the field asks for sentences`() {
        assertTrue(TextRules.capitalize("", sentences, true))
        assertTrue(TextRules.capitalize("Tak. ", sentences, true))
        assertTrue(TextRules.capitalize("Naprawdę?  ", sentences, true))
        assertTrue(TextRules.capitalize("Powiedział „tak.” ", sentences, true))
        assertTrue(TextRules.capitalize("Koniec\n", sentences, true))
        // An opening quote or bracket typed first (review)
        assertTrue(TextRules.capitalize("Hello. „", sentences, true))
        assertTrue(TextRules.capitalize("(", sentences, true))
        assertFalse(TextRules.capitalize("Hello (", Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 0), true))
        assertFalse(TextRules.capitalize("Tak, ", sentences, true))
        assertFalse(TextRules.capitalize("Tak.", sentences, true))
        assertFalse(TextRules.capitalize("Ta", sentences, true))
    }

    @Test
    fun `as Android does, no capitals where the field doesn't ask, nor with the setting off`() {
        assertFalse(TextRules.capitalize("", plain, true))
        assertFalse(TextRules.capitalize("", sentences, false))
        assertFalse(TextRules.capitalize("", Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, 0), true))
        assertFalse(TextRules.capitalize("", Field.of(InputType.TYPE_CLASS_NUMBER, 0), true))
    }

    @Test
    fun `words and characters`() {
        assertTrue(TextRules.capitalize("Jan ", words, true))
        assertFalse(TextRules.capitalize("Jan", words, true))
        assertTrue(TextRules.capitalize("ab", Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, 0), true))
    }

    @Test
    fun `double space after a word becomes a period`() {
        assertTrue(TextRules.doubleSpacePeriod("Idę ", plain))
        assertTrue(TextRules.doubleSpacePeriod("o 10 ", plain))
        assertTrue(TextRules.doubleSpacePeriod("(tak) ", plain))
        assertFalse(TextRules.doubleSpacePeriod("Idę. ", plain))
        assertFalse(TextRules.doubleSpacePeriod("Idę  ", plain))
        assertFalse(TextRules.doubleSpacePeriod(" ", plain))
        assertFalse(TextRules.doubleSpacePeriod("a ", Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, 0)))
    }

    @Test
    fun `Delete removes the last character as people see it`() {
        assertEquals(1, TextRules.lastGraphemeLength("ab"))
        assertEquals(0, TextRules.lastGraphemeLength(""))
        // An emoji with a skin tone, a family joined with ZWJ, a flag, e with a combining accent
        assertEquals("👍🏽".length, TextRules.lastGraphemeLength("ok 👍🏽"))
        assertEquals("👨‍👩‍👧".length, TextRules.lastGraphemeLength("👨‍👩‍👧"))
        assertEquals("🇵🇱".length, TextRules.lastGraphemeLength("x🇵🇱"))
        assertEquals(2, TextRules.lastGraphemeLength("café"))
    }

    @Test
    fun `deleting a word takes the spaces before the cursor and the word`() {
        assertEquals("pociągiem ".length, TextRules.lastWordLength("Jutro pociągiem "))
        assertEquals(3, TextRules.lastWordLength("Tak..."))
        // An apostrophe inside the word is part of it (review)
        assertEquals("don’t".length, TextRules.lastWordLength("I don’t"))
        assertEquals(0, TextRules.lastWordLength(""))
    }

    @Test
    fun `what continues the word being typed`() {
        assertTrue(TextRules.continuesWord("don", "’"))
        assertFalse(TextRules.continuesWord("", "'"))
        assertTrue(TextRules.continuesWord("a", "ż"))
        assertTrue(TextRules.continuesWord("a", "1"))
        assertFalse(TextRules.continuesWord("a", " "))
        assertFalse(TextRules.continuesWord("a", "."))
    }

    @Test
    fun `the trackpad steps over whole characters and stops at the text's ends`() {
        val text = "a\uD83D\uDC4D\uD83C\uDFFDb"
        assertEquals(1, TextRules.moveByGraphemes(text, 0, 1))
        assertEquals(5, TextRules.moveByGraphemes(text, 1, 1))
        assertEquals(6, TextRules.moveByGraphemes(text, 0, 10))
        assertEquals(0, TextRules.moveByGraphemes(text, 5, -3))
        // A place inside a pair is taken from the character's start
        assertEquals(5, TextRules.moveByGraphemes(text, 2, 1))
    }

    @Test
    fun `capitals are looked for only where the field can want them`() {
        assertTrue(TextRules.wantsCapitals(Field(capSentences = true), true))
        assertFalse(TextRules.wantsCapitals(Field(capSentences = true), false))
        assertFalse(TextRules.wantsCapitals(Field(), true))
        assertFalse(TextRules.wantsCapitals(Field(capSentences = true, password = true), true))
    }

    @Test
    fun `a variation selector isn't part of a word (review, the word after an emoji composed nothing)`() {
        assertFalse(TextRules.isWordChar('\uFE0F'))
        assertTrue(TextRules.isWordChar('\u0301'))
        assertEquals("", TextRules.lastWord("❤\uFE0F"))
    }
}
