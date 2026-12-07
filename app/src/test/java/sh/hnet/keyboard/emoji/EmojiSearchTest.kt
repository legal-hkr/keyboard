package sh.hnet.keyboard.emoji

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiSearchTest {
    private val set by lazy { EmojiSet.parse(File("src/main/assets/emoji/emoji.txt").readText()) }
    private fun names(language: String) = EmojiNames.parse(File("src/main/assets/emoji/names_$language.txt").readText())
    private val polishEnglish by lazy { EmojiSearch(set, listOf(names("pl"), names("en"))) }

    @Test
    fun `serce and heart find the same, by the start of a word, without diacritics (SPEC 12-3)`() {
        val serce = polishEnglish.search("serce").map { it.text }
        val heart = polishEnglish.search("heart").map { it.text }
        assertTrue("❤️" in serce.take(10))
        assertTrue("❤️" in heart.take(10))
        assertEquals("🐢", polishEnglish.search("zolw").first().text)
        assertEquals("🐢", polishEnglish.search("TURT").first().text)
        // Every word of the query must match
        assertTrue(polishEnglish.search("flaga polska").map { it.text }.first() == "🇵🇱")
        assertTrue(polishEnglish.search("xyzzy").isEmpty())
        assertTrue(polishEnglish.search("  ").isEmpty())
    }

    @Test
    fun `only the languages asked for, at most 60 results`() {
        val german = EmojiSearch(set, listOf(names("de")))
        assertEquals("🐢", german.search("schildkr").first().text)
        assertTrue(german.search("zolw").isEmpty())
        assertTrue(polishEnglish.search("a").size <= EmojiSearch.MAX_RESULTS)
        val started = System.nanoTime()
        repeat(20) { polishEnglish.search("u") }
        println("ms per search: " + (System.nanoTime() - started) / 20 / 1e6)
    }
}
