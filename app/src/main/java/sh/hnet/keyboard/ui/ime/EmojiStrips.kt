package sh.hnet.keyboard.ui.ime

import android.text.TextUtils.htmlEncode
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.hnet.keyboard.R
import sh.hnet.keyboard.ime.KeyboardController
import sh.hnet.keyboard.ui.components.TooltipIconButton

/**
 * The strip over the emoji panel (SPEC §12.1): one pill across it, "Search emoji"; a tap starts the search (§12.3).
 */
@Composable
fun EmojiSearchPill(controller: KeyboardController, height: Dp, dim: State<Float>) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(height).padding(horizontal = 8.dp).dimmed(dim), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(PILL_HEIGHT)
                .clip(CircleShape)
                .background(fieldColor())
                .clickable(role = Role.Button, onClick = controller::startEmojiSearch)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.hint_search_emoji), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/**
 * The strip while searching emoji (SPEC §12.3; owner, 7 Dec 2026: the query over the results, the strip two rows tall for the search, as SPEC's rejected alternative had it): the query's pill across the top row (its icon, the query, ✕ back to the emoji panel); below it the results in a row of 44 dp cells scrolling sideways, a tap typing one in the chosen tone, or "No emoji for **query**." where none matches. The window grows by the row when the search opens and shrinks when it closes, not while typing.
 */
@Composable
fun EmojiQueryStrip(controller: KeyboardController, height: Dp, dim: State<Float>) {
    val scheme = MaterialTheme.colorScheme
    val query = controller.emojiQuery.orEmpty()
    val results = controller.emojiResults
    Column(Modifier.fillMaxWidth().dimmed(dim)) {
        Row(Modifier.fillMaxWidth().height(height).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(PILL_HEIGHT)
                    .clip(CircleShape)
                    .background(fieldColor())
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = scheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(
                    query.ifEmpty { stringResource(R.string.hint_search_emoji) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (query.isEmpty()) scheme.onSurfaceVariant else scheme.onSurface,
                    maxLines = 1,
                    // The end of a long query, where the typing is
                    overflow = TextOverflow.StartEllipsis,
                    modifier = Modifier.weight(1f),
                )
                // The strip's icon color: the window has no surface setting one (owner, 7 Dec 2026: it was black on the dark theme)
                TooltipIconButton(
                    R.drawable.ic_close,
                    stringResource(R.string.tooltip_close_search),
                    onClick = controller::stopEmojiSearch,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = scheme.onSurfaceVariant),
                )
            }
        }
        // Edge to edge (owner, 7 Dec 2026): the row's padding inside its scroll
        Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.CenterStart) {
            val tone = controller.settings.emojiTone
            // As they were when the query emptied: a tap there would reorder them under the finger
            val recents = remember(query.isBlank()) { controller.emojiRecents }
            when {
                // Before a query, the recent ones as typed (owner, 7 Dec 2026)
                query.isBlank() -> EmojiRow(recents, query, controller::typeEmojiResult)
                results.isEmpty() -> {
                    val text = stringResource(R.string.msg_no_emoji_found, htmlEncode(query.trim()))
                    Text(
                        AnnotatedString.fromHtml(text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                else -> EmojiRow(results.map { it.inTone(tone) }, query, controller::typeEmojiResult)
            }
        }
    }
}

/** A row of emoji in 44 dp cells scrolling sideways, from its start for each new [query]. */
@Composable
private fun EmojiRow(emoji: List<String>, query: String, onTap: (String) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(query) { state.scrollToItem(0) }
    val size = with(LocalDensity.current) { RESULT_EMOJI.toSp() }
    LazyRow(
        state = state,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        items(emoji, key = { it }) { text ->
            Box(
                Modifier.size(RESULT_CELL).clip(CircleShape).clickable(role = Role.Button) { onTap(text) },
                contentAlignment = Alignment.Center,
            ) {
                Text(text, fontSize = size, lineHeight = size)
            }
        }
    }
}

/** The search's pills in the keys' color, as the correction pill (owner, 7 Dec 2026: `surfaceContainerHigh`, M3's search field on a page's `surface`, hardly showed on the keyboard's `surfaceContainer` in the light theme): white on the light ground, `surfaceBright` on the dark. */
@Composable
private fun fieldColor(): Color = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceBright else MaterialTheme.colorScheme.surfaceContainerLowest

/** SPEC §12.1, §12.3: the pills 40 dp tall, results in 44 dp cells. */
private val PILL_HEIGHT = 40.dp
private val RESULT_CELL = 44.dp
private val RESULT_EMOJI = 28.dp
