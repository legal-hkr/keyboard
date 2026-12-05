package sh.hnet.keyboard.input

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldTest {
    private val text = InputType.TYPE_CLASS_TEXT

    @Test
    fun `passwords of every kind are private and don't compose`() {
        for (variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) {
            val field = Field.of(text or variation, 0)
            assertTrue(field.password)
            assertEquals(Privacy.PASSWORD, field.privacy)
            assertFalse(field.composes)
        }
        assertTrue(Field.of(text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0).visiblePassword)
    }

    @Test
    fun `a numeric password is the PIN keypad, a text password with digits stays text`() {
        val pin = Field.of(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, 0)
        assertEquals(Keypad.PIN, pin.keypad)
        assertEquals(Privacy.PASSWORD, pin.privacy)
        assertEquals(Keypad.LETTERS, Field.of(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, 0).keypad)
    }

    @Test
    fun `number flags, phone and date fields`() {
        val number = Field.of(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, 0)
        assertEquals(Keypad.NUMBER, number.keypad)
        assertTrue(number.decimal)
        assertFalse(number.signed)
        assertFalse(number.text)
        assertEquals(Keypad.PHONE, Field.of(InputType.TYPE_CLASS_PHONE, 0).keypad)
        assertTrue(Field.of(InputType.TYPE_CLASS_DATETIME, 0).dateTimeText)
        assertFalse(Field.of(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME, 0).dateTimeText)
    }

    @Test
    fun `the field's action, and Enter where it asks for none`() {
        assertEquals(Action.SEARCH, Field.of(text, EditorInfo.IME_ACTION_SEARCH).action)
        assertEquals(EditorInfo.IME_ACTION_SEARCH, Field.of(text, EditorInfo.IME_ACTION_SEARCH).editorAction)
        assertEquals(Action.ENTER, Field.of(text, EditorInfo.IME_ACTION_UNSPECIFIED).action)
        assertEquals(Action.ENTER, Field.of(text, EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION).action)
    }

    @Test
    fun `a multi-line field that wants Send keeps a new line on hold`() {
        val composer = Field.of(text or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_SEND)
        assertEquals(Action.SEND, composer.action)
        assertTrue(composer.newLineOnHold)
        assertFalse(Field.of(text or InputType.TYPE_TEXT_FLAG_MULTI_LINE, EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION).newLineOnHold)
        assertFalse(Field.of(text, EditorInfo.IME_ACTION_SEND).newLineOnHold)
    }

    @Test
    fun `no personalized learning, no suggestions, URL and e-mail`() {
        assertEquals(Privacy.NO_LEARNING, Field.of(text, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING).privacy)
        assertFalse(Field.of(text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 0).composes)
        assertTrue(Field.of(text or InputType.TYPE_TEXT_VARIATION_URI, 0).url)
        assertTrue(Field.of(text or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, 0).email)
    }

    @Test
    fun `TYPE_NULL is typed as key events`() {
        val raw = Field.of(InputType.TYPE_NULL, 0)
        assertTrue(raw.raw)
        assertFalse(raw.composes)
        assertEquals(Keypad.LETTERS, raw.keypad)
    }
}
