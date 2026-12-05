package sh.hnet.keyboard.layout

import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutStoreTest {
    @Test
    fun `a keyboard is named in its own language, English where the phone's isn't shipped`() {
        val polski = Fixtures.store.keyboardFor("pl")
        assertEquals("Polski", polski.name)
        assertEquals("qwerty_pl", polski.layout.id)
        assertEquals("English", Fixtures.store.keyboardFor("de").name)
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
        assertTrue(Fixtures.store.keyboards(list, phone = "de").all { it.partner == null })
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
        assertEquals(Fixtures.store.index.languages.map { it.tag to it.subtypeId }, subtypes)
    }
}
