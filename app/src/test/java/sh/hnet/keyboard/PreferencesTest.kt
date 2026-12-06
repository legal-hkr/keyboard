package sh.hnet.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.hnet.keyboard.layout.LanguageChoice

class PreferencesTest {
    @Test
    fun `the language list comes back as it was stored`() {
        val list = listOf(LanguageChoice("en", together = false), LanguageChoice("pl", layout = "qwerty_pl"))
        assertEquals(list, decodeLanguages(encodeLanguages(list)))
    }

    @Test
    fun `a list that can't be read, or an empty one, gives the defaults`() {
        assertNull(decodeLanguages("not json"))
        assertNull(decodeLanguages("[]"))
        // A later version's own fields are ignored
        assertEquals(listOf(LanguageChoice("pl")), decodeLanguages("""[{"tag":"pl","later":1}]"""))
    }
}
