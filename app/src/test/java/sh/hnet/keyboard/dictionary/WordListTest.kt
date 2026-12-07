package sh.hnet.keyboard.dictionary

import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordListTest {
    private fun words(text: String) = (WordList.parse(text.toByteArray()) as WordList.Parsed.Words).words

    @Test
    fun `frequencies on the dictionaries' scale stay, counts are brought onto it in their order`() {
        assertEquals(mapOf("der" to 216, "und" to 213, "Straße" to 90), words("der\t216\nund\t213\n# a comment\n\nStraße 90\n"))
        val counts = words("der\t1000000\nund\t500000\nselten\t3\n")
        assertEquals(220, counts["der"])
        assertEquals(202, counts["und"])
        assertTrue(counts.getValue("selten") in 1..40)
    }

    @Test
    fun `a list without frequencies gives every word one, a word without one in a list with them the lowest (owner, 6 Dec 2026)`() {
        assertEquals(mapOf("eins" to 128, "zwei" to 128), words("eins\nzwei\n"))
        assertEquals(mapOf("eins" to 200, "zwei" to 50, "drei" to 50), words("eins\t200\nzwei\t50\ndrei\n"))
    }

    @Test
    fun `AOSP's own lists and CSV exports are read as such, a few bad lines let go (review)`() {
        val combined = "dictionary=main:de,locale=de,description=Deutsch\n word=der,f=216,flags=,originalFreq=216\n  bigram=Tag,f=100\n word=Straße,f=90\n"
        assertEquals(mapOf("der" to 216, "Straße" to 90), words(combined))
        assertEquals(mapOf("der" to 216, "und" to 213), words("der,216\nund;213\n"))
        assertEquals(setOf("eins", "zwei"), words("eins\nNew York\nzwei\n").keys)
        assertTrue(WordList.parse("word=der,f=216\n".toByteArray()) is WordList.Parsed.NotList)
    }

    @Test
    fun `AOSP's flags come through to the dictionary, an empty CSV row is a bad line (review)`() {
        val combined = "dictionary=main:xx,locale=xx\n word=good,f=200,flags=\n word=badword,f=100,possibly_offensive=true\n word=alot,f=80,not_a_word=true\n"
        val parsed = WordList.parse(combined.toByteArray()) as WordList.Parsed.Words
        val read = BinaryDictionary.read(ByteBuffer.wrap(DictionaryWriter.write(parsed.words, mapOf(BinaryDictionary.LOCALE to "xx"), parsed.flags)))
        assertTrue(read.word("badword")!!.possiblyOffensive)
        assertTrue(read.word("good")!!.let { !it.possiblyOffensive && !it.notAWord })
        assertTrue(read.word("alot")!!.notAWord)
        assertEquals(setOf("der", "und"), words("der,216\n,\nund;213\n").keys)
    }

    @Test
    fun `Latin Extended Additional folds as the rest of Latin (review)`() {
        assertEquals("e", Folding.fold("ế"))
        assertEquals("o", Folding.fold("ộ"))
    }

    @Test
    fun `binary data, a sentence per line or no words at all is no word list`() {
        assertTrue(WordList.parse(byteArrayOf(0x9B.toByte(), 0xC1.toByte(), 0x3A, 0xFE.toByte(), 0, 1)) is WordList.Parsed.NotList)
        assertTrue(WordList.parse("Das ist ein Satz\nnoch ein Satz\n".toByteArray()) is WordList.Parsed.NotList)
        assertTrue(WordList.parse("# nothing\n\n".toByteArray()) is WordList.Parsed.NotList)
        assertTrue(WordList.parse(Random(1).nextBytes(4096)) is WordList.Parsed.NotList)
    }

    @Test
    fun `a written dictionary reads back word for word, with its frequencies and header`() {
        val random = Random(7)
        val alphabet = "abcdefghijklmnopqrstuvwxyzäöüßąęłżźćńóśАБВ€"
        val written = HashMap<String, Int>()
        // Enough words for arrays of more than 127 nodes and children two and three bytes away
        repeat(40_000) { written[(1..random.nextInt(1, 14)).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")] = random.nextInt(0, 256) }
        written["Straße"] = 120
        val bytes = DictionaryWriter.write(written, mapOf(BinaryDictionary.LOCALE to "de", "wordList" to written.size.toString()))
        val read = BinaryDictionary.read(ByteBuffer.wrap(bytes))
        assertEquals("de", read.attributes[BinaryDictionary.LOCALE])
        for ((word, frequency) in written) assertEquals(word, frequency, read.word(word)?.frequency)
        assertEquals(null, read.word("strasse"))
        assertEquals(null, AddedDictionaries.verify(read, "de"))
    }
}
