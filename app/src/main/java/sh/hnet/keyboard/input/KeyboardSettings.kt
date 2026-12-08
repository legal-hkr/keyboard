package sh.hnet.keyboard.input

import sh.hnet.keyboard.clipboard.ClipKeep
import sh.hnet.keyboard.emoji.SkinTone
import sh.hnet.keyboard.layout.LanguageChoice
import sh.hnet.keyboard.layout.LayoutStore

/** Vibration on key press (SPEC §16.2): none, Android's keyboard vibration, or the keyboard's own light or strong click. */
enum class Vibration { OFF, SYSTEM, LIGHT, STRONG }

/**
 * The keys' row pitch in dp (SPEC §2.4). Three since v0.2.0 (owner, 7 Dec 2026: v0.1.0's Tall, 58, was the right size, the two lowest not needed): Short 54, Medium 58, Tall 62. Stored as [KeyHeight] names under new keys; [legacy] reads v0.1.0's five, whose names meant other heights.
 */
enum class KeyHeight(val pitch: Int) {
    SHORT(54),
    MEDIUM(58),
    TALL(62);

    companion object {
        /** v0.1.0's stored or backed-up height (Extra short 46, Short 50, Medium 54, Tall 58, Extra tall 62): the nearest of the three. */
        fun legacy(name: String): KeyHeight? = when (name) {
            "EXTRA_SHORT", "SHORT", "MEDIUM" -> SHORT
            "TALL" -> MEDIUM
            "EXTRA_TALL" -> TALL
            else -> null
        }
    }

    /** This height under v0.1.0's name, written to a backup beside the new one, so v0.1.0 restores it too (review). */
    val legacyName: String
        get() = when (this) {
            SHORT -> "MEDIUM"
            MEDIUM -> "TALL"
            TALL -> "EXTRA_TALL"
        }
}

/**
 * The settings that change how the keys behave (SPEC §16.2), with their defaults; stored by [sh.hnet.keyboard.Preferences].
 */
data class KeyboardSettings(
    val autoCapitals: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    /** Space puts in the marked suggestion when the keyboard is confident (SPEC §6.3). */
    val autocorrect: Boolean = true,
    /** The strip's suggestions; off, its tools (autocorrect goes on where it's on). */
    val suggestions: Boolean = true,
    /** The words predicted after the last one, from the user's pairs (2d-2). */
    val nextWord: Boolean = true,
    /** New words and pairs are learned; off, nothing new is, what's learned stays used (SPEC §6.4). */
    val learn: Boolean = true,
    /** Each app opens in the language last chosen there through Android's switch (SPEC §3.11, owner: on; switched off, the remembered languages are forgotten). */
    val rememberPerApp: Boolean = true,
    /** The emoji key in the comma's place on the letters while Emoji is on the list (owner, 7 Dec 2026: on; its switch is on Emoji's page). */
    val emojiKey: Boolean = true,
    /** The skin tone of every emoji that has tones (owner, 7 Dec 2026: one for all; SPEC §12.2 had one per emoji), chosen by a long press in the emoji panel. */
    val emojiTone: SkinTone = SkinTone.NONE,
    /** Glide typing (SPEC §8.1: on). */
    val glide: Boolean = true,
    /** The glide's trail over the keys (SPEC §8.2: on). */
    val glideTrail: Boolean = true,
    /** The clipboard history (SPEC §13.2: on); off, nothing new is kept and the panel says so (Settings' Clear history removes what was). */
    val clipboardHistory: Boolean = true,
    /** How long a recent clip is kept (SPEC §13.2: 1 hour). */
    val clipboardKeep: ClipKeep = ClipKeep.HOUR_1,
    /** The long press's first choice drawn in each key's corner (SPEC §3.4); off, the top row still shows its digits while the number row is off. Off by default, as the number row (owner, 6 Dec 2026). */
    val hints: Boolean = false,
    val keyPreview: Boolean = true,
    val numberRow: Boolean = false,
    /** SPEC §3.4: 300 ms, 200 to 600 in steps of 100. */
    val longPressMs: Long = LONG_PRESS_DEFAULT,
    val vibration: Vibration = Vibration.SYSTEM,
    /** A click on key press, at the system's volume (SPEC §16.2). */
    val sound: Boolean = false,
    val height: KeyHeight = KeyHeight.MEDIUM,
    /** The letters split in two halves on a large screen (SPEC §10.2). */
    val split: Boolean = true,
    /** The user's languages in their order (SPEC §3.11), and Emoji (owner, 7 Dec 2026): Polski, English and Emoji by default. */
    val languages: List<LanguageChoice> = listOf(LanguageChoice("pl"), LanguageChoice("en"), LanguageChoice(LayoutStore.EMOJI)),
) {
    /** The strip's suggestions shown: Show suggestions, always while Glide typing is on (owner, 8 Dec 2026: a glide's guess and alternatives are its only way to another word). */
    val showsSuggestions: Boolean get() = suggestions || glide
}

/** The long-press delay's range and step (SPEC §3.4). */
const val LONG_PRESS_DEFAULT = 300L
const val LONG_PRESS_MIN = 200L
const val LONG_PRESS_MAX = 600L
const val LONG_PRESS_STEP = 100L
