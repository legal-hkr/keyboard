package sh.hnet.keyboard.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.suggest.SuggestFixtures

class AddedDictionariesTest {
    @Test
    fun `a dictionary of the language is taken, another language's refused (owner, 6 Dec 2026)`() {
        val polish = SuggestFixtures.polish.dictionary
        assertNull(AddedDictionaries.verify(polish, "pl"))
        assertEquals(AddedDictionaries.Added.OtherLanguage("pl"), AddedDictionaries.verify(polish, "de"))
    }

    @Test
    fun `a dictionary without words isn't one`() {
        assertTrue(AddedDictionaries.verify(BinaryDictionary.EMPTY, "de") is AddedDictionaries.Added.NotDictionary)
        assertTrue(BinaryDictionary.EMPTY.nodes(BinaryDictionary.EMPTY.rootArray).isEmpty())
    }
}
