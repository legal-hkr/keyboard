package sh.hnet.keyboard.ui.ime

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import sh.hnet.keyboard.R
import sh.hnet.keyboard.emoji.Emoji
import sh.hnet.keyboard.emoji.EmojiCategory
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
fun EmojiPanel(controller: KeyboardController, grid: Area, bar: Area, gridState: LazyGridState) {
    val set = controller.emoji ?: return
    // The recent ones as they were when the panel opened: a tap adding to them would move the grid under the finger (review)
    val recents = remember(set) { controller.emojiRecents }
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
    LazyHorizontalGrid(
        rows = GridCells.Fixed(ROWS),
        state = gridState,
        modifier = Modifier.placed(grid),
    ) {
        items.forEach { item ->
            when (item) {
                is GridItem.Gap -> item(key = "gap-${item.category.id}", span = { GridItemSpan(maxLineSpan) }) {
                    // One more of the space between two emoji: twice it between the categories
                    Spacer(Modifier.width(gap))
                }
                // Keyed by category and emoji, not by place: the grid keeps its position by key (review)
                is GridItem.Item -> item(key = "${item.category.id}-${item.emoji.text}") {
                    val interactions = remember { MutableInteractionSource() }
                    // The keys' vibration as the finger comes down, as on the keys (review)
                    LaunchedEffect(interactions) {
                        interactions.interactions.collect { if (it is PressInteraction.Press) controller.emojiDown() }
                    }
                    Box(
                        Modifier
                            .size(column, cell)
                            .clickable(interactionSource = interactions, indication = ripple()) { controller.typeEmoji(item.emoji.text) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(item.emoji.text, fontSize = emojiSize, lineHeight = emojiSize)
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
    LazyRow(state = barState, modifier = Modifier.placed(bar), verticalAlignment = Alignment.CenterVertically) {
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

/** Four rows (owner, 7 Dec 2026: without the headers, one more than SPEC §12.1's grid showed). */
private const val ROWS = 4

/** The emoji at most 32 dp (SPEC §12.1; not following the font scale: the keys' glyphs don't either), else this share of its cell. */
private val EMOJI_SIZE = 32.dp
private const val EMOJI_SHARE = 0.78f
