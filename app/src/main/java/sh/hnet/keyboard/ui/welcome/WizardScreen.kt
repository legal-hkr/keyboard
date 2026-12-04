@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.welcome

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sh.hnet.keyboard.R
import sh.hnet.keyboard.setup.KeyboardSetup
import sh.hnet.keyboard.setup.rememberSetupStatus
import sh.hnet.keyboard.ui.components.AppLogo
import sh.hnet.keyboard.ui.components.FormPage
import sh.hnet.keyboard.ui.components.RowIcon
import sh.hnet.keyboard.ui.components.SettingsNote
import sh.hnet.keyboard.ui.components.groupShapes
import sh.hnet.keyboard.ui.components.settingsRowColors

/**
 * The first run in the family's wizard form (Dialer's and Messages' access step; handoff review, 4 Dec 2026, in place of the SPEC's four pages, §16.1): the app's mark and name, what it is, then a row for turning the keyboard on in Android's list and one for choosing it, each a check when done or its button, and Android's warning explained before the user meets it. Next is always enabled: Settings says the same with a card while something is missing. The backup question joins as the second step with the backup itself.
 */
@Composable
fun WizardScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val status by rememberSetupStatus()
    FormPage(title = null, confirmLabel = stringResource(R.string.button_next), onConfirm = onDone, contentSpacing = 0.dp) {
        Spacer(Modifier.height(16.dp))
        AppLogo(titleInset = TITLE_INSET)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 4.dp).semantics { heading() })
        Text(stringResource(R.string.msg_welcome), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = TITLE_INSET, end = TITLE_INSET, top = 12.dp, bottom = 20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SetupRow(
                0, 2, R.drawable.ic_keyboard,
                stringResource(R.string.title_turn_on), stringResource(if (status.enabled) R.string.label_turned_on else R.string.msg_turn_on),
                done = status.enabled, action = stringResource(R.string.button_turn_on),
            ) { KeyboardSetup.openInputMethodSettings(context) }
            // Choosing needs the keyboard turned on first: Android's picker lists only those
            SetupRow(
                1, 2, R.drawable.ic_check_circle,
                stringResource(R.string.title_choose), stringResource(if (status.chosen) R.string.label_chosen else R.string.msg_choose),
                done = status.chosen, action = stringResource(R.string.button_choose), enabled = status.enabled,
            ) { KeyboardSetup.showPicker(context) }
        }
        if (!status.enabled) {
            Spacer(Modifier.height(12.dp))
            SettingsNote(stringResource(R.string.msg_turn_on_warning))
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** A segmented row of a setup step: its icon and what it does (or that it's done), then a check when done, else its button. Dialer's access row. */
@Composable
private fun SetupRow(index: Int, count: Int, @DrawableRes icon: Int, title: String, supporting: String, done: Boolean, action: String, enabled: Boolean = true, onAction: () -> Unit) {
    SegmentedListItem(
        shapes = groupShapes(index, count),
        colors = settingsRowColors(),
        leadingContent = { RowIcon(icon) },
        trailingContent = {
            Crossfade(done, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()) { isDone ->
                if (isDone) {
                    Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                } else {
                    FilledTonalButton(onClick = onAction, enabled = enabled) { Text(action) }
                }
            }
        },
        supportingContent = { Text(supporting) },
    ) {
        Text(title)
    }
}

/** Start inset of the title and texts, which the logo lines up with. */
private val TITLE_INSET = 8.dp
