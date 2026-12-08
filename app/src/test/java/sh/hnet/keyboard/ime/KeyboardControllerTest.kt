package sh.hnet.keyboard.ime

import android.R as AndroidR
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.suggest.SuggestFixtures
import sh.hnet.keyboard.suggest.Suggestion
import sh.hnet.keyboard.suggest.Suggestions
import sh.hnet.keyboard.OneHanded
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.input.Field
import sh.hnet.keyboard.input.KeyHeight
import sh.hnet.keyboard.input.Privacy
import sh.hnet.keyboard.input.ShiftMode
import sh.hnet.keyboard.layout.BubbleMetrics
import sh.hnet.keyboard.layout.Fixtures
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.LanguageChoice
import sh.hnet.keyboard.layout.PanelKind
import sh.hnet.keyboard.layout.PopupMetrics
import sh.hnet.keyboard.ui.ime.keysHeight
import sh.hnet.keyboard.ui.ime.pitch

/** A field the controller types into: its text and selection, and the keys and actions it was sent. */
private class FakeField(text: String = "") : TextTarget {
    val text = StringBuilder(text)
    var start = text.length
    var end = text.length
    val keys = mutableListOf<Int>()
    val metas = mutableListOf<Int>()
    val actions = mutableListOf<Int>()
    var enters = 0
    var reportsText = true

    override fun before(length: Int): CharSequence? = if (reportsText) text.substring(maxOf(0, start - length), start) else null

    override fun after(length: Int): CharSequence? = if (reportsText) text.substring(end, minOf(text.length, end + length)) else null

    override fun around(length: Int): Around? {
        if (!reportsText) return null
        val from = maxOf(0, start - length)
        return Around(text.substring(from, minOf(text.length, end + length)), from, start - from)
    }

    /** The composing word's place in [text], -1 while there is none. */
    var composingStart = -1
    var composingEnd = -1

    override fun commit(text: String) {
        // In place of the composing word where there is one, as Android's commitText
        if (composingStart >= 0) {
            start = composingStart
            end = composingEnd
            composingStart = -1
            composingEnd = -1
        }
        this.text.replace(start, end, text)
        start += text.length
        end = start
    }

    override fun compose(text: String) {
        if (composingStart >= 0) {
            start = composingStart
            end = composingEnd
        }
        this.text.replace(start, end, text)
        composingStart = start
        composingEnd = start + text.length
        start = composingEnd
        end = start
        if (text.isEmpty()) {
            composingStart = -1
            composingEnd = -1
        }
    }

    override fun finishComposing() {
        composingStart = -1
        composingEnd = -1
    }

    override fun composeRegion(start: Int, end: Int) {
        composingStart = start
        composingEnd = end
    }

    override fun deleteBefore(length: Int) {
        text.delete(start - length, start)
        start -= length
        end = start
    }

    override fun key(code: Int, meta: Int) {
        keys += code
        metas += meta
        if (code == KeyEvent.KEYCODE_DEL && start > 0 && start == end) deleteBefore(1)
    }

    override fun keyChars(text: String) = commit(text)

    override fun enter() {
        enters++
    }

    override fun action(id: Int) {
        actions += id
    }

    val menus = mutableListOf<Int>()

    override fun menu(id: Int) {
        menus += id
    }

    override fun select(start: Int, end: Int) {
        this.start = minOf(start, end)
        this.end = maxOf(start, end)
    }

    override fun batch(block: () -> Unit) = block()

    var selectionRequests = 0

    override fun requestSelection(): Boolean {
        selectionRequests++
        return reportsText
    }
}

/** At 1 px per dp on a 360 dp phone, the default height, a 300 ms long press. */
class KeyboardControllerTest {
    private val field = FakeField()
    private var now = 0L
    private var ticks = 0
    private val sounds = mutableListOf<KeyKind>()
    private val feedback = object : Feedback {
        override fun keyDown() = Unit

        override fun longPress() = Unit

        override fun tick() {
            ticks++
        }

        override fun keyUp(kind: KeyKind) {
            sounds += kind
        }
    }
    private val controller = KeyboardController(field, feedback, Fixtures.store, Fixtures.store.keyboardFor("pl"), { now })
    private var pointer = 0L

    init {
        controller.resize(360f, MEASURES)
    }

    private fun start(inputType: Int = TEXT, imeOptions: Int = 0) {
        controller.start(Field.of(inputType, imeOptions), field.start, field.end)
    }

    private fun box(text: String): KeyBox = controller.geometry!!.keys.first { it.key.text.equals(text, ignoreCase = true) && it.key.kind == KeyKind.CHAR }

    private fun edit(command: String): KeyBox = controller.geometry!!.keys.first { it.key.kind == KeyKind.EDIT && it.key.text == command }

    private fun box(kind: KeyKind): KeyBox = controller.geometry!!.keys.first { it.key.kind == kind }

    /** A tap: down and, 50 ms later, up. */
    private fun tap(box: KeyBox) {
        val id = ++pointer
        controller.down(id, box.touch.centerX, box.touch.centerY, now)
        now += 50
        controller.up(id, now)
        now += 100
    }

    /** A finger dragged by [dx], [dy] in steps of 5 px every 50 ms (slow travel: a character per 10 px). */
    private fun drag(id: Long, from: KeyBox, dx: Float, dy: Float = 0f, already: Float = 0f) {
        val count = (maxOf(abs(dx), abs(dy)) / 5f).toInt()
        for (i in 1..count) {
            now += 50
            controller.move(id, from.touch.centerX + already + dx * i / count, from.touch.centerY + dy * i / count, now)
        }
    }

    private fun type(text: String) = text.forEach { c -> if (c == ' ') tap(box(KeyKind.SPACE)) else tap(box(c.toString())) }

    @Test
    fun `a sentence starts with a capital where the field asks`() {
        start()
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
        type("ala ma")
        assertEquals("Ala ma", field.text.toString())
        assertEquals(ShiftMode.OFF, controller.shiftMode)
    }

    @Test
    fun `no capitals where the field doesn't ask, or with the setting off`() {
        start(InputType.TYPE_CLASS_TEXT)
        type("ala")
        assertEquals("ala", field.text.toString())
        controller.update(controller.settings.copy(autoCapitals = false))
        start()
        type(" ok")
        assertEquals("ala ok", field.text.toString())
    }

    @Test
    fun `rolling into the second letter keeps only the first a capital`() {
        start()
        val t = box("t")
        val h = box("h")
        controller.down(1, t.touch.centerX, t.touch.centerY, 0)
        controller.down(2, h.touch.centerX, h.touch.centerY, 30)
        controller.up(1, 60)
        controller.up(2, 90)
        assertEquals("Th", field.text.toString())
    }

    @Test
    fun `two spaces soon after a word type a period and a capital follows`() {
        start()
        type("tak")
        tap(box(KeyKind.SPACE))
        tap(box(KeyKind.SPACE))
        assertEquals("Tak. ", field.text.toString())
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
    }

    @Test
    fun `two spaces far apart stay two spaces`() {
        start()
        type("tak ")
        now += KeyboardController.DOUBLE_SPACE_MS + 1
        tap(box(KeyKind.SPACE))
        assertEquals("Tak  ", field.text.toString())
    }

    @Test
    fun `Delete removes a whole emoji, or the selection`() {
        field.commit("a👍🏽")
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.DELETE))
        assertEquals("a", field.text.toString())
        field.commit("bcd")
        field.select(1, 3)
        controller.selectionChanged(1, 3)
        tap(box(KeyKind.DELETE))
        assertEquals("ad", field.text.toString())
    }

    @Test
    fun `Delete sends the key where the app gives no text`() {
        field.reportsText = false
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.DELETE))
        assertEquals(listOf(KeyEvent.KEYCODE_DEL), field.keys)
    }

    @Test
    fun `a symbol and a space bring the letters back, digits don't`() {
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.SYMBOLS))
        assertEquals(PanelKind.SYMBOLS, controller.panel)
        tap(box("1"))
        tap(box(KeyKind.SPACE))
        assertEquals(PanelKind.SYMBOLS, controller.panel)
        tap(box("!"))
        tap(box(KeyKind.SPACE))
        assertEquals(PanelKind.LETTERS, controller.panel)
        assertEquals("1 ! ", field.text.toString())
    }

    @Test
    fun `a slide from the symbols key types the symbol and comes back`() {
        start(InputType.TYPE_CLASS_TEXT)
        val symbols = box(KeyKind.SYMBOLS)
        controller.down(1, symbols.touch.centerX, symbols.touch.centerY, 0)
        controller.move(1, symbols.touch.centerX, symbols.touch.centerY - 20f, 20)
        assertEquals(PanelKind.SYMBOLS, controller.panel)
        val at = box("@")
        controller.move(1, at.touch.centerX, at.touch.centerY, 40)
        controller.up(1, 60)
        assertEquals("@", field.text.toString())
        assertEquals(PanelKind.LETTERS, controller.panel)
    }

    @Test
    fun `the action key performs the field's action, or types a new line`() {
        start(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND)
        tap(box(KeyKind.ACTION))
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), field.actions)
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        tap(box(KeyKind.ACTION))
        assertEquals("\n", field.text.toString())
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.ACTION))
        assertEquals(1, field.enters)
    }

    @Test
    fun `a held action key types a new line where the field wants Send`() {
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_SEND)
        val action = box(KeyKind.ACTION)
        controller.down(1, action.touch.centerX, action.touch.centerY, 0)
        controller.tick(300)
        assertNotNull(controller.popup)
        controller.up(1, 400)
        assertEquals("\n", field.text.toString())
        assertTrue(field.actions.isEmpty())
    }

    @Test
    fun `a held letter types its first choice on release`() {
        start(InputType.TYPE_CLASS_TEXT)
        val e = box("e")
        controller.down(1, e.touch.centerX, e.touch.centerY, 0)
        controller.tick(300)
        assertNull(controller.preview)
        controller.up(1, 400)
        assertEquals("ę", field.text.toString())
        assertNull(controller.popup)
    }

    @Test
    fun `a number field shows its keypad, a date field's letters lead back to it`() {
        start(InputType.TYPE_CLASS_NUMBER)
        assertEquals(PanelKind.KEYPAD, controller.panel)
        start(InputType.TYPE_CLASS_DATETIME)
        tap(box(KeyKind.LETTERS))
        assertEquals(PanelKind.LETTERS, controller.panel)
        tap(box(KeyKind.SYMBOLS))
        assertEquals(PanelKind.KEYPAD, controller.panel)
    }

    @Test
    fun `a terminal gets key events`() {
        start(InputType.TYPE_NULL)
        type("ls")
        tap(box(KeyKind.DELETE))
        tap(box(KeyKind.ACTION))
        assertEquals("l", field.text.toString())
        assertEquals(listOf(KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER), field.keys)
    }

    @Test
    fun `the held space bar moves the cursor by characters, a second finger selects`() {
        field.commit("abcdef")
        start(InputType.TYPE_CLASS_TEXT)
        val space = box(KeyKind.SPACE)
        controller.down(1, space.touch.centerX, space.touch.centerY, now)
        now += 300
        controller.tick(now)
        assertTrue(controller.trackpad)
        drag(1, space, -30f)
        assertEquals(3, field.start)
        assertTrue(ticks > 0)
        controller.down(2, 20f, 20f, now)
        drag(1, space, -20f, already = -30f)
        assertEquals(1, field.start)
        assertEquals(3, field.end)
        controller.up(2, now)
        controller.up(1, now)
        assertFalse(controller.trackpad)
        assertEquals("abcdef", field.text.toString())
    }

    @Test
    fun `the trackpad uses arrow keys where the app gives no text, and lines in a field of several lines`() {
        field.commit("abc")
        field.reportsText = false
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val space = box(KeyKind.SPACE)
        controller.down(1, space.touch.centerX, space.touch.centerY, now)
        drag(1, space, -20f)
        drag(1, space, 0f, -30f, already = -20f)
        controller.up(1, now)
        assertTrue(KeyEvent.KEYCODE_DPAD_LEFT in field.keys)
        assertTrue(KeyEvent.KEYCODE_DPAD_UP in field.keys)
        assertTrue(field.keys.all { it == KeyEvent.KEYCODE_DPAD_LEFT || it == KeyEvent.KEYCODE_DPAD_UP })
    }

    @Test
    fun `the trackpad sends no lines in one line, and no arrow past the text's edge (review, 6 Dec 2026)`() {
        field.commit("abc")
        field.reportsText = false
        start(InputType.TYPE_CLASS_TEXT)
        val space = box(KeyKind.SPACE)
        controller.down(1, space.touch.centerX, space.touch.centerY, now)
        drag(1, space, 0f, -60f)
        controller.up(1, now)
        assertTrue(KeyEvent.KEYCODE_DPAD_UP !in field.keys)
        // At the start of a field of several lines: neither up nor left (they'd move the focus away)
        val empty = FakeField()
        val other = KeyboardController(empty, feedback, Fixtures.store, Fixtures.store.keyboardFor("pl"), { now })
        other.resize(360f, MEASURES)
        other.start(Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 0), -1, -1)
        val bar = other.geometry!!.keys.first { it.key.kind == KeyKind.SPACE }
        other.down(1, bar.touch.centerX, bar.touch.centerY, now)
        for (step in 1..12) {
            now += 50
            other.move(1, bar.touch.centerX - step * 5f, bar.touch.centerY - step * 5f, now)
        }
        other.up(1, now)
        assertEquals(emptyList<Int>(), empty.keys)
    }

    @Test
    fun `a restart by Android takes the field's selection now, not its first one (review, 6 Dec 2026)`() {
        start(InputType.TYPE_CLASS_TEXT)
        type("hello")
        // A rotation: the EditorInfo of the field's start, everything selected then; the app's report comes after
        controller.start(Field.of(InputType.TYPE_CLASS_TEXT, 0), 0, 5, restarting = true)
        assertEquals(1, field.selectionRequests)
        assertFalse(controller.canCopy)
        controller.selectionChanged(field.start, field.end)
        assertFalse(controller.canCopy)
        tap(box(KeyKind.DELETE))
        assertEquals("hell", field.text.toString())
    }

    @Test
    fun `a visible password copies and previews, a hidden one doesn't (review, 6 Dec 2026)`() {
        field.commit("abc")
        controller.start(Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0), 0, 3)
        assertTrue(controller.canCopy)
        controller.start(Field.of(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0), 0, 3)
        assertFalse(controller.canCopy)
    }

    @Test
    fun `Shift held while typing gives capitals and turns off`() {
        start(InputType.TYPE_CLASS_TEXT)
        val shift = box(KeyKind.SHIFT)
        controller.down(100, shift.touch.centerX, shift.touch.centerY, now)
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
        tap(box("a"))
        tap(box("b"))
        controller.up(100, now)
        tap(box("c"))
        assertEquals("ABc", field.text.toString())
        assertEquals(ShiftMode.OFF, controller.shiftMode)
    }

    @Test
    fun `Shift let go before the letter it holds still gives the capital (review, 6 Dec 2026)`() {
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        // At the sentence's start (automatic Once): Shift down, t down, Shift up, t up
        val shift = box(KeyKind.SHIFT)
        val t = box("t")
        controller.down(100, shift.touch.centerX, shift.touch.centerY, now)
        controller.down(101, t.touch.centerX, t.touch.centerY, now + 20)
        controller.up(100, now + 120)
        controller.up(101, now + 140)
        now += 300
        assertEquals("T", field.text.toString())
        assertEquals(ShiftMode.OFF, controller.shiftMode)
        // Caps lock stays on through the same order
        tap(shift)
        tap(shift)
        assertEquals(ShiftMode.LOCKED, controller.shiftMode)
        controller.down(102, shift.touch.centerX, shift.touch.centerY, now)
        controller.down(103, t.touch.centerX, t.touch.centerY, now + 20)
        controller.up(102, now + 120)
        controller.up(103, now + 140)
        now += 300
        assertEquals("TT", field.text.toString())
        assertEquals(ShiftMode.LOCKED, controller.shiftMode)
        // A tap on Shift rolled straight into a letter turns Caps lock off, the letter small (review)
        controller.down(104, shift.touch.centerX, shift.touch.centerY, now)
        controller.down(105, t.touch.centerX, t.touch.centerY, now + 30)
        controller.up(104, now + 50)
        controller.up(105, now + 90)
        assertEquals("TTt", field.text.toString())
        assertEquals(ShiftMode.OFF, controller.shiftMode)
    }

    @Test
    fun `the preview shows what will be typed, never in a password`() {
        start()
        val a = box("a")
        controller.down(1, a.touch.centerX, a.touch.centerY, 0)
        assertEquals("A", controller.preview?.text)
        controller.up(1, 50)
        val shown = controller.preview!!
        assertFalse(shown.held)
        controller.dropPreview(shown)
        assertNull(controller.preview)
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        controller.down(2, a.touch.centerX, a.touch.centerY, 100)
        assertNull(controller.preview)
    }

    @Test
    fun `the space bar says why nothing is learned`() {
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertEquals(Privacy.PASSWORD, controller.privacy)
        controller.locked = true
        start(InputType.TYPE_CLASS_TEXT)
        assertEquals(Privacy.LOCKED, controller.privacy)
        start(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertEquals(Privacy.NO_LEARNING, controller.privacy)
    }

    @Test
    fun `a field going away drops the gesture, nothing typed`() {
        start(InputType.TYPE_CLASS_TEXT)
        val a = box("a")
        controller.down(1, a.touch.centerX, a.touch.centerY, 0)
        controller.finish()
        controller.up(1, 50)
        assertEquals("", field.text.toString())
        assertTrue(controller.pressed.isEmpty())
    }

    @Test
    fun `the same field restarted by its app keeps Caps lock and the symbols`() {
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.SHIFT))
        tap(box(KeyKind.SHIFT))
        assertEquals(ShiftMode.LOCKED, controller.shiftMode)
        tap(box(KeyKind.SYMBOLS))
        controller.start(Field.of(InputType.TYPE_CLASS_TEXT, 0), field.start, field.end, restarting = true)
        assertEquals(PanelKind.SYMBOLS, controller.panel)
        assertEquals(ShiftMode.LOCKED, controller.shiftMode)
        controller.start(Field.of(InputType.TYPE_CLASS_NUMBER, 0), field.start, field.end, restarting = true)
        assertEquals(PanelKind.KEYPAD, controller.panel)
    }

    @Test
    fun `Shift turned off stays off when the app reports the same place again`() {
        start()
        type("hi.")
        tap(box(KeyKind.SPACE))
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
        tap(box(KeyKind.SHIFT))
        assertEquals(ShiftMode.OFF, controller.shiftMode)
        // The report of the space arrives late
        controller.selectionChanged(field.start, field.end)
        assertEquals(ShiftMode.OFF, controller.shiftMode)
    }

    @Test
    fun `Delete right after typing over a selection deletes what was typed`() {
        field.commit("abcd")
        start(InputType.TYPE_CLASS_TEXT)
        field.select(1, 3)
        controller.selectionChanged(1, 3)
        tap(box("x"))
        // No report from the app yet
        tap(box(KeyKind.DELETE))
        assertEquals("ad", field.text.toString())
    }

    @Test
    fun `a space after the cursor moved elsewhere is not a double space`() {
        field.commit("word ")
        start(InputType.TYPE_CLASS_TEXT)
        type("hi ")
        // A tap elsewhere a moment later (the app's late reports of typing come within a second)
        now += 2000
        field.select(5, 5)
        controller.selectionChanged(5, 5)
        tap(box(KeyKind.SPACE))
        assertEquals("word  hi ", field.text.toString())
    }

    @Test
    fun `the trackpad ignores its own late reports and sets Shift where it ends`() {
        field.commit("Tak. ab")
        start()
        assertEquals(ShiftMode.OFF, controller.shiftMode)
        val space = box(KeyKind.SPACE)
        controller.down(1, space.touch.centerX, space.touch.centerY, now)
        now += 300
        controller.tick(now)
        drag(1, space, -10f)
        assertEquals(6, field.start)
        // The report of an older move comes in: the cursor isn't put back
        controller.selectionChanged(7, 7)
        drag(1, space, -10f, already = -10f)
        assertEquals(5, field.start)
        controller.up(1, now)
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
    }

    @Test
    fun `a popup cell is as wide as its word`() {
        start(InputType.TYPE_CLASS_PHONE)
        controller.labelWidth = { if (it == "@wait") 60f else 0f }
        val pause = box(KeyKind.PAUSE)
        val layout = controller.popup(pause)!!
        assertEquals(76f, layout.cells[0][0].width, 0.01f)
    }

    @Test
    fun `the Editing tool opens the editing panel and ABC goes back where it came from`() {
        start(InputType.TYPE_CLASS_NUMBER)
        controller.toggleEditing()
        assertEquals(PanelKind.EDITING, controller.panel)
        tap(box(KeyKind.LETTERS))
        assertEquals(PanelKind.KEYPAD, controller.panel)
        controller.toggleEditing()
        controller.toggleEditing()
        assertEquals(PanelKind.KEYPAD, controller.panel)
    }

    @Test
    fun `the editing panel's moves are the field's keys, Select adds Shift`() {
        field.commit("ab")
        field.select(1, 1)
        start(InputType.TYPE_CLASS_TEXT)
        controller.toggleEditing()
        tap(edit("left"))
        tap(edit("select"))
        assertTrue(controller.selectMode)
        tap(edit("text_end"))
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MOVE_END), field.keys)
        assertEquals(listOf(0, KeyEvent.META_SHIFT_ON or KeyEvent.META_CTRL_ON), field.metas)
        tap(box(KeyKind.LETTERS))
        assertFalse(controller.selectMode)
    }

    @Test
    fun `Copy and Cut need a selection, Paste and Select all don't`() {
        field.commit("abc")
        start(InputType.TYPE_CLASS_TEXT)
        controller.toggleEditing()
        tap(edit("copy"))
        tap(edit("paste"))
        tap(edit("select_all"))
        assertFalse(controller.hasSelection)
        controller.selectionChanged(0, 3)
        assertTrue(controller.hasSelection)
        tap(edit("cut"))
        assertEquals(listOf(AndroidR.id.paste, AndroidR.id.selectAll, AndroidR.id.cut), field.menus)
    }

    @Test
    fun `no arrow past the text's edge, where it would move the focus away`() {
        field.commit("ab")
        start(InputType.TYPE_CLASS_TEXT)
        controller.toggleEditing()
        tap(edit("right"))
        tap(edit("down"))
        tap(edit("text_end"))
        assertTrue(field.keys.isEmpty())
        tap(edit("left"))
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_LEFT), field.keys)
    }

    @Test
    fun `Copy and Cut do nothing in a password, and a disabled key doesn't press`() {
        field.commit("abc")
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        controller.toggleEditing()
        controller.selectionChanged(0, 3)
        assertFalse(controller.canCopy)
        val copy = edit("copy")
        controller.down(100, copy.touch.centerX, copy.touch.centerY, now)
        assertTrue(controller.pressed.isEmpty())
        controller.up(100, now + 50)
        assertTrue(field.menus.isEmpty())
    }

    @Test
    fun `Shift follows a held editing move once the finger lifts`() {
        field.commit("Tak. ab")
        start()
        assertEquals(ShiftMode.OFF, controller.shiftMode)
        controller.toggleEditing()
        val left = edit("left")
        controller.down(100, left.touch.centerX, left.touch.centerY, now)
        // The field moved the cursor before "ab" and reports it while the finger is still down
        field.select(5, 5)
        controller.selectionChanged(5, 5)
        assertEquals(ShiftMode.OFF, controller.shiftMode)
        controller.up(100, now + 50)
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
    }

    @Test
    fun `the symbols' way back to the letters survives the editing panel`() {
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.SYMBOLS))
        tap(box("@"))
        controller.toggleEditing()
        controller.toggleEditing()
        assertEquals(PanelKind.SYMBOLS, controller.panel)
        tap(box(KeyKind.SPACE))
        assertEquals(PanelKind.LETTERS, controller.panel)
    }

    @Test
    fun `one-handed keys sit at their side with the free column beside them, and are kept`() {
        var kept: OneHanded? = null
        controller.onOneHanded = { kept = it }
        start(InputType.TYPE_CLASS_TEXT)
        controller.toggleOneHanded()
        assertEquals(OneHanded(on = true, side = Side.RIGHT), kept)
        val keys = controller.geometry!!.keys
        assertEquals(60f, keys.minOf { it.touch.left }, 0.01f)
        assertEquals(0f..60f, controller.sideColumn)
        controller.switchSide()
        assertEquals(Side.LEFT, kept?.side)
        assertEquals(300f, controller.geometry!!.keys.maxOf { it.touch.right }, 0.01f)
        controller.fullWidth()
        assertEquals(OneHanded(on = false, side = Side.LEFT), kept)
        assertNull(controller.sideColumn)
        assertEquals(360f, controller.geometry!!.keys.maxOf { it.touch.right }, 0.01f)
    }

    @Test
    fun `the editing panel is mirrored for the left hand`() {
        controller.restore(OneHanded(on = true, side = Side.LEFT))
        start(InputType.TYPE_CLASS_TEXT)
        controller.toggleEditing()
        assertEquals(KeyKind.EDIT, controller.rows.last().keys.first().kind)
        assertEquals(KeyKind.LETTERS, controller.rows.last().keys.last().kind)
    }

    @Test
    fun `a large screen splits the letters, centers a keypad and has no one-handed mode`() {
        controller.restore(OneHanded(on = true))
        controller.resize(840f, MEASURES.copy(largeScreen = true))
        start(InputType.TYPE_CLASS_TEXT)
        assertNull(controller.sideColumn)
        assertNull(controller.hit(420f, 100f))
        assertEquals(2, controller.geometry!!.keys.count { it.key.kind == KeyKind.SPACE })
        start(InputType.TYPE_CLASS_NUMBER)
        val keys = controller.geometry!!.keys
        assertEquals(120f, keys.minOf { it.touch.left }, 0.01f)
        assertEquals(720f, keys.maxOf { it.touch.right }, 0.01f)
    }

    @Test
    fun `split halves fit a screen just 600 wide with a gap, and reach its sides`() {
        controller.resize(600f, MEASURES.copy(largeScreen = true))
        start(InputType.TYPE_CLASS_TEXT)
        val keys = controller.geometry!!.keys
        val t = keys.first { it.key.text == "t" }
        val y = keys.first { it.key.text == "y" }
        assertTrue(y.visual.left - t.visual.right >= 56f)
        assertEquals("q", controller.hit(1f, t.touch.centerY)?.key?.text)
        assertEquals("p", controller.hit(599f, t.touch.centerY)?.key?.text)
    }

    @Test
    fun `the editing panel follows a fold and is mirrored again on the phone screen`() {
        controller.restore(OneHanded(on = true, side = Side.LEFT))
        start(InputType.TYPE_CLASS_TEXT)
        controller.toggleEditing()
        controller.resize(840f, MEASURES.copy(largeScreen = true))
        assertEquals(KeyKind.LETTERS, controller.rows.last().keys.first().kind)
        controller.resize(360f, MEASURES)
        assertEquals(KeyKind.LETTERS, controller.rows.last().keys.last().kind)
    }

    @Test
    fun `Android's switch to the next language changes the keys, the space bar's name and the long-press letters`() {
        controller.useKeyboards(Fixtures.store.keyboards(listOf(LanguageChoice("pl"), LanguageChoice("en")), phone = "pl"))
        start(InputType.TYPE_CLASS_TEXT)
        assertEquals("Polski", controller.spaceName)
        controller.selectLanguage("en")
        assertEquals("English (US) + Polski", controller.spaceName)
        // English typed together with Polski has the Polish letters first (owner, 4 Dec 2026)
        assertEquals("ą", box("a").key.popup.rows[0][0].text)
        controller.selectLanguage("pl")
        assertEquals("pl", controller.keyboard.tag)
    }

    @Test
    fun `a language chosen through Android is reported for the app, one applied for an app is not (SPEC 3-11)`() {
        val chosen = mutableListOf<String>()
        val switched = mutableListOf<String>()
        controller.onLanguageChosen = { chosen += it }
        controller.onKeyboard = { switched += it.tag }
        controller.useKeyboards(Fixtures.store.keyboards(listOf(LanguageChoice("pl"), LanguageChoice("en")), phone = "pl"))
        start(InputType.TYPE_CLASS_TEXT)
        controller.selectLanguage("en")
        assertEquals(listOf("en"), chosen)
        // The service applies an app's remembered language: Android hears of it, nothing is remembered again
        controller.chooseLanguage("pl")
        assertEquals("pl", controller.keyboard.tag)
        assertEquals(listOf("pl"), switched)
        assertEquals(listOf("en"), chosen)
        // A language no longer on the list: nothing changes
        controller.chooseLanguage("de")
        assertEquals("pl", controller.keyboard.tag)
        // Once Android's answer to the app's language is over, the user's next switch is remembered too
        now += 2_000
        controller.selectLanguage("en")
        assertEquals(listOf("en", "en"), chosen)
    }

    @Test
    fun `the password manager's offers show while the field is empty (SPEC 6-8, owner 6 Dec 2026)`() {
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertFalse(controller.autofillShown)
        controller.autofill(2)
        assertTrue(controller.autofillShown)
        type("a")
        controller.selectionChanged(field.start, field.end)
        assertFalse(controller.autofillShown)
        tap(box(KeyKind.DELETE))
        controller.selectionChanged(field.start, field.end)
        assertTrue(controller.autofillShown)
        // A field with text from the start: the suggestions or tools, not the offers
        field.text.append("login")
        field.start = 5
        field.end = 5
        start(InputType.TYPE_CLASS_TEXT)
        assertFalse(controller.autofillShown)
        // All of it selected: the field still has text (review)
        field.start = 0
        controller.selectionChanged(0, 5)
        assertFalse(controller.autofillShown)
        controller.autofill(0)
        assertFalse(controller.autofillShown)
    }

    @Test
    fun `Android's own language switch picks the keyboard, without telling Android back`() {
        val switched = mutableListOf<String>()
        controller.onKeyboard = { switched += it.tag }
        controller.useKeyboards(Fixtures.store.keyboards(listOf(LanguageChoice("pl"), LanguageChoice("en")), phone = "pl"))
        controller.selectLanguage("en")
        assertEquals("en", controller.keyboard.tag)
        controller.selectLanguage("de")
        assertEquals("en", controller.keyboard.tag)
        assertTrue(switched.isEmpty())
    }

    @Test
    fun `Android's late answer to a switch doesn't flip the keyboard back`() {
        controller.useKeyboards(Fixtures.store.keyboards(listOf(LanguageChoice("pl"), LanguageChoice("en")), phone = "pl"))
        start(InputType.TYPE_CLASS_TEXT)
        controller.chooseLanguage("en")
        controller.chooseLanguage("pl")
        // The answer to the first switch comes after the second
        controller.selectLanguage("en")
        assertEquals("pl", controller.keyboard.tag)
        controller.selectLanguage("pl")
        now += 2000
        controller.selectLanguage("en")
        assertEquals("en", controller.keyboard.tag)
    }

    @Test
    fun `a space, a language switch and a space are not a double space`() {
        controller.useKeyboards(Fixtures.store.keyboards(listOf(LanguageChoice("pl"), LanguageChoice("en")), phone = "pl"))
        start(InputType.TYPE_CLASS_TEXT)
        type("ok ")
        controller.selectLanguage("en")
        tap(box(KeyKind.SPACE))
        assertEquals("ok  ", field.text.toString())
    }

    @Test
    fun `a keyboard gone from the list falls back to the first, and Android hears of it`() {
        val switched = mutableListOf<String>()
        controller.onKeyboard = { switched += it.tag }
        controller.useKeyboards(Fixtures.store.keyboards(listOf(LanguageChoice("pl"), LanguageChoice("en")), phone = "pl"))
        controller.selectLanguage("en")
        controller.useKeyboards(Fixtures.store.keyboards(listOf(LanguageChoice("pl")), phone = "pl"))
        assertEquals("pl", controller.keyboard.tag)
        assertEquals(listOf("pl"), switched)
    }

    @Test
    fun `the keys follow the settings at once`() {
        start(InputType.TYPE_CLASS_TEXT)
        assertEquals(4, controller.rows.size)
        controller.update(controller.settings.copy(numberRow = true, keyPreview = false, longPressMs = 500))
        assertEquals(5, controller.rows.size)
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), controller.rows[0].keys.map { it.text })
        val e = box("e")
        controller.down(100, e.touch.centerX, e.touch.centerY, 0)
        assertNull(controller.preview)
        controller.tick(300)
        assertNull(controller.popup)
        controller.tick(500)
        assertNotNull(controller.popup)
        controller.up(100, 600)
    }

    @Test
    fun `keys sound on up, Shift's tap and each repeat too, a disabled Copy not`() {
        start(InputType.TYPE_CLASS_TEXT)
        tap(box("a"))
        tap(box(KeyKind.SHIFT))
        assertEquals(listOf(KeyKind.CHAR, KeyKind.SHIFT), sounds)
        sounds.clear()
        val delete = box(KeyKind.DELETE)
        controller.down(100, delete.touch.centerX, delete.touch.centerY, 0)
        controller.tick(400)
        controller.tick(450)
        controller.up(100, 460)
        assertEquals(listOf(KeyKind.DELETE, KeyKind.DELETE), sounds)
        sounds.clear()
        controller.toggleEditing()
        tap(edit("copy"))
        assertTrue(sounds.isEmpty())
    }

    @Test
    fun `a settings change drops the gesture in progress`() {
        start(InputType.TYPE_CLASS_TEXT)
        val a = box("a")
        controller.down(100, a.touch.centerX, a.touch.centerY, 0)
        controller.update(controller.settings.copy(numberRow = true))
        controller.up(100, 50)
        assertEquals("", field.text.toString())
    }

    @Test
    fun `split off keeps a large screen's letters whole and centered`() {
        controller.resize(840f, MEASURES.copy(largeScreen = true))
        start(InputType.TYPE_CLASS_TEXT)
        assertEquals(2, controller.geometry!!.keys.count { it.key.kind == KeyKind.SPACE })
        controller.update(controller.settings.copy(split = false))
        val keys = controller.geometry!!.keys
        assertEquals(1, keys.count { it.key.kind == KeyKind.SPACE })
        assertEquals(120f, keys.minOf { it.touch.left }, 0.01f)
    }

    @Test
    fun `the three heights give the keyboard's heights (owner, 7 Dec 2026, SPEC 2-4 had five)`() {
        start(InputType.TYPE_CLASS_TEXT)
        // The keys area as the window sizes it, and the 48 dp strip
        assertEquals(listOf(272f, 288f, 304f), KeyHeight.entries.map { keysHeight(controller, pitch(it, short = false)).value + 48f })
        // A phone in landscape: 0.75 of the pitch (owner, 7 Dec 2026; SPEC 10-1 had 0.7)
        assertEquals(43.5f, pitch(KeyHeight.MEDIUM, short = true).value, 0.001f)
        // The glyphs: their own sizes at each orientation's Medium, scaled with the keys' height (10 dp between rows in portrait, 4 in landscape)
        val density = androidx.compose.ui.unit.Density(1f)
        fun scale(height: KeyHeight, short: Boolean) = sh.hnet.keyboard.ui.ime.keyboardMeasures(density, pitch(height, short), androidx.compose.ui.unit.Dp(40f), large = false, short = short).glyphScale
        assertEquals(1f, scale(KeyHeight.MEDIUM, false), 0.001f)
        assertEquals(1f, scale(KeyHeight.MEDIUM, true), 0.001f)
        assertEquals(44f / 48f, scale(KeyHeight.SHORT, false), 0.001f)
        assertEquals(52f / 48f, scale(KeyHeight.TALL, false), 0.001f)
        assertEquals(36.5f / 39.5f, scale(KeyHeight.SHORT, true), 0.001f)
    }

    // Suggestions (stage 2c)

    private fun suggesting(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        controller.suggesterFor = { SuggestFixtures.polishAlone }
        start(inputType)
    }

    @Test
    fun `the word being typed is composing text, with its suggestions`() {
        suggesting()
        type("kot")
        assertEquals("kot", field.text.toString())
        assertEquals(0, field.composingStart)
        assertEquals("kot", controller.suggestions.typed)
        assertEquals(Suggestion("kot", Suggestion.Kind.TYPED), controller.suggestions.middle)
        // Delete shortens it, the suggestions follow
        tap(box(KeyKind.DELETE))
        assertEquals("ko", field.text.toString())
        assertEquals("ko", controller.suggestions.typed)
        tap(box(KeyKind.DELETE))
        tap(box(KeyKind.DELETE))
        assertEquals("", field.text.toString())
        assertEquals(Suggestions.NONE, controller.suggestions)
        assertEquals(-1, field.composingStart)
    }

    @Test
    fun `space puts the correction in, Delete right after brings the typed word back for good (SPEC 6-3)`() {
        suggesting()
        type("zolw ")
        assertEquals("żółw ", field.text.toString())
        assertEquals(Undo("zolw", "żółw", " "), controller.undo)
        assertEquals(-1, field.composingStart)
        tap(box(KeyKind.DELETE))
        assertEquals("zolw ", field.text.toString())
        assertNull(controller.undo)
        // Not corrected again in this field
        type("zolw ")
        assertEquals("zolw zolw ", field.text.toString())
    }

    @Test
    fun `punctuation ends the word and corrects it too, the undo offer keeps the punctuation`() {
        suggesting()
        type("sie")
        tap(box("."))
        assertEquals("się.", field.text.toString())
        assertEquals(Undo("sie", "się", "."), controller.undo)
        // The next character typed ends the offer
        tap(box(KeyKind.SPACE))
        assertNull(controller.undo)
    }

    @Test
    fun `a picked suggestion comes with a space, and punctuation goes before it (SPEC 6-2)`() {
        suggesting()
        type("dzi")
        controller.pick(Suggestion("dzień", Suggestion.Kind.ALTERNATIVE))
        assertEquals("dzień ", field.text.toString())
        tap(box("."))
        assertEquals("dzień. ", field.text.toString())
        // The typed word picked from the left slot is kept, and not corrected afterwards here
        type("zolw")
        controller.pick(Suggestion("zolw", Suggestion.Kind.TYPED))
        type("zolw ")
        assertEquals("dzień. zolw zolw ", field.text.toString())
    }

    @Test
    fun `the undo slot puts the typed word back`() {
        suggesting()
        type("zolw ")
        controller.pick(Suggestion("zolw", Suggestion.Kind.TYPED))
        assertEquals("zolw ", field.text.toString())
    }

    @Test
    fun `the cursor moved elsewhere leaves the word as typed`() {
        suggesting()
        type("zolw")
        now += 2000
        controller.selectionChanged(0, 0)
        assertEquals(-1, field.composingStart)
        assertEquals(Suggestions.NONE, controller.suggestions)
        assertEquals("zolw", field.text.toString())
    }

    @Test
    fun `no composing in a password, no correction in an address`() {
        suggesting(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        type("zolw ")
        assertEquals("zolw ", field.text.toString())
        assertEquals(Suggestions.NONE, controller.suggestions)
        suggesting(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        type("zolw")
        // Suggested, never put in
        assertEquals("zolw", controller.suggestions.typed)
        assertNull(controller.suggestions.correction)
        tap(box(KeyKind.SPACE))
        assertEquals("zolw zolw ", field.text.toString())
    }

    @Test
    fun `the app's late reports of the keyboard's own edits move no cursor (review)`() {
        suggesting()
        type("ko")
        // The report for "k" arrives after "o" was typed
        controller.selectionChanged(1, 1)
        type("t")
        assertEquals("kot", field.text.toString())
        assertEquals(0, field.composingStart)
        assertEquals("kot", controller.suggestions.typed)
        // Space after a correction: the commit's report (between the word and its space) keeps the undo offer
        type("a")
        tap(box(KeyKind.DELETE))
        type("x")
        tap(box(KeyKind.DELETE))
        controller.selectionChanged(3, 3)
        // The app caught up: a report elsewhere is a cursor moved
        controller.selectionChanged(1, 1)
        assertEquals(-1, field.composingStart)
        assertEquals(Suggestions.NONE, controller.suggestions)
    }

    @Test
    fun `reports of a typo, Delete and a retype come in order without ending the word (review)`() {
        suggesting()
        type("ko")
        type("a")
        tap(box(KeyKind.DELETE))
        type("x")
        // The app lagging: "k", "o", "a", the Delete, "x"
        for (place in listOf(1, 2, 3, 2, 3)) controller.selectionChanged(place, place)
        assertEquals(0, field.composingStart)
        assertEquals("kox", controller.suggestions.typed)
    }

    @Test
    fun `an app that rewrites its text is followed after its first report (review)`() {
        suggesting()
        type("ok")
        // The app cleared the field itself (a chat sent): a report the keyboard never expected
        field.text.clear()
        field.start = 0
        field.end = 0
        field.composingStart = -1
        controller.selectionChanged(0, 0)
        assertEquals(Suggestions.NONE, controller.suggestions)
        type("hi")
        assertEquals("hi", field.text.toString())
        assertEquals(0, field.composingStart)
    }

    @Test
    fun `the undo offer survives the reports of the correction and its space (review)`() {
        suggesting()
        type("zolw ")
        // The correction's report (after "żółw"), then the space's
        controller.selectionChanged(4, 4)
        controller.selectionChanged(5, 5)
        assertEquals(Undo("zolw", "żółw", " "), controller.undo)
    }

    @Test
    fun `space right after a picked suggestion is its space, not a second one (review)`() {
        suggesting()
        type("dzi")
        controller.pick(Suggestion("dzień", Suggestion.Kind.ALTERNATIVE))
        tap(box(KeyKind.SPACE))
        assertEquals("dzień ", field.text.toString())
        // Suggestions for an earlier form of the word aren't put in
        type("ko")
        val stale = controller.suggestions
        assertEquals("ko", stale.typed)
    }

    @Test
    fun `the strip stays the suggestions' between words, the tools until the next letter (owner, 6 Dec 2026)`() {
        suggesting()
        assertTrue(controller.offersSuggestions)
        controller.toolsShown = true
        type("ko ")
        assertFalse(controller.toolsShown)
        controller.toolsShown = true
        tap(box(KeyKind.SPACE))
        assertTrue(controller.toolsShown)
        suggesting(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertFalse(controller.offersSuggestions)
    }

    @Test
    fun `a word right before the cursor is taken up again by typing or Delete (owner, 6 Dec 2026)`() {
        // Begun on another keyboard
        field.commit("kot")
        suggesting()
        type("a")
        assertEquals("kota", field.text.toString())
        assertEquals(0, field.composingStart)
        assertEquals("kota", controller.suggestions.typed)
        // Delete after a word in the field
        type(" ")
        field.commit("zolw")
        controller.selectionChanged(field.start, field.end)
        tap(box(KeyKind.DELETE))
        assertEquals("kota zol", field.text.toString())
        assertEquals("zol", controller.suggestions.typed)
        // Punctuation after a word leaves it as it is
        val other = FakeField()
        other.commit("zolw")
        val keyboard = KeyboardController(other, feedback, Fixtures.store, Fixtures.store.keyboardFor("pl"), { now })
        keyboard.resize(360f, MEASURES)
        keyboard.suggesterFor = { SuggestFixtures.polishAlone }
        keyboard.start(Field.of(InputType.TYPE_CLASS_TEXT, 0), 4, 4)
        val period = keyboard.geometry!!.keys.first { it.key.text == "." }
        keyboard.down(1, period.touch.centerX, period.touch.centerY, now)
        keyboard.up(1, now + 50)
        assertEquals("zolw.", other.text.toString())
        // Not in the middle of a word
        assertEquals(Suggestions.NONE, keyboard.suggestions)
    }

    @Test
    fun `a word is taken up where the app says the cursor is`() {
        field.commit("zol")
        controller.suggesterFor = { SuggestFixtures.polishAlone }
        // The keyboard's own idea of the place is off; the app's text says where the cursor is
        controller.start(Field.of(InputType.TYPE_CLASS_TEXT, 0), 0, 0)
        type("w")
        assertEquals("zolw", field.text.toString())
        assertEquals(0, field.composingStart)
        assertEquals("żółw", controller.suggestions.correction)
        tap(box(KeyKind.SPACE))
        assertEquals("żółw ", field.text.toString())
    }

    @Test
    fun `the app's report of a word taken up doesn't end it (owner's test, 6 Dec 2026)`() {
        field.commit("kot")
        suggesting()
        type("a")
        // The report of the taken-up region (the cursor where it was), then of the letter
        controller.selectionChanged(3, 3)
        controller.selectionChanged(4, 4)
        assertEquals(0, field.composingStart)
        assertEquals("kota", controller.suggestions.typed)
        type("ch")
        assertEquals("kotach", controller.suggestions.typed)
        // Delete after a word: the same
        tap(box(KeyKind.SPACE))
        field.commit("zolw")
        now += 2000
        controller.selectionChanged(field.start, field.end)
        tap(box(KeyKind.DELETE))
        controller.selectionChanged(11, 11)
        controller.selectionChanged(10, 10)
        assertEquals(7, field.composingStart)
        assertEquals("zol", controller.suggestions.typed)
    }

    @Test
    fun `a letter typed inside a word goes in as typed`() {
        field.commit("kt")
        field.select(1, 1)
        suggesting()
        type("o")
        assertEquals("kot", field.text.toString())
        assertEquals(-1, field.composingStart)
    }

    // Learning (stage 2d-1)

    private val words = sh.hnet.keyboard.learn.UserWords()

    private fun learning(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        val suggester = sh.hnet.keyboard.suggest.Suggester(listOf(SuggestFixtures.polish), java.util.Locale.forLanguageTag("pl"), words)
        controller.suggesterFor = { suggester }
        controller.userWords = words
        start(inputType)
    }

    @Test
    fun `a word not in the dictionary is learned on its second kept use (owner, 6 Dec 2026)`() {
        learning()
        type("qqjjxx ala ")
        assertFalse(words.isLearned("qqjjxx", "pl"))
        type("qqjjxx ala ")
        assertTrue(words.isLearned("qqjjxx", "pl"))
        // Learned: offered, kept, removable
        type("qqjjx")
        assertTrue(listOfNotNull(controller.suggestions.left, controller.suggestions.right).any { it.word == "qqjjxx" && it.learned })
    }

    @Test
    fun `a word deleted before the next is finished doesn't count`() {
        learning()
        type("qqjjxx ")
        repeat(5) { tap(box(KeyKind.DELETE)) }
        type("ala ")
        type("qqjjxx ala ")
        assertFalse(words.isLearned("qqjjxx", "pl"))
    }

    @Test
    fun `an undone correction and the typed word picked are learned at once`() {
        learning()
        type("zolw ")
        tap(box(KeyKind.DELETE))
        assertTrue(words.isLearned("zolw", "pl"))
        type("qwr")
        controller.pick(Suggestion("qwr", Suggestion.Kind.TYPED))
        assertTrue(words.isLearned("qwr", "pl"))
    }

    @Test
    fun `nothing is learned in a password, a no-learning field or before the first unlock (SPEC 11)`() {
        learning(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        type("qqjjxx ala qqjjxx ala ")
        controller.start(Field.of(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING), field.start, field.end)
        type("qqjjxx ala qqjjxx ala ")
        controller.locked = true
        controller.start(Field.of(InputType.TYPE_CLASS_TEXT, 0), field.start, field.end)
        type("qqjjxx ala qqjjxx ala ")
        assertFalse(words.isLearned("qqjjxx", "pl"))
    }

    @Test
    fun `a learned word's long press asks to forget it, a dictionary's word's does nothing (SPEC 6-5)`() {
        learning()
        words.learn("qqjjxx", "pl", 0)
        type("qqjjx")
        val learned = listOfNotNull(controller.suggestions.left, controller.suggestions.right).first { it.word == "qqjjxx" }
        controller.askRemove(Suggestion("kot", Suggestion.Kind.ALTERNATIVE))
        assertNull(controller.removing)
        controller.askRemove(learned)
        assertEquals(Removal.Word("qqjjxx"), controller.removing)
        controller.cancelRemove()
        assertTrue(words.isLearned("qqjjxx", "pl"))
        controller.askRemove(learned)
        controller.confirmRemove()
        assertFalse(words.isLearned("qqjjxx", "pl"))
        assertNull(controller.removing)
        assertTrue(listOfNotNull(controller.suggestions.left, controller.suggestions.middle, controller.suggestions.right).none { it.word == "qqjjxx" })
    }

    @Test
    fun `a capital from the sentence's start isn't learned, one in the middle is`() {
        learning(TEXT)
        type("Qqjjxx ala ")
        type("qqjjxx ala ")
        assertEquals("qqjjxx", words.learned("pl").single().word)
        // Shift in the middle of a sentence: the capital is the word's (picked as typed: learned at once, nothing corrected)
        tap(box(KeyKind.SHIFT))
        type("ppvvmm")
        controller.pick(Suggestion("Ppvvmm", Suggestion.Kind.TYPED))
        assertTrue(words.learned("pl").any { it.word == "Ppvvmm" })
    }

    @Test
    fun `the next word picked from the strip counts the one before as kept (review)`() {
        learning()
        repeat(2) {
            type("qqjjxx ")
            type("al")
            controller.pick(Suggestion("ala", Suggestion.Kind.ALTERNATIVE))
        }
        assertTrue(words.isLearned("qqjjxx", "pl"))
    }

    @Test
    fun `a word ended by Enter is a kept use at once (review)`() {
        learning(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        type("qqjjxx")
        tap(box(KeyKind.ACTION))
        type("qqjjxx")
        tap(box(KeyKind.ACTION))
        assertTrue(words.isLearned("qqjjxx", "pl"))
    }

    @Test
    fun `an undone correction at a sentence's start is learned without its capital, a name field keeps it (review)`() {
        learning(TEXT)
        type("zolw ")
        tap(box(KeyKind.DELETE))
        assertTrue(words.learned("pl").any { it.word == "zolw" })
        val names = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        learning(names)
        type("qqvvzz")
        controller.pick(Suggestion("Qqvvzz", Suggestion.Kind.TYPED))
        assertTrue(words.learned("pl").any { it.word == "Qqvvzz" })
    }

    // The user's pairs and predictions (stage 2d-2)

    private val pairs = sh.hnet.keyboard.learn.UserPairs()

    /** The user's own predictions: the bundled Polish dictionary adds its pairs' after them (owner, 7 Dec 2026). */
    private fun own() = controller.predictions.filter { it.learned }.map { it.word }

    private fun predicting(inputType: Int = InputType.TYPE_CLASS_TEXT) {
        controller.userPairs = pairs
        learning(inputType)
    }

    @Test
    fun `the held action key's new line ends the word being typed, not over it (review)`() {
        controller.userPairs = pairs
        val suggester = sh.hnet.keyboard.suggest.Suggester(listOf(SuggestFixtures.polish), java.util.Locale.forLanguageTag("pl"), words)
        controller.suggesterFor = { suggester }
        controller.userWords = words
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_SEND)
        type("kot")
        assertTrue(field.composingStart >= 0)
        val action = box(KeyKind.ACTION)
        controller.down(1, action.touch.centerX, action.touch.centerY, 0)
        controller.tick(300)
        controller.up(1, 400)
        assertEquals("kot\n", field.text.toString())
        assertEquals(-1, field.composingStart)
        type("a")
        assertEquals("kot\na", field.text.toString())
    }

    @Test
    fun `predictions don't come back in a new field, nor with Shift (review)`() {
        predicting()
        type("ala ma ala ma ala ")
        assertEquals(listOf("ma"), own())
        // Another field (an incognito one, say): nothing of the last
        field.text.setLength(0)
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.SHIFT))
        assertEquals(emptyList<String>(), own())
        // Punctuation after a word takes them away for good too
        type("ala ")
        assertEquals(listOf("ma"), own())
        type(".")
        tap(box(KeyKind.SHIFT))
        assertEquals(emptyList<String>(), own())
    }

    @Test
    fun `a typo fixed in a word taken up again replaces its pair (review)`() {
        predicting()
        // No correction to undo: the typo stays as typed
        controller.update(controller.settings.copy(autocorrect = false))
        type("ala mz ")
        // Back into the word: Delete takes the space, then takes the word up; the fix ends it again
        tap(box(KeyKind.DELETE))
        tap(box(KeyKind.DELETE))
        type("a ")
        assertEquals("ala ma ", field.text.toString())
        assertTrue(pairs.all().none { it.second == "mz" })
        assertEquals(1, pairs.all().single { it.first == "ala" }.count)
    }

    @Test
    fun `a phrase typed again in a cleared field counts again (review)`() {
        predicting()
        type("ala ma.")
        // Sent: the app clears its field
        field.text.setLength(0)
        field.start = 0
        field.end = 0
        controller.selectionChanged(0, 0)
        type("ala ma.")
        assertEquals(2, pairs.all().single { it.first == "ala" }.count)
    }

    private fun contextual() {
        val dictionary = sh.hnet.keyboard.dictionary.BinaryDictionary.read(java.nio.ByteBuffer.wrap(java.io.File("src/test/resources/pairs_en.dict").readBytes()))
        val source = sh.hnet.keyboard.suggest.Source("en", dictionary, sh.hnet.keyboard.suggest.Proximity.of(sh.hnet.keyboard.layout.Fixtures.layout("qwerty_us")))
        val suggester = sh.hnet.keyboard.suggest.Suggester(listOf(source), java.util.Locale.US, words, pairs)
        controller.suggesterFor = { suggester }
        controller.userWords = words
        controller.userPairs = pairs
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
    }

    @Test
    fun `the next word changes the one before where it settles it, Delete puts both back (owner, 7 Dec 2026)`() {
        contextual()
        type("ok lets go ")
        assertEquals("ok let's go ", field.text.toString())
        assertEquals("lets go", controller.undo?.original)
        tap(box(KeyKind.DELETE))
        assertEquals("ok lets go ", field.text.toString())
        // Not again for the same word in this field
        type("lets go ")
        assertEquals("ok lets go lets go ", field.text.toString())
    }

    @Test
    fun `a learned word isn't changed afterwards either (review)`() {
        contextual()
        words.add("lets", controller.keyboard.tag, 0)
        type("ok lets go ")
        assertEquals("ok lets go ", field.text.toString())
    }

    @Test
    fun `undoing a correction of two words leaves the second as typed too (review)`() {
        contextual()
        type("ok lets fo ")
        assertEquals("ok let's go ", field.text.toString())
        tap(box(KeyKind.DELETE))
        assertEquals("ok lets fo ", field.text.toString())
        type("fo ")
        assertEquals("ok lets fo fo ", field.text.toString())
    }

    @Test
    fun `the dictionary's pairs predict the next word from the start, the user's first (owner, 7 Dec 2026)`() {
        contextual()
        type("so ")
        assertEquals(listOf("let's"), controller.predictions.map { it.word })
        // A dictionary's prediction isn't the user's to stop
        assertFalse(controller.predictions.single().learned)
    }

    @Test
    fun `a pair typed twice is predicted after its first word (owner, 6 Dec 2026)`() {
        predicting()
        type("ala ma ")
        type("ala ")
        assertEquals(emptyList<String>(), own())
        type("ma kota ala ")
        assertEquals(listOf("ma"), own())
        // The user's before the dictionary's
        assertTrue(controller.predictions.first().learned)
        assertEquals(Suggestion.Kind.PREDICTION, controller.predictions.first { it.learned }.kind)
        // A prediction picked: the word and a space, and the pair once more
        controller.pick(controller.predictions.first { it.learned })
        assertTrue(field.text.endsWith("ala ma "))
        // Typing a letter takes the predictions away
        type("k")
        assertEquals(emptyList<String>(), own())
    }

    @Test
    fun `no pair across a sentence's end, none learned where nothing is learned`() {
        predicting()
        type("ala. ma ala. ma ala. ")
        assertEquals(emptyList<String>(), own())
        // "ma ala" is a pair (inside one sentence); "ala ma" never was
        assertTrue(pairs.all().none { it.first == "ala" })
        val before = pairs.all()
        predicting(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        type("ala ma ala ma ")
        assertEquals(before, pairs.all())
    }

    @Test
    fun `a prediction's long press asks to stop it, a removed word takes its pairs along`() {
        predicting()
        type("ala ma ala ma ala ")
        val prediction = controller.predictions.first { it.learned }
        controller.askRemove(prediction)
        assertEquals(Removal.Pair("ala", "ma"), controller.removing)
        controller.confirmRemove()
        assertEquals(emptyList<String>(), own())
        // A learned word's pairs go with it
        words.learn("qqjjxx", "pl", 0)
        type("qqjjxx ma qqjjxx ma qqjjxx ")
        assertEquals(listOf("ma"), own())
        type("qqjjx")
        val learned = listOfNotNull(controller.suggestions.left, controller.suggestions.right).first { it.word == "qqjjxx" }
        controller.askRemove(learned)
        controller.confirmRemove()
        assertTrue(pairs.next("qqjjxx", listOf("pl"), 3).isEmpty())
    }

    @Test
    fun `predictions take a first capital from Shift, and held Delete works them out again (review)`() {
        predicting()
        type("ala ma ala ma ala ")
        tap(box(KeyKind.SHIFT))
        assertEquals(listOf("Ma"), own())
        // A second tap soon after: Caps lock; a third: off
        tap(box(KeyKind.SHIFT))
        assertEquals(ShiftMode.LOCKED, controller.shiftMode)
        assertEquals(listOf("MA"), own())
        tap(box(KeyKind.SHIFT))
        assertEquals(listOf("ma"), own())
        // Held Delete: the word goes, the predictions are for what's before the cursor now ("ma " follows "ala")
        val delete = box(KeyKind.DELETE)
        controller.down(50, delete.touch.centerX, delete.touch.centerY, now)
        controller.tick(now + 400)
        controller.tick(now + 1500)
        controller.tick(now + 1650)
        controller.up(50, now + 1700)
        now += 2000
        assertTrue(controller.predictions.none { it.word.lowercase() == "ma" } || field.text.endsWith("ala "))
    }

    @Test
    fun `a word fixed in place replaces its pair rather than counting twice (review)`() {
        // An address field: no autocorrect, so the typo stays until fixed by hand
        predicting(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        type("ala mx ")
        // Back into "mx" and fixed to "ma"
        tap(box(KeyKind.DELETE))
        tap(box(KeyKind.DELETE))
        type("a ")
        assertEquals("ala ma ", field.text.toString())
        assertTrue(pairs.all().none { it.second == "mx" })
        assertEquals(1, pairs.all().single { it.second == "ma" }.count)
    }

    // The Typing settings (stage 2e-1)

    @Test
    fun `autocorrect follows its setting, the missing Polish letters with it (owner, 6 Dec 2026)`() {
        suggesting()
        controller.update(controller.settings.copy(autocorrect = false))
        type("zolw samochud ")
        assertEquals("zolw samochud ", field.text.toString())
        controller.update(controller.settings.copy(autocorrect = true))
        type("zolw samochud ")
        assertEquals("zolw samochud żółw samochód ", field.text.toString())
    }

    @Test
    fun `without the strip's suggestions autocorrect goes on`() {
        suggesting()
        controller.update(controller.settings.copy(suggestions = false, glide = false))
        assertFalse(controller.offersSuggestions)
        type("zolw")
        // Worked out off the main thread for the correction (review), not shown
        assertFalse(controller.offersSuggestions)
        assertEquals("żółw", controller.suggestions.correction)
        tap(box(KeyKind.SPACE))
        assertEquals("żółw ", field.text.toString())
        // A setting changed in the middle of a word applies to it at once (review)
        controller.update(controller.settings.copy(suggestions = true))
        type("zolw")
        controller.update(controller.settings.copy(autocorrect = false))
        assertNull(controller.suggestions.correction)
    }

    @Test
    fun `next words and learning follow their settings, what's learned stays used`() {
        predicting()
        type("ala ma ala ma ala ")
        assertEquals(listOf("ma"), own())
        controller.update(controller.settings.copy(nextWord = false))
        type("ma ala ")
        assertTrue(controller.predictions.isEmpty())
        controller.update(controller.settings.copy(nextWord = true, learn = false))
        type("qqjjxx kot qqjjxx kot ")
        assertFalse(words.isLearned("qqjjxx", "pl"))
        // Learned before: still offered
        words.learn("zzppkk", "pl", 0)
        type("zzppk")
        assertTrue(listOfNotNull(controller.suggestions.left, controller.suggestions.right).any { it.word == "zzppkk" })
    }

    private companion object {
        const val TEXT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

        val MEASURES = Measures(
            metrics = Fixtures.METRICS,
            popup = PopupMetrics(cellHeight = 48f, padding = 4f, gap = 2f, margin = 4f),
            cell = 36f,
            wideCell = 44f,
            bubble = BubbleMetrics(width = 56f, height = 72f, gap = 2f, margin = 4f),
            slop = 8f,
            deadZone = 18f,
            keysTop = 72f,
            labelPadding = 16f,
            slowPerCharacter = 10f,
            fastPerCharacter = 4f,
            perLine = 28f,
            slowSpeed = 0.3f,
            fastSpeed = 1.5f,
            largeScreen = false,
            oneHandedWidth = 300f,
            splitPitch = 56f,
            splitMargin = 8f,
            centeredWidth = 600f,
        )
    }

    @Test
    fun `the emoji key opens the emoji panel, an emoji ends the word as punctuation would, ABC goes back (owner, 7 Dec 2026)`() {
        val remembered = mutableListOf<String>()
        controller.onEmoji = { remembered += it }
        start(InputType.TYPE_CLASS_TEXT)
        type("ala")
        tap(box(KeyKind.EMOJI))
        assertEquals(PanelKind.EMOJI, controller.panel)
        controller.typeEmoji("😀")
        assertEquals("ala😀", field.text.toString())
        assertEquals(listOf("😀"), remembered)
        assertEquals(PanelKind.EMOJI, controller.panel)
        tap(box(KeyKind.DELETE))
        assertEquals("ala", field.text.toString())
        tap(box(KeyKind.LETTERS))
        assertEquals(PanelKind.LETTERS, controller.panel)
        // Nothing remembered from a password field
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        tap(box(KeyKind.EMOJI))
        controller.typeEmoji("🙂")
        assertEquals(listOf("😀"), remembered)
    }

    @Test
    fun `an emoji is never part of a word, nor remembered with Learn new words off (review)`() {
        contextual()
        val remembered = mutableListOf<String>()
        controller.onEmoji = { remembered += it }
        type("it")
        assertTrue(field.composingStart >= 0)
        // U+2139 is a letter to Unicode, its VS16 a mark
        controller.typeEmoji("ℹ️")
        assertEquals("itℹ️", field.text.toString())
        assertEquals(-1, field.composingStart)
        assertEquals(listOf("ℹ️"), remembered)
        controller.update(controller.settings.copy(learn = false))
        controller.typeEmoji("😀")
        assertEquals(listOf("ℹ️"), remembered)
    }

    @Test
    fun `Emoji in Android's switch opens the panel, ABC brings Android back to the language, the key only with Emoji on the list (owner, 7 Dec 2026)`() {
        val told = mutableListOf<String>()
        controller.onKeyboard = { told += it.tag }
        start(InputType.TYPE_CLASS_TEXT)
        val language = controller.keyboard.tag
        controller.selectEmoji()
        assertEquals(PanelKind.EMOJI, controller.panel)
        assertEquals(language, controller.keyboard.tag)
        tap(box(KeyKind.LETTERS))
        assertEquals(PanelKind.LETTERS, controller.panel)
        assertEquals(listOf(language), told)
        // Android's switch from Emoji to a language, the same one too: the letters (review); later than the answer to our own switch, which leaves nothing (review)
        controller.selectEmoji()
        now += 2_000
        controller.selectLanguage(language)
        assertEquals(PanelKind.LETTERS, controller.panel)
        assertFalse(controller.androidOnEmoji)
        // Opened by its key: the same Emoji keyboard, Android told both ways (owner, 7 Dec 2026)
        var emoji = 0
        controller.onEmojiKeyboard = { emoji++ }
        tap(box(KeyKind.EMOJI))
        assertEquals(1, emoji)
        assertTrue(controller.androidOnEmoji)
        tap(box(KeyKind.LETTERS))
        assertEquals(listOf(language, language), told)
        // A number field stays on its keypad
        start(InputType.TYPE_CLASS_NUMBER)
        controller.selectEmoji()
        assertEquals(PanelKind.KEYPAD, controller.panel)
        // Emoji off the list: the comma
        controller.update(controller.settings.copy(languages = controller.settings.languages.filter { it.tag != sh.hnet.keyboard.layout.LayoutStore.EMOJI }))
        start(InputType.TYPE_CLASS_TEXT)
        assertTrue(controller.geometry!!.keys.none { it.key.kind == KeyKind.EMOJI })
    }

    @Test
    fun `a skin tone chosen types the emoji in it and is kept for all, once (owner, 7 Dec 2026)`() {
        val kept = mutableListOf<sh.hnet.keyboard.emoji.SkinTone>()
        controller.onEmojiTone = { kept += it }
        start(InputType.TYPE_CLASS_TEXT)
        tap(box(KeyKind.EMOJI))
        controller.chooseTone("👋🏽", sh.hnet.keyboard.emoji.SkinTone.MEDIUM)
        assertEquals("👋🏽", field.text.toString())
        assertEquals(listOf(sh.hnet.keyboard.emoji.SkinTone.MEDIUM), kept)
        controller.update(controller.settings.copy(emojiTone = sh.hnet.keyboard.emoji.SkinTone.MEDIUM))
        controller.chooseTone("👍🏽", sh.hnet.keyboard.emoji.SkinTone.MEDIUM)
        assertEquals(1, kept.size)
    }

    @Test
    fun `the emoji search types into its query, Enter types the first result, the key in the symbols key's place goes back (SPEC 12-3, owner 7 Dec 2026)`() {
        val heart = sh.hnet.keyboard.emoji.Emoji("❤️")
        controller.searchEmoji = { query -> if (query.trim().startsWith("se")) listOf(heart) else emptyList() }
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        tap(box(KeyKind.EMOJI))
        controller.startEmojiSearch()
        assertEquals(PanelKind.LETTERS, controller.panel)
        assertEquals("", controller.emojiQuery)
        // No automatic capital in the query, nothing in the field
        type("se")
        assertEquals("se", controller.emojiQuery)
        assertEquals("", field.text.toString())
        assertEquals(listOf(heart), controller.emojiResults)
        tap(box(KeyKind.SPACE))
        tap(box(KeyKind.DELETE))
        tap(box(KeyKind.DELETE))
        assertEquals("s", controller.emojiQuery)
        assertTrue(controller.emojiResults.isEmpty())
        type("e")
        tap(box(KeyKind.ACTION))
        assertEquals("❤️", field.text.toString())
        assertEquals("se", controller.emojiQuery)
        // ?123's place: back to the emoji, the comma stays a comma meanwhile
        assertEquals(",", controller.geometry!!.keys.first { it.key.kind == KeyKind.CHAR && it.key.text == "," }.key.text)
        controller.geometry!!.keys.first { it.key.kind == KeyKind.EMOJI }.let(::tap)
        assertEquals(PanelKind.EMOJI, controller.panel)
        assertEquals(null, controller.emojiQuery)
        // An empty field's sentence capital back after the search (review)
        field.text.setLength(0)
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        tap(box(KeyKind.EMOJI))
        controller.startEmojiSearch()
        controller.stopEmojiSearch()
        tap(box(KeyKind.LETTERS))
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
        // Android's switch to a language in the middle of a search closes it (review)
        tap(box(KeyKind.EMOJI))
        controller.startEmojiSearch()
        now += 2_000
        controller.selectLanguage(controller.keyboard.tag)
        assertEquals(null, controller.emojiQuery)
        assertEquals(PanelKind.LETTERS, controller.panel)
        type("a")
        assertTrue(field.text.endsWith("a") || field.text.endsWith("A"))
    }

    @Test
    fun `the clipboard panel pastes a clip, pins and clears with Undo, and goes back where it came from (SPEC 13-1)`() {
        val history = sh.hnet.keyboard.clipboard.ClipHistory()
        history.add("first", 1)
        history.add("second", 2)
        var saved = 0
        controller.onClipsChanged = { saved++ }
        // Wall-clock times, as the service's copies have (review)
        controller.wallClock = { 1_000L }
        controller.clipHistory = history
        start(InputType.TYPE_CLASS_TEXT)
        type("ab")
        controller.toggleClipboard()
        assertEquals(PanelKind.CLIPBOARD, controller.panel)
        controller.pasteClip("second")
        assertEquals("absecond", field.text.toString())
        assertTrue(controller.pinClip("first", true))
        val removed = controller.clearClips()
        assertEquals(listOf("first"), controller.clips.map { it.text })
        controller.restoreClips(removed)
        assertEquals(listOf("second", "first"), controller.clips.map { it.text })
        assertTrue(saved >= 3)
        controller.toggleClipboard()
        assertEquals(PanelKind.LETTERS, controller.panel)
        // Clipboard, Editing, Clipboard: the tool still closes it (review)
        controller.toggleClipboard()
        controller.toggleEditing()
        controller.toggleClipboard()
        controller.toggleClipboard()
        assertEquals(PanelKind.LETTERS, controller.panel)
        // Past their time at the panel's opening (1 hour), the recent ones go, the pinned stay
        controller.wallClock = { 1_000L + sh.hnet.keyboard.clipboard.ClipKeep.HOUR_1.millis + 10 }
        controller.toggleClipboard()
        assertEquals(listOf("first"), controller.clips.map { it.text })
    }

    @Test
    fun `a fresh copy is offered until a letter, a paste or its minute (SPEC 7-3, owner 7 Dec 2026)`() {
        var wall = 1_000_000L
        controller.wallClock = { wall }
        start(InputType.TYPE_CLASS_TEXT)
        controller.copied("hello", sensitive = false)
        assertEquals("hello", controller.freshCopy?.text)
        // Another field: still offered (a copy in one app, a paste in another)
        start(InputType.TYPE_CLASS_TEXT)
        controller.pasteFreshCopy()
        assertTrue(field.text.endsWith("hello"))
        assertEquals(null, controller.freshCopy)
        controller.copied("again", sensitive = true)
        type("a")
        assertEquals(null, controller.freshCopy)
        controller.copied("late", sensitive = false)
        wall += FRESH_COPY_MS - 1
        controller.expireFreshCopy()
        assertEquals("late", controller.freshCopy?.text)
        wall += 1
        controller.expireFreshCopy()
        assertEquals(null, controller.freshCopy)
    }

    @Test
    fun `review before v0_2_0 - the emoji key over a keypad's letters, no Undo after an emoji, Voice input not in a password, a physical key closes the search`() {
        // K2: ABC in a phone field, then the emoji key: Android's answer keeps the panel
        start(InputType.TYPE_CLASS_PHONE)
        tap(box(KeyKind.LETTERS))
        tap(box(KeyKind.EMOJI))
        controller.selectEmoji()
        assertEquals(PanelKind.EMOJI, controller.panel)
        // E10: an emoji after a corrected word leaves no Undo
        contextual()
        type("lets")
        controller.typeEmoji("😀")
        assertEquals(null, controller.undo)
        // C9: Voice input not offered in a password field
        controller.voiceInput = true
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertFalse(controller.voiceOffered)
        start(InputType.TYPE_CLASS_TEXT)
        assertTrue(controller.voiceOffered)
        // E5: a physical key closes the emoji search and the fresh copy
        tap(box(KeyKind.EMOJI))
        controller.startEmojiSearch()
        controller.copied("x", sensitive = false)
        controller.physicalTyped()
        assertEquals(null, controller.emojiQuery)
        assertEquals(null, controller.freshCopy)
    }

    /** A glide over [word]'s keys: down on its first, through each key's center in steps, up on its last. */
    private fun glideOver(word: String, beforeLift: () -> Unit = {}) {
        val id = ++pointer
        val centers = word.map { c -> box(c.toString()).touch.let { it.centerX to it.centerY } }
        controller.down(id, centers.first().first, centers.first().second, now)
        for (i in 1 until centers.size) {
            val (ax, ay) = centers[i - 1]
            val (bx, by) = centers[i]
            for (step in 1..6) {
                now += 10
                controller.move(id, ax + (bx - ax) * step / 6, ay + (by - ay) * step / 6, now)
            }
        }
        beforeLift()
        now += 10
        controller.up(id, now)
        now += 100
    }

    @Test
    fun `a glide puts its word in, a space before it after a letter, Delete takes the word and leaves the space (SPEC 8-4, owner)`() {
        val dictionary = sh.hnet.keyboard.dictionary.BinaryDictionary.read(java.nio.ByteBuffer.wrap(java.io.File("src/test/resources/pairs_en.dict").readBytes()))
        val source = sh.hnet.keyboard.suggest.Source("en", dictionary, sh.hnet.keyboard.suggest.Proximity.of(Fixtures.layout("qwerty_us")))
        val suggester = sh.hnet.keyboard.suggest.Suggester(listOf(source), java.util.Locale.US, words, pairs, sh.hnet.keyboard.glide.GlideKeys.of(Fixtures.layout("qwerty_us")))
        controller.suggesterFor = { suggester }
        controller.userWords = words
        controller.userPairs = pairs
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
        type("she ")
        glideOver("lets")
        assertEquals("she lets", field.text.toString())
        tap(box(KeyKind.DELETE))
        assertEquals("she ", field.text.toString())
        // After a letter: a space first; the word before decides between the same path's words
        type("so")
        glideOver("lets")
        assertEquals("she so let's", field.text.toString())
        // The word goes, the space put before it stays (owner, 8 Dec 2026, after v0.3.0); a second Delete takes it
        tap(box(KeyKind.DELETE))
        assertEquals("she so ", field.text.toString())
        tap(box(KeyKind.DELETE))
        assertEquals("she so", field.text.toString())
        // A word decoded after a letter typed meanwhile is dropped (review: it went in after the letter)
        var later: (() -> Unit)? = null
        controller.scheduleGlide = { compute, deliver -> later = { deliver(compute()) } }
        glideOver("go")
        type("x")
        later?.invoke()
        assertEquals("she sox", field.text.toString())
        tap(box(KeyKind.DELETE))
        controller.scheduleGlide = { compute, deliver -> deliver(compute()) }
        // Glide typing off: the press follows the finger, a letter is typed
        controller.update(controller.settings.copy(glide = false))
        glideOver("go")
        assertEquals("she soo", field.text.toString())
        // A letter tapped right after a glide is a word of its own, punctuation stays on it (owner, 8 Dec 2026)
        controller.update(controller.settings.copy(glide = true))
        // ("soo" corrected at the space)
        type(" ")
        glideOver("go")
        type("i")
        assertEquals("she so go i", field.text.toString())
        glideOver("go")
        tap(box("."))
        assertEquals("she so go i go.", field.text.toString())
        // After punctuation the glide's word gets its space too, after an opening bracket none (owner, 8 Dec 2026)
        glideOver("go")
        assertEquals("she so go i go. go", field.text.toString())
        // A new field's text ending with an opening bracket (the app's own text)
        field.text.append(" (")
        field.start = field.text.length
        field.end = field.start
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("go")
        assertEquals("she so go i go. go (go", field.text.toString())
        // An en dash right after a glided word stands apart, the next glide after it too (owner, 8 Dec 2026)
        tap(box(KeyKind.SYMBOLS))
        tap(box(KeyKind.SYMBOLS_MORE))
        tap(controller.geometry!!.keys.first { it.key.text == "–" })
        tap(box(KeyKind.LETTERS))
        glideOver("go")
        assertEquals("she so go i go. go (go – go", field.text.toString())
        // A hyphen after a glided word joins the next one; after a space it's a dash (owner, 8 Dec 2026)
        tap(box(KeyKind.SYMBOLS))
        tap(box("-"))
        tap(box(KeyKind.LETTERS))
        glideOver("go")
        assertEquals("she so go i go. go (go – go-go", field.text.toString())
        type(" ")
        tap(box(KeyKind.SYMBOLS))
        tap(box("-"))
        tap(box(KeyKind.LETTERS))
        glideOver("go")
        assertTrue(field.text.toString(), field.text.endsWith(" - go"))
    }

    @Test
    fun `two glides in a row at a sentence's start, the second decoded after the first's word is in, take one capital (review)`() {
        val dictionary = sh.hnet.keyboard.dictionary.BinaryDictionary.read(java.nio.ByteBuffer.wrap(java.io.File("src/test/resources/pairs_en.dict").readBytes()))
        val source = sh.hnet.keyboard.suggest.Source("en", dictionary, sh.hnet.keyboard.suggest.Proximity.of(Fixtures.layout("qwerty_us")))
        val suggester = sh.hnet.keyboard.suggest.Suggester(listOf(source), java.util.Locale.US, words, pairs, sh.hnet.keyboard.glide.GlideKeys.of(Fixtures.layout("qwerty_us")))
        controller.suggesterFor = { suggester }
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val waiting = ArrayDeque<() -> Unit>()
        controller.scheduleGlide = { compute, deliver -> waiting.addLast { deliver(compute()) } }
        glideOver("she")
        glideOver("lets")
        // One decoding at a time
        assertEquals(1, waiting.size)
        while (waiting.isNotEmpty()) waiting.removeFirst().invoke()
        assertEquals("She lets", field.text.toString())
        // An edit meanwhile drops a glide waiting, not one made after it (review); its guess goes with it
        glideOver("go")
        assertEquals(Suggestion.Kind.GLIDE, controller.glideStrip?.middle?.kind)
        type("x")
        assertEquals(null, controller.glideStrip?.middle?.takeIf { it.kind == Suggestion.Kind.GLIDE })
        glideOver("go")
        while (waiting.isNotEmpty()) waiting.removeFirst().invoke()
        assertEquals("She lets x go", field.text.toString())
        // The first glide's word put in while the second is drawn: the second reads Shift again (review)
        type(". ")
        glideOver("she")
        glideOver("lets") { while (waiting.isNotEmpty()) waiting.removeFirst().invoke() }
        while (waiting.isNotEmpty()) waiting.removeFirst().invoke()
        assertEquals("She lets x go. She lets", field.text.toString())
        // An address gets no spaces after its punctuation (review)
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        glideOver("go")
        while (waiting.isNotEmpty()) waiting.removeFirst().invoke()
        tap(box(KeyKind.SYMBOLS))
        tap(box("/"))
        tap(box(KeyKind.LETTERS))
        glideOver("go")
        while (waiting.isNotEmpty()) waiting.removeFirst().invoke()
        assertEquals("go/go", field.text.toString())
        // Two glided words in a row get their space (owner, 8 Dec 2026: the address bar searches)
        glideOver("go")
        while (waiting.isNotEmpty()) waiting.removeFirst().invoke()
        assertEquals("go/go go", field.text.toString())
    }

    @Test
    fun `Show suggestions off still shows them while glide typing is on (owner, 8 Dec 2026)`() {
        contextual()
        controller.update(controller.settings.copy(suggestions = false))
        assertTrue(controller.offersSuggestions)
        controller.update(controller.settings.copy(suggestions = false, glide = false))
        assertFalse(controller.offersSuggestions)
    }

    @Test
    fun `the strip shows the glide's guess while gliding, then its word with alternatives a tap swaps (SPEC 8-3, 8-4)`() {
        val dictionary = sh.hnet.keyboard.dictionary.BinaryDictionary.read(java.nio.ByteBuffer.wrap(java.io.File("src/test/resources/pairs_en.dict").readBytes()))
        val source = sh.hnet.keyboard.suggest.Source("en", dictionary, sh.hnet.keyboard.suggest.Proximity.of(Fixtures.layout("qwerty_us")))
        val suggester = sh.hnet.keyboard.suggest.Suggester(listOf(source), java.util.Locale.US, words, pairs, sh.hnet.keyboard.glide.GlideKeys.of(Fixtures.layout("qwerty_us")))
        controller.suggesterFor = { suggester }
        controller.update(controller.settings.copy(autoCapitals = false))
        controller.userWords = words
        controller.userPairs = pairs
        start(InputType.TYPE_CLASS_TEXT)
        type("she ")
        var guess: Suggestions? = null
        glideOver("lets") { guess = controller.glideStrip }
        // While gliding: the guess alone, in the middle
        assertEquals(Suggestion.Kind.GLIDE, guess?.middle?.kind)
        assertEquals(null, guess?.left)
        assertEquals(null, guess?.right)
        val after = controller.glideStrip!!
        assertEquals(Suggestion("lets", Suggestion.Kind.GLIDE), after.middle)
        val other = after.left!!
        assertEquals(Suggestion.Kind.ALTERNATIVE, other.kind)
        controller.pick(other)
        assertEquals("she ${other.word}", field.text.toString())
        // The word swapped in is the middle now, the first one beside it
        assertEquals(other.word, controller.glideStrip?.middle?.word)
        assertTrue(listOfNotNull(controller.glideStrip?.left, controller.glideStrip?.right).any { it.word == "lets" })
        // Delete still takes the word whole; the offer goes with it
        tap(box(KeyKind.DELETE))
        assertEquals("she ", field.text.toString())
        assertEquals(null, controller.glideStrip)
        // Learned from (4c-2): the pair counted with the word in, taken back with the swap and the Delete
        glideOver("lets")
        assertEquals(1, pairs.count("she", "lets", listOf(controller.keyboard.tag)))
        controller.pick(controller.glideStrip!!.left!!)
        assertEquals(0, pairs.count("she", "lets", listOf(controller.keyboard.tag)))
        assertEquals(1, pairs.count("she", other.word, listOf(controller.keyboard.tag)))
        tap(box(KeyKind.DELETE))
        assertEquals(0, pairs.count("she", other.word, listOf(controller.keyboard.tag)))
    }

    private fun popupComma() {
        val period = box(".")
        val id = ++pointer
        controller.down(id, period.touch.centerX, period.touch.centerY, now)
        now += 600
        controller.tick(now)
        val layout = controller.popup!!.layout
        val (r, c) = layout.popup.rows.withIndex().firstNotNullOf { (r, row) -> row.indexOfFirst { it.text == "," }.takeIf { it >= 0 }?.let { r to it } }
        val cell = layout.cells[r][c]
        controller.move(id, cell.centerX, cell.centerY, now)
        now += 20
        controller.up(id, now)
        now += 100
    }

    @Test
    fun `a comma held on the period after a swapped or picked word, then a glide - its space after the comma (owner's report, 8 Dec 2026)`() {
        val dictionary = sh.hnet.keyboard.dictionary.BinaryDictionary.read(java.nio.ByteBuffer.wrap(java.io.File("src/test/resources/pairs_en.dict").readBytes()))
        val source = sh.hnet.keyboard.suggest.Source("en", dictionary, sh.hnet.keyboard.suggest.Proximity.of(Fixtures.layout("qwerty_us")))
        val suggester = sh.hnet.keyboard.suggest.Suggester(listOf(source), java.util.Locale.US, words, pairs, sh.hnet.keyboard.glide.GlideKeys.of(Fixtures.layout("qwerty_us")))
        controller.suggesterFor = { suggester }
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
        // A glided word swapped for an alternative
        type("she ")
        glideOver("lets")
        controller.pick(controller.glideStrip!!.left!!)
        popupComma()
        glideOver("go")
        assertEquals("she let's, go", field.text.toString())
        // A typed word with a suggestion picked
        type(" sh")
        val picked = controller.suggestions.let { listOfNotNull(it.middle, it.left, it.right) }.first { it.word != "sh" }
        controller.pick(picked)
        popupComma()
        glideOver("go")
        assertEquals("she let's, go ${picked.word}, go", field.text.toString())
    }

    private fun glideSuggester(): sh.hnet.keyboard.suggest.Suggester {
        val dictionary = sh.hnet.keyboard.dictionary.BinaryDictionary.read(java.nio.ByteBuffer.wrap(java.io.File("src/test/resources/pairs_en.dict").readBytes()))
        val source = sh.hnet.keyboard.suggest.Source("en", dictionary, sh.hnet.keyboard.suggest.Proximity.of(Fixtures.layout("qwerty_us")))
        return sh.hnet.keyboard.suggest.Suggester(listOf(source), java.util.Locale.US, words, pairs, sh.hnet.keyboard.glide.GlideKeys.of(Fixtures.layout("qwerty_us")))
    }

    @Test
    fun `a glided word's capital counts the space the glide puts in, all capitals where the field wants them (review)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        glideOver("she")
        // A period tapped, no space: the next glide's space makes it a sentence's start
        tap(box("."))
        glideOver("go")
        assertEquals("She. Go", field.text.toString())
        // Shift tapped off at a sentence's start: the glided word in lower case (review)
        tap(box("."))
        tap(box(KeyKind.SPACE))
        tap(box(KeyKind.SHIFT))
        glideOver("go")
        assertEquals("She. Go. go", field.text.toString())
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        glideOver("go")
        assertEquals("GO", field.text.toString())
    }

    @Test
    fun `a glide in a word's middle stands apart, a bracket after a glide gets its space, a tap on the glided word keeps it (owner, 8 Dec 2026)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        controller.update(controller.settings.copy(autoCapitals = false))
        field.text.append("hello")
        field.start = 2
        field.end = 2
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("go")
        assertEquals("he go llo", field.text.toString())
        // Punctuation goes before the space after it (review)
        tap(box("."))
        assertEquals("he go. llo", field.text.toString())
        field.text.clear()
        field.text.append("hello")
        field.start = 2
        field.end = 2
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("go")
        // Delete takes it whole, its spaces too
        tap(box(KeyKind.DELETE))
        assertEquals("hello", field.text.toString())
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("go")
        tap(box(KeyKind.SYMBOLS))
        tap(box("("))
        tap(box(KeyKind.LETTERS))
        assertEquals("go (", field.text.toString())
        glideOver("go")
        assertEquals("go (go", field.text.toString())
        // A tap on the glided word: kept with its space after it (review: the predictions need it), the offer gone, Delete takes a character
        controller.pick(controller.glideStrip!!.middle!!)
        assertEquals(null, controller.glideStrip)
        assertEquals("go (go ", field.text.toString())
        tap(box(KeyKind.DELETE))
        assertEquals("go (go", field.text.toString())
    }

    @Test
    fun `Shift tapped once capitalizes the first of two quick glides only (review)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
        val waiting = ArrayDeque<() -> Unit>()
        controller.scheduleGlide = { compute, deliver -> waiting.addLast { deliver(compute()) } }
        tap(box(KeyKind.SHIFT))
        glideOver("she")
        glideOver("go")
        while (waiting.isNotEmpty()) waiting.removeFirst().invoke()
        assertEquals("She go", field.text.toString())
    }

    @Test
    fun `a field asking for no suggestions glides, the strip showing the glide's own (owner, 8 Dec 2026)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        controller.update(controller.settings.copy(autoCapitals = false))
        controller.userWords = words
        controller.userPairs = pairs
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertFalse(controller.offersSuggestions)
        glideOver("she")
        glideOver("go")
        assertEquals("she go", field.text.toString())
        assertEquals("go", controller.glideStrip?.middle?.word)
        // The learned words glide there too, their pairs counted (owner, 8 Dec 2026: a street's name)
        assertEquals(1, pairs.count("she", "go", listOf(controller.keyboard.tag)))
        // A password: no glide, the press follows the finger
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        glideOver("go")
        assertEquals("o", field.text.toString())
    }

    @Test
    fun `Delete after a glide leaves the space before the word, a word typed next stands apart (owner, 8 Dec 2026)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("she")
        glideOver("go")
        assertEquals("she go", field.text.toString())
        tap(box(KeyKind.DELETE))
        assertEquals("she ", field.text.toString())
        type("xyz")
        assertEquals("she xyz", field.text.toString())
        // A glide there gets no second space
        tap(box(KeyKind.DELETE))
        tap(box(KeyKind.DELETE))
        tap(box(KeyKind.DELETE))
        glideOver("go")
        assertEquals("she go", field.text.toString())
        // Punctuation goes before the space kept, as after a picked word (review)
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("she")
        glideOver("go")
        tap(box(KeyKind.DELETE))
        tap(box("."))
        assertEquals("she. ", field.text.toString())
        // In an address the space goes with the word (review: "john @gmail.com")
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        glideOver("she")
        glideOver("go")
        assertEquals("she go", field.text.toString())
        tap(box(KeyKind.DELETE))
        assertEquals("she", field.text.toString())
        // An address field (Chrome's fields, its address bar too) keeps it, a word typed next stands apart (owner, 8 Dec 2026)
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        glideOver("she")
        glideOver("go")
        tap(box(KeyKind.DELETE))
        type("xyz")
        assertEquals("she xyz", field.text.toString())
    }

    @Test
    fun `punctuation after a glided word owes the next word its space and the sentence's capital (owner, 8 Dec 2026)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        glideOver("she")
        tap(box("."))
        assertEquals(ShiftMode.ONCE, controller.shiftMode)
        type("go")
        assertEquals("She. Go", field.text.toString())
        // A comma: the space, no capital
        glideOver("so")
        popupComma()
        type("go")
        assertEquals("She. Go so, go", field.text.toString())
        // A space tapped is the space: no second one
        glideOver("so")
        popupComma()
        tap(box(KeyKind.SPACE))
        type("go")
        assertEquals("She. Go so, go so, go", field.text.toString())
        // Delete ends it
        glideOver("so")
        tap(box("."))
        tap(box(KeyKind.DELETE))
        type("x")
        assertEquals("She. Go so, go so, go sox", field.text.toString())
    }

    /** [text] typed from the symbols' pages (each character from the page that has it), back to the letters. */
    private fun symbol(text: String) {
        for (c in text) {
            tap(box(KeyKind.SYMBOLS))
            val first = controller.geometry!!.keys.firstOrNull { it.key.text == c.toString() }
            if (first != null) tap(first) else {
                tap(box(KeyKind.SYMBOLS_MORE))
                tap(controller.geometry!!.keys.first { it.key.text == c.toString() })
            }
            if (controller.panel != sh.hnet.keyboard.layout.PanelKind.LETTERS) tap(box(KeyKind.LETTERS))
        }
    }

    @Test
    fun `after a glided word - its marks, quotes, emoji, a typed word before it, addresses (review, 8 Dec 2026)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
        // A dash and & stand apart, the next word too; an apostrophe joins
        glideOver("she")
        symbol("–")
        type("go")
        symbol("'")
        type("s")
        assertEquals("she – go's", field.text.toString())
        // A straight quote opens after an even number, closes after an odd one, the next word's space owed
        type(" ")
        symbol("\"")
        glideOver("go")
        symbol("\"")
        type("so")
        assertEquals("she – go's \"go\" so", field.text.toString())
        // An emoji after a glided word gets its space
        glideOver("go")
        controller.typeEmoji("😀")
        assertEquals("she – go's \"go\" so go 😀", field.text.toString())
        // A typed word ended by a glide is corrected as at a space, the word before it too where the pair settles it
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT)
        type("so lets")
        glideOver("go")
        assertEquals("so let's go", field.text.toString())
        // An e-mail field: digits join a glided word
        field.text.clear()
        field.start = 0
        field.end = 0
        start(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        glideOver("she")
        symbol("85@")
        assertEquals("she85@", field.text.toString())
    }

    @Test
    fun `a glide's corrections undone by Delete, its pair counted once, no doubled spaces (review, 8 Dec 2026)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        controller.userWords = words
        controller.userPairs = pairs
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
        type("so lets")
        glideOver("go")
        assertEquals("so let's go", field.text.toString())
        assertEquals(1, pairs.count("let's", "go", listOf(controller.keyboard.tag)))
        // Delete takes the glided word, Delete again the correction back
        tap(box(KeyKind.DELETE))
        assertEquals("so let's ", field.text.toString())
        tap(box(KeyKind.DELETE))
        assertEquals("so lets ", field.text.toString())
        assertEquals(0, pairs.count("let's", "go", listOf(controller.keyboard.tag)))
        // An in-word glide, a period, a letter: one space; a tap on its pill: no second one
        field.text.clear()
        field.text.append("hello")
        field.start = 2
        field.end = 2
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("go")
        controller.pick(controller.glideStrip!!.middle!!)
        assertEquals("he go llo", field.text.toString())
        field.text.clear()
        field.text.append("hello")
        field.start = 2
        field.end = 2
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("go")
        tap(box("."))
        type("x")
        assertEquals("he go. xllo", field.text.toString())
    }

    @Test
    fun `a glide's retroactive correction after the user's own space - undone by Delete, a learned pair kept (review, 8 Dec 2026)`() {
        val suggester = glideSuggester()
        controller.suggesterFor = { suggester }
        controller.userWords = words
        controller.userPairs = pairs
        controller.update(controller.settings.copy(autoCapitals = false))
        start(InputType.TYPE_CLASS_TEXT)
        pairs.record("lets", "go", controller.keyboard.tag, 1)
        type("she lets ")
        glideOver("go")
        assertEquals("she let's go", field.text.toString())
        // The learned pair the glide never counted stays
        assertEquals(1, pairs.count("lets", "go", listOf(controller.keyboard.tag)))
        tap(box(KeyKind.DELETE))
        assertEquals("she let's ", field.text.toString())
        assertEquals(Undo("lets", "let's", " "), controller.undo)
        tap(box(KeyKind.DELETE))
        assertEquals("she lets ", field.text.toString())
        // A tap on the pill before the text's own space: nothing put in, the next space a space
        field.text.clear()
        field.text.append("hello world")
        field.start = 5
        field.end = 5
        start(InputType.TYPE_CLASS_TEXT)
        glideOver("go")
        controller.pick(controller.glideStrip!!.middle!!)
        assertEquals("hello go world", field.text.toString())
        tap(box(KeyKind.SPACE))
        assertEquals("hello go  world", field.text.toString())
    }
}
