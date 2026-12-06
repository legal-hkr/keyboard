package sh.hnet.keyboard.ime

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputConnection

/** The field behind the keyboard's current input connection; every call does nothing while there is none. */
class Editor(private val service: InputMethodService) : TextTarget {
    private val connection get() = service.currentInputConnection

    private val keyMap by lazy { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD) }

    override fun before(length: Int): CharSequence? = connection?.getTextBeforeCursor(length, 0)

    override fun after(length: Int): CharSequence? = connection?.getTextAfterCursor(length, 0)

    /** Null where the app doesn't know the text's offset (-1: an InputConnection without its own getSurroundingText), which no move can be measured from (review, 6 Dec 2026). */
    override fun around(length: Int): Around? = connection?.getSurroundingText(length, length, 0)?.takeIf { it.offset >= 0 }?.let { Around(it.text, it.offset, it.selectionStart) }

    /** Once (no monitoring): getSurroundingText would bring the selected text along, a whole document after Select all (review). */
    override fun requestSelection(): Boolean = connection?.requestCursorUpdates(InputConnection.CURSOR_UPDATE_IMMEDIATE) ?: false

    override fun commit(text: String) {
        connection?.commitText(text, 1)
    }

    override fun compose(text: String) {
        connection?.setComposingText(text, 1)
    }

    override fun finishComposing() {
        connection?.finishComposingText()
    }

    override fun composeRegion(start: Int, end: Int) {
        connection?.setComposingRegion(start, end)
    }

    override fun deleteBefore(length: Int) {
        connection?.deleteSurroundingText(length, 0)
    }

    /** A key's press and release. With Shift the Shift key itself goes down first and up last: Android's text fields select only while Shift is held in the field, whatever the arrow's own meta state says (owner's test: Select didn't select). */
    override fun key(code: Int, meta: Int) {
        val connection = connection ?: return
        val time = SystemClock.uptimeMillis()
        val shift = meta and KeyEvent.META_SHIFT_ON != 0
        val held = if (shift) meta or KeyEvent.META_SHIFT_LEFT_ON else meta
        if (shift) connection.sendKeyEvent(event(time, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, held))
        connection.sendKeyEvent(event(time, KeyEvent.ACTION_DOWN, code, held))
        connection.sendKeyEvent(event(time, KeyEvent.ACTION_UP, code, held))
        if (shift) connection.sendKeyEvent(event(time, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, meta and KeyEvent.META_SHIFT_ON.inv()))
    }

    /** As InputMethodService's own key events: from the virtual keyboard, keeping touch mode. */
    private fun event(time: Long, action: Int, code: Int, meta: Int) = KeyEvent(time, time, action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, FLAGS)

    /** Key events for what the virtual keyboard's key map can type (letters, digits, Enter, with Shift for capitals); text for what it can't (ą, an emoji), never split. */
    override fun keyChars(text: String) {
        val connection = connection ?: return
        val events = keyMap.getEvents(text.toCharArray()) ?: return commit(text)
        events.forEach { connection.sendKeyEvent(KeyEvent.changeFlags(it, it.flags or FLAGS)) }
    }

    override fun enter() {
        service.sendKeyChar('\n')
    }

    override fun action(id: Int) {
        connection?.performEditorAction(id)
    }

    override fun menu(id: Int) {
        connection?.performContextMenuAction(id)
    }

    override fun select(start: Int, end: Int) {
        connection?.setSelection(start, end)
    }

    override fun batch(block: () -> Unit) {
        val connection = connection ?: return block()
        connection.beginBatchEdit()
        try {
            block()
        } finally {
            connection.endBatchEdit()
        }
    }

    private companion object {
        const val FLAGS = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
    }
}
