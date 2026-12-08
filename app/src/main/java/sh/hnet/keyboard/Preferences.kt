package sh.hnet.keyboard

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences as Stored
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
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

/** The side the one-handed keys are pushed to (SPEC §10.3). */
enum class Side { LEFT, RIGHT }

/** One-handed mode: on or off, and its side, remembered while it's off. */
data class OneHanded(val on: Boolean = false, val side: Side = Side.RIGHT)

/**
 * Choices that outlive the process (app-private, not backed up by the system). Kept in device-protected storage, so the keyboard reads them before the phone's first unlock (SPEC §11); one store for the keyboard and the app, which share the process.
 */
class Preferences(context: Context) {
    private val store = store(context)

    private val oneHandedKey = booleanPreferencesKey("one_handed")
    private val oneHandedSideKey = stringPreferencesKey("one_handed_side")
    private val keysOverPhysicalKey = booleanPreferencesKey("keys_over_physical")

    /** The stored values; a file that can't be read gives the defaults rather than stopping the keyboard (review) – only if nothing was read yet, a collector keeps what it has otherwise – and the store is read again a while later, so a collector keeps following later changes (a plain catch would end the flow; review, 6 Dec 2026). */
    private val data: Flow<Stored> = flow {
        var delivered = false
        emitAll(store.data.onEach { delivered = true }.retryWhen { cause, attempt ->
            if (cause !is IOException) return@retryWhen false
            if (!delivered) {
                delivered = true
                emit(emptyPreferences())
            }
            // 1 s, then longer, at most a minute
            delay(minOf(RETRY_MS shl attempt.coerceAtMost(6L).toInt(), RETRY_MAX_MS))
            true
        })
    }

    /** One-handed mode (SPEC §10.3): off by default, the right side; it stays on until Full width. */
    val oneHanded: Flow<OneHanded> = data.map(::readOneHanded)

    private fun readOneHanded(prefs: Stored) =
        OneHanded(prefs[oneHandedKey] ?: false, prefs[oneHandedSideKey]?.let { name -> Side.entries.firstOrNull { it.name == name } } ?: Side.RIGHT)

    private val autoCapitalsKey = booleanPreferencesKey("auto_capitals")
    private val doubleSpaceKey = booleanPreferencesKey("double_space_period")
    private val autocorrectKey = booleanPreferencesKey("autocorrect")
    private val suggestionsKey = booleanPreferencesKey("suggestions")
    private val nextWordKey = booleanPreferencesKey("next_word")
    private val glideKey = booleanPreferencesKey("glide")
    private val glideTrailKey = booleanPreferencesKey("glide_trail")
    private val learnKey = booleanPreferencesKey("learn")
    private val numberRowKey = booleanPreferencesKey("number_row")
    private val hintsKey = booleanPreferencesKey("long_press_hints")
    private val keyPreviewKey = booleanPreferencesKey("key_preview")
    private val longPressKey = longPreferencesKey("long_press_delay")
    private val vibrationKey = stringPreferencesKey("vibration")
    private val soundKey = booleanPreferencesKey("key_sound")
    private val heightKey = stringPreferencesKey("key_height")

    /** v0.1.0's height, its names meaning other heights ([KeyHeight.legacy]); removed at the next write of the settings. */
    private val legacyHeightKey = stringPreferencesKey("height")
    private val splitKey = booleanPreferencesKey("split")
    private val languagesKey = stringPreferencesKey("languages")
    private val rememberPerAppKey = booleanPreferencesKey("remember_language_per_app")
    private val emojiKeyKey = booleanPreferencesKey("emoji_key")
    private val emojiToneKey = stringPreferencesKey("emoji_tone")
    private val clipboardHistoryKey = booleanPreferencesKey("clipboard_history")
    private val clipboardKeepKey = stringPreferencesKey("clipboard_keep")

    /** Emoji offered on the stored list once (owner, 7 Dec 2026: v0.1.0's users get it too; removed by the user, it stays removed): set at every write of the settings. */
    private val emojiOfferedKey = booleanPreferencesKey("emoji_offered")
    private val appLanguagesKey = stringPreferencesKey("app_languages")

    /** The keys' settings (SPEC §16.2), each with its default until the user changes it. */
    val settings: Flow<KeyboardSettings> = data.map(::read)

    /** Changes the keys' settings at once, from what is stored now. Only a value other than its default is stored, so a later version's new default reaches everyone who didn't choose (review). */
    suspend fun updateSettings(change: (KeyboardSettings) -> KeyboardSettings) = write { prefs ->
        val next = change(read(prefs))
        putSettings(prefs, next)
        // Switched off, what was remembered is forgotten (owner, 6 Dec 2026)
        if (!next.rememberPerApp) prefs.remove(appLanguagesKey)
    }

    private fun putSettings(prefs: MutablePreferences, next: KeyboardSettings) {
        val defaults = KeyboardSettings()
        prefs.keep(autoCapitalsKey, next.autoCapitals, defaults.autoCapitals)
        prefs.keep(doubleSpaceKey, next.doubleSpacePeriod, defaults.doubleSpacePeriod)
        prefs.keep(autocorrectKey, next.autocorrect, defaults.autocorrect)
        prefs.keep(suggestionsKey, next.suggestions, defaults.suggestions)
        prefs.keep(nextWordKey, next.nextWord, defaults.nextWord)
        prefs.keep(glideKey, next.glide, defaults.glide)
        prefs.keep(glideTrailKey, next.glideTrail, defaults.glideTrail)
        prefs.keep(learnKey, next.learn, defaults.learn)
        prefs.keep(numberRowKey, next.numberRow, defaults.numberRow)
        prefs.keep(hintsKey, next.hints, defaults.hints)
        prefs.keep(keyPreviewKey, next.keyPreview, defaults.keyPreview)
        prefs.keep(longPressKey, next.longPressMs, defaults.longPressMs)
        prefs.keep(vibrationKey, next.vibration.name, defaults.vibration.name)
        prefs.keep(soundKey, next.sound, defaults.sound)
        prefs.keep(heightKey, next.height.name, defaults.height.name)
        prefs.remove(legacyHeightKey)
        prefs.keep(splitKey, next.split, defaults.split)
        prefs.keep(languagesKey, encodeLanguages(next.languages), encodeLanguages(defaults.languages))
        prefs.keep(rememberPerAppKey, next.rememberPerApp, defaults.rememberPerApp)
        prefs.keep(emojiKeyKey, next.emojiKey, defaults.emojiKey)
        prefs.keep(emojiToneKey, next.emojiTone.name, defaults.emojiTone.name)
        prefs.keep(clipboardHistoryKey, next.clipboardHistory, defaults.clipboardHistory)
        prefs.keep(clipboardKeepKey, next.clipboardKeep.name, defaults.clipboardKeep.name)
        prefs[emojiOfferedKey] = true
    }

    private fun <T> MutablePreferences.keep(key: Stored.Key<T>, value: T, default: T) {
        if (value == default) remove(key) else set(key, value)
    }

    /**
     * A backup's restore (SPEC §16.2): the keys' settings and one-handed mode replaced at once by [change] of what is stored, in the same write, so a change the keyboard makes meanwhile (one-handed mode) isn't undone by an older copy (review, 6 Dec 2026); false when it can't be written.
     */
    suspend fun replace(change: (KeyboardSettings, OneHanded) -> Pair<KeyboardSettings, OneHanded>): Boolean = write { prefs ->
        val (settings, oneHanded) = change(read(prefs), readOneHanded(prefs))
        // Not in a backup: stays as it is (review)
        val keysOverPhysical = prefs[keysOverPhysicalKey]
        val appLanguages = prefs[appLanguagesKey]
        prefs.clear()
        keysOverPhysical?.let { prefs[keysOverPhysicalKey] = it }
        putSettings(prefs, settings)
        // The languages remembered for the apps are this phone's, not a setting: kept, unless the restored setting is off
        if (settings.rememberPerApp) appLanguages?.let { prefs[appLanguagesKey] = it }
        prefs[oneHandedKey] = oneHanded.on
        prefs[oneHandedSideKey] = oneHanded.side.name
    }

    /** Reset: every keyboard setting back to its default, one-handed mode off on the right. */
    suspend fun reset(): Boolean = write { it.clear() }

    private fun read(prefs: Stored): KeyboardSettings {
        val defaults = KeyboardSettings()
        return defaults.copy(
            autoCapitals = prefs[autoCapitalsKey] ?: defaults.autoCapitals,
            doubleSpacePeriod = prefs[doubleSpaceKey] ?: defaults.doubleSpacePeriod,
            autocorrect = prefs[autocorrectKey] ?: defaults.autocorrect,
            suggestions = prefs[suggestionsKey] ?: defaults.suggestions,
            nextWord = prefs[nextWordKey] ?: defaults.nextWord,
            glide = prefs[glideKey] ?: defaults.glide,
            glideTrail = prefs[glideTrailKey] ?: defaults.glideTrail,
            learn = prefs[learnKey] ?: defaults.learn,
            numberRow = prefs[numberRowKey] ?: defaults.numberRow,
            hints = prefs[hintsKey] ?: defaults.hints,
            keyPreview = prefs[keyPreviewKey] ?: defaults.keyPreview,
            // A value from another version is brought into the range, on the step
            longPressMs = prefs[longPressKey]?.let { (it.coerceIn(LONG_PRESS_MIN, LONG_PRESS_MAX) / LONG_PRESS_STEP) * LONG_PRESS_STEP } ?: defaults.longPressMs,
            vibration = prefs[vibrationKey]?.let { name -> Vibration.entries.firstOrNull { it.name == name } } ?: defaults.vibration,
            sound = prefs[soundKey] ?: defaults.sound,
            height = prefs[heightKey]?.let { name -> KeyHeight.entries.firstOrNull { it.name == name } } ?: prefs[legacyHeightKey]?.let(KeyHeight::legacy) ?: defaults.height,
            split = prefs[splitKey] ?: defaults.split,
            // A list that can't be read, or an empty one, is the default list
            languages = prefs[languagesKey]?.let(::decodeLanguages)?.let { if (prefs[emojiOfferedKey] == true) it else LayoutStore.withEmoji(it) } ?: defaults.languages,
            rememberPerApp = prefs[rememberPerAppKey] ?: defaults.rememberPerApp,
            emojiKey = prefs[emojiKeyKey] ?: defaults.emojiKey,
            emojiTone = prefs[emojiToneKey]?.let { name -> SkinTone.entries.firstOrNull { it.name == name } } ?: defaults.emojiTone,
            clipboardHistory = prefs[clipboardHistoryKey] ?: defaults.clipboardHistory,
            clipboardKeep = prefs[clipboardKeepKey]?.let { name -> ClipKeep.entries.firstOrNull { it.name == name } } ?: defaults.clipboardKeep,
        )
    }

    /** The side alone (the Appearance page), so the mode the keyboard set meanwhile stays as it is (review). */
    suspend fun setOneHandedSide(side: Side) = write { it[oneHandedSideKey] = side.name }

    /** The keys shown over a physical keyboard (Alt+K or the strip's tool), kept across a switch to another keyboard and back (owner, 6 Dec 2026); not a setting, not in a backup. */
    val keysOverPhysical: Flow<Boolean> = data.map { it[keysOverPhysicalKey] ?: false }

    suspend fun setKeysOverPhysical(value: Boolean) = write { it[keysOverPhysicalKey] = value }

    /** The language last chosen in each app, by package (SPEC §3.11): on the phone only, not in a backup; Reset clears it. */
    val appLanguages: Flow<Map<String, String>> = data.map { prefs -> prefs[appLanguagesKey]?.let(::decodeAppLanguages).orEmpty() }

    /** [tag] chosen in [packageName]: the most recent last, at most [MAX_APP_LANGUAGES] apps (the eldest go). Only while the setting is on. */
    suspend fun setAppLanguage(packageName: String, tag: String) = write { prefs ->
        if (prefs[rememberPerAppKey] == false) return@write
        val map = LinkedHashMap(prefs[appLanguagesKey]?.let(::decodeAppLanguages).orEmpty())
        map.remove(packageName)
        map[packageName] = tag
        while (map.size > MAX_APP_LANGUAGES) map.remove(map.keys.first())
        prefs[appLanguagesKey] = json.encodeToString(APP_LANGUAGES, map)
    }

    suspend fun setOneHanded(value: OneHanded) = write {
        it[oneHandedKey] = value.on
        it[oneHandedSideKey] = value.side.name
    }

    /** A change that can't be written (a full disk) is lost, not a crash; false then, so the caller doesn't report it done (review). */
    private suspend fun write(change: (MutablePreferences) -> Unit): Boolean = try {
        store.edit(change)
        true
    } catch (_: IOException) {
        false
    }

    private companion object {
        @Volatile
        private var instance: DataStore<Stored>? = null

        /** One DataStore per file and process. */
        fun store(context: Context): DataStore<Stored> = instance ?: synchronized(this) {
            instance ?: PreferenceDataStoreFactory.create(
                // A damaged file starts over with the defaults
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            ) {
                // The device-protected context's own files directory. Not preferencesDataStoreFile(): it takes the context's applicationContext.filesDir, which is credential-encrypted storage whatever context it is called on, so the keyboard read an empty store before the first unlock and kept it afterwards (review, 6 Dec 2026).
                File(context.applicationContext.createDeviceProtectedStorageContext().filesDir, "datastore/settings.preferences_pb")
            }.also { instance = it }
        }

        /** How long a store that couldn't be read waits before it is read again, doubled each time up to [RETRY_MAX_MS]. */
        const val RETRY_MS = 1_000L
        const val RETRY_MAX_MS = 60_000L
    }
}

private val json = Json { ignoreUnknownKeys = true }
private val LANGUAGES = ListSerializer(LanguageChoice.serializer())

/** The user's languages as stored: JSON, so a later version can add to a language's choices. */
internal fun encodeLanguages(languages: List<LanguageChoice>): String = json.encodeToString(LANGUAGES, languages)

private val APP_LANGUAGES = MapSerializer(String.serializer(), String.serializer())

private fun decodeAppLanguages(text: String): Map<String, String>? = runCatching { json.decodeFromString(APP_LANGUAGES, text) }.getOrNull()

/** Apps whose language is remembered: far more than anyone types in. */
private const val MAX_APP_LANGUAGES = 500

/** The stored list; null for one that can't be read or is empty (the defaults then). */
internal fun decodeLanguages(text: String): List<LanguageChoice>? = runCatching { json.decodeFromString(LANGUAGES, text) }.getOrNull()?.takeIf { it.isNotEmpty() }
