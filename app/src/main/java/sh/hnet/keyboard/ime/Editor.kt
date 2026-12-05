package sh.hnet.keyboard.ime

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent

/** The field behind the keyboard's current input connection; every call does nothing while there is none. */
class Editor(private val service: InputMethodService) : TextTarget {
    private val connection get() = service.currentInputConnection

    private val keyMap by lazy { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD) }

    override fun before(length: Int): CharSequence? = connection?.getTextBeforeCursor(length, 0)

    override fun around(length: Int): Around? = connection?.getSurroundingText(length, length, 0)?.let { Around(it.text, it.offset) }

    override fun commit(text: String) {
        connection?.commitText(text, 1)
    }

    override fun deleteBefore(length: Int) {
        connection?.deleteSurroundingText(length, 0)
    }

    override fun key(code: Int, meta: Int) {
        val connection = connection ?: return
        val time = SystemClock.uptimeMillis()
        // As InputMethodService's own key events: from the virtual keyboard, keeping touch mode
        connection.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, FLAGS))
        connection.sendKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, FLAGS))
    }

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
