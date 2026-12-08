package sh.hnet.keyboard.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.input.TouchEffect.LongPress
import sh.hnet.keyboard.input.TouchEffect.PopupClosed
import sh.hnet.keyboard.input.TouchEffect.PopupOpened
import sh.hnet.keyboard.input.TouchEffect.PopupSelected
import sh.hnet.keyboard.input.TouchEffect.Pressed
import sh.hnet.keyboard.input.TouchEffect.Released
import sh.hnet.keyboard.input.TouchEffect.Repeat
import sh.hnet.keyboard.input.TouchEffect.Tap
import sh.hnet.keyboard.input.TouchEffect.Type
import sh.hnet.keyboard.layout.Fixtures
import sh.hnet.keyboard.layout.Geometry
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyGeometry
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.PanelKind
import sh.hnet.keyboard.layout.Panels
import sh.hnet.keyboard.layout.Popup
import sh.hnet.keyboard.layout.PopupCell
import sh.hnet.keyboard.layout.PopupLayout
import sh.hnet.keyboard.layout.PopupMetrics

/** At 1 px per dp on a 360 dp phone, the default height and a 300 ms long press. */
class TouchMachineTest {
    private fun geometry(kind: PanelKind) = Geometry.place(Panels.build(Fixtures.input(kind = kind)), 360f, Fixtures.METRICS)

    private val letters = geometry(PanelKind.LETTERS)
    private val symbols = geometry(PanelKind.SYMBOLS)

    private inner class Host : TouchHost {
        var shown: KeyGeometry = letters

        override fun hit(x: Float, y: Float): KeyBox? = shown.hit(x, y)

        override fun popup(box: KeyBox): PopupLayout? {
            val popup = box.key.popup
            if (popup.isEmpty) return null
            return PopupLayout.place(popup, box.visual, 360f, PopupMetrics(48f, 4f, 2f, 4f)) { 36f }
        }
    }

    private val host = Host()
    private val machine = TouchMachine(host, TouchConfig(longPressMs = 300, slop = 8f, deadZone = 18f, slideThreshold = 27f, cancelBelow = 48f))

    private fun key(text: String, geometry: KeyGeometry = letters) = geometry.keys.first { it.key.text == text }
    private fun key(kind: KeyKind, geometry: KeyGeometry = letters) = geometry.keys.first { it.key.kind == kind }
    private fun typed(effects: List<TouchEffect>) = effects.filterIsInstance<Type>().map { it.text }

    @Test
    fun `a tap types the key on release`() {
        val q = key("q")
        assertEquals(listOf(Pressed(q)), machine.down(1, q.touch.centerX, q.touch.centerY, 0))
        assertEquals(listOf(Type(q, "q"), Released(q)), machine.up(1, 50))
        assertFalse(machine.active)
    }

    @Test
    fun `rolling, a new key down types the one still held`() {
        val q = key("q")
        val w = key("w")
        machine.down(1, q.touch.centerX, q.touch.centerY, 0)
        assertEquals(listOf(Type(q, "q"), Released(q), Pressed(w)), machine.down(2, w.touch.centerX, w.touch.centerY, 30))
        assertEquals(emptyList<TouchEffect>(), machine.up(1, 40))
        assertEquals(listOf("w"), typed(machine.up(2, 60)))
    }

    @Test
    fun `holding a letter opens its popup with a tick, releasing still types the first choice`() {
        val e = key("e")
        machine.down(1, e.touch.centerX, e.touch.centerY, 0)
        assertEquals(300L, machine.nextDeadline())
        assertTrue(machine.tick(299).isEmpty())
        val opened = machine.tick(300)
        assertEquals(LongPress, opened[0])
        assertTrue(opened[1] is PopupOpened)
        assertEquals(PopupSelected(0 to 0), opened[2])
        // A thumb that shifts a little while held keeps ę (the dead zone)
        assertTrue(machine.move(1, e.touch.centerX + 10f, e.touch.centerY + 5f, 400).isEmpty())
        val up = machine.up(1, 500)
        assertEquals(listOf(Type(e, "ę"), PopupClosed, Released(e)), up)
    }

    @Test
    fun `out of the dead zone the finger picks the cell it's on`() {
        val e = key("e")
        machine.down(1, e.touch.centerX, e.touch.centerY, 0)
        machine.tick(300)
        // One cell to the right: the digit, second on e (SPEC §3.4)
        assertEquals(listOf(PopupSelected(0 to 1)), machine.move(1, e.touch.centerX + 36f, e.touch.centerY, 350))
        assertEquals(listOf("3"), typed(machine.up(1, 400)))
    }

    @Test
    fun `sliding well below the popup and releasing types nothing`() {
        val e = key("e")
        machine.down(1, e.touch.centerX, e.touch.centerY, 0)
        machine.tick(300)
        assertEquals(listOf(PopupSelected(null)), machine.move(1, e.touch.centerX, e.touch.centerY + 140f, 350))
        assertEquals(listOf(PopupClosed, Released(e)), machine.up(1, 400))
    }

    @Test
    fun `a thumb low on the key keeps its popup while it slides along (review, 6 Dec 2026)`() {
        val e = key("e")
        // The lowest pixel of the key's touch area: a row below the popup, never past its cancel line
        val y = e.touch.bottom - 1f
        machine.down(1, e.touch.centerX, y, 0)
        machine.tick(300)
        val effects = machine.move(1, e.touch.centerX + 40f, y, 350)
        val selected = effects.filterIsInstance<PopupSelected>().single()
        assertTrue(selected.cell != null)
        assertTrue(typed(machine.up(1, 400)).isNotEmpty())
    }

    @Test
    fun `a second finger waits while a popup is open`() {
        val e = key("e")
        val w = key("w")
        machine.down(1, e.touch.centerX, e.touch.centerY, 0)
        machine.tick(300)
        assertTrue(machine.down(2, w.touch.centerX, w.touch.centerY, 320).isEmpty())
        assertTrue(machine.up(2, 330).isEmpty())
        assertEquals(listOf("ę"), typed(machine.up(1, 400)))
    }

    @Test
    fun `a pressed letter follows the finger to the next key once it moves half a pitch`() {
        val q = key("q")
        val w = key("w")
        machine.down(1, q.touch.centerX, q.touch.centerY, 0)
        assertTrue(machine.move(1, q.touch.centerX + 20f, q.touch.centerY, 20).isEmpty())
        assertEquals(listOf(Released(q), Pressed(w)), machine.move(1, w.touch.centerX, w.touch.centerY, 40))
        assertEquals(listOf("w"), typed(machine.up(1, 60)))
    }

    @Test
    fun `the space bar types a space on a tap`() {
        val space = key(KeyKind.SPACE)
        machine.down(1, space.touch.centerX, space.touch.centerY, 0)
        assertEquals(listOf(Tap(space), Released(space)), machine.up(1, 80))
    }

    @Test
    fun `held still, the space bar becomes the trackpad, and a second finger selects`() {
        val space = key(KeyKind.SPACE)
        machine.down(1, space.touch.centerX, space.touch.centerY, 0)
        assertEquals(listOf(LongPress, TouchEffect.TrackpadStarted), machine.tick(300))
        assertTrue(machine.trackpad)
        assertEquals(listOf(TouchEffect.TrackpadMoved(-30f, -40f, 350)), machine.move(1, space.touch.centerX - 30f, space.touch.centerY - 40f, 350))
        assertEquals(listOf(TouchEffect.TrackpadSelecting), machine.down(2, 50f, 50f, 400))
        assertTrue(machine.up(2, 450).isEmpty())
        assertEquals(listOf(TouchEffect.TrackpadEnded, Released(space)), machine.up(1, 500))
        assertFalse(machine.trackpad)
    }

    @Test
    fun `dragged along, the space bar becomes the trackpad at once`() {
        val space = key(KeyKind.SPACE)
        machine.down(1, space.touch.centerX, space.touch.centerY, 0)
        assertTrue(machine.move(1, space.touch.centerX + 6f, space.touch.centerY, 20).isEmpty())
        assertEquals(listOf(TouchEffect.TrackpadStarted, TouchEffect.TrackpadMoved(12f, 0f, 40)), machine.move(1, space.touch.centerX + 12f, space.touch.centerY, 40))
        assertEquals(null, machine.nextDeadline())
        assertTrue(typed(machine.up(1, 100)).isEmpty())
    }

    @Test
    fun `Delete, a tap deletes once, held it repeats and then takes words`() {
        val delete = key(KeyKind.DELETE)
        machine.down(1, delete.touch.centerX, delete.touch.centerY, 0)
        assertEquals(listOf(Tap(delete), Released(delete)), machine.up(1, 100))
        machine.down(2, delete.touch.centerX, delete.touch.centerY, 1000)
        assertTrue(machine.tick(1399).isEmpty())
        assertEquals(listOf(Repeat(delete, false)), machine.tick(1400))
        assertEquals(1450L, machine.nextDeadline())
        assertEquals(listOf(Repeat(delete, true)), machine.tick(2500))
        assertEquals(2650L, machine.nextDeadline())
        assertEquals(listOf(Released(delete)), machine.up(2, 2600))
    }

    @Test
    fun `Shift reports its down and up for chording`() {
        val shift = key(KeyKind.SHIFT)
        val a = key("a")
        assertEquals(listOf(Pressed(shift), TouchEffect.ShiftDown(0)), machine.down(1, shift.touch.centerX, shift.touch.centerY, 0))
        machine.down(2, a.touch.centerX, a.touch.centerY, 50)
        assertEquals(listOf("a"), typed(machine.up(2, 80)))
        assertEquals(listOf(TouchEffect.ShiftUp(100), Released(shift)), machine.up(1, 100))
    }

    @Test
    fun `Shift let go before its letter types the letter first (review, 6 Dec 2026)`() {
        val shift = key(KeyKind.SHIFT)
        val a = key("a")
        val s = key("s")
        machine.down(3, s.touch.centerX, s.touch.centerY, 0)
        machine.down(1, shift.touch.centerX, shift.touch.centerY, 10)
        machine.down(2, a.touch.centerX, a.touch.centerY, 50)
        // s was typed by the roll when Shift came down; a, held with Shift, is typed before Shift goes up
        assertEquals(listOf(Type(a, "a"), Released(a), TouchEffect.ShiftUp(150), Released(shift)), machine.up(1, 150))
        assertEquals(emptyList<TouchEffect>(), machine.up(2, 200))
    }

    @Test
    fun `a letter just down when Shift lifts is a roll out of a tap on Shift`() {
        val shift = key(KeyKind.SHIFT)
        val a = key("a")
        machine.down(1, shift.touch.centerX, shift.touch.centerY, 0)
        machine.down(2, a.touch.centerX, a.touch.centerY, 30)
        assertEquals(listOf(TouchEffect.ShiftUp(50), Released(shift)), machine.up(1, 50))
        assertEquals(listOf("a"), typed(machine.up(2, 90)))
    }

    @Test
    fun `sliding off the symbols key shows the symbols and types the one released on`() {
        val symbolsKey = key(KeyKind.SYMBOLS)
        machine.down(1, symbolsKey.touch.centerX, symbolsKey.touch.centerY, 0)
        assertEquals(listOf(Released(symbolsKey), TouchEffect.SlideStarted), machine.move(1, symbolsKey.touch.centerX, symbolsKey.touch.centerY - 20f, 30))
        host.shown = symbols
        val at = key("@", symbols)
        assertEquals(listOf(Pressed(at)), machine.move(1, at.touch.centerX, at.touch.centerY, 60))
        assertEquals(listOf(Type(at, "@"), Released(at), TouchEffect.SlideEnded), machine.up(1, 90))
    }

    @Test
    fun `a tap on the symbols key that moves a little keeps the symbols (review, 6 Dec 2026)`() {
        val symbolsKey = key(KeyKind.SYMBOLS)
        machine.down(1, symbolsKey.touch.centerX, symbolsKey.touch.centerY, 0)
        machine.move(1, symbolsKey.touch.centerX + 10f, symbolsKey.touch.centerY, 30)
        host.shown = symbols
        assertEquals(emptyList<TouchEffect>(), machine.move(1, symbolsKey.touch.centerX + 11f, symbolsKey.touch.centerY, 40))
        assertEquals(listOf(Tap(symbolsKey)), machine.up(1, 60))
    }

    @Test
    fun `a tap on the symbols key is a tap`() {
        val symbolsKey = key(KeyKind.SYMBOLS)
        machine.down(1, symbolsKey.touch.centerX, symbolsKey.touch.centerY, 0)
        assertEquals(listOf(Tap(symbolsKey), Released(symbolsKey)), machine.up(1, 50))
    }

    @Test
    fun `a field that goes away drops the gesture, typing nothing`() {
        val e = key("e")
        machine.down(1, e.touch.centerX, e.touch.centerY, 0)
        machine.tick(300)
        assertEquals(listOf(PopupClosed, Released(e)), machine.cancel())
        assertFalse(machine.active)
        assertTrue(machine.up(1, 400).isEmpty())
    }

    @Test
    fun `the symbols' own symbols key is a tap even when the finger drifts (review)`() {
        val more = geometry(PanelKind.SYMBOLS_MORE)
        host.shown = more
        val back = more.keys.first { it.key.kind == KeyKind.SYMBOLS }
        machine.down(1, back.touch.centerX, back.touch.centerY, 0)
        assertTrue(machine.move(1, back.touch.centerX + 15f, back.touch.centerY, 20).isEmpty())
        assertEquals(listOf(Tap(back), Released(back)), machine.up(1, 50))
    }

    @Test
    fun `a dropped gesture lets go of Shift without a tap (review)`() {
        val shift = key(KeyKind.SHIFT)
        machine.down(1, shift.touch.centerX, shift.touch.centerY, 0)
        assertEquals(listOf(TouchEffect.ShiftCanceled, Released(shift)), machine.cancel())
    }

    @Test
    fun `an editing move held repeats at an even pace, never by words`() {
        val editing = Geometry.place(Panels.build(Fixtures.input(kind = PanelKind.EDITING)), 360f, Fixtures.METRICS)
        host.shown = editing
        val left = editing.keys.first { it.key.kind == KeyKind.EDIT && it.key.text == "left" }
        machine.down(1, left.touch.centerX, left.touch.centerY, 0)
        assertEquals(listOf(Repeat(left, false)), machine.tick(400))
        assertEquals(listOf(Repeat(left, false)), machine.tick(2000))
        assertEquals(2050L, machine.nextDeadline())
        assertEquals(listOf(Released(left)), machine.up(1, 2010))
        // Copy doesn't repeat: a tap
        val copy = editing.keys.first { it.key.text == "copy" }
        machine.down(2, copy.touch.centerX, copy.touch.centerY, 3000)
        assertEquals(null, machine.nextDeadline())
        assertEquals(listOf(Tap(copy), Released(copy)), machine.up(2, 3500))
    }

    @Test
    fun `with glide typing a letter moved half a pitch before the long press is a glide, never a popup nor a letter (SPEC 8-5)`() {
        machine.config = machine.config.copy(glide = true)
        val q = key("q")
        val e = key("e")
        assertEquals(listOf(Pressed(q)), machine.down(1, q.touch.centerX, q.touch.centerY, 0))
        // Within half a pitch: still a press
        assertTrue(machine.move(1, q.touch.centerX + 10, q.touch.centerY, 20).isEmpty())
        val started = machine.move(1, e.touch.centerX, e.touch.centerY, 60)
        assertEquals(Released(q), started[0])
        assertTrue(started[1] is TouchEffect.GlideStarted)
        assertTrue(machine.gliding)
        // No long press while gliding; another finger types nothing
        assertTrue(machine.tick(1000).isEmpty())
        assertTrue(machine.down(2, q.touch.centerX, q.touch.centerY, 70).isEmpty())
        assertTrue(machine.move(1, e.touch.centerX + 5, e.touch.centerY, 80).single() is TouchEffect.GlideMoved)
        val ended = machine.up(1, 100).single() as TouchEffect.GlideEnded
        assertEquals(q.touch.centerX to q.touch.centerY, ended.points.first())
        assertEquals(4, ended.points.size)
    }

    @Test
    fun `a glide from Shift says so, a held letter still opens its popup, the space bar stays the trackpad (SPEC 8-5)`() {
        machine.config = machine.config.copy(glide = true)
        val shift = key(KeyKind.SHIFT)
        val a = key("a")
        machine.down(1, shift.touch.centerX, shift.touch.centerY, 0)
        val fromShift = machine.move(1, a.touch.centerX, a.touch.centerY, 40)
        assertEquals(TouchEffect.ShiftCanceled, fromShift[0])
        assertTrue((fromShift.last() as TouchEffect.GlideStarted).fromShift)
        machine.up(1, 60)
        // Held without moving: its popup
        val e = key("e")
        machine.down(2, e.touch.centerX, e.touch.centerY, 100)
        assertTrue(machine.tick(400).any { it is TouchEffect.PopupOpened })
        machine.cancel()
        // The space bar dragged: the trackpad, no glide
        val space = key(KeyKind.SPACE)
        machine.down(3, space.touch.centerX, space.touch.centerY, 500)
        assertTrue(machine.move(3, space.touch.centerX + 40, space.touch.centerY, 520).contains(TouchEffect.TrackpadStarted))
        assertFalse(machine.gliding)
    }

    @Test
    fun `a glide starts on a letter or Shift only, a period moved stays a period (review)`() {
        machine.config = machine.config.copy(glide = true)
        val period = key(".")
        val l = key("l")
        machine.down(1, period.touch.centerX, period.touch.centerY, 0)
        machine.move(1, l.touch.centerX, l.touch.centerY, 40)
        assertFalse(machine.gliding)
        machine.cancel()
    }

    @Test
    fun `Shift held for another finger's keys never glides, nor a second finger while one glides (review)`() {
        machine.config = machine.config.copy(glide = true)
        val shift = key(KeyKind.SHIFT)
        val h = key("h")
        val a = key("a")
        machine.down(1, shift.touch.centerX, shift.touch.centerY, 0)
        machine.down(2, h.touch.centerX, h.touch.centerY, 20)
        machine.up(2, 60)
        // The Shift thumb drifts between the taps
        assertFalse(machine.move(1, a.touch.centerX, a.touch.centerY, 80).any { it is TouchEffect.GlideStarted })
        machine.cancel()
        // A glide on, Shift down before it drifting: still one glide
        machine.down(3, shift.touch.centerX, shift.touch.centerY, 200)
        val e = key("e")
        val q = key("q")
        machine.down(4, q.touch.centerX, q.touch.centerY, 210)
        assertTrue(machine.move(4, e.touch.centerX, e.touch.centerY, 240).any { it is TouchEffect.GlideStarted })
        assertFalse(machine.move(3, a.touch.centerX, a.touch.centerY, 260).any { it is TouchEffect.GlideStarted })
    }

    @Test
    fun `a period moved onto a letter and on is no glide (review - the period was lost)`() {
        machine.config = machine.config.copy(glide = true)
        val period = key(".")
        val l = key("l")
        machine.down(1, period.touch.centerX, period.touch.centerY, 0)
        val effects = machine.move(1, l.touch.centerX, l.touch.centerY, 40) + machine.move(1, l.touch.centerX + 3, l.touch.centerY, 60) + machine.move(1, l.touch.centerX - 20, l.touch.centerY, 80)
        assertFalse(effects.any { it is TouchEffect.GlideStarted })
        assertFalse(machine.gliding)
        machine.cancel()
    }
}
