package sh.hnet.keyboard.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.R
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.input.LONG_PRESS_MAX
import sh.hnet.keyboard.input.LONG_PRESS_MIN
import sh.hnet.keyboard.input.LONG_PRESS_STEP
import sh.hnet.keyboard.input.Vibration
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsPage
import sh.hnet.keyboard.ui.components.SettingsRadioRow
import sh.hnet.keyboard.ui.components.SettingsSliderRow
import sh.hnet.keyboard.ui.components.SettingsSwitchRow

/** The keys' settings as stored, and a way to change them; the keyboard follows each change at once. */
@Composable
private fun rememberKeyboardSettings(): Pair<KeyboardSettings, ((KeyboardSettings) -> KeyboardSettings) -> Unit> {
    val context = LocalContext.current
    val preferences = remember { Preferences(context) }
    val scope = rememberCoroutineScope()
    // The stored values in the first frame (a tiny file, read already by the keyboard in the same process): no switch flips from its default (review)
    val first = remember { runBlocking { preferences.settings.first() } }
    val settings by preferences.settings.collectAsStateWithLifecycle(first)
    return settings to { change -> scope.launch { preferences.updateSettings(change) } }
}

/**
 * Typing (SPEC §16.2): the corrections that exist before suggestions (automatic capitals, the double space's period; autocorrect and the Polish letters join with Stage 2) and the keys (number row, long-press characters on keys, key preview, long-press delay).
 */
@Composable
fun TypingScreen(onBack: () -> Unit) {
    val (settings, update) = rememberKeyboardSettings()
    val msLabel = stringResource(R.string.label_ms)
    SettingsPage(title = stringResource(R.string.title_settings_typing), onBack = onBack) {
        SettingsGroup(stringResource(R.string.title_settings_group_corrections)) {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_keyboard_capslock, stringResource(R.string.title_auto_capitals), settings.autoCapitals, { on -> update { it.copy(autoCapitals = on) } })
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_space_bar, stringResource(R.string.title_double_space_period), settings.doubleSpacePeriod, { on -> update { it.copy(doubleSpacePeriod = on) } })
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_keys)) {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_123, stringResource(R.string.title_number_row), settings.numberRow, { on -> update { it.copy(numberRow = on) } })
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_superscript, stringResource(R.string.title_long_press_hints), settings.hints, { on -> update { it.copy(hints = on) } })
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_visibility, stringResource(R.string.title_key_preview), settings.keyPreview, { on -> update { it.copy(keyPreview = on) } })
            }
            row { shapes ->
                SettingsSliderRow(
                    shapes,
                    stringResource(R.string.title_long_press_delay),
                    saved = settings.longPressMs.toFloat(),
                    range = LONG_PRESS_MIN.toFloat()..LONG_PRESS_MAX.toFloat(),
                    // 200 to 600 in steps of 100: three stops between the ends
                    steps = ((LONG_PRESS_MAX - LONG_PRESS_MIN) / LONG_PRESS_STEP - 1).toInt(),
                    valueText = { milliseconds -> msLabel.format(milliseconds.roundToLong()) },
                    onChange = { value -> update { it.copy(longPressMs = (value / LONG_PRESS_STEP).roundToLong() * LONG_PRESS_STEP) } },
                )
            }
        }
    }
}

/**
 * Vibration and sound (SPEC §16.2): vibration on key press (Off, System, Light, Strong) and the key sound.
 */
@Composable
fun FeelScreen(onBack: () -> Unit) {
    val (settings, update) = rememberKeyboardSettings()
    SettingsPage(title = stringResource(R.string.title_settings_feel), onBack = onBack) {
        Column(Modifier.selectableGroup()) {
            SettingsGroup(stringResource(R.string.title_vibration)) {
                Vibration.entries.forEach { choice ->
                    row { shapes ->
                        SettingsRadioRow(
                            shapes,
                            vibrationName(choice),
                            selected = settings.vibration == choice,
                            onSelect = { update { it.copy(vibration = choice) } },
                            supporting = if (choice == Vibration.SYSTEM) stringResource(R.string.desc_vibration_system) else null,
                        )
                    }
                }
            }
        }
        SettingsGroup {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_volume_up, stringResource(R.string.title_sound), settings.sound, { on -> update { it.copy(sound = on) } })
            }
        }
    }
}

/** The Vibration and sound row's summary: "Vibration: system, sound: off". */
@Composable
fun feelSummary(settings: KeyboardSettings): String = stringResource(
    R.string.desc_settings_feel,
    stringResource(
        when (settings.vibration) {
            Vibration.OFF -> R.string.label_vibration_off_value
            Vibration.SYSTEM -> R.string.label_vibration_system_value
            Vibration.LIGHT -> R.string.label_vibration_light_value
            Vibration.STRONG -> R.string.label_vibration_strong_value
        },
    ),
    stringResource(if (settings.sound) R.string.label_value_on else R.string.label_value_off),
)

@Composable
private fun vibrationName(choice: Vibration): String = stringResource(
    when (choice) {
        Vibration.OFF -> R.string.label_vibration_off
        Vibration.SYSTEM -> R.string.label_vibration_system
        Vibration.LIGHT -> R.string.label_vibration_light
        Vibration.STRONG -> R.string.label_vibration_strong
    },
)
