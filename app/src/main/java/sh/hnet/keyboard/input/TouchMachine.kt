package sh.hnet.keyboard.input

import kotlin.math.abs
import kotlin.math.hypot
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.PopupCell
import sh.hnet.keyboard.layout.PopupLayout

/** What the touch machine asks of the keyboard: the key under a point (in the geometry shown right now) and a key's long-press popup placed in the window. */
interface TouchHost {
    fun hit(x: Float, y: Float): KeyBox?

    /** The popup [box]'s key opens when held; null when it has none. */
    fun popup(box: KeyBox): PopupLayout?
}

/**
 * The machine's measures, in milliseconds and pixels (SPEC §3.4, §8.5, §9.2): the long-press delay (a setting), the slop a held space bar or `?123` moves before it turns into the trackpad or the symbol slide, the popup's dead zone, how far a pressed letter moves before the press follows the finger to another key, and how far below a popup releasing cancels it.
 */
data class TouchConfig(
    val longPressMs: Long,
    val slop: Float,
    val deadZone: Float,
    val slideThreshold: Float,
    val cancelBelow: Float,
    /** Glide typing where it can be (SPEC §8: on, a dictionary, the letters): a letter or Shift moved [slideThreshold] before the long-press delay is a glide. */
    val glide: Boolean = false,
)

/** What the keyboard does in answer to touches; the machine itself types nothing. */
sealed interface TouchEffect {
    /** A key went down (haptic and the press morph in this frame; a letter's preview, SPEC §9.1). */
    data class Pressed(val box: KeyBox) : TouchEffect

    /** The key came up or the finger left it. */
    data class Released(val box: KeyBox) : TouchEffect

    /** A character key typed its text, or a popup's choice ([text]), as the key showed it when pressed; a [sh.hnet.keyboard.layout.Key.cased] letter takes its case from Shift as it is typed (rolling at a sentence's start). */
    data class Type(val box: KeyBox, val text: String) : TouchEffect

    /** A function key was tapped (space, Delete once, the action key, `?123`, `ABC`, `=\<`). */
    data class Tap(val box: KeyBox) : TouchEffect

    /** A popup choice that isn't text: the action key's new line. */
    data class Choose(val box: KeyBox, val cell: PopupCell) : TouchEffect

    data class ShiftDown(val time: Long) : TouchEffect

    data class ShiftUp(val time: Long) : TouchEffect

    /** Shift's finger was dropped with the gesture ([TouchMachine.cancel]): no longer held, and no tap. */
    data object ShiftCanceled : TouchEffect

    /** The long-press tick (SPEC §3.4): a popup opened, or the space bar became the trackpad. */
    data object LongPress : TouchEffect

    data class PopupOpened(val box: KeyBox, val layout: PopupLayout) : TouchEffect

    /** The selected cell (row, column); null when releasing would cancel. */
    data class PopupSelected(val cell: Pair<Int, Int>?) : TouchEffect

    data object PopupClosed : TouchEffect

    /** A repeating key held (SPEC §3.10, §14): Delete's one more character, or a whole word after a while; an editing move once more. */
    data class Repeat(val box: KeyBox, val word: Boolean) : TouchEffect

    data object TrackpadStarted : TouchEffect

    /** The finger moved by [dx], [dy] pixels since the last move, at [time] (the cursor's speed follows it, SPEC §9.2). */
    data class TrackpadMoved(val dx: Float, val dy: Float, val time: Long) : TouchEffect

    /** A second finger came down on the trackpad: selecting from the cursor (SPEC §9.2). */
    data object TrackpadSelecting : TouchEffect

    data object TrackpadEnded : TouchEffect

    /** `?123` was slid off: the symbols show now, under the finger (SPEC §9.3). */
    data object SlideStarted : TouchEffect

    /** The slide's finger came up: back to the letters. */
    data object SlideEnded : TouchEffect

    /** A glide began (SPEC §8): its path so far, [fromShift] where it started on Shift (the word gets its capital, §8.5). */
    data class GlideStarted(val points: List<Pair<Float, Float>>, val time: Long, val fromShift: Boolean) : TouchEffect

    /** The glide's finger moved to [x], [y] at [time]. */
    data class GlideMoved(val x: Float, val y: Float, val time: Long) : TouchEffect

    /** The glide's finger lifted: its whole path, for the decoder. */
    data class GlideEnded(val points: List<Pair<Float, Float>>) : TouchEffect

    /** The glide was dropped (the field went away): nothing typed. */
    data object GlideCanceled : TouchEffect
}

/**
 * Touches on the keys area turned into the keyboard's actions (SPEC §3.3–§3.10, §8.5, §9), pure so every rule is tested without a screen: one owner for the whole area, so a touch anywhere goes to a key, a press can slide to the next key, fast typists roll from key to key, a held key opens its popup with a dead zone, the space bar holds or drags into the trackpad, `?123` slides into the symbols, Delete and the editing moves repeat and Shift chords.
 *
 * Times are the events' own (milliseconds); the keyboard calls [tick] at [nextDeadline] for long presses and repeats. Each call returns the effects in order.
 */
class TouchMachine(private val host: TouchHost, var config: TouchConfig) {
    private enum class Mode { PRESS, POPUP, TRACKPAD, SELECTING, SLIDE, GLIDE, DONE }

    private class Pointer(var box: KeyBox?, var x: Float, var y: Float, val downTime: Long, var mode: Mode) {
        var startX = x
        var startY = y
        var deadline: Long? = null
        var popup: PopupLayout? = null
        var originX = 0f
        var originY = 0f
        var free = false
        var selected: Pair<Int, Int>? = null
        var repeated = false
        var sliding = false

        /** The `?123` key a symbol slide started from, until the finger leaves its place. */
        var slideFrom: KeyBox? = null

        /** A glide's path. */
        val path = ArrayList<Pair<Float, Float>>()

        /** Shift held while another finger came down: a modifier for that finger's keys, no glide of its own (review: a thumb's drift turned it into one). */
        var chorded = false
    }

    private val pointers = LinkedHashMap<Long, Pointer>()

    /** Some finger is down. */
    val active: Boolean get() = pointers.isNotEmpty()

    /** A glide is on: no key previews, the trail drawn (SPEC §8.2, §8.5). */
    val gliding: Boolean get() = pointers.values.any { it.mode == Mode.GLIDE }

    /** The trackpad is on: the keys lose their labels (SPEC §9.2). */
    val trackpad: Boolean get() = pointers.values.any { it.mode == Mode.TRACKPAD }

    /** The next time [tick] has work: a long press or a repeat. */
    fun nextDeadline(): Long? = pointers.values.mapNotNull { it.deadline }.minOrNull()

    fun down(id: Long, x: Float, y: Float, time: Long): List<TouchEffect> {
        val effects = mutableListOf<TouchEffect>()
        for (other in pointers.values) if (other.box?.key?.kind == KeyKind.SHIFT) other.chorded = true
        // A finger on the trackpad: the new one selects (SPEC §9.2)
        if (pointers.values.any { it.mode == Mode.TRACKPAD }) {
            pointers[id] = Pointer(null, x, y, time, Mode.SELECTING)
            effects += TouchEffect.TrackpadSelecting
            return effects
        }
        // A popup open or a glide on: the other fingers wait until it's done
        if (pointers.values.any { it.mode == Mode.POPUP || it.mode == Mode.GLIDE }) {
            pointers[id] = Pointer(null, x, y, time, Mode.DONE)
            return effects
        }
        // Rolling (SPEC §9.1): a new key down types the letter or space still held
        for (other in pointers.values) {
            val box = other.box ?: continue
            if (other.mode != Mode.PRESS) continue
            when (box.key.kind) {
                KeyKind.CHAR, KeyKind.PAUSE -> effects += TouchEffect.Type(box, box.key.text)
                KeyKind.SPACE -> effects += TouchEffect.Tap(box)
                else -> continue
            }
            effects += TouchEffect.Released(box)
            other.mode = Mode.DONE
            other.deadline = null
        }
        val box = host.hit(x, y)?.takeIf { it.key.kind != KeyKind.EMPTY }
        val pointer = Pointer(box, x, y, time, if (box == null) Mode.DONE else Mode.PRESS)
        pointers[id] = pointer
        box ?: return effects
        effects += TouchEffect.Pressed(box)
        // A glide's path from the finger's first point: the decoder needs all of it (the moves before it turned into a glide too)
        if (config.glide && glidesFrom(box)) pointer.path += x to y
        pointer.deadline = when {
            box.key.kind == KeyKind.SHIFT -> {
                effects += TouchEffect.ShiftDown(time)
                null
            }
            box.key.repeats -> time + REPEAT_START_MS
            box.key.kind == KeyKind.SPACE -> time + config.longPressMs
            else -> if (box.key.popup.isEmpty) null else time + config.longPressMs
        }
        return effects
    }

    fun move(id: Long, x: Float, y: Float, time: Long): List<TouchEffect> {
        val pointer = pointers[id] ?: return emptyList()
        val effects = mutableListOf<TouchEffect>()
        val dx = x - pointer.x
        val dy = y - pointer.y
        pointer.x = x
        pointer.y = y
        when (pointer.mode) {
            Mode.TRACKPAD -> effects += TouchEffect.TrackpadMoved(dx, dy, time)
            Mode.POPUP -> select(pointer, effects)
            Mode.SLIDE -> follow(pointer, effects)
            Mode.GLIDE -> {
                pointer.path += x to y
                effects += TouchEffect.GlideMoved(x, y, time)
            }
            Mode.PRESS -> {
                val box = pointer.box ?: return effects
                val traveled = hypot(x - pointer.startX, y - pointer.startY)
                if (pointer.path.isNotEmpty()) pointer.path += x to y
                // Half a pitch before the long-press delay (the popup would have opened, and from then movement only selects in it): a glide (SPEC §8.5), from a letter or Shift
                // One glide at a time; Shift held for another finger's keys never glides (review)
                // The key the finger came down on decides (its path starts only there): a period moved onto a letter isn't a glide (review: the period was lost)
                if (config.glide && pointer.path.isNotEmpty() && traveled > config.slideThreshold && glidesFrom(box) && !(box.key.kind == KeyKind.SHIFT && pointer.chorded) &&
                    pointers.values.none { it !== pointer && (it.mode == Mode.GLIDE || (it.mode == Mode.PRESS && it.box?.key?.kind == KeyKind.CHAR)) }
                ) {
                    val fromShift = box.key.kind == KeyKind.SHIFT
                    // Shift held for the glide's capital, not a tap (it's no longer held)
                    if (fromShift) effects += TouchEffect.ShiftCanceled
                    effects += TouchEffect.Released(box)
                    pointer.mode = Mode.GLIDE
                    pointer.deadline = null
                    pointer.box = null
                    effects += TouchEffect.GlideStarted(pointer.path.toList(), time, fromShift)
                    return effects
                }
                when (box.key.kind) {
                    KeyKind.SPACE -> if (abs(x - pointer.startX) > config.slop && box.key.popup.isEmpty) {
                        // A drag along the space bar starts the trackpad at once (SPEC §9.2)
                        pointer.mode = Mode.TRACKPAD
                        pointer.deadline = null
                        effects += TouchEffect.TrackpadStarted
                        effects += TouchEffect.TrackpadMoved(x - pointer.startX, y - pointer.startY, time)
                    }
                    KeyKind.SYMBOLS -> if (box.key.slides && traveled > config.slop) {
                        effects += TouchEffect.Released(box)
                        effects += TouchEffect.SlideStarted
                        pointer.mode = Mode.SLIDE
                        pointer.slideFrom = box.takeIf { it.touch.contains(x, y) }
                        pointer.box = null
                        pointer.deadline = null
                    }
                    KeyKind.CHAR -> if (pointer.sliding || traveled > config.slideThreshold) {
                        // Without glide typing (off, no dictionary, the symbols), the press follows the finger to the key it's on
                        pointer.sliding = true
                        val under = host.hit(x, y)?.takeIf { it.key.kind == KeyKind.CHAR }
                        if (under != null && under.key.id != box.key.id) {
                            effects += TouchEffect.Released(box)
                            effects += TouchEffect.Pressed(under)
                            pointer.box = under
                            pointer.deadline = if (under.key.popup.isEmpty) null else time + config.longPressMs
                        }
                    }
                    else -> Unit
                }
            }
            Mode.SELECTING, Mode.DONE -> Unit
        }
        return effects
    }

    fun up(id: Long, time: Long): List<TouchEffect> {
        val pointer = pointers.remove(id) ?: return emptyList()
        val effects = mutableListOf<TouchEffect>()
        val box = pointer.box
        when (pointer.mode) {
            Mode.PRESS -> if (box != null) {
                when (box.key.kind) {
                    KeyKind.CHAR, KeyKind.PAUSE -> effects += TouchEffect.Type(box, box.key.text)
                    KeyKind.SHIFT -> {
                        // A chord let go Shift first: its letters, held a while already, are typed before Shift goes up, so they take its capital and Shift ends as a chord (review, 6 Dec 2026); a letter just down is a fast typist's roll out of a tap on Shift, which stays a tap (it may turn Caps lock off)
                        for (other in pointers.values) {
                            val held = other.box ?: continue
                            if (other.mode != Mode.PRESS || other.downTime < pointer.downTime || time - other.downTime < CHORD_MS) continue
                            if (held.key.kind != KeyKind.CHAR && held.key.kind != KeyKind.PAUSE) continue
                            effects += TouchEffect.Type(held, held.key.text)
                            effects += TouchEffect.Released(held)
                            other.mode = Mode.DONE
                            other.deadline = null
                        }
                        effects += TouchEffect.ShiftUp(time)
                    }
                    // A key that repeated was its own taps
                    KeyKind.DELETE, KeyKind.EDIT -> if (!pointer.repeated) effects += TouchEffect.Tap(box)
                    KeyKind.EMPTY -> Unit
                    else -> effects += TouchEffect.Tap(box)
                }
                effects += TouchEffect.Released(box)
            }
            Mode.POPUP -> {
                val layout = pointer.popup
                val cell = pointer.selected?.let { (row, col) -> layout?.popup?.rows?.getOrNull(row)?.getOrNull(col) }
                if (box != null && cell != null) {
                    effects += when (box.key.kind) {
                        KeyKind.ACTION -> TouchEffect.Choose(box, cell)
                        else -> TouchEffect.Type(box, cell.text)
                    }
                }
                effects += TouchEffect.PopupClosed
                if (box != null) effects += TouchEffect.Released(box)
            }
            Mode.TRACKPAD -> {
                effects += TouchEffect.TrackpadEnded
                if (box != null) effects += TouchEffect.Released(box)
            }
            Mode.GLIDE -> effects += TouchEffect.GlideEnded(pointer.path.toList())
            Mode.SLIDE -> {
                if (box != null) {
                    if (box.key.kind == KeyKind.CHAR) effects += TouchEffect.Type(box, box.key.text)
                    effects += TouchEffect.Released(box)
                }
                // A finger that never left `?123`'s place: a tap that moved a little, with a tap's sound, and the symbols stay (review, 6 Dec 2026)
                val from = pointer.slideFrom
                if (from != null) effects += TouchEffect.Tap(from) else effects += TouchEffect.SlideEnded
            }
            // Lifting the second finger keeps the selection; lifting both ends the trackpad (SPEC §9.2)
            Mode.SELECTING, Mode.DONE -> Unit
        }
        return effects
    }

    fun tick(time: Long): List<TouchEffect> {
        val effects = mutableListOf<TouchEffect>()
        for (pointer in pointers.values) {
            val deadline = pointer.deadline ?: continue
            if (deadline > time || pointer.mode != Mode.PRESS) continue
            val box = pointer.box ?: continue
            when {
                box.key.repeats -> {
                    pointer.repeated = true
                    // Only Delete goes on to whole words
                    val word = box.key.kind == KeyKind.DELETE && time - pointer.downTime >= WORDS_AFTER_MS
                    effects += TouchEffect.Repeat(box, word)
                    // From now, not from the missed deadline: a late tick doesn't burst
                    pointer.deadline = time + if (word) WORDS_EVERY_MS else REPEAT_EVERY_MS
                }
                box.key.kind == KeyKind.SPACE -> {
                    pointer.deadline = null
                    val layout = if (box.key.popup.isEmpty) null else host.popup(box)
                    if (layout == null) {
                        // Held still: the trackpad, with the long-press tick (SPEC §9.2)
                        pointer.mode = Mode.TRACKPAD
                        effects += TouchEffect.LongPress
                        effects += TouchEffect.TrackpadStarted
                    } else {
                        open(pointer, box, layout, effects)
                    }
                }
                else -> {
                    pointer.deadline = null
                    host.popup(box)?.let { open(pointer, box, it, effects) }
                }
            }
        }
        return effects
    }

    /** The field went away (SPEC §20): every gesture is dropped, nothing typed. */
    fun cancel(): List<TouchEffect> {
        val effects = mutableListOf<TouchEffect>()
        for (pointer in pointers.values) {
            when (pointer.mode) {
                Mode.POPUP -> effects += TouchEffect.PopupClosed
                Mode.TRACKPAD -> effects += TouchEffect.TrackpadEnded
                Mode.SLIDE -> effects += TouchEffect.SlideEnded
                Mode.GLIDE -> effects += TouchEffect.GlideCanceled
                else -> Unit
            }
            pointer.box?.takeIf { pointer.mode != Mode.DONE }?.let { box ->
                if (pointer.mode == Mode.PRESS && box.key.kind == KeyKind.SHIFT) effects += TouchEffect.ShiftCanceled
                effects += TouchEffect.Released(box)
            }
        }
        pointers.clear()
        return effects
    }

    private fun open(pointer: Pointer, box: KeyBox, layout: PopupLayout, effects: MutableList<TouchEffect>) {
        pointer.mode = Mode.POPUP
        pointer.popup = layout
        pointer.originX = pointer.x
        pointer.originY = pointer.y
        pointer.free = false
        pointer.selected = 0 to 0
        effects += TouchEffect.LongPress
        effects += TouchEffect.PopupOpened(box, layout)
        effects += TouchEffect.PopupSelected(pointer.selected)
    }

    /** The popup's selection under the finger: the first choice until the finger leaves the dead zone (SPEC §3.4), then the cell it's on. */
    private fun select(pointer: Pointer, effects: MutableList<TouchEffect>) {
        val layout = pointer.popup ?: return
        if (!pointer.free && hypot(pointer.x - pointer.originX, pointer.y - pointer.originY) < config.deadZone) return
        pointer.free = true
        // A row's height below the popup, and never within the pressed key's own touch area: the finger starts on the key, a row under the popup (SPEC §3.4; review, 6 Dec 2026)
        val below = maxOf(config.cancelBelow, (pointer.box?.touch?.bottom ?: 0f) - layout.container.bottom)
        val cell = layout.cellAt(pointer.x, pointer.y, below)
        if (cell != pointer.selected) {
            pointer.selected = cell
            effects += TouchEffect.PopupSelected(cell)
        }
    }

    /** A glide starts on a letter or Shift only (review: a period, a comma, @ or a digit moved a little stays that key, the press following the finger). */
    private fun glidesFrom(box: KeyBox): Boolean {
        if (box.key.kind == KeyKind.SHIFT) return true
        val text = box.key.text
        return box.key.kind == KeyKind.CHAR && text.codePointCount(0, text.length) == 1 && Character.isLetter(text.codePointAt(0))
    }

    /** The symbol slide's finger on the symbols: the key under it is the one pressed (SPEC §9.3). */
    private fun follow(pointer: Pointer, effects: MutableList<TouchEffect>) {
        // Nothing pressed while the finger is still on `?123`'s place (the symbols' ABC is there)
        if (pointer.slideFrom?.touch?.contains(pointer.x, pointer.y) == true) return
        pointer.slideFrom = null
        val under = host.hit(pointer.x, pointer.y)?.takeIf { it.key.kind != KeyKind.EMPTY }
        if (under?.key?.id == pointer.box?.key?.id) return
        pointer.box?.let { effects += TouchEffect.Released(it) }
        under?.let { effects += TouchEffect.Pressed(it) }
        pointer.box = under
    }

    companion object {
        /** How long a letter is held down with Shift before Shift lifts for the two to be a chord rather than a roll out of a tap on Shift. */
        const val CHORD_MS = 60L

        /** Delete held (SPEC §3.10): repeats after 400 ms every 50 ms; after 1.5 s whole words every 150 ms. */
        const val REPEAT_START_MS = 400L
        const val REPEAT_EVERY_MS = 50L
        const val WORDS_AFTER_MS = 1500L
        const val WORDS_EVERY_MS = 150L
    }
}
