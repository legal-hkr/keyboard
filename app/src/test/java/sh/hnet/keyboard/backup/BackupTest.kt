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
import sh.hnet.keyboard.layout.LayoutStore

class BackupTest {
    private val settings = KeyboardSettings(
        autoCapitals = false,
        doubleSpacePeriod = false,
        autocorrect = false,
        suggestions = false,
        nextWord = false,
        glide = false,
        glideTrail = false,
        learn = false,
        rememberPerApp = false,
        // Every value other than its default, so the round trip checks each
        hints = true,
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
    private val shipped = mapOf("pl" to setOf("qwerty_pl"), "en" to setOf("qwerty_us"))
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
        // No format before the first (review)
        assertTrue(Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":0,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x"}""") is BackupCheck.NotOurs)
        assertTrue(Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":-1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x"}""") is BackupCheck.NotOurs)
    }

    @Test
    fun `a byte order mark before the file is no reason to refuse it`() {
        assertEquals(BackupCheck.Valid(sample), Backup.check("\uFEFF" + Backup.encode(sample)))
    }

    @Test
    fun `a value of the wrong type gives its default, the rest is restored`() {
        val text = Backup.encode(sample)
            .replace("\"vibration\": \"STRONG\"", "\"vibration\": 3")
            .replace("\"longPressDelay\": 500", "\"longPressDelay\": \"500\"")
            .replace("\"autoCapitals\": false", "\"autoCapitals\": \"false\"")
            .replace("\"together\": false", "\"together\": 1")
        val check = Backup.check(text)
        assertTrue(check is BackupCheck.Valid)
        val restored = restore((check as BackupCheck.Valid).backup)
        val defaults = KeyboardSettings()
        assertEquals(defaults.vibration, restored.settings.vibration)
        assertEquals(defaults.longPressMs, restored.settings.longPressMs)
        assertEquals(defaults.autoCapitals, restored.settings.autoCapitals)
        // The rest as saved, the language with its default pairing
        assertEquals(settings.height, restored.settings.height)
        assertEquals(settings.sound, restored.settings.sound)
        assertEquals(oneHanded, restored.oneHanded)
        assertEquals(listOf(LanguageChoice("en"), LanguageChoice("pl", layout = "qwerty_pl")), restored.settings.languages)
        // A section of the wrong kind is an empty one; a language without a tag is left out
        val odd = Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x","settings":"x","languages":[{"tag":5},"pl",{"tag":"pl"}]}""")
        assertTrue(odd is BackupCheck.Valid)
        val oddBackup = (odd as BackupCheck.Valid).backup
        assertEquals(BackupSettings(), oddBackup.settings)
        assertEquals(listOf(BackupLanguage("pl")), oddBackup.languages)
        // A section that is null is absent: it stays as it is
        val none = Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x","settings":null,"languages":null}""")
        assertTrue(none is BackupCheck.Valid)
        val current = Restored(settings, oneHanded)
        assertEquals(current, restore((none as BackupCheck.Valid).backup, current))
    }

    @Test
    fun `a section the file doesn't have stays as it is, a setting its section lacks gets its default`() {
        val current = Restored(settings, oneHanded)
        val check = Backup.check("""{"format":"sh.hnet.keyboard.backup","formatVersion":1,"appVersion":"0.1.0","appVersionCode":1,"createdAt":"x","unknown":3}""")
        assertTrue(check is BackupCheck.Valid)
        // Neither section: nothing changes
        assertEquals(current, restore((check as BackupCheck.Valid).backup, current))
        // Only the languages: the settings stay (a file from before Emoji: Emoji at the list's end, owner 7 Dec 2026)
        val languagesOnly = restore(check.backup.copy(languages = listOf(BackupLanguage("pl"))), current)
        assertEquals(current.settings.copy(languages = listOf(LanguageChoice("pl"), LanguageChoice(LayoutStore.EMOJI))), languagesOnly.settings)
        assertEquals(oneHanded, languagesOnly.oneHanded)
        // A settings section with nothing in it: the defaults, the languages kept
        val emptySettings = restore(check.backup.copy(settings = BackupSettings()), current)
        assertEquals(KeyboardSettings(languages = settings.languages), emptySettings.settings)
        assertEquals(OneHanded(), emptySettings.oneHanded)
    }

    @Test
    fun `v0_1_0's heights are read as the nearest of the three, the new ones as they are (owner, 7 Dec 2026)`() {
        val written = sample.settings!!
        assertEquals("TALL", written.keyHeight)
        // v0.1.0's name too, for a restore there: the new Tall (62) was its Extra tall
        assertEquals("EXTRA_TALL", written.height)
        fun height(old: String?, new: String? = null) = restore(sample.copy(settings = written.copy(height = old, keyHeight = new))).settings.height
        // v0.1.0's Tall (58) is the standard now, its Extra tall (62) the new Tall, its lower ones the new Short
        assertEquals(KeyHeight.MEDIUM, height("TALL"))
        assertEquals(KeyHeight.TALL, height("EXTRA_TALL"))
        assertEquals(KeyHeight.SHORT, height("EXTRA_SHORT"))
        assertEquals(KeyHeight.SHORT, height("MEDIUM"))
        assertEquals(KeyHeight.MEDIUM, height(null))
        assertEquals(KeyHeight.MEDIUM, height("HUGE"))
        // The new field wins
        assertEquals(KeyHeight.TALL, height("TALL", "TALL"))
    }

    @Test
    fun `values this version can't use give their defaults`() {
        val backup = sample.copy(
            settings = sample.settings!!.copy(longPressDelay = 250, vibration = "BUZZ", height = "HUGE", keyHeight = "HUGE", oneHandedSide = "MIDDLE"),
            languages = listOf(BackupLanguage("pl"), BackupLanguage("pl", "other"), BackupLanguage(""), BackupLanguage("fr")),
        )
        val restored = restore(backup)
        assertEquals(KeyboardSettings().longPressMs, restored.settings.longPressMs)
        assertEquals(Vibration.SYSTEM, restored.settings.vibration)
        assertEquals(KeyHeight.MEDIUM, restored.settings.height)
        assertEquals(Side.RIGHT, restored.oneHanded.side)
        assertEquals(listOf(LanguageChoice("pl")), restored.settings.languages)
        // A layout the language doesn't ship is left to the language's default (review)
        assertEquals(listOf(LanguageChoice("pl")), restore(sample.copy(languages = listOf(BackupLanguage("pl", "azerty_fr")))).settings.languages)
        // Only languages this version doesn't ship: the default list
        assertEquals(KeyboardSettings().languages, restore(sample.copy(languages = listOf(BackupLanguage("fr")))).settings.languages)
    }

    @Test
    fun `Emoji in a backup is kept where it is, its key setting restored, never alone (owner, 7 Dec 2026)`() {
        val written = Backup.of(settings.copy(languages = listOf(LanguageChoice(LayoutStore.EMOJI), LanguageChoice("en")), emojiKey = false), oneHanded, "0.2.0", 2, "x")
        assertEquals(listOf(LayoutStore.EMOJI, "en"), written.languages!!.map { it.tag })
        val restored = restore(written)
        assertEquals(listOf(LayoutStore.EMOJI, "en"), restored.settings.languages.map { it.tag })
        assertEquals(false, restored.settings.emojiKey)
        assertEquals(sh.hnet.keyboard.emoji.SkinTone.NONE, restored.settings.emojiTone)
        assertEquals(sh.hnet.keyboard.emoji.SkinTone.DARK, restore(Backup.of(settings.copy(emojiTone = sh.hnet.keyboard.emoji.SkinTone.DARK), oneHanded, "0.2.0", 2, "x")).settings.emojiTone)
        // Removed by the user: a newer file without it stays without it
        assertEquals(listOf("en"), restore(Backup.of(settings.copy(languages = listOf(LanguageChoice("en"))), oneHanded, "0.2.0", 2, "x")).settings.languages.map { it.tag })
        // Emoji alone types nothing: the default list
        assertEquals(KeyboardSettings().languages, restore(written.copy(languages = listOf(BackupLanguage(LayoutStore.EMOJI)))).settings.languages)
    }
}
