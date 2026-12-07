package sh.hnet.keyboard.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.R
import sh.hnet.keyboard.clipboard.ClipKeep
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.ui.components.ConfirmDestructiveDialog
import sh.hnet.keyboard.ui.components.DestructiveButton
import sh.hnet.keyboard.ui.components.LocalMessageScope
import sh.hnet.keyboard.ui.components.LocalSnackbars
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsNote
import sh.hnet.keyboard.ui.components.SettingsPage
import sh.hnet.keyboard.ui.components.SettingsRadioRow
import sh.hnet.keyboard.ui.components.SettingsSwitchRow

/**
 * Clipboard (SPEC §16.2): the history on or off, how long an item is kept (disabled while the history is off), the note on pinned items, and Clear history at the end (asked first; the pinned items stay, SPEC).
 */
@Composable
fun ClipboardScreen(onBack: () -> Unit) {
    val (settings, update) = rememberKeyboardSettings()
    val app = LocalContext.current.applicationContext as KeyboardApplication
    val snackbars = LocalSnackbars.current
    val scope = LocalMessageScope.current
    val cleared = stringResource(R.string.msg_history_cleared)
    val unreadable = stringResource(R.string.msg_clipboard_unreadable)
    var clearing by rememberSaveable { mutableStateOf(false) }
    SettingsPage(title = stringResource(R.string.title_settings_clipboard), onBack = onBack) {
        SettingsGroup {
            row { shapes ->
                SettingsSwitchRow(shapes, R.drawable.ic_content_paste, stringResource(R.string.title_clipboard_history), settings.clipboardHistory, { on -> update { it.copy(clipboardHistory = on) } })
            }
        }
        Column(Modifier.selectableGroup()) {
            SettingsGroup(stringResource(R.string.title_keep_items)) {
                ClipKeep.entries.forEach { keep ->
                    row { shapes ->
                        SettingsRadioRow(shapes, keepName(keep), selected = settings.clipboardKeep == keep, onSelect = { update { it.copy(clipboardKeep = keep) } }, enabled = settings.clipboardHistory)
                    }
                }
            }
        }
        SettingsNote(stringResource(R.string.msg_pinned_stay))
        DestructiveButton(stringResource(R.string.button_clear_history), R.drawable.ic_delete, { clearing = true }, Modifier.padding(top = 8.dp))
    }
    if (clearing) {
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_delete,
            title = AnnotatedString(stringResource(R.string.title_clear_history)),
            confirmLabel = stringResource(R.string.button_clear),
            onConfirm = {
                clearing = false
                // The history read first (the page may open before the keyboard read it), the recent items gone, the pinned kept (SPEC)
                app.readClips { read ->
                    if (read) {
                        app.clipHistory.clearRecent()
                        app.saveClips()
                    }
                    // Not read: said so rather than nothing (review)
                    scope.launch {
                        snackbars.currentSnackbarData?.dismiss()
                        snackbars.showSnackbar(if (read) cleared else unreadable, duration = SnackbarDuration.Short)
                    }
                }
            },
            onDismiss = { clearing = false },
        ) {
            Text(stringResource(R.string.msg_clear_history))
        }
    }
}

/** The Clipboard row's summary: "History: on, kept for 1 hour", or "History: off". */
@Composable
fun clipboardSummary(settings: KeyboardSettings): String =
    if (settings.clipboardHistory) stringResource(R.string.desc_clipboard, keepValue(settings.clipboardKeep)) else stringResource(R.string.desc_clipboard_off)

/** A keep time as a radio row says it ("1 godzinę": Keep for …). */
@Composable
private fun keepName(keep: ClipKeep): String = stringResource(
    when (keep) {
        ClipKeep.MINUTES_15 -> R.string.label_keep_15m
        ClipKeep.HOUR_1 -> R.string.label_keep_1h
        ClipKeep.DAY_1 -> R.string.label_keep_1d
        ClipKeep.WEEK_1 -> R.string.label_keep_1w
    },
)

/** A keep time in the summary ("1 godzina"). */
@Composable
private fun keepValue(keep: ClipKeep): String = stringResource(
    when (keep) {
        ClipKeep.MINUTES_15 -> R.string.label_keep_15m_value
        ClipKeep.HOUR_1 -> R.string.label_keep_1h_value
        ClipKeep.DAY_1 -> R.string.label_keep_1d_value
        ClipKeep.WEEK_1 -> R.string.label_keep_1w_value
    },
)
