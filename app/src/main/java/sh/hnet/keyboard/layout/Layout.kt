package sh.hnet.keyboard.layout

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * What a key does (SPEC §3.12: layouts are data; the code knows only these kinds, never a layout). [CHAR] types its text; the others are the keyboard's own functions.
 */
enum class KeyKind {
    CHAR,
    SHIFT,
    DELETE,
    SPACE,
    ACTION,

    /** `?123`: the symbols' first page (or, from letters opened in a number field, back to its keypad). */
    SYMBOLS,

    /** `=\<`: the symbols' second page. */
    SYMBOLS_MORE,

    /** `ABC`: back to the letters. */
    LETTERS,

    /** Phone keypad: a pause (`,`), its long press a wait (`;`). */
    PAUSE,

    /** A slot left empty (a number keypad's sign or decimal key the field doesn't take). */
    EMPTY,

    /** The editing panel's commands (SPEC §14), named by the key's text: the arrows, line and text start and end, select, select all, copy, cut, paste. */
    EDIT,

    /** The emoji panel (SPEC §12), in the comma's place while its key is on (owner, 7 Dec 2026). */
    EMOJI,
}

/**
 * One key as a layout file gives it. [text] is what a [KeyKind.CHAR] key types; [label] what it shows when that differs (`zł`); [popup] the long-press choices, the first one the default (SPEC §3.4); [sub] the phone keypad's letters under a digit (empty: a blank line, so a digit without letters stands level with the others); [width] in pitches.
 */
data class KeySpec(
    val kind: KeyKind,
    val text: String = "",
    val label: String = text,
    val popup: List<String> = emptyList(),
    val sub: String? = null,
    val width: Float = 1f,
    /** A condition on the field for keypads' optional keys ("signed", "decimal", "text"): false leaves the slot empty. */
    val condition: String? = null,
    /** A character key drawn in the function keys' style (a keypad's operators). */
    val function: Boolean = false,
)

/** The period's popup (SPEC §3.6): the near and the far row, each listed from the key outwards. */
@Serializable
data class PeriodPopup(val near: List<String> = emptyList(), val far: List<String> = emptyList())

/**
 * A layout file (`assets/layouts/<id>.json`, SPEC §3.12): the rows of the letters (the bottom row is the keyboard's own, §3.6), the long-press lists, the period's popup and the text direction. [numberHints] puts the digits on the top row's long press while the number row is off (§3.4). [letters] are the language's own letters beyond the basic Latin ones (Polish: ą ć ę ł ń ó ś ź ż): in a long-press list merged with another language's they come first, whichever language leads (review, 6 Dec 2026).
 */
data class LayoutSpec(
    val id: String,
    /** The layout's name as people know it ("QWERTZ"); a translated description, where one exists, comes from the app's strings by [id]. */
    val name: String,
    val rows: List<List<KeySpec>>,
    val numberHints: Boolean = true,
    val letters: Set<String> = emptySet(),
    val period: PeriodPopup = PeriodPopup(),
    /** The layout's text direction ("direction": "rtl"): read now, followed with the right-to-left layouts of a later stage (CLAUDE.md, stage 1d). */
    val rtl: Boolean = false,
    /** Keys in the split keyboard's left half, row by row, where the middle alone doesn't say (German's eleven pitches: T | Z, G | H, V | B, as on German split keyboards); null: by the middle. */
    val split: List<Int>? = null,
)

/** The languages shipped and the layouts each can take, the first one its default (`assets/layouts/languages.json`). */
@Serializable
data class LanguageIndex(val languages: List<LanguageLayouts>)

@Serializable
data class LanguageLayouts(
    /** BCP 47 language ("pl"). */
    val tag: String,
    /** Its name where the language's own isn't enough, in its own language ("English (US)": its layout and dictionary are American; owner, 7 Dec 2026); else the language's name. */
    val name: String? = null,
    val layouts: List<String>,
    /** The dictionary shipped for it, a file in `assets/dictionaries` (SPEC §16.3); null where none ships. */
    val dictionary: String? = null,
    /** The Android subtype's id (method.xml), stable across versions: the system remembers enabled subtypes by it. */
    @SerialName("subtype") val subtypeId: Int,
)

/**
 * Reads layout files. A key is a string (a character key typing it) or an object: `t` the kind (lower case, default "char"), `c` the text, `l` the label, `p` the long-press list (`{digit}` marks where the top row's digit goes), `s` the phone letters, `w` the width, `if` a condition, `st` "function" for the function keys' style. Unknown kinds become empty slots, so a file from a later version doesn't break an older keyboard.
 */
object LayoutParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): LayoutSpec {
        val root = json.parseToJsonElement(text).jsonObject
        val rows = root.getValue("rows").jsonArray.map { row -> row.jsonArray.map(::key) }
        return LayoutSpec(
            id = root.string("id") ?: error("Layout without an id"),
            name = root.string("name") ?: "",
            rows = rows,
            numberHints = root["numberHints"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: true,
            letters = (root["letters"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty().toSet(),
            period = root["period"]?.let { json.decodeFromJsonElement(PeriodPopup.serializer(), it) } ?: PeriodPopup(),
            rtl = root.string("direction") == "rtl",
            split = (root["split"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull },
        )
    }

    fun parseIndex(text: String): LanguageIndex = json.decodeFromString(LanguageIndex.serializer(), text)

    private fun key(element: JsonElement): KeySpec = when (element) {
        is JsonPrimitive -> KeySpec(KeyKind.CHAR, element.content)
        is JsonObject -> {
            val kind = element.string("t")?.let { name -> KeyKind.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: KeyKind.EMPTY } ?: KeyKind.CHAR
            val text = element.string("c").orEmpty()
            KeySpec(
                kind = kind,
                text = text,
                label = element.string("l") ?: text,
                popup = (element["p"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
                sub = element.string("s"),
                width = element["w"]?.jsonPrimitive?.floatOrNull ?: 1f,
                condition = element.string("if"),
                function = element.string("st") == "function",
            )
        }
        else -> KeySpec(KeyKind.EMPTY)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
