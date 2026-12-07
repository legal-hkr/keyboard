@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package sh.hnet.keyboard.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.text.htmlEncode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.launch
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.R
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.dictionary.Folding
import sh.hnet.keyboard.layout.LayoutStore
import sh.hnet.keyboard.learn.UserWord
import sh.hnet.keyboard.ui.components.ConfirmDestructiveDialog
import sh.hnet.keyboard.ui.components.DestructiveButton
import sh.hnet.keyboard.ui.components.DialogConfirmButton
import sh.hnet.keyboard.ui.components.DialogDismissButton
import sh.hnet.keyboard.ui.components.EmptyState
import sh.hnet.keyboard.ui.components.LazySettingsPage
import sh.hnet.keyboard.ui.components.LocalMessageScope
import sh.hnet.keyboard.ui.components.LocalSnackbars
import sh.hnet.keyboard.ui.components.MAIN_ACTION_CLEARANCE
import sh.hnet.keyboard.ui.components.MainActionButton
import sh.hnet.keyboard.ui.components.SETTINGS_GROUP_GAP
import sh.hnet.keyboard.ui.components.SETTINGS_ROW_GAP
import sh.hnet.keyboard.ui.components.SwipeToRemove
import sh.hnet.keyboard.ui.components.TooltipIconButton
import sh.hnet.keyboard.ui.components.groupShapes
import sh.hnet.keyboard.ui.components.mainActionPlace
import sh.hnet.keyboard.ui.components.settingsRowColors

/** The Settings root's Learned words row: how many (SPEC §16.2, "248 words"), following the keyboard's learning; nothing until they're read, nor when they can't be. */
@Composable
fun learnedWordsSummary(): String? {
    val app = LocalContext.current.applicationContext as KeyboardApplication
    var read by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.readLearned { read = it.first } }
    val changes by app.learnedChanges.collectAsStateWithLifecycle()
    val count = remember(read, changes) { if (read) app.userWords.all().count { it.learned } else -1 }
    return if (count < 0) null else pluralStringResource(R.plurals.desc_learned_words, count, count)
}

/**
 * Learned words (SPEC §16.2, Board 23; owner's choices of 6 Dec 2026): a search field under the bar, then every learned word in one list, alphabetical in Polish order under letter headers, each with its language where the user has more than one (and "Added manually" for those added here); a swipe removes one (Undo in the snackbar), Add word adds one in a language chosen in its dialog, Forget all learned words at the end forgets every word and the pairs with them. The words are read once for the process (the app), saved after every change; the list follows the keyboard's learning too.
 */
@Composable
fun LearnedWordsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as KeyboardApplication
    val (settings, _) = rememberKeyboardSettings()
    val store = layoutStore()
    val snackbars = LocalSnackbars.current
    val scope = LocalMessageScope.current
    // Every change of the words (the page's or the keyboard's) moves it, so the list is read again
    val changes by app.learnedChanges.collectAsStateWithLifecycle()
    // Already read in this process: there from the first frame, so a word being edited is found after a rotation (review)
    var read by remember { mutableStateOf(app.learnedRead) }
    LaunchedEffect(Unit) { app.readLearned { read = it } }
    val field = rememberTextFieldState()
    val query = Folding.fold(field.text.toString().trim())
    // The typing languages: Emoji isn't one (review)
    val languages = settings.languages.map { it.tag }.filter { it != LayoutStore.EMOJI }
    val collator = remember { Collator.getInstance(Locale.forLanguageTag("pl")) }
    // Read and sorted once a change, not at every letter of the search (review)
    val learned = remember(read, changes) {
        if (read?.first != true) emptyList()
        else app.userWords.all().filter { it.learned }.map { it to Folding.fold(it.word) }.sortedWith { a, b -> collator.compare(a.first.word, b.first.word) }
    }
    val words = remember(learned, query) { learned.filter { query.isEmpty() || it.second.contains(query) }.map { it.first } }
    val groups = remember(words) { words.groupBy { it.word.take(1).uppercase(Locale.forLanguageTag("pl")) } }
    var adding by rememberSaveable { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    // The word being edited, as "language word" (saveable); gone with the word (the keyboard removed it meanwhile)
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val edited = editing?.let { key -> learned.firstOrNull { "${it.first.language} ${it.first.word}" == key }?.first }
    val removedText = stringResource(R.string.msg_word_removed)
    val undoLabel = stringResource(R.string.button_undo)
    val manual = stringResource(R.string.label_added_manually)
    val keyboard = LocalSoftwareKeyboardController.current

    fun changed() = app.saveLearned()

    fun remove(word: UserWord) {
        app.userWords.remove(word.word, word.language)
        app.removeWordPairs(word.word, word.language)
        changed()
        scope.launch {
            snackbars.currentSnackbarData?.dismiss()
            val text = AnnotatedString.fromHtml(removedText.format(word.word.htmlEncode())).text
            if (snackbars.showSnackbar(text, actionLabel = undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                app.userWords.restore(word)
                changed()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazySettingsPage(title = stringResource(R.string.title_learned_words), onBack = onBack, state = rememberLazyListState()) {
            item(key = "search") {
                // The input alone under the bar, as Clock's city search: the field carries the bar's container itself
                SearchBarDefaults.InputField(
                    textFieldState = field,
                    searchBarState = rememberSearchBarState(),
                    onSearch = { keyboard?.hide() },
                    placeholder = { Text(stringResource(R.string.hint_search_words), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                    trailingIcon = if (field.text.isNotEmpty()) {
                        { TooltipIconButton(R.drawable.ic_close, stringResource(R.string.content_description_clear_search), { field.clearText() }) }
                    } else null,
                    colors = SearchBarDefaults.inputFieldColors(
                        focusedContainerColor = SearchBarDefaults.colors().containerColor,
                        unfocusedContainerColor = SearchBarDefaults.colors().containerColor,
                        disabledContainerColor = SearchBarDefaults.colors().containerColor,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(bottom = SETTINGS_GROUP_GAP),
                )
            }
            when {
                read == null -> Unit
                // A file that can't be read isn't "nothing learned" (review)
                read?.first == false -> item(key = "unreadable") {
                    EmptyState(R.drawable.ic_dictionary, stringResource(R.string.msg_learned_unreadable), Modifier.padding(top = 48.dp))
                }
                words.isEmpty() && query.isEmpty() -> item(key = "empty") {
                    EmptyState(R.drawable.ic_dictionary, stringResource(R.string.msg_learned_empty), Modifier.padding(top = 48.dp))
                }
                else -> groups.forEach { (letter, group) ->
                    item(key = "letter $letter") {
                        Text(
                            letter,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp).semantics { heading() },
                        )
                    }
                    itemsIndexed(group, key = { _, it -> "${it.language} ${it.word}" }) { position, word ->
                        val shape = groupShapes(position, group.size).shape
                        val language = if (languages.size > 1) store.name(word.language) else null
                        val supporting = listOfNotNull(language, manual.takeIf { word.manual }).joinToString(" – ").ifEmpty { null }
                        Box(Modifier.animateItem().padding(bottom = if (position < group.lastIndex) SETTINGS_ROW_GAP else 0.dp)) {
                            SwipeToRemove(shape, onRemove = { remove(word) }) {
                                SegmentedListItem(
                                    // Not while the pairs' file couldn't be read: their old spelling would come back with it (review)
                                    onClick = { if (read?.second == true) editing = "${word.language} ${word.word}" },
                                    shapes = groupShapes(position, group.size),
                                    colors = settingsRowColors(),
                                    supportingContent = supporting?.let { { Text(it) } },
                                ) {
                                    Text(word.word, style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                    }
                }
            }
            if (learned.isNotEmpty() && query.isEmpty()) {
                item(key = "forget") {
                    Box(Modifier.fillMaxWidth().padding(top = SETTINGS_GROUP_GAP), contentAlignment = Alignment.Center) {
                        DestructiveButton(stringResource(R.string.button_forget_learned), R.drawable.ic_delete, { forgetting = true })
                    }
                }
            }
            item(key = "clearance") { Spacer(Modifier.height(MAIN_ACTION_CLEARANCE)) }
        }
        // Only where the words could be read: nothing written over a file that couldn't
        if (read?.first == true) {
            MainActionButton(R.drawable.ic_add, stringResource(R.string.button_add_word), onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomCenter).mainActionPlace())
        }
    }

    if (adding) {
        WordDialog(
            title = stringResource(R.string.title_add_word),
            confirmLabel = stringResource(R.string.button_add),
            word = "",
            language = languages.first(),
            languages = languages,
            name = { store.name(it) },
            onDismiss = { adding = false },
            onConfirm = { word, language ->
                adding = false
                app.userWords.add(word, language, System.currentTimeMillis())
                changed()
            },
        )
    }
    if (edited != null) {
        WordDialog(
            title = stringResource(R.string.title_edit_word),
            confirmLabel = stringResource(R.string.button_save),
            word = edited.word,
            language = edited.language,
            // A language no longer on the list stays choosable for its own words
            languages = if (edited.language in languages) languages else languages + edited.language,
            name = { store.name(it) },
            onDismiss = { editing = null },
            onConfirm = { word, language ->
                editing = null
                if (word != edited.word || language != edited.language) {
                    // Its pairs follow its spelling (owner, 6 Dec 2026: the word corrected, not a new one), in their own language
                    app.userWords.edit(edited, word, language, System.currentTimeMillis())
                    app.userPairs.rename(edited.word, word, edited.language)
                    changed()
                }
            },
        )
    }
    // A word removed meanwhile (by the keyboard, or Forget all) has nothing left to edit
    LaunchedEffect(edited == null, read) { if (edited == null && read?.first == true) editing = null }
    if (forgetting) {
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_delete,
            title = stringResource(R.string.title_forget_learned),
            text = AnnotatedString(stringResource(R.string.msg_forget_learned)),
            confirmLabel = stringResource(R.string.button_forget),
            onConfirm = {
                forgetting = false
                // The pairs go with the words (owner, 6 Dec 2026)
                app.userWords.clear()
                app.forgetPairs()
                changed()
            },
            onDismiss = { forgetting = false },
        )
    }
}

/**
 * Add a word (SPEC §16.2) or edit one (a tap on it; owner, 6 Dec 2026): the family's name dialog (Gallery's, the word selected), one word without spaces, and its language as connected buttons where there's more than one (owner, 6 Dec 2026), the list's first preselected for a new word.
 */
@Composable
private fun WordDialog(title: String, confirmLabel: String, word: String, language: String, languages: List<String>, name: (String) -> String, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(word, TextRange(0, word.length))) }
    val text = field.text
    var chosen by rememberSaveable { mutableStateOf(language) }
    // The error under the field: none, not one word, or longer than a dictionary's longest (review: such a word couldn't be kept in a backup)
    var problem by remember { mutableStateOf<WordProblem?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = {
        val word = text.trim()
        problem = when {
            word.isEmpty() || word.any { it.isWhitespace() } -> WordProblem.NOT_ONE_WORD
            word.codePointCount(0, word.length) > BinaryDictionary.MAX_WORD_LENGTH -> WordProblem.TOO_LONG
            else -> null
        }
        if (problem == null) onConfirm(word, chosen)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = field,
                    onValueChange = {
                        field = it
                        problem = null
                    },
                    label = { Text(stringResource(R.string.hint_word)) },
                    singleLine = true,
                    isError = problem != null,
                    supportingText = problem?.let { error ->
                        {
                            Text(
                                when (error) {
                                    WordProblem.NOT_ONE_WORD -> stringResource(R.string.error_one_word)
                                    WordProblem.TOO_LONG -> pluralStringResource(R.plurals.error_word_too_long, BinaryDictionary.MAX_WORD_LENGTH, BinaryDictionary.MAX_WORD_LENGTH)
                                },
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (languages.size > 1) {
                    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                        languages.forEachIndexed { index, tag ->
                            ToggleButton(
                                checked = chosen == tag,
                                onCheckedChange = { if (it) chosen = tag },
                                shapes = when (index) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    languages.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                },
                                colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                            ) {
                                Text(name(tag), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        dismissButton = { DialogDismissButton(onClick = onDismiss) { Text(stringResource(R.string.button_cancel)) } },
        confirmButton = { DialogConfirmButton(onClick = submit, enabled = text.isNotBlank()) { Text(confirmLabel) } },
    )
}

/** What's wrong with a word typed in the dialog. */
private enum class WordProblem { NOT_ONE_WORD, TOO_LONG }
