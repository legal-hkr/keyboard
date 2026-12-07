@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.settings

import android.content.res.Resources
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.core.text.htmlEncode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.R
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.layout.LanguageChoice
import sh.hnet.keyboard.layout.LayoutStore
import sh.hnet.keyboard.ui.components.DestructiveButton
import sh.hnet.keyboard.ui.components.LazySettingsPage
import sh.hnet.keyboard.ui.components.LocalMessageScope
import sh.hnet.keyboard.ui.components.LocalSnackbars
import sh.hnet.keyboard.ui.components.MAIN_ACTION_CLEARANCE
import sh.hnet.keyboard.ui.components.MainActionButton
import sh.hnet.keyboard.ui.components.SETTINGS_GROUP_GAP
import sh.hnet.keyboard.ui.components.SETTINGS_ROW_GAP
import sh.hnet.keyboard.ui.components.SettingsActionRow
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsPage
import sh.hnet.keyboard.ui.components.SettingsRadioRow
import sh.hnet.keyboard.ui.components.SettingsSwitchRow
import sh.hnet.keyboard.ui.components.SingleChoiceDialog
import sh.hnet.keyboard.ui.components.SwipeToRemove
import sh.hnet.keyboard.ui.components.dragHandle
import sh.hnet.keyboard.ui.components.groupShapes
import sh.hnet.keyboard.ui.components.mainActionPlace
import sh.hnet.keyboard.ui.components.moveActions
import sh.hnet.keyboard.ui.components.rememberReorderState
import sh.hnet.keyboard.ui.components.reorderableItem
import sh.hnet.keyboard.ui.components.settingsRowColors

/** The layout files, shared with the keyboard. */
@Composable
internal fun layoutStore(): LayoutStore = (LocalContext.current.applicationContext as KeyboardApplication).layouts

/** The phone's language, not the app's own: the pairing follows it (SPEC §3.11). */
private fun phoneLanguage(): String = Resources.getSystem().configuration.locales[0].language

/** A language's own name ("Polski", "English"); Emoji's, as Android's switch names it. */
internal fun LayoutStore.name(tag: String): String = if (tag == LayoutStore.EMOJI) EMOJI_NAME else keyboardFor(tag).name

private const val EMOJI_NAME = "Emoji"

/** Whether [tag] can leave [languages]: Emoji always, a language while another stays (Emoji alone types nothing). */
private fun removable(tag: String, languages: List<String>): Boolean = tag == LayoutStore.EMOJI || languages.count { it != LayoutStore.EMOJI && it != tag } > 0

/** The Languages and layouts row's summary: the languages' own names in the user's order ("Polski, English"). */
@Composable
fun languagesSummary(languages: List<LanguageChoice>): String {
    val store = layoutStore()
    return languages.joinToString(", ") { store.name(it.tag) }
}

/**
 * A language taken off the list with Undo (SPEC §16.2, as Clock's cities): gone at once, back in its place when Undo is tapped. The last language stays. In the shell's scope, so the snackbar outlives a language's own page closing.
 */
@Composable
private fun rememberRemoveLanguage(): (String) -> Unit {
    val context = LocalContext.current
    val preferences = remember { Preferences(context) }
    val store = layoutStore()
    val snackbars = LocalSnackbars.current
    val scope = LocalMessageScope.current
    val removedText = stringResource(R.string.msg_language_removed)
    val undo = stringResource(R.string.button_undo)
    val app = context.applicationContext as KeyboardApplication
    return remember(preferences, snackbars, scope, removedText, undo) {
        { tag ->
            scope.launch {
                var position = -1
                var removed: LanguageChoice? = null
                val written = preferences.updateSettings { settings ->
                    position = settings.languages.indexOfFirst { it.tag == tag }
                    if (position < 0 || !removable(tag, settings.languages.map { it.tag })) {
                        settings
                    } else {
                        removed = settings.languages[position]
                        settings.copy(languages = settings.languages.filterNot { it.tag == tag })
                    }
                }
                // Not written (a full disk): nothing to say, the language is still there (review)
                if (!written) return@launch
                val choice = removed ?: return@launch
                snackbars.currentSnackbarData?.dismiss()
                val text = AnnotatedString.fromHtml(removedText.format(store.name(tag).htmlEncode())).text
                if (snackbars.showSnackbar(text, actionLabel = undo, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                    preferences.updateSettings { settings ->
                        if (settings.languages.any { it.tag == tag }) settings else settings.copy(languages = settings.languages.toMutableList().apply { add(position.coerceAtMost(size), choice) })
                    }
                } else if (app.addedDictionaries.languages().contains(tag) && preferences.settings.first().languages.none { it.tag == tag }) {
                    // Gone for good: its dictionary added from a file goes with it (owner, 7 Dec 2026: it stayed on the disk, up to 64 MB, and in Licenses); not where the language came back meanwhile (added again, a restore; review)
                    app.addedDictionaries.remove(tag)
                }
            }
        }
    }
}

/**
 * Languages and layouts (SPEC §16.2, Board 25): the user's languages in their order, each with its layout and how it is typed; drag the handle to reorder, swipe a row away to remove it (Undo in the snackbar; the last one stays), tap it for its page. Add language offers the shipped languages not on the list. Emoji is on the list too (owner, 7 Dec 2026), its page for its key; Remember language for each app below the list.
 */
@Composable
fun LanguagesScreen(onBack: () -> Unit, onOpenLanguage: (String) -> Unit) {
    val (settings, update) = rememberKeyboardSettings()
    val context = LocalContext.current
    val preferences = remember { Preferences(context) }
    val scope = LocalMessageScope.current
    val store = layoutStore()
    val phone = phoneLanguage()
    val remove = rememberRemoveLanguage()
    val haptics = LocalHapticFeedback.current
    val list = rememberLazyListState()
    // Local order while dragging; the stored order leads otherwise (Clock's cities). Filled from the start, so the list doesn't appear empty for a frame and fade in (review)
    val rows = remember { mutableStateListOf(*settings.languages.map { it.tag }.toTypedArray()) }
    // A dropped order waiting for its write: the stored order isn't put back meanwhile, which made the row jump back for a frame (review)
    var pending by remember { mutableStateOf<List<String>?>(null) }
    val reorder = rememberReorderState(
        listState = list,
        canMove = { key -> key in rows },
        onStart = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
        onMove = { from, to ->
            val a = rows.indexOf(from)
            val b = rows.indexOf(to)
            if (a >= 0 && b >= 0) rows.add(b, rows.removeAt(a))
        },
        onDrop = { _ ->
            val order = rows.toList()
            pending = order
            // A drop that can't be written (a full disk) goes back to the stored order, and the list follows the store again (review, 6 Dec 2026)
            scope.launch { if (!preferences.updateSettings(reordered(order)) && pending == order) pending = null }
        },
    )
    val stored = settings.languages.map { it.tag }
    LaunchedEffect(stored, reorder.draggedKey, pending) {
        if (reorder.draggedKey != null) return@LaunchedEffect
        pending?.let { order ->
            if (order != stored) return@LaunchedEffect
            pending = null
        }
        if (rows.toList() != stored) {
            rows.clear()
            rows.addAll(stored)
        }
    }
    val keyboards = store.keyboards(settings.languages, phone)
    val available = (store.index.languages.map { it.tag } + LayoutStore.EMOJI).filter { it !in stored }
    var adding by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        LazySettingsPage(title = stringResource(R.string.title_settings_languages), onBack = onBack, state = list) {
            itemsIndexed(rows, key = { _, tag -> tag }) { position, tag ->
                val choice = settings.languages.firstOrNull { it.tag == tag } ?: return@itemsIndexed
                val supporting = if (tag == LayoutStore.EMOJI) {
                    stringResource(if (settings.emojiKey) R.string.desc_emoji_key_on else R.string.desc_emoji_key_off)
                } else {
                    val keyboard = keyboards.firstOrNull { it.tag == tag }
                    val layout = keyboard?.layout?.name ?: store.keyboardFor(tag, choice.layout).layout.name
                    when {
                        tag == phone -> stringResource(R.string.desc_layout_phone_language, layout)
                        keyboard?.partner != null -> stringResource(R.string.desc_layout_with, layout, keyboard.partner.name)
                        else -> layout
                    }
                }
                val canRemove = removable(tag, rows)
                val dragged = reorder.draggedKey == tag
                val shape = groupShapes(position, rows.size).shape
                val moves = moveActions(position, rows.size) { to -> update(reordered(rows.toMutableList().apply { add(to, removeAt(position)) })) }
                val removeAction = CustomAccessibilityAction(stringResource(R.string.label_remove)) { remove(tag); true }
                Box(
                    Modifier
                        .then(if (dragged) Modifier else Modifier.animateItem())
                        .padding(bottom = if (position < rows.lastIndex) SETTINGS_ROW_GAP else 0.dp)
                        .reorderableItem(reorder, tag, liftedShape = shape, liftedElevation = 1.dp)
                        .semantics { customActions = moves + if (canRemove) listOf(removeAction) else emptyList() },
                ) {
                    // The last language can't be removed (SPEC §16.2); Emoji can
                    SwipeToRemove(shape, enabled = !dragged && canRemove, onRemove = { remove(tag) }) {
                        SegmentedListItem(
                            onClick = { onOpenLanguage(tag) },
                            shapes = groupShapes(position, rows.size),
                            colors = settingsRowColors(),
                            supportingContent = { Text(supporting) },
                            trailingContent = {
                                Box(Modifier.size(48.dp).dragHandle(reorder, tag), contentAlignment = Alignment.Center) {
                                    Icon(painterResource(R.drawable.ic_drag_indicator), contentDescription = null)
                                }
                            },
                        ) {
                            Text(store.name(tag))
                        }
                    }
                }
            }
            // Below the list (SPEC §16.2, Board 25)
            item(key = "per app") {
                SettingsSwitchRow(
                    groupShapes(0, 1), R.drawable.ic_apps, stringResource(R.string.title_remember_per_app), settings.rememberPerApp,
                    { on -> update { it.copy(rememberPerApp = on) } },
                    supporting = stringResource(R.string.desc_remember_per_app),
                    modifier = Modifier.padding(top = SETTINGS_GROUP_GAP),
                )
            }
            item(key = "clearance") { Spacer(Modifier.height(MAIN_ACTION_CLEARANCE)) }
        }
        if (available.isNotEmpty()) {
            MainActionButton(R.drawable.ic_add, stringResource(R.string.button_add_language), onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomCenter).mainActionPlace())
        }
    }

    if (adding && available.isNotEmpty()) {
        SingleChoiceDialog(
            title = AnnotatedString(stringResource(R.string.button_add_language)),
            options = available,
            initial = available.first(),
            label = { store.name(it) },
            confirmLabel = stringResource(R.string.button_add),
            onConfirm = { tag ->
                adding = false
                update { settings -> if (settings.languages.any { it.tag == tag }) settings else settings.copy(languages = settings.languages + LanguageChoice(tag)) }
            },
            onDismiss = { adding = false },
        )
    }
}

/** The stored languages in the order of [tags]; any not among them keep their place after those. */
private fun reordered(tags: List<String>): (KeyboardSettings) -> KeyboardSettings = { settings ->
    val byTag = settings.languages.associateBy { it.tag }
    val ordered = tags.mapNotNull { byTag[it] }
    settings.copy(languages = ordered + settings.languages.filter { it.tag !in tags })
}

/**
 * One language (SPEC §16.2): its layout as radio rows, Type together with the phone's language (not for the phone's own, nor while the phone's language isn't on the list, where it has no effect), and Remove at the end (not for the last language). The dictionary joins with Stage 2.
 */
@Composable
fun KeyboardLanguageScreen(tag: String, onBack: () -> Unit) {
    if (tag == LayoutStore.EMOJI) {
        EmojiScreen(onBack)
        return
    }
    val (settings, update) = rememberKeyboardSettings()
    val store = layoutStore()
    val phone = phoneLanguage()
    val remove = rememberRemoveLanguage()
    val choice = settings.languages.firstOrNull { it.tag == tag }
    if (choice == null) {
        // Removed (its own Remove button, a restore): the page closes, once
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val name = store.name(tag)
    val layouts = store.index.languages.firstOrNull { it.tag == tag }?.layouts.orEmpty()
    val current = choice.layout?.takeIf { it in layouts } ?: layouts.firstOrNull()
    val change: (LanguageChoice) -> Unit = { next -> update { settings -> settings.copy(languages = settings.languages.map { if (it.tag == tag) next else it }) } }
    SettingsPage(title = name, onBack = onBack) {
        Column(Modifier.selectableGroup()) {
            SettingsGroup(stringResource(R.string.title_layout)) {
                layouts.forEach { id ->
                    row { shapes ->
                        SettingsRadioRow(shapes, layoutTitle(store, id), selected = id == current, onSelect = { change(choice.copy(layout = id)) })
                    }
                }
            }
        }
        DictionaryGroup(tag, bundled = store.index.languages.firstOrNull { it.tag == tag }?.dictionary != null, languageName = name)
        if (tag != phone && settings.languages.any { it.tag == phone }) {
            SettingsGroup {
                row { shapes ->
                    SettingsSwitchRow(
                        shapes,
                        R.drawable.ic_join,
                        stringResource(R.string.title_type_together, store.name(phone)),
                        choice.together,
                        { on -> change(choice.copy(together = on)) },
                        supporting = stringResource(R.string.desc_type_together),
                    )
                }
            }
        }
        if (removable(tag, settings.languages.map { it.tag })) {
            DestructiveButton(
                stringResource(R.string.button_remove_language, name),
                R.drawable.ic_delete,
                // The page closes when the language is gone (just below): one back, not two (review)
                { remove(tag) },
                Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * Emoji on the list (owner, 7 Dec 2026): the emoji key in the comma's place, or not (the panel then only through Android's switch), and Remove. Its page closes when it's gone, as a language's.
 */
@Composable
private fun EmojiScreen(onBack: () -> Unit) {
    val (settings, update) = rememberKeyboardSettings()
    val remove = rememberRemoveLanguage()
    val app = LocalContext.current.applicationContext as KeyboardApplication
    val snackbars = LocalSnackbars.current
    val scope = LocalMessageScope.current
    val cleared = stringResource(R.string.msg_recent_emoji_cleared)
    if (settings.languages.none { it.tag == LayoutStore.EMOJI }) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    SettingsPage(title = EMOJI_NAME, onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsSwitchRow(
                    shapes,
                    R.drawable.ic_mood,
                    stringResource(R.string.title_emoji_key),
                    settings.emojiKey,
                    { on -> update { it.copy(emojiKey = on) } },
                    supporting = stringResource(R.string.desc_emoji_key),
                )
            }
            // Clear recent emoji (owner, 7 Dec 2026: here, where Emoji's settings are)
            row { shapes ->
                SettingsActionRow(shapes, R.drawable.ic_schedule, stringResource(R.string.button_clear_recent_emoji), stringResource(R.string.desc_clear_recent_emoji)) {
                    app.clearRecentEmoji()
                    scope.launch {
                        snackbars.currentSnackbarData?.dismiss()
                        snackbars.showSnackbar(cleared, duration = SnackbarDuration.Short)
                    }
                }
            }
        }
        DestructiveButton(
            stringResource(R.string.button_remove_language, EMOJI_NAME),
            R.drawable.ic_delete,
            { remove(LayoutStore.EMOJI) },
            Modifier.padding(top = 8.dp),
        )
    }
}

/** A layout's name in the app's language where one is written ("QWERTY, Polish programmer's"), else the file's own ("QWERTY"). */
@Composable
private fun layoutTitle(store: LayoutStore, id: String): String = when (id) {
    "qwerty_pl" -> stringResource(R.string.desc_layout_polish_programmers)
    else -> store.layout(id).name
}
