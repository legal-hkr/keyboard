package sh.hnet.keyboard.dictionary

import java.io.File
import java.nio.ByteBuffer
import java.util.Random
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import sh.hnet.keyboard.layout.Fixtures

/** The bundled dictionaries as shipped (tests run in the app module's directory) and a sample with pairs, both from `dictionaries/build.py`. */
class BinaryDictionaryTest {
    private fun open(file: File) = BinaryDictionary.read(ByteBuffer.wrap(file.readBytes()))

    private val polish by lazy { open(File("src/main/assets/dictionaries/main_pl.dict")) }
    private val english by lazy { open(File("src/main/assets/dictionaries/main_en_US.dict")) }
    private val sample by lazy { open(File("src/test/resources/dictionaries/sample.dict")) }

    @Test
    fun `each shipped language names its dictionary, and the dictionary is of that language`() {
        val languages = Fixtures.store.index.languages
        assertEquals(setOf("pl", "en"), languages.filter { it.dictionary != null }.map { it.tag }.toSet())
        for (language in languages) {
            val file = language.dictionary ?: continue
            val dictionary = open(File("src/main/assets/dictionaries/$file"))
            assertEquals(language.tag, dictionary.locale!!.substringBefore("_"))
        }
    }

    @Test
    fun `the header names the language`() {
        assertEquals("pl", polish.locale)
        assertEquals("Polski", polish.description)
        assertEquals("en_US", english.locale)
    }

    @Test
    fun `every word of the source list is there with its frequency (dictionaries build py)`() {
        for ((dictionary, source) in listOf(polish to "pl_wordlist.combined.gz", english to "en_US_wordlist.combined.gz")) {
            val expected = HashMap<String, Int>()
            GZIPInputStream(File("../dictionaries/sources/$source").inputStream()).bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!line.startsWith(" word=")) continue
                    val fields = line.trim().split(",").associate { it.substringBefore("=") to it.substringAfter("=") }
                    expected[fields.getValue("word")] = fields.getValue("f").toInt().coerceIn(0, 255)
                }
            }
            val found = HashMap<String, Int>()
            dictionary.forEachWord { found[it.word] = it.frequency }
            assertEquals(expected, found)
        }
    }

    @Test
    fun `a word as spelled, or nothing`() {
        assertEquals(94, polish.word("żółw")?.frequency)
        assertEquals(129, polish.word("Warszawa")?.frequency)
        assertNull(polish.word("zolw"))
        assertNull(polish.word("warszawa"))
        // A prefix of words that isn't one itself
        assertNull(polish.word("żół"))
        assertEquals(222, english.word("the")?.frequency)
        assertNull(english.word(""))
    }

    @Test
    fun `without diacritics and capitals the words still match (SPEC 6-7)`() {
        assertEquals("żółw", polish.matching("zolw", Folding::fold).first().word)
        assertEquals("łąka", polish.matching("laka", Folding::fold).first().word)
        assertEquals("Warszawa", polish.matching("warszawa", Folding::fold).first().word)
        // "sad" is a word, and so is "sąd": both, the most frequent first
        val sad = polish.matching("sad", Folding::fold).map { it.word }
        assertTrue("sąd" in sad && "sad" in sad)
        assertTrue(polish.matching("qqqq", Folding::fold).isEmpty())
    }

    @Test
    fun `completions start with the prefix, the most frequent first`() {
        val words = polish.completions("żółw", 5)
        assertEquals(5, words.size)
        assertTrue(words.all { it.word.startsWith("żółw") })
        assertEquals(words.sortedByDescending { it.frequency }, words)
        assertEquals("żółwi", words.first().word)
        // A prefix ending inside a node of several characters
        assertTrue(english.completions("thoug", 3).any { it.word == "though" })
        assertTrue(english.completions("qzx", 3).isEmpty())
        assertEquals(3, english.completions("", 3).size)
    }

    @Test
    fun `pairs give the next words, the most likely first`() {
        assertEquals(listOf("cat", "dog"), sample.nextWords("the").map { it.word })
        assertEquals(listOf("the"), sample.nextWords("cat").map { it.word })
        assertTrue(sample.nextWords("cats").isEmpty())
        assertTrue(sample.nextWords("nothing").isEmpty())
        // The pair's frequency as the file approximates it, above the word's own
        val cat = sample.nextWords("the").first()
        assertTrue(cat.frequency in 190..210)
        // The bundled Polish has KWJP100's pairs, the most frequent first (owner, 7 Dec 2026)
        assertEquals("tym", polish.nextWords("w", 3).first().word)
        assertTrue(polish.pairsOf("dzień").isNotEmpty())
    }

    @Test
    fun `whitelisted shortcuts are the corrections a word always gets`() {
        assertEquals(listOf("I'll"), sample.corrections("ill"))
        assertEquals(listOf("I'll"), english.corrections("ill"))
        assertEquals(listOf("let's"), english.corrections("lets"))
        assertTrue(english.corrections("the").isEmpty())
        assertTrue(polish.corrections("w").isEmpty())
        // The word itself is still a word
        assertEquals(112, sample.word("ill")?.frequency)
    }

    @Test
    fun `a file whose nodes share their children is refused, not walked for ever (review)`() {
        // 48 arrays of two words ("a" and "á", the same once folded), both pointing at the next array: 2^48 paths in a 400-byte file
        val bytes = java.io.ByteArrayOutputStream()
        bytes.write(byteArrayOf(0x9B.toByte(), 0xC1.toByte(), 0x3A, 0xFE.toByte(), 0, 0xCA.toByte(), 0, 0, 0, 0, 0, 12))
        repeat(48) {
            bytes.write(byteArrayOf(2, 0x50, 'a'.code.toByte(), 1, 5, 0x50, 'á'.code.toByte(), 1, 1))
        }
        bytes.write(byteArrayOf(1, 0x10, 'c'.code.toByte(), 1))
        val dictionary = BinaryDictionary.read(ByteBuffer.wrap(bytes.toByteArray()))
        // Refused when added from a file too, before any search (review)
        assertTrue(AddedDictionaries.verify(dictionary, "xx") is AddedDictionaries.Added.NotDictionary)
        for (walk in listOf<() -> Unit>({ dictionary.forEachWord { } }, { dictionary.completions("", 3) }, { dictionary.completions("a", 3) }, { dictionary.matching("a".repeat(48) + "c", Folding::fold) })) {
            try {
                walk()
                fail("walked a file whose nodes share their children")
            } catch (_: DictionaryFormatException) {
            }
        }
    }

    @Test
    fun `flags and characters beyond one byte come through`() {
        assertTrue(sample.word("dog")!!.possiblyOffensive)
        assertFalse(sample.word("cat")!!.possiblyOffensive)
        assertEquals(10, sample.word("𝄞")?.frequency)
        assertEquals(90, sample.word("żółw")?.frequency)
    }

    @Test
    fun `a file that isn't a dictionary of this format is refused`() {
        assertRefused(ByteArray(0))
        assertRefused("not a dictionary at all".toByteArray())
        val bytes = File("src/test/resources/dictionaries/sample.dict").readBytes()
        // Another format version
        assertRefused(bytes.copyOf().also { it[5] = 0x93.toByte() })
        // A header longer than the file
        assertRefused(bytes.copyOf().also { it[8] = 0x7F })
    }

    @Test
    fun `a damaged dictionary throws its own exception, never another`() {
        val bytes = File("src/main/assets/dictionaries/main_pl.dict").readBytes()
        val random = Random(42)
        repeat(200) {
            val damaged = bytes.copyOf()
            // Bytes changed in the trie, or the file cut short
            if (random.nextBoolean()) {
                repeat(20) { damaged[200 + random.nextInt(damaged.size - 200)] = random.nextInt(256).toByte() }
            }
            val size = if (random.nextBoolean()) damaged.size else 200 + random.nextInt(damaged.size - 200)
            try {
                val dictionary = BinaryDictionary.read(ByteBuffer.wrap(damaged, 0, size).slice())
                dictionary.word("żółw")
                dictionary.matching("zolw", Folding::fold)
                dictionary.completions("ż", 10)
                dictionary.nextWords("w")
                var count = 0
                dictionary.forEachWord { count++ }
            } catch (_: DictionaryFormatException) {
            }
        }
    }

    @Test
    fun `folding takes off diacritics and capitals, and keeps the rest`() {
        assertEquals("zolw lak warszawa", Folding.fold("Żółw ŁĄK Warszawa"))
        assertEquals("ecnszzoal", Folding.fold("ęćńśźżóął"))
        assertEquals("ß", Folding.fold("ß"))
        assertEquals("1?", Folding.fold("1?"))
    }

    private fun assertRefused(bytes: ByteArray) {
        try {
            BinaryDictionary.read(ByteBuffer.wrap(bytes))
            fail("read a file that isn't a dictionary")
        } catch (_: DictionaryFormatException) {
        }
    }
}
