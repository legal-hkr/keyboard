package sh.hnet.keyboard.suggest

import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.layout.Fixtures
import sh.hnet.keyboard.learn.UserPairs

/** The two-word model (owner, 7 Dec 2026): confusion sets decided by the word before, the user's pairs over the dictionary's, a margin, predictions from both. On a small dictionary with pairs (`src/test/resources/pairs_en.combined`, built by `dictionaries/build.py`). */
class ContextTest {
    private val dictionary = BinaryDictionary.read(ByteBuffer.wrap(File("src/test/resources/pairs_en.dict").readBytes()))
    private val source = Source("en", dictionary, Proximity.of(Fixtures.layout("qwerty_us")))
    private val pairs = UserPairs()
    private val english = Suggester(listOf(source), Locale.US, null, pairs)

    private fun Suggestions.words() = listOfNotNull(left?.word, middle?.word, right?.word)

    @Test
    fun `at a sentence's start the whitelist form, in a sentence the word before decides`() {
        assertEquals("let's", english.suggest("lets").correction)
        assertNull(english.suggest("lets", listOf("she"), context = "she").correction)
        assertEquals("let's", english.suggest("lets", listOf("so"), context = "so").correction)
    }

    @Test
    fun `without evidence the word stays and the other form waits in the strip`() {
        val typed = english.suggest("lets", listOf("ok"), context = "ok")
        assertNull(typed.correction)
        assertTrue("let's" in typed.words())
        // After a comma: no word right before, nothing decided
        assertNull(english.suggest("lets", listOf("ok"), context = null).correction)
    }

    @Test
    fun `the user's pairs outweigh the dictionary's`() {
        repeat(2) { pairs.record("so", "lets", "en", it.toLong()) }
        assertNull(english.suggest("lets", listOf("so"), context = "so").correction)
        repeat(3) { pairs.record("she", "let's", "en", it.toLong()) }
        assertEquals("let's", english.suggest("lets", listOf("she"), context = "she").correction)
    }

    @Test
    fun `the word after settles the one before, and the dictionary predicts the next`() {
        assertTrue(english.prefersBefore("lets", "let's", "go", null, learned = true))
        assertFalse(english.prefersBefore("lets", "let's", "me", null, learned = true))
        assertEquals("let's", english.otherForm("lets"))
        assertNull(english.otherForm("go"))
        assertEquals(listOf("let's"), english.nextWords("so", 3))
        assertEquals(listOf("go"), english.nextWords("let's", 3))
    }

    @Test
    fun `another dictionary's word is no confusion set afterwards (review)`() {
        // English's "i" → "I" leaves Polish "i" alone, after the next word too
        assertNull(SuggestFixtures.englishWithPolish.otherForm("i"))
    }

    @Test
    fun `a file that doesn't say its pairs are sorted is sorted when read (review)`() {
        val unsorted = BinaryDictionary.read(ByteBuffer.wrap(File("src/test/resources/pairs_unsorted.dict").readBytes()))
        assertEquals(listOf("go", "it"), unsorted.nextWords("so", 2).map { it.word })
        // Ours are read in their order
        assertEquals(listOf("let's"), dictionary.nextWords("so", 1).map { it.word })
    }
}
