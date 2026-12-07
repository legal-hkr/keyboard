package sh.hnet.keyboard.ui.ime

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import sh.hnet.keyboard.R
import sh.hnet.keyboard.clipboard.Clip
import sh.hnet.keyboard.clipboard.ClipHistory
import sh.hnet.keyboard.ime.KeyboardController
import sh.hnet.keyboard.layout.Box as Area

/** One cell of the clips' grid: a section's header, or a clip. */
private sealed interface ClipItem {
    data class Header(val pinned: Boolean) : ClipItem

    data class Item(val clip: Clip) : ClipItem
}

/**
 * The clipboard panel over the keys area's empty slots (SPEC §13.1): the clips in [grid] – two columns of cards, Pinned first, then Recent, newest first; a tap pastes and the panel stays, a long press offers Pin or Unpin and Delete –; Clear all at the end of [bar] (the recent clips go, Undo in a snackbar inside the panel); before the first unlock, with the history off or empty, a sentence instead.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClipboardPanel(controller: KeyboardController, grid: Area, bar: Area) {
    val scheme = MaterialTheme.colorScheme
    val clips = controller.clips
    val snackbars = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val dim = popupDim(controller)
    val cleared = stringResource(R.string.msg_history_cleared)
    val undo = stringResource(R.string.button_undo)
    val pinLimit = stringResource(R.string.msg_pin_limit)
    Box(Modifier.placed(grid).dimmed(dim)) {
        when {
            controller.locked -> Message(stringResource(R.string.msg_clipboard_locked))
            controller.clipsUnreadable -> Message(stringResource(R.string.msg_clipboard_unreadable))
            !controller.settings.clipboardHistory -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.msg_clipboard_off), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = { controller.onClipboardOn() }) { Text(stringResource(R.string.button_turn_on)) }
            }
            clips.isEmpty() -> Message(stringResource(R.string.msg_clipboard_empty))
            else -> {
                val pinned = clips.filter { it.pinned }
                val recent = clips.filter { !it.pinned }
                val items = buildList {
                    if (pinned.isNotEmpty()) {
                        add(ClipItem.Header(pinned = true))
                        pinned.forEach { add(ClipItem.Item(it)) }
                    }
                    if (recent.isNotEmpty()) {
                        add(ClipItem.Header(pinned = false))
                        recent.forEach { add(ClipItem.Item(it)) }
                    }
                }
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalItemSpacing = 8.dp,
                ) {
                    items(
                        items,
                        // The text itself: unique in the history (review: hash codes collide, and a repeated key crashes the grid)
                        key = { item -> if (item is ClipItem.Header) "header-${item.pinned}" else "clip-" + (item as ClipItem.Item).clip.text },
                        span = { item -> if (item is ClipItem.Header) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
                    ) { item ->
                        when (item) {
                            is ClipItem.Header -> Text(
                                stringResource(if (item.pinned) R.string.label_clipboard_pinned else R.string.label_clipboard_recent),
                                style = MaterialTheme.typography.titleSmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                            )
                            is ClipItem.Item -> ClipCard(
                                item.clip,
                                onPaste = { controller.pasteClip(item.clip.text) },
                                onPin = { pin ->
                                    // The limit only where it's the reason (review: a clip gone meanwhile said so too)
                                    if (!controller.pinClip(item.clip.text, pin) && pin && controller.clips.count { it.pinned } >= ClipHistory.MAX_PINNED) scope.launch {
                                        snackbars.currentSnackbarData?.dismiss()
                                        snackbars.showSnackbar(pinLimit, duration = SnackbarDuration.Short)
                                    }
                                },
                                onDelete = { controller.removeClip(item.clip.text) },
                            )
                        }
                    }
                }
            }
        }
        // Undo inside the panel (SPEC §13.1), the family's snackbar for its time
        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter))
    }
    // Clear all at the bar's end, while there are recent clips
    if (controller.settings.clipboardHistory && !controller.locked && clips.any { !it.pinned }) {
        Box(Modifier.placed(bar).dimmed(dim), contentAlignment = Alignment.CenterEnd) {
            TextButton(
                onClick = {
                    val removed = controller.clearClips()
                    if (removed.isNotEmpty()) scope.launch {
                        snackbars.currentSnackbarData?.dismiss()
                        if (snackbars.showSnackbar(cleared, actionLabel = undo, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) controller.restoreClips(removed)
                    }
                },
            ) {
                Icon(painterResource(R.drawable.ic_clear_all), contentDescription = null, tint = scheme.onSurface, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.button_clear_all), color = scheme.onSurface)
            }
        }
    }
}

/** A clip (SPEC §13.1): a card in the keys' color, its text up to four lines, `keep` at the top end when pinned; a tap pastes, a long press opens its menu. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ClipCard(clip: Clip, onPaste: () -> Unit, onPin: (Boolean) -> Unit, onDelete: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    // The keys' color, as the search's pills: `surfaceBright` alone hardly shows on the light ground (owner, 7 Dec 2026)
    val card = if (isSystemInDarkTheme()) scheme.surfaceBright else scheme.surfaceContainerLowest
    Box {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(CARD_SHAPE)
                .background(card)
                .combinedClickable(onClick = onPaste, onLongClick = { menu = true })
                .padding(12.dp),
        ) {
            Text(
                // What four lines can show: a long text isn't measured whole on the main thread (review)
                clip.text.take(CARD_CHARACTERS),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = if (clip.pinned) 20.dp else 0.dp),
            )
            if (clip.pinned) {
                Icon(painterResource(R.drawable.ic_keep), contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp).align(Alignment.TopEnd))
            }
        }
        // The family's menu (Dialer's, the dictionary row's): Pin or Unpin, then Delete in the error color, last
        DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (clip.pinned) R.string.menu_unpin else R.string.menu_pin), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(if (clip.pinned) R.drawable.ic_keep_off else R.drawable.ic_keep), contentDescription = null, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(0, 2).shape,
                    onClick = {
                        menu = false
                        onPin(!clip.pinned)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.menu_delete), color = scheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = scheme.error, modifier = Modifier.size(20.dp)) },
                    shape = MenuDefaults.itemShape(1, 2).shape,
                    onClick = {
                        menu = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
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

private val CARD_SHAPE = RoundedCornerShape(12.dp)

/** More than four lines of a card can hold. */
private const val CARD_CHARACTERS = 1000
