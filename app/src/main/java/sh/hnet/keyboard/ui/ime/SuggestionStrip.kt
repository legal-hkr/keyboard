package sh.hnet.keyboard.ui.ime

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.text.htmlEncode
import kotlinx.coroutines.delay
import sh.hnet.keyboard.R
import sh.hnet.keyboard.ime.FRESH_COPY_MS
import sh.hnet.keyboard.ime.FreshCopy
import sh.hnet.keyboard.ime.KeyboardController
import sh.hnet.keyboard.ime.Removal
import sh.hnet.keyboard.suggest.Suggestion
import sh.hnet.keyboard.ui.components.TooltipIconButton

/**
 * The strip while a word is being typed or a correction can be undone (SPEC §6.1–§6.3), after the window's tools button: three equal slots. Left the typed word (or, right after a correction, the typed word with `undo`), middle what space puts in (in the pill when it changes the word), right the next best; a tap puts a slot's word in. The tools button shows the tools row instead until the next letter.
 */
@Composable
fun SuggestionStrip(controller: KeyboardController, height: Dp, dim: State<Float>) {
    // While gliding its guess, after a glide its word and alternatives (SPEC §8.3–§8.4), in place of the typing's
    val suggestions = controller.glideStrip ?: controller.suggestions
    val undo = controller.undo
    val predicted = controller.predictions
    // No word being typed: the offer to undo a correction on the left, the predictions after the last word (2d-2) in the rest
    val slots = if (suggestions.middle == null) {
        val first = undo?.let { listOf(Suggestion(it.original, Suggestion.Kind.TYPED)) }.orEmpty()
        (first + predicted).take(3).let { it + List(3 - it.size) { null } }
    } else {
        listOf(suggestions.left, suggestions.middle, suggestions.right)
    }
    // The tools button is the window's (KeyboardWindow's ToolsToggle), kept across the strips so its icon can turn (owner, 7 Dec 2026)
    Row(
        modifier = Modifier.fillMaxWidth().height(height).padding(end = 4.dp).dimmed(dim),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A text copied in the last minute, in place of the predictions until a letter is typed (SPEC §7.3, owner 7 Dec 2026), not over a correction's undo offer (review), centered where the middle suggestion is (owner); the two crossfade (owner, 7 Dec 2026)
        val fresh = controller.freshCopy?.takeIf { suggestions.middle == null && undo == null }
        val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        AnimatedContent(fresh, Modifier.weight(1f).fillMaxHeight(), transitionSpec = { stripFade(effects) }, contentKey = { it != null }, label = "fresh copy") { copy ->
            if (copy != null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { FreshCopyChip(controller, copy) }
            } else {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    slots.forEachIndexed { index, slot ->
                        if (index > 0) {
                            // A line between two words, as Gboard's (owner, 6 Dec 2026); none beside an empty slot. Its place is kept either way, so the slots stay equal
                            Box(Modifier.width(DIVIDER_WIDTH).height(DIVIDER_HEIGHT)) {
                                if (slot != null && slots[index - 1] != null) VerticalDivider(thickness = DIVIDER_WIDTH)
                            }
                        }
                        // As tall as the tools button, not the strip (owner, 6 Dec 2026)
                        Slot(slot, undo = index == 0 && undo != null && slot?.word == undo.original, onPick = controller::pick, onHold = controller::askRemove, modifier = Modifier.weight(1f).height(SLOT_HEIGHT))
                    }
                }
            }
        }
    }
}

/** The strip's contents crossfading (owner, 7 Dec 2026) on [spec] (M3's fast effects spring), the size not animated (the window's height doesn't move in steps). */
internal fun AnimatedContentTransitionScope<*>.stripFade(spec: FiniteAnimationSpec<Float>): ContentTransform =
    fadeIn(spec) togetherWith fadeOut(spec) using SizeTransform(clip = false) { _, _ -> snap() }

/** The Voice input tool (SPEC §15) at a strip's end: on the keys' color, as the fresh copy's chip (owner, 7 Dec 2026). */
@Composable
internal fun VoiceButton(controller: KeyboardController) {
    TooltipIconButton(
        R.drawable.ic_mic,
        stringResource(R.string.tooltip_voice_input),
        onClick = { controller.onVoiceInput() },
        colors = IconButtonDefaults.iconButtonColors(containerColor = stripSurface(), contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    )
}

/** The strip's own surfaces (the correction pill, the fresh copy, Voice input) in the keys' color: white on the light ground, `surfaceBright` on the dark one. */
@Composable
internal fun stripSurface(): Color = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceBright else MaterialTheme.colorScheme.surfaceContainerLowest

/** One of the password manager's offers: its view (drawn by the manager) and whether the manager pins it (kept in sight, not scrolled away). */
class AutofillChip(val view: View, val pinned: Boolean)

/**
 * The password manager's offers (SPEC §6.8, Board 09), after the window's tools button: its chips 8 dp apart in a row that scrolls sideways, the pinned ones after it, always in sight (review); the manager draws each chip in the keyboard's style. The row is Android's own `HorizontalScrollView`, as `androidx.autofill` shows it: the chips are the manager's surfaces over the window, clipped by the views they're in, which Compose's scrolling isn't (review: they slid over the tools button). They don't fade under a popup, so they hide while one is open or a key's bubble shows (both may rise over the strip).
 */
@Composable
fun AutofillStrip(controller: KeyboardController, chips: List<AutofillChip>, height: Dp, dim: State<Float>) {
    val hidden = controller.popup != null || controller.preview != null || controller.emojiTones != null
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    Row(
        modifier = Modifier.fillMaxWidth().height(height).padding(end = 4.dp).dimmed(dim),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AndroidView(
            factory = { context ->
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val scrolled = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    addView(HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        isFillViewport = false
                        addView(scrolled)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                }
            },
            update = { row ->
                val scroll = row.getChildAt(0) as HorizontalScrollView
                val scrolled = scroll.getChildAt(0) as LinearLayout
                val (pinned, rest) = chips.partition { it.pinned }
                fun place(into: LinearLayout, list: List<AutofillChip>, first: Int) {
                    list.forEachIndexed { index, chip ->
                        val view = chip.view
                        val at = first + index
                        if (into.getChildAt(at) !== view) {
                            // A view has one parent: one the strip had before (shown again after the tools) leaves it first
                            (view.parent as? ViewGroup)?.removeView(view)
                            into.addView(view, at, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = gap })
                        }
                        view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
                    }
                    while (into.childCount > first + list.size) into.removeViewAt(into.childCount - 1)
                }
                place(scrolled, rest, 0)
                place(row, pinned, 1)
            },
            modifier = Modifier.weight(1f).fillMaxHeight().padding(end = 4.dp),
        )
    }
}

/** One slot: its word on a round touch target; the correction in a pill on `surface-bright` (SPEC §6.2), the undo offer with its icon (§6.3). */
@Composable
private fun Slot(slot: Suggestion?, undo: Boolean, onPick: (Suggestion) -> Unit, onHold: (Suggestion) -> Unit, modifier: Modifier) {
    if (slot == null) {
        Spacer(modifier)
        return
    }
    val undoLabel = stringResource(R.string.content_description_undo_correction, slot.word)
    Box(
        modifier
            // Its highlight clear of the lines between the slots (owner, 6 Dec 2026)
            .padding(horizontal = SLOT_GAP)
            .clip(CircleShape)
            // A long press only where there's something to forget (a learned word); a dictionary's word: nothing, no vibration (SPEC §6.5)
            .combinedClickable(onLongClick = if (slot.learned) ({ onHold(slot) }) else null) { onPick(slot) }
            .then(if (undo) Modifier.semantics { contentDescription = undoLabel } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (slot.kind == Suggestion.Kind.CORRECTION || slot.kind == Suggestion.Kind.GLIDE) {
            // The keys' color: white on the light ground, surfaceBright on the dark one (owner, 6 Dec 2026)
            Surface(shape = CircleShape, color = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceBright else MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.height(PILL_HEIGHT)) {
                Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(slot.word, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
            }
        } else {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (undo) {
                    Icon(painterResource(R.drawable.ic_undo), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(UNDO_ICON))
                    Spacer(Modifier.width(4.dp))
                }
                Text(slot.word, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            }
        }
    }
}

/** "Remove word from learned words?" (or "Stop suggesting second after first?" for a prediction) with Cancel and Remove (SPEC §6.5: one line, the card pair's buttons). */
@Composable
internal fun RemoveQuestion(removal: Removal, height: Dp, dim: State<Float>, onCancel: () -> Unit, onRemove: () -> Unit) {
    val word = stringResource(R.string.msg_remove_learned_word)
    val pair = stringResource(R.string.msg_remove_prediction)
    val text = remember(word, pair, removal) {
        AnnotatedString.fromHtml(
            when (removal) {
                is Removal.Word -> word.format(removal.word.htmlEncode())
                is Removal.Pair -> pair.format(removal.first.htmlEncode(), removal.second.htmlEncode())
            },
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(height).padding(horizontal = 12.dp).dimmed(dim),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onCancel, modifier = Modifier.height(BUTTON_HEIGHT), contentPadding = ButtonDefaults.SmallContentPadding) { Text(stringResource(R.string.button_cancel)) }
        FilledTonalButton(onClick = onRemove, modifier = Modifier.height(BUTTON_HEIGHT), contentPadding = ButtonDefaults.SmallContentPadding) { Text(stringResource(R.string.label_remove)) }
    }
}

private val PILL_HEIGHT = 36.dp
private val BUTTON_HEIGHT = 40.dp
private val SLOT_HEIGHT = 40.dp
private val SLOT_GAP = 4.dp
private val DIVIDER_WIDTH = 1.dp
private val DIVIDER_HEIGHT = 20.dp
private val UNDO_ICON = 18.dp

/**
 * The fresh copy's chip (SPEC §7.3): `content_paste` and the text's first line, at most 200 dp, a sensitive one masked (it pastes as it is); in the keys' color, as the correction pill (owner, 7 Dec 2026: the strip's surfaces stand out from its ground so). A tap pastes it; its minute over, it goes.
 */
@Composable
private fun FreshCopyChip(controller: KeyboardController, copy: FreshCopy) {
    LaunchedEffect(copy) {
        delay((FRESH_COPY_MS - (System.currentTimeMillis() - copy.time)).coerceAtLeast(0))
        controller.expireFreshCopy()
    }
    val scheme = MaterialTheme.colorScheme
    val label = if (copy.sensitive) MASKED else copy.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty().take(CHIP_CHARACTERS)
    val description = stringResource(R.string.content_description_fresh_copy)
    // Full round (owner, 7 Dec 2026), as the strip's pill
    AssistChip(
        onClick = controller::pasteFreshCopy,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = FRESH_COPY_WIDTH)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_content_paste), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
        shape = CircleShape,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = stripSurface(),
            labelColor = scheme.onSurface,
            leadingIconContentColor = scheme.onSurfaceVariant,
        ),
        border = null,
        modifier = Modifier.semantics { contentDescription = description },
    )
}

/** A sensitive copy's stand-in (SPEC §7.3: the masked text, not a separator). */
private const val MASKED = "••••••••"

private val FRESH_COPY_WIDTH = 200.dp

/** More than the chip's 200 dp can show (review: a long line measured whole). */
private const val CHIP_CHARACTERS = 200
