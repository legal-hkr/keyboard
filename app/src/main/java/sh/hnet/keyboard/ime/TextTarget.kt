package sh.hnet.keyboard.ime

import sh.hnet.keyboard.layout.KeyKind

/** The text around the selection as the app reports it: [offset] is where [text] starts in the field, [selectionStart] where the selection starts in [text] (-1: not said). */
data class Around(val text: CharSequence, val offset: Int, val selectionStart: Int = -1)

/**
 * The field the keyboard types into, as the controller sees it (an `InputConnection` in the keyboard, a fake in tests). Every call is one request to the app; none waits for the keyboard's own state.
 */
interface TextTarget {
    /** Up to [length] characters before the cursor (before the selection's start); null when the app doesn't say. */
    fun before(length: Int): CharSequence?

    /** Up to [length] characters after the cursor (after the selection's end); null when the app doesn't say. */
    fun after(length: Int): CharSequence?

    /** The text around the selection, [length] characters each side beyond it; null when the app doesn't say. */
    fun around(length: Int): Around?

    /** Types [text] in place of the selection, or of the composing word where there is one. */
    fun commit(text: String)

    /** The word being typed, underlined as composing text in place of the last one (SPEC §6.1): the cursor after it. */
    fun compose(text: String)

    /** The composing word left as it is, no longer composing. */
    fun finishComposing()

    /** The text from [start] to [end] (the field's places) made the composing word, as typed: a word taken up again. */
    fun composeRegion(start: Int, end: Int)

    /** Removes [length] UTF-16 units before the cursor. */
    fun deleteBefore(length: Int)

    /** A key's press and release (Delete, Enter, the arrows), with [meta] state (Shift for selecting). */
    fun key(code: Int, meta: Int = 0)

    /** Characters for a field that reads key events only (`TYPE_NULL`). */
    fun keyChars(text: String)

    /** Enter as Android's own keyboards send it in a one-line field: the field's default action, else the Enter key. */
    fun enter()

    /** The field's editor action (`EditorInfo.IME_ACTION_*`). */
    fun action(id: Int)

    /** One of the field's own text commands (`android.R.id.selectAll`, `copy`, `cut`, `paste`). */
    fun menu(id: Int)

    /** Sets the selection; [start] is its anchor, so [start] past [end] selects backward. */
    fun select(start: Int, end: Int)

    /** Edits that the app sees as one. */
    fun batch(block: () -> Unit)

    /** Asks the app to report its selection now (the keyboard's `onUpdateCursorAnchorInfo`, offsets only, whatever is selected); false when it won't. */
    fun requestSelection(): Boolean = false
}

/** The keyboard's touch feedback (SPEC §9.1, §3.4, §9.2). */
interface Feedback {
    /** A key went down. */
    fun keyDown()

    /** A popup opened or the space bar became the trackpad. */
    fun longPress()

    /** The trackpad moved the cursor. */
    fun tick()

    /** A key of [kind] typed or acted: its sound, if on (SPEC §9.1: sound on up). */
    fun keyUp(kind: KeyKind)
}
