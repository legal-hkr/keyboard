package sh.hnet.keyboard.input

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** The keys area a field asks for (SPEC §5). */
enum class Keypad { LETTERS, NUMBER, PHONE, DATETIME, PIN }

/** What the action key does and shows (SPEC §3.7). */
enum class Action { ENTER, GO, SEARCH, SEND, NEXT, PREVIOUS, DONE }

/** Why the keyboard isn't learning, shown on the space bar (SPEC §11). */
enum class Privacy { NONE, PASSWORD, NO_LEARNING, LOCKED }

/**
 * Everything the keyboard reads from a field's [EditorInfo] (SPEC §3.3, §3.6, §3.7, §5, §11), as plain values so the rules are tested without Android. Built by [Field.of].
 */
data class Field(
    val keypad: Keypad = Keypad.LETTERS,
    /** A text field: composing, automatic capitals and the double space apply. */
    val text: Boolean = true,
    /** `TYPE_NULL`: the app reads key events only (a terminal). */
    val raw: Boolean = false,
    val url: Boolean = false,
    val email: Boolean = false,
    val password: Boolean = false,
    /** A password the field shows as typed. */
    val visiblePassword: Boolean = false,
    val multiLine: Boolean = false,
    val noSuggestions: Boolean = false,
    val noLearning: Boolean = false,
    val signed: Boolean = false,
    val decimal: Boolean = false,
    /** A date and time field that also takes text (`TYPE_DATETIME_VARIATION_NORMAL`). */
    val dateTimeText: Boolean = false,
    val capCharacters: Boolean = false,
    val capWords: Boolean = false,
    val capSentences: Boolean = false,
    val action: Action = Action.ENTER,
    /** The editor action to perform for [action] (`EditorInfo.IME_ACTION_*`); none for Enter. */
    val editorAction: Int = EditorInfo.IME_ACTION_NONE,
    /** A multi-line field that still wants its action: a long press on the action key types a new line (SPEC §3.7). */
    val newLineOnHold: Boolean = false,
) {
    /** Why nothing is learned here, before the phone's lock state is known. */
    val privacy: Privacy get() = when {
        password -> Privacy.PASSWORD
        noLearning -> Privacy.NO_LEARNING
        else -> Privacy.NONE
    }

    /** The word being typed is shown as composing text (underlined): not where suggestions are refused or in passwords (SPEC §11). */
    val composes: Boolean get() = text && !raw && !password && !noSuggestions

    /** Whether a key of a keypad that has a [condition] is shown (SPEC §5). */
    fun allows(condition: String?): Boolean = when (condition) {
        null -> true
        "signed" -> signed
        "decimal" -> decimal
        "text" -> dateTimeText || keypad == Keypad.PHONE
        else -> false
    }

    companion object {
        /** The field the keyboard shows before any is known, and for an empty [EditorInfo]. */
        val DEFAULT = Field()

        fun of(inputType: Int, imeOptions: Int): Field {
            val cls = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            val flags = inputType and InputType.TYPE_MASK_FLAGS
            val multiLine = cls == InputType.TYPE_CLASS_TEXT && flags and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
            val noEnterAction = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
            val requested = imeOptions and EditorInfo.IME_MASK_ACTION
            val action = when {
                noEnterAction -> Action.ENTER
                else -> when (requested) {
                    EditorInfo.IME_ACTION_GO -> Action.GO
                    EditorInfo.IME_ACTION_SEARCH -> Action.SEARCH
                    EditorInfo.IME_ACTION_SEND -> Action.SEND
                    EditorInfo.IME_ACTION_NEXT -> Action.NEXT
                    EditorInfo.IME_ACTION_PREVIOUS -> Action.PREVIOUS
                    EditorInfo.IME_ACTION_DONE -> Action.DONE
                    else -> Action.ENTER
                }
            }
            val base = Field(
                action = action,
                editorAction = if (action == Action.ENTER) EditorInfo.IME_ACTION_NONE else requested,
                newLineOnHold = multiLine && action != Action.ENTER,
                multiLine = multiLine,
                noLearning = imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0,
            )
            return when (cls) {
                InputType.TYPE_CLASS_NUMBER -> {
                    val pin = variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    base.copy(
                        keypad = if (pin) Keypad.PIN else Keypad.NUMBER,
                        text = false,
                        password = pin,
                        signed = flags and InputType.TYPE_NUMBER_FLAG_SIGNED != 0,
                        decimal = flags and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0,
                    )
                }
                InputType.TYPE_CLASS_PHONE -> base.copy(keypad = Keypad.PHONE, text = false)
                InputType.TYPE_CLASS_DATETIME -> base.copy(keypad = Keypad.DATETIME, text = false, dateTimeText = variation == InputType.TYPE_DATETIME_VARIATION_NORMAL)
                InputType.TYPE_CLASS_TEXT -> {
                    val password = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    base.copy(
                        url = variation == InputType.TYPE_TEXT_VARIATION_URI,
                        email = variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                        password = password,
                        visiblePassword = variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                        noSuggestions = flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0,
                        capCharacters = flags and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0,
                        capWords = flags and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0,
                        capSentences = flags and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0,
                    )
                }
                // TYPE_NULL: letters, typed as key events
                else -> base.copy(raw = true, text = false)
            }
        }
    }
}
