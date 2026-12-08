package sh.hnet.keyboard.ime

import android.R as AndroidR
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import sh.hnet.keyboard.OneHanded
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.clipboard.Clip
import sh.hnet.keyboard.clipboard.ClipHistory
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.emoji.Emoji
import sh.hnet.keyboard.emoji.EmojiSet
import sh.hnet.keyboard.emoji.SkinTone
import sh.hnet.keyboard.glide.GlideKeys
import sh.hnet.keyboard.glide.GlidePoint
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
import sh.hnet.keyboard.layout.Box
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
import sh.hnet.keyboard.layout.PopupCell
import sh.hnet.keyboard.layout.PopupLayout
import sh.hnet.keyboard.layout.PopupMetrics
import sh.hnet.keyboard.layout.Split
import sh.hnet.keyboard.learn.UserPairs
import sh.hnet.keyboard.learn.UserWords
import sh.hnet.keyboard.suggest.SuggestOptions
import sh.hnet.keyboard.suggest.Suggester
import sh.hnet.keyboard.suggest.Suggestion
import sh.hnet.keyboard.suggest.Suggestions

/**
 * The keys area's measures in pixels for the screen and the height (SPEC §2.4, §3.1, §3.4, §3.5, §9.2): the rows, the popups and the preview bubble, the touch machine's distances, the trackpad's travel per character and line, and where the keys area starts below the window's top (popups and previews may rise over the strip and the preview zone).
 */
data class Measures(
    val metrics: Metrics,
    /** The glyphs on the keys: their sizes over those at the orientation's standard height (Medium), as the keys' height is to its keys' (owner, 7 Dec 2026). */
    val glyphScale: Float = 1f,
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

/** A correction autocorrect made (SPEC §6.3): the [original] typed word, its [corrected] form and the [separator] typed after it (space or punctuation), which Delete or the strip's undo slot brings back as typed. */
data class Undo(val original: String, val corrected: String, val separator: String)

/** What the strip asks to forget (SPEC §6.5): a learned [Word], or a [Pair]'s prediction (owner, 6 Dec 2026). */
sealed interface Removal {
    data class Word(val word: String) : Removal

    data class Pair(val first: String, val second: String) : Removal
}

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
    /** Set once every property is: the touch configuration asked while constructing reads no glide state yet. */
    private var constructed = false

    var keyboard by mutableStateOf(keyboard)
        private set

    /** The user's keyboards in their order (SPEC §3.11); Android's switch button cycles them in its own. */
    var keyboards: List<Keyboard> by mutableStateOf(listOf(keyboard))
        private set

    /** Called when the user switches the keyboard, so Android follows (its current subtype). */
    var onKeyboard: (Keyboard) -> Unit = {}

    /** The user chose a language through Android (its switch button or list, Ctrl+Space): remembered for the app (SPEC §3.11). */
    var onLanguageChosen: (String) -> Unit = {}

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

    /** The emoji the phone's font draws, by category (SPEC §12.1); null until the service has read and checked them. */
    var emoji: EmojiSet? by mutableStateOf(null)

    /** The emoji typed last, most recent first (SPEC §12.1); the service keeps them. */
    var emojiRecents: List<String> by mutableStateOf(emptyList())

    /** An emoji typed from the panel where the keyboard may remember it (not in a password or no-learning field, nor before the first unlock). */
    var onEmoji: (String) -> Unit = {}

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

    /**
     * The cursor's place after each of the keyboard's own edits not yet reported, oldest first, with when it was made ([clock]): the app's reports come late, one for each edit (one for a batch), and a report matching one of these is that edit's, not the cursor moved (review: fast typing ended the word being typed). A report matching none is a move, even where the keyboard's guess of an edit was wrong (an app that rewrites its text): it then corrects itself (review).
     */
    private val expected = ArrayDeque<Pair<Int, Long>>()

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

    // Suggestions (SPEC §6)

    /** What the strip shows for the word being typed (SPEC §6.2); [Suggestions.NONE] while no word is. */
    var suggestions by mutableStateOf(Suggestions.NONE)
        private set

    /** The word autocorrect just replaced, offered back in the strip's left slot (SPEC §6.3) until the next character typed. */
    var undo: Undo? by mutableStateOf(null)
        private set

    /** The strip shows its tools in place of the suggestions (its tools button, SPEC §6.1); the next letter puts the suggestions back (owner, 6 Dec 2026). */
    var toolsShown by mutableStateOf(false)

    /** How many offers the password manager made for this field (SPEC §6.8); the service holds their views. */
    var autofillCount by mutableIntStateOf(0)
        private set

    /** The field has no text: the offers show only then (owner, 6 Dec 2026, as Gboard: the first letter brings the suggestions, deleting everything the offers again). */
    private var fieldEmpty by mutableStateOf(true)

    /** The password manager's offers instead of the suggestions: some came, the field is empty, nothing is asked on the strip. */
    val autofillShown: Boolean get() = autofillCount > 0 && fieldEmpty && composing.isEmpty() && removing == null

    /** The password manager's offers for this field arrived, or went (0). */
    fun autofill(count: Int) {
        autofillCount = count
        if (count > 0) checkEmpty(selectionStart, selectionEnd)
    }

    /**
     * Whether the field has text, only while there are offers. Known without asking the app where it can be (a word composing, the cursor past the start, a selection; review: two calls to the app at every letter otherwise); the app is asked only with the cursor at the start. An answer the app doesn't give leaves the last value (review: the offers flashed over the text).
     */
    private fun checkEmpty(start: Int, end: Int) {
        if (autofillCount == 0) return
        if (composing.isNotEmpty() || start > 0 || start != end) {
            fieldEmpty = false
            return
        }
        val before = target.before(1) ?: return
        val after = target.after(1) ?: return
        fieldEmpty = before.isEmpty() && after.isEmpty()
    }

    /** The field takes suggestions: the strip is the suggestions' (its tools behind the tools button, even with nothing to suggest: no switching after every word; owner, 6 Dec 2026), a language without a dictionary too (its learned words; owner, 6 Dec 2026, SPEC §3.12's tools row not used), else the tools row. */
    val offersSuggestions: Boolean get() = composesWords && showsSuggestions

    /** Show suggestions, forced on only where glides can be: a dictionary that corrects (review: a language without one has no glides, its suggestions stay as chosen). */
    private val showsSuggestions: Boolean get() = settings.suggestions || (settings.glide && suggesterFor(keyboard)?.corrects == true)

    /** The word being typed is composed (underlined) and ended with its correction and learning where they're on: the field takes suggestions and the keyboard has a suggester (every language: one without a dictionary has its learned words), whether or not the strip shows them (Show suggestions off keeps autocorrect; SPEC §16.2). */
    private val composesWords: Boolean get() = this.field.composes && suggesterFor(keyboard) != null

    /** The suggester of a keyboard (its dictionary and the partner's, or its learned words alone); null where there's none (tests). Set by the keyboard service. */
    var suggesterFor: (Keyboard) -> Suggester? = { null }

    /** Runs a suggestion request and hands its result back on this controller's thread: the keyboard computes off the main thread, the tests at once. */
    var schedule: (compute: () -> Suggestions, deliver: (Suggestions) -> Unit) -> Unit = { compute, deliver -> deliver(compute()) }

    /** A glide's live guess off the main thread (the service's: a newer guess overtakes it, nothing else; null where it failed). */
    var scheduleGuess: (compute: () -> String?, deliver: (String?) -> Unit) -> Unit = { compute, deliver -> deliver(compute()) }

    /** A glide's decoding off the main thread (the service's; a glide is never overtaken by a suggestions' request). */
    var scheduleGlide: (compute: () -> List<String>, deliver: (List<String>) -> Unit) -> Unit = { compute, deliver -> deliver(compute()) }

    /** The glide's trail while the finger moves (SPEC §8.2): its points in the keys area with their times; empty otherwise. */
    var glideTrail: List<TrailPoint> by mutableStateOf(emptyList())
        private set

    /** A glide began on Shift (its word gets the capital; Caps lock all of them) or at a capital Shift showed. */
    private var glideCapitals: ShiftMode? = null

    /** The glide began on Shift: its word starts at any letter it passes (owner, 8 Dec 2026: it always started at the z or a passed first). */
    private var glideFromShift = false

    /**
     * A glide ended, waiting for its word: its points in [keys]' units (the keys as they were under it: a panel opened since doesn't change them; review), [put] the glides' words put in when it began (one put in since: a capital from the sentence's start is read again; review: two quick glides both took it), [at] the edits when it ended.
     */
    private class PendingGlide(val points: List<GlidePoint>, val keys: GlideKeys, val fromShift: Boolean, val capitals: ShiftMode?, val put: Long, val at: Long)

    /** The glides' words put in so far. */
    private var glidesPut = 0L

    /** [glidesPut] when the glide on now began. */
    private var glideBeganAt = 0L



    /** The glides ended and not decoded yet, decoded one after another: each reads the word before once the last one's is in (review). */
    private val glideQueue = ArrayDeque<PendingGlide>()

    /** A glide is being decoded. */
    private var decoding = false

    /** The text the last glide put in (its word and the spaces put around it), while it's right before the cursor: Delete takes the word and leaves the space before it (owner, 8 Dec 2026; in an e-mail field or a word's middle the spaces go too), an alternative swaps it (SPEC §8.4). */
    private var glided: String? = null
        set(value) {
            field = value
            // The alternatives go with the chance to swap the word, and the correction's undo with it
            if (value == null) {
                glideOffer = null
                glideUndo = null
            }
        }

    /** After a glide, while its word can be swapped: [alternative, the word put in, alternative] (SPEC §8.4). */
    private var glideOffer: Suggestions? by mutableStateOf(null)

    /** A correction a glide made of the word before it (the word typed and ended by it, or the one before settled by the pair): offered back once Delete has taken the glided word (review: it couldn't be undone). */
    private var glideUndo: Undo? = null

    /** The time the pair a retroactive correction just counted had before it (taken back with the glided word; review). */
    private var retroPairUsed: Long? = null

    /** The owed space follows a sentence's end (for automatic capitals where the app gives no text; review). */
    private var owedAfterSentence = false

    /** The pair the glided word made with the word before it and the pair's time before it, taken back where the word is swapped or deleted (4c-2). */
    private var glidePair: Triple<String, String, Long?>? = null

    /** An edit or a field's change: a glide waiting is dropped (its word would go in elsewhere), and so is its guess (review: it hid the typing's suggestions). */
    private fun edited() {
        edits++
        if (!machine.gliding) glideGuess = null
        pendingSpace = false
    }

    /**
     * Punctuation typed right after a glided word stuck to it ("działa."): the space after it is owed (owner, 8 Dec 2026, after v0.3.1: "działa.a", no capital). The next letter, digit or opening mark tapped gets it first, Shift shows the capital as if it were there; a glide gets its own space anyway; any other edit (a space, Delete, a cursor move) ends it. Not in addresses.
     */
    private var pendingSpace = false

    /** The glide's words as the decoder ranked them, cased: the offer's order whichever is in (review). */
    private var glideWords: List<String> = emptyList()

    /** The glide on now as it began: the keys under it and their unit, the word before and the sentence's words (read once: the app is asked nothing while the finger moves; review). */
    private class GlideFrame(val keys: GlideKeys, val across: Float, val down: Float, val context: String?, val previous: List<String>, var capitals: ShiftMode, var capitalsAt: Long)

    private var glideFrame: GlideFrame? = null

    /** While gliding, the best guess for the path so far (SPEC §8.3), cased as the word will be. */
    private var glideGuess: String? by mutableStateOf(null)

    /** What the strip shows for glides in place of the typing's suggestions: the guess in the middle while gliding, the word and its alternatives after. */
    val glideStrip: Suggestions?
        get() = glideGuess?.let { Suggestions("", null, Suggestion(it, Suggestion.Kind.GLIDE), null) } ?: glideOffer

    /** The glide on now's path in the keys area's pixels, for the live guess. */
    private val glidePath = ArrayList<Pair<Float, Float>>()

    /** Counts the glides begun: a live guess for an earlier one is dropped. */
    private var glideSerial = 0L

    /** When the last live guess was asked (the touches' clock), and whether its answer is still out. */
    private var liveAskedAt = Long.MIN_VALUE / 2
    private var liveOut = false

    /** Counts the guesses asked. */
    private var guessAsks = 0L

    /** Moves at every edit and field change: a glide decoded meanwhile is dropped (review: it went in after a letter typed since, or into another field). */
    private var edits = 0L

    /** Glide typing here (SPEC §8): the setting, the letters (not the emoji search), a field that composes words with a dictionary of the keyboard's language (a language without one has none, §3.12). */
    private val glides: Boolean get() = constructed && settings.glide && panel == PanelKind.LETTERS && emojiQuery == null && glidable && suggesterFor(keyboard)?.corrects == true

    /** A field a glide types into: text, not raw, not a password; also one that asks for no suggestions (owner, 8 Dec 2026: Maps' search), where the strip shows the glide's guess and alternatives only. */
    private val glidable: Boolean get() = this.field.text && !this.field.raw && !this.field.password

    /** The user's words, where the keyboard learns (SPEC §6.4); null until they're read (after the first unlock). Set by the keyboard service. */
    var userWords: UserWords? = null

    /** The user's pairs of words, for next-word prediction (2d-2); null until read, as [userWords]. */
    var userPairs: UserPairs? = null

    /** What the strip asks to forget (a long press, SPEC §6.5); null while it doesn't. */
    var removing: Removal? by mutableStateOf(null)
        private set

    /** The words predicted after the last one (the user's pairs; owner, 6 Dec 2026), shown while no word is being typed. */
    var predictions: List<Suggestion> by mutableStateOf(emptyList())
        private set

    /** The word [predictions] follow, and the predicted words as kept (cased for Shift when shown). */
    private var predictedAfter: String? = null
    private var predicted: List<String> = emptyList()

    /** Which of [predicted] come from the user's pairs (lower case). */
    private var predictedOwn: Set<String> = emptySet()

    /** No predictions, and nothing kept to show them again (review: a Shift change brought the last ones back in a new field, an incognito one too). */
    private fun clearPredictions() {
        predictedOwn = emptySet()
        predictions = emptyList()
        predicted = emptyList()
        predictedAfter = null
    }

    /** The last pair counted: its words, its language and where its second word started, so the same word ended again in the same place (taken up and changed) replaces it rather than counting twice (review). */
    private var lastPair: Pair<Triple<String, String, String>, Int>? = null

    /** The word being composed was taken up from the field (`takeUpWord`), not begun by typing. */
    private var takenUp = false

    /** A word typed as is and not yet followed by another: its use counts once the next word is finished with it still there (SPEC §6.4). */
    private var pendingUse: Pair<String, String>? = null

    /** The word being typed, shown underlined as the field's composing text; empty between words. */
    private var composing = ""

    /** Words whose correction the user undid in this field: never corrected again here (SPEC §6.3). */
    private val rejected = HashSet<String>()

    /** A space put in after a picked suggestion: punctuation typed next goes before it (SPEC §6.2). */
    private var autoSpace = false

    /** Measures a popup cell's label as drawn, after an app string it names ("@wait") is put in; set by the keys area. */
    var labelWidth: (String) -> Float = { 0f }

    // Input

    fun down(id: Long, x: Float, y: Float, time: Long) {
        // Glide typing as it is now: a dictionary may have come since the keys were built (the unlock, an added file; review)
        if (!machine.active) glides.let { if (it != machine.config.glide) machine.config = machine.config.copy(glide = it) }
        apply(machine.down(id, x, y, time))
    }

    fun move(id: Long, x: Float, y: Float, time: Long) = apply(machine.move(id, x, y, time))

    fun up(id: Long, time: Long) = apply(machine.up(id, time))

    fun tick(time: Long) = apply(machine.tick(time))

    /** The touches were taken away (the system's cancel): nothing typed. */
    fun cancel() = apply(machine.cancel())

    // The field and the window

    /** A field got the keyboard (SPEC §5): its keypad or the letters, Shift as its text asks. The same field restarted by its app keeps the panel, Shift and the gesture (review: Caps lock and the symbols were lost on every restart). */
    fun start(field: Field, selectionStart: Int, selectionEnd: Int, restarting: Boolean = false) {
        edited()
        glided = null
        glideGuess = null
        // A field (re)started: whatever was composing is its app's now, and no report is one of the last field's edits
        expected.clear()
        pendingUse = null
        removing = null
        clearPredictions()
        // The last pair is this field's no more (review: a phrase sent and typed again canceled itself)
        lastPair = null
        lastKept = null
        // A word still composing in the app at a restart by Android (it keeps its connection): finished there, not lost under the next commit (review); another field's start is a new connection, the last word finished at its end
        if (restarting && composing.isNotEmpty()) target.finishComposing()
        composing = ""
        takenUp = false
        suggestions = Suggestions.NONE
        undo = null
        autoSpace = false
        toolsShown = false
        // Empty until the app says otherwise (a field that doesn't answer at its start)
        fieldEmpty = true
        checkEmpty(selectionStart, selectionEnd)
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
        rejected.clear()
        shift.reset()
        panel = if (field.keypad == Keypad.LETTERS) PanelKind.LETTERS else PanelKind.KEYPAD
        // Android's Emoji goes back to the language with the field's start (the service tells it), the search closes
        androidOnEmoji = false
        emojiQuery = null
        emojiResults = emptyList()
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
        edited()
        glided = null
        apply(machine.cancel())
        preview = null
        finishWord()
        expected.clear()
    }

    /** The app reports the selection. The keyboard's own edits were already followed (their report changes nothing); anything else moved the cursor. */
    fun selectionChanged(start: Int, end: Int) {
        // Every report, the keyboard's own edits' too: a letter typed or the last one deleted changes what the strip shows
        checkEmpty(start, end)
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
        // A report of one of the keyboard's own edits: that edit and the ones before it are reported, the place is known already
        val now = clock()
        while (expected.isNotEmpty() && now - expected.first().second > LATE_REPORT_MS) expected.removeFirst()
        if (start == end) {
            val match = expected.indexOfFirst { it.first == start }
            if (match >= 0) {
                repeat(match + 1) { expected.removeFirst() }
                return
            }
        }
        if (start == selectionStart && end == selectionEnd) return
        expected.clear()
        // Elsewhere: the word before the cursor isn't the last one kept any more
        lastKept = null
        selectionStart = start
        selectionEnd = end
        // The cursor moved elsewhere: the word being typed stays as it is, the undo offer goes, the predictions are for the new place
        finishWord()
        undo = null
        glided = null
        edited()
        autoSpace = false
        removing = null
        // The cursor moved elsewhere: a space typed there is not a double space (review)
        lastSpace = null
        if (machine.active) capitalsStale = true else updateCapitals()
        // After the capitals: the predictions take their Shift (review)
        updatePredictions()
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
        // Only the skin tone (chosen in the panel): nothing on the keys changes, a gesture in progress goes on (review)
        if (settings.copy(emojiTone = this.settings.emojiTone) == this.settings) {
            this.settings = settings
            return
        }
        val before = this.settings
        // The keys change under no finger (review: Settings beside the keyboard in split screen)
        if (machine.active) apply(machine.cancel())
        this.settings = settings
        machine.config = touchConfig()
        build()
        updateCapitals()
        // A Typing setting changed: the word's suggestions and correction, or the predictions, again (review)
        if (before.autocorrect != settings.autocorrect || before.showsSuggestions != settings.showsSuggestions || before.nextWord != settings.nextWord || before.learn != settings.learn) {
            if (composing.isNotEmpty()) requestSuggestions() else updatePredictions()
        }
    }

    /** The user's keyboards, built again when the list or the phone's language changes; the current one stays if it's still there (by its language), else the first, and Android hears of that (review). */
    fun useKeyboards(list: List<Keyboard>) {
        if (list.isEmpty() || list == keyboards) return
        // The keys change under no finger (review)
        if (machine.active) apply(machine.cancel())
        keyboards = list
        val kept = list.firstOrNull { it.tag == keyboard.tag }
        if (kept == null) {
            switchTo(list.first(), notify = true)
        } else {
            keyboard = kept
            // The partner may have changed with the list (the phone's language added or removed)
            build()
        }
    }

    /** Android's current subtype changed (its own language switch, or the keyboard starting): the keyboard of that language, where the list has it. Android's late answer to an earlier switch of ours is not one (review: two quick taps flipped back). */
    fun selectLanguage(tag: String?, chosenByUser: Boolean = true) {
        // Our own switch's answer first: it leaves nothing (review: a late answer to ABC closed the panel the emoji key had just opened)
        val asked = asked
        if (asked != null && clock() - askedAt < ANSWER_MS) {
            if (tag == asked) this.asked = null
            return
        }
        // Android's switch from Emoji to a language: the letters (review: the panel stayed)
        leaveEmoji()
        val chosen = keyboards.firstOrNull { it.tag == tag } ?: return
        if (chosen == keyboard) return
        if (machine.active) apply(machine.cancel())
        switchTo(chosen, notify = false)
        // The user's switch through Android (its button, its list, Ctrl+Space on a physical keyboard): remembered for the app; not Android's own move off a language just removed (review)
        if (chosenByUser) onLanguageChosen(chosen.tag)
    }

    /** The keyboard of [tag] where the list has it (the language remembered for an app, SPEC §3.11), and Android hears of it. */
    fun chooseLanguage(tag: String) {
        val chosen = keyboards.firstOrNull { it.tag == tag } ?: return
        if (chosen != keyboard && machine.active) apply(machine.cancel())
        switchTo(chosen, notify = true)
    }

    /** The language last asked of Android, and when: its answers until then are ours coming back. */
    private var asked: String? = null
    private var askedAt = 0L

    private fun switchTo(chosen: Keyboard, notify: Boolean) {
        if (chosen == keyboard) return
        // A glide's word waiting was the other language's (review)
        edited()
        glided = null
        keyboard = chosen
        // A space before the switch and one after it are not a double space (review)
        lastSpace = null
        build()
        // The word being typed in the other language's dictionaries
        if (composing.isNotEmpty()) requestSuggestions()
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
        if (box.key.popup.isEmpty) return null
        return PopupLayout.place(box.key.popup, box.visual, width, measures.popup, windowTop = -measures.keysTop) { row ->
            // A word (the domains, Pause's Wait) as wide as its longest label, at least the wide cell (review: "Czekanie" was cut)
            if (row.any { it.label.codePointCount(0, it.label.length) > 1 }) maxOf(measures.wideCell, row.maxOf { labelWidth(it.label) } + measures.labelPadding) else measures.cell
        }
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
            // No trackpad in the emoji search: the field's cursor isn't what's being typed (review)
            TouchEffect.TrackpadStarted -> if (emojiQuery == null) {
                // The cursor moves: a glide's word waiting goes nowhere, Delete takes a character (review)
                edited()
                glided = null
                finishWord()
                undo = null
                autoSpace = false
                removing = null
                clearPredictions()
                trackpad = true
                selecting = false
                pendingKeys = 0
                lastSpace = null
                preview = null
                steps?.reset()
                cursor = selectionEnd
                anchor = cursor
            }
            is TouchEffect.TrackpadMoved -> if (emojiQuery == null) moveCursor(effect.dx, effect.dy, effect.time)
            TouchEffect.TrackpadSelecting -> {
                selecting = true
                anchor = cursor
            }
            TouchEffect.TrackpadEnded -> {
                trackpad = false
                selecting = false
                pendingKeys = 0
                // Shift and the predictions for the cursor's new place (review)
                updateCapitals()
                updatePredictions()
            }
            TouchEffect.SlideStarted -> showPanel(PanelKind.SYMBOLS)
            TouchEffect.SlideEnded -> showPanel(PanelKind.LETTERS)
            is TouchEffect.GlideStarted -> {
                preview = null
                // Shift held by another finger: its release is no tap (review)
                shift.usedWhileHeld()
                // The capital the user chose: Caps lock, Shift itself where the glide began on it (SPEC §8.5), Shift set or held; else automatic capitals', worked out from the text the word goes into (null; review: with the glide's own space, "She. Let's")
                glideCapitals = when {
                    shift.mode == ShiftMode.LOCKED -> ShiftMode.LOCKED
                    effect.fromShift -> ShiftMode.ONCE
                    shift.upper && !shift.automaticOnce -> ShiftMode.ONCE
                    // Tapped off by the user: no automatic capital either (review)
                    shift.declined -> ShiftMode.OFF
                    else -> null
                }
                // The strip's question goes as with a letter (review: it hid the guess and the alternatives)
                removing = null
                // The moves before it turned into a glide spread over the moment before (they came within the long-press delay), so the trail narrows from its start too (review)
                val count = effect.points.size
                glideFromShift = effect.fromShift
                glideBeganAt = glidesPut
                glideSerial++
                glidePath.clear()
                glidePath += effect.points
                liveOut = false
                toolsShown = false
                // The last glide's guess isn't this one's (review)
                glideGuess = null
                glideFrame = frame()
                glideTrail = effect.points.mapIndexed { i, (x, y) -> TrailPoint(x, y, effect.time - (count - 1 - i) * GLIDE_START_STEP_MS) }
            }
            is TouchEffect.GlideMoved -> {
                glideTrail = (glideTrail + TrailPoint(effect.x, effect.y, effect.time)).dropWhile { effect.time - it.time > TRAIL_MS }
                glidePath += effect.x to effect.y
                askGuess()
            }
            is TouchEffect.GlideEnded -> {
                glideTrail = emptyList()
                // The guess stays until the word is in; one still out is for a path that's done
                glideSerial++
                pendingGlide(effect.points)?.let { glideQueue.addLast(it) }
                nextGlide()
            }
            TouchEffect.GlideCanceled -> {
                glideTrail = emptyList()
                glideGuess = null
                glideSerial++
            }
        }
    }

    private fun type(box: KeyBox, text: String) {
        // A letter takes its case from Shift now, not from when it was pressed (rolling "th" at a sentence's start gives "Th")
        val typed = if (box.key.cased) Casing.apply(text, shift.upper, keyboard.locale) else text
        // Searching emoji: into the query (SPEC §12.3)
        emojiQuery?.let { query ->
            setQuery(query + typed)
            shift.typed()
            updateCapitals()
            return
        }
        typeText(typed)
    }

    private fun typeText(typed: String, word: Boolean = true) {
        val afterGlide = glided != null
        val owed = pendingSpace
        val owedSentence = owedAfterSentence
        glided = null
        edited()
        // A letter typed: the fresh copy isn't offered again (owner, 7 Dec 2026)
        freshCopy = null
        undo = null
        toolsShown = false
        removing = null
        clearPredictions()
        val picked = autoSpace
        autoSpace = false
        // A letter or a digit tapped right after a glide is a word of its own (owner, 8 Dec 2026: "i" joined the glided word), an en or em dash stands apart (owner, 8 Dec 2026); other punctuation stays on it
        // Where the app gives no text, the glided word is known to be there (review)
        // After punctuation that stuck to a glided word: the space owed (owner, 8 Dec 2026)
        val address = field.url || field.email
        // A straight quote opens where the paragraph has an even number of them before it (review: "He said" hello"")
        val opens = !address && (opensAfterGlide(typed) || (typed == "\"" && quoteOpens()))
        // A word's letter, a digit (not in an address: "john1985@"; review), an opening mark, an emoji (owner, 8 Dec 2026)
        val startsWord = if (word) typed.first().isLetter() || (typed.first().isDigit() && !address) || opens else !address
        var swapped = false
        if (startsWord && (owed || (afterGlide && (target.before(1)?.lastOrNull()?.isLetterOrDigit() ?: true)))) write(" ")
        if (word && composes(typed)) {
            composing += typed
            target.compose(composing)
            advance(typed.length)
            requestSuggestions()
        } else {
            // Punctuation ends the word: corrected where the keyboard is confident (SPEC §6.3); one edit for the app
            var corrected: Pair<String, String>? = null
            target.batch {
                if (composing.isNotEmpty()) corrected = endWord(autocorrect = true)
                if (picked && field.url && word && !typed.first().isLetterOrDigit() && target.before(1)?.toString() == " ") {
                    // In an address the keyboard's space gives way to what's typed against it (review: "she. go", "she /go")
                    target.deleteBefore(1)
                    advance(-1)
                    write(typed)
                } else if (picked && (typed in SWAPPED_PUNCTUATION || typed == "\"") && !opens && target.before(1)?.toString() == " ") {
                    swapped = true
                    // After a picked suggestion's space: "word, " rather than "word ," (SPEC §6.2)
                    target.deleteBefore(1)
                    target.commit("$typed ")
                    advance(typed.length)
                } else {
                    write(typed)
                }
            }
            // No Undo after an emoji (owner, 7 Dec 2026): Delete then takes the emoji, not the word's correction
            if (word) corrected?.let { (original, correction) -> undo = Undo(original, correction, typed) }
        }
        lastSpace = null
        // Punctuation sticking to a glided word (or after punctuation that did): the space is owed until the next word
        // Owed after a glided word's closing punctuation, a dash or & (which stand apart; review), a closing quote; not after an opening mark nor an apostrophe ("It's")
        // Not where the space is already there (a picked word's or an in-word glide's, the mark put before it; review: two spaces)
        pendingSpace = (afterGlide || owed) && word && !address && !swapped && (typed in STANDS_APART || (typed in OWING_PUNCTUATION && !opens))
        // A closing mark after a sentence's end keeps it ("she.)" or "she.\""; review)
        owedAfterSentence = pendingSpace && (typed in SENTENCE_MARKS || (owed && owedSentence && typed in CLOSING_MARKS))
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
                // Back where the clipboard was opened from, as the editing panel (a keypad's field keeps its keypad; review)
                PanelKind.CLIPBOARD -> showPanel(beforeClipboard)
                PanelKind.EMOJI -> {
                    showPanel(PanelKind.LETTERS)
                    // Android on Emoji: back to the language too, its answer taken as ours
                    if (androidOnEmoji) {
                        androidOnEmoji = false
                        asked = keyboard.tag
                        askedAt = clock()
                        onKeyboard(keyboard)
                    }
                }
                else -> {
                    if (panel == PanelKind.KEYPAD) fromKeypad = true
                    showPanel(PanelKind.LETTERS)
                }
            }
            KeyKind.EDIT -> edit(box.key.text)
            // The emoji panel is the Emoji keyboard however it opens (owner, 7 Dec 2026): Android's switch is told, its list shows Emoji, its button goes back to the language
            KeyKind.EMOJI -> if (emojiQuery != null) stopEmojiSearch() else {
                showPanel(PanelKind.EMOJI)
                androidOnEmoji = true
                onEmojiKeyboard()
            }
            else -> Unit
        }
    }

    /** Android's current keyboard is Emoji, the panel open (by its switch or the emoji key; owner, 7 Dec 2026): `ABC` switches Android back to the language. */
    var androidOnEmoji = false
        private set

    /** The emoji key opened the panel: Android's switch to Emoji, so its list and button follow. */
    var onEmojiKeyboard: () -> Unit = {}

    /** Android left Emoji (its switch to a language, Emoji removed): the letters again where its panel was open. */
    fun leaveEmoji() {
        if (!androidOnEmoji) return
        androidOnEmoji = false
        // The search closes with it (review: its letters went on into the hidden query)
        if (panel == PanelKind.EMOJI || emojiQuery != null) {
            if (machine.active) apply(machine.cancel())
            closeSearch()
            showPanel(PanelKind.LETTERS)
            build()
            updateCapitals()
        }
    }

    private fun closeSearch() {
        emojiQuery = null
        emojiResults = emptyList()
    }

    /** Emoji chosen in Android's switch: its panel where the field shows letters; a keypad's field stays as it is, and Android goes back to the language. */
    fun selectEmoji() {
        // A keypad's field: Android back to the language, unless the panel is open already (opened from the letters reached by ABC; review: Android's answer to the key closed it again)
        if (field.keypad != Keypad.LETTERS && panel != PanelKind.EMOJI) {
            asked = keyboard.tag
            askedAt = clock()
            onKeyboard(keyboard)
            return
        }
        if (machine.active) apply(machine.cancel())
        androidOnEmoji = true
        // Back from the search too (review)
        closeSearch()
        showPanel(PanelKind.EMOJI)
    }

    /** The skin tones' popup while an emoji is held (SPEC §12.2): drawn with the key popups and fading the keys as they do. */
    var emojiTones: EmojiTones? by mutableStateOf(null)

    /** A text copied in the last minute (SPEC §7.3), offered in the strip in place of the predictions until a letter is typed (owner, 7 Dec 2026), it's pasted, or its minute is over; sensitive ones masked. */
    var freshCopy: FreshCopy? by mutableStateOf(null)
        private set

    /** A copy just made (the service's clipboard listener), whatever the history keeps. */
    fun copied(text: String, sensitive: Boolean) {
        // A document copied whole isn't offered (review: it would be measured on the main thread and may not fit one paste)
        if (text.length > ClipHistory.MAX_LENGTH) return
        freshCopy = FreshCopy(text, sensitive, wallClock())
    }

    /** A letter typed on a physical keyboard: the fresh copy isn't offered again, as for the keys' letters (review). */
    fun dismissFreshCopy() {
        freshCopy = null
    }

    /** The fresh copy's chip tapped: pasted, offered no more. */
    fun pasteFreshCopy() {
        val copy = freshCopy ?: return
        freshCopy = null
        pasteClip(copy.text)
    }

    /** Its minute over (the strip's timer). */
    fun expireFreshCopy() {
        val copy = freshCopy ?: return
        if (wallClock() - copy.time >= FRESH_COPY_MS) freshCopy = null
    }

    /** Whether a voice input method is on the phone to hand over to (SPEC §15; the service's, at each field). */
    var voiceInput by mutableStateOf(false)

    /** Voice input offered here: not in a password or no-learning field (owner, 7 Dec 2026: what's spoken goes to another keyboard, often a service on the Internet). */
    val voiceOffered: Boolean get() = voiceInput && this.field.privacy != Privacy.PASSWORD && this.field.privacy != Privacy.NO_LEARNING

    /** A key typed on a physical keyboard: the fresh copy and the emoji search end, Android's Emoji goes back to the language (review: the search stayed open behind hidden keys). */
    fun physicalTyped() {
        freshCopy = null
        toolsShown = false
        if (emojiQuery != null) stopEmojiSearch()
        if (androidOnEmoji) {
            leaveEmoji()
            asked = keyboard.tag
            askedAt = clock()
            onKeyboard(keyboard)
        }
    }

    /** The Voice input tool: the service switches to that input method, Android coming back to this one when it's done. */
    var onVoiceInput: () -> Unit = {}

    /** The clipboard history once it could be read (SPEC §13; the service's, after the unlock); null before. */
    var clipHistory: ClipHistory? = null
        set(value) {
            field = value
            refreshClips()
        }

    /** The history as the panel shows it, newest first. */
    var clips: List<Clip> by mutableStateOf(emptyList())
        private set

    /** The wall clock the clips' times are in (`System.currentTimeMillis`; review: [clock] is the touches' uptime, so nothing ever expired). */
    var wallClock: () -> Long = { System.currentTimeMillis() }

    /** The history's file couldn't be read: the panel says so rather than staying empty (review). */
    var clipsUnreadable by mutableStateOf(false)

    /** The history changed here (a pin, a removal, Clear all, Undo): the service saves it. */
    var onClipsChanged: () -> Unit = {}

    /** The panel's Turn on (SPEC §13.2: the history off): the service stores the setting. */
    var onClipboardOn: () -> Unit = {}

    private var beforeClipboard = PanelKind.LETTERS

    /** The strip's Clipboard tool (SPEC §7.1, §13.1): its panel, or back to where it was opened from. */
    fun toggleClipboard() {
        apply(machine.cancel())
        if (panel == PanelKind.CLIPBOARD) {
            showPanel(beforeClipboard)
        } else {
            // Never the clipboard itself (review: from the editing panel opened over it, the tool couldn't close it)
            beforeClipboard = (if (panel == PanelKind.EDITING) beforeEditing else panel).takeIf { it != PanelKind.CLIPBOARD } ?: PanelKind.LETTERS
            refreshClips()
            showPanel(PanelKind.CLIPBOARD)
        }
    }

    /** The history again, the recent clips past their time gone (SPEC §13.2). */
    fun refreshClips() {
        val history = clipHistory
        if (history == null) {
            clips = emptyList()
            return
        }
        val before = history.changes
        history.expire(wallClock(), settings.clipboardKeep)
        if (history.changes != before) onClipsChanged()
        clips = history.all()
    }

    /** A clip tapped (SPEC §13.1): pasted where the cursor is (the word being typed ends first), the panel staying for more. */
    fun pasteClip(text: String) {
        edited()
        glided = null
        // Pasted: the same text isn't offered fresh again (review)
        if (freshCopy?.text == text) freshCopy = null
        feedback.keyDown()
        feedback.keyUp(KeyKind.CHAR)
        undo = null
        autoSpace = false
        lastSpace = null
        clearPredictions()
        // The word being typed stays as typed, as before a cursor move
        target.batch {
            finishWord()
            // A terminal takes a long text whole, not key by key (review: 100,000 characters were 200,000 key events)
            if (field.raw && text.length > RAW_PASTE_KEYS) {
                target.commit(text)
                advance(text.length)
            } else {
                write(text)
            }
        }
        updateCapitals()
    }

    /** Pins or unpins [text]; false where twenty are pinned already. */
    fun pinClip(text: String, pinned: Boolean): Boolean {
        val history = clipHistory ?: return false
        val done = history.pin(text, pinned, wallClock())
        clipsChanged()
        return done
    }

    fun removeClip(text: String) {
        clipHistory?.remove(text)
        clipsChanged()
    }

    /** Clear all (SPEC §13.1): the recent clips go, what went for Undo. */
    fun clearClips(): List<Clip> {
        val removed = clipHistory?.clearRecent().orEmpty()
        clipsChanged()
        return removed
    }

    fun restoreClips(restored: List<Clip>) {
        clipHistory?.restore(restored)
        clipsChanged()
    }

    private fun clipsChanged() {
        clips = clipHistory?.all().orEmpty()
        onClipsChanged()
    }

    /** The emoji search's query while it's open (SPEC §12.3): the letters type into it, not the field; null when closed. */
    var emojiQuery: String? by mutableStateOf(null)
        private set

    /** The search's results for [emojiQuery], best first. */
    var emojiResults: List<Emoji> by mutableStateOf(emptyList())
        private set

    /** Finds emoji for a query in the user's languages (the service's, `EmojiSearch`). */
    var searchEmoji: (String) -> List<Emoji> = { emptyList() }

    /** The search pill tapped (SPEC §12.3): the letters back, typing into an empty query; the word being typed in the field ends first. */
    fun startEmojiSearch() {
        edited()
        glided = null
        if (machine.active) apply(machine.cancel())
        finishWord()
        clearPredictions()
        undo = null
        emojiQuery = ""
        emojiResults = emptyList()
        showPanel(PanelKind.LETTERS)
        updateCapitals()
    }

    /** The query's ✕ or the key in `?123`'s place (SPEC §12.3): back to the emoji panel. */
    fun stopEmojiSearch() {
        if (emojiQuery == null) return
        if (machine.active) apply(machine.cancel())
        closeSearch()
        showPanel(PanelKind.EMOJI)
        // Shift as the field wants it again (review: the search's no-capitals stayed)
        updateCapitals()
    }

    /** A result (in the chosen tone) or a recent one tapped in the search's row: typed, the search staying open for more (SPEC §12.3). */
    fun typeEmojiResult(emoji: String) {
        emojiDown()
        typeEmoji(emoji)
    }

    /** An emoji typed without the feedback of its own (Enter's key already gave it; review). */
    private fun putEmoji(emoji: String) {
        typeText(emoji, word = false)
        if (field.privacy == Privacy.NONE && !locked && settings.learn) onEmoji(emoji)
    }

    private fun setQuery(query: String) {
        emojiQuery = query
        emojiResults = searchEmoji(query)
    }

    /** An emoji held for its skin tones: a long press's vibration. */
    fun emojiLongPress() = feedback.longPress()

    /** A skin tone chosen by a long press (SPEC §12.2): [emoji] in it typed, the tone kept for every emoji (owner, 7 Dec 2026). */
    fun chooseTone(emoji: String, tone: SkinTone) {
        typeEmoji(emoji)
        if (tone != settings.emojiTone) onEmojiTone(tone)
    }

    /** A skin tone chosen, for the service to store (the settings come back through [update]). */
    var onEmojiTone: (SkinTone) -> Unit = {}

    /** A finger down on an emoji of the panel: the keys' vibration. */
    fun emojiDown() = feedback.keyDown()

    /** An emoji tapped in the panel (SPEC §12.1): typed as a character is (it ends a word being typed, corrected as punctuation would), the panel stays; remembered among the recent ones where the field allows. */
    fun typeEmoji(emoji: String) {
        feedback.keyUp(KeyKind.CHAR)
        // Never a word's part, whatever Unicode calls its characters (review: ℹ️ is a letter and a mark); remembered as words are learned, not with Learn new words off (review)
        putEmoji(emoji)
    }

    private fun choose(box: KeyBox, cell: PopupCell) {
        // The search's action key has no new line (review); its other popups type into the query
        if (emojiQuery != null && box.key.kind == KeyKind.ACTION) return
        // The action key's new line in a multi-line field that wants Send (SPEC §3.7)
        if (box.key.kind == KeyKind.ACTION) {
            // A glide's word and offer end with the line (review)
            edited()
            glided = null
            lastSpace = null
            undo = null
            autoSpace = false
            // The word being typed ends as with Enter (review: committed over, it was replaced by the new line)
            if (composing.isNotEmpty()) {
                confirmUse(composing)
                val before = textBefore(composing)
                learnable(composing, before)?.let { userWords?.use(it, keyboard.tag, clock()) }
                recordPair(composing, before)
                pendingUse = null
            }
            clearPredictions()
            target.batch {
                finishWord()
                write(cell.text)
            }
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
        val from = minOf(selectionStart, selectionEnd)
        selectionStart = maxOf(0, from + length)
        selectionEnd = selectionStart
        // Where this edit leaves the cursor, for the app's late report of it
        expected.addLast(selectionStart to clock())
        if (expected.size > MAX_EXPECTED) expected.removeFirst()
    }

    /** The space bar's tap (SPEC §3.9, §4): a space, or ". " for a second space soon after one, then the letters again after a symbol. */
    private fun space() {
        emojiQuery?.let { query ->
            setQuery("$query ")
            return
        }
        edited()
        glided = null
        undo = null
        val now = clock()
        // The space a picked suggestion put in is this one (review: two spaces); a second space after it gives the period as usual
        if (autoSpace) {
            autoSpace = false
            lastSpace = now
            return
        }
        if (composing.isNotEmpty()) {
            // The word's end and its space as one edit for the app (one report)
            var corrected: Pair<String, String>? = null
            target.batch {
                corrected = endWord(autocorrect = true)
                write(" ")
            }
            lastSpace = now
            corrected?.let { (original, correction) -> undo = Undo(original, correction, " ") }
            if (lettersAfterSpace) showPanel(PanelKind.LETTERS)
            updateCapitals()
            updatePredictions()
            return
        }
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
        updatePredictions()
    }

    /**
     * The best guess for the glide so far (SPEC §8.3): asked at most every 50 ms and only while the last answer is in (decoding keeps up), shown only where it comes within 150 ms of the asking; one ask at a time with the suggestions' (a newer request overtakes it).
     */
    private fun askGuess() {
        val now = clock()
        if (now - liveAskedAt < GUESS_EVERY_MS || (liveOut && now - liveAskedAt < GUESS_STALE_MS)) return
        val suggester = suggesterFor(keyboard) ?: return
        val options = glideOptions() ?: return
        val frame = glideFrame ?: return
        val glide = pendingGlide(glidePath) ?: return
        val serial = glideSerial
        val ask = ++guessAsks
        liveAskedAt = now
        liveOut = true
        scheduleGuess({ suggester.glide(glide.points, frame.context, options, frame.previous, limit = 1, keys = frame.keys, freeStart = glide.fromShift).firstOrNull() }) { word ->
            if (serial != glideSerial) return@scheduleGuess
            // Only the last guess asked ends the wait (review: a skipped earlier one let guesses pile up)
            if (ask == guessAsks) liveOut = false
            if (clock() - now > GUESS_STALE_MS) return@scheduleGuess
            // Cased as the word will go in (review: another glide's word in since may take the capital)
            word?.let { glideGuess = cased(it, capitalsOf(glide) { frame.autoCapitals() }) }
        }
    }

    /** The glide's keys as placed now (null: no letters' keys), the word before and the sentence's words as the field has them. */
    private fun frame(): GlideFrame? {
        val boxes = geometry?.keys ?: return null
        // The rows 1.4 keys apart whatever the screen (review: landscape's low rows)
        val (across, down) = GlideKeys.units(boxes) ?: return null
        // The word before: the field's, as the typing's suggestions read it (the word being typed is finished first); none where the app gives no text (review: "null")
        return GlideFrame(GlideKeys.of(boxes, across, down), across, down, textBefore(composing)?.let { lastWordOf(it + composing + " ") }, previousWords(" "), glideAutoCapitals(), glidesPut)
    }

    /** A glide's capitals: the user's as it began, else automatic capitals' for the text as it is now; a Shift tapped before an earlier glide's word went in (since this one began) was used up by it (review: "Hello World"). */
    private fun capitalsOf(pending: PendingGlide, auto: () -> ShiftMode = ::glideAutoCapitals): ShiftMode {
        val capitals = pending.capitals ?: return auto()
        if (capitals != ShiftMode.ONCE || pending.fromShift || pending.put == glidesPut) return capitals
        return if (shift.upper && !shift.automaticOnce) ShiftMode.ONCE else auto()
    }

    /** The frame's automatic capitals, worked out again only where a glided word went in since (the guess asks the app nothing else while the finger moves). */
    private fun GlideFrame.autoCapitals(): ShiftMode {
        if (capitalsAt != glidesPut) {
            capitals = glideAutoCapitals()
            capitalsAt = glidesPut
        }
        return capitals
    }

    /**
     * Automatic capitals for a glided word where the cursor is: worked out as for a letter typed after the space the glide puts in (review: after "." with no space tapped, Shift said no capital), all capitals in a field that wants them (review: `CAP_CHARACTERS` got one).
     */
    private fun glideAutoCapitals(): ShiftMode {
        if (emojiQuery != null || !TextRules.wantsCapitals(field, settings.autoCapitals)) return ShiftMode.OFF
        val typed = textBefore(composing)?.plus(composing)
        // Text the app doesn't give: after a glided word no capital, else the field's start as Shift has it
        val before = when {
            typed == null -> when {
                pendingSpace && owedAfterSentence -> "a. "
                glided != null || pendingSpace -> "a "
                else -> null
            }
            spaceBeforeGlide(typed.takeLast(2)) -> "$typed "
            else -> typed
        }
        if (!TextRules.capitalize(before, field, settings.autoCapitals)) return ShiftMode.OFF
        return if (field.capCharacters) ShiftMode.LOCKED else ShiftMode.ONCE
    }

    /** A glide's word with the capitals it began with: Caps lock all, a first capital where the word has none of its own inside ("iPhone", not "IPhone"; review). */
    private fun cased(word: String, capitals: ShiftMode): String = when (capitals) {
        ShiftMode.LOCKED -> word.uppercase(keyboard.locale)
        ShiftMode.ONCE -> if (word.drop(1).any { it.isUpperCase() }) word else word.replaceFirstChar { it.titlecase(keyboard.locale) }
        ShiftMode.OFF -> word
    }

    /** A glide just ended as it waits: its points in the keys' units, the keys as they are now (null: no letters' keys placed). */
    private fun pendingGlide(points: List<Pair<Float, Float>>): PendingGlide? {
        val frame = glideFrame ?: return null
        return PendingGlide(points.map { (x, y) -> GlidePoint(x / frame.across, y / frame.down) }, frame.keys, glideFromShift, glideCapitals, glideBeganAt, edits)
    }

    /** The next glide waiting decoded, unless one is being decoded; one that ended before an edit is dropped (only it: those after the edit stay; review). */
    private fun nextGlide() {
        while (!decoding) {
            val glide = glideQueue.removeFirstOrNull() ?: break
            if (glide.at == edits) decodeGlide(glide)
        }
        // Nothing decoding, waiting or gliding: no guess stays (review: one dropped or failed left its pill)
        if (!decoding && glideQueue.isEmpty() && !machine.gliding) glideGuess = null
    }

    /** A glide's path decoded off the main thread and its word put in (SPEC §8.4). */
    private fun decodeGlide(pending: PendingGlide) {
        val suggester = suggesterFor(keyboard) ?: return
        val options = glideOptions() ?: return
        // The word before: the field's, as the typing's suggestions read it (the word being typed is finished first); none where the app gives no text (review: "null")
        val context = textBefore(composing)?.let { lastWordOf(it + composing + " ") }
        val previous = previousWords(" ")
        val capitals = capitalsOf(pending)
        val at = pending.at
        decoding = true
        scheduleGlide({ suggester.glide(pending.points, context, options, previous, keys = pending.keys, freeStart = pending.fromShift) }) { words ->
            decoding = false
            // The guess was this glide's unless another is on now or waits (review)
            if (!machine.gliding && glideQueue.isEmpty()) glideGuess = null
            // Nothing happened since: the same field, still composing words, no edit
            if (at == edits && glidable && emojiQuery == null && words.isNotEmpty()) putGlided(words, capitals)
            nextGlide()
        }
    }

    /** The glide's best word ([words]' first) put in where the cursor is (SPEC §8.4): the word being typed finished as typed, a space before it where [spaceBeforeGlide] says, the capitals the glide began with; the others offered in the strip beside it. */
    private fun putGlided(words: List<String>, capitals: ShiftMode) {
        undo = null
        autoSpace = false
        lastSpace = null
        toolsShown = false
        freshCopy = null
        clearPredictions()
        val offered = words.map { cased(it, capitals) }.distinct()
        val cased = offered.first()
        var text = cased
        val owed = pendingSpace
        val typedWord = composing.isNotEmpty()
        var corrected: Pair<String, String>? = null
        var retro: Pair<String, String>? = null
        target.batch {
            // The word being typed ended as at a space: corrected where the keyboard is confident (owner, 8 Dec 2026: "lets" before a glided "go"), learned and paired
            if (typedWord) corrected = endWord(autocorrect = true)
            // A space before it where spaceBeforeGlide says; where the app gives no text, after a word just ended or a space owed (review)
            val before = target.before(2)?.toString()
            if (if (before == null) glided != null || owed || typedWord else spaceBeforeGlide(before)) text = " $text"
            // In the middle of a word, a space after it too: the glided word stands apart (owner, 8 Dec 2026: "he wordllo")
            if (!field.url && !field.email && target.after(1)?.firstOrNull()?.isLetterOrDigit() == true) text = "$text "
            write(text)
            // The word before it changed where the two together settle it ("ok lets" and a glided "go": "ok let's go"; owner, 8 Dec 2026); its pair with the glided word counted there (review: not twice)
            retroPairUsed = null
            retroCorrection(textBefore(cased), cased, cased, finalCounted = false)?.let { (was, now) ->
                retro = was.removeSuffix(cased).trimEnd() to now.removeSuffix(cased).trimEnd()
            }
        }
        undo = null
        lastKept = null
        glided = text
        // Offered back once Delete has taken the glided word (its space stays): Delete again puts the typed form back
        glideUndo = (retro ?: corrected)?.let { (original, correction) -> Undo(original, correction, " ") }
        glidesPut++
        pendingSpace = false
        // A space after it (in a word's middle): punctuation typed next goes before it, as after a picked word (review: "he go .llo")
        autoSpace = text.length > 1 && text.endsWith(" ")
        learnGlided(cased, text.trimStart(' '), paired = retro != null)
        glideWords = offered
        glideOffer = offer(cased, offered)
        shift.typed()
        updateCapitals()
    }

    /**
     * A glided [word] just put in, learned from as a typed one (4c-2): the word before it counts as kept, a learned word as used, the pair with the word before it counted (where learning is on; a glide only puts in words the dictionaries or the learned words have, so nothing new is learned).
     */
    private fun learnGlided(word: String, typed: String = word, paired: Boolean = false) {
        // [typed]: the word as put in after the text before it (a space after it in the middle of a word)
        confirmUse(typed)
        glidePair = null
        if (!glideLearning) return
        // A learned word's use counts once the next word shows it stayed, as a typed one's (review: a swapped or deleted one rose too)
        if (userWords?.isLearned(word, keyboard.tag) == true) pendingUse = word to keyboard.tag
        val pairs = userPairs ?: return
        val first = lastWordOf(textBefore(typed)) ?: return
        // A correction of the word before already counted this pair ([paired]): only kept to be taken back
        val before = if (paired) retroPairUsed else pairs.lastUsed(first, word, keyboard.tag)
        if (!paired) pairs.record(first, word, keyboard.tag, clock())
        glidePair = Triple(first, word, before)
        // Taken up again and ended (a fix by hand): it replaces this count, as a typed word's does (review)
        val start = if (selectionStart >= 0) selectionStart - typed.length else -1
        lastPair = Triple(first, word, keyboard.tag) to start
    }

    /** The glided word's pair and pending use taken back: the word is swapped or deleted. */
    private fun unpairGlided() {
        val (first, second, before) = glidePair ?: return
        glidePair = null
        if (pendingUse?.first == second) pendingUse = null
        userPairs?.unrecord(first, second, keyboard.tag, before)
        if (lastPair?.first == Triple(first, second, keyboard.tag)) lastPair = null
    }

    /** A straight quote typed now opens one: the paragraph before the cursor has an even number of them. */
    private fun quoteOpens(): Boolean {
        // The paragraph as far back as it's read (review: a quote opened 64 characters back was taken for a new one); unknown text: a closing one (no space put in)
        val before = target.before(QUOTE_CONTEXT)?.toString() ?: return false
        return before.substringAfterLast('\n').count { it == '"' } % 2 == 0
    }

    /** [typed] right after a glided word opens something and stands apart: a dash, an opening bracket or quote; « opens in Polish and French but closes in German, » the other way (review: German »Hallo« got "Hallo «"). */
    private fun opensAfterGlide(typed: String): Boolean = typed in SPACED_AFTER_GLIDE || typed == (if (keyboard.locale.language == "de") "»" else "«")

    /** The strip after a glide: [chosen] in the middle, the others of [words] (best first) beside it. */
    private fun offer(chosen: String, words: List<String>): Suggestions {
        val others = words.filter { it != chosen }
        // A learned word can be forgotten by a long press, as in the typing's strip (owner, 8 Dec 2026)
        fun slot(word: String, kind: Suggestion.Kind) = Suggestion(word, kind, learned = isLearned(word))
        return Suggestions("", others.getOrNull(0)?.let { slot(it, Suggestion.Kind.ALTERNATIVE) }, slot(chosen, Suggestion.Kind.GLIDE), others.getOrNull(1)?.let { slot(it, Suggestion.Kind.ALTERNATIVE) })
    }

    /** [word] is one of the user's learned words in this keyboard's languages, where they're used. */
    private fun isLearned(word: String): Boolean {
        val words = userWords ?: return false
        return glidePersonal && listOfNotNull(keyboard.tag, keyboard.partner?.tag).any { words.isLearned(word, it) }
    }

    /** An alternative tapped after a glide: in place of the glided word (its space before it kept), the strip offering the others. */
    private fun swapGlided(word: String, offer: Suggestions) {
        val old = glided ?: return
        if (composing.isNotEmpty() || hasSelection || target.before(old.length)?.toString() != old) {
            // The word is no longer there: the offer goes, the strip is the typing's again (review)
            glided = null
            updatePredictions()
            return
        }
        val text = (if (old.startsWith(" ")) " " else "") + word + (if (old.length > 1 && old.endsWith(" ")) " " else "")
        edited()
        unpairGlided()
        target.batch {
            target.deleteBefore(old.length)
            advance(-old.length)
            write(text)
        }
        glided = text
        learnGlided(word, text.trimStart(' '))
        // The words in the decoder's order, the one in now in the middle (review)
        glideOffer = offer(word, glideWords.ifEmpty { listOfNotNull(offer.middle, offer.left, offer.right).map { it.word } })
        updateCapitals()
    }

    /**
     * A glide's word after [before] (the field's last characters) gets a space first: after anything but a space, an opening bracket or quote, a hyphen after a word, or a character that joins what follows (owner, 8 Dec 2026: after , ? ! . and the dashes too, not only after a letter or digit). A quote opens after a space or at the start.
     */
    private fun spaceBeforeGlide(before: String): Boolean {
        val last = before.lastOrNull() ?: return false
        // In an address, a space between glided words only: none after its punctuation (owner, 8 Dec 2026: Chrome's address bar searches, "example.com" and "john@gmail" stay whole)
        if (field.url || field.email) return last.isLetterOrDigit()
        if (last.isWhitespace() || last in GLIDE_JOINS) return false
        if (last in QUOTES) return before.length > 1 && !before[before.length - 2].isWhitespace() && before[before.length - 2] !in GLIDE_JOINS
        // A hyphen after a word joins ("biało-czerwony"); one after a space is a dash typed so ("to - jak") (owner, 8 Dec 2026)
        if (last == '-') return before.length < 2 || before[before.length - 2].isWhitespace()
        return true
    }

    /** Delete (SPEC §3.10): the selection, else the last character as people see it; Android's Delete key where the app gives no text. */
    private fun deleteCharacter() {
        emojiQuery?.let { query ->
            setQuery(query.dropLast(TextRules.lastGraphemeLength(query).coerceAtLeast(if (query.isEmpty()) 0 else 1)))
            return
        }
        edited()
        // Right after a glide: its word goes whole; the space put before it stays, so the next word, glided or typed, stands apart (owner, 8 Dec 2026, after v0.3.0: a typed word joined the one before; SPEC §8.4 took the space too). In a word's middle both its spaces go with it (they were the word's only)
        glided?.let { word ->
            val pendingUndo = glideUndo
            glided = null
            // Where the app gives no text, the glided word is known to be there (review: Delete took one letter)
            val shown = target.before(word.length)?.toString()
            if (composing.isEmpty() && !hasSelection && (shown == null || shown == word)) {
                unpairGlided()
                val inWord = word.length > 1 && word.endsWith(" ")
                // In an e-mail field the space only parted two glided words: it goes too (review: "john @gmail.com"); an address field keeps it (owner, 8 Dec 2026: Chrome's fields, the address bar too, are address fields and search)
                val kept = !inWord && word.startsWith(" ") && !field.email
                val gone = if (kept) word.length - 1 else word.length
                // Where the app gives no text, Delete as keys (review: such an app may ignore a deletion of text)
                if (shown == null) repeat(gone) { target.key(KeyEvent.KEYCODE_DEL) } else target.deleteBefore(gone)
                advance(-gone)
                lastSpace = null
                // The space kept is the keyboard's, as a picked word's: punctuation goes before it, a space tapped is it (review: "she so ,", two spaces)
                autoSpace = kept
                // A correction the glide made, offered back: Delete again undoes it (where the text still ends with it and a space: `revert` checks; review: the user's own space too)
                undo = pendingUndo
                removing = null
                updateCapitals()
                updatePredictions()
                return
            }
        }
        lastSpace = null
        autoSpace = false
        // Right after a correction: the typed word back (SPEC §6.3)
        if (undo != null && revert()) {
            updateCapitals()
            return
        }
        undo = null
        // Delete right after a word in the field takes it up again, with its suggestions (owner, 6 Dec 2026)
        if (composing.isEmpty() && !field.raw) takeUpWord()
        when {
            field.raw -> target.key(KeyEvent.KEYCODE_DEL)
            composing.isNotEmpty() && !hasSelection -> {
                val length = TextRules.lastGraphemeLength(composing)
                composing = composing.dropLast(length)
                target.compose(composing)
                advance(-length)
                if (composing.isEmpty()) finishWord() else requestSuggestions()
            }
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
        removing = null
        updateCapitals()
        updatePredictions()
    }

    /** Delete held long (SPEC §3.10): the word before the cursor with the spaces after it. */
    private fun deleteWord() {
        // Held in the search: the query's last word goes
        emojiQuery?.let { query ->
            setQuery(query.trimEnd().let { it.dropLastWhile { c -> !c.isWhitespace() } })
            return
        }
        // An edit: a glide waiting goes, and so does the offer (review)
        edited()
        glided = null
        lastSpace = null
        undo = null
        autoSpace = false
        removing = null
        // The word being typed goes whole
        if (composing.isNotEmpty() && !hasSelection) {
            val length = composing.length
            composing = ""
            takenUp = false
            target.compose("")
            advance(-length)
            finishWord()
            updateCapitals()
            updatePredictions()
            return
        }
        finishWord()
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
        updatePredictions()
    }

    private fun deleteSelection(): Boolean {
        if (selectionStart < 0 || selectionStart == selectionEnd) return false
        target.commit("")
        // Held Delete comes back before the app reports the new selection
        advance(0)
        return true
    }

    // Words and suggestions (SPEC §6)

    /** The strip's slot tapped (SPEC §6.2): its word in place of the one being typed, and a space; the typed word kept (left slot) isn't corrected again here; the undo offer (left slot) puts the typed word back. */
    fun pick(slot: Suggestion) {
        // After a glide: a tap on its word keeps it, the strip goes on to the next word (owner, 8 Dec 2026: everything answers a tap); an alternative takes its place (SPEC §8.4)
        if (slot.kind == Suggestion.Kind.GLIDE) {
            // Not the guess of a glide still on or waiting (review: it took the earlier word's offer)
            if (machine.gliding || glideGuess != null || decoding || glideQueue.isNotEmpty() || glideOffer == null) return
            val put = glided
            glided = null
            // Kept as a picked word is: its space after it (punctuation goes before it, a space tapped is it), the predictions for it (review: they need the space; the next letter joined); none where one is there already (an in-word glide's, or the text's own)
            if (!field.email) {
                val spaced = put?.endsWith(" ") == true
                val written = !spaced && target.after(1)?.firstOrNull()?.isWhitespace() != true
                if (written) target.batch { write(" ") }
                // The keyboard's space only where it put one (review: the text's own space after it swallowed the next tap)
                autoSpace = spaced || written
            }
            lastSpace = null
            updateCapitals()
            updatePredictions()
            return
        }
        glideOffer?.let { offer ->
            if (slot.kind == Suggestion.Kind.ALTERNATIVE) {
                swapGlided(slot.word, offer)
                return
            }
        }
        edited()
        glided = null
        if (undo?.let { slot.kind == Suggestion.Kind.TYPED && slot.word == it.original } == true) {
            revert()
            updateCapitals()
            return
        }
        // A prediction: the word and a space after the last one (2d-2)
        if (slot.kind == Suggestion.Kind.PREDICTION) {
            if (composing.isNotEmpty()) return
            val first = predictedAfter
            // The word before counts as kept, as when this one is typed (review)
            confirmUse("")
            target.batch { write(slot.word + " ") }
            if (first != null && learning) userPairs?.record(first, slot.word, keyboard.tag, clock())
            used(slot.word)
            autoSpace = true
            lastSpace = null
            undo = null
            updateCapitals()
            updatePredictions()
            return
        }
        // Suggestions for an earlier form of the word aren't put in place of this one (review)
        if (composing.isEmpty() || suggestions.typed != composing) return
        val word = slot.word
        // The word before counts as kept, as when this one ends with a space (review)
        confirmUse(composing)
        // Its learnable form from the text as it is now, before it changes (a capital from the sentence's start; review)
        val pickedBefore = textBefore(composing)
        val learnable = if (slot.kind == Suggestion.Kind.TYPED) learnable(word, pickedBefore) else null
        target.batch {
            target.commit(word)
            advance(word.length - composing.length)
            write(" ")
        }
        if (slot.kind == Suggestion.Kind.TYPED) {
            rejected += word.lowercase(keyboard.locale)
            learnable?.let { userWords?.learn(it, keyboard.tag, clock()) }
        } else {
            used(word)
        }
        recordPair(word, pickedBefore)
        pendingUse = null
        composing = ""
        takenUp = false
        suggestions = Suggestions.NONE
        autoSpace = true
        lastSpace = null
        toolsShown = false
        if (lettersAfterSpace) showPanel(PanelKind.LETTERS)
        updateCapitals()
        updatePredictions()
    }

    /** [typed] goes on (or starts) the word being typed: letters, and digits or an apostrophe inside a word, where the field takes suggestions and a dictionary ships; typed right after a word in the field, that word is taken up again (owner, 6 Dec 2026: a word begun on another keyboard). */
    private fun composes(typed: String): Boolean {
        if (!composesWords || hasSelection) return false
        if (composing.isNotEmpty()) return TextRules.continuesWord(composing, typed)
        // Only for what goes on with the word: punctuation after it doesn't take it up (and correct it)
        if (TextRules.continuesWord("x", typed) && takeUpWord()) return true
        if (!typed.first().isLetter()) return false
        // Not inside or against a word that wasn't taken up (the middle of one): typed as is
        val before = target.before(1)
        val after = target.after(1)
        return (before.isNullOrEmpty() || !TextRules.isWordChar(before.last())) && (after.isNullOrEmpty() || !TextRules.isWordChar(after[0]))
    }

    /**
     * The word right before the cursor made the word being typed again, as it is (its composing region), so typing or Delete goes on with it and its suggestions (owner, 6 Dec 2026: a word begun on another keyboard, or the cursor put after a word). Not in the middle of a word, nor where the field's place is unknown; true when one was taken up.
     */
    private fun takeUpWord(): Boolean {
        if (composing.isNotEmpty() || !composesWords || hasSelection) return false
        val after = target.after(1)
        if (!after.isNullOrEmpty() && TextRules.isWordChar(after[0])) return false
        val before = target.before(WORD_CONTEXT)?.toString() ?: return false
        val word = TextRules.lastWord(before)
        if (word.isEmpty() || !word.first().isLetter()) return false
        // The cursor's place as the app says it with its text, where it does; else the keyboard's own
        val cursor = target.around(0)?.takeIf { it.selectionStart >= 0 }?.let { it.offset + it.selectionStart } ?: selectionStart
        if (cursor < word.length) return false
        if (cursor != selectionStart) {
            selectionStart = cursor
            selectionEnd = cursor
            expected.clear()
        }
        target.composeRegion(cursor - word.length, cursor)
        // An edit of its own: the app reports it (its composing region changed), the cursor where it was; unexpected, that report ended the word just taken up (owner's test, 6 Dec 2026)
        expected.addLast(cursor to clock())
        composing = word
        takenUp = true
        return true
    }

    /** Ends the word being typed: the correction in its place when [autocorrect] and the keyboard is confident, else the word as typed. The word and its correction when one was made. */
    private fun endWord(autocorrect: Boolean): Pair<String, String>? {
        val word = composing
        val before = textBefore(word)
        val ended = endWordOnly(autocorrect)
        val final = ended?.second ?: word
        // The context after a word: the one before it changed where this one settles it ("lets go" → "let's go"; owner, 7 Dec 2026)
        retroCorrection(before, word, final)?.let { return it }
        lastKept = if (ended == null) word else null
        return ended
    }

    /**
     * The word before the one just ended ([final], typed as [typed]; [before] the text before it) changed into its confusion set's other form where the two words together clearly favor it (`Suggester.prefersBefore`): only a word this keyboard ended as typed just before, not one whose correction was undone here, only with autocorrect on. Both words as typed and as they now are, for the strip's Undo (Delete right after puts both back).
     */
    private fun retroCorrection(before: String?, typed: String, final: String, finalCounted: Boolean = true): Pair<String, String>? {
        val first = lastWordOf(before) ?: return null
        if (lastKept != first || first.lowercase(keyboard.locale) in rejected) return null
        val options = suggestOptions()?.takeIf { it.autocorrect } ?: return null
        // A learned word is never corrected, afterwards neither (review)
        if (options.learned && userWords?.let { words -> listOfNotNull(keyboard.tag, keyboard.partner?.tag).any { words.isLearned(first, it) } } == true) return null
        val suggester = suggesterFor(keyboard) ?: return null
        val other = suggester.otherForm(first) ?: return null
        val text = before ?: return null
        val trimmed = text.trimEnd(' ')
        val spaces = " ".repeat(text.length - trimmed.length)
        val context = lastWordOf(trimmed.removeSuffix(first))
        if (!suggester.prefersBefore(first, other, final, context, options.learned)) return null
        val old = first + spaces + final
        if (target.before(old.length)?.toString() != old) return null
        target.deleteBefore(old.length)
        target.commit(other + spaces + final)
        advance(other.length - first.length)
        // The pairs as the words now are
        val pairs = userPairs
        if (pairs != null && learning) {
            context?.let {
                pairs.unrecord(it, first, keyboard.tag)
                pairs.record(it, other, keyboard.tag, clock())
            }
            // [finalCounted]: the pair with the word that settled it was counted (a typed one's at its end; a glided one's isn't yet: nothing to take back; review)
            if (finalCounted) pairs.unrecord(first, final, keyboard.tag)
            retroPairUsed = pairs.lastUsed(other, final, keyboard.tag)
            pairs.record(other, final, keyboard.tag, clock())
        }
        lastPair = null
        lastKept = null
        return (first + spaces + typed) to (other + spaces + final)
    }

    /** The last word this keyboard ended as typed (no correction), while it's the word before the cursor's: a word the next one may change retroactively. */
    private var lastKept: String? = null

    private fun endWordOnly(autocorrect: Boolean): Pair<String, String>? {
        val word = composing
        // A word taken up again and ended (a typo fixed) replaces its last pair; one typed anew in the same place (a field cleared after Send) counts again (review)
        val again = takenUp
        takenUp = false
        confirmUse(word)
        val before = textBefore(word)
        val start = if (selectionStart >= 0) selectionStart - word.length else -1
        composing = ""
        takenUp = false
        suggestions = Suggestions.NONE
        // A trailing apostrophe is kept: a plural's possessive or a closing quote, not a typo (review: "girls'" lost it)
        val correction = if (autocorrect && word.lowercase(keyboard.locale) !in rejected) correctionFor(word)?.takeUnless { word.last() in "'’" && it.equals(word.dropLast(1), ignoreCase = true) } else null
        return if (correction != null && correction != word) {
            target.commit(correction)
            advance(correction.length - word.length)
            used(correction)
            recordPair(correction, before, start, again)
            word to correction
        } else {
            target.finishComposing()
            // Kept as typed: a use, once the next word shows it stayed
            pendingUse = learnable(word, before)?.let { it to keyboard.tag }
            recordPair(word, before, start, again)
            null
        }
    }

    /** [second] typed right after a word of the same sentence ([before] is the text before it): the pair counts once more (2d-2). */
    private fun recordPair(second: String, before: String?, start: Int = -1, takenUpAgain: Boolean = false) {
        val pairs = userPairs ?: return
        if (!learning) return
        val first = lastWordOf(before) ?: return
        // The same place as the last pair's second word: that word was taken up and ended again (a typo fixed), it replaces the last count
        lastPair?.let { (last, at) -> if (takenUpAgain && start >= 0 && at == start && last.first == first && last.third == keyboard.tag) pairs.unrecord(last.first, last.second, last.third) }
        pairs.record(first, second, keyboard.tag, clock())
        lastPair = Triple(first, second, keyboard.tag) to start
    }

    /** The word [text] ends with, then spaces only (the same sentence, no punctuation between); null when it ends otherwise. */
    private fun lastWordOf(text: String?): String? {
        if (text.isNullOrEmpty() || !text.last().isWhitespace() || text.endsWith("\n")) return null
        val word = TextRules.lastWord(text.trimEnd(' '))
        return word.takeIf { it.isNotEmpty() && it.first().isLetter() }
    }

    /** The words predicted after the word right before the cursor (and its space), where the user's pairs are used and Show suggestions and Next-word suggestions are on; none while a word is being typed (2d-2, 2e-1). */
    private fun updatePredictions() {
        val pairs = userPairs
        // Shown where the strip shows suggestions and Next-word suggestions is on; the user's pairs where they're used (stay used with learning off), the dictionary's anywhere (nothing personal; owner, 7 Dec 2026)
        val after = if (showsSuggestions && settings.nextWord && composing.isEmpty() && !hasSelection && offersSuggestions) lastWordOf(target.before(WORD_CONTEXT)?.toString()) else null
        if (after == null) {
            clearPredictions()
            return
        }
        val languages = listOfNotNull(keyboard.tag, keyboard.partner?.tag)
        val own = if (pairs != null && personal) pairs.next(after, languages, PREDICTIONS) else emptyList()
        val dictionary = try {
            suggesterFor(keyboard)?.nextWords(after, PREDICTIONS).orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
        predictedAfter = after
        // The user's first, then the dictionary's (owner, 7 Dec 2026)
        predicted = (own + dictionary).distinctBy { it.lowercase(keyboard.locale) }.take(PREDICTIONS)
        predictedOwn = own.map { it.lowercase(keyboard.locale) }.toSet()
        casePredictions()
    }

    /** The predictions as Shift has them: a first capital where it's up (automatic capitals, a tap), all capitals with Caps lock (review: Casing.apply is for keys' labels). */
    private fun casePredictions() {
        predictions = predicted.map { word ->
            val cased = when {
                shift.mode == ShiftMode.LOCKED -> word.uppercase(keyboard.locale)
                shift.upper -> word.replaceFirstChar { it.titlecase(keyboard.locale) }
                else -> word
            }
            // Only the user's own can be stopped (a dictionary's pair isn't theirs to forget)
            Suggestion(cased, Suggestion.Kind.PREDICTION, learned = word.lowercase(keyboard.locale) in predictedOwn)
        }
    }

    /** The text before [word] (at the cursor), for the sentence's start. */
    private fun textBefore(word: String): String? = target.before(WORD_CONTEXT)?.toString()?.removeSuffix(word)

    /** A learned word put in from the strip or by a correction: a use, so it stays and rises (review). */
    private fun used(word: String) {
        val words = userWords ?: return
        if (learning && words.isLearned(word, keyboard.tag)) words.use(word, keyboard.tag, clock())
    }

    /** The user's words and pairs are used here: not in a password or a field that asks for no learning, not before the first unlock, and they're read (SPEC §11). */
    private val personal: Boolean get() = userWords != null && this.field.privacy == Privacy.NONE && !locked && this.field.composes

    /** And new ones are learned: Learn new words on (SPEC §6.4: off, what's learned stays used). */
    private val learning: Boolean get() = personal && settings.learn

    /** A glide's own: the user's words used where only privacy says no (a password, a no-learning field, before the unlock), also where the field asks for no suggestions (owner, 8 Dec 2026: a street's name learned is as good as a dictionary's word in Maps). */
    private val glidePersonal: Boolean get() = userWords != null && this.field.privacy == Privacy.NONE && !locked && glidable

    /** And a glide's words and pairs are learned from. */
    private val glideLearning: Boolean get() = glidePersonal && settings.learn

    /** [word] as the user's words keep it, where it's learnable: not a dictionary's word; a capital only where it belongs to it (not one from the sentence's start: [before] is the text before the word). Capitals for every word (a name field) are the words' own (review). */
    private fun learnable(word: String, before: String?): String? {
        // At most a dictionary's longest word: a longer one can't be kept in a backup (review)
        if (!learning || word.isEmpty() || word.codePointCount(0, word.length) > BinaryDictionary.MAX_WORD_LENGTH) return null
        val suggester = suggesterFor(keyboard) ?: return null
        if (suggester.isWord(word, learned = false)) return null
        val sentenceStart = TextRules.capitalize(before, field.copy(capWords = false, capCharacters = false), true)
        val capitalOnly = word.first().isUpperCase() && word.drop(1).none { it.isUpperCase() }
        return if (sentenceStart && capitalOnly) word.lowercase(keyboard.locale) else word
    }

    /** The word typed before [current] is still there before it: its use counts (SPEC §6.4: kept, not deleted before the next word is finished). */
    private fun confirmUse(current: String) {
        val (pending, language) = pendingUse ?: return
        pendingUse = null
        val words = userWords ?: return
        // Where a field composes, the same as learning; where it doesn't, only a glide sets a pending use (owner, 8 Dec 2026)
        if (!glideLearning) return
        val before = target.before(WORD_CONTEXT)?.toString()?.removeSuffix(current) ?: return
        val kept = Regex("(^|[^\\p{L}\\p{N}'’])" + Regex.escape(pending) + "[^\\p{L}\\p{N}]+$", RegexOption.IGNORE_CASE).containsMatchIn(before)
        // In the language it was typed in (review)
        if (kept) words.use(pending, language, clock())
    }


    /** A long press on a slot (SPEC §6.5): a learned word's offer to forget it; a dictionary's word, nothing. */
    fun askRemove(slot: Suggestion) {
        // A slot is learned only where the user's words are used: the typing's, or a glide's in a field without suggestions
        if (!slot.learned || !glidePersonal) return
        val removal = if (slot.kind == Suggestion.Kind.PREDICTION) predictedAfter?.let { Removal.Pair(it, slot.word) } ?: return else Removal.Word(slot.word)
        feedback.longPress()
        removing = removal
    }

    /** The strip's Remove: the word forgotten in every language of this keyboard, the suggestions again. */
    fun confirmRemove() {
        val removal = removing ?: return
        removing = null
        val languages = listOfNotNull(keyboard.tag, keyboard.partner?.tag)
        when (removal) {
            is Removal.Word -> for (tag in languages) {
                userWords?.remove(removal.word, tag)
                // Its pairs go with it
                userPairs?.removeWord(removal.word, tag)
            }
            is Removal.Pair -> userPairs?.remove(removal.first, removal.second, languages)
        }
        // After a glide: the word forgotten leaves its offer (the one in the text stays there)
        val offer = glideOffer
        val inText = offer?.middle?.word
        if (inText != null && removal is Removal.Word) {
            // Forgotten: not counted again by its use nor its pair (review)
            if (pendingUse?.first.equals(removal.word, ignoreCase = true)) pendingUse = null
            if (glidePair?.second.equals(removal.word, ignoreCase = true)) glidePair = null
            glideWords = glideWords.filter { it == inText || !it.equals(removal.word, ignoreCase = true) }
            glideOffer = offer(inText, glideWords)
            return
        }
        if (composing.isNotEmpty()) requestSuggestions() else updatePredictions()
    }

    fun cancelRemove() {
        removing = null
    }

    /** The word being typed left as typed (the cursor moved, another field, a command). */
    private fun finishWord() {
        if (composing.isNotEmpty()) target.finishComposing()
        composing = ""
        takenUp = false
        suggestions = Suggestions.NONE
    }

    /** What space puts in for [word]: the strip's correction when it's for this word, else asked now (the strip's may be on its way). Never in addresses and e-mails, nor with autocorrect off. */
    private fun correctionFor(word: String): String? {
        val options = suggestOptions() ?: return null
        if (!options.autocorrect) return null
        if (suggestions.typed == word) return suggestions.correction
        return try {
            suggesterFor(keyboard)?.suggest(word, previousWords(word), options, lastWordOf(textBefore(word)))?.correction
        } catch (e: RuntimeException) {
            // As the strip's own requests: no correction rather than a keyboard gone (review)
            null
        }
    }

    /** A glide's options: where it can type (a field asking for no suggestions too), the learned words where they're used. */
    private fun glideOptions(): SuggestOptions? = if (glidable) SuggestOptions(autocorrect = false, learned = glidePersonal) else null

    private fun suggestOptions(): SuggestOptions? =
        if (field.composes) SuggestOptions(autocorrect = settings.autocorrect && !field.url && !field.email, learned = personal) else null

    /** The undo offer taken: the correction and what followed it replaced by the typed word and the same; true when the text still ended so. */
    private fun revert(): Boolean {
        val offer = undo ?: return false
        undo = null
        val replaced = offer.corrected + offer.separator
        val before = target.before(replaced.length)?.toString()
        if (before != replaced) return false
        val textBefore = target.before(WORD_CONTEXT)?.toString()?.removeSuffix(replaced)
        // Two words: a retroactive correction of the one before ("let's go" back to "lets go")
        val retro = offer.original.contains(' ')
        // Its learnable form from the text before the correction (a capital from the sentence's start; review); none for two words
        val learnable = if (retro) null else learnable(offer.original, textBefore)
        target.batch {
            target.deleteBefore(replaced.length)
            target.commit(offer.original + offer.separator)
        }
        advance(offer.original.length - offer.corrected.length)
        if (!retro) rejected += offer.original.lowercase(keyboard.locale)
        learnable?.let { userWords?.learn(it, keyboard.tag, clock()) }
        // The pairs with the forms kept (owner, 7 Dec 2026: the corrected one was counted)
        val pairs = userPairs
        if (pairs != null && learning) {
            val context = lastWordOf(textBefore)
            if (retro) {
                val original = offer.original.split(Regex(" +"))
                val corrected = offer.corrected.split(Regex(" +"))
                // Both words as typed, as a one-word Undo leaves its word (review): not corrected again here, the second learned where it isn't the dictionary's
                rejected += original.first().lowercase(keyboard.locale)
                rejected += original.last().lowercase(keyboard.locale)
                learnable(original.last(), (textBefore ?: "") + original.first() + " ")?.let { userWords?.learn(it, keyboard.tag, clock()) }
                context?.let {
                    pairs.unrecord(it, corrected.first(), keyboard.tag)
                    pairs.record(it, original.first(), keyboard.tag, clock())
                }
                pairs.unrecord(corrected.first(), corrected.last(), keyboard.tag)
                pairs.record(original.first(), original.last(), keyboard.tag, clock())
            } else if (context != null) {
                pairs.unrecord(context, offer.corrected, keyboard.tag)
                pairs.record(context, offer.original, keyboard.tag, clock())
            }
            lastPair = null
        }
        updatePredictions()
        return true
    }

    /** Asks for the suggestions of the word being typed; a result for a word no longer typed is dropped. */
    private fun requestSuggestions() {
        val suggester = suggesterFor(keyboard)
        val options = suggestOptions()
        // Computed off the main thread whether or not the strip shows them (Show suggestions off): the correction at space comes from here (review)
        if (suggester == null || options == null || composing.isEmpty()) {
            suggestions = Suggestions.NONE
            return
        }
        val typed = composing
        val previous = previousWords(typed)
        val context = lastWordOf(textBefore(typed))
        // A failed request (nothing) clears the strip, so no earlier form's suggestions stay (review)
        schedule({ suggester.suggest(typed, previous, options, context) }) { result -> if (result.typed == composing || result == Suggestions.NONE) suggestions = result }
    }

    /** The sentence's words before [word] (SPEC §6.6): the text before the cursor, back to the sentence's end. */
    private fun previousWords(word: String): List<String> {
        val before = target.before(WORD_CONTEXT)?.toString()?.removeSuffix(word) ?: return emptyList()
        val sentence = before.substring(before.indexOfLast { it in SENTENCE_ENDS } + 1)
        return sentence.split(Regex("[^\\p{L}\\p{N}'’]+")).filter { it.isNotEmpty() }
    }

    /** The action key (SPEC §3.7): the field's action, or a new line. */
    private fun action() {
        edited()
        glided = null
        // Searching: the first result typed, as Enter in a search (owner, 7 Dec 2026); nothing without one
        if (emojiQuery != null) {
            emojiResults.firstOrNull()?.let { putEmoji(it.inTone(settings.emojiTone)) }
            return
        }
        lastSpace = null
        undo = null
        autoSpace = false
        // A word ended by Enter (a message sent, a line ended) is kept as typed: its use counts at once, no next word will show it (review)
        if (composing.isNotEmpty()) {
            confirmUse(composing)
            val before = textBefore(composing)
            learnable(composing, before)?.let { userWords?.use(it, keyboard.tag, clock()) }
            recordPair(composing, before)
            pendingUse = null
        }
        clearPredictions()
        finishWord()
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
        // An edit: a glide waiting goes, and so does the offer (review); not Copy nor Select, which change nothing (Select all's selection is reported as a move)
        if (command !in KEEP_GLIDE_COMMANDS) {
            edited()
            glided = null
        }
        lastSpace = null
        undo = null
        // Copy and Select keep a glide's space after it (review)
        if (command !in KEEP_GLIDE_COMMANDS) autoSpace = false
        finishWord()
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
            "paste" -> {
                // The clipboard pasted: its fresh copy isn't offered again (review)
                freshCopy = null
                target.menu(AndroidR.id.paste)
            }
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
                locale = keyboard.locale,
                extras = store.extras,
                fromKeypad = fromKeypad,
                emojiKey = settings.emojiKey && settings.languages.any { it.tag == LayoutStore.EMOJI },
                emojiSearch = emojiQuery != null,
                overKeypad = panel == PanelKind.CLIPBOARD && beforeClipboard == PanelKind.KEYPAD,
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
        // The predictions follow Shift, as the letters (review)
        if (predictions.isNotEmpty()) casePredictions()
    }

    /** Automatic capitals for the cursor's place (SPEC §3.3); the app is asked for its text only where the field wants capitals. */
    private fun updateCapitals() {
        capitalsStale = false
        // The search's query takes no automatic capitals: the field's text before the cursor isn't what's typed
        // With a space owed after a glided word's punctuation, or the one a letter tapped after a glided word gets, as if it were there (owner, 8 Dec 2026: "działa. A"; review: a name field's next word); where the app gives no text, after a word
        val owes = pendingSpace || glided?.let { !it.endsWith(" ") && !field.url && !field.email } == true
        val text = target.before(CONTEXT)
        val before = when {
            text == null && owes -> if (pendingSpace && owedAfterSentence) "a. " else "a "
            owes -> "$text "
            else -> text
        }
        val capital = emojiQuery == null && TextRules.wantsCapitals(field, settings.autoCapitals) && TextRules.capitalize(before, field, settings.autoCapitals)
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
            glide = glides,
        )
    }

    /** Half the letters' pitch as placed (SPEC §8.5; one-handed and split pitches too): a press that moves this far follows the finger to the next key. */
    private fun slideThreshold(): Float {
        val cell = geometry?.keys?.filter { it.key.kind == KeyKind.CHAR }?.minOfOrNull { it.touch.width } ?: return 0f
        return cell / 2
    }

    init {
        constructed = true
        machine.config = touchConfig()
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

        /** How late the app's report of the keyboard's own edit may come (a frame or two, longer in a busy app). */
        private const val LATE_REPORT_MS = 1000L

        /** Edits waiting for their report, at most (fast typing in a slow app). */
        private const val MAX_EXPECTED = 32

        /** Words predicted at most, the strip's three slots. */
        private const val PREDICTIONS = 3

        /** Punctuation that goes before a picked suggestion's space (SPEC §6.2). */
        private val SWAPPED_PUNCTUATION = setOf(".", ",", "!", "?", ";", ":", ")", "]", "}", "…", "”", "»", "«")

        /** Closing brackets and quotes. */
        private val CLOSING_MARKS = setOf(")", "]", "}", "”", "\"", "»", "«")

        /** Marks ending a sentence: the next word's capital. */
        private val SENTENCE_MARKS = setOf(".", "!", "?", "…")

        /** How far back a straight quote's pair is looked for. */
        private const val QUOTE_CONTEXT = 2000

        /** Marks standing apart after a glided word: a space before them, the next word's space owed (review: "She –i", "She& go"). */
        private val STANDS_APART = setOf("–", "—", "−", "&")

        /** Punctuation that ends a glided word and owes the next word a space: the sentence's and the clause's marks, closing brackets and quotes, the ellipsis. */
        private val OWING_PUNCTUATION = setOf(".", ",", "!", "?", ";", ":", "…", ")", "]", "}", "”", "\"", "»", "«")

        /** Where a sentence ends, for its words (SPEC §6.6). */
        private const val SENTENCE_ENDS = ".!?…\n"

        /** Characters read each side for the trackpad's steps. */
        private const val MOVE_CONTEXT = 64
    }
}

/** The skin tones' popup (SPEC §12.2): the choices, its place in the keys area, the one under the finger (-1: none, a cancel). */
data class EmojiTones(val choices: List<String>, val area: Box, val selected: Int)

/** A text copied at [time] (the wall clock: the touches' uptime stops in deep sleep, so a copy stayed for hours; review), offered for a minute (SPEC §7.3). */
data class FreshCopy(val text: String, val sensitive: Boolean, val time: Long)

/** A point of the glide's trail: where, when (the touches' clock). */
data class TrailPoint(val x: Float, val y: Float, val time: Long)

/** No space between these and a glide's word: opening brackets and marks, and what joins what follows. */
private const val GLIDE_JOINS = "([{„‚¿¡/@#_"

/** Typed right after a glided word, these get a space before them: the dashes stand between spaces, the minus sign too (held on the hyphen beside them; owner's test, 8 Dec 2026: "pauzy− jest"); opening brackets and quotes begin something new (owner, 8 Dec 2026: "hello(world"); the guillemets by language ([opensAfterGlide]). */
private val SPACED_AFTER_GLIDE = setOf("–", "—", "−", "&", "(", "[", "{", "„")

/** The editing panel's commands that change neither the text nor the cursor's place. */
private val KEEP_GLIDE_COMMANDS = setOf("copy", "select", "select_all")

/** Quotes, opening or closing by what's before them (« and » open in one language and close in another; review: German »Hallo«). */
private const val QUOTES = "\"'“”‘’«»‹›"

/** SPEC §8.3: the live guess asked at most every 50 ms, shown only within 150 ms of the asking. */
private const val GUESS_EVERY_MS = 50L
private const val GUESS_STALE_MS = 150L

/** SPEC §8.2: the trail covers the last 250 ms of the path. */
const val TRAIL_MS = 250L

/** The time between two of a glide's first points, before it was a glide. */
private const val GLIDE_START_STEP_MS = 15L

/** SPEC §7.3: a copy is fresh for 60 s. */
const val FRESH_COPY_MS = 60_000L

/** A terminal (raw field) gets a pasted text this long key by key; a longer one as text (review). */
private const val RAW_PASTE_KEYS = 200
