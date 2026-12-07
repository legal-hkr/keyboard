package sh.hnet.keyboard.layout

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutStoreTest {
    @Test
    fun `a keyboard is named in its own language, English (US) where the phone's isn't shipped`() {
        val polski = Fixtures.store.keyboardFor("pl")
        assertEquals("Polski", polski.name)
        assertEquals("qwerty_pl", polski.layout.id)
        assertEquals("English (US)", Fixtures.store.keyboardFor("fr").name)
    }

    @Test
    fun `German is the standard QWERTZ with its umlauts as keys and ß held on s (owner, 6 Dec 2026)`() {
        val deutsch = Fixtures.store.keyboardFor("de")
        assertEquals("Deutsch", deutsch.name)
        val rows = deutsch.layout.rows.map { row -> row.map { it.text } }
        assertEquals(listOf("q", "w", "e", "r", "t", "z", "u", "i", "o", "p", "ü"), rows[0])
        assertEquals(listOf("a", "s", "d", "f", "g", "h", "j", "k", "l", "ö", "ä"), rows[1])
        assertEquals("y", rows[2][1])
        assertEquals("ß", deutsch.layout.rows[1][1].popup.first())
        // As wide as the rows above: Shift and Delete take the extra pitch
        assertEquals(11f, deutsch.layout.rows[2].sumOf { it.width.toDouble() }.toFloat())
    }

    @Test
    fun `the symbols and keypads are all there`() {
        assertEquals(LayoutStore.EXTRAS.toSet(), Fixtures.store.extras.keys)
    }

    private val list = listOf(LanguageChoice("pl"), LanguageChoice("en"))

    @Test
    fun `the phone's language is typed alone, the other together with it (SPEC 3-11)`() {
        val (polski, english) = Fixtures.store.keyboards(list, phone = "pl")
        assertNull(polski.partner)
        assertEquals("pl", english.partner?.tag)
        val (polskiOnEnglish, englishAlone) = Fixtures.store.keyboards(list, phone = "en")
        assertEquals("en", polskiOnEnglish.partner?.tag)
        assertNull(englishAlone.partner)
    }

    @Test
    fun `no pairing when the phone's language isn't on the list, or when it's turned off`() {
        assertTrue(Fixtures.store.keyboards(list, phone = "fr").all { it.partner == null })
        assertNull(Fixtures.store.keyboards(listOf(LanguageChoice("pl"), LanguageChoice("en", together = false)), phone = "pl")[1].partner)
    }

    @Test
    fun `languages without a layout are left out, and an empty list types English`() {
        assertEquals(listOf("pl"), Fixtures.store.keyboards(listOf(LanguageChoice("xx"), LanguageChoice("pl")), phone = "pl").map { it.tag })
        assertEquals(listOf("en"), Fixtures.store.keyboards(emptyList(), phone = "pl").map { it.tag })
    }

    @Test
    fun `Android's subtypes match the shipped languages`() {
        val xml = File("src/main/res/xml/method.xml").readText()
        val subtypes = Regex("""languageTag="([^"]+)"[^/]*subtypeId="(\d+)"""").findAll(xml).map { Locale.forLanguageTag(it.groupValues[1]).language to it.groupValues[2].toInt() }.toList()
        // And Emoji's, of no language (owner, 7 Dec 2026)
        assertEquals(Fixtures.store.index.languages.map { it.tag to it.subtypeId } + ("zxx" to 1100), subtypes)
    }

    @Test
    fun `Android's list names each language as the space bar does (owner, 7 Dec 2026)`() {
        val xml = File("src/main/res/xml/method.xml").readText()
        val strings = File("src/main/res/values/strings.xml").readText()
        val labels = Regex("""label="@string/([^"]+)"\s*android:languageTag="([^"]+)"""").findAll(xml).map { match ->
            val name = Regex("""<string name="${match.groupValues[1]}"[^>]*>([^<]+)</string>""").find(strings)!!.groupValues[1]
            Locale.forLanguageTag(match.groupValues[2]).language to name
        }.toList()
        assertEquals(Fixtures.store.index.languages.map { it.tag to Fixtures.store.keyboardFor(it.tag).name } + ("zxx" to "Emoji"), labels)
    }
}
