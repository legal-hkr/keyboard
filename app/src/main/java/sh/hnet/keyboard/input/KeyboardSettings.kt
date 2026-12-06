package sh.hnet.keyboard.input

import sh.hnet.keyboard.layout.LanguageChoice

/** Vibration on key press (SPEC §16.2): none, Android's keyboard vibration, or the keyboard's own light or strong click. */
enum class Vibration { OFF, SYSTEM, LIGHT, STRONG }

/** The keyboard's height (SPEC §2.4): five steps, each a row pitch in dp. */
enum class KeyHeight(val pitch: Int) { EXTRA_SHORT(46), SHORT(50), MEDIUM(54), TALL(58), EXTRA_TALL(62) }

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
    /** Each app opens in the language last chosen there with the language key (SPEC §3.11, owner: on; switched off, the remembered languages are forgotten). */
    val rememberPerApp: Boolean = true,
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
    /** The user's languages in the language key's order (SPEC §3.11): Polski and English by default. */
    val languages: List<LanguageChoice> = listOf(LanguageChoice("pl"), LanguageChoice("en")),
)

/** The long-press delay's range and step (SPEC §3.4). */
const val LONG_PRESS_DEFAULT = 300L
const val LONG_PRESS_MIN = 200L
const val LONG_PRESS_MAX = 600L
const val LONG_PRESS_STEP = 100L
