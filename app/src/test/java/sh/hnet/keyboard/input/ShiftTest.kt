package sh.hnet.keyboard.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShiftTest {
    private fun tap(shift: Shift, time: Long) {
        shift.down()
        shift.up(time)
    }

    @Test
    fun `a tap cycles Off and Once, a double tap locks, a tap unlocks`() {
        val shift = Shift()
        tap(shift, 1000)
        assertEquals(ShiftMode.ONCE, shift.mode)
        tap(shift, 2000)
        assertEquals(ShiftMode.OFF, shift.mode)
        tap(shift, 3000)
        tap(shift, 3200)
        assertEquals(ShiftMode.LOCKED, shift.mode)
        tap(shift, 3400)
        assertEquals(ShiftMode.OFF, shift.mode)
    }

    @Test
    fun `Once is used up by a character, the lock isn't`() {
        val shift = Shift()
        tap(shift, 1000)
        shift.typed()
        assertEquals(ShiftMode.OFF, shift.mode)
        tap(shift, 2000)
        tap(shift, 2100)
        shift.typed()
        assertEquals(ShiftMode.LOCKED, shift.mode)
    }

    @Test
    fun `held while typing, capitals, then Off on release (chording)`() {
        val shift = Shift()
        shift.down()
        assertTrue(shift.upper)
        shift.typed()
        shift.typed()
        assertTrue(shift.upper)
        shift.up(1000)
        assertEquals(ShiftMode.OFF, shift.mode)
        assertFalse(shift.upper)
    }

    @Test
    fun `automatic capitals set Once and take back only their own`() {
        val shift = Shift()
        shift.automatic(true)
        assertEquals(ShiftMode.ONCE, shift.mode)
        shift.automatic(false)
        assertEquals(ShiftMode.OFF, shift.mode)
        tap(shift, 1000)
        shift.automatic(false)
        assertEquals(ShiftMode.ONCE, shift.mode)
        tap(shift, 5000)
        tap(shift, 5100)
        shift.automatic(false)
        assertEquals(ShiftMode.LOCKED, shift.mode)
    }

    @Test
    fun `a tap turning off an automatic Once, then another, locks`() {
        val shift = Shift()
        shift.automatic(true)
        tap(shift, 1000)
        assertEquals(ShiftMode.OFF, shift.mode)
        tap(shift, 1200)
        assertEquals(ShiftMode.LOCKED, shift.mode)
    }

    @Test
    fun `Shift, a letter and Shift again quickly is Once, not Caps lock (review)`() {
        val shift = Shift()
        tap(shift, 0)
        shift.typed()
        tap(shift, 250)
        assertEquals(ShiftMode.ONCE, shift.mode)
    }

    @Test
    fun `a dropped hold leaves Shift neither held nor tapped`() {
        val shift = Shift()
        shift.down()
        shift.cancelHold()
        assertFalse(shift.upper)
        assertEquals(ShiftMode.OFF, shift.mode)
    }
}
