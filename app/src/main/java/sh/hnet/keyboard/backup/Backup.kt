package sh.hnet.keyboard.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.hnet.keyboard.OneHanded
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.input.KeyHeight
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.input.LONG_PRESS_MAX
import sh.hnet.keyboard.input.LONG_PRESS_MIN
import sh.hnet.keyboard.input.LONG_PRESS_STEP
import sh.hnet.keyboard.input.Vibration
import sh.hnet.keyboard.layout.LanguageChoice

/**
 * The keyboard's backup file (SPEC §16.2), shaped as Calculator's, Music's, Clock's and News's: the keyboard's settings, its languages and one-handed mode. Not in it: the app's language, and nothing typed (learned words join as an option with Stage 2). Pure Kotlin, unit-tested.
 */
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val formatVersion: Int = FORMAT_VERSION,
    val appVersion: String,
    val appVersionCode: Long,
    /** ISO 8601, UTC. */
    val createdAt: String,
    /** Absent (a file without it): the settings stay as they are. */
    val settings: BackupSettings? = null,
    /** Absent: the languages stay as they are. */
    val languages: List<BackupLanguage>? = null,
) {
    companion object {
        const val FORMAT = "sh.hnet.keyboard.backup"
        const val FORMAT_VERSION = 1
    }
}

/** Every setting may be absent (a backup from before it existed): a restore then leaves the default. Enum values by name. */
@Serializable
data class BackupSettings(
    val autoCapitals: Boolean? = null,
    val doubleSpacePeriod: Boolean? = null,
    val numberRow: Boolean? = null,
    val longPressHints: Boolean? = null,
    val keyPreview: Boolean? = null,
    /** Milliseconds. */
    val longPressDelay: Long? = null,
    val vibration: String? = null,
    val keySound: Boolean? = null,
    val height: String? = null,
    val split: Boolean? = null,
    val oneHanded: Boolean? = null,
    val oneHandedSide: String? = null,
)

/** A language on the list, in its order: its tag, its layout and whether it's typed together with the phone's language. */
@Serializable
data class BackupLanguage(val tag: String, val layout: String? = null, val together: Boolean? = null)

/** What a picked file turned out to be, before anything changes. */
sealed interface BackupCheck {
    data class Valid(val backup: BackupFile) : BackupCheck

    /** Not JSON, or JSON of something else. */
    data class NotOurs(val details: String) : BackupCheck

    /** Made by a later version with a format this one doesn't know. */
    data class Newer(val formatVersion: Int) : BackupCheck
}

/** What a backup restores: the keys' settings (with the languages) and one-handed mode. */
data class Restored(val settings: KeyboardSettings, val oneHanded: OneHanded)

object Backup {
    /** Lenient on what it reads (unknown fields from later versions within the format), plain on what it writes. */
    val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
        explicitNulls = false
    }

    fun encode(backup: BackupFile): String = json.encodeToString(BackupFile.serializer(), backup)

    /** Checks [text] in order: JSON at all, our format, a version we read, then the content. */
    fun check(text: String): BackupCheck {
        val root = try {
            json.parseToJsonElement(text).jsonObject
        } catch (e: SerializationException) {
            return BackupCheck.NotOurs(e.message ?: "Not JSON")
        } catch (e: IllegalArgumentException) {
            return BackupCheck.NotOurs(e.message ?: "Not a JSON object")
        }
        if (root.string("format") != BackupFile.FORMAT) return BackupCheck.NotOurs("format: ${root.string("format") ?: "absent"}")
        // Read safely: an object or an array there would throw (review)
        val version = (root["formatVersion"] as? JsonPrimitive)?.intOrNull ?: return BackupCheck.NotOurs("formatVersion absent")
        if (version > BackupFile.FORMAT_VERSION) return BackupCheck.Newer(version)
        return try {
            BackupCheck.Valid(json.decodeFromJsonElement(BackupFile.serializer(), root))
        } catch (e: SerializationException) {
            BackupCheck.NotOurs(e.message ?: "Malformed backup")
        } catch (e: IllegalArgumentException) {
            BackupCheck.NotOurs(e.message ?: "Malformed backup")
        }
    }

    /** A backup of [settings] and [oneHanded], made at [createdAt] by the app's [appVersion]. */
    fun of(settings: KeyboardSettings, oneHanded: OneHanded, appVersion: String, appVersionCode: Long, createdAt: String) = BackupFile(
        appVersion = appVersion,
        appVersionCode = appVersionCode,
        createdAt = createdAt,
        settings = BackupSettings(
            autoCapitals = settings.autoCapitals,
            doubleSpacePeriod = settings.doubleSpacePeriod,
            numberRow = settings.numberRow,
            longPressHints = settings.hints,
            keyPreview = settings.keyPreview,
            longPressDelay = settings.longPressMs,
            vibration = settings.vibration.name,
            keySound = settings.sound,
            height = settings.height.name,
            split = settings.split,
            oneHanded = oneHanded.on,
            oneHandedSide = oneHanded.side.name,
        ),
        languages = settings.languages.map { BackupLanguage(it.tag, it.layout, it.together) },
    )

    /**
     * What [backup] restores over [current]: a section the file doesn't have stays as it is (the family's rule); in a section it has, every setting it holds, the default where it holds none or one this version can't use (an unknown name, a delay out of range); the languages this version ships ([shipped]), in their order, without repeats, the default list when none is left.
     */
    fun restored(backup: BackupFile, current: Restored, shipped: Set<String>): Restored {
        val defaults = KeyboardSettings()
        val languages = backup.languages?.let { list ->
            list.filter { it.tag in shipped }.distinctBy { it.tag }.map { LanguageChoice(it.tag, it.layout, it.together ?: true) }.ifEmpty { defaults.languages }
        } ?: current.settings.languages
        val s = backup.settings ?: return current.copy(settings = current.settings.copy(languages = languages))
        return Restored(
            settings = KeyboardSettings(
                autoCapitals = s.autoCapitals ?: defaults.autoCapitals,
                doubleSpacePeriod = s.doubleSpacePeriod ?: defaults.doubleSpacePeriod,
                hints = s.longPressHints ?: defaults.hints,
                keyPreview = s.keyPreview ?: defaults.keyPreview,
                numberRow = s.numberRow ?: defaults.numberRow,
                longPressMs = s.longPressDelay?.takeIf { it in LONG_PRESS_MIN..LONG_PRESS_MAX && it % LONG_PRESS_STEP == 0L } ?: defaults.longPressMs,
                vibration = s.vibration?.let { name -> Vibration.entries.firstOrNull { it.name == name } } ?: defaults.vibration,
                sound = s.keySound ?: defaults.sound,
                height = s.height?.let { name -> KeyHeight.entries.firstOrNull { it.name == name } } ?: defaults.height,
                split = s.split ?: defaults.split,
                languages = languages,
            ),
            oneHanded = OneHanded(
                on = s.oneHanded ?: false,
                side = s.oneHandedSide?.let { name -> Side.entries.firstOrNull { it.name == name } } ?: Side.RIGHT,
            ),
        )
    }

    private fun JsonObject.string(key: String): String? = try {
        this[key]?.jsonPrimitive?.contentOrNull
    } catch (_: IllegalArgumentException) {
        null
    }
}
