package sh.hnet.keyboard.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** One back stack: Settings at the root (SPEC §2.3), its pages over it. */
@Serializable
sealed interface Screen : NavKey {
    @Serializable data object Settings : Screen
    @Serializable data object SettingsLanguages : Screen
    @Serializable data class SettingsKeyboardLanguage(val tag: String) : Screen
    @Serializable data object SettingsTyping : Screen
    @Serializable data object SettingsLearnedWords : Screen
    @Serializable data object SettingsLook : Screen
    @Serializable data object SettingsFeel : Screen
    @Serializable data object SettingsClipboard : Screen
    @Serializable data object SettingsLanguage : Screen
    @Serializable data object SettingsBackup : Screen
    @Serializable data object SettingsReset : Screen
    @Serializable data object SettingsAbout : Screen
    @Serializable data object SettingsWhatsNew : Screen
    @Serializable data object SettingsLicense : Screen
    @Serializable data object SettingsLicenses : Screen
}
