package sh.hnet.keyboard.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.hnet.keyboard.OneHanded
import sh.hnet.keyboard.Side
import sh.hnet.keyboard.clipboard.ClipKeep
import sh.hnet.keyboard.emoji.SkinTone
import sh.hnet.keyboard.input.KeyHeight
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.input.LONG_PRESS_MAX
import sh.hnet.keyboard.input.LONG_PRESS_MIN
import sh.hnet.keyboard.input.LONG_PRESS_STEP
import sh.hnet.keyboard.input.Vibration
import sh.hnet.keyboard.layout.LanguageChoice
import sh.hnet.keyboard.layout.LayoutStore

/**
 * The keyboard's backup file (SPEC §16.2), shaped as Calculator's, Music's, Clock's and News's: the keyboard's settings, its languages and one-handed mode. Not in it: the app's language, the languages remembered for the apps, and nothing typed (the learned words have a data backup of their own, [DataBackupFile]). Pure Kotlin, unit-tested.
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
    val autocorrect: Boolean? = null,
    val showSuggestions: Boolean? = null,
    val nextWordSuggestions: Boolean? = null,
    val glideTyping: Boolean? = null,
    val showGlideTrail: Boolean? = null,
    val learnNewWords: Boolean? = null,
    val rememberLanguagePerApp: Boolean? = null,
    val numberRow: Boolean? = null,
    val longPressHints: Boolean? = null,
    val keyPreview: Boolean? = null,
    /** Milliseconds. */
    val longPressDelay: Long? = null,
    val vibration: String? = null,
    val keySound: Boolean? = null,
    /** v0.1.0's height ([KeyHeight.legacy]): read where [keyHeight] isn't there, written for v0.1.0 ([KeyHeight.legacyName]). */
    val height: String? = null,
    val keyHeight: String? = null,
    val split: Boolean? = null,
    /** The emoji key in the comma's place (owner, 7 Dec 2026); absent in a file from before Emoji, whose list then gets Emoji at its end. */
    val emojiKey: Boolean? = null,
    val emojiSkinTone: String? = null,
    val clipboardHistory: Boolean? = null,
    val clipboardKeep: String? = null,
    val oneHanded: Boolean? = null,
    val oneHandedSide: String? = null,
)

/** A language on the list, in its order: its tag, its layout and whether it's typed together with the phone's language. */
@Serializable
data class BackupLanguage(val tag: String, val layout: String? = null, val together: Boolean? = null)

/** What a picked file turned out to be, before anything changes. */
sealed interface BackupCheck {
    data class Valid(val backup: BackupFile) : BackupCheck

    /** A data backup: the learned words and pairs (restored from Settings only; owner, 6 Dec 2026). */
    data class Data(val backup: DataBackupFile) : BackupCheck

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
            // A byte order mark some editors put before UTF-8 isn't JSON (review)
            json.parseToJsonElement(text.removePrefix("\uFEFF")).jsonObject
        } catch (e: SerializationException) {
            return BackupCheck.NotOurs(e.message ?: "Not JSON")
        } catch (e: IllegalArgumentException) {
            return BackupCheck.NotOurs(e.message ?: "Not a JSON object")
        }
        val format = root.string("format")
        if (format != BackupFile.FORMAT && format != DataBackupFile.FORMAT) return BackupCheck.NotOurs("format: ${format ?: "absent"}")
        // Read safely: an object or an array there would throw (review)
        val version = (root["formatVersion"] as? JsonPrimitive)?.intOrNull ?: return BackupCheck.NotOurs("formatVersion absent")
        if (version > (if (format == DataBackupFile.FORMAT) DataBackupFile.FORMAT_VERSION else BackupFile.FORMAT_VERSION)) return BackupCheck.Newer(version)
        // No format before the first (review)
        if (version < 1) return BackupCheck.NotOurs("formatVersion: $version")
        return try {
            if (format == DataBackupFile.FORMAT) BackupCheck.Data(DataBackup.decode(root))
            else BackupCheck.Valid(json.decodeFromJsonElement(BackupFile.serializer(), usable(root)))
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
            autocorrect = settings.autocorrect,
            showSuggestions = settings.suggestions,
            nextWordSuggestions = settings.nextWord,
            glideTyping = settings.glide,
            showGlideTrail = settings.glideTrail,
            learnNewWords = settings.learn,
            rememberLanguagePerApp = settings.rememberPerApp,
            numberRow = settings.numberRow,
            longPressHints = settings.hints,
            keyPreview = settings.keyPreview,
            longPressDelay = settings.longPressMs,
            vibration = settings.vibration.name,
            keySound = settings.sound,
            height = settings.height.legacyName,
            keyHeight = settings.height.name,
            split = settings.split,
            emojiKey = settings.emojiKey,
            emojiSkinTone = settings.emojiTone.name,
            clipboardHistory = settings.clipboardHistory,
            clipboardKeep = settings.clipboardKeep.name,
            oneHanded = oneHanded.on,
            oneHandedSide = oneHanded.side.name,
        ),
        languages = settings.languages.map { BackupLanguage(it.tag, it.layout, it.together) },
    )

    /**
     * What [backup] restores over [current]: a section the file doesn't have stays as it is (the family's rule); in a section it has, every setting it holds, the default where it holds none or one this version can't use (an unknown name, a delay out of range); the languages this version ships ([shipped], each with its layouts), in their order, without repeats, a layout it doesn't ship for the language left to the language's default, the default list when none is left.
     */
    fun restored(backup: BackupFile, current: Restored, shipped: Map<String, Set<String>>): Restored {
        val defaults = KeyboardSettings()
        val languages = backup.languages?.let { list ->
            val restored = list.filter { it.tag in shipped || it.tag == LayoutStore.EMOJI }.distinctBy { it.tag }.map { language ->
                if (language.tag == LayoutStore.EMOJI) LanguageChoice(LayoutStore.EMOJI) else LanguageChoice(language.tag, language.layout?.takeIf { it in shipped.getValue(language.tag) }, language.together ?: true)
            }
            // At least one language (Emoji alone types nothing); a list from before Emoji gets it at its end, as a stored one does (owner, 7 Dec 2026)
            when {
                restored.none { it.tag != LayoutStore.EMOJI } -> defaults.languages
                backup.settings?.emojiKey == null -> LayoutStore.withEmoji(restored)
                else -> restored
            }
        } ?: current.settings.languages
        val s = backup.settings ?: return current.copy(settings = current.settings.copy(languages = languages))
        return Restored(
            settings = KeyboardSettings(
                autoCapitals = s.autoCapitals ?: defaults.autoCapitals,
                doubleSpacePeriod = s.doubleSpacePeriod ?: defaults.doubleSpacePeriod,
                autocorrect = s.autocorrect ?: defaults.autocorrect,
                suggestions = s.showSuggestions ?: defaults.suggestions,
                nextWord = s.nextWordSuggestions ?: defaults.nextWord,
                glide = s.glideTyping ?: defaults.glide,
                glideTrail = s.showGlideTrail ?: defaults.glideTrail,
                learn = s.learnNewWords ?: defaults.learn,
                rememberPerApp = s.rememberLanguagePerApp ?: defaults.rememberPerApp,
                hints = s.longPressHints ?: defaults.hints,
                keyPreview = s.keyPreview ?: defaults.keyPreview,
                numberRow = s.numberRow ?: defaults.numberRow,
                longPressMs = s.longPressDelay?.takeIf { it in LONG_PRESS_MIN..LONG_PRESS_MAX && it % LONG_PRESS_STEP == 0L } ?: defaults.longPressMs,
                vibration = s.vibration?.let { name -> Vibration.entries.firstOrNull { it.name == name } } ?: defaults.vibration,
                sound = s.keySound ?: defaults.sound,
                height = s.keyHeight?.let { name -> KeyHeight.entries.firstOrNull { it.name == name } } ?: s.height?.let(KeyHeight::legacy) ?: defaults.height,
                split = s.split ?: defaults.split,
                languages = languages,
                emojiKey = s.emojiKey ?: defaults.emojiKey,
                emojiTone = s.emojiSkinTone?.let { name -> SkinTone.entries.firstOrNull { it.name == name } } ?: defaults.emojiTone,
                clipboardHistory = s.clipboardHistory ?: defaults.clipboardHistory,
                clipboardKeep = s.clipboardKeep?.let { name -> ClipKeep.entries.firstOrNull { it.name == name } } ?: defaults.clipboardKeep,
            ),
            oneHanded = OneHanded(
                on = s.oneHanded ?: false,
                side = s.oneHandedSide?.let { name -> Side.entries.firstOrNull { it.name == name } } ?: Side.RIGHT,
            ),
        )
    }

    /**
     * The file with every value of the wrong type left out of its sections, so it gives its default instead of refusing the whole file (review, 6 Dec 2026): a section that is null is absent (it stays as it is), one that isn't an object or an array is an empty one, a language without a tag is left out. The file's own fields (format, version, app, date) are kept as they are and checked by decoding.
     */
    private fun usable(root: JsonObject): JsonObject {
        val settings = root["settings"]?.takeIf { it != JsonNull }?.let { section ->
            JsonObject((section as? JsonObject).orEmpty().filter { (key, value) -> SETTING_TYPES[key]?.let { value.isA(it) } ?: true })
        }
        val languages = root["languages"]?.takeIf { it != JsonNull }?.let { section ->
            JsonArray((section as? JsonArray).orEmpty().mapNotNull { entry ->
                val language = entry as? JsonObject ?: return@mapNotNull null
                if (language["tag"]?.isA(Type.STRING) != true) return@mapNotNull null
                JsonObject(language.filter { (key, value) -> LANGUAGE_TYPES[key]?.let { value.isA(it) } ?: true })
            })
        }
        return JsonObject(root - setOf("settings", "languages") + listOfNotNull(settings?.let { "settings" to it }, languages?.let { "languages" to it }))
    }

    private enum class Type { BOOLEAN, LONG, STRING }

    /** JSON's own types: a quoted "true" or "300" isn't a boolean or a number, as decoding sees it. */
    private fun JsonElement.isA(type: Type): Boolean {
        val primitive = this as? JsonPrimitive ?: return false
        return when (type) {
            Type.BOOLEAN -> !primitive.isString && primitive.booleanOrNull != null
            Type.LONG -> !primitive.isString && primitive.longOrNull != null
            Type.STRING -> primitive.isString
        }
    }

    private val SETTING_TYPES = mapOf(
        "autoCapitals" to Type.BOOLEAN,
        "doubleSpacePeriod" to Type.BOOLEAN,
        "autocorrect" to Type.BOOLEAN,
        "showSuggestions" to Type.BOOLEAN,
        "nextWordSuggestions" to Type.BOOLEAN,
        "glideTyping" to Type.BOOLEAN,
        "showGlideTrail" to Type.BOOLEAN,
        "learnNewWords" to Type.BOOLEAN,
        "rememberLanguagePerApp" to Type.BOOLEAN,
        "numberRow" to Type.BOOLEAN,
        "longPressHints" to Type.BOOLEAN,
        "keyPreview" to Type.BOOLEAN,
        "longPressDelay" to Type.LONG,
        "vibration" to Type.STRING,
        "keySound" to Type.BOOLEAN,
        "height" to Type.STRING,
        "keyHeight" to Type.STRING,
        "split" to Type.BOOLEAN,
        "emojiKey" to Type.BOOLEAN,
        "emojiSkinTone" to Type.STRING,
        "clipboardHistory" to Type.BOOLEAN,
        "clipboardKeep" to Type.STRING,
        "oneHanded" to Type.BOOLEAN,
        "oneHandedSide" to Type.STRING,
    )

    private val LANGUAGE_TYPES = mapOf("tag" to Type.STRING, "layout" to Type.STRING, "together" to Type.BOOLEAN)

    private fun JsonObject.string(key: String): String? = try {
        this[key]?.jsonPrimitive?.contentOrNull
    } catch (_: IllegalArgumentException) {
        null
    }
}
