package sh.hnet.keyboard.ui.ime

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import sh.hnet.keyboard.R
import sh.hnet.keyboard.ime.KeyboardController
import sh.hnet.keyboard.ime.Measures
import sh.hnet.keyboard.input.KeyHeight
import sh.hnet.keyboard.layout.BubbleMetrics
import sh.hnet.keyboard.layout.Metrics
import sh.hnet.keyboard.layout.PanelKind
import sh.hnet.keyboard.layout.PopupMetrics
import sh.hnet.keyboard.ui.components.TooltipIconButton
import sh.hnet.keyboard.ui.components.TooltipIconToggleButton

/** The transparent band above the strip where the top row's key previews rise (SPEC §2.1): part of the window, outside its content and touchable area. */
val PREVIEW_ZONE = 24.dp

/**
 * The keyboard's window (SPEC §2.1), top to bottom: the preview zone, the strip, the keys area and the system's navigation area, the ground (`surface-container`) continuing under it. Sizes are the default height's: a 48 dp strip and rows of 58 dp with 4 dp above and below in portrait, a 40 dp strip and rows at 0.7 of the pitch in landscape (§10.1). With a physical keyboard in use the keys are left out and the strip stays (§18).
 */
@Composable
fun KeyboardWindow(controller: KeyboardController, unlocked: Boolean, keysShown: Boolean, keysWanted: Boolean?, onKeys: () -> Unit, onOpenSettings: () -> Unit, autofill: List<AutofillChip> = emptyList()) {
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Unfolded foldables and tablets (SPEC §10.2)
    val large = configuration.smallestScreenWidthDp >= LARGE_SCREEN_DP
    // Only a phone in landscape is shorter (SPEC §10.1); a large screen keeps its keys' height
    val short = landscape && !large
    val strip = if (short) STRIP_LANDSCAPE else STRIP
    val pitch = pitch(controller.settings.height, short)
    val density = LocalDensity.current
    val measures = remember(density, pitch, strip, large, short) { keyboardMeasures(density, pitch, strip, large, short) }
    Column(Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(PREVIEW_ZONE))
        Column(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                // The system's navigation area: in an input method's window its hide and switch-keyboard buttons come as the caption bar, not the navigation bar (owner's test, 5 Dec 2026)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.captionBar).union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))),
        ) {
            val editing = controller.panel == PanelKind.EDITING
            // A field with suggestions: their strip throughout (empty between words), unless the tools button asked for the tools (owner, 6 Dec 2026)
            val suggesting = controller.offersSuggestions
            // The password manager's offers come first while the field is empty (SPEC §6.8, owner 6 Dec 2026); the tools button shows the tools instead
            val offers = controller.autofillShown && autofill.isNotEmpty()
            // The clipboard's panel shows the tools with its tool checked (SPEC §13.1), over the suggestions too
            val clipboard = controller.panel == PanelKind.CLIPBOARD
            // The emoji search's query and results (SPEC §12.3), else over the emoji panel its search pill (§12.1)
            // Only with the keys shown: over a physical keyboard the tools stay (review)
            if (controller.emojiQuery != null && keysShown) {
                EmojiQueryStrip(controller, strip, popupDim(controller))
            } else if (controller.panel == PanelKind.EMOJI && keysShown) {
                EmojiSearchPill(controller, strip, popupDim(controller))
            } else if (offers && !controller.toolsShown && !clipboard) {
                AutofillStrip(controller, autofill, strip, popupDim(controller))
            } else if (suggesting && !controller.toolsShown && !clipboard) {
                SuggestionStrip(controller, strip, popupDim(controller))
            } else Strip(
                height = strip,
                // Not while the clipboard's panel shows the tools: the button couldn't bring the suggestions back (review)
                tools = (suggesting || offers).takeIf { it && !clipboard },
                onTools = { controller.toolsShown = false },
                editing = editing,
                clipboard = clipboard,
                oneHanded = controller.oneHanded.on.takeIf { !large },
                unlocked = unlocked,
                dim = popupDim(controller),
                keysWanted = keysWanted,
                onKeys = onKeys,
                onEditing = controller::toggleEditing,
                onClipboard = controller::toggleClipboard,
                voice = controller.voiceInput,
                onVoice = { controller.onVoiceInput() },
                onOneHanded = controller::toggleOneHanded,
                onOpenSettings = onOpenSettings,
            )
            // With a physical keyboard the keys stay hidden, but the editing panel opens from its tool
            if (keysShown || editing || clipboard) {
                // The keys follow their layout's direction, not the phone's language (all shipped layouts run left to right)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    KeySurface(controller, measures, keysHeight(controller, pitch))
                }
            }
        }
    }
}

/** The row pitch for a height (SPEC §2.4), 0.75 of it on a phone in landscape (§10.1 had 0.7; owner, 7 Dec 2026: with the rows' 10 dp gap the keys were very low). */
fun pitch(height: KeyHeight, short: Boolean): Dp = height.pitch.dp * (if (short) LANDSCAPE_FACTOR else 1f)

/** The keys area's height: the panel's rows (four, or with the number row a fifth at 0.8, SPEC §3.8) with 4 dp above and below. */
fun keysHeight(controller: KeyboardController, pitch: Dp): Dp {
    val rows = controller.rows.sumOf { it.height.toDouble() }.toFloat().takeIf { it > 0f } ?: DEFAULT_ROWS
    return PADDING + pitch * rows + PADDING
}

/** The keys area's measures in pixels (SPEC §2.4, §3.1, §3.4, §3.5, §9.2); the keyboard's and the Appearance page's preview. */
fun keyboardMeasures(density: Density, pitch: Dp, strip: Dp, large: Boolean, short: Boolean = false): Measures = with(density) {
    val gapY = if (short) KEY_GAP_Y_LANDSCAPE else KEY_GAP_Y
    Measures(
        metrics = Metrics(rowPitch = pitch.toPx(), sidePadding = PADDING.toPx(), topPadding = PADDING.toPx(), bottomPadding = PADDING.toPx(), gapX = KEY_GAP_X.toPx(), gapY = gapY.toPx()),
        // Each orientation has its standard: Medium's keys carry the glyphs' own sizes, in landscape too (owner, 7 Dec 2026: there they shrank to 18 dp letters and 7 dp hints)
        glyphScale = ((pitch - gapY) / (pitch(KeyHeight.MEDIUM, short) - gapY)).takeIf { it > 0f } ?: 1f,
        popup = PopupMetrics(cellHeight = 48.dp.toPx(), padding = 4.dp.toPx(), gap = 2.dp.toPx(), margin = 4.dp.toPx()),
        cell = 36.dp.toPx(),
        wideCell = 44.dp.toPx(),
        bubble = BubbleMetrics(width = 56.dp.toPx(), height = 72.dp.toPx(), gap = 2.dp.toPx(), margin = 4.dp.toPx()),
        slop = 8.dp.toPx(),
        deadZone = 18.dp.toPx(),
        keysTop = (PREVIEW_ZONE + strip).toPx(),
        labelPadding = 16.dp.toPx(),
        slowPerCharacter = 10.dp.toPx(),
        fastPerCharacter = 4.dp.toPx(),
        perLine = 28.dp.toPx(),
        // dp per millisecond: slow travel at 0.3 and below, fast at 1.5 and above
        slowSpeed = 0.3.dp.toPx(),
        fastSpeed = 1.5.dp.toPx(),
        largeScreen = large,
        oneHandedWidth = 300.dp.toPx(),
        splitPitch = 56.dp.toPx(),
        splitMargin = 8.dp.toPx(),
        centeredWidth = 600.dp.toPx(),
    )
}

/**
 * The strip (SPEC §6.1, §7.1) while there is nothing to suggest: the tools row, spaced evenly from the start to the end, Settings then Voice input (where there is one; owner, 7 Dec 2026) last. A tool whose panel is open or whose mode is on shows selected; tapping it again goes back. Before the first unlock Settings is left out, since the app's pages can't open then.
 */
@Composable
private fun Strip(height: Dp, tools: Boolean?, onTools: () -> Unit, editing: Boolean, clipboard: Boolean, oneHanded: Boolean?, unlocked: Boolean, dim: State<Float>, keysWanted: Boolean?, onKeys: () -> Unit, onEditing: () -> Unit, onClipboard: () -> Unit, voice: Boolean, onVoice: () -> Unit, onOneHanded: () -> Unit, onOpenSettings: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val toggleColors = IconButtonDefaults.iconToggleButtonColors(
        contentColor = scheme.onSurfaceVariant,
        checkedContainerColor = scheme.secondaryContainer,
        checkedContentColor = scheme.onSecondaryContainer,
    )
    Row(
        // Its buttons faded with the keys under a popup, the ground as it is
        modifier = Modifier.fillMaxWidth().height(height).padding(horizontal = 4.dp).dimmed(dim),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The tools shown in place of the suggestions: the tools button, checked, goes back to them (SPEC §6.1)
        if (tools != null) {
            TooltipIconToggleButton(
                R.drawable.ic_grid_view,
                stringResource(R.string.tooltip_tools),
                checked = true,
                onCheckedChange = { onTools() },
                colors = toggleColors,
            )
        }
        // Only over a physical keyboard: its keys on screen too (Alt+K)
        if (keysWanted != null) {
            TooltipIconToggleButton(
                R.drawable.ic_keyboard,
                stringResource(R.string.tooltip_keys),
                checked = keysWanted,
                onCheckedChange = { onKeys() },
                colors = toggleColors,
            )
        }
        // The tools in SPEC §7.1's order: Clipboard first
        TooltipIconToggleButton(
            R.drawable.ic_content_paste,
            stringResource(R.string.tooltip_clipboard),
            checked = clipboard,
            onCheckedChange = { onClipboard() },
            colors = toggleColors,
        )
        TooltipIconToggleButton(
            R.drawable.ic_open_with,
            stringResource(R.string.tooltip_editing),
            checked = editing,
            onCheckedChange = { onEditing() },
            colors = toggleColors,
        )
        // Not on large screens, where the keyboard splits instead (SPEC §10.3)
        if (oneHanded != null) {
            TooltipIconToggleButton(
                R.drawable.ic_back_hand,
                stringResource(R.string.tooltip_one_handed),
                checked = oneHanded,
                onCheckedChange = { onOneHanded() },
                colors = toggleColors,
            )
        }
        if (unlocked) {
            TooltipIconButton(
                R.drawable.ic_settings,
                stringResource(R.string.tooltip_settings),
                onOpenSettings,
                colors = IconButtonDefaults.iconButtonColors(contentColor = scheme.onSurfaceVariant),
            )
        }
        // Only where a voice input method is on the phone (SPEC §15): it takes over, Android brings this keyboard back; the last, on the strip's surface color (owner, 7 Dec 2026)
        if (voice) {
            TooltipIconButton(R.drawable.ic_mic, stringResource(R.string.tooltip_voice_input), onClick = onVoice, colors = IconButtonDefaults.iconButtonColors(containerColor = stripSurface(), contentColor = scheme.onSurfaceVariant))
        }
    }
}

private val STRIP = 48.dp
private val STRIP_LANDSCAPE = 40.dp
private const val LANDSCAPE_FACTOR = 0.75f
private val PADDING = 4.dp

/** The gaps between the keys (owner, 6 Dec 2026, tried after the larger letters: 6 and 10 in place of SPEC §3.1's 4 and 8, smaller keys standing apart more); the touch areas still tile the keys area without gaps. */
private val KEY_GAP_X = 6.dp
private val KEY_GAP_Y = 10.dp

/** Between the rows on a phone in landscape (owner, 7 Dec 2026: 10 dp of a 43.5 dp pitch left the keys very low, Gboard has about 4 there). */
private val KEY_GAP_Y_LANDSCAPE = 4.dp
private const val DEFAULT_ROWS = 4f
/** Unfolded foldables and tablets: the smallest width from which a screen is large (SPEC §10.2). */
const val LARGE_SCREEN_DP = 600
