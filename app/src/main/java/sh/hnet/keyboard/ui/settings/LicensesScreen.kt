@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui.settings

import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.R
import sh.hnet.keyboard.ui.components.DialogConfirmButton
import sh.hnet.keyboard.ui.components.SettingsGroup
import sh.hnet.keyboard.ui.components.SettingsPage
import sh.hnet.keyboard.ui.components.settingsRowColors

/** A license a shipped component comes under: its name and its text. */
private enum class License(@param:StringRes val label: Int, @param:RawRes val text: Int) {
    APACHE(R.string.label_apache_license, R.raw.apache_license_2_0),
    BSD(R.string.label_bsd_license, R.raw.bsd_3_clause_protobuf),

    /** CC BY's attribution (owner, 7 Dec 2026): each data set's notice – source, rights holder, license, the changes made – before the license's text. */
    KWJP100(R.string.label_cc_by_4_license, R.raw.attribution_kwjp100),
    GOOGLE_BOOKS_NGRAM(R.string.label_cc_by_3_license, R.raw.attribution_google_books_ngram),

    /** The emoji's list and categories (owner, 7 Dec 2026): Unicode's notice, the changes, then the license. */
    UNICODE_EMOJI(R.string.label_unicode_license, R.raw.attribution_unicode_emoji),
}

/**
 * What ships in the app and under which license (checked against the release runtime classpath and its POMs; update when a dependency is added): all Apache 2.0 but the Protocol Buffers runtime DataStore carries (`datastore-preferences-external-protobuf`, BSD 3-Clause).
 */
private val COMPONENTS = listOf(
    "AndroidX (Jetpack Compose, Material 3, Navigation 3, DataStore, Lifecycle, Activity, Core, Autofill)" to License.APACHE,
    "Protocol Buffers (in DataStore)" to License.BSD,
    "Kotlin" to License.APACHE,
    "kotlinx.coroutines" to License.APACHE,
    "kotlinx.serialization" to License.APACHE,
    "atomicfu" to License.APACHE,
    "Guava" to License.APACHE,
    "Okio" to License.APACHE,
    "JSpecify" to License.APACHE,
    "JetBrains Java Annotations" to License.APACHE,
    "Material Symbols" to License.APACHE,
    "Unicode Emoji and CLDR annotations" to License.UNICODE_EMOJI,
)

/** The bundled dictionaries (SPEC §16.3): their word lists' source and license (`dictionaries/README.md`). */
private val DICTIONARIES = listOf(
    "Polski (AOSP LatinIME)" to License.APACHE,
    "English (US) (AOSP LatinIME)" to License.APACHE,
    "Polski – word pairs (KWJP100, IPI PAN)" to License.KWJP100,
    "English (US) – word pairs (Google Books Ngram)" to License.GOOGLE_BOOKS_NGRAM,
)

/**
 * Settings › About › Licenses: each component and its license, the text on tap.
 */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    var showing by rememberSaveable { mutableStateOf<License?>(null) }
    val app = LocalContext.current.applicationContext as KeyboardApplication
    val store = layoutStore()
    // The dictionaries added from files (SPEC §3.12): the language and the file, "Added from a file" and the license its header names; nothing to open (the file's text is the user's)
    val added by produceState(emptyList<Pair<String, String?>>(), app) {
        value = withContext(Dispatchers.IO) { app.addedDictionaries.languages().mapNotNull { tag -> app.addedDictionaries.info(tag)?.let { "${store.name(tag)} (${it.fileName})" to it.license } } }
    }
    SettingsPage(title = stringResource(R.string.label_licenses), onBack = onBack) {
        LicenseGroup(stringResource(R.string.title_licenses_components), COMPONENTS) { showing = it }
        LicenseGroup(stringResource(R.string.title_licenses_dictionaries), DICTIONARIES, added) { showing = it }
    }
    showing?.let { license ->
        val text = remember(resources, license) { resources.openRawResource(license.text).bufferedReader().use { it.readText() } }
        AlertDialog(
            onDismissRequest = { showing = null },
            title = { Text(stringResource(license.label)) },
            text = {
                SelectionContainer(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { DialogConfirmButton(onClick = { showing = null }) { Text(stringResource(R.string.button_close)) } },
        )
    }
}

/** Components and their licenses under [title], a row each; a tap shows the license's text. */
@Composable
private fun LicenseGroup(title: String, components: List<Pair<String, License>>, added: List<Pair<String, String?>> = emptyList(), onShow: (License) -> Unit) {
    val fromFile = stringResource(R.string.label_dictionary_from_file)
    SettingsGroup(title) {
        added.forEach { (name, license) ->
            row { shapes ->
                SegmentedListItem(
                    onClick = {},
                    shapes = shapes,
                    colors = settingsRowColors(),
                    supportingContent = { Text(listOfNotNull(fromFile, license).joinToString(" – ")) },
                ) {
                    Text(name)
                }
            }
        }
        components.forEach { (name, license) ->
            row { shapes ->
                SegmentedListItem(
                    onClick = { onShow(license) },
                    shapes = shapes,
                    colors = settingsRowColors(),
                    supportingContent = { Text(stringResource(license.label)) },
                ) {
                    Text(name)
                }
            }
        }
    }
}
