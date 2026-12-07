@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.settings

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import androidx.core.text.htmlEncode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.R
import sh.hnet.keyboard.backup.BackupCheck
import sh.hnet.keyboard.backup.BackupManager
import sh.hnet.keyboard.ui.components.ConfirmDestructiveDialog
import sh.hnet.keyboard.ui.components.DialogConfirmButton
import sh.hnet.keyboard.ui.components.DialogDismissButton
import sh.hnet.keyboard.ui.components.ErrorDetails
import sh.hnet.keyboard.ui.components.ErrorDetailsDialog
import sh.hnet.keyboard.ui.components.LocalMessageScope
import sh.hnet.keyboard.ui.components.LocalSnackbars
import sh.hnet.keyboard.ui.components.RowIcon
import sh.hnet.keyboard.ui.components.SettingsDescription
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsNote
import sh.hnet.keyboard.ui.components.SettingsPage
import sh.hnet.keyboard.ui.components.boldNamesResource
import sh.hnet.keyboard.ui.components.reportFailure
import sh.hnet.keyboard.ui.components.settingsRowColors

/** The picker's types for a backup: JSON plus what files often arrive as. */
private val BACKUP_MIME_TYPES = arrayOf("application/json", "application/octet-stream", "text/plain")

/** "keyboard_backup_20261206_142005.json", as Calculator, Music, Clock and News name their backups. */
private fun backupFileName(): String = "keyboard_backup_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.json"

/** "keyboard_data_20261206_142005.json": the data backup beside it (owner, 6 Dec 2026). */
private fun dataBackupFileName(): String = "keyboard_data_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.json"

/** "14 Nov 2026, 14:20" in the app's language. */
private fun backupDate(context: Context, millis: Long): String = DateUtils.formatDateTime(
    context, millis,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME,
)

/** A backup's ISO date as [backupDate], or as written when it can't be read. */
private fun backupDate(context: Context, iso: String): String = runCatching { backupDate(context, Instant.parse(iso).toEpochMilli()) }.getOrDefault(iso)

/**
 * Restoring from a file (as Calculator's and Messages'), wherever it starts: Settings › Backup and restore or the wizard's second step. The picker, the check of the picked file, the confirmation with what the file is, then the restore; the keyboard follows the restored settings at once. Errors come as a snackbar with Show.
 */
class RestoreAction internal constructor(val pick: () -> Unit)

@Composable
fun rememberRestoreAction(snackbars: SnackbarHostState, messageScope: CoroutineScope, data: Boolean = true, onRestored: () -> Unit = {}): RestoreAction {
    val context = LocalContext.current
    val app = context.applicationContext as KeyboardApplication
    // The picked file is kept, not what was read from it: a recreated screen reads it again and asks again (Messages'; review)
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pending by remember { mutableStateOf<BackupManager.Picked?>(null) }
    var errorShown by rememberSaveable(stateSaver = ErrorDetails.saver) { mutableStateOf(null) }
    val notOurs = stringResource(R.string.error_backup_not_ours)
    val newer = stringResource(R.string.error_backup_newer)
    val unreadable = stringResource(R.string.error_backup_unreadable)
    val restored = stringResource(R.string.msg_restored)
    val notRestored = stringResource(R.string.error_restore)
    val show = stringResource(R.string.button_show)
    val dataHere = stringResource(R.string.error_data_backup_in_wizard)
    val dataRestored = stringResource(R.string.msg_data_restored)
    val dataNotRestored = stringResource(R.string.msg_learned_unreadable)
    val dataNotSaved = stringResource(R.string.error_data_not_saved)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        messageScope.launch {
            val picked = app.backup.read(uri)
            val name = picked.fileName.htmlEncode()
            when (val check = picked.check) {
                is BackupCheck.Valid -> {
                    pending = picked
                    pendingUri = uri
                }
                // Data only from Settings (owner, 6 Dec 2026): the wizard restores the settings
                is BackupCheck.Data -> if (data) {
                    pending = picked
                    pendingUri = uri
                } else {
                    messageScope.reportFailure(snackbars, AnnotatedString.fromHtml(dataHere.format(name)).text, "format: ${check.backup.format}", show) { errorShown = it }
                }
                null -> messageScope.reportFailure(snackbars, AnnotatedString.fromHtml(unreadable.format(name)).text, picked.details.orEmpty(), show) { errorShown = it }
                is BackupCheck.NotOurs -> messageScope.reportFailure(snackbars, AnnotatedString.fromHtml(notOurs.format(name)).text, check.details, show) { errorShown = it }
                is BackupCheck.Newer -> messageScope.reportFailure(snackbars, newer, "formatVersion ${check.formatVersion}", show) { errorShown = it }
            }
        }
    }

    LaunchedEffect(pendingUri) {
        val uri = pendingUri ?: return@LaunchedEffect
        if (pending != null) return@LaunchedEffect
        val picked = app.backup.read(uri)
        // Gone or changed since: nothing to ask
        if (picked.check is BackupCheck.Valid || (data && picked.check is BackupCheck.Data)) pending = picked else pendingUri = null
    }

    val picked = pending
    val settingsBackup = (picked?.check as? BackupCheck.Valid)?.backup
    val dataBackup = (picked?.check as? BackupCheck.Data)?.backup
    if (picked != null && settingsBackup != null) {
        val backup = settingsBackup
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_settings_backup_restore,
            title = AnnotatedString(stringResource(R.string.title_restore_confirm)),
            confirmLabel = stringResource(R.string.button_restore),
            onConfirm = {
                pending = null
                pendingUri = null
                messageScope.launch {
                    snackbars.currentSnackbarData?.dismiss()
                    // Not written (a full disk): said so, nothing changed
                    if (!app.backup.restore(backup)) {
                        messageScope.reportFailure(snackbars, notRestored, "IOException", show) { errorShown = it }
                        return@launch
                    }
                    onRestored()
                    snackbars.showSnackbar(restored, duration = SnackbarDuration.Short)
                }
            },
            onDismiss = {
                pending = null
                pendingUri = null
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(boldNamesResource(R.string.msg_restore_from, picked.fileName, backupDate(context, backup.createdAt), backup.appVersion))
                Text(stringResource(R.string.msg_restore_summary))
            }
        }
    }
    if (picked != null && dataBackup != null) {
        // Adds, takes nothing away: not a destructive confirmation
        AlertDialog(
            onDismissRequest = {
                pending = null
                pendingUri = null
            },
            icon = { Icon(painterResource(R.drawable.ic_settings_backup_restore), contentDescription = null) },
            title = { Text(stringResource(R.string.title_restore_confirm)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(boldNamesResource(R.string.msg_restore_from, picked.fileName, backupDate(context, dataBackup.createdAt), dataBackup.appVersion))
                    Text(stringResource(R.string.msg_restore_data_summary))
                }
            },
            dismissButton = {
                DialogDismissButton(onClick = {
                    pending = null
                    pendingUri = null
                }) { Text(stringResource(R.string.button_cancel)) }
            },
            confirmButton = {
                DialogConfirmButton(onClick = {
                    pending = null
                    pendingUri = null
                    messageScope.launch {
                        snackbars.currentSnackbarData?.dismiss()
                        when (app.backup.restoreData(dataBackup)) {
                            BackupManager.DataRestored.DONE -> Unit
                            BackupManager.DataRestored.UNREADABLE -> {
                                messageScope.reportFailure(snackbars, dataNotRestored, "Learned words can't be read", show) { errorShown = it }
                                return@launch
                            }
                            // Merged but not saved (a full disk): said so, not "can't be read" (review)
                            BackupManager.DataRestored.NOT_SAVED -> {
                                messageScope.reportFailure(snackbars, dataNotSaved, "Learned words can't be saved", show) { errorShown = it }
                                return@launch
                            }
                        }
                        snackbars.showSnackbar(dataRestored, duration = SnackbarDuration.Short)
                    }
                }) { Text(stringResource(R.string.button_restore)) }
            },
        )
    }
    errorShown?.let { ErrorDetailsDialog(it) { errorShown = null } }

    return remember(picker) { RestoreAction { picker.launch(BACKUP_MIME_TYPES) } }
}

/**
 * Settings › Backup and restore (SPEC §16.2, as Calculator's and Music's page), in two groups (the family's rule, owner 6 Dec 2026): Settings (Create backup, Restore from backup: replaces) and Data (the learned words: Create data backup, Restore data: adds, with the note that the file is plain text). Each Restore takes either file, recognized by its format. The keyboard follows a restore at once (it reads the same store).
 */
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val snackbars = LocalSnackbars.current
    val messageScope = LocalMessageScope.current
    val context = LocalContext.current
    val app = context.applicationContext as KeyboardApplication
    val lastBackup by app.backup.lastBackup.collectAsStateWithLifecycle()
    val lastDataBackup by app.backup.lastDataBackup.collectAsStateWithLifecycle()
    var saving by remember { mutableStateOf(false) }
    var savingData by remember { mutableStateOf(false) }
    var errorShown by rememberSaveable(stateSaver = ErrorDetails.saver) { mutableStateOf(null) }
    val savedText = stringResource(R.string.msg_backup_saved)
    val writeError = stringResource(R.string.error_backup_write)
    val show = stringResource(R.string.button_show)
    val unreadableWords = stringResource(R.string.msg_learned_unreadable)
    val restore = rememberRestoreAction(snackbars, messageScope)

    /** Writes a backup to the picked file: Saving… on its row only when it takes a moment, then a snackbar. */
    fun launchSave(uri: Uri, mark: (Boolean) -> Unit, write: suspend (Uri) -> BackupManager.Created) {
        messageScope.launch {
            val indicator = launch { delay(300); mark(true) }
            val result = write(uri)
            indicator.cancel()
            mark(false)
            when (result) {
                is BackupManager.Created.Saved -> {
                    snackbars.currentSnackbarData?.dismiss()
                    snackbars.showSnackbar(AnnotatedString.fromHtml(savedText.format(result.fileName.htmlEncode())).text, duration = SnackbarDuration.Short)
                }
                is BackupManager.Created.Failed -> messageScope.reportFailure(
                    snackbars, AnnotatedString.fromHtml(writeError.format(result.fileName.htmlEncode())).text, result.details, show,
                ) { errorShown = it }
            }
        }
    }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri?.let { launchSave(it, { on -> saving = on }, app.backup::create) }
    }
    val createData = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        uri?.let { launchSave(it, { on -> savingData = on }, app.backup::createData) }
    }

    SettingsPage(title = stringResource(R.string.title_backup), onBack = onBack) {
        SettingsDescription(stringResource(R.string.msg_backup_intro))
        SettingsGroup(stringResource(R.string.title_settings)) {
            row { shapes ->
                CreateBackupRow(shapes, stringResource(R.string.label_create_backup), saving, lastBackup?.let { stringResource(R.string.label_last_backup, backupDate(context, it)) } ?: stringResource(R.string.label_no_backup)) {
                    create.launch(backupFileName())
                }
            }
            row { shapes ->
                SegmentedListItem(
                    onClick = restore.pick,
                    shapes = shapes,
                    colors = settingsRowColors(),
                    leadingContent = { RowIcon(R.drawable.ic_settings_backup_restore) },
                    supportingContent = { Text(stringResource(R.string.desc_restore_backup)) },
                ) {
                    Text(stringResource(R.string.label_restore_backup))
                }
            }
        }
        SettingsNote(stringResource(R.string.msg_backup_not_in))
        SettingsGroup(stringResource(R.string.title_settings_group_data)) {
            row { shapes ->
                CreateBackupRow(shapes, stringResource(R.string.label_create_data_backup), savingData, lastDataBackup?.let { stringResource(R.string.label_last_backup, backupDate(context, it)) } ?: stringResource(R.string.label_no_backup)) {
                    // Asked first: a file the picker makes for words that can't be read would be left empty (review)
                    messageScope.launch {
                        // The page may be gone by the answer (review: its picker no longer registered)
                        if (app.backup.dataReadable()) runCatching { createData.launch(dataBackupFileName()) }
                        else messageScope.reportFailure(snackbars, unreadableWords, "Learned words can't be read", show) { errorShown = it }
                    }
                }
            }
            row { shapes ->
                SegmentedListItem(
                    onClick = restore.pick,
                    shapes = shapes,
                    colors = settingsRowColors(),
                    leadingContent = { RowIcon(R.drawable.ic_settings_backup_restore) },
                    supportingContent = { Text(stringResource(R.string.desc_restore_data)) },
                ) {
                    Text(stringResource(R.string.label_restore_data))
                }
            }
        }
        SettingsNote(stringResource(R.string.msg_data_backup_note))
    }
    errorShown?.let { ErrorDetailsDialog(it) { errorShown = null } }
}

@Composable
private fun CreateBackupRow(shapes: ListItemShapes, label: String, saving: Boolean, supporting: String, onClick: () -> Unit) {
    val savingText = stringResource(R.string.label_saving_backup)
    SegmentedListItem(
        onClick = onClick,
        enabled = !saving,
        shapes = shapes,
        colors = settingsRowColors(),
        leadingContent = {
            if (saving) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(40.dp)) }
            else RowIcon(R.drawable.ic_save)
        },
        supportingContent = { Text(if (saving) savingText else supporting) },
        modifier = Modifier.semantics { if (saving) stateDescription = savingText },
    ) {
        Text(label)
    }
}
