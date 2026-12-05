package sh.hnet.keyboard.input

/**
 * The settings that change how the keys behave (SPEC §16.2's Typing and Keys parts), with their defaults; the app's Settings pages store them in a later stage, until then the keyboard runs on these.
 */
data class KeyboardSettings(
    val autoCapitals: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    /** The long press's first choice drawn in each key's corner (SPEC §3.4). */
    val hints: Boolean = true,
    val keyPreview: Boolean = true,
    val numberRow: Boolean = false,
    /** SPEC §3.4: 300 ms, 200 to 600 in steps of 100. */
    val longPressMs: Long = 300,
)
