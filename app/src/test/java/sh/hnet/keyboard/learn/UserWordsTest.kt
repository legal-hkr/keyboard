package sh.hnet.keyboard.learn

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.suggest.SuggestFixtures
import sh.hnet.keyboard.suggest.SuggestOptions
import sh.hnet.keyboard.suggest.Suggester
import sh.hnet.keyboard.suggest.Suggestion

/** Learning (SPEC §6.4, owner's choices of 6 Dec 2026) and the learned words in the suggestions. */
class UserWordsTest {
    @Test
    fun `a word is learned on its second kept use, or at once`() {
        val words = UserWords()
        assertFalse(words.use("zolwik", "pl", 1))
        assertFalse(words.isLearned("zolwik", "pl"))
        assertTrue(words.use("zolwik", "pl", 2))
        assertTrue(words.isLearned("Zolwik", "pl"))
        // Another language's is another word
        assertFalse(words.isLearned("zolwik", "en"))
        words.learn("Kasiulka", "pl", 3)
        assertTrue(words.isLearned("kasiulka", "pl"))
        assertEquals(setOf("zolwik", "Kasiulka"), words.learned("pl").map { it.word }.toSet())
    }

    @Test
    fun `a removed word is forgotten, and learned again from scratch`() {
        val words = UserWords()
        words.learn("zolwik", "pl", 1)
        assertTrue(words.remove("zolwik", "pl"))
        assertFalse(words.isLearned("zolwik", "pl"))
        assertFalse(words.use("zolwik", "pl", 2))
        assertFalse(words.remove("nothing", "pl"))
    }

    @Test
    fun `a word added by hand is learned and marked, one removed comes back with Undo, all can be forgotten`() {
        val words = UserWords()
        words.add("Kasiulka", "pl", 1)
        val added = words.learned("pl").single()
        assertTrue(added.manual)
        // Typing it keeps the mark (review); adding it sets its capitals
        words.use("kasiulka", "pl", 2)
        assertTrue(words.learned("pl").single().manual)
        words.add("KasiulkA", "pl", 3)
        assertEquals("KasiulkA", words.learned("pl").single().word)
        words.add("Kasiulka", "pl", 1)
        val added2 = words.learned("pl").single()
        words.remove("Kasiulka", "pl")
        assertFalse(words.isLearned("Kasiulka", "pl"))
        words.restore(added2)
        assertEquals(added2, words.learned("pl").single())
        words.learn("zolwik", "en", 2)
        words.clear()
        assertTrue(words.all().isEmpty())
        val pairs = UserPairs()
        repeat(2) { pairs.record("a", "b", "pl", it.toLong()) }
        pairs.clear()
        assertTrue(pairs.next("a", listOf("pl"), 3).isEmpty())
    }

    @Test
    fun `an edited word keeps its uses and mark, and its pairs follow it`() {
        val words = UserWords()
        repeat(5) { words.use("zolwik", "pl", it.toLong()) }
        words.add("Kasia", "pl", 6)
        words.edit(words.learned("pl").first { it.word == "zolwik" }, "żółwik", "en", 7)
        val edited = words.learned("en").single()
        assertEquals("żółwik", edited.word)
        assertEquals(5, edited.uses)
        assertFalse(edited.manual)
        // Into a word already there: joined, the mark kept
        words.use("kasia", "en", 8)
        words.edit(words.learned("pl").single(), "Kasia", "en", 9)
        val joined = words.learned("en").first { it.word == "Kasia" }
        assertTrue(joined.manual)
        assertEquals(1, words.all().count { it.word.lowercase() == "kasia" })
        val pairs = UserPairs()
        repeat(2) { pairs.record("mój", "zolwik", "pl", it.toLong()) }
        repeat(2) { pairs.record("zolwik", "śpi", "pl", it.toLong()) }
        pairs.rename("zolwik", "żółwik", "pl")
        assertEquals(listOf("żółwik"), pairs.next("mój", listOf("pl"), 3))
        assertEquals(listOf("śpi"), pairs.next("Żółwik", listOf("pl"), 3))
        assertTrue(pairs.next("zolwik", listOf("pl"), 3).isEmpty())
        // Undo doesn't overwrite a word edited into the removed one's place
        val kasia = words.learned("en").first { it.word == "Kasia" }
        words.remove("Kasia", "en")
        words.add("Kasia", "en", 10)
        words.restore(kasia)
        assertEquals(10, words.learned("en").first { it.word == "Kasia" }.lastUsed)
    }

    @Test
    fun `words seen once are kept within a limit, the least recently used going first`() {
        val words = UserWords()
        repeat(UserWords.MAX_SEEN + 10) { words.use("w$it", "pl", it.toLong()) }
        assertEquals(UserWords.MAX_SEEN, words.all().size)
        assertNull(words.all().firstOrNull { it.word == "w0" })
        assertTrue(words.all().any { it.word == "w${UserWords.MAX_SEEN + 9}" })
    }

    @Test
    fun `saved and read again, the words are the same`() {
        val words = UserWords()
        words.learn("zolwik", "pl", 1)
        words.use("kotek2", "pl", 2)
        val copy = UserWords().apply { replace(words.all()) }
        assertEquals(words.all().toSet(), copy.all().toSet())
    }

    @Test
    fun `learned words are offered, kept as typed and removable from the strip`() {
        val words = UserWords()
        val polish = Suggester(listOf(SuggestFixtures.polish), Locale.forLanguageTag("pl"), words)
        // Not learned: corrected away
        assertTrue(polish.suggest("zolwikk").correction != null || !polish.isWord("zolwikk"))
        words.learn("zolwikk", "pl", 1)
        polish.suggest("zolwikk").let {
            assertNull(it.correction)
            assertEquals(Suggestion("zolwikk", Suggestion.Kind.TYPED, learned = true), it.middle)
        }
        // Offered for its typos and completions
        assertTrue(polish.suggest("zolwik").let { listOfNotNull(it.left, it.middle, it.right) }.any { it.word == "zolwikk" && it.learned })
        // Not in a field that asks for no learning
        assertFalse(polish.suggest("zolwik", options = SuggestOptions(learned = false)).let { listOfNotNull(it.left, it.middle, it.right) }.any { it.word == "zolwikk" })
        // A dictionary's word learned too isn't removable from the strip
        words.learn("kot", "pl", 2)
        assertFalse(polish.suggest("kot").middle!!.learned)
    }
}
