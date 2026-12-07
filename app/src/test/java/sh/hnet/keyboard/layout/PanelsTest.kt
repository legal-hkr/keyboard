package sh.hnet.keyboard.layout

import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.input.Field

class PanelsTest {
    private fun field(type: Int, options: Int = 0) = Field.of(type, options)

    private fun keys(rows: List<PanelRow>) = rows.flatMap { it.keys }

    @Test
    fun `German with Polish, no long-press letter that has a key of its own, digits as wide as the letters (review)`() {
        val rows = Panels.build(Fixtures.input(layout = "qwertz_de", partner = "qwerty_pl", numberRow = true))
        val keys = rows.flatMap { it.keys }
        val u = keys.first { it.text == "u" }.popup.rows.flatten().map { it.text }
        assertTrue("ü" !in u)
        val o = keys.first { it.text == "o" }.popup.rows.flatten().map { it.text }
        assertEquals("ó", o.first())
        assertTrue("ö" !in o)
        assertEquals(1.1f, rows[0].keys.first().width, 0.001f)
        assertEquals(11f, rows[0].keys.sumOf { it.width.toDouble() }.toFloat(), 0.001f)
    }

    @Test
    fun `letters have three rows and the bottom row`() {
        val rows = Panels.build(Fixtures.input())
        assertEquals(4, rows.size)
        assertEquals("qwertyuiop", rows[0].keys.joinToString("") { it.text })
        assertTrue(rows[3].stretch)
        assertEquals(listOf(KeyKind.SYMBOLS, KeyKind.CHAR, KeyKind.SPACE, KeyKind.CHAR, KeyKind.ACTION), rows[3].keys.map { it.kind })
        assertEquals(",", rows[3].keys[1].text)
        assertEquals(listOf(1.5f, 1f, 5f, 1f, 1.5f), rows[3].keys.map { it.width })
    }

    @Test
    fun `without the number row the top row's hints are digits, ę and ó (SPEC §3-4)`() {
        val top = Panels.build(Fixtures.input())[0].keys
        assertEquals(listOf("1", "2", "ę", "4", "5", "6", "7", "8", "ó", "0"), top.map { it.hint })
        // The digit second where the layout puts it, first elsewhere
        assertEquals(listOf("ę", "3", "é", "è", "ê", "ë"), top[2].popup.rows.flatten().map { it.text })
        assertEquals(listOf("6", "ý"), top[5].popup.rows.flatten().map { it.text })
    }

    @Test
    fun `with the number row the digits leave the top row's long press`() {
        val rows = Panels.build(Fixtures.input(numberRow = true))
        assertEquals(5, rows.size)
        assertEquals(Panels.NUMBER_ROW_HEIGHT, rows[0].height)
        assertEquals(LabelSize.NUMBER_ROW, rows[0].keys[0].labelSize)
        assertEquals(listOf(null, null, "ę", null, null, "ý", "ü", "í", "ó", null), rows[1].keys.map { it.hint })
    }

    @Test
    fun `the digit's place mark never shows`() {
        val rows = Panels.build(Fixtures.input(numberRow = true)) + Panels.build(Fixtures.input(layout = "qwerty_us", partner = "qwerty_pl"))
        assertTrue(keys(rows).none { key -> key.popup.rows.flatten().any { it.text == Panels.DIGIT_PLACE } })
    }

    @Test
    fun `hints off leaves the long press, and only the top row's digits while the number row is off (owner, 6 Dec 2026)`() {
        val rows = Panels.build(Fixtures.input(hints = false))
        val e = rows[0].keys[2]
        assertEquals("3", e.hint)
        assertEquals("ę", e.popup.rows[0][0].text)
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), rows[0].keys.map { it.hint })
        assertTrue(rows.drop(1).flatMap { it.keys }.all { it.hint == null })
        // With the number row and the hints off, no corner at all
        assertTrue(Panels.build(Fixtures.input(hints = false, numberRow = true)).flatMap { it.keys }.all { it.hint == null })
    }

    @Test
    fun `shift makes the letters and their choices capitals`() {
        val rows = Panels.build(Fixtures.input(upper = true))
        val z = rows[2].keys.first { it.text == "Z" }
        assertEquals(listOf("Ż", "Ź", "Ž"), z.popup.rows.flatten().map { it.text })
        assertEquals("Ż", z.hint)
    }

    @Test
    fun `ß keeps its form under Shift, letters say they take their case from Shift (review)`() {
        val s = Panels.build(Fixtures.input(layout = "qwerty_us", upper = true)).flatMap { it.keys }.first { it.text == "S" }
        assertEquals("ß", s.hint)
        assertEquals("ß", s.popup.rows[0][0].text)
        assertTrue(s.cased)
        assertEquals("ß", Casing.apply("ß", true, Locale.ROOT))
        assertEquals("Ż", Casing.apply("ż", true, Locale.ROOT))
        val digits = Panels.build(Fixtures.input(kind = PanelKind.SYMBOLS)).flatMap { it.keys }
        assertTrue(digits.none { it.cased })
    }

    @Test
    fun `only the letters' own symbols key slides into the symbols (review)`() {
        assertTrue(Panels.build(Fixtures.input()).last().keys.first().slides)
        assertTrue(!Panels.build(Fixtures.input().copy(fromKeypad = true)).last().keys.first().slides)
        assertTrue(Panels.build(Fixtures.input(kind = PanelKind.SYMBOLS_MORE)).flatMap { it.keys }.none { it.slides })
    }

    @Test
    fun `English alone has only its own letters, with Polski the polish ones first (owner, 4 Dec 2026)`() {
        val alone = keys(Panels.build(Fixtures.input(layout = "qwerty_us"))).first { it.text == "a" }
        assertEquals(listOf("á", "à", "â", "ä", "ã", "å", "æ"), alone.popup.rows.flatten().map { it.text })
        val paired = keys(Panels.build(Fixtures.input(layout = "qwerty_us", partner = "qwerty_pl"))).first { it.text == "a" }
        assertEquals(listOf("ą", "á", "à", "â", "ä", "ã", "å", "æ"), paired.popup.rows.flatten().map { it.text })
        val l = keys(Panels.build(Fixtures.input(layout = "qwerty_us", partner = "qwerty_pl"))).first { it.text == "l" }
        assertEquals(listOf("ł"), l.popup.rows.flatten().map { it.text })
    }

    @Test
    fun `more than seven choices wrap to a second row`() {
        val o = keys(Panels.build(Fixtures.input(layout = "qwerty_us", partner = "qwerty_pl"))).first { it.text == "o" }
        // ó 9 ò ô ö õ ø œ
        assertEquals(listOf(7, 1), o.popup.rows.map { it.size })
    }

    @Test
    fun `Polski paired with an English phone keeps the Polish letters first (review, 6 Dec 2026)`() {
        val paired = keys(Panels.build(Fixtures.input(layout = "qwerty_pl", partner = "qwerty_us")))
        fun choices(letter: String) = paired.first { it.text == letter }.popup.rows.flatten().map { it.text }
        assertEquals(listOf("ę", "3", "é", "è", "ê", "ë", "ē"), choices("e"))
        assertEquals(listOf("ą", "á", "à", "â", "ä", "ã", "å", "æ"), choices("a"))
        assertEquals(listOf("ś", "ß", "š"), choices("s"))
        assertEquals(listOf("ć", "ç", "č"), choices("c"))
        assertEquals(listOf("ń", "ñ"), choices("n"))
        assertEquals(listOf("ó", "9", "ö", "ô", "ø", "ò", "õ", "œ"), choices("o"))
        assertEquals(listOf("1", "2", "ę", "4", "5", "6", "7", "8", "ó", "0"), paired.take(10).map { it.hint })
    }

    @Test
    fun `the comma stands where the language key was, the languages switched by Android (owner, 7 Dec 2026)`() {
        val bottom = Panels.build(Fixtures.input()).last().keys
        assertEquals(listOf(",", " ", "."), bottom.filter { it.kind == KeyKind.CHAR || it.kind == KeyKind.SPACE }.map { it.text })
        assertEquals(5f, bottom[2].width)
    }

    @Test
    fun `URL and e-mail fields get their key, a shorter space bar and the domains row`() {
        val url = Panels.build(Fixtures.input(field = field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))).last().keys
        assertEquals("/", url[2].text)
        assertEquals(4f, url[3].width)
        val period = url[4]
        assertEquals(3, period.popup.rows.size)
        assertEquals(Panels.DOMAINS, period.popup.rows[2].map { it.text })
        val email = Panels.build(Fixtures.input(field = field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))).last().keys
        assertEquals("@", email[2].text)
    }

    @Test
    fun `the period's popup holds the comma first, its hint is the comma`() {
        val period = Panels.build(Fixtures.input()).last().keys[3]
        assertEquals(".", period.text)
        assertEquals(",", period.hint)
        assertEquals(Panels.DEFAULT_PERIOD.near, period.popup.rows[0].map { it.text })
        assertEquals(Panels.DEFAULT_PERIOD.far, period.popup.rows[1].map { it.text })
    }

    @Test
    fun `a multi-line field that wants Send types a new line on hold (SPEC §3-7)`() {
        val send = field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_SEND)
        val action = Panels.build(Fixtures.input(field = send)).last().keys.last()
        assertEquals("\n", action.popup.rows.single().single().text)
        val plain = Panels.build(Fixtures.input(field = field(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_ACTION_SEND))).last().keys.last()
        assertTrue(plain.popup.isEmpty)
    }

    @Test
    fun `symbol pages lead home with ABC and between each other`() {
        val one = Panels.build(Fixtures.input(kind = PanelKind.SYMBOLS))
        assertEquals(KeyKind.LETTERS, one.last().keys.first().kind)
        assertEquals(KeyKind.SYMBOLS_MORE, one[2].keys.first().kind)
        assertEquals("zł", one[1].keys[2].label)
        // No Shift on symbols: a capital never sneaks in
        assertEquals("zł", Panels.build(Fixtures.input(kind = PanelKind.SYMBOLS, upper = true))[1].keys[2].text)
        val two = Panels.build(Fixtures.input(kind = PanelKind.SYMBOLS_MORE))
        assertEquals(KeyKind.SYMBOLS, two[2].keys.first().kind)
        assertTrue(two.flatMap { it.keys }.any { it.text == "„" })
    }

    @Test
    fun `the number keypad shows the sign and decimal keys only where the field takes them`() {
        val plain = Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_NUMBER)))
        assertEquals(4, plain.size)
        assertTrue(plain.all { it.stretch })
        assertEquals(KeyKind.EMPTY, plain[1].keys[3].kind)
        assertEquals(KeyKind.EMPTY, plain[2].keys[3].kind)
        assertEquals(LabelSize.KEYPAD, plain[0].keys[0].labelSize)
        val both = Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL)))
        assertEquals("-", both[1].keys[3].text)
        assertEquals("−", both[1].keys[3].label)
        assertEquals(KeyStyle.FUNCTION, both[1].keys[3].style)
        assertEquals(",", both[2].keys[3].text)
    }

    @Test
    fun `ABC on the date keypad only where the field takes text, always on the phone keypad`() {
        val date = Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)))
        assertEquals(KeyKind.EMPTY, date[3].keys[0].kind)
        val normal = Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_DATETIME)))
        assertEquals(KeyKind.LETTERS, normal[3].keys[0].kind)
        val phone = Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_PHONE)))
        assertEquals(KeyKind.LETTERS, phone[3].keys[0].kind)
        assertEquals("ABC", phone[0].keys[2].sub)
        val pause = phone[1].keys[4]
        assertEquals(KeyKind.PAUSE, pause.kind)
        assertEquals(Panels.PAUSE, pause.text)
        assertEquals(PopupCell(Panels.WAIT, "@wait"), pause.popup.rows.single().single())
        val space = phone[2].keys[4]
        assertEquals(KeyKind.SPACE, space.kind)
        assertEquals("-", space.popup.rows.single().single().text)
    }

    @Test
    fun `the PIN keypad has three columns and no hints`() {
        val pin = Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)))
        assertTrue(pin.all { it.keys.size == 3 })
        assertTrue(keys(pin).all { it.hint == null })
        assertEquals(listOf(KeyKind.DELETE, KeyKind.CHAR, KeyKind.ACTION), pin[3].keys.map { it.kind })
    }

    @Test
    fun `key ids are unique within a panel`() {
        val all = keys(Panels.build(Fixtures.input(numberRow = true)))
        assertEquals(all.size, all.map { it.id }.toSet().size)
    }

    @Test
    fun `the editing panel is a grid of four with ABC and a wide Delete`() {
        val rows = Panels.build(Fixtures.input(kind = PanelKind.EDITING))
        assertEquals(4, rows.size)
        assertTrue(rows.all { it.stretch && it.keys.sumOf { key -> key.width.toDouble() } == 4.0 })
        assertEquals(listOf("line_start", "up", "line_end", "select_all"), rows[0].keys.map { it.text })
        val bottom = rows[3].keys
        assertEquals(listOf(KeyKind.LETTERS, KeyKind.DELETE, KeyKind.EDIT), bottom.map { it.kind })
        assertEquals(2f, bottom[1].width)
        assertTrue(keys(rows).filter { it.kind == KeyKind.EDIT }.all { it.repeats == (it.text in Panels.MOVES) })
        assertTrue(bottom[1].repeats)
    }

    @Test
    fun `the phone keypad's digits all stand level, 1 with a blank line and 0 with its plus`() {
        val digits = keys(Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_PHONE)))).filter { it.text.length == 1 && it.text[0].isDigit() }
        assertEquals(10, digits.size)
        assertTrue(digits.all { it.sub != null })
        assertEquals("", digits.first { it.text == "1" }.sub)
        assertEquals("+", digits.first { it.text == "0" }.sub)
    }

    @Test
    fun `the phone keypad's first key is the dial pause, plus is on 0`() {
        val first = Panels.build(Fixtures.input(kind = PanelKind.KEYPAD, field = field(InputType.TYPE_CLASS_PHONE)))[0].keys[0]
        assertEquals(Panels.PAUSE, first.text)
    }

    @Test
    fun `the emoji key in the comma's place on the letters, the symbols keep the comma (owner, 7 Dec 2026)`() {
        val letters = Panels.build(Fixtures.input().copy(emojiKey = true)).last().keys
        assertEquals(listOf(KeyKind.SYMBOLS, KeyKind.EMOJI, KeyKind.SPACE, KeyKind.CHAR, KeyKind.ACTION), letters.map { it.kind })
        assertEquals(",", Panels.build(Fixtures.input()).last().keys[1].text)
        assertEquals(",", Panels.build(Fixtures.input(kind = PanelKind.SYMBOLS).copy(emojiKey = true)).last().keys[1].text)
    }

    @Test
    fun `the emoji panel keeps the letters' height, its grid and categories in empty slots`() {
        val rows = Panels.build(Fixtures.input(kind = PanelKind.EMOJI))
        assertEquals(4f, rows.sumOf { it.height.toDouble() }.toFloat(), 0.001f)
        assertEquals(listOf(KeyKind.EMPTY), rows[0].keys.map { it.kind })
        assertEquals(listOf(KeyKind.LETTERS, KeyKind.EMPTY, KeyKind.DELETE), rows[1].keys.map { it.kind })
        assertTrue(rows[1].keys.last().repeats)
        val withNumbers = Panels.build(Fixtures.input(kind = PanelKind.EMOJI, numberRow = true))
        assertEquals(Panels.build(Fixtures.input(numberRow = true)).sumOf { it.height.toDouble() }, withNumbers.sumOf { it.height.toDouble() }, 0.001)
    }

    @Test
    fun `the clipboard panel keeps the letters' height, ABC and a slot for Clear all below its cards`() {
        val rows = Panels.build(Fixtures.input(kind = PanelKind.CLIPBOARD))
        assertEquals(4f, rows.sumOf { it.height.toDouble() }.toFloat(), 0.001f)
        assertEquals(listOf(KeyKind.LETTERS, KeyKind.EMPTY), rows[1].keys.map { it.kind })
    }
}
