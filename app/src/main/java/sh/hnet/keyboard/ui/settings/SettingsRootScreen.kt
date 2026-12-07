@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import sh.hnet.keyboard.BuildConfig
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.R
import sh.hnet.keyboard.setup.KeyboardSetup
import sh.hnet.keyboard.setup.rememberSetupStatus
import sh.hnet.keyboard.ui.components.ProblemCard
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsNavigationRow
import sh.hnet.keyboard.ui.components.SettingsPage

/**
 * The Settings root (SPEC §16.2), the app's home: a large flexible top bar, the problem card while the keyboard is turned off or not chosen (handoff review: the family's card in place of the wizard's pages alone, §16.1), then the keyboard's groups, Typing (Languages and layouts, Typing) and Keyboard (Appearance, Vibration and sound), the family's groups, App (Language) and Data (Backup and restore, Reset), About on its own, and the Try field pinned at the bottom (§2.3).
 */
@Composable
fun SettingsRootScreen(onOpenLanguages: () -> Unit, onOpenTyping: () -> Unit, onOpenLearnedWords: () -> Unit, onOpenLook: () -> Unit, onOpenFeel: () -> Unit, onOpenClipboard: () -> Unit, onOpenLanguage: () -> Unit, onOpenBackup: () -> Unit, onOpenReset: () -> Unit, onOpenAbout: () -> Unit) {
    val context = LocalContext.current
    val status by rememberSetupStatus()
    val version = BuildConfig.VERSION_NAME.removePrefix("v")
    val language = appLanguages.firstOrNull { it.tag == currentLanguageTag(context) } ?: appLanguages.first()
    val preferences = remember { Preferences(context) }
    val first = remember { runBlocking { preferences.settings.first() } }
    val settings by preferences.settings.collectAsStateWithLifecycle(first)
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            SettingsPage(title = stringResource(R.string.app_name), onBack = null) {
                when {
                    !status.enabled -> ProblemCard(R.drawable.ic_keyboard, stringResource(R.string.title_turn_on), stringResource(R.string.msg_turn_on), action = stringResource(R.string.button_turn_on)) {
                        KeyboardSetup.openInputMethodSettings(context)
                    }
                    !status.chosen -> ProblemCard(R.drawable.ic_keyboard, stringResource(R.string.title_choose), stringResource(R.string.msg_choose), action = stringResource(R.string.button_choose)) {
                        KeyboardSetup.showPicker(context)
                    }
                }
                // The keyboard's own groups first (SPEC §16.2); the others join them in their stages
                SettingsGroup(stringResource(R.string.title_settings_group_typing)) {
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_language, stringResource(R.string.title_settings_languages), languagesSummary(settings.languages), onClick = onOpenLanguages)
                    }
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_keyboard, stringResource(R.string.title_settings_typing), typingSummary(settings), onClick = onOpenTyping)
                    }
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_dictionary, stringResource(R.string.title_learned_words), learnedWordsSummary(), onClick = onOpenLearnedWords)
                    }
                }
                SettingsGroup(stringResource(R.string.title_settings_group_keyboard)) {
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_straighten, stringResource(R.string.title_settings_look), lookSummary(settings), onClick = onOpenLook)
                    }
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_vibration, stringResource(R.string.title_settings_feel), feelSummary(settings), onClick = onOpenFeel)
                    }
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_content_paste, stringResource(R.string.title_settings_clipboard), clipboardSummary(settings), onClick = onOpenClipboard)
                    }
                }
                SettingsGroup(stringResource(R.string.title_settings_group_app)) {
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_translate, stringResource(R.string.title_settings_language), stringResource(language.name), onClick = onOpenLanguage)
                    }
                }
                SettingsGroup(stringResource(R.string.title_settings_group_data)) {
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_settings_backup_restore, stringResource(R.string.title_backup), stringResource(R.string.desc_backup_row), onClick = onOpenBackup)
                    }
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_restart_alt, stringResource(R.string.title_settings_reset), stringResource(R.string.desc_settings_reset_row), onClick = onOpenReset)
                    }
                }
                SettingsGroup {
                    row { shapes ->
                        SettingsNavigationRow(shapes, R.drawable.ic_info, stringResource(R.string.title_settings_about), stringResource(R.string.label_version_value, version), onClick = onOpenAbout)
                    }
                }
            }
        }
        TryField()
    }
}

/**
 * The Try field (SPEC §2.3): Messages' composer field (a 24 dp pill on `surfaceContainerHigh`, growing to four lines) with the keyboard's icon, pinned under the settings and riding above the keyboard, where every change is felt at once. Sentences start with a capital, as in a composer.
 */
@Composable
private fun TryField() {
    val field = rememberTextFieldState()
    val colors = MaterialTheme.colorScheme
    val placeholder = stringResource(R.string.hint_try_keyboard)
    BasicTextField(
        state = field,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        cursorBrush = SolidColor(colors.primary),
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = 56.dp)
            .background(colors.surfaceContainerHigh, RoundedCornerShape(24.dp))
            .semantics { contentDescription = placeholder },
        decorator = { inner ->
            Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_keyboard), contentDescription = null, tint = colors.onSurfaceVariant)
                Box(Modifier.weight(1f)) {
                    if (field.text.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, maxLines = 1)
                    inner()
                }
            }
        },
    )
}
