package sh.hnet.keyboard.layout

import org.junit.Assert.assertEquals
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
}
