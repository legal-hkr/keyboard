package sh.hnet.keyboard.ui.ime

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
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
 * The keyboard's window (SPEC §2.1), top to bottom: the preview zone, the strip, the keys area and the system's navigation area, the ground (`surface-container`) continuing under it. Sizes are the default height's: a 48 dp strip and rows of 58 dp with 4 dp above and below in portrait, a 40 dp strip and rows at 0.75 of the pitch with 4 dp between them in landscape (§10.1, owner 7 Dec 2026). With a physical keyboard in use the keys are left out and the strip stays (§18).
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
            // A glide's guess and alternatives also where the field asks for no suggestions (owner, 8 Dec 2026)
            val suggesting = controller.offersSuggestions || controller.glideStrip != null
            // The password manager's offers come first while the field is empty (SPEC §6.8, owner 6 Dec 2026); the tools button shows the tools instead
            // A glide's guess and offer over the password manager's chips (review: the first word of a field was hidden behind them)
            val offers = controller.autofillShown && autofill.isNotEmpty() && controller.glideStrip == null
            // The clipboard's panel shows the tools with its tool checked (SPEC §13.1), over the suggestions too
            val clipboard = controller.panel == PanelKind.CLIPBOARD
            // The emoji search's query and results (SPEC §12.3), else over the emoji panel its search pill (§12.1)
            // Only with the keys shown: over a physical keyboard the tools stay (review)
            val kind = when {
                controller.emojiQuery != null && keysShown -> StripKind.QUERY
                // Once the emoji are read: a search before would wait for them on the main thread (review)
                controller.panel == PanelKind.EMOJI && keysShown && controller.emoji != null -> StripKind.PILL
                // A learned word's long press: the strip asks before forgetting it (SPEC §6.5)
                controller.removing != null && suggesting && !controller.toolsShown && !clipboard -> StripKind.REMOVE
                offers && !controller.toolsShown && !clipboard -> StripKind.AUTOFILL
                suggesting && !controller.toolsShown && !clipboard -> StripKind.SUGGESTIONS
                else -> StripKind.TOOLS
            }
            val dim = popupDim(controller)
            // The tools button where the tools stand in for the suggestions or the offers, one for all of them, so its icon turns into ✕ and back (owner, 7 Dec 2026); not while the clipboard's panel shows the tools (review: it couldn't bring the suggestions back)
            val toolsButton = (suggesting || offers) && !clipboard && kind in TOOLS_BUTTON
            // Voice input beside the suggestions and the tools, not in a password or no-learning field (owner, 7 Dec 2026)
            val voice = controller.voiceOffered && kind in VOICE
            val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
            val spatial = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Coming and going with its width, so the strip beside it doesn't jump (review)
                // As tall as the strip: M3's buttons take 48 dp, more than landscape's 40 (review)
                AnimatedVisibility(toolsButton, Modifier.height(strip), enter = fadeIn(effects) + expandHorizontally(spatial), exit = fadeOut(effects) + shrinkHorizontally(spatial)) {
                    ToolsToggle(
                        modifier = Modifier.blockedWhile(transition.targetState != EnterExitState.Visible),
                        checked = kind == StripKind.TOOLS,
                        onToggle = { controller.toolsShown = kind != StripKind.TOOLS },
                        dim = dim,
                    )
                }
                // The strip's contents crossfade; the tools come out of their button one by one and go back in reverse (owner, 7 Dec 2026)
                AnimatedContent(
                    kind,
                    Modifier.weight(1f),
                    transitionSpec = {
                        when {
                            // The emoji search's two rows and the password manager's chips (its surfaces take no fade) change at once (review)
                            initialState in INSTANT || targetState in INSTANT -> EnterTransition.None togetherWith ExitTransition.None using SizeTransform(clip = true) { _, _ -> snap() }
                            targetState == StripKind.TOOLS -> EnterTransition.None togetherWith fadeOut(effects) using SizeTransform(clip = false) { _, _ -> snap() }
                            initialState == StripKind.TOOLS -> fadeIn(effects) togetherWith ExitTransition.KeepUntilTransitionsFinished using SizeTransform(clip = false) { _, _ -> snap() }
                            else -> stripFade(effects)
                        }
                    },
                    label = "strip",
                ) { shown ->
                    // Leaving, no longer tapped: a touch meant for the new strip doesn't reach the tools going back (review)
                    val motion = this
                    val leaving = transition.targetState != EnterExitState.Visible
                    Box(Modifier.blockedWhile(leaving)) {
                    when (shown) {
                        StripKind.QUERY -> EmojiQueryStrip(controller, strip, dim)
                        StripKind.PILL -> EmojiSearchPill(controller, strip, dim)
                        // The question as it was asked, still there while it fades out after Cancel or Remove (review)
                        StripKind.REMOVE -> remember { controller.removing }?.let { removal -> RemoveQuestion(removal, strip, dim, onCancel = controller::cancelRemove, onRemove = controller::confirmRemove) }
                        StripKind.AUTOFILL -> AutofillStrip(controller, autofill, strip, dim)
                        StripKind.SUGGESTIONS -> SuggestionStrip(controller, strip, dim)
                        StripKind.TOOLS -> Strip(
                height = strip,
                motion = motion,
                before = toolsButton,
                after = voice,
                editing = editing,
                clipboard = clipboard,
                oneHanded = controller.oneHanded.on.takeIf { !large },
                unlocked = unlocked,
                dim = dim,
                keysWanted = keysWanted,
                onKeys = onKeys,
                onEditing = controller::toggleEditing,
                onClipboard = controller::toggleClipboard,
                onOneHanded = controller::toggleOneHanded,
                onOpenSettings = onOpenSettings,
            )
                    }
                    }
                }
                // Voice input at the strip's end, one for the suggestions and the tools, so it stays put while they change (owner, 7 Dec 2026)
                AnimatedVisibility(voice, Modifier.height(strip), enter = fadeIn(effects) + expandHorizontally(spatial), exit = fadeOut(effects) + shrinkHorizontally(spatial)) {
                    Box(Modifier.padding(end = 4.dp).dimmed(dim).blockedWhile(transition.targetState != EnterExitState.Visible), contentAlignment = Alignment.Center) { VoiceButton(controller) }
                }
            }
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
 * The strip (SPEC §6.1, §7.1) while there is nothing to suggest: the tools row (after the window's tools button where it stands in for the suggestions, before the window's Voice input), spaced evenly from the start to the end, Settings last. A tool whose panel is open or whose mode is on shows selected; tapping it again goes back. Before the first unlock Settings is left out, since the app's pages can't open then.
 */
@Composable
private fun Strip(height: Dp, motion: AnimatedVisibilityScope, before: Boolean, after: Boolean, editing: Boolean, clipboard: Boolean, oneHanded: Boolean?, unlocked: Boolean, dim: State<Float>, keysWanted: Boolean?, onKeys: () -> Unit, onEditing: () -> Unit, onClipboard: () -> Unit, onOneHanded: () -> Unit, onOpenSettings: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val toggleColors = IconButtonDefaults.iconToggleButtonColors(
        contentColor = scheme.onSurfaceVariant,
        checkedContainerColor = scheme.secondaryContainer,
        checkedContentColor = scheme.onSecondaryContainer,
    )
    Row(
        // Its buttons faded with the keys under a popup, the ground as it is; no margin where a neighbor stands
        modifier = Modifier.fillMaxWidth().height(height).padding(start = if (before) 0.dp else 4.dp, end = if (after) 0.dp else 4.dp).dimmed(dim),
        // The same space between every two buttons, the window's tools button and Voice input beside it counted (owner, 7 Dec 2026: Settings stood against the mic)
        horizontalArrangement = remember(before, after) { Spread(before, after) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Each tool's place among those shown, for the order they come and go in (fixed, not counted while composing; review); from the start whatever the phone's direction (review)
        val shown = listOf(keysWanted != null, true, true, oneHanded != null, unlocked)
        val count = shown.count { it }
        val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1 else -1
        val tool = @Composable { slot: Int, content: @Composable () -> Unit ->
            Box(motion.toolMotion(shown.take(slot).count { it }, count, sign)) { content() }
        }
        // Only over a physical keyboard: its keys on screen too (Alt+K)
        if (keysWanted != null) tool(0) {
            TooltipIconToggleButton(
                R.drawable.ic_keyboard,
                stringResource(R.string.tooltip_keys),
                checked = keysWanted,
                onCheckedChange = { onKeys() },
                colors = toggleColors,
            )
        }
        // The tools in SPEC §7.1's order: Clipboard first
        tool(1) {
        TooltipIconToggleButton(
            R.drawable.ic_content_paste,
            stringResource(R.string.tooltip_clipboard),
            checked = clipboard,
            onCheckedChange = { onClipboard() },
            colors = toggleColors,
        )
        }
        tool(2) {
        TooltipIconToggleButton(
            R.drawable.ic_open_with,
            stringResource(R.string.tooltip_editing),
            checked = editing,
            onCheckedChange = { onEditing() },
            colors = toggleColors,
        )
        }
        // Not on large screens, where the keyboard splits instead (SPEC §10.3)
        if (oneHanded != null) tool(3) {
            TooltipIconToggleButton(
                R.drawable.ic_back_hand,
                stringResource(R.string.tooltip_one_handed),
                checked = oneHanded,
                onCheckedChange = { onOneHanded() },
                colors = toggleColors,
            )
        }
        if (unlocked) tool(4) {
            TooltipIconButton(
                R.drawable.ic_settings,
                stringResource(R.string.tooltip_settings),
                onOpenSettings,
                colors = IconButtonDefaults.iconButtonColors(contentColor = scheme.onSurfaceVariant),
            )
        }
    }
}

/** Touches taken and dropped while [blocked]: a strip or a button on its way out answers nothing (review). */
private fun Modifier.blockedWhile(blocked: Boolean): Modifier = pointerInput(blocked) {
    if (blocked) awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}

/**
 * The tools spread with the same space between every two, as `SpaceBetween` would, counting a neighbor [before] (the window's tools button) and [after] (Voice input) as one more space at that end (owner, 7 Dec 2026).
 */
private class Spread(private val before: Boolean, private val after: Boolean) : Arrangement.Horizontal {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, layoutDirection: LayoutDirection, outPositions: IntArray) {
        if (sizes.isEmpty()) return
        val gaps = sizes.size - 1 + (if (before) 1 else 0) + (if (after) 1 else 0)
        val gap = if (gaps > 0) (totalSize - sizes.sum()).coerceAtLeast(0).toFloat() / gaps else 0f
        var x = if (before) gap else 0f
        sizes.forEachIndexed { index, size ->
            val start = x.roundToInt()
            outPositions[index] = if (layoutDirection == LayoutDirection.Rtl) totalSize - start - size else start
            x += size + gap
        }
    }
}

/** What the strip shows: the emoji search's query or its pill, a removal's question, the password manager's offers, the suggestions, or the tools. */
private enum class StripKind { QUERY, PILL, REMOVE, AUTOFILL, SUGGESTIONS, TOOLS }

/** The strips that change at once: the emoji search's two rows, the password manager's chips. */
private val INSTANT = setOf(StripKind.QUERY, StripKind.AUTOFILL)

/** The strips Voice input stands beside (SPEC §15): the suggestions and the tools. */
private val VOICE = setOf(StripKind.SUGGESTIONS, StripKind.TOOLS)

/** The strips the tools button stands beside. */
private val TOOLS_BUTTON = setOf(StripKind.AUTOFILL, StripKind.SUGGESTIONS, StripKind.TOOLS)

/**
 * The tools button (SPEC §6.1): the tools in place of the suggestions or the offers, and back; its icon turns into ✕ while the tools show (owner, 7 Dec 2026), a quarter turn as it crossfades, on M3's fast spatial spring.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolsToggle(checked: Boolean, onToggle: () -> Unit, dim: State<Float>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val turn by animateFloatAsState(if (checked) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "tools")
    val label = stringResource(R.string.tooltip_tools)
    Box(modifier.padding(start = 4.dp).dimmed(dim), contentAlignment = Alignment.Center) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
            tooltip = { PlainTooltip { Text(label) } },
            state = rememberTooltipState(),
        ) {
            IconToggleButton(
                checked = checked,
                onCheckedChange = { onToggle() },
                colors = IconButtonDefaults.iconToggleButtonColors(contentColor = scheme.onSurfaceVariant, checkedContainerColor = scheme.secondaryContainer, checkedContentColor = scheme.onSecondaryContainer),
                shapes = IconButtonDefaults.toggleableShapes(checkedShape = CircleShape),
                modifier = Modifier.semantics { contentDescription = label },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_grid_view), contentDescription = null, modifier = Modifier.graphicsLayer { alpha = (1f - turn).coerceIn(0f, 1f); rotationZ = turn * 90f })
                    Icon(painterResource(R.drawable.ic_close), contentDescription = null, modifier = Modifier.graphicsLayer { alpha = turn.coerceIn(0f, 1f); rotationZ = (turn - 1f) * 90f })
                }
            }
        }
    }
}

/** A tool coming out of the tools button and going back into it, one after another (owner, 7 Dec 2026): from the start, growing and fading in; the last one out the first back. */
private fun AnimatedVisibilityScope.toolMotion(index: Int, count: Int, sign: Int): Modifier {
    val enter = index * STAGGER_MS
    val exit = (count - 1 - index).coerceAtLeast(0) * STAGGER_MS
    return Modifier.animateEnterExit(
        enter = fadeIn(tween(TOOL_MS, enter)) + scaleIn(tween(TOOL_MS, enter), initialScale = 0.6f) + slideInHorizontally(tween(TOOL_MS, enter)) { sign * it },
        exit = fadeOut(tween(TOOL_MS, exit)) + scaleOut(tween(TOOL_MS, exit), targetScale = 0.6f) + slideOutHorizontally(tween(TOOL_MS, exit)) { sign * it },
    )
}

private const val STAGGER_MS = 30
private const val TOOL_MS = 180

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
