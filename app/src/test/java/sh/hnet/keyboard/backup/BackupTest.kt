package sh.hnet.keyboard.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.keyboard.OneHanded
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.input.KeyHeight
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.input.Vibration
import sh.hnet.keyboard.layout.LanguageChoice

class BackupTest {
    private val settings = KeyboardSettings(
        autoCapitals = false,
        doubleSpacePeriod = false,
        hints = false,
        keyPreview = false,
        numberRow = true,
        longPressMs = 500,
        vibration = Vibration.STRONG,
        sound = true,
        height = KeyHeight.TALL,
        split = false,
        languages = listOf(LanguageChoice("en", together = false), LanguageChoice("pl", layout = "qwerty_pl")),
    )
    private val oneHanded = OneHanded(on = true, side = Side.LEFT)
    private val sample = Backup.of(settings, oneHanded, "0.1.0", 1, "2026-12-06T10:00:00Z")
    private val shipped = setOf("pl", "en")
    private val defaults = Restored(KeyboardSettings(), OneHanded())

    private fun restore(backup: BackupFile, current: Restored = defaults) = Backup.restored(backup, current, shipped)

    @Test
    fun `a backup goes there and back`() {
        val check = Backup.check(Backup.encode(sample))
        assertTrue(check is BackupCheck.Valid)
        val backup = (check as BackupCheck.Valid).backup
        assertEquals(sample, backup)
        assertEquals(Restored(settings, oneHanded), restore(backup))
    }

    @Test
    fun `what isn't ours, or is newer, is refused`() {
        assertTrue(Backup.check("not json") is BackupCheck.NotOurs)
        assertTrue(Backup.check("""{"format":"sh.hnet.calculator.backup","formatVersion":1}""") is BackupCheck.NotOurs)
        assertEquals(BackupCheck.Newer(2), Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":2}"""))
        // A version that isn't a number is no crash (review)
        assertTrue(Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":{}}""") is BackupCheck.NotOurs)
        assertTrue(Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":[1]}""") is BackupCheck.NotOurs)
    }

    @Test
    fun `a section the file doesn't have stays as it is, a setting its section lacks gets its default`() {
        val current = Restored(settings, oneHanded)
        val check = Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x","unknown":3}""")
        assertTrue(check is BackupCheck.Valid)
        // Neither section: nothing changes
        assertEquals(current, restore((check as BackupCheck.Valid).backup, current))
        // Only the languages: the settings stay
        val languagesOnly = restore(check.backup.copy(languages = listOf(BackupLanguage("pl"))), current)
        assertEquals(current.settings.copy(languages = listOf(LanguageChoice("pl"))), languagesOnly.settings)
        assertEquals(oneHanded, languagesOnly.oneHanded)
        // A settings section with nothing in it: the defaults, the languages kept
        val emptySettings = restore(check.backup.copy(settings = BackupSettings()), current)
        assertEquals(KeyboardSettings(languages = settings.languages), emptySettings.settings)
        assertEquals(OneHanded(), emptySettings.oneHanded)
    }

    @Test
    fun `values this version can't use give their defaults`() {
        val backup = sample.copy(
            settings = sample.settings!!.copy(longPressDelay = 250, vibration = "BUZZ", height = "HUGE", oneHandedSide = "MIDDLE"),
            languages = listOf(BackupLanguage("pl"), BackupLanguage("pl", "other"), BackupLanguage(""), BackupLanguage("de")),
        )
        val restored = restore(backup)
        assertEquals(KeyboardSettings().longPressMs, restored.settings.longPressMs)
        assertEquals(Vibration.SYSTEM, restored.settings.vibration)
        assertEquals(KeyHeight.MEDIUM, restored.settings.height)
        assertEquals(Side.RIGHT, restored.oneHanded.side)
        assertEquals(listOf(LanguageChoice("pl")), restored.settings.languages)
        // Only languages this version doesn't ship: the default list
        assertEquals(KeyboardSettings().languages, restore(sample.copy(languages = listOf(BackupLanguage("de")))).settings.languages)
    }
}
