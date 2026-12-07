package sh.hnet.keyboard.ui.ime

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import sh.hnet.keyboard.R
import sh.hnet.keyboard.emoji.Emoji
import sh.hnet.keyboard.emoji.EmojiCategory
import sh.hnet.keyboard.emoji.SkinTone
import sh.hnet.keyboard.ime.EmojiTones
import sh.hnet.keyboard.ime.KeyboardController
import sh.hnet.keyboard.layout.Box as Area
import sh.hnet.keyboard.ui.components.TooltipIconToggleButton

/** One cell of the grid: an emoji, or the gap before a category (one column, all rows). */
private sealed interface GridItem {
    data class Gap(val category: EmojiCategory) : GridItem

    data class Item(val emoji: Emoji, val category: EmojiCategory) : GridItem
}

/**
 * The emoji panel over the keys area's empty slots (SPEC §12.1, owner 7 Dec 2026: no headers, four rows, scrolling sideways): the grid in [grid], four rows of emoji filled column by column (twice as much space between the columns as between the rows), the recent ones first (left out while there are none), the categories one after another with a gap twice the emoji's own between them; the categories' bar in [bar], between `ABC` and Delete, its current one following the grid and a tap scrolling the grid to it. A tap types the emoji and the panel stays.
 */
@Composable
fun EmojiPanel(controller: KeyboardController, grid: Area, bar: Area, gridState: LazyGridState, inset: Pair<Float, Float> = 0f to 0f) {
    val set = controller.emoji ?: return
    // The recent ones as typed, followed while they're out of sight (owner, 7 Dec 2026: they waited for the panel to open again); in sight they stay as they are, a tap there would reorder them under the finger (review). The grid keeps its place by key, so a change out of sight doesn't move it
    var recents by remember(set) { mutableStateOf(controller.emojiRecents) }
    LaunchedEffect(set, gridState) {
        snapshotFlow { controller.emojiRecents to gridState.layoutInfo.visibleItemsInfo.any { (it.key as? String)?.startsWith(RECENT_KEY) == true } }
            .collect { (latest, inSight) -> if (!inSight) recents = latest }
    }
    val items = remember(set, recents) {
        buildList {
            val categories = buildList {
                if (recents.isNotEmpty()) add(EmojiCategory.RECENT to recents.map { Emoji(it) })
                set.categories.forEach { (category, emoji) -> add(category to emoji) }
            }
            categories.forEachIndexed { index, (category, emoji) ->
                if (index > 0) add(GridItem.Gap(category))
                emoji.forEach { add(GridItem.Item(it, category)) }
            }
        }
    }
    // Each category with its first emoji's place in the grid
    val starts = remember(items) { items.withIndex().filter { (index, item) -> item is GridItem.Item && (index == 0 || items[index - 1] is GridItem.Gap) }.map { (it.value as GridItem.Item).category to it.index } }
    val scope = rememberCoroutineScope()
    val current by remember(starts) {
        derivedStateOf { starts.lastOrNull { it.second <= gridState.firstVisibleItemIndex }?.first ?: starts.firstOrNull()?.first }
    }
    val density = LocalDensity.current
    // Four rows filling the grid's height, the emoji at most 32 dp; across, twice the space the rows leave between them (owner, 7 Dec 2026: square cells were too tight sideways)
    val cell = with(density) { ((grid.bottom - grid.top) / ROWS).toDp() }
    val emoji = minOf(EMOJI_SIZE, cell * EMOJI_SHARE)
    val emojiSize = with(density) { emoji.toSp() }
    val gap = (cell - emoji) * 2
    val column = emoji + gap
    val tone = controller.settings.emojiTone
    // Where the grid is on screen, to place the skin tones' popup in the keys area; the values a running hold reads (review: it kept the ones it started with)
    var gridOrigin by remember { mutableStateOf(Offset.Zero) }
    val currentGrid by rememberUpdatedState(grid)
    val currentTone by rememberUpdatedState(tone)
    val dim = popupDim(controller)
    val popupCell = with(density) { POPUP_CELL.toPx() }
    LazyHorizontalGrid(
        rows = GridCells.Fixed(ROWS),
        state = gridState,
        // Faded with the keys under a popup (the tones' too; review)
        modifier = Modifier.placed(grid).dimmed(dim).onGloballyPositioned { gridOrigin = it.positionInRoot() },
        // Where the emoji start and end at rest (the keys' margins), scrolling out to the edges
        contentPadding = with(density) { PaddingValues(start = inset.first.toDp(), end = inset.second.toDp()) },
    ) {
        items.forEach { item ->
            when (item) {
                is GridItem.Gap -> item(key = "gap-${item.category.id}", span = { GridItemSpan(maxLineSpan) }) {
                    // One more of the space between two emoji: twice it between the categories
                    Spacer(Modifier.width(gap))
                }
                // Keyed by category and emoji, not by place: the grid keeps its position by key (review)
                is GridItem.Item -> item(key = "${item.category.id}-${item.emoji.text}") {
                    // A recent one as it was typed; the others in the chosen tone (owner, 7 Dec 2026: one for all)
                    val shown = if (item.category == EmojiCategory.RECENT) item.emoji.text else item.emoji.inTone(tone)
                    val choices = if (item.category == EmojiCategory.RECENT) emptyList() else item.emoji.choices
                    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
                    val interactions = remember { MutableInteractionSource() }
                    Box(
                        Modifier
                            .size(column, cell)
                            .onGloballyPositioned { place = it }
                            .indication(interactions, ripple())
                            // One detector for the tap and the hold (review: with a click beside it, the hold never came): the grid's scroll takes a finger that moves first
                            .pointerInput(shown, choices) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    // A touch that stops the grid's fling is only that
                                    if (gridState.isScrollInProgress) return@awaitEachGesture
                                    var press: PressInteraction.Press? = null
                                    // The keys' vibration and the ripple once the finger stays (or lifts): a swipe of the grid gives neither (review)
                                    val pressed = {
                                        if (press == null) {
                                            controller.emojiDown()
                                            press = PressInteraction.Press(down.position).also { interactions.tryEmit(it) }
                                        }
                                    }
                                    // The keyboard's own long-press delay, as on the keys (owner, 7 Dec 2026)
                                    val hold = if (choices.isEmpty()) Long.MAX_VALUE else controller.settings.longPressMs.coerceAtLeast(PRESS_DELAY_MS + 1)
                                    var outcome = withTimeoutOrNull(PRESS_DELAY_MS) { awaitOutcome(down) }
                                    if (outcome == null) {
                                        pressed()
                                        outcome = withTimeoutOrNull(hold - PRESS_DELAY_MS) { awaitOutcome(down) }
                                    }
                                    if (outcome == Outcome.TAPPED) pressed()
                                    press?.let { interactions.tryEmit(if (outcome == Outcome.TAPPED) PressInteraction.Release(it) else PressInteraction.Cancel(it)) }
                                    when (outcome) {
                                        Outcome.TAPPED -> controller.typeEmoji(shown)
                                        Outcome.GONE -> Unit
                                        // Held: the tones, unless another finger holds an emoji already (review: two held fought over one popup)
                                        null -> {
                                            if (choices.isEmpty() || controller.emojiTones != null) return@awaitEachGesture
                                            val coordinates = place?.takeIf { it.isAttached } ?: return@awaitEachGesture
                                            val at = coordinates.positionInRoot()
                                            val area = currentGrid
                                            // The held emoji in the keys area's coordinates
                                            val anchor = Area(at.x - gridOrigin.x + area.left, at.y - gridOrigin.y + area.top, at.x - gridOrigin.x + area.left + coordinates.size.width, at.y - gridOrigin.y + area.top + coordinates.size.height)
                                            val current = currentTone.ordinal
                                            val popupWidth = popupCell * choices.size
                                            // The current tone under the finger (as a key's popup: lifting where it came down keeps it), within the keys' block
                                            val left = (anchor.left + down.position.x - (current + 0.5f) * popupCell).coerceIn(area.left, (area.right - popupWidth).coerceAtLeast(area.left))
                                            val top = anchor.top - popupCell - POPUP_GAP.toPx()
                                            controller.emojiLongPress()
                                            controller.emojiTones = EmojiTones(choices, Area(left, top, left + popupWidth, top + popupCell), current)
                                            var moved = false
                                            try {
                                                while (true) {
                                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                                                    // Below the held emoji's row, none (a cancel); until the finger moves, the current tone
                                                    val selected = when {
                                                        anchor.top + change.position.y > anchor.bottom -> -1
                                                        !moved -> current
                                                        else -> ((anchor.left + change.position.x - left) / popupCell).toInt().coerceIn(0, choices.lastIndex)
                                                    }
                                                    controller.emojiTones = controller.emojiTones?.copy(selected = selected)
                                                    if (!change.pressed) {
                                                        // Compose's cancel arrives as a lift already consumed: nothing typed (as on the keys)
                                                        if (!change.isConsumed && selected >= 0) controller.chooseTone(choices[selected], SkinTone.entries[selected])
                                                        change.consume()
                                                        break
                                                    }
                                                    change.consume()
                                                }
                                            } finally {
                                                controller.emojiTones = null
                                            }
                                        }
                                    }
                                }
                            }
                            .semantics {
                                // The click's semantics a raw detector lacks (review: TalkBack's double tap typed nothing)
                                role = Role.Button
                                onClick { controller.typeEmoji(shown); true }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(shown, fontSize = emojiSize, lineHeight = emojiSize)
                    }
                }
            }
        }
    }
    val barState = rememberLazyListState()
    val shown = starts.map { it.first }
    // The current category kept in view as the grid scrolls (SPEC §12.1)
    LaunchedEffect(current) {
        val index = shown.indexOf(current)
        if (index >= 0) barState.animateScrollToItem(index)
    }
    val scheme = MaterialTheme.colorScheme
    val colors = IconButtonDefaults.iconToggleButtonColors(
        contentColor = scheme.onSurfaceVariant,
        checkedContainerColor = scheme.secondaryContainer,
        checkedContentColor = scheme.onSecondaryContainer,
    )
    LazyRow(state = barState, modifier = Modifier.placed(bar).dimmed(dim), verticalAlignment = Alignment.CenterVertically) {
        items(shown.size, key = { shown[it].id }) { index ->
            val category = shown[index]
            val checked = category == current
            TooltipIconToggleButton(
                if (checked) categoryIcon(category).filled else categoryIcon(category).outlined,
                stringResource(categoryName(category)),
                checked = checked,
                onCheckedChange = {
                    val target = starts.firstOrNull { it.first == category }?.second ?: return@TooltipIconToggleButton
                    scope.launch { gridState.animateScrollToItem(target) }
                },
                colors = colors,
            )
        }
    }
}

/** The skin tones over the held emoji (SPEC §12.2), as a key's long-press popup: the preview's bubble with the chosen cell on `primary`; drawn with the key popups, over the keys and the one-handed buttons. */
@Composable
internal fun EmojiTonesView(tones: EmojiTones) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val emojiSize = with(density) { EMOJI_SIZE.toSp() }
    Row(
        Modifier
            .absoluteOffset { IntOffset(tones.area.left.roundToInt(), tones.area.top.roundToInt()) }
            .size(with(density) { (tones.area.right - tones.area.left).toDp() }, with(density) { (tones.area.bottom - tones.area.top).toDp() })
            .shadow(POPUP_ELEVATION, POPUP_SHAPE)
            .background(scheme.secondaryContainer, POPUP_SHAPE),
    ) {
        tones.choices.forEachIndexed { index, choice ->
            Box(
                Modifier.weight(1f).fillMaxHeight().padding(4.dp).then(if (index == tones.selected) Modifier.background(scheme.primary, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(choice, fontSize = emojiSize, lineHeight = emojiSize)
            }
        }
    }
}

/** How a press on an emoji ended before a hold: tapped, or gone (the grid's scroll, a cancel, the finger off the cell); still held is no outcome yet. */
private enum class Outcome { TAPPED, GONE }

/**
 * Follows [down]'s finger in the Final pass, after the grid's scroll has had it (review: a move past the slop alone threw away a tap that only drifted): a lift inside the cell is a tap where it isn't Compose's cancel (consumed); a move the scroll took, or out of the cell, is gone.
 */
private suspend fun AwaitPointerEventScope.awaitOutcome(down: PointerInputChange): Outcome {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: return Outcome.GONE
        val inside = change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat()
        if (!change.pressed) return if (!change.isConsumed && inside) Outcome.TAPPED else Outcome.GONE
        if (change.isConsumed || !inside) return Outcome.GONE
    }
}

/** The keys of the recent ones' cells begin so. */
private val RECENT_KEY = "${EmojiCategory.RECENT.id}-"

/** The ripple and the vibration wait this long for a swipe to show itself (Android's tap timeout). */
private const val PRESS_DELAY_MS = 100L

/** At [area]'s place and size in the keys area (pixels). */
@Composable
private fun Modifier.placed(area: Area): Modifier {
    val density = LocalDensity.current
    return this
        .absoluteOffset { IntOffset(area.left.roundToInt(), area.top.roundToInt()) }
        .size(with(density) { (area.right - area.left).toDp() }, with(density) { (area.bottom - area.top).toDp() })
}

private class CategoryIcon(@DrawableRes val filled: Int, @DrawableRes val outlined: Int)

/** The category's icon (SPEC §12.1): filled while current, outlined otherwise. */
private fun categoryIcon(category: EmojiCategory): CategoryIcon = when (category) {
    EmojiCategory.RECENT -> CategoryIcon(R.drawable.ic_schedule, R.drawable.ic_schedule_outlined)
    EmojiCategory.SMILEYS -> CategoryIcon(R.drawable.ic_mood, R.drawable.ic_mood_outlined)
    EmojiCategory.PEOPLE -> CategoryIcon(R.drawable.ic_emoji_people, R.drawable.ic_emoji_people_outlined)
    EmojiCategory.NATURE -> CategoryIcon(R.drawable.ic_pets, R.drawable.ic_pets_outlined)
    EmojiCategory.FOOD -> CategoryIcon(R.drawable.ic_restaurant, R.drawable.ic_restaurant_outlined)
    EmojiCategory.TRAVEL -> CategoryIcon(R.drawable.ic_directions_car, R.drawable.ic_directions_car_outlined)
    EmojiCategory.ACTIVITIES -> CategoryIcon(R.drawable.ic_sports_soccer, R.drawable.ic_sports_soccer_outlined)
    EmojiCategory.OBJECTS -> CategoryIcon(R.drawable.ic_lightbulb, R.drawable.ic_lightbulb_outlined)
    EmojiCategory.SYMBOLS -> CategoryIcon(R.drawable.ic_emoji_symbols, R.drawable.ic_emoji_symbols_outlined)
    EmojiCategory.FLAGS -> CategoryIcon(R.drawable.ic_flag, R.drawable.ic_flag_outlined)
}

@StringRes
private fun categoryName(category: EmojiCategory): Int = when (category) {
    EmojiCategory.RECENT -> R.string.label_emoji_recent
    EmojiCategory.SMILEYS -> R.string.label_emoji_smileys
    EmojiCategory.PEOPLE -> R.string.label_emoji_people
    EmojiCategory.NATURE -> R.string.label_emoji_nature
    EmojiCategory.FOOD -> R.string.label_emoji_food
    EmojiCategory.TRAVEL -> R.string.label_emoji_travel
    EmojiCategory.ACTIVITIES -> R.string.label_emoji_activities
    EmojiCategory.OBJECTS -> R.string.label_emoji_objects
    EmojiCategory.SYMBOLS -> R.string.label_emoji_symbols
    EmojiCategory.FLAGS -> R.string.label_emoji_flags
}

/** The tones' popup: cells as a key popup's (48 dp), lifted as the key preview (level 4), its gap over the emoji. */
private val POPUP_CELL = 48.dp
private val POPUP_GAP = 4.dp
private val POPUP_ELEVATION = 8.dp
private val POPUP_SHAPE = RoundedCornerShape(16.dp)

/** Four rows (owner, 7 Dec 2026: without the headers, one more than SPEC §12.1's grid showed). */
private const val ROWS = 4

/** The emoji at most 32 dp (SPEC §12.1; not following the font scale: the keys' glyphs don't either), else this share of its cell. */
private val EMOJI_SIZE = 32.dp
private const val EMOJI_SHARE = 0.78f
