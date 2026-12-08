package sh.hnet.keyboard.ui.ime

import android.os.SystemClock
import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import sh.hnet.keyboard.R
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.ime.KeyboardController
import sh.hnet.keyboard.ime.Measures
import sh.hnet.keyboard.ime.OpenPopup
import sh.hnet.keyboard.ime.Preview
import sh.hnet.keyboard.ime.TRAIL_MS
import sh.hnet.keyboard.ime.TrailPoint
import sh.hnet.keyboard.input.Action
import sh.hnet.keyboard.input.Privacy
import sh.hnet.keyboard.input.ShiftMode
import sh.hnet.keyboard.layout.Box as Area
import sh.hnet.keyboard.layout.Bubble
import sh.hnet.keyboard.layout.Key
import sh.hnet.keyboard.layout.KeyBox
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.KeyStyle
import sh.hnet.keyboard.layout.LabelSize
import sh.hnet.keyboard.layout.PanelKind
import sh.hnet.keyboard.layout.Panels
import sh.hnet.keyboard.layout.PopupCell
import sh.hnet.keyboard.ui.components.TooltipFilledTonalIconButton

/**
 * The keys area (SPEC §1.4, §3): one pointer handler owns it all and hands every touch to the controller; the keys are drawn at their places with M3's roles, shapes and motion, then the key preview and the long-press popup over them, rising over the strip where they need to.
 */
@Composable
fun KeySurface(controller: KeyboardController, measures: Measures, height: Dp, interactive: Boolean = true) {
    var width by remember { mutableIntStateOf(0) }
    // The emoji grid's place, kept while the panel is closed: back from the letters, the grid is where it was (review)
    val emojiGrid = rememberLazyGridState()
    // Popup cells as wide as their words as drawn (Pause's "Czekanie"; the languages' names later)
    val measurer = rememberTextMeasurer()
    val pause = stringResource(R.string.label_key_pause)
    val wait = stringResource(R.string.label_key_wait)
    val pair = stringResource(R.string.label_space_pair)
    val wordStyle = MaterialTheme.typography.headlineSmall.copy(fontSize = with(LocalDensity.current) { WORD_SIZE.toSp() })
    // The width arrives with the first layout; the measures change with the screen's orientation
    SideEffect {
        controller.labelWidth = { text -> measurer.measure(resolve(text, pause, wait), wordStyle).size.width.toFloat() }
        controller.pairName = { name, partner -> pair.format(name, partner) }
        if (width > 0) controller.resize(width.toFloat(), measures)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .onSizeChanged {
                width = it.width
                controller.resize(it.width.toFloat(), measures)
            }
            // A preview takes no touch and says nothing: its keys and the one-handed buttons are a picture (review)
            .then(if (!interactive) Modifier.clearAndSetSemantics {}.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } } else Modifier)
            .then(if (interactive) Modifier.pointerInput(controller) {
                // Fingers that came down on no key (the one-handed column, the split's gap) are left to what is there (its buttons); the others are taken in the first pass, before the buttons see them (a second finger on the trackpad; review)
                val elsewhere = mutableSetOf<Long>()
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        for (change in event.changes) {
                            val id = change.id.value
                            if (change.changedToDownIgnoreConsumed() && !controller.trackpad && controller.hit(change.position.x, change.position.y)?.takeIf { it.key.kind != KeyKind.EMPTY || controller.panel !in PASS_THROUGH } == null) elsewhere += id
                            if (id in elsewhere) {
                                if (change.changedToUpIgnoreConsumed()) elsewhere -= id
                                continue
                            }
                            when {
                                change.changedToDownIgnoreConsumed() -> controller.down(id, change.position.x, change.position.y, change.uptimeMillis)
                                // Compose's cancel arrives as every finger lifting, already consumed: nothing is typed (SPEC §20)
                                change.changedToUpIgnoreConsumed() -> if (change.isConsumed) controller.cancel() else controller.up(id, change.uptimeMillis)
                                change.pressed && change.position != change.previousPosition -> controller.move(id, change.position.x, change.position.y, change.uptimeMillis)
                            }
                            change.consume()
                        }
                    }
                }
            } else Modifier),
    ) {
        val geometry = controller.geometry ?: return@Box
        val look = KeyLook(
            shift = controller.shiftMode,
            trackpad = controller.trackpad,
            // Enter's look while searching emoji: the key types the first result (review)
            action = if (controller.emojiQuery != null) Action.ENTER else controller.field.action,
            privacy = controller.privacy,
            name = controller.spaceName,
            selectMode = controller.selectMode,
            canCopy = controller.canCopy,
            searching = controller.emojiQuery != null,
        )
        // An empty slot (a keypad's sign the field doesn't take) draws nothing and has no node: the places follow the drawn keys (review)
        val drawn = geometry.keys.filter { it.key.style != KeyStyle.EMPTY }
        val dim = popupDim(controller)
        // The glyphs on the keys follow the keys' height (owner, 7 Dec 2026: at v0.1.0's Medium the letters ran into the corner hints): their sizes are right at the orientation's standard height (Medium) and scale with the key, up and down
        val scale = measures.glyphScale
        Layout(
            modifier = Modifier.dimmed(dim),
            content = {
                CompositionLocalProvider(LocalGlyphScale provides scale) {
                    for (box in drawn) {
                        key(controller.panel, box.key.id) {
                            KeyView(box, controller.pressed[box.key.id] == true, look)
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            layout(constraints.maxWidth, constraints.maxHeight) {
                measurables.forEachIndexed { index, measurable ->
                    val visual = drawn[index].visual
                    val left = visual.left.roundToInt()
                    val top = visual.top.roundToInt()
                    val right = visual.right.roundToInt()
                    val bottom = visual.bottom.roundToInt()
                    measurable.measure(Constraints.fixed((right - left).coerceAtLeast(0), (bottom - top).coerceAtLeast(0))).place(left, top)
                }
            }
        }
        // The clipboard's cards and Clear all over its empty slots (SPEC §13.1)
        if (controller.panel == PanelKind.CLIPBOARD) {
            val slots = geometry.keys.filter { it.key.kind == KeyKind.EMPTY }
            if (slots.size == 2) ClipboardPanel(controller, slots[0].visual, slots[1].visual)
        }
        // The emoji panel's grid and categories over its empty slots (SPEC §12.1): touches there are theirs, the slots being no keys
        if (controller.panel == PanelKind.EMOJI) {
            val slots = geometry.keys.filter { it.key.kind == KeyKind.EMPTY }
            // The grid from edge to edge of the screen (owner, 7 Dec 2026, as the search's results), its emoji starting where the slot does; within the keys' block in one-handed mode, where its buttons are beside it
            if (slots.size == 2) {
                val slot = slots[0].visual
                val across = if (controller.sideColumn == null) slot.copy(left = 0f, right = geometry.width) else slot
                EmojiPanel(controller, across, slots[1].visual, emojiGrid, inset = slot.left - across.left to across.right - slot.right)
            }
        }
        controller.sideColumn?.let { SideButtons(controller, it, Modifier.dimmed(dim)) }
        // Over the strip, not the see-through preview zone above it (review: it drew over the app)
        if (controller.settings.glideTrail) GlideTrail(controller, measures.keysTop - with(LocalDensity.current) { PREVIEW_ZONE.toPx() })
        Overlays(controller, measures, geometry.width)
    }
    Ticker(controller)
}

/**
 * The glide's trail over the keys (SPEC §8.2): `primary` at 60%, 12 dp under the finger narrowing to 4 dp and to nothing at its tail, the last 250 ms of the path; on the lift the whole trail narrows away on the fast effects spring. It may run up over the strip [above] (px; owner, 8 Dec 2026: it was cut at the keys' edge). Composed again only when a glide begins or the trail is gone: the points and the width are read while drawing (review).
 */
@Composable
private fun GlideTrail(controller: KeyboardController, above: Float) {
    val gliding by remember(controller) { derivedStateOf { controller.glideTrail.isNotEmpty() } }
    // Full at once when a glide begins, narrowing away after the lift (review: it grew from nothing at every start)
    val width = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    LaunchedEffect(gliding) {
        if (gliding) width.snapTo(1f) else width.animateTo(0f, spec)
    }
    // Now, every frame while gliding: a finger standing still lets its trail shorten too (review)
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(gliding) {
        while (gliding) withFrameMillis { now = SystemClock.uptimeMillis() }
    }
    val visible by remember { derivedStateOf { gliding || width.value > 0f } }
    if (!visible) return
    // The last trail, kept to narrow away after the lift (no state: written while drawing)
    val last = remember { arrayOf<List<TrailPoint>>(emptyList()) }
    val color = MaterialTheme.colorScheme.primary
    val density = LocalDensity.current
    val head = with(density) { TRAIL_HEAD.toPx() }
    val middle = with(density) { TRAIL_MIDDLE.toPx() }
    val extra = above.roundToInt().coerceAtLeast(0)
    // Drawn whole, then see-through as one (owner, 8 Dec 2026): the segments' round ends overlapping don't show darker
    Canvas(
        Modifier
            .fillMaxSize()
            .layout { measurable, constraints ->
                // As tall as the keys and the strip above them, placed up by the strip
                val tall = constraints.copy(minHeight = constraints.maxHeight + extra, maxHeight = constraints.maxHeight + extra)
                val placeable = measurable.measure(tall)
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, -extra) }
            }
            .graphicsLayer {
                alpha = TRAIL_ALPHA
                compositingStrategy = CompositingStrategy.Offscreen
            },
    ) {
        val trail = controller.glideTrail
        if (trail.isNotEmpty()) last[0] = trail
        val shown = trail.ifEmpty { last[0] }
        val scale = width.value
        if (shown.size < 2 || scale <= 0f) return@Canvas
        // Now while gliding, the lift's frame after it (the last points' time would make a still finger's faded trail young again; review)
        val newest = maxOf(shown.last().time, now)
        translate(top = extra.toFloat()) {
            for (i in 1 until shown.size) {
                val a = shown[i - 1]
                val b = shown[i]
                val age = ((newest - b.time).toFloat() / TRAIL_MS).coerceIn(0f, 1f)
                // Its full width at the finger, a third at 80% of its time, nothing at its end
                val stroke = (if (age < 0.8f) head + (middle - head) * (age / 0.8f) else middle * (1f - (age - 0.8f) / 0.2f)) * scale
                // Nothing at all past its end (a width of 0 draws a hairline; review)
                if (stroke > 0f) drawLine(color, Offset(a.x, a.y), Offset(b.x, b.y), strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}

// Owner, 8 Dec 2026: much thicker and see-through (SPEC §8.2: 6 and 2 dp, opaque)
private val TRAIL_HEAD = 12.dp
private val TRAIL_MIDDLE = 4.dp
private const val TRAIL_ALPHA = 0.6f

/** The key preview and the popup over the keys: their own scope, so a key's press doesn't compose the whole keys area again (review). */
@Composable
private fun Overlays(controller: KeyboardController, measures: Measures, width: Float) {
    controller.preview?.let { PreviewBubble(controller, it, measures, width) }
    controller.popup?.let { PopupView(it, measures, width) }
    controller.emojiTones?.let { EmojiTonesView(it) }
}

/** Long presses and Delete's repeats: the touch machine's next deadline, in a scope of its own (review). */
@Composable
private fun Ticker(controller: KeyboardController) {
    val deadline = controller.deadline
    LaunchedEffect(deadline) {
        deadline ?: return@LaunchedEffect
        while (SystemClock.uptimeMillis() < deadline) delay(deadline - SystemClock.uptimeMillis())
        controller.tick(SystemClock.uptimeMillis())
    }
}

/** One-handed mode's free column (SPEC §10.3): Move to the other side and Full width, centered. */
@Composable
private fun SideButtons(controller: KeyboardController, column: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val left = controller.oneHanded.side == Side.LEFT
    Column(
        Modifier
            .absoluteOffset { IntOffset(column.start.roundToInt(), 0) }
            .width(with(density) { (column.endInclusive - column.start).toDp() })
            .fillMaxHeight()
            .then(modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The keys are on the left: they move right, and the other way
        TooltipFilledTonalIconButton(
            if (left) R.drawable.ic_chevron_right else R.drawable.ic_chevron_left,
            stringResource(if (left) R.string.content_description_one_handed_move_right else R.string.content_description_one_handed_move_left),
            controller::switchSide,
        )
        TooltipFilledTonalIconButton(R.drawable.ic_open_in_full, stringResource(R.string.content_description_one_handed_full), controller::fullWidth)
    }
}

/** What every key's look depends on besides itself. */
private data class KeyLook(val shift: ShiftMode, val trackpad: Boolean, val action: Action, val privacy: Privacy, val name: String, val selectMode: Boolean, val canCopy: Boolean, val searching: Boolean = false)

/** A key's container, content and corners at rest and pressed (SPEC §3.2, §3.3); a corner of null is full round, half the key's height. */
private data class Style(val container: Color, val pressedContainer: Color, val content: Color, val rest: Dp?, val pressed: Dp?)

@Composable
private fun KeyView(box: KeyBox, pressed: Boolean, look: KeyLook) {
    val key = box.key
    val scheme = MaterialTheme.colorScheme
    // The letters' keys on the lightest neutral surface of each theme (owner, 6 Dec 2026: on the light ground they hardly stood out): surfaceBright on the dark one, surfaceContainerLowest (white) on the light one, where surfaceBright is no lighter than surface
    val keyColor = if (isSystemInDarkTheme()) scheme.surfaceBright else scheme.surfaceContainerLowest
    val style = when {
        key.kind == KeyKind.SHIFT -> when (look.shift) {
            ShiftMode.OFF -> Style(scheme.secondaryContainer, scheme.secondaryContainer, scheme.onSecondaryContainer, 16.dp, null)
            ShiftMode.ONCE -> Style(scheme.primaryContainer, scheme.primaryContainer, scheme.onPrimaryContainer, null, null)
            ShiftMode.LOCKED -> Style(scheme.primary, scheme.primary, scheme.onPrimary, null, null)
        }
        // The editing panel's Select while on; Copy and Cut with nothing selected, in the components' disabled look (SPEC §14)
        key.kind == KeyKind.EDIT && key.text == "select" && look.selectMode -> Style(scheme.primaryContainer, scheme.primaryContainer, scheme.onPrimaryContainer, null, null)
        key.kind == KeyKind.EDIT && key.text in Panels.NEEDS_SELECTION && !look.canCopy -> {
            val disabled = ButtonDefaults.filledTonalButtonColors()
            Style(disabled.disabledContainerColor, disabled.disabledContainerColor, disabled.disabledContentColor, 16.dp, 16.dp)
        }
        key.style == KeyStyle.FUNCTION -> Style(scheme.secondaryContainer, scheme.secondaryContainer, scheme.onSecondaryContainer, 16.dp, null)
        // The space bar shaped as the function keys, the action key full round, as the space bar was (owner, 7 Dec 2026; SPEC §3.2 had them the other way)
        key.style == KeyStyle.SPACE -> Style(keyColor, scheme.secondaryContainer, scheme.onSurfaceVariant, 16.dp, null)
        key.style == KeyStyle.ACTION -> Style(scheme.primary, scheme.primary, scheme.onPrimary, null, 16.dp)
        else -> Style(keyColor, scheme.secondaryContainer, scheme.onSurface, 8.dp, null)
    }
    val half = with(LocalDensity.current) { (box.visual.height / 2).toDp() }
    // The trackpad keeps the keys' shapes at rest and the space bar pressed under the finger (SPEC §9.2)
    val down = pressed && (!look.trackpad || key.kind == KeyKind.SPACE)
    val corner by animateDpAsState((if (down) style.pressed else style.rest)?.coerceAtMost(half) ?: half, MaterialTheme.motionScheme.fastSpatialSpec())
    val container by animateColorAsState(if (down) style.pressedContainer else style.container, MaterialTheme.motionScheme.fastEffectsSpec())
    Box(
        Modifier
            .fillMaxSize()
            .keyDescription(key, look)
            .clip(RoundedCornerShape(corner))
            .background(container),
    ) {
        // The labels fade out on the trackpad and back after it, quickly (owner, 7 Dec 2026: they vanished and came back in one frame); the space bar's name crossfades with the trackpad's icon
        if (key.kind == KeyKind.SPACE) {
            Crossfade(look.trackpad, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(), label = "trackpad") { pad -> KeyContent(key, look.copy(trackpad = pad), style.content) }
        } else {
            val labels by animateFloatAsState(if (look.trackpad) 0f else 1f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "labels")
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = labels }) { KeyContent(key, look.copy(trackpad = false), style.content) }
        }
    }
}

/** What a key shows (SPEC §3.2–§3.9, §5, §11): a function's icon, a letter with its corner hint, a keypad digit with its letters, the space bar's keyboard name or "Not learning"; on the trackpad only the space bar's icon. */
@Composable
private fun KeyContent(key: Key, look: KeyLook, color: Color) {
    if (look.trackpad) {
        if (key.kind == KeyKind.SPACE) KeyIcon(R.drawable.ic_open_with, color)
        return
    }
    when (key.kind) {
        KeyKind.SHIFT -> KeyIcon(
            when (look.shift) {
                ShiftMode.OFF -> R.drawable.ic_shift_outline
                ShiftMode.ONCE -> R.drawable.ic_shift
                ShiftMode.LOCKED -> R.drawable.ic_keyboard_capslock
            },
            color,
        )
        KeyKind.DELETE -> KeyIcon(R.drawable.ic_backspace, color)
        KeyKind.EMOJI -> KeyIcon(R.drawable.ic_mood, color)
        KeyKind.ACTION -> KeyIcon(actionIcon(look.action), color)
        KeyKind.SPACE -> SpaceLabel(look, color)
        KeyKind.EMPTY -> Unit
        KeyKind.EDIT -> EditContent(key.text, color)
        else -> Box(Modifier.fillMaxSize()) {
            // A word (`?123`) is smaller than a letter, so its stroke in the letters' weight came out thinner (owner, 6 Dec 2026): Medium, as M3's labels
            val main = @Composable { KeyText(label(key.label), labelSize(key.labelSize).scaled(), color, style = if (key.labelSize == LabelSize.WORD) MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Medium) else MaterialTheme.typography.headlineSmall) }
            val sub = key.sub
            if (sub == null) {
                Box(Modifier.align(Alignment.Center)) { main() }
            } else {
                KeypadLabel(main, labelSize(key.labelSize).scaled(), SMALL_SIZE.scaled()) { KeyText(sub, SMALL_SIZE.scaled(), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall) }
            }
            key.hint?.let {
                KeyText(it, SMALL_SIZE.scaled(), MaterialTheme.colorScheme.onSurfaceVariant, Modifier.align(Alignment.TopEnd).padding(top = 2.dp.scaled(), end = 4.dp.scaled()), MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/**
 * A phone key's digit with its letters under it, placed by their baselines rather than as two lines of text (owner, 7 Dec 2026: with 10 dp between the rows the letters were cut off at the key's bottom): digits and capitals have nothing below the baseline and less above them than a line's ascent, so the glyphs themselves – the digit's top to the letters' baseline, about 31 dp at the standard height – are centered, the gap between them 2 to 6 dp as the key's height allows. The sizes are the keys' own, scaled with their height ([LocalGlyphScale]).
 */
@Composable
private fun KeypadLabel(main: @Composable () -> Unit, mainSize: Dp, subSize: Dp, sub: @Composable () -> Unit) {
    Layout(contents = listOf(main, sub), modifier = Modifier.fillMaxSize()) { (mainMeasurables, subMeasurables), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val digit = mainMeasurables.first().measure(loose)
        val letters = subMeasurables.first().measure(loose)
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val digitBaseline = digit[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: digit.height
        val lettersBaseline = letters[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: letters.height
        val digitTall = mainSize.toPx() * CAP_HEIGHT
        val lettersTall = subSize.toPx() * CAP_HEIGHT
        val gap = ((height - digitTall - lettersTall) / 3f).coerceIn(2.dp.toPx(), 6.dp.toPx())
        val top = (height - (digitTall + gap + lettersTall)) / 2f
        layout(width, height) {
            digit.place((width - digit.width) / 2, (top + digitTall - digitBaseline).roundToInt())
            letters.place((width - letters.width) / 2, (top + digitTall + gap + lettersTall - lettersBaseline).roundToInt())
        }
    }
}

/** How tall digits and capitals stand above the baseline, as a part of the font's size (Roboto's and Google Sans' about 0.71). */
private const val CAP_HEIGHT = 0.71f

/** The space bar's label (SPEC §3.9, §11): the keyboard's name, or the privacy state's icon with "Not learning". */
@Composable
private fun SpaceLabel(look: KeyLook, color: Color) {
    val icon = when (look.privacy) {
        Privacy.NONE -> null
        Privacy.PASSWORD -> R.drawable.ic_password
        Privacy.NO_LEARNING -> R.drawable.ic_domino_mask
        Privacy.LOCKED -> R.drawable.ic_lock
    }
    val text = if (icon != null) stringResource(R.string.label_space_not_learning) else look.name
    // The label crossfades when the keyboard or the privacy state changes (SPEC §3.9)
    Crossfade(icon to text, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()) { (shownIcon, shownText) ->
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (shownIcon != null) {
                Icon(painterResource(shownIcon), contentDescription = null, tint = color, modifier = Modifier.size(16.dp.scaled()))
                Spacer(Modifier.width(4.dp.scaled()))
            }
            KeyText(shownText, 12.dp.scaled(), color, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun KeyIcon(@DrawableRes icon: Int, color: Color) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(KEY_ICON_SIZE.scaled()))
    }
}

/** A key's text in dp, not following font scale: keys are fixed-size glyphs (SPEC §3.2). */
@Composable
private fun KeyText(text: String, size: Dp, color: Color, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.headlineSmall) {
    val fontSize = with(LocalDensity.current) { size.toSp() }
    Text(
        text,
        modifier = modifier,
        color = color,
        maxLines = 1,
        softWrap = false,
        textAlign = TextAlign.Center,
        style = style.copy(fontSize = fontSize, lineHeight = fontSize),
    )
}

/** An editing command's icon, and its label for those that have one (SPEC §14: Select and the right column). */
@Composable
private fun EditContent(command: String, color: Color) {
    val icon = EDIT_ICONS[command] ?: return
    val label = editLabel(command)
    if (label == null) {
        KeyIcon(icon, color)
        return
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(24.dp.scaled()))
        KeyText(label, 12.dp.scaled(), color, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun editLabel(command: String): String? = when (command) {
    "select" -> stringResource(R.string.label_edit_select)
    "select_all" -> stringResource(R.string.label_edit_select_all)
    "copy" -> stringResource(R.string.label_edit_copy)
    "cut" -> stringResource(R.string.label_edit_cut)
    "paste" -> stringResource(R.string.label_edit_paste)
    else -> null
}

@Composable
private fun editDescription(command: String): String = when (command) {
    "left" -> stringResource(R.string.content_description_edit_left)
    "right" -> stringResource(R.string.content_description_edit_right)
    "up" -> stringResource(R.string.content_description_edit_up)
    "down" -> stringResource(R.string.content_description_edit_down)
    "line_start" -> stringResource(R.string.content_description_edit_line_start)
    "line_end" -> stringResource(R.string.content_description_edit_line_end)
    "text_start" -> stringResource(R.string.content_description_edit_text_start)
    "text_end" -> stringResource(R.string.content_description_edit_text_end)
    // "Wszystko" on the key, "Zaznacz wszystko" said (SPEC §23)
    "select_all" -> stringResource(R.string.content_description_edit_select_all)
    else -> editLabel(command).orEmpty()
}

private val EDIT_ICONS = mapOf(
    "left" to R.drawable.ic_keyboard_arrow_left,
    "right" to R.drawable.ic_keyboard_arrow_right,
    "up" to R.drawable.ic_keyboard_arrow_up,
    "down" to R.drawable.ic_keyboard_arrow_down,
    "line_start" to R.drawable.ic_first_page,
    "line_end" to R.drawable.ic_last_page,
    "text_start" to R.drawable.ic_vertical_align_top,
    "text_end" to R.drawable.ic_vertical_align_bottom,
    "select" to R.drawable.ic_select,
    "select_all" to R.drawable.ic_select_all,
    "copy" to R.drawable.ic_content_copy,
    "cut" to R.drawable.ic_content_cut,
    "paste" to R.drawable.ic_content_paste,
)

/**
 * Letters 28 dp, the number row 23, keypad digits 32, words such as `?123` 18 (owner, 6 Dec 2026: the keys looked empty, the glyphs too small for them; SPEC §3.2, §3.8, §5 had 24, 20, 28 and 14).
 */
private fun labelSize(size: LabelSize): Dp = when (size) {
    LabelSize.LETTER -> LETTER_SIZE
    LabelSize.NUMBER_ROW -> 23.dp
    LabelSize.KEYPAD -> 32.dp
    LabelSize.WORD -> KEY_WORD_SIZE
}

private val LETTER_SIZE = 28.dp
private val KEY_WORD_SIZE = 18.dp

/** A popup cell's word (a language's name, ".com"): the list's own size, not the keys'. */
private val WORD_SIZE = 14.dp

/** A key's icon (Shift, Delete, the action): larger than the SPEC's 24 dp, filling the key as the letters do (owner, 6 Dec 2026). */
private val KEY_ICON_SIZE = 30.dp

/** How much the glyphs on the keys are scaled: the keys' height over the standard one's ([KeySurface]); 1 outside the keys (the key preview and the popup keep their sizes in their own fixed bubbles). */
private val LocalGlyphScale = compositionLocalOf { 1f }

/** A size on a key, scaled with the key's height. */
@Composable
private fun Dp.scaled(): Dp = this * LocalGlyphScale.current

/** The corner hint and a phone key's letters. */
private val SMALL_SIZE = 12.dp

/** A layout's label, or the app's string it names ("@pause"). */
@Composable
private fun label(text: String): String = resolve(text, stringResource(R.string.label_key_pause), stringResource(R.string.label_key_wait))

private fun resolve(text: String, pause: String, wait: String): String = when (text) {
    "${Panels.LABEL_REF}pause" -> pause
    "${Panels.LABEL_REF}wait" -> wait
    else -> text
}

@DrawableRes
private fun actionIcon(action: Action): Int = when (action) {
    Action.ENTER -> R.drawable.ic_keyboard_return
    Action.GO -> R.drawable.ic_arrow_forward
    Action.SEARCH -> R.drawable.ic_search
    Action.SEND -> R.drawable.ic_send
    Action.NEXT -> R.drawable.ic_keyboard_tab
    Action.PREVIOUS -> R.drawable.ic_keyboard_tab_rtl
    Action.DONE -> R.drawable.ic_check
}

/** Icon keys and the words' keys say what they are (SPEC §19); letters speak for themselves. */
@Composable
private fun Modifier.keyDescription(key: Key, look: KeyLook): Modifier {
    val description = when (key.kind) {
        KeyKind.SHIFT -> stringResource(
            when (look.shift) {
                ShiftMode.OFF -> R.string.content_description_key_shift
                ShiftMode.ONCE -> R.string.content_description_key_shift_once
                ShiftMode.LOCKED -> R.string.content_description_key_caps_lock
            },
        )
        KeyKind.DELETE -> stringResource(R.string.content_description_key_delete)
        KeyKind.SYMBOLS, KeyKind.SYMBOLS_MORE -> stringResource(R.string.content_description_key_symbols)
        KeyKind.LETTERS -> stringResource(R.string.content_description_key_letters)
        // In `?123`'s place while searching emoji: back to them (SPEC §12.3)
        KeyKind.EMOJI -> stringResource(if (look.searching) R.string.content_description_back_to_emoji else R.string.content_description_key_emoji)
        KeyKind.ACTION -> stringResource(
            when (look.action) {
                Action.ENTER -> R.string.content_description_action_enter
                Action.GO -> R.string.content_description_action_go
                Action.SEARCH -> R.string.content_description_action_search
                Action.SEND -> R.string.content_description_action_send
                Action.NEXT -> R.string.content_description_action_next
                Action.PREVIOUS -> R.string.content_description_action_previous
                Action.DONE -> R.string.content_description_action_done
            },
        )
        KeyKind.EDIT -> editDescription(key.text)
        else -> return this
    }
    return semantics { contentDescription = description }
}

/** The key preview (SPEC §3.5): drawn in the frame the key went down, gone 70 ms after it came up. On the pressed key's own `secondaryContainer`, not the SPEC's `surface-container-highest` (owner, 6 Dec 2026): the pressed key rising over the finger, and on the dark ground no neutral surface is lighter than the keys' `surfaceBright`. */
@Composable
private fun PreviewBubble(controller: KeyboardController, preview: Preview, measures: Measures, width: Float) {
    val area = Bubble.place(preview.box.visual, width, measures.bubble, windowTop = -measures.keysTop)
    Floating(area, Modifier.shadow(BUBBLE_ELEVATION, BUBBLE_SHAPE).background(MaterialTheme.colorScheme.secondaryContainer, BUBBLE_SHAPE)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            KeyText(preview.text, 36.dp, MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
    if (!preview.held) {
        LaunchedEffect(preview) {
            delay(PREVIEW_LINGER_MS)
            controller.dropPreview(preview)
        }
    }
}

/** The long-press popup (SPEC §3.4): it grows out of the key's preview bubble into its rows, on the bubble's `secondaryContainer`, the selected choice in `primary`, round. */
@Composable
private fun PopupView(open: OpenPopup, measures: Measures, width: Float) {
    val layout = open.layout
    val from = Bubble.place(open.box.visual, width, measures.bubble, windowTop = -measures.keysTop)
    val grow = remember(open.box, layout) { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(grow) { grow.animateTo(1f, spec) }
    val t = grow.value
    val to = layout.container
    fun between(a: Float, b: Float) = a + (b - a) * t
    val area = Area(between(from.left, to.left), between(from.top, to.top), between(from.right, to.right), between(from.bottom, to.bottom))
    Floating(area, Modifier.shadow(BUBBLE_ELEVATION, BUBBLE_SHAPE).background(MaterialTheme.colorScheme.secondaryContainer, BUBBLE_SHAPE).clip(BUBBLE_SHAPE)) {
        layout.cells.forEachIndexed { row, cells ->
            cells.forEachIndexed { column, cell ->
                // Cells stay where they end up while the container grows around them
                Floating(cell.offset(-area.left, -area.top)) {
                    PopupChoice(layout.popup.rows[row][column], open.selected == row to column)
                }
            }
        }
    }
}

@Composable
private fun PopupChoice(cell: PopupCell, selected: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val color = if (selected) scheme.onPrimary else scheme.onSecondaryContainer
    Box(
        Modifier.fillMaxSize().then(if (selected) Modifier.background(scheme.primary, RoundedCornerShape(50)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        when {
            // The action key's new line (SPEC §3.7)
            cell.text == "\n" -> Icon(painterResource(R.drawable.ic_keyboard_return), contentDescription = stringResource(R.string.content_description_action_enter), tint = color, modifier = Modifier.size(24.dp))
            else -> {
                val text = label(cell.label)
                KeyText(text, if (text.codePointCount(0, text.length) > 1) WORD_SIZE else LETTER_SIZE, color)
            }
        }
    }
}

/** A box at [area], in the keys area's pixels (it may reach above the keys area, over the strip). */
@Composable
private fun Floating(area: Area, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    Box(
        Modifier
            .absoluteOffset { IntOffset(area.left.roundToInt(), area.top.roundToInt()) }
            .size(with(density) { area.width.toDp() }, with(density) { area.height.toDp() })
            .then(modifier),
    ) {
        content()
    }
}

private val BUBBLE_SHAPE = RoundedCornerShape(16.dp)

/** How far the keys and the strip's buttons are faded: all the way while a popup is open (a long press's list; owner, 6 Dec 2026); faded with M3's fast effects. */
@Composable
internal fun popupDim(controller: KeyboardController): State<Float> =
    // A state, read only where it's drawn: a fade doesn't compose the keys and the strip again at every frame (review)
    animateFloatAsState(if (controller.popup != null || controller.emojiTones != null) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "dim")

/**
 * Fades what this draws towards the keyboard's ground by [progress] (owner, 6 Dec 2026: the keys and buttons come close to the ground, darker on the dark one, lighter on the light one; a scrim, which only darkens, was tried and dropped): as a whole, down to M3's disabled opacity, as M3 shows what doesn't respond for now.
 */
internal fun Modifier.dimmed(progress: State<Float>): Modifier = graphicsLayer { alpha = 1f - progress.value * (1f - DISABLED_ALPHA) }

/** M3's opacity for disabled content (its components' 38%). */
private const val DISABLED_ALPHA = 0.38f

/** The key preview's and the popup's lift over the keys: M3's level 4, a level above the SPEC's 3, so their system shadow separates them from the keys below (owner, 6 Dec 2026: the system's own shadow, no strength of ours). */
private val BUBBLE_ELEVATION = 8.dp

/** SPEC §3.5: the bubble stays this long after the finger lifts, so a quick tap is still seen. */
private const val PREVIEW_LINGER_MS = 70L

/** The panels whose empty slots hold their own content (the emoji's grid, the clipboard's cards): touches there are theirs. */
private val PASS_THROUGH = setOf(PanelKind.EMOJI, PanelKind.CLIPBOARD)
