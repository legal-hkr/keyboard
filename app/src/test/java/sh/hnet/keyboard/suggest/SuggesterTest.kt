package sh.hnet.keyboard.suggest

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.layout.Fixtures

/** The suggestions on the bundled dictionaries (SPEC §6.2–§6.7), with the examples the SPEC gives. */
class SuggesterTest {
    private val polish = SuggestFixtures.polishAlone
    private val english = SuggestFixtures.englishAlone

    private fun Suggestions.words() = listOfNotNull(left?.word, middle?.word, right?.word)

    @Test
    fun `the whitelist changes a real word only by an apostrophe or capitals, never a learned one or capitals typed (owner, 7 Dec 2026)`() {
        assertEquals("I'll", english.suggest("ill").correction)
        assertEquals("let's", english.suggest("lets").correction)
        // "hid" is a word, "his" more than an apostrophe away
        assertNull(english.suggest("hid").correction)
        assertNull(english.suggest("ID").correction)
        val words = sh.hnet.keyboard.learn.UserWords()
        words.learn("ill", "en", 1)
        val learning = Suggester(listOf(SuggestFixtures.english), java.util.Locale.US, words)
        assertNull(learning.suggest("ill").correction)
    }

    @Test
    fun `a word with capitals inside keeps them at a sentence's start (review)`() {
        val typed = english.suggest("Iphone")
        val all = listOfNotNull(typed.left, typed.middle, typed.right).map { it.word }
        assertTrue(all.none { it == "IPhone" })
    }

    @Test
    fun `a language without a dictionary offers its learned words and corrects nothing (SPEC 3-12)`() {
        val words = sh.hnet.keyboard.learn.UserWords()
        words.learn("nicht", "de", 1)
        words.learn("nichts", "de", 2)
        val german = Suggester(listOf(Source("de", sh.hnet.keyboard.dictionary.BinaryDictionary.EMPTY, Proximity.of(sh.hnet.keyboard.layout.Fixtures.layout("qwertz_de")))), java.util.Locale.GERMAN, words)
        assertFalse(german.corrects)
        val typed = german.suggest("nichz")
        assertNull(typed.correction)
        assertTrue(listOfNotNull(typed.left, typed.middle, typed.right).any { it.word == "nicht" })
        assertNull(german.suggest("nicht").correction)
    }

    @Test
    fun `German's umlaut keys aren't where their bare letters are (review)`() {
        val german = Proximity.of(sh.hnet.keyboard.layout.Fixtures.layout("qwertz_de"))
        assertTrue(german.adjacent('u'.code, 'z'.code))
        assertFalse(german.adjacent('u'.code, 'a'.code))
        assertFalse(german.adjacent('o'.code, 'p'.code) && german.adjacent('o'.code, 'ä'.code))
        assertFalse(german.adjacent('a'.code, 'p'.code))
    }

    @Test
    fun `missing Polish letters are put in when unambiguous (SPEC 6-7)`() {
        for ((typed, fixed) in listOf("zolw" to "żółw", "sie" to "się", "moze" to "może", "ktory" to "który", "zrobilem" to "zrobiłem", "bylo" to "było", "samochud" to "samochód")) {
            val suggestions = polish.suggest(typed)
            assertEquals(typed, fixed, suggestions.correction)
            // Left the typed word, to keep it; the pill in the middle
            assertEquals(Suggestion(typed, Suggestion.Kind.TYPED), suggestions.left)
            assertEquals(Suggestion.Kind.CORRECTION, suggestions.middle?.kind)
        }
    }

    @Test
    fun `a word typed without its letters that is a word too, or ambiguous, is only suggested (SPEC 6-7)`() {
        // "sad" is a word: "sąd" only suggested
        polish.suggest("sad").let {
            assertNull(it.correction)
            assertEquals(Suggestion("sad", Suggestion.Kind.TYPED), it.middle)
            assertTrue("sąd" in it.words())
        }
        // "laka" is one too: "łąka" suggested
        polish.suggest("laka").let {
            assertNull(it.correction)
            assertEquals("łąka", it.left?.word)
        }
        // Two forms about as frequent: neither forced
        polish.suggest("dziekuje").let {
            assertNull(it.correction)
            assertTrue("dziękuję" in it.words() && "dziękuje" in it.words())
        }
    }

    @Test
    fun `capitals - a proper name gets its own, typed ones carry over (SPEC 6-7)`() {
        assertEquals("Warszawa", polish.suggest("warszawa").correction)
        // Typed with its capital: kept
        polish.suggest("Warszawa").let {
            assertNull(it.correction)
            assertEquals(Suggestion("Warszawa", Suggestion.Kind.TYPED), it.middle)
        }
        // A capital from Shift or the sentence's start is no reason to correct a word
        assertNull(polish.suggest("Kot").correction)
        assertEquals("Żółw", polish.suggest("Zolw").correction)
        assertEquals("ŻÓŁW", polish.suggest("ZOLW").correction)
        assertEquals("The", english.suggest("Teh").correction)
    }

    @Test
    fun `typos are corrected, the typed word kept in the left slot`() {
        for ((typed, fixed) in listOf("teh" to "the", "hte" to "the", "wierd" to "weird", "becuase" to "because", "recieve" to "receive", "definately" to "definitely", "goign" to "going", "keybaord" to "keyboard", "speling" to "spelling", "helo" to "hello", "jesy" to "jest", "prxyjaciel" to "przyjaciel")) {
            val suggester = if (typed in setOf("jesy", "prxyjaciel")) polish else english
            assertEquals(typed, fixed, suggester.suggest(typed).correction)
        }
    }

    @Test
    fun `the dictionary's whitelist always applies, even to a word`() {
        assertEquals("I'll", english.suggest("ill").correction)
        assertEquals("I'm", english.suggest("im").correction)
        assertEquals("don't", english.suggest("dont").correction)
    }

    @Test
    fun `two keys swapped are found even when they aren't neighbors (review)`() {
        assertEquals("to", english.suggest("ot").correction)
    }

    @Test
    fun `English's whitelist leaves Polish words alone in a pair, and a correction that changes nothing is none (review)`() {
        val both = SuggestFixtures.englishWithPolish
        val polishSentence = listOf("czy", "to", "jest")
        for (word in listOf("i", "im", "os", "itd")) assertNull(word, both.suggest(word, polishSentence).correction)
        // English alone: "I" typed is no correction to "I"
        english.suggest("I").let {
            assertNull(it.correction)
            assertEquals(Suggestion("I", Suggestion.Kind.TYPED), it.middle)
        }
        assertEquals("I", english.suggest("i").correction)
    }

    @Test
    fun `AOSP's not-a-word entries are never offered nor known (review)`() {
        assertFalse(english.isWord("alot"))
        assertTrue(english.suggest("acomo").words().none { it == "acomodate" })
    }

    @Test
    fun `possibly offensive words aren't offered for another word`() {
        assertTrue(english.suggest("rap").words().none { it == "rape" })
    }

    @Test
    fun `a word is kept, with others beside it`() {
        english.suggest("the").let {
            assertNull(it.correction)
            assertEquals(Suggestion("the", Suggestion.Kind.TYPED), it.middle)
            assertTrue(it.left != null && it.right != null)
            assertFalse(it.words().count { word -> word == "the" } > 1)
        }
        assertNull(polish.suggest("kot").correction)
        assertNull(polish.suggest("w").correction)
    }

    @Test
    fun `a word still being typed isn't corrected to another, its completions are offered`() {
        polish.suggest("dzięk").let {
            assertNull(it.correction)
            assertEquals("dzięki", it.left?.word)
        }
        // Nothing near a long string of nonsense: the typed word alone
        polish.suggest("wczprajsze").let {
            assertNull(it.correction)
            assertNull(it.left)
        }
    }

    @Test
    fun `autocorrect off corrects nothing, suggestions stay`() {
        val off = SuggestOptions(autocorrect = false)
        assertNull(polish.suggest("zolw", options = off).correction)
        assertNull(english.suggest("ill", options = off).correction)
        assertEquals("żółw", polish.suggest("zolw", options = off).left?.word)
    }

    @Test
    fun `a pair typed together leans 70-30 to the sentence's language (SPEC 6-6)`() {
        val both = SuggestFixtures.englishWithPolish
        // Words only one dictionary knows set the language; "to" (both) never does
        val polishSentence = listOf("czy", "to", "jest", "prawda")
        val englishSentence = listOf("is", "it", "really", "true")
        val toPolish = both.languageWeights(polishSentence)
        // 70:30 is about 24 steps at 20 a doubling (review: only the sign was checked)
        assertTrue(toPolish.getValue("pl") - toPolish.getValue("en") in 24..25)
        val toEnglish = both.languageWeights(englishSentence)
        assertTrue(toEnglish.getValue("en") > toEnglish.getValue("pl"))
        // Nothing tells: the keyboard's own language (English) leads
        val unknown = both.languageWeights(listOf("to", "a"))
        assertTrue(unknown.getValue("en") > unknown.getValue("pl"))
        // A Polish word is still corrected among Polish words
        assertEquals("jest", both.suggest("jesy", polishSentence).correction)
        // One dictionary: no weights
        assertEquals(mapOf("pl" to 0), polish.languageWeights(polishSentence))
    }

    @Test
    fun `neighboring keys come from the layout`() {
        val proximity = Proximity.of(Fixtures.layout("qwerty_pl"))
        assertTrue(proximity.adjacent('q'.code, 'w'.code))
        assertTrue(proximity.adjacent('a'.code, 'q'.code))
        assertTrue(proximity.adjacent('z'.code, 'a'.code))
        assertFalse(proximity.adjacent('q'.code, 'p'.code))
        assertFalse(proximity.adjacent('a'.code, 'a'.code))
    }

    @Test
    fun `an empty word or no dictionary suggests nothing`() {
        assertEquals(Suggestions.NONE, polish.suggest(""))
        assertEquals(Suggestions.NONE, Suggester(emptyList(), Locale.ROOT).suggest("kot"))
    }

    @Test
    fun `suggestions come fast enough to follow typing`() {
        val words = listOf("zolw", "przyjaciel", "dziękuję", "samochod", "w", "nie", "wczprajsze", "konstantynopolitańczykowianeczka", "a", "ab")
        // Warm up, then time
        words.forEach { polish.suggest(it) }
        val start = System.nanoTime()
        repeat(5) { words.forEach { polish.suggest(it) } }
        val each = (System.nanoTime() - start) / 1_000_000.0 / (5 * words.size)
        // Generous: a busy build machine is slower; the desktop takes a few milliseconds
        assertTrue("$each ms a word", each < 50)
    }
}
