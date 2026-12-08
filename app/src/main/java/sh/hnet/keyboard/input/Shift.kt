package sh.hnet.keyboard.input

/** Shift's three states (SPEC §3.3). */
enum class ShiftMode { OFF, ONCE, LOCKED }

/**
 * Shift's rules (SPEC §3.3), pure: a tap cycles Off and Once, two taps within [DOUBLE_TAP_MS] lock it, a tap when locked turns it off; held while letters are typed with another finger it types capitals and returns to Off on release (chording). Automatic capitals set Once only where the user didn't choose otherwise.
 */
class Shift {
    var mode: ShiftMode = ShiftMode.OFF
        private set

    /** Once came from automatic capitals, not from the user: the next check may take it back. */
    private var automatic = false
    private var lastTap = Long.MIN_VALUE / 2
    private var held = false
    private var typedWhileHeld = false
    private var modeAtDown = ShiftMode.OFF

    /** Letters are capitals now. */
    val upper: Boolean get() = held || mode != ShiftMode.OFF

    /** The user tapped an automatic or chosen Once (or Caps lock) off, until a character is typed or automatic capitals' next verdict: a glide takes no capital then (review). */
    var declined = false
        private set

    /** Once is automatic capitals' (not the user's, not held): a glide works its capital out from the text it goes into (review). */
    val automaticOnce: Boolean get() = mode == ShiftMode.ONCE && automatic && !held

    fun down() {
        held = true
        typedWhileHeld = false
        modeAtDown = mode
    }

    /** Shift's release at [time]: a tap unless letters were typed while it was held; true for a tap. */
    fun up(time: Long): Boolean {
        if (!held) return false
        held = false
        if (typedWhileHeld) {
            if (mode != ShiftMode.LOCKED) mode = ShiftMode.OFF
            automatic = false
            return false
        }
        tap(time, modeAtDown)
        return true
    }

    private fun tap(time: Long, from: ShiftMode) {
        val double = time - lastTap <= DOUBLE_TAP_MS
        mode = when {
            from == ShiftMode.LOCKED -> ShiftMode.OFF
            double -> ShiftMode.LOCKED
            from == ShiftMode.ONCE -> ShiftMode.OFF
            else -> ShiftMode.ONCE
        }
        automatic = false
        declined = mode == ShiftMode.OFF
        // A double tap is two taps, not three: the tap after a lock starts over
        lastTap = if (mode == ShiftMode.LOCKED) Long.MIN_VALUE / 2 else time
    }

    /** A glide began while Shift was held by another finger: its release is no tap (review); Once stays for the glide's word. */
    fun usedWhileHeld() {
        if (held) typedWhileHeld = true
        lastTap = Long.MIN_VALUE / 2
    }

    /** A character was typed: Once is used up (also by a symbol or a digit); while Shift is held the release will turn it off. A double tap needs two Shift taps with nothing typed between them (review: Shift, a letter, Shift locked). */
    fun typed() {
        declined = false
        if (held) typedWhileHeld = true
        lastTap = Long.MIN_VALUE / 2
        if (mode == ShiftMode.ONCE) {
            mode = ShiftMode.OFF
            automatic = false
        }
    }

    /** The gesture holding Shift was dropped (the field went away): no longer held, and no tap either (review: Shift stayed held). */
    fun cancelHold() {
        held = false
        typedWhileHeld = false
    }

    /** Automatic capitals' verdict for the cursor's place: Once where it says so, back to Off where it doesn't, unless the user set Shift. */
    fun automatic(capital: Boolean) {
        if (held || mode == ShiftMode.LOCKED) return
        if (capital && mode == ShiftMode.OFF) {
            mode = ShiftMode.ONCE
            automatic = true
            declined = false
        } else if (!capital && mode == ShiftMode.ONCE && automatic) {
            mode = ShiftMode.OFF
            automatic = false
        }
    }

    /** A new field: Off, nothing held. */
    fun reset() {
        declined = false
        mode = ShiftMode.OFF
        automatic = false
        held = false
        typedWhileHeld = false
        lastTap = Long.MIN_VALUE / 2
    }

    companion object {
        /** Two taps within this make Caps lock (SPEC §3.3). */
        const val DOUBLE_TAP_MS = 300L
    }
}
