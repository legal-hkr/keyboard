package sh.hnet.keyboard.layout

import java.util.Locale
import sh.hnet.keyboard.input.Field
import sh.hnet.keyboard.input.Keypad

/** How a key is drawn (SPEC §3.2): the group decides its container and shape. */
enum class KeyStyle { LETTER, FUNCTION, SPACE, ACTION, EMPTY }

/** A label's size (SPEC §3.2, §3.8, §5): letters 24 dp, the number row 20, keypad digits 28, words such as `?123` 14. */
enum class LabelSize { LETTER, NUMBER_ROW, KEYPAD, WORD }

/** One choice in a long-press popup: what it types, and what it shows where that differs (a translated word, "@wait"). */
data class PopupCell(val text: String, val label: String = text)

/** A long-press popup's choices: [rows] from the key outwards (row 0 sits on the key), each row from the key toward the keyboard's center; the first cell of row 0 is preselected (SPEC §3.4). */
data class Popup(val rows: List<List<PopupCell>>, val vertical: Boolean = false) {
    val isEmpty: Boolean get() = rows.all { it.isEmpty() }

    companion object {
        /** At most this many choices in a row; more wrap to a row above (SPEC §3.4). */
        const val ROW_MAX = 7

        fun of(choices: List<String>): Popup = Popup(choices.map { PopupCell(it) }.chunked(ROW_MAX))
    }
}

/**
 * A key ready to draw and press: its kind, what it types, its label and corner hint (the long press's first choice, SPEC §3.4; with the hints off, the top row's digit while the number row is off: owner, 6 Dec 2026), its popup and its width in pitches. [id] is the key's place in its panel, stable while the panel is.
 */
data class Key(
    val id: Int,
    val kind: KeyKind,
    val text: String = "",
    val label: String = text,
    val hint: String? = null,
    val popup: Popup = Popup(emptyList()),
    val sub: String? = null,
    val width: Float = 1f,
    val style: KeyStyle = KeyStyle.LETTER,
    val labelSize: LabelSize = LabelSize.LETTER,
    /** A letter whose case follows Shift: the keyboard sets its case when it types it, not when it was pressed ([Casing.apply]; review: rolling "th" at a sentence's start typed "THe"). */
    val cased: Boolean = false,
    /** `?123` on the letters: sliding off it types a symbol and comes back (SPEC §9.3); not the symbols' own `?123`, nor the letters' one that leads back to a keypad (review). */
    val slides: Boolean = false,
    /** Held, the key repeats (Delete, SPEC §3.10; the editing panel's moves, §14). */
    val repeats: Boolean = false,
)

/**
 * Upper and lower case for keys (SPEC §3.3). A letter whose capital isn't one letter keeps its form (ß, whose capital Java writes as "SS"; review), so a key never types two letters.
 */
object Casing {
    fun apply(text: String, upper: Boolean, locale: Locale): String {
        val cased = if (upper) text.uppercase(locale) else text.lowercase(locale)
        return if (cased.length == text.length) cased else text
    }

    /** Whether Shift changes [text] at all. */
    fun hasCase(text: String, locale: Locale): Boolean = apply(text, true, locale) != apply(text, false, locale)
}

/** A row of keys; a [stretch] row fills the block's width with its own pitch (the bottom row, keypads), the others share the letters' pitch. [height] is a share of the row pitch (the number row's 0.8). [start] places the row at that many pitches from the block's start instead of centering it (a split half keeps its rows' stagger). */
data class PanelRow(val keys: List<Key>, val stretch: Boolean = false, val height: Float = 1f, val start: Float? = null, val splitAt: Int? = null)

/** Which keys area is shown (SPEC §2.2). */
enum class PanelKind { LETTERS, SYMBOLS, SYMBOLS_MORE, KEYPAD, EDITING, EMOJI, CLIPBOARD }

/**
 * What the keys area shows right now, everything the builder needs: the layout, the field, Shift, the settings that change keys (SPEC §3.4, §3.6, §3.8).
 */
data class PanelInput(
    val kind: PanelKind,
    val layout: LayoutSpec,
    /** The phone's language's layout when [layout]'s language is typed together with it (SPEC §3.11): its long-press letters come first, then the layout's own (owner, 4 Dec 2026: English alone has only its own). */
    val partner: LayoutSpec? = null,
    val field: Field,
    val upper: Boolean,
    val numberRow: Boolean,
    val hints: Boolean,
    val locale: Locale,
    /** The keypads and symbol pages, by name ("symbols", "number", …). */
    val extras: Map<String, LayoutSpec>,
    /** The letters were opened from a keypad's `ABC`: their `?123` leads back to it (SPEC §5). */
    val fromKeypad: Boolean = false,
    /** The emoji key in the comma's place on the letters (owner, 7 Dec 2026). */
    val emojiKey: Boolean = false,
    /** The letters typing into the emoji search (SPEC §12.3): `?123`'s place leads back to the emoji, the comma stays a comma. */
    val emojiSearch: Boolean = false,
    /** The clipboard panel opened over the field's keypad: as tall as the keypad, not the letters (review). */
    val overKeypad: Boolean = false,
)

/**
 * Builds the keys area's rows (SPEC §3–§5): the letters from the layout with the number row, Shift and hints applied, the symbols' pages, the field's keypad, and the bottom row that every panel but a keypad shares (§3.6). Pure.
 */
object Panels {
    /** The period's popup when a layout doesn't give its own (SPEC §3.6, after AOSP's). */
    val DEFAULT_PERIOD = PeriodPopup(near = listOf(",", "?", "!", "-", ":", ";", "'", "\""), far = listOf("/", ")", "(", "@", "&", "%", "#", "+"))

    /** The domains row over the period in URL and e-mail fields (SPEC §3.6). */
    val DOMAINS = listOf(".pl", ".com", ".eu", ".org", ".net")

    private val DIGITS = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")

    fun build(input: PanelInput): List<PanelRow> {
        var id = 0
        val next = { id++ }
        return when (input.kind) {
            PanelKind.LETTERS -> letters(input, next)
            PanelKind.SYMBOLS -> symbolPage(input, input.extras["symbols"], next)
            PanelKind.SYMBOLS_MORE -> symbolPage(input, input.extras["symbols_more"], next)
            PanelKind.KEYPAD -> keypad(input, next)
            PanelKind.EDITING -> editing(input, next)
            PanelKind.EMOJI -> emoji(input, next)
            PanelKind.CLIPBOARD -> clipboard(input, next)
        }
    }

    /** The keypad layout's name for a field (SPEC §5). */
    fun keypadName(keypad: Keypad): String? = when (keypad) {
        Keypad.LETTERS -> null
        Keypad.NUMBER -> "number"
        Keypad.PHONE -> "phone"
        Keypad.DATETIME -> "datetime"
        Keypad.PIN -> "pin"
    }

    private fun letters(input: PanelInput, next: () -> Int): List<PanelRow> {
        val partnerPopups = input.partner?.rows?.flatten()?.filter { it.kind == KeyKind.CHAR && it.popup.isNotEmpty() }?.associate { it.text to it.popup }.orEmpty()
        val alphabet = input.layout.letters + input.partner?.letters.orEmpty()
        // A letter with a key of its own isn't offered on another's long press too (review: German ü on u from Polish)
        val keyed = input.layout.rows.flatten().filter { it.kind == KeyKind.CHAR }.map { it.text }.toSet()
        val rows = mutableListOf<PanelRow>()
        if (input.numberRow) {
            // As wide as the letters: ten digits over a layout of eleven pitches (German) are each a little wider (review)
            val widest = input.layout.rows.maxOfOrNull { row -> row.sumOf { it.width.toDouble() } }?.toFloat() ?: DIGITS.size.toFloat()
            val width = maxOf(1f, widest / DIGITS.size)
            rows += PanelRow(DIGITS.map { Key(next(), KeyKind.CHAR, it, labelSize = LabelSize.NUMBER_ROW, width = width) }, height = NUMBER_ROW_HEIGHT)
        }
        input.layout.rows.forEachIndexed { index, row ->
            // The digits on the top row's long press while there is no number row (SPEC §3.4)
            val digits = index == 0 && !input.numberRow && input.layout.numberHints
            var column = 0
            rows += PanelRow(row.map { spec ->
                val digit = if (digits && spec.kind == KeyKind.CHAR) DIGITS.getOrNull(column++) else null
                val own = merged(spec.popup, partnerPopups[spec.text].orEmpty(), alphabet).filter { it !in keyed }
                // The layout says where the digit stands among the letters ("{digit}" after ę and ó in Polish); elsewhere it comes first
                val choices = when {
                    digit == null -> own - DIGIT_PLACE
                    DIGIT_PLACE in own -> own.map { if (it == DIGIT_PLACE) digit else it }
                    else -> listOf(digit) + own
                }
                // With the long-press characters off the digit still shows in the corner: the digits stay findable without the number row (owner, 6 Dec 2026); with them on, the first choice as everywhere (ę, ó)
                charOrFunction(input, spec, next(), choices, hint = digit?.takeIf { !input.hints })
            }, splitAt = input.layout.split?.getOrNull(index))
        }
        rows += bottomRow(input, next, home = if (input.emojiSearch) KeyKind.EMOJI else KeyKind.SYMBOLS)
        return rows
    }

    /**
     * A letter's long-press list with the paired language's (SPEC §3.4): the languages' own letters first (ę before é, whichever language leads; review, 6 Dec 2026), then the digit's place where a layout marks it, then the rest, the keyboard's own before the partner's. Without a partner the layout's own order.
     */
    private fun merged(own: List<String>, partner: List<String>, alphabet: Set<String>): List<String> {
        if (partner.isEmpty()) return own
        val all = (own + partner).distinct()
        return all.filter { it in alphabet } + all.filter { it == DIGIT_PLACE } + all.filter { it !in alphabet && it != DIGIT_PLACE }
    }

    private fun symbolPage(input: PanelInput, page: LayoutSpec?, next: () -> Int): List<PanelRow> {
        val rows = page?.rows.orEmpty().map { row -> PanelRow(row.map { charOrFunction(input, it, next(), it.popup) }) }
        return rows + bottomRow(input, next, home = KeyKind.LETTERS)
    }

    private fun keypad(input: PanelInput, next: () -> Int): List<PanelRow> {
        val page = keypadName(input.field.keypad)?.let { input.extras[it] } ?: return emptyList()
        return page.rows.map { row ->
            PanelRow(row.map { spec ->
                val shown = input.field.allows(spec.condition)
                when {
                    !shown -> Key(next(), KeyKind.EMPTY, width = spec.width, style = KeyStyle.EMPTY)
                    spec.kind == KeyKind.CHAR -> Key(
                        next(), KeyKind.CHAR, spec.text, spec.label, popup = Popup.of(spec.popup), sub = spec.sub, width = spec.width,
                        style = if (spec.function) KeyStyle.FUNCTION else KeyStyle.LETTER,
                        labelSize = if (spec.label.length == 1 && spec.label[0].isDigit()) LabelSize.KEYPAD else labelSize(spec.label),
                    )
                    else -> function(input, spec, next())
                }
            }, stretch = true)
        }
    }

    /** The editing panel (SPEC §14): a grid of commands, `ABC` and Delete; the moves repeat when held. */
    private fun editing(input: PanelInput, next: () -> Int): List<PanelRow> {
        val page = input.extras["editing"] ?: return emptyList()
        return page.rows.map { row ->
            PanelRow(row.map { spec ->
                if (spec.kind == KeyKind.EDIT) {
                    Key(next(), KeyKind.EDIT, spec.text, width = spec.width, style = KeyStyle.FUNCTION, labelSize = LabelSize.WORD, repeats = spec.text in MOVES)
                } else {
                    function(input, spec, next())
                }
            }, stretch = true)
        }
    }

    /**
     * The emoji panel (SPEC §12.1): an empty slot as tall as the letters' rows above their bottom one, where the grid is drawn, then `ABC`, an empty slot for the categories' bar and Delete. The keyboard keeps its height (the letters' rows, with the number row when it's on).
     */
    private fun emoji(input: PanelInput, next: () -> Int): List<PanelRow> {
        // The letters' own rows (their bottom row is the one built here)
        val above = input.layout.rows.size.coerceAtLeast(1) + if (input.numberRow) NUMBER_ROW_HEIGHT else 0f
        return listOf(
            PanelRow(listOf(Key(next(), KeyKind.EMPTY, width = 10f, style = KeyStyle.EMPTY)), stretch = true, height = above),
            PanelRow(
                listOf(
                    Key(next(), KeyKind.LETTERS, label = "ABC", width = 1.5f, style = KeyStyle.FUNCTION, labelSize = LabelSize.WORD),
                    Key(next(), KeyKind.EMPTY, width = 7f, style = KeyStyle.EMPTY),
                    Key(next(), KeyKind.DELETE, width = 1.5f, style = KeyStyle.FUNCTION, repeats = true),
                ),
                stretch = true,
            ),
        )
    }

    /**
     * The clipboard panel (SPEC §13.1): an empty slot as tall as the letters' rows above their bottom one, where the clips are drawn, then `ABC` and an empty slot for Clear all. The keyboard keeps its height.
     */
    private fun clipboard(input: PanelInput, next: () -> Int): List<PanelRow> {
        // Over a keypad the keyboard keeps the keypad's height (review: it grew by the number row)
        val keypad = keypadName(input.field.keypad)?.let { input.extras[it] }?.takeIf { input.overKeypad }
        val above = keypad?.let { (it.rows.size - 1).coerceAtLeast(1).toFloat() } ?: (input.layout.rows.size.coerceAtLeast(1) + if (input.numberRow) NUMBER_ROW_HEIGHT else 0f)
        return listOf(
            PanelRow(listOf(Key(next(), KeyKind.EMPTY, width = 10f, style = KeyStyle.EMPTY)), stretch = true, height = above),
            PanelRow(
                listOf(
                    Key(next(), KeyKind.LETTERS, label = "ABC", width = 1.5f, style = KeyStyle.FUNCTION, labelSize = LabelSize.WORD),
                    Key(next(), KeyKind.EMPTY, width = 8.5f, style = KeyStyle.EMPTY),
                ),
                stretch = true,
            ),
        )
    }

    /** The editing panel's commands that move the cursor, repeated when held (SPEC §14). */
    val MOVES = setOf("left", "right", "up", "down", "line_start", "line_end", "text_start", "text_end")

    /** The editing panel's commands that need selected text (SPEC §14). */
    val NEEDS_SELECTION = setOf("copy", "cut")

    /** A character key, or the function [spec] names. Its corner shows [hint] where given, else its long press's first choice while the hints are on. */
    private fun charOrFunction(input: PanelInput, spec: KeySpec, id: Int, choices: List<String>, hint: String? = null): Key {
        if (spec.kind != KeyKind.CHAR) return function(input, spec, id)
        val letters = input.kind == PanelKind.LETTERS
        val case = { text: String -> if (letters && input.upper) Casing.apply(text, true, input.locale) else text }
        val label = case(spec.label)
        val popup = choices.map(case)
        return Key(
            id, KeyKind.CHAR, case(spec.text), label,
            hint = hint ?: popup.firstOrNull()?.takeIf { input.hints },
            popup = Popup.of(popup),
            width = spec.width,
            style = if (spec.function) KeyStyle.FUNCTION else KeyStyle.LETTER,
            labelSize = labelSize(label),
            cased = letters && Casing.hasCase(spec.text, input.locale),
        )
    }

    private fun function(input: PanelInput, spec: KeySpec, id: Int): Key = when (spec.kind) {
        KeyKind.EMPTY -> Key(id, KeyKind.EMPTY, width = spec.width, style = KeyStyle.EMPTY)
        KeyKind.DELETE -> Key(id, KeyKind.DELETE, width = spec.width, style = KeyStyle.FUNCTION, repeats = true)
        KeyKind.ACTION -> actionKey(input.field, id, spec.width)
        // A keypad's space may carry a long press of its own (the phone keypad's "-", SPEC §5); the letters' space bar holds for the trackpad
        KeyKind.SPACE -> Key(id, KeyKind.SPACE, " ", popup = Popup.of(spec.popup), width = spec.width, style = KeyStyle.SPACE)
        // Pause and Wait: the phone keypad's (SPEC §5), typed as Android dials them
        KeyKind.PAUSE -> Key(id, KeyKind.PAUSE, PAUSE, spec.label, popup = Popup(listOf(listOf(PopupCell(WAIT, spec.popup.firstOrNull() ?: WAIT)))), width = spec.width, style = KeyStyle.FUNCTION, labelSize = LabelSize.WORD)
        else -> Key(id, spec.kind, spec.text, spec.label, width = spec.width, style = KeyStyle.FUNCTION, labelSize = labelSize(spec.label))
    }

    private fun actionKey(field: Field, id: Int, width: Float): Key {
        // Send in a multi-line field: a new line on hold (SPEC §3.7)
        val popup = if (field.newLineOnHold) Popup(listOf(listOf(PopupCell("\n", "")))) else Popup(emptyList())
        return Key(id, KeyKind.ACTION, width = width, popup = popup, style = KeyStyle.ACTION)
    }

    /**
     * The bottom row (SPEC §3.6): the home key (`?123` on letters, `ABC` elsewhere), the comma, `/` or `@` in URL and e-mail fields, the space bar, the period (the comma on hold) and the action key.
     */
    private fun bottomRow(input: PanelInput, next: () -> Int, home: KeyKind): PanelRow {
        val field = input.field
        val keys = mutableListOf<Key>()
        keys += Key(next(), home, label = if (home == KeyKind.SYMBOLS) "?123" else if (home == KeyKind.EMOJI) "" else "ABC", width = 1.5f, style = KeyStyle.FUNCTION, labelSize = LabelSize.WORD, slides = home == KeyKind.SYMBOLS && !input.fromKeypad)
        var space = 5f
        // The comma where the language key was: the languages are switched by Android's own button (owner, 7 Dec 2026, as the system cycles them: a tap the one before, again the rest, a long press the list); on the letters the emoji key takes this place while it's on (owner, 7 Dec 2026), the symbols keep the comma
        keys += if (home == KeyKind.SYMBOLS && input.emojiKey && !input.emojiSearch) Key(next(), KeyKind.EMOJI, width = 1f, style = KeyStyle.FUNCTION) else Key(next(), KeyKind.CHAR, ",", width = 1f)
        val extra = when {
            // The search's query takes none of the field's (review)
            input.emojiSearch -> null
            field.url -> "/"
            field.email -> "@"
            else -> null
        }
        if (extra != null) {
            keys += Key(next(), KeyKind.CHAR, extra, width = 1f)
            space -= 1f
        }
        keys += Key(next(), KeyKind.SPACE, " ", width = space, style = KeyStyle.SPACE)
        val period = input.layout.period.takeIf { it.near.isNotEmpty() } ?: DEFAULT_PERIOD
        val rows = buildList {
            add(period.near.map { PopupCell(it) })
            if (period.far.isNotEmpty()) add(period.far.map { PopupCell(it) })
            if (extra != null) add(DOMAINS.map { PopupCell(it) })
        }
        keys += Key(next(), KeyKind.CHAR, ".", hint = period.near.firstOrNull()?.takeIf { input.hints }, popup = Popup(rows), width = 1f)
        // Searching emoji: the plain Enter, typing the first result (owner, 7 Dec 2026), no new line on hold (review)
        keys += if (input.emojiSearch) Key(next(), KeyKind.ACTION, width = 1.5f, style = KeyStyle.ACTION) else actionKey(field, next(), 1.5f)
        return PanelRow(keys, stretch = true)
    }

    private fun labelSize(label: String): LabelSize = if (label.codePointCount(0, label.length) > 1) LabelSize.WORD else LabelSize.LETTER

    /** The number row's height as a share of the pitch (SPEC §3.8). */
    const val NUMBER_ROW_HEIGHT = 0.8f

    /** In a layout's long-press list, where the top row's digit goes while there is no number row (SPEC §3.4: "ę" before "3"); without it the digit comes first. */
    const val DIGIT_PLACE = "{digit}"

    /** A label naming a string of the app ("@pause"): translated where the key is drawn. */
    const val LABEL_REF = '@'

    /** How Android's dialer reads a pause and a wait in a number (PhoneNumberUtils). */
    const val PAUSE = ","
    const val WAIT = ";"
}
