package sh.hnet.keyboard.emoji

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiTest {
    private val set by lazy { EmojiSet.parse(File("src/main/assets/emoji/emoji.txt").readText()) }

    @Test
    fun `the bundled list has every category but the recent ones, in Unicode's order, the tones under their emoji`() {
        assertEquals(EmojiCategory.entries.drop(1), set.categories.keys.toList())
        assertEquals(1923, set.size)
        assertEquals("😀", set.categories.getValue(EmojiCategory.SMILEYS).first().text)
        val wave = set.categories.getValue(EmojiCategory.PEOPLE).first { it.text == "👋" }
        assertEquals(listOf("👋🏻", "👋🏼", "👋🏽", "👋🏾", "👋🏿"), wave.tones)
        // A tone is no emoji of its own in the grid
        assertTrue(set.categories.values.flatten().none { it.text == "👋🏻" })
        assertTrue(set.categories.getValue(EmojiCategory.FLAGS).any { it.text == "🇵🇱" })
    }

    @Test
    fun `only what the font draws, and a tone it can't draw takes the others with it`() {
        val small = EmojiSet.parse("@smileys\n😀\n🫠\n@people\n👋\t👋🏻 👋🏼 👋🏽 👋🏾 👋🏿\n@unknown\nx\n")
        assertEquals(3, small.size)
        val filtered = small.filter { it != "🫠" && it != "👋🏿" }
        assertEquals(listOf("😀"), filtered.categories.getValue(EmojiCategory.SMILEYS).map { it.text })
        assertEquals(emptyList<String>(), filtered.categories.getValue(EmojiCategory.PEOPLE).single().tones)
        // A category left empty is gone
        assertFalse(EmojiCategory.SMILEYS in small.filter { it == "👋" }.categories)
    }

    @Test
    fun `recent emoji, most recent first, at most 32, each once`() {
        val recents = EmojiRecents()
        repeat(40) { recents.add("e$it") }
        assertEquals(EmojiRecents.MAX, recents.all.size)
        assertEquals("e39", recents.all.first())
        recents.add("e20")
        assertEquals(listOf("e20", "e39"), recents.all.take(2))
        assertEquals(1, recents.all.count { it == "e20" })
        assertEquals(recents.all, EmojiRecents.decode(recents.encode()).all)
        assertEquals(emptyList<String>(), EmojiRecents.decode(null).all)
    }
}
