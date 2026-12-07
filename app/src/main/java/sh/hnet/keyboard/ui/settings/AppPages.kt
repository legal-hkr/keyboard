@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.settings

import android.app.LocaleManager
import android.content.Context
import android.os.LocaleList
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.R
import sh.hnet.keyboard.ui.components.ConfirmDestructiveDialog
import sh.hnet.keyboard.ui.components.DestructiveButton
import sh.hnet.keyboard.ui.components.SettingsDescription
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsGroupHeader
import sh.hnet.keyboard.ui.components.SettingsPage
import sh.hnet.keyboard.ui.components.SettingsRadioRow

/** A language the app is translated into; an empty tag follows the system. */
class AppLanguage(val tag: String, @param:StringRes val name: Int)

val appLanguages = listOf(
    AppLanguage("", R.string.language_system_default),
    AppLanguage("en", R.string.language_name_en),
    AppLanguage("pl", R.string.language_name_pl),
)

/** The app's language tag; empty when it follows the system. */
fun currentLanguageTag(context: Context): String {
    val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
    return if (locales.isEmpty) "" else locales.get(0)?.language.orEmpty()
}

private fun setLanguage(context: Context, tag: String) {
    context.getSystemService(LocaleManager::class.java).applicationLocales =
        if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
}

/**
 * Language (as ComfyChair): one choice among the translations. The choice is held here, set by the tap and read again at each change of configuration (the activity is recreated by a change of language), so the list never keeps the old language marked.
 */
@Composable
fun LanguageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var current by remember(configuration) { mutableStateOf(currentLanguageTag(context)) }
    SettingsPage(title = stringResource(R.string.title_settings_language), onBack = onBack) {
        Column(Modifier.selectableGroup()) {
            SettingsGroup {
                appLanguages.forEach { language ->
                    row { shapes ->
                        SettingsRadioRow(shapes, stringResource(language.name), selected = language.tag == current, onSelect = {
                            if (language.tag != current) {
                                setLanguage(context, language.tag)
                                current = language.tag
                            }
                        })
                    }
                }
            }
        }
    }
}

/**
 * Reset: Restore defaults, confirmed (as ComfyChair). Settings go back to their defaults and the language follows the system.
 */
@Composable
fun ResetScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    val done = stringResource(R.string.msg_defaults_restored)
    val failed = stringResource(R.string.error_reset)
    SettingsPage(title = stringResource(R.string.title_settings_reset), onBack = onBack) {
        SettingsGroupHeader(stringResource(R.string.title_settings))
        SettingsDescription(stringResource(R.string.desc_settings_reset))
        // A single destructive action: an outlined button in the error color (owner's decision)
        DestructiveButton(stringResource(R.string.button_restore_defaults), R.drawable.ic_history, { confirming = true }, Modifier.padding(top = 8.dp))
    }
    if (confirming) {
        ConfirmDestructiveDialog(
            icon = R.drawable.ic_history,
            title = stringResource(R.string.title_confirm_restore_defaults),
            text = AnnotatedString(stringResource(R.string.msg_confirm_restore_defaults)),
            confirmLabel = stringResource(R.string.button_restore),
            onConfirm = {
                confirming = false
                // In the process's scope: leaving the page or a recreated activity must not stop a reset halfway (review, 6 Dec 2026)
                val app = context.applicationContext as KeyboardApplication
                app.appScope.launch(Dispatchers.Main) {
                    // The keyboard's settings, its languages and one-handed mode too; said done only once written (review, as Calculator's)
                    val written = Preferences(app).reset()
                    Toast.makeText(app, if (written) done else failed, Toast.LENGTH_SHORT).show()
                    // Last: a language change recreates the activity
                    // Only once the reset is written: else half a reset (review)
                    if (written && currentLanguageTag(app).isNotEmpty()) setLanguage(app, "")
                }
            },
            onDismiss = { confirming = false },
        )
    }
}
