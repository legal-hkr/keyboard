@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package sh.hnet.keyboard.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import sh.hnet.keyboard.R
import sh.hnet.keyboard.about.WhatsNew
import sh.hnet.keyboard.setup.KeyboardSetup
import sh.hnet.keyboard.ui.components.LocalMessageScope
import sh.hnet.keyboard.ui.components.LocalSnackbarLift
import sh.hnet.keyboard.ui.components.LocalSnackbars
import sh.hnet.keyboard.ui.settings.AboutScreen
import sh.hnet.keyboard.ui.settings.AppLicenseScreen
import sh.hnet.keyboard.ui.settings.AppearanceScreen
import sh.hnet.keyboard.ui.settings.BackupScreen
import sh.hnet.keyboard.ui.settings.ClipboardScreen
import sh.hnet.keyboard.ui.settings.FeelScreen
import sh.hnet.keyboard.ui.settings.KeyboardLanguageScreen
import sh.hnet.keyboard.ui.settings.LanguageScreen
import sh.hnet.keyboard.ui.settings.LanguagesScreen
import sh.hnet.keyboard.ui.settings.LearnedWordsScreen
import sh.hnet.keyboard.ui.settings.LicensesScreen
import sh.hnet.keyboard.ui.settings.ResetScreen
import sh.hnet.keyboard.ui.settings.SettingsRootScreen
import sh.hnet.keyboard.ui.settings.TypingScreen
import sh.hnet.keyboard.ui.settings.WhatsNewScreen
import sh.hnet.keyboard.ui.welcome.WizardScreen

/**
 * The app's shell: the first-run wizard until it is done, then one back stack with Settings at its root (SPEC §2.3) and its pages over it; snackbars.
 */
@Composable
fun KeyboardApp() {
    val context = LocalContext.current
    val stack = rememberNavBackStack(Screen.Settings)
    val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    // A page opened once: a quick double tap on a row pushed it twice, and the first Back seemed to do nothing (review; Dialer's guard)
    val open: (Screen) -> Unit = { screen -> if (stack.lastOrNull() != screen) stack.add(screen) }
    val snackbars = remember { SnackbarHostState() }
    var wizard by rememberSaveable { mutableStateOf(!KeyboardSetup.wizardDone(context)) }

    // After an update, once: "Updated to x.y.z" with What's new (as ComfyChair); not over the wizard (the family's snackbar decision)
    val updatedTo = stringResource(R.string.whats_new_updated_snackbar)
    val whatsNew = stringResource(R.string.whats_new_title)
    LaunchedEffect(wizard) {
        if (wizard) return@LaunchedEffect
        val version = WhatsNew.takeUpdateNotice(context) ?: return@LaunchedEffect
        if (snackbars.showSnackbar(updatedTo.format(version), actionLabel = whatsNew, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
            stack.add(Screen.SettingsAbout)
            stack.add(Screen.SettingsWhatsNew)
        }
    }

    val scope = rememberCoroutineScope()
    if (wizard) {
        Box(Modifier.fillMaxSize()) {
            WizardScreen(snackbars, scope, onDone = {
                KeyboardSetup.markWizardDone(context)
                wizard = false
            })
            // The restore's messages over the wizard, as Messages': above its page's button, never over it (the family's decision of 28 Nov 2026: 88 dp)
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp)) { data ->
                Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
        return
    }

    val motion = MaterialTheme.motionScheme
    val spatial: FiniteAnimationSpec<IntOffset> = motion.defaultSpatialSpec()
    val effects: FiniteAnimationSpec<Float> = motion.defaultEffectsSpec()
    val fastEffects: FiniteAnimationSpec<Float> = motion.fastEffectsSpec()
    val density = LocalDensity.current
    val shift = with(density) { 30.dp.roundToPx() }
    // The pages' snackbars (Undo after a removal) and the main action rising above a showing one, as Messages' shell
    var snackbarHeight by remember { mutableStateOf(0.dp) }
    val snackbarLift = if (snackbars.currentSnackbarData != null) snackbarHeight else 0.dp

    CompositionLocalProvider(LocalSnackbars provides snackbars, LocalMessageScope provides scope, LocalSnackbarLift provides snackbarLift) {
        Scaffold(
            contentWindowInsets = WindowInsets(0),
            snackbarHost = {
                SnackbarHost(snackbars, Modifier.navigationBarsPadding()) { data ->
                    Snackbar(data, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.padding(horizontal = 12.dp).onSizeChanged { snackbarHeight = with(density) { it.height.toDp() } })
                }
            },
        ) { padding ->
            NavDisplay(
                backStack = stack,
                onBack = back,
                modifier = Modifier.fillMaxSize().padding(padding),
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator<NavKey>()),
                transitionSpec = {
                    (slideInHorizontally(spatial) { shift } + fadeIn(effects)) togetherWith
                        (slideOutHorizontally(spatial) { -shift } + fadeOut(fastEffects))
                },
                popTransitionSpec = {
                    (slideInHorizontally(spatial) { -shift } + fadeIn(effects)) togetherWith
                        (slideOutHorizontally(spatial) { shift } + fadeOut(fastEffects))
                },
                predictivePopTransitionSpec = {
                    (slideInHorizontally(spatial) { -shift } + fadeIn(effects)) togetherWith
                        (slideOutHorizontally(spatial) { shift } + fadeOut(fastEffects))
                },
                entryProvider = entryProvider {
                    entry<Screen.Settings> {
                        SettingsRootScreen(
                            onOpenLanguages = { open(Screen.SettingsLanguages) },
                            onOpenTyping = { open(Screen.SettingsTyping) },
                            onOpenLearnedWords = { open(Screen.SettingsLearnedWords) },
                            onOpenLook = { open(Screen.SettingsLook) },
                            onOpenFeel = { open(Screen.SettingsFeel) },
                            onOpenClipboard = { open(Screen.SettingsClipboard) },
                            onOpenLanguage = { open(Screen.SettingsLanguage) },
                            onOpenBackup = { open(Screen.SettingsBackup) },
                            onOpenReset = { open(Screen.SettingsReset) },
                            onOpenAbout = { open(Screen.SettingsAbout) },
                        )
                    }
                    entry<Screen.SettingsAbout> {
                        AboutScreen(
                            onBack = back,
                            onOpenWhatsNew = { open(Screen.SettingsWhatsNew) },
                            onOpenLicense = { open(Screen.SettingsLicense) },
                            onOpenLicenses = { open(Screen.SettingsLicenses) },
                        )
                    }
                    entry<Screen.SettingsLicenses> { LicensesScreen(onBack = back) }
                    entry<Screen.SettingsLanguages> { LanguagesScreen(onBack = back, onOpenLanguage = { open(Screen.SettingsKeyboardLanguage(it)) }) }
                    entry<Screen.SettingsKeyboardLanguage> { KeyboardLanguageScreen(it.tag, onBack = back) }
                    entry<Screen.SettingsTyping> { TypingScreen(onBack = back) }
                    entry<Screen.SettingsLearnedWords> { LearnedWordsScreen(onBack = back) }
                    entry<Screen.SettingsLook> { AppearanceScreen(onBack = back) }
                    entry<Screen.SettingsFeel> { FeelScreen(onBack = back) }
                    entry<Screen.SettingsClipboard> { ClipboardScreen(onBack = back) }
                    entry<Screen.SettingsLanguage> { LanguageScreen(onBack = back) }
                    entry<Screen.SettingsBackup> { BackupScreen(onBack = back) }
                    entry<Screen.SettingsReset> { ResetScreen(onBack = back) }
                    entry<Screen.SettingsWhatsNew> { WhatsNewScreen(onBack = back) }
                    entry<Screen.SettingsLicense> { AppLicenseScreen(onBack = back) }
                },
            )
        }
    }
}
