@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.settings

import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.OneHanded
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.R
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.ime.Around
import sh.hnet.keyboard.ime.Feedback
import sh.hnet.keyboard.ime.KeyboardController
import sh.hnet.keyboard.ime.TextTarget
import sh.hnet.keyboard.input.Field
import sh.hnet.keyboard.input.KeyHeight
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.input.LONG_PRESS_MAX
import sh.hnet.keyboard.input.LONG_PRESS_MIN
import sh.hnet.keyboard.input.LONG_PRESS_STEP
import sh.hnet.keyboard.input.Vibration
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsGroupHeader
import sh.hnet.keyboard.ui.components.SettingsPage
import sh.hnet.keyboard.ui.components.SettingsRadioRow
import sh.hnet.keyboard.ui.components.SettingsSliderRow
import sh.hnet.keyboard.ui.components.SettingsSwitchRow
import sh.hnet.keyboard.ui.components.settingsRowColors
import sh.hnet.keyboard.ui.ime.KeySurface
import sh.hnet.keyboard.ui.ime.LARGE_SCREEN_DP
import sh.hnet.keyboard.ui.ime.keyboardMeasures
import sh.hnet.keyboard.ui.ime.keysHeight
import sh.hnet.keyboard.ui.ime.pitch

/** The keys' settings as stored, and a way to change them; the keyboard follows each change at once. */
@Composable
internal fun rememberKeyboardSettings(): Pair<KeyboardSettings, ((KeyboardSettings) -> KeyboardSettings) -> Unit> {
    val context = LocalContext.current
    val preferences = remember { Preferences(context) }
    val scope = rememberCoroutineScope()
    // The stored values in the first frame (a tiny file, read already by the keyboard in the same process): no switch flips from its default (review)
    val first = remember { runBlocking { preferences.settings.first() } }
    val settings by preferences.settings.collectAsStateWithLifecycle(first)
    return settings to { change -> scope.launch { preferences.updateSettings(change) } }
}

/**
 * Typing (SPEC §16.2): the corrections (autocorrect, missing Polish letters included; automatic capitals, the double space's period), the suggestions (shown – always while glide typing is on –, next words, learning), glide typing (on, its trail; owner, 8 Dec 2026: a group of its own) and how the keys act (key preview, long-press delay). The number row and the long-press characters are on Appearance, where the preview shows them (owner, 6 Dec 2026).
 */
@Composable
fun TypingScreen(onBack: () -> Unit) {
    val (settings, update) = rememberKeyboardSettings()
    val msLabel = stringResource(R.string.label_ms)
    SettingsPage(title = stringResource(R.string.title_settings_typing), onBack = onBack) {
        SettingsGroup(stringResource(R.string.title_settings_group_corrections)) {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_spellcheck, stringResource(R.string.title_autocorrect), settings.autocorrect, { on -> update { it.copy(autocorrect = on) } })
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_keyboard_capslock, stringResource(R.string.title_auto_capitals), settings.autoCapitals, { on -> update { it.copy(autoCapitals = on) } })
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_space_bar, stringResource(R.string.title_double_space_period), settings.doubleSpacePeriod, { on -> update { it.copy(doubleSpacePeriod = on) } })
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_suggestions)) {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_lightbulb, stringResource(R.string.title_show_suggestions), settings.showsSuggestions, { on -> update { it.copy(suggestions = on) } }, enabled = !settings.glide)
            }
            row { shapes ->
                // Shown in the strip only: without its suggestions it has nothing to do (review)
                SettingsSwitchRow(shapes, R.drawable.ic_text_select_move_forward_word, stringResource(R.string.title_next_word), settings.nextWord, { on -> update { it.copy(nextWord = on) } }, enabled = settings.showsSuggestions)
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_dictionary, stringResource(R.string.title_learn_words), settings.learn, { on -> update { it.copy(learn = on) } })
            }
        }
        // Owner, 8 Dec 2026: a group of its own between Suggestions and Keys
        SettingsGroup(stringResource(R.string.title_glide)) {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_swipe, stringResource(R.string.title_glide), settings.glide, { on -> update { it.copy(glide = on) } })
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_gesture, stringResource(R.string.title_glide_trail), settings.glideTrail, { on -> update { it.copy(glideTrail = on) } }, enabled = settings.glide)
            }
        }
        SettingsGroup(stringResource(R.string.title_settings_group_keys)) {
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

/** "Autocorrect: on, suggestions: on" (SPEC §16.2). */
@Composable
fun typingSummary(settings: KeyboardSettings): String {
    val on = stringResource(R.string.label_value_on)
    val off = stringResource(R.string.label_value_off)
    return stringResource(R.string.desc_typing, if (settings.autocorrect) on else off, if (settings.showsSuggestions) on else off)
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

/**
 * Appearance (SPEC §16.2): a live preview of the keyboard at the top (the real key surface, not interactive, following every control), the height, the number row, the long-press characters on keys (both moved here from Typing, owner, 6 Dec 2026), the one-handed side and, on devices that can be large, the split keyboard.
 */
@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val (settings, update) = rememberKeyboardSettings()
    val preferences = remember { Preferences(context) }
    val scope = rememberCoroutineScope()
    val oneHanded by preferences.oneHanded.collectAsStateWithLifecycle(remember { runBlocking { preferences.oneHanded.first() } })
    // The device's screen, not this window's (Settings in half a split screen; review): large now, or a foldable that can become large (its hinge sensor)
    val canBeLarge = largeScreen() || context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)
    SettingsPage(title = stringResource(R.string.title_settings_look), onBack = onBack) {
        KeyboardPreview(settings, oneHanded)
        SettingsGroup {
            row { shapes ->
                val heights = KeyHeight.entries
                val names = heightNames
                SettingsSliderRow(
                    shapes,
                    stringResource(R.string.title_height),
                    saved = heights.indexOf(settings.height).toFloat(),
                    range = 0f..heights.lastIndex.toFloat(),
                    // Three stops: one between the ends
                    steps = heights.size - 2,
                    valueText = { names[it.roundToInt().coerceIn(0, heights.lastIndex)] },
                    onChange = { value -> update { it.copy(height = heights[value.roundToInt().coerceIn(0, heights.lastIndex)]) } },
                )
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_123, stringResource(R.string.title_number_row), settings.numberRow, { on -> update { it.copy(numberRow = on) } })
            }
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_superscript, stringResource(R.string.title_long_press_hints), settings.hints, { on -> update { it.copy(hints = on) } })
            }
            row { shapes ->
                ChoiceRow(
                    shapes,
                    stringResource(R.string.title_one_handed_side),
                    stringResource(R.string.label_left),
                    stringResource(R.string.label_right),
                    second = oneHanded.side == Side.RIGHT,
                    onChoose = { right -> scope.launch { preferences.setOneHandedSide(if (right) Side.RIGHT else Side.LEFT) } },
                )
            }
            if (canBeLarge) {
                row { shapes ->
                    SettingsSwitchRow(shapes, R.drawable.ic_vertical_split, stringResource(R.string.title_split), settings.split, { on -> update { it.copy(split = on) } })
                }
            }
        }
    }
}

/** The heights' names, in [KeyHeight]'s order. */
private val heightNames: List<String>
    @Composable get() = listOf(
        stringResource(R.string.label_height_short),
        stringResource(R.string.label_height_medium),
        stringResource(R.string.label_height_tall),
    )

/** The Appearance row's summary: "Height: medium". */
@Composable
fun lookSummary(settings: KeyboardSettings): String = stringResource(
    R.string.desc_settings_look,
    stringResource(
        when (settings.height) {
            KeyHeight.SHORT -> R.string.label_height_short_value
            KeyHeight.MEDIUM -> R.string.label_height_medium_value
            KeyHeight.TALL -> R.string.label_height_tall_value
        },
    ),
)

/** The device's screen is large (SPEC §10.2), whatever this window's size. */
private fun largeScreen(): Boolean = Resources.getSystem().configuration.smallestScreenWidthDp >= LARGE_SCREEN_DP

/** The keyboard as it will look (SPEC §16.2): the letters of the first keyboard on the user's list on the keyboard's ground, the screen's whole width, following the settings (height, the number row, the hints, one-handed with its side, the split); a field that takes nothing behind it. */
@Composable
private fun KeyboardPreview(settings: KeyboardSettings, oneHanded: OneHanded) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val controller = remember {
        // The process's one layout store (review)
        val store = (context.applicationContext as KeyboardApplication).layouts
        val phone = Resources.getSystem().configuration.locales[0].language
        KeyboardController(NoField, NoFeedback, store, store.keyboardFor(phone), { 0L }).apply {
            update(settings)
            useKeyboards(store.keyboards(settings.languages, phone))
            // The list's first, as the KDoc says (review)
            selectLanguage(keyboards.first().tag)
            start(Field.DEFAULT, -1, -1)
        }
    }
    SideEffect {
        controller.update(settings)
        controller.restore(oneHanded)
    }
    val pitch = pitch(settings.height, short = false)
    val large = largeScreen()
    val measures = remember(density, pitch, large) { keyboardMeasures(density, pitch, PREVIEW_STRIP, large) }
    // Labeled as News labels its sample (its Reading page)
    Column {
        SettingsGroupHeader(stringResource(R.string.title_sample))
        // As wide as the keyboard itself, out over the page's side margins: a narrower one wouldn't be true (owner, 6 Dec 2026); square, as the keyboard is
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().fullBleed(PAGE_MARGIN)) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                KeySurface(controller, measures, keysHeight(controller, pitch), interactive = false)
            }
        }
    }
}

/** Widens the content by [margin] on each side, over its parent's padding. */
private fun Modifier.fullBleed(margin: Dp): Modifier = layout { measurable, constraints ->
    val extra = margin.roundToPx()
    val width = constraints.maxWidth + 2 * extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/** The strip's height the preview's measures assume (it has none of its own: popups never open in it). */
private val PREVIEW_STRIP = 48.dp

/** The settings page's side margin (`SettingsPage`), which the preview reaches over. */
private val PAGE_MARGIN = 16.dp

/** Two choices as Dialer's and Calendar's: connected toggle buttons under the row's title, the unchecked one a container level above the row (decisions-m3 item 4). */
@Composable
private fun ChoiceRow(shapes: ListItemShapes, title: String, first: String, secondLabel: String, second: Boolean, onChoose: (Boolean) -> Unit) {
    SegmentedListItem(shapes = shapes, colors = settingsRowColors()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            Text(title)
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                listOf(first to false, secondLabel to true).forEachIndexed { index, (label, value) ->
                    ToggleButton(
                        checked = second == value,
                        onCheckedChange = { if (it) onChoose(value) },
                        shapes = if (index == 0) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
                        // One container level above the row: M3's unchecked surfaceContainer is the row's own color
                        colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                        modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** The preview's field: it takes nothing and says nothing. */
private object NoField : TextTarget {
    override fun before(length: Int): CharSequence? = null

    override fun after(length: Int): CharSequence? = null

    override fun around(length: Int): Around? = null

    override fun commit(text: String) = Unit

    override fun compose(text: String) = Unit

    override fun finishComposing() = Unit

    override fun composeRegion(start: Int, end: Int) = Unit

    override fun deleteBefore(length: Int) = Unit

    override fun key(code: Int, meta: Int) = Unit

    override fun keyChars(text: String) = Unit

    override fun enter() = Unit

    override fun action(id: Int) = Unit

    override fun menu(id: Int) = Unit

    override fun select(start: Int, end: Int) = Unit

    override fun batch(block: () -> Unit) = block()
}

private object NoFeedback : Feedback {
    override fun keyDown() = Unit

    override fun longPress() = Unit

    override fun tick() = Unit

    override fun keyUp(kind: KeyKind) = Unit
}
