package sh.hnet.keyboard.input

import org.junit.Assert.assertEquals
import org.junit.Test

class CursorStepsTest {
    private fun steps() = CursorSteps(slowPerCharacter = 10f, fastPerCharacter = 4f, perLine = 28f, slowSpeed = 0.3f, fastSpeed = 1.5f)

    @Test
    fun `slow travel moves a character per 10 px and keeps the rest`() {
        val s = steps()
        assertEquals(Steps(0, 0), s.move(6f, 0f, 100))
        assertEquals(Steps(1, 0), s.move(6f, 0f, 200))
        assertEquals(Steps(-1, 0), s.move(-14f, 0f, 300))
    }

    @Test
    fun `fast travel moves a character per 4 px`() {
        val s = steps()
        s.move(0f, 0f, 0)
        assertEquals(Steps(10, 0), s.move(40f, 0f, 10))
    }

    @Test
    fun `lines every 28 px, both directions at once`() {
        val s = steps()
        s.move(0f, 0f, 0)
        assertEquals(Steps(2, 1), s.move(20f, 30f, 100))
        assertEquals(Steps(0, -2), s.move(0f, -60f, 200))
    }
}
