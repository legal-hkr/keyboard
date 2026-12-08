package sh.hnet.keyboard.glide

import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.layout.Fixtures
import sh.hnet.keyboard.learn.UserPairs
import sh.hnet.keyboard.learn.UserWords
import sh.hnet.keyboard.suggest.Proximity
import sh.hnet.keyboard.suggest.Source
import sh.hnet.keyboard.suggest.SuggestOptions
import sh.hnet.keyboard.suggest.Suggester

class GlideTest {
    /** A finger's glide over [word]: through its keys' centers, each off by up to [noise] key widths, sampled every 0.15 key with the corners cut. */
    private fun glide(word: String, keys: GlideKeys, random: Random = Random(1), noise: Float = 0f): List<GlidePoint> {
        val path = ArrayList<Int>()
        for (codePoint in word.codePoints().toArray()) {
            val key = keys.keyOf(codePoint) ?: continue
            if (path.lastOrNull() != key) path += key
        }
        val jittered = path.map { keys.centers.getValue(it) }.map { GlidePoint(it.x + (random.nextFloat() - 0.5f) * 2 * noise, it.y + (random.nextFloat() - 0.5f) * 2 * noise) }
        var length = 0f
        for (i in 1 until jittered.size) length += hypot(jittered[i].x - jittered[i - 1].x, jittered[i].y - jittered[i - 1].y)
        val dense = GlideDecoder.resample(jittered, maxOf(2, (length / 0.15f).toInt()))
        return dense.indices.map { i ->
            val part = dense.subList(maxOf(0, i - 2), minOf(dense.lastIndex, i + 2) + 1)
            GlidePoint(part.map { it.x }.average().toFloat(), part.map { it.y }.average().toFloat())
        }
    }

    private fun dictionary(path: String) = BinaryDictionary.read(ByteBuffer.wrap(File(path).readBytes()))

    @Test
    fun `a letter with a diacritic glides over its bare letter's key, unless the layout has a key for it`() {
        val polish = GlideKeys.of(Fixtures.layout("qwerty_pl"))
        assertEquals('z'.code, polish.keyOf('ż'.code))
        assertEquals('z'.code, polish.keyOf('Ź'.code))
        val german = GlideKeys.of(Fixtures.layout("qwertz_de"))
        assertEquals('ä'.code, german.keyOf('ä'.code))
        assertEquals(null, polish.keyOf('7'.code))
        // ß has no key of its own: the s it's held on (review)
        assertEquals('s'.code, german.keyOf('ß'.code))
    }

    @Test
    fun `glides over the bundled dictionaries find the word, the likeliest first, in a few milliseconds (SPEC 8)`() {
        for ((file, layout, language) in listOf(Triple("main_en_US.dict", "qwerty_us", "en"), Triple("main_pl.dict", "qwerty_pl", "pl"))) {
            val keys = GlideKeys.of(Fixtures.layout(layout))
            val dictionary = dictionary("src/main/assets/dictionaries/$file")
            val suggester = Suggester(listOf(Source(language, dictionary, Proximity.NONE)), Locale.forLanguageTag(language), glideKeys = keys)
            val random = Random(7)
            val words = ArrayList<String>()
            dictionary.forEachWord { if (it.frequency >= 120 && it.word.length >= 2 && it.word.all(Char::isLetter) && it.word == it.word.lowercase() && !it.possiblyOffensive && !it.notAWord) words += it.word }
            val sample = words.shuffled(random).take(150)
            suggester.glide(glide(sample.first(), keys), null, SuggestOptions())
            var top1 = 0
            var top3 = 0
            val started = System.nanoTime()
            for (word in sample) {
                val found = suggester.glide(glide(word, keys, random, 0.3f), null, SuggestOptions())
                if (found.firstOrNull() == word) top1++
                if (word in found.take(3)) top3++
            }
            val ms = (System.nanoTime() - started) / 1e6 / sample.size
            assertTrue("$file top1 $top1", top1 >= sample.size * 85 / 100)
            assertTrue("$file top3 $top3", top3 >= sample.size * 95 / 100)
            // A wide margin: the build machine's load isn't the decoder's (review)
            assertTrue("$file $ms ms", ms < 200)
        }
    }

    @Test
    fun `the word before decides between words of the same path, the learned words glide too`() {
        val keys = GlideKeys.of(Fixtures.layout("qwerty_us"))
        val pairs = UserPairs()
        val words = UserWords()
        val suggester = Suggester(listOf(Source("en", dictionary("src/test/resources/pairs_en.dict"), Proximity.NONE)), Locale.US, words, pairs, keys)
        // "lets" and "let's" are the same keys: the dictionary's pairs decide
        assertEquals("lets", suggester.glide(glide("lets", keys), "she", SuggestOptions()).first())
        assertEquals("let's", suggester.glide(glide("lets", keys), "so", SuggestOptions()).first())
        // A learned word, no dictionary's, is found; not where learning isn't used
        words.add("qwerty", "en", 0)
        assertEquals("qwerty", suggester.glide(glide("qwerty", keys), null, SuggestOptions()).first())
        assertTrue("qwerty" !in suggester.glide(glide("qwerty", keys), null, SuggestOptions(learned = false)))
    }

    @Test
    fun `the glide's end tells words apart that differ in their last key only (owner - hello came out help)`() {
        val keys = GlideKeys.of(Fixtures.layout("qwerty_us"))
        val suggester = Suggester(listOf(Source("en", dictionary("src/main/assets/dictionaries/main_en_US.dict"), Proximity.NONE)), Locale.US, glideKeys = keys)
        val random = Random(3)
        val misses = ArrayList<String>()
        for (word in listOf("hello", "help", "were", "wet", "good", "look", "lock", "need", "nest", "small", "smart")) {
            repeat(20) {
                val found = suggester.glide(glide(word, keys, random, 0.3f), null, SuggestOptions())
                if (found.firstOrNull() != word) misses += "$word→${found.firstOrNull()}"
            }
        }
        assertTrue("$misses", misses.size <= 24)
    }

    @Test
    fun `a glide from Shift starts its word at any letter it passes (owner - it always started at z or a)`() {
        val keys = GlideKeys.of(Fixtures.layout("qwerty_us"))
        val suggester = Suggester(listOf(Source("en", dictionary("src/main/assets/dictionaries/main_en_US.dict"), Proximity.NONE)), Locale.US, glideKeys = keys)
        val z = keys.centers.getValue('z'.code)
        val shift = GlidePoint(z.x - 1.25f, z.y)
        val misses = ArrayList<String>()
        for (word in listOf("hello", "monday", "thanks", "you", "paris", "london", "john")) {
            val body = glide(word, keys)
            // From Shift along the bottom row and up to the word's first key, then the word
            val lead = GlideDecoder.resample(listOf(shift, body.first()), 20)
            val found = suggester.glide(lead + body, null, SuggestOptions(), freeStart = true)
            if (found.firstOrNull()?.lowercase() != word) misses += "$word→$found"
        }
        assertTrue("$misses", misses.size <= 1)
    }

    @Test
    fun `a glide turning a key further is the word turning there (owner - Krakow always came out krajow)`() {
        val keys = GlideKeys.of(Fixtures.layout("qwerty_pl"))
        val suggester = Suggester(listOf(Source("pl", dictionary("src/main/assets/dictionaries/main_pl.dict"), Proximity.NONE)), Locale.forLanguageTag("pl"), glideKeys = keys)
        val random = Random(5)
        var hits = 0
        repeat(30) { if (suggester.glide(glide("kraków", keys, random, 0.2f), null, SuggestOptions()).firstOrNull() == "Kraków") hits++ }
        assertTrue("$hits of 30", hits >= 25)
    }

    @Test
    fun `in landscape the rows are brought 1-4 keys apart, the glides as accurate as in portrait (review)`() {
        // A phone in landscape: 90 px letters, rows 43.5 px apart (about 0.5 key)
        val geometry = sh.hnet.keyboard.layout.Geometry.place(sh.hnet.keyboard.layout.Panels.build(Fixtures.input(kind = sh.hnet.keyboard.layout.PanelKind.LETTERS)), 900f, sh.hnet.keyboard.layout.Metrics(rowPitch = 43.5f, sidePadding = 0f, topPadding = 2f, bottomPadding = 2f, gapX = 6f, gapY = 4f))
        val (across, down) = GlideKeys.units(geometry.keys)!!
        val keys = GlideKeys.of(geometry.keys, across, down)
        val q = keys.centers.getValue('q'.code)
        val a = keys.centers.getValue('a'.code)
        assertEquals(GlideKeys.ROW_HEIGHT, a.y - q.y, 0.05f)
        val dictionary = dictionary("src/main/assets/dictionaries/main_pl.dict")
        val suggester = Suggester(listOf(Source("pl", dictionary, Proximity.NONE)), Locale.forLanguageTag("pl"), glideKeys = GlideKeys.of(Fixtures.layout("qwerty_pl")))
        val random = Random(11)
        val words = ArrayList<String>()
        dictionary.forEachWord { if (it.frequency >= 120 && it.word.length >= 3 && it.word.all(Char::isLetter) && it.word == it.word.lowercase() && !it.possiblyOffensive && !it.notAWord) words += it.word }
        val sample = words.shuffled(random).take(100)
        val top1 = sample.count { word -> suggester.glide(glide(word, keys, random, 0.25f), null, SuggestOptions(), keys = keys).firstOrNull() == word }
        assertTrue("$top1 of 100", top1 >= 85)
    }

    @Test
    fun `a glide from Shift keeps a word's first letter where the rest is a word too, or offers it beside where the paths are the same (review - znana came out nana)`() {
        val misses = ArrayList<String>()
        for ((file, layout, tag, list) in listOf(
            listOf("main_pl.dict", "qwerty_pl", "pl", listOf("znana", "zrobić", "stanie")),
            listOf("main_en_US.dict", "qwerty_us", "en", listOf("sand", "steam", "spark")),
        ).map { Quad(it[0] as String, it[1] as String, it[2] as String, @Suppress("UNCHECKED_CAST") (it[3] as List<String>)) }) {
            val keys = GlideKeys.of(Fixtures.layout(layout))
            val suggester = Suggester(listOf(Source(tag, dictionary("src/main/assets/dictionaries/$file"), Proximity.NONE)), Locale.forLanguageTag(tag), glideKeys = keys)
            val z = keys.centers.getValue('z'.code)
            // Shift's center, and a finger on its right half (z within reach: the word compared from z too)
            for (shiftX in listOf(z.x - 1.25f, z.x - 0.9f)) {
                for (word in list) {
                    val body = glide(word, keys)
                    val lead = GlideDecoder.resample(listOf(GlidePoint(shiftX, z.y), body.first()), 12)
                    // The first where it's another path; s on the line from Shift to a, t and p, "and", "team" and "park" the same way: beside it
                    val found = suggester.glide(lead + body, null, SuggestOptions(), freeStart = true).map { it.lowercase() }
                    if (if (tag == "pl") found.firstOrNull() != word else word !in found) misses += "$word→$found"
                }
            }
        }
        assertTrue("$misses", misses.size <= 1)
    }

    private data class Quad(val a: String, val b: String, val c: String, val d: List<String>)

    @Test
    fun `degenerate glides give nothing or something, never a crash (review)`() {
        val keys = GlideKeys.of(Fixtures.layout("qwerty_us"))
        val suggester = Suggester(listOf(Source("en", dictionary("src/main/assets/dictionaries/main_en_US.dict"), Proximity.NONE)), Locale.US, glideKeys = keys)
        val e = keys.centers.getValue('e'.code)
        for (glide in listOf(listOf(e), List(2) { e }, List(50) { e }, listOf(GlidePoint(40f, 40f), GlidePoint(41f, 40f)))) {
            for (free in listOf(false, true)) suggester.glide(glide, null, SuggestOptions(), freeStart = free)
        }
        assertTrue(suggester.glide(emptyList(), null, SuggestOptions()).isEmpty())
    }
}
