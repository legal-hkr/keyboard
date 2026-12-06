@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.text.htmlEncode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.R
import sh.hnet.keyboard.dictionary.AddedDictionaries
import sh.hnet.keyboard.dictionary.AddedDictionary
import sh.hnet.keyboard.ui.components.ErrorDetails
import sh.hnet.keyboard.ui.components.ErrorDetailsDialog
import sh.hnet.keyboard.ui.components.LocalMessageScope
import sh.hnet.keyboard.ui.components.LocalSnackbars
import sh.hnet.keyboard.ui.components.RowIcon
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.TooltipIconButton
import sh.hnet.keyboard.ui.components.reportFailure
import sh.hnet.keyboard.ui.components.settingsRowColors

/**
 * A language's dictionary on its page (SPEC §3.12, §16.2; owner's choices of 6 Dec 2026): "Bundled" with its source for Polish and English; for another language "No dictionary" with its description and Add dictionary file (the system's picker: a `.dict` file of this language, checked before it's taken), or the added file – its name, its header's description and date, its license where the file names one – with Remove dictionary in the row's menu (another file: removed first, then added).
 */
@Composable
fun DictionaryGroup(tag: String, bundled: Boolean, languageName: String) {
    val context = LocalContext.current
    val app = context.applicationContext as KeyboardApplication
    val added = app.addedDictionaries
    val snackbars = LocalSnackbars.current
    val scope = LocalMessageScope.current
    val changes by added.changes.collectAsStateWithLifecycle()
    // Its file is read off the main thread: until then neither "No dictionary" nor the file (review: Add, tapped meanwhile, replaced a dictionary without Remove); a later read keeps the last one shown
    val loaded by produceState<Loaded?>(null, changes, tag, bundled) { value = Loaded(if (bundled) null else withContext(Dispatchers.IO) { added.info(tag) }) }
    var errorShown by rememberSaveable(stateSaver = ErrorDetails.saver) { mutableStateOf(null) }
    var menu by remember { mutableStateOf(false) }
    // A word list is turned into a dictionary as it's added: a few seconds for a language's; kept by the store, so leaving the page and coming back still shows it (review)
    val addingNow by added.adding.collectAsStateWithLifecycle()
    val adding = tag in addingNow
    val show = stringResource(R.string.button_show)
    val addedText = stringResource(R.string.msg_dictionary_added)
    val removedText = stringResource(R.string.msg_dictionary_removed)
    val notDictionary = stringResource(R.string.error_not_dictionary)
    val otherLanguage = stringResource(R.string.error_dictionary_language)
    val notAdded = stringResource(R.string.error_dictionary_add)
    val notRemoved = stringResource(R.string.error_dictionary_remove)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            snackbars.currentSnackbarData?.dismiss()
            when (val result = added.add(tag, uri)) {
                AddedDictionaries.Added.Done -> snackbars.showSnackbar(addedText, duration = SnackbarDuration.Short)
                is AddedDictionaries.Added.NotDictionary -> scope.reportFailure(snackbars, notDictionary, result.details, show) { errorShown = it }
                is AddedDictionaries.Added.OtherLanguage -> {
                    val found = Locale.forLanguageTag(result.language).let { locale -> locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) } }
                    scope.reportFailure(snackbars, AnnotatedString.fromHtml(otherLanguage.format(found.htmlEncode(), languageName.htmlEncode())).text, "locale: ${result.language}", show) { errorShown = it }
                }
                is AddedDictionaries.Added.Failed -> scope.reportFailure(snackbars, notAdded, result.details, show) { errorShown = it }
            }
        }
    }

    val state = loaded
    if (!bundled && state == null) return
    SettingsGroup(stringResource(R.string.title_dictionary)) {
        val file = state?.info
        when {
            bundled -> row { shapes ->
                SegmentedListItem(
                    onClick = {},
                    shapes = shapes,
                    colors = settingsRowColors(),
                    leadingContent = { RowIcon(R.drawable.ic_dictionary) },
                    supportingContent = { Text(stringResource(R.string.desc_dictionary_bundled)) },
                ) {
                    Text(stringResource(R.string.label_dictionary_bundled))
                }
            }
            file != null -> row { shapes ->
                SegmentedListItem(
                    onClick = { menu = true },
                    shapes = shapes,
                    colors = settingsRowColors(),
                    leadingContent = { RowIcon(R.drawable.ic_dictionary) },
                    supportingContent = {
                        Column {
                            // A word list says so with its number of words; a .dict, its header's description and date
                            val about = if (file.wordList) pluralStringResource(R.plurals.desc_word_list, file.words ?: 0, file.words ?: 0)
                            else listOfNotNull(file.description, file.date?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it * 1000)) }).joinToString(", ")
                            if (about.isNotEmpty()) Text(about)
                            file.license?.let { Text(stringResource(R.string.label_dictionary_license, it)) }
                        }
                    },
                    trailingContent = {
                        Box {
                            TooltipIconButton(R.drawable.ic_more_vert, stringResource(R.string.content_description_more), { menu = true })
                            DropdownMenuPopup(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.menu_remove_dictionary), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, modifier = Modifier.size(20.dp)) },
                                        shape = MenuDefaults.itemShape(0, 1).shape,
                                        onClick = {
                                            menu = false
                                            scope.launch {
                                                snackbars.currentSnackbarData?.dismiss()
                                                if (added.remove(tag)) snackbars.showSnackbar(removedText, duration = SnackbarDuration.Short)
                                                else scope.reportFailure(snackbars, notRemoved, "IOException", show) { errorShown = it }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    },
                ) {
                    Text(file.fileName, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
            }
            else -> {
                row { shapes ->
                    SegmentedListItem(
                        onClick = {},
                        shapes = shapes,
                        colors = settingsRowColors(),
                        leadingContent = { RowIcon(R.drawable.ic_dictionary) },
                        supportingContent = { Text(stringResource(R.string.desc_dictionary_none)) },
                    ) {
                        Text(stringResource(R.string.label_dictionary_none))
                    }
                }
                row { shapes ->
                    val addingText = stringResource(R.string.label_adding_dictionary)
                    SegmentedListItem(
                        // Any file: a .dict or a word list has no type of its own; the file is checked when picked
                        onClick = { picker.launch(arrayOf("*/*")) },
                        enabled = !adding,
                        shapes = shapes,
                        colors = settingsRowColors(),
                        leadingContent = {
                            if (adding) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(40.dp)) }
                            else RowIcon(R.drawable.ic_upload_file)
                        },
                        supportingContent = if (adding) ({ Text(addingText) }) else null,
                        modifier = Modifier.semantics { if (adding) stateDescription = addingText },
                    ) {
                        Text(stringResource(R.string.button_add_dictionary))
                    }
                }
            }
        }
    }
    errorShown?.let { ErrorDetailsDialog(it) { errorShown = null } }
}

/** What was read of a language's added dictionary: none ([info] null) is an answer too. */
private class Loaded(val info: AddedDictionary?)
