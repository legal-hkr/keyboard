package sh.hnet.keyboard.ime

import android.R as AndroidR
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import sh.hnet.keyboard.OneHanded
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.input.Action
import sh.hnet.keyboard.input.CursorSteps
import sh.hnet.keyboard.input.Field
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.input.Keypad
import sh.hnet.keyboard.input.Privacy
import sh.hnet.keyboard.input.Shift
import sh.hnet.keyboard.input.ShiftMode
import sh.hnet.keyboard.input.Steps
import sh.hnet.keyboard.input.TextRules
import sh.hnet.keyboard.input.TouchConfig
import sh.hnet.keyboard.input.TouchEffect
import sh.hnet.keyboard.input.TouchHost
import sh.hnet.keyboard.input.TouchMachine
import sh.hnet.keyboard.layout.Block
import sh.hnet.keyboard.layout.BubbleMetrics
import sh.hnet.keyboard.layout.Casing
import sh.hnet.keyboard.layout.Geometry
import sh.hnet.keyboard.layout.Key
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyGeometry
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.Keyboard
import sh.hnet.keyboard.layout.LayoutStore
import sh.hnet.keyboard.layout.Metrics
import sh.hnet.keyboard.layout.PanelInput
import sh.hnet.keyboard.layout.PanelKind
import sh.hnet.keyboard.layout.PanelRow
import sh.hnet.keyboard.layout.Panels
import sh.hnet.keyboard.layout.Popup
import sh.hnet.keyboard.layout.PopupCell
import sh.hnet.keyboard.layout.PopupLayout
import sh.hnet.keyboard.layout.PopupMetrics
import sh.hnet.keyboard.layout.Split

/**
 * The keys area's measures in pixels for the screen and the height (SPEC §2.4, §3.1, §3.4, §3.5, §9.2): the rows, the popups and the preview bubble, the touch machine's distances, the trackpad's travel per character and line, and where the keys area starts below the window's top (popups and previews may rise over the strip and the preview zone).
 */
data class Measures(
    val metrics: Metrics,
    val popup: PopupMetrics,
    /** A popup cell's width: 36 dp, a word's (the domains) 44. */
    val cell: Float,
    val wideCell: Float,
    val bubble: BubbleMetrics,
    val slop: Float,
    val deadZone: Float,
    val keysTop: Float,
    /** Room around a word's label in a popup cell. */
    val labelPadding: Float,
    /** The language list's check mark with its gap from the name (`CHECK_SIZE + CHECK_GAP`). */
    val checkWidth: Float,
    val slowPerCharacter: Float,
    val fastPerCharacter: Float,
    val perLine: Float,
    val slowSpeed: Float,
    val fastSpeed: Float,
    /** The screen is large (smallest width 600 dp and more): the split keyboard, no one-handed mode (SPEC §10.2, §10.3). */
    val largeScreen: Boolean,
    /** The one-handed keys' width (300 dp), the split halves' pitch (56 dp), the split halves' distance from the window's sides (8 dp) and a large screen's whole keyboard's widest (600 dp). */
    val oneHandedWidth: Float,
    val splitPitch: Float,
    val splitMargin: Float,
    val centeredWidth: Float,
)

/** The key preview's bubble (SPEC §3.5): the key, what it will type, and whether the finger is still on it (the bubble stays 70 ms after it lifts). */
data class Preview(val box: KeyBox, val text: String, val held: Boolean = true)

/** The long-press popup that is open, with its selected cell (row, column); null when releasing would cancel. */
data class OpenPopup(val box: KeyBox, val layout: PopupLayout, val selected: Pair<Int, Int>?)

/**
 * The keyboard's state and its answers to touches (SPEC §3–§5, §9, §11): it feeds the touch machine, applies its effects to the field through [target], and holds what the keys area shows (the panel's keys and their places, Shift, the pressed keys, the preview, the popup, the trackpad). Free of Android's views, so its rules run in tests with a fake field.
 */
class KeyboardController(
    private val target: TextTarget,
    private val feedback: Feedback,
    private val store: LayoutStore,
    keyboard: Keyboard,
    /** Now, in the touch events' time base (`SystemClock.uptimeMillis`). */
    private val clock: () -> Long,
) : TouchHost {
    var keyboard by mutableStateOf(keyboard)
        private set

    /** The keyboards the language key cycles through, in the user's order (SPEC §3.11). */
    var keyboards: List<Keyboard> by mutableStateOf(listOf(keyboard))
        private set

    /** The keyboard used before the current one: the language list's preselected choice, so hold and release flips back (SPEC §3.11). */
    private var previous: Keyboard? = null

    /** Called when the user switches the keyboard, so Android follows (its current subtype). */
    var onKeyboard: (Keyboard) -> Unit = {}

    /** A pair's name, "English + Polski" (`label_space_pair`). */
    var pairName: (String, String) -> String = { name, partner -> "$name + $partner" }

    /** What the space bar says (SPEC §3.9): the keyboard's own name, a pair's both. */
    val spaceName: String get() = keyboard.partner?.let { pairName(keyboard.name, it.name) } ?: keyboard.name

    var field by mutableStateOf(Field.DEFAULT)
        private set

    /** The phone wasn't unlocked since it started (SPEC §11). */
    var locked by mutableStateOf(false)

    var settings by mutableStateOf(KeyboardSettings())
        private set

    var panel by mutableStateOf(PanelKind.LETTERS)
        private set

    var rows: List<PanelRow> by mutableStateOf(emptyList())
        private set

    /** The keys' places, once the keys area's width is known. */
    var geometry: KeyGeometry? by mutableStateOf(null)
        private set

    /** Shift as shown: held without a letter typed yet it shows Once. */
    var shiftMode by mutableStateOf(ShiftMode.OFF)
        private set

    /** The keys under a finger, by id. */
    val pressed = mutableStateMapOf<Int, Boolean>()

    var preview: Preview? by mutableStateOf(null)
        private set

    var popup: OpenPopup? by mutableStateOf(null)
        private set

    /** The space bar's trackpad is on: the keys lose their labels (SPEC §9.2). */
    var trackpad by mutableStateOf(false)
        private set

    /** The editing panel's Select is on: its moves extend the selection (SPEC §14). */
    var selectMode by mutableStateOf(false)
        private set

    /** Some text is selected. */
    var hasSelection by mutableStateOf(false)
        private set

    /** The editing panel's Copy and Cut work (SPEC §14): text is selected, and not in a password, which Android never copies. */
    val canCopy: Boolean get() = hasSelection && !hidden

    /** A password the field hides: no copying and no key preview. A visible password (often only a field without suggestions) shows its text, and Android copies it (review, 6 Dec 2026). */
    private val hidden: Boolean get() = this.field.password && !this.field.visiblePassword

    /** One-handed mode and its side (SPEC §10.3); the keyboard stores it. */
    var oneHanded by mutableStateOf(OneHanded())
        private set

    /** The one-handed mode's free column beside the keys, in the keys area's pixels; null when the keys are full width. */
    var sideColumn: ClosedFloatingPointRange<Float>? by mutableStateOf(null)
        private set

    /** Called when the user changes one-handed mode, to keep it. */
    var onOneHanded: (OneHanded) -> Unit = {}

    /** When the touch machine next needs [tick]. */
    var deadline: Long? by mutableStateOf(null)
        private set

    var measures: Measures? = null
        private set

    /** Why nothing is learned (SPEC §11): the field's reason first, then the lock. */
    val privacy: Privacy
        get() = when {
            this.field.privacy != Privacy.NONE -> this.field.privacy
            locked -> Privacy.LOCKED
            else -> Privacy.NONE
        }

    private val shift = Shift()
    private val machine = TouchMachine(this, touchConfig())
    private var width = 0f
    private var steps: CursorSteps? = null
    private var builtUpper = false

    // The field's selection as last reported or followed (-1: unknown)
    private var selectionStart = -1
        set(value) {
            field = value
            hasSelection = value >= 0 && value != selectionEnd
        }
    private var selectionEnd = -1
        set(value) {
            field = value
            hasSelection = selectionStart >= 0 && selectionStart != value
        }

    /** The panel the editing panel came from, where `ABC` and the Editing tool lead back (SPEC §2.2). */
    private var beforeEditing = PanelKind.LETTERS

    /** The app reported a selection while a finger was down: Shift is recomputed once the fingers lift (review: a held editing move left it stale). */
    private var capitalsStale = false

    /** The letters were opened from a keypad's `ABC` (SPEC §5). */
    private var fromKeypad = false

    /** A symbol (not a digit) was typed on the symbols: a space brings the letters back (SPEC §4). */
    private var lettersAfterSpace = false

    /** When this keyboard last typed a space, for the double space's period (SPEC §3.9). */
    private var lastSpace: Long? = null

    private var selecting = false
    private var anchor = -1
    private var cursor = -1

    /** Arrow keys the trackpad sent whose new cursor the app hasn't reported yet: until it does (or [ARROW_WAIT_MS] passed), the trackpad sends nothing more (review, 6 Dec 2026: a guard asked before each of several arrows saw the cursor's old place, and the last one went past the text's edge, moving the focus away). */
    private var pendingKeys = 0

    /** When the last arrow was sent ([clock]). */
    private var arrowAt = 0L

    /** Measures a popup cell's label as drawn, after an app string it names ("@wait") is put in; set by the keys area. */
    var labelWidth: (String) -> Float = { 0f }

    // Input

    fun down(id: Long, x: Float, y: Float, time: Long) = apply(machine.down(id, x, y, time))

    fun move(id: Long, x: Float, y: Float, time: Long) = apply(machine.move(id, x, y, time))

    fun up(id: Long, time: Long) = apply(machine.up(id, time))

    fun tick(time: Long) = apply(machine.tick(time))

    /** The touches were taken away (the system's cancel): nothing typed. */
    fun cancel() = apply(machine.cancel())

    // The field and the window

    /** A field got the keyboard (SPEC §5): its keypad or the letters, Shift as its text asks. The same field restarted by its app keeps the panel, Shift and the gesture (review: Caps lock and the symbols were lost on every restart). */
    fun start(field: Field, selectionStart: Int, selectionEnd: Int, restarting: Boolean = false) {
        if (restarting && field == this.field) {
            // A restart by Android itself (a rotation) brings the EditorInfo of the field's first start, its selection as old as that: unknown until the app reports it, where it will (review, 6 Dec 2026)
            val asked = target.requestSelection()
            this.selectionStart = if (asked) -1 else selectionStart
            this.selectionEnd = if (asked) -1 else selectionEnd
            if (!machine.active) updateCapitals()
            return
        }
        apply(machine.cancel())
        this.field = field
        shift.reset()
        panel = if (field.keypad == Keypad.LETTERS) PanelKind.LETTERS else PanelKind.KEYPAD
        selectMode = false
        fromKeypad = false
        lettersAfterSpace = false
        lastSpace = null
        preview = null
        pressed.clear()
        this.selectionStart = selectionStart
        this.selectionEnd = selectionEnd
        build()
        updateCapitals()
    }

    /** The field went away or the keyboard hid (SPEC §20): every gesture dropped, nothing typed. */
    fun finish() {
        apply(machine.cancel())
        preview = null
    }

    /** The app reports the selection. The keyboard's own edits were already followed (their report changes nothing); anything else moved the cursor. */
    fun selectionChanged(start: Int, end: Int) {
        if (trackpad) {
            // Only the arrow keys' results matter; the trackpad's own selections are known already, and their late reports would put the cursor back
            if (pendingKeys > 0) {
                pendingKeys--
                selectionStart = start
                selectionEnd = end
                cursor = if (selecting && start == anchor) end else if (selecting) start else end
            }
            return
        }
        if (start == selectionStart && end == selectionEnd) return
        selectionStart = start
        selectionEnd = end
        // The cursor moved elsewhere: a space typed there is not a double space (review)
        lastSpace = null
        if (machine.active) capitalsStale = true else updateCapitals()
    }

    fun resize(width: Float, measures: Measures) {
        if (width == this.width && measures == this.measures) return
        this.width = width
        this.measures = measures
        machine.config = touchConfig()
        steps = CursorSteps(measures.slowPerCharacter, measures.fastPerCharacter, measures.perLine, measures.slowSpeed, measures.fastSpeed)
        // Built again, not only placed: a screen that became large or small changes the rows too (the mirrored editing panel; review)
        build()
    }

    fun update(settings: KeyboardSettings) {
        if (settings == this.settings) return
        // The keys change under no finger (review: Settings beside the keyboard in split screen)
        if (machine.active) apply(machine.cancel())
        this.settings = settings
        machine.config = touchConfig()
        build()
        updateCapitals()
    }

    /** The user's keyboards, built again when the list or the phone's language changes; the current one stays if it's still there (by its language), else the first, and Android hears of that (review). */
    fun useKeyboards(list: List<Keyboard>) {
        if (list.isEmpty() || list == keyboards) return
        // The keys change under no finger (review)
        if (machine.active) apply(machine.cancel())
        keyboards = list
        previous = previous?.let { old -> list.firstOrNull { it.tag == old.tag } }
        val kept = list.firstOrNull { it.tag == keyboard.tag }
        if (kept == null) {
            switchTo(list.first(), notify = true)
        } else {
            keyboard = kept
            // The language key comes or goes with the list's size
            build()
        }
    }

    /** Android's current subtype changed (its own language switch, or the keyboard starting): the keyboard of that language, where the list has it. Android's late answer to an earlier switch of ours is not one (review: two quick taps flipped back). */
    fun selectLanguage(tag: String?) {
        val asked = asked
        if (asked != null && clock() - askedAt < ANSWER_MS) {
            if (tag == asked) this.asked = null
            return
        }
        val chosen = keyboards.firstOrNull { it.tag == tag } ?: return
        if (chosen != keyboard && machine.active) apply(machine.cancel())
        switchTo(chosen, notify = false)
    }

    /** The language last asked of Android, and when: its answers until then are ours coming back. */
    private var asked: String? = null
    private var askedAt = 0L

    private fun switchTo(chosen: Keyboard, notify: Boolean) {
        if (chosen == keyboard) return
        if (chosen.tag != keyboard.tag) previous = keyboard
        keyboard = chosen
        // A space before the switch and one after it are not a double space (review)
        lastSpace = null
        build()
        if (notify) {
            asked = chosen.tag
            askedAt = clock()
            onKeyboard(chosen)
        }
    }

    /** One-handed mode as stored (the store's first value, or another keyboard window's change). */
    fun restore(value: OneHanded) {
        if (value == oneHanded) return
        // The keys move under no finger, as with the settings (review, 6 Dec 2026)
        if (machine.active) apply(machine.cancel())
        oneHanded = value
        build()
    }

    /** The strip's One-handed tool (SPEC §7.1, §10.3): the mode on, or off again. */
    fun toggleOneHanded() = changeOneHanded(oneHanded.copy(on = !oneHanded.on))

    /** The free column's Move button: the keys to the other side. */
    fun switchSide() = changeOneHanded(oneHanded.copy(side = if (oneHanded.side == Side.LEFT) Side.RIGHT else Side.LEFT))

    /** The free column's Full width button. */
    fun fullWidth() = changeOneHanded(oneHanded.copy(on = false))

    private fun changeOneHanded(value: OneHanded) {
        apply(machine.cancel())
        restore(value)
        onOneHanded(value)
    }

    /** The strip's Editing tool (SPEC §7.1, §14): the editing panel, or back from it. */
    fun toggleEditing() {
        apply(machine.cancel())
        if (panel == PanelKind.EDITING) {
            showPanel(beforeEditing)
        } else {
            beforeEditing = panel
            showPanel(PanelKind.EDITING)
        }
    }

    /** The bubble's 70 ms after the finger lifted are over (SPEC §3.5). */
    fun dropPreview(shown: Preview) {
        if (preview == shown) preview = null
    }

    // TouchHost

    override fun hit(x: Float, y: Float): KeyBox? = geometry?.hit(x, y)

    override fun popup(box: KeyBox): PopupLayout? {
        val measures = measures ?: return null
        if (box.key.kind == KeyKind.LANGUAGE) return languages(box, measures)
        if (box.key.popup.isEmpty) return null
        return PopupLayout.place(box.key.popup, box.visual, width, measures.popup, windowTop = -measures.keysTop) { row ->
            // A word (the domains, Pause's Wait) as wide as its longest label, at least the wide cell (review: "Czekanie" was cut)
            if (row.any { it.label.codePointCount(0, it.label.length) > 1 }) maxOf(measures.wideCell, row.maxOf { labelWidth(it.label) } + measures.labelPadding) else measures.cell
        }
    }

    /**
     * The language key's list (SPEC §3.11): a vertical popup, nearest the finger and preselected the keyboard used before the current one, above it the others in the user's order, the current one checked; all cells as wide as the longest name.
     */
    private fun languages(box: KeyBox, measures: Measures): PopupLayout? {
        if (keyboards.size < 2) return null
        val first = previous?.takeIf { it in keyboards && it != keyboard } ?: keyboards.first { it != keyboard }
        val order = listOf(first) + keyboards.filter { it != first }
        val cells = order.map { choice ->
            val name = choice.partner?.let { pairName(choice.name, it.name) } ?: choice.name
            PopupCell(choice.tag, name, value = keyboards.indexOf(choice), checked = choice == keyboard)
        }
        val width = cells.maxOf { labelWidth(it.label) } + measures.labelPadding + measures.checkWidth
        return PopupLayout.place(Popup(cells.map { listOf(it) }, vertical = true), box.visual, this.width, measures.popup, windowTop = -measures.keysTop) { maxOf(measures.wideCell, width) }
    }

    // Effects

    private fun apply(effects: List<TouchEffect>) {
        for (effect in effects) effect(effect)
        if (capitalsStale && !machine.active) updateCapitals()
        deadline = machine.nextDeadline()
    }

    private fun effect(effect: TouchEffect) {
        when (effect) {
            is TouchEffect.Pressed -> {
                // Copy and Cut while they can't act: no press and no vibration, like a disabled control (review)
                if (!enabled(effect.box.key)) return
                pressed[effect.box.key.id] = true
                feedback.keyDown()
                // A new key's bubble replaces the last one at once (SPEC §3.5)
                previewFor(effect.box)?.let { preview = it }
            }
            is TouchEffect.Released -> {
                pressed.remove(effect.box.key.id)
                preview?.takeIf { it.held && it.box.key.id == effect.box.key.id }?.let { preview = it.copy(held = false) }
            }
            is TouchEffect.Type -> {
                feedback.keyUp(effect.box.key.kind)
                type(effect.box, effect.text)
            }
            is TouchEffect.Tap -> {
                // A disabled Copy or Cut makes no sound either (review)
                if (enabled(effect.box.key)) feedback.keyUp(effect.box.key.kind)
                tap(effect.box)
            }
            is TouchEffect.Choose -> {
                feedback.keyUp(effect.box.key.kind)
                choose(effect.box, effect.cell)
            }
            is TouchEffect.ShiftDown -> {
                shift.down()
                shiftChanged()
            }
            is TouchEffect.ShiftUp -> {
                // A tap sounds like any key's; Shift held for capitals sounds with the letters (review)
                if (shift.up(effect.time)) feedback.keyUp(KeyKind.SHIFT)
                shiftChanged()
            }
            TouchEffect.ShiftCanceled -> {
                shift.cancelHold()
                shiftChanged()
            }
            TouchEffect.LongPress -> feedback.longPress()
            is TouchEffect.PopupOpened -> {
                popup = OpenPopup(effect.box, effect.layout, 0 to 0)
                preview = null
            }
            is TouchEffect.PopupSelected -> popup = popup?.copy(selected = effect.cell)
            TouchEffect.PopupClosed -> popup = null
            is TouchEffect.Repeat -> {
                // Each repeat sounds, as AOSP's keyboard does (review)
                feedback.keyUp(effect.box.key.kind)
                when {
                    effect.box.key.kind == KeyKind.EDIT -> edit(effect.box.key.text)
                    effect.word -> deleteWord()
                    else -> deleteCharacter()
                }
            }
            TouchEffect.TrackpadStarted -> {
                trackpad = true
                selecting = false
                pendingKeys = 0
                lastSpace = null
                preview = null
                steps?.reset()
                cursor = selectionEnd
                anchor = cursor
            }
            is TouchEffect.TrackpadMoved -> moveCursor(effect.dx, effect.dy, effect.time)
            TouchEffect.TrackpadSelecting -> {
                selecting = true
                anchor = cursor
            }
            TouchEffect.TrackpadEnded -> {
                trackpad = false
                selecting = false
                pendingKeys = 0
                // Shift for the cursor's new place (review)
                updateCapitals()
            }
            TouchEffect.SlideStarted -> showPanel(PanelKind.SYMBOLS)
            TouchEffect.SlideEnded -> showPanel(PanelKind.LETTERS)
        }
    }

    private fun type(box: KeyBox, text: String) {
        // A letter takes its case from Shift now, not from when it was pressed (rolling "th" at a sentence's start gives "Th")
        val typed = if (box.key.cased) Casing.apply(text, shift.upper, keyboard.locale) else text
        write(typed)
        lastSpace = null
        if (panel == PanelKind.SYMBOLS || panel == PanelKind.SYMBOLS_MORE) lettersAfterSpace = !typed.all { it.isDigit() }
        shift.typed()
        updateCapitals()
    }

    private fun tap(box: KeyBox) {
        when (box.key.kind) {
            KeyKind.SPACE -> space()
            KeyKind.DELETE -> deleteCharacter()
            KeyKind.ACTION -> action()
            KeyKind.SYMBOLS -> if (fromKeypad) {
                fromKeypad = false
                showPanel(PanelKind.KEYPAD)
            } else {
                showPanel(PanelKind.SYMBOLS)
            }
            KeyKind.SYMBOLS_MORE -> showPanel(PanelKind.SYMBOLS_MORE)
            KeyKind.LETTERS -> when (panel) {
                PanelKind.EDITING -> showPanel(beforeEditing)
                else -> {
                    if (panel == PanelKind.KEYPAD) fromKeypad = true
                    showPanel(PanelKind.LETTERS)
                }
            }
            KeyKind.EDIT -> edit(box.key.text)
            // The next keyboard in the user's order (SPEC §3.11)
            KeyKind.LANGUAGE -> keyboards.getOrNull((keyboards.indexOf(keyboard) + 1) % keyboards.size)?.let { switchTo(it, notify = true) }
            else -> Unit
        }
    }

    private fun choose(box: KeyBox, cell: PopupCell) {
        if (box.key.kind == KeyKind.LANGUAGE) {
            keyboards.getOrNull(cell.value)?.let { switchTo(it, notify = true) }
            return
        }
        // The action key's new line in a multi-line field that wants Send (SPEC §3.7)
        if (box.key.kind == KeyKind.ACTION) {
            write(cell.text)
            lastSpace = null
            updateCapitals()
        }
    }

    private fun write(text: String) {
        if (field.raw) target.keyChars(text) else target.commit(text)
        advance(text.length)
    }

    /** Follows the keyboard's own edit of the selection's place by [length] (negative: deleted), so its report is recognized and Delete right after typing over a selection deletes (review). */
    private fun advance(length: Int) {
        if (selectionStart < 0) return
        selectionStart = maxOf(0, minOf(selectionStart, selectionEnd) + length)
        selectionEnd = selectionStart
    }

    /** The space bar's tap (SPEC §3.9, §4): a space, or ". " for a second space soon after one, then the letters again after a symbol. */
    private fun space() {
        val now = clock()
        val last = lastSpace
        if (settings.doubleSpacePeriod && !field.raw && last != null && now - last <= DOUBLE_SPACE_MS && TextRules.doubleSpacePeriod(target.before(CONTEXT), field)) {
            target.batch {
                target.deleteBefore(1)
                target.commit(". ")
            }
            advance(1)
            lastSpace = null
        } else {
            write(" ")
            lastSpace = now
        }
        if (lettersAfterSpace) showPanel(PanelKind.LETTERS)
        updateCapitals()
    }

    /** Delete (SPEC §3.10): the selection, else the last character as people see it; Android's Delete key where the app gives no text. */
    private fun deleteCharacter() {
        lastSpace = null
        when {
            field.raw -> target.key(KeyEvent.KEYCODE_DEL)
            deleteSelection() -> Unit
            else -> {
                val before = target.before(CONTEXT)
                if (before.isNullOrEmpty()) {
                    target.key(KeyEvent.KEYCODE_DEL)
                } else {
                    val length = TextRules.lastGraphemeLength(before)
                    target.deleteBefore(length)
                    advance(-length)
                }
            }
        }
        updateCapitals()
    }

    /** Delete held long (SPEC §3.10): the word before the cursor with the spaces after it. */
    private fun deleteWord() {
        lastSpace = null
        when {
            field.raw -> target.key(KeyEvent.KEYCODE_DEL)
            deleteSelection() -> Unit
            else -> {
                val before = target.before(WORD_CONTEXT)
                val length = before?.let { TextRules.lastWordLength(it) } ?: 0
                if (length == 0) {
                    target.key(KeyEvent.KEYCODE_DEL)
                } else {
                    target.deleteBefore(length)
                    advance(-length)
                }
            }
        }
        updateCapitals()
    }

    private fun deleteSelection(): Boolean {
        if (selectionStart < 0 || selectionStart == selectionEnd) return false
        target.commit("")
        // Held Delete comes back before the app reports the new selection
        advance(0)
        return true
    }

    /** The action key (SPEC §3.7): the field's action, or a new line. */
    private fun action() {
        lastSpace = null
        when {
            field.raw -> target.key(KeyEvent.KEYCODE_ENTER)
            field.action != Action.ENTER -> target.action(field.editorAction)
            field.multiLine -> write("\n")
            else -> target.enter()
        }
        updateCapitals()
    }

    /**
     * The trackpad's travel (SPEC §9.2): lines by the field's own arrow keys, only in a field of several lines (in one line Up and Down jump to the ends, and a terminal takes them as its history; review, 6 Dec 2026); characters by setting the selection where the app reports its text, else by arrow keys too.
     */
    private fun moveCursor(dx: Float, dy: Float, time: Long) {
        val moved = steps?.move(dx, dy, time) ?: return
        val lines = if (field.multiLine && !field.raw) moved.lines else 0
        if (moved.characters == 0 && lines == 0) return
        // An arrow on its way: the cursor's place is known again with its report; this travel is dropped
        if (waitingForArrow()) return
        val meta = if (selecting) KeyEvent.META_SHIFT_ON else 0
        // A tick per character and line moved (SPEC §9.2; review)
        if (lines != 0) {
            repeat(arrows(if (lines > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP, abs(lines), meta, back = lines < 0)) { feedback.tick() }
        } else {
            repeat(moveCharacters(moved, meta)) { feedback.tick() }
        }
    }

    /** Moves by [moved]'s characters; how many arrows or characters it moved by. */
    private fun moveCharacters(moved: Steps, meta: Int): Int {
        val around = if (field.raw || cursor < 0) null else target.around(MOVE_CONTEXT)
        val index = around?.let { cursor - it.offset }
        if (around == null || index == null || index < 0 || index > around.text.length) {
            // The app doesn't report its text, or not where the cursor is: its own arrow keys
            return arrows(if (moved.characters > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT, abs(moved.characters), meta, back = moved.characters < 0)
        }
        cursor = around.offset + TextRules.moveByGraphemes(around.text, index, moved.characters)
        if (!selecting) anchor = cursor
        target.select(anchor, cursor)
        selectionStart = minOf(anchor, cursor)
        selectionEnd = maxOf(anchor, cursor)
        return abs(moved.characters)
    }

    /**
     * The field's arrow keys; how many were sent. A terminal gets [count] of them (it reports no cursor). A text field gets one at a time, never past the text's edge in its direction (as the editing panel's moves: an arrow the field can't use moves the focus to another field; review, 6 Dec 2026), and the next only after its report, when the edge is known again.
     */
    private fun arrows(code: Int, count: Int, meta: Int, back: Boolean): Int {
        if (field.raw) {
            repeat(count) { target.key(code, meta) }
            return count
        }
        if (waitingForArrow() || atEdge(back)) return 0
        target.key(code, meta)
        pendingKeys = 1
        arrowAt = clock()
        return 1
    }

    /** An arrow sent and not reported yet; one never reported (it didn't move the cursor) is let go after [ARROW_WAIT_MS]. */
    private fun waitingForArrow(): Boolean {
        if (field.raw || pendingKeys == 0) return false
        if (clock() - arrowAt < ARROW_WAIT_MS) return true
        pendingKeys = 0
        return false
    }

    /** The cursor at the text's start ([back]) or end with nothing selected, as far as the app says; a terminal never is. */
    private fun atEdge(back: Boolean): Boolean {
        if (field.raw || hasSelection) return false
        val edge = if (back) target.before(1) else target.after(1)
        return edge != null && edge.isEmpty()
    }

    /** The editing panel's commands (SPEC §14), as the field's own keys and text commands: the moves extend the selection while Select is on. */
    private fun edit(command: String) {
        lastSpace = null
        val meta = if (selectMode) KeyEvent.META_SHIFT_ON else 0
        when (command) {
            "left" -> move(KeyEvent.KEYCODE_DPAD_LEFT, meta, back = true)
            "right" -> move(KeyEvent.KEYCODE_DPAD_RIGHT, meta, back = false)
            "up" -> move(KeyEvent.KEYCODE_DPAD_UP, meta, back = true)
            "down" -> move(KeyEvent.KEYCODE_DPAD_DOWN, meta, back = false)
            "line_start" -> move(KeyEvent.KEYCODE_MOVE_HOME, meta, back = true)
            "line_end" -> move(KeyEvent.KEYCODE_MOVE_END, meta, back = false)
            "text_start" -> move(KeyEvent.KEYCODE_MOVE_HOME, meta or KeyEvent.META_CTRL_ON, back = true)
            "text_end" -> move(KeyEvent.KEYCODE_MOVE_END, meta or KeyEvent.META_CTRL_ON, back = false)
            "select" -> selectMode = !selectMode
            "select_all" -> target.menu(AndroidR.id.selectAll)
            "copy" -> if (canCopy) target.menu(AndroidR.id.copy)
            "cut" -> if (canCopy) target.menu(AndroidR.id.cut)
            "paste" -> target.menu(AndroidR.id.paste)
        }
    }

    /** A move key, except at the text's edge in its direction with nothing selected: an arrow the field can't use goes on to move the focus to another field (review). Terminals always get it. */
    private fun move(code: Int, meta: Int, back: Boolean) {
        if (atEdge(back)) return
        target.key(code, meta)
    }

    /** Copy and Cut act only when [canCopy]. */
    private fun enabled(key: Key): Boolean = key.kind != KeyKind.EDIT || key.text !in Panels.NEEDS_SELECTION || canCopy

    // Panels

    private fun showPanel(kind: PanelKind) {
        // The editing panel in between keeps the symbols' "a space brings the letters back" (review)
        if (kind != PanelKind.EDITING && panel != PanelKind.EDITING) lettersAfterSpace = false
        if (kind == panel) return
        if (panel == PanelKind.EDITING) selectMode = false
        panel = kind
        pressed.clear()
        build()
    }

    private fun build() {
        builtUpper = shift.upper
        rows = Panels.build(
            PanelInput(
                kind = panel,
                layout = keyboard.layout,
                partner = keyboard.partner?.layout,
                field = field,
                upper = builtUpper,
                numberRow = settings.numberRow,
                hints = settings.hints,
                languageKey = keyboards.size > 1,
                locale = keyboard.locale,
                extras = store.extras,
                fromKeypad = fromKeypad,
            ),
        ).let { rows ->
            // The editing panel's actions stay under the thumb: mirrored for the left hand (SPEC §14)
            if (panel == PanelKind.EDITING && oneHandedNow() && oneHanded.side == Side.LEFT) rows.map { it.copy(keys = it.keys.reversed()) } else rows
        }
        place()
    }

    /** One-handed mode applies: on, and not on a large screen (SPEC §10.3). */
    private fun oneHandedNow(): Boolean = oneHanded.on && measures?.largeScreen != true

    /**
     * The keys' places for the window's width (SPEC §10): the letters and symbols split in two halves at the sides of a large screen, its other panels centered at most 600 dp wide; the one-handed keys at their side, the free column beside them; else the whole width.
     */
    private fun place() {
        val measures = measures
        if (width <= 0f || measures == null) {
            geometry = null
            sideColumn = null
            return
        }
        val metrics = measures.metrics
        var column: ClosedFloatingPointRange<Float>? = null
        val blocks = when {
            measures.largeScreen && settings.split && panel in SPLIT_PANELS -> {
                val (left, right) = Split.halves(rows)
                val leftUnits = Split.units(left)
                val rightUnits = Split.units(right)
                // 56 dp, smaller where the halves wouldn't leave a pitch's gap between them (a screen just 600 dp wide; review)
                val pitch = minOf(measures.splitPitch, (width - 2 * measures.splitMargin - measures.splitPitch) / (leftUnits + rightUnits))
                val leftWidth = leftUnits * pitch + 2 * metrics.sidePadding
                val rightWidth = rightUnits * pitch + 2 * metrics.sidePadding
                val edge = measures.splitMargin - metrics.sidePadding
                // The outer keys reach the screen's sides; only the gap is ground (SPEC §10.2)
                listOf(Block(left, edge, leftWidth, touchLeft = 0f), Block(right, width - edge - rightWidth, rightWidth, touchRight = width))
            }
            measures.largeScreen -> {
                val blockWidth = minOf(width, measures.centeredWidth)
                listOf(Block(rows, (width - blockWidth) / 2, blockWidth))
            }
            oneHandedNow() && measures.oneHandedWidth < width -> {
                val blockWidth = measures.oneHandedWidth
                val left = if (oneHanded.side == Side.LEFT) 0f else width - blockWidth
                column = if (oneHanded.side == Side.LEFT) blockWidth..width else 0f..(width - blockWidth)
                listOf(Block(rows, left, blockWidth))
            }
            else -> listOf(Block(rows, 0f, width))
        }
        geometry = Geometry.placeBlocks(blocks, width, metrics)
        sideColumn = column
        machine.config = touchConfig()
    }

    private fun shiftChanged() {
        shiftMode = if (shift.mode == ShiftMode.OFF && shift.upper) ShiftMode.ONCE else shift.mode
        if (shift.upper != builtUpper) build()
    }

    /** Automatic capitals for the cursor's place (SPEC §3.3); the app is asked for its text only where the field wants capitals. */
    private fun updateCapitals() {
        capitalsStale = false
        val capital = TextRules.wantsCapitals(field, settings.autoCapitals) && TextRules.capitalize(target.before(CONTEXT), field, settings.autoCapitals)
        shift.automatic(capital)
        shiftChanged()
    }

    private fun previewFor(box: KeyBox): Preview? {
        // Not in passwords (Android's Show passwords setting can't be read without a deprecated API), not for function keys, not on the trackpad (SPEC §3.5)
        if (!settings.keyPreview || hidden || trackpad || box.key.kind != KeyKind.CHAR) return null
        val text = if (box.key.cased) Casing.apply(box.key.text, shift.upper, keyboard.locale) else box.key.text
        return Preview(box, text)
    }

    private fun touchConfig(): TouchConfig {
        val measures = measures
        return TouchConfig(
            longPressMs = settings.longPressMs,
            slop = measures?.slop ?: 0f,
            deadZone = measures?.deadZone ?: 0f,
            slideThreshold = slideThreshold(),
            cancelBelow = measures?.popup?.cellHeight ?: 0f,
        )
    }

    /** Half the letters' pitch as placed (SPEC §8.5; one-handed and split pitches too): a press that moves this far follows the finger to the next key. */
    private fun slideThreshold(): Float {
        val cell = geometry?.keys?.filter { it.key.kind == KeyKind.CHAR }?.minOfOrNull { it.touch.width } ?: return 0f
        return cell / 2
    }

    companion object {
        /** The panels that split on a large screen (SPEC §10.2); keypads and the editing panel stay whole, centered. */
        private val SPLIT_PANELS = setOf(PanelKind.LETTERS, PanelKind.SYMBOLS, PanelKind.SYMBOLS_MORE)

        /** How long Android's answers to a language switch of ours are taken as such. */
        private const val ANSWER_MS = 1000L

        /** How long the trackpad waits for an arrow's report before it takes the arrow as one that didn't move. */
        private const val ARROW_WAIT_MS = 300L

        /** A second space within this types a period (AOSP's timeout). */
        const val DOUBLE_SPACE_MS = 1100L

        /** Characters read before the cursor for capitals, the double space and Delete: enough for an emoji with its modifiers. */
        private const val CONTEXT = 48

        /** For Delete's whole words. */
        private const val WORD_CONTEXT = 64

        /** Characters read each side for the trackpad's steps. */
        private const val MOVE_CONTEXT = 64
    }
}
