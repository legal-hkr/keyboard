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
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import sh.hnet.keyboard.input.KeyHeight
import sh.hnet.keyboard.input.KeyboardSettings
import sh.hnet.keyboard.input.LONG_PRESS_MAX
import sh.hnet.keyboard.input.LONG_PRESS_MIN
import sh.hnet.keyboard.input.LONG_PRESS_STEP
import sh.hnet.keyboard.input.Vibration
import sh.hnet.keyboard.layout.LanguageChoice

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

    /** The stored values; a file that can't be read gives the defaults rather than stopping the keyboard (review). */
    private val data: Flow<Stored> = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }

    /** One-handed mode (SPEC §10.3): off by default, the right side; it stays on until Full width. */
    val oneHanded: Flow<OneHanded> = data.map { prefs ->
        OneHanded(prefs[oneHandedKey] ?: false, prefs[oneHandedSideKey]?.let { name -> Side.entries.firstOrNull { it.name == name } } ?: Side.RIGHT)
    }

    private val autoCapitalsKey = booleanPreferencesKey("auto_capitals")
    private val doubleSpaceKey = booleanPreferencesKey("double_space_period")
    private val numberRowKey = booleanPreferencesKey("number_row")
    private val hintsKey = booleanPreferencesKey("long_press_hints")
    private val keyPreviewKey = booleanPreferencesKey("key_preview")
    private val longPressKey = longPreferencesKey("long_press_delay")
    private val vibrationKey = stringPreferencesKey("vibration")
    private val soundKey = booleanPreferencesKey("key_sound")
    private val heightKey = stringPreferencesKey("height")
    private val splitKey = booleanPreferencesKey("split")
    private val languagesKey = stringPreferencesKey("languages")

    /** The keys' settings (SPEC §16.2), each with its default until the user changes it. */
    val settings: Flow<KeyboardSettings> = data.map(::read)

    /** Changes the keys' settings at once, from what is stored now. Only a value other than its default is stored, so a later version's new default reaches everyone who didn't choose (review). */
    suspend fun updateSettings(change: (KeyboardSettings) -> KeyboardSettings) = write { prefs ->
        putSettings(prefs, change(read(prefs)))
    }

    private fun putSettings(prefs: MutablePreferences, next: KeyboardSettings) {
        val defaults = KeyboardSettings()
        prefs.keep(autoCapitalsKey, next.autoCapitals, defaults.autoCapitals)
        prefs.keep(doubleSpaceKey, next.doubleSpacePeriod, defaults.doubleSpacePeriod)
        prefs.keep(numberRowKey, next.numberRow, defaults.numberRow)
        prefs.keep(hintsKey, next.hints, defaults.hints)
        prefs.keep(keyPreviewKey, next.keyPreview, defaults.keyPreview)
        prefs.keep(longPressKey, next.longPressMs, defaults.longPressMs)
        prefs.keep(vibrationKey, next.vibration.name, defaults.vibration.name)
        prefs.keep(soundKey, next.sound, defaults.sound)
        prefs.keep(heightKey, next.height.name, defaults.height.name)
        prefs.keep(splitKey, next.split, defaults.split)
        prefs.keep(languagesKey, encodeLanguages(next.languages), encodeLanguages(defaults.languages))
    }

    private fun <T> MutablePreferences.keep(key: Stored.Key<T>, value: T, default: T) {
        if (value == default) remove(key) else set(key, value)
    }

    /** A backup's restore (SPEC §16.2): the keys' settings and one-handed mode replaced at once; false when it can't be written. */
    suspend fun replace(settings: KeyboardSettings, oneHanded: OneHanded): Boolean = write { prefs ->
        prefs.clear()
        putSettings(prefs, settings)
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
            numberRow = prefs[numberRowKey] ?: defaults.numberRow,
            hints = prefs[hintsKey] ?: defaults.hints,
            keyPreview = prefs[keyPreviewKey] ?: defaults.keyPreview,
            // A value from another version is brought into the range, on the step
            longPressMs = prefs[longPressKey]?.let { (it.coerceIn(LONG_PRESS_MIN, LONG_PRESS_MAX) / LONG_PRESS_STEP) * LONG_PRESS_STEP } ?: defaults.longPressMs,
            vibration = prefs[vibrationKey]?.let { name -> Vibration.entries.firstOrNull { it.name == name } } ?: defaults.vibration,
            sound = prefs[soundKey] ?: defaults.sound,
            height = prefs[heightKey]?.let { name -> KeyHeight.entries.firstOrNull { it.name == name } } ?: defaults.height,
            split = prefs[splitKey] ?: defaults.split,
            // A list that can't be read, or an empty one, is the default list
            languages = prefs[languagesKey]?.let(::decodeLanguages) ?: defaults.languages,
        )
    }

    /** The side alone (the Appearance page), so the mode the keyboard set meanwhile stays as it is (review). */
    suspend fun setOneHandedSide(side: Side) = write { it[oneHandedSideKey] = side.name }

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
                context.applicationContext.createDeviceProtectedStorageContext().preferencesDataStoreFile("settings")
            }.also { instance = it }
        }
    }
}

private val json = Json { ignoreUnknownKeys = true }
private val LANGUAGES = ListSerializer(LanguageChoice.serializer())

/** The user's languages as stored: JSON, so a later version can add to a language's choices. */
internal fun encodeLanguages(languages: List<LanguageChoice>): String = json.encodeToString(LANGUAGES, languages)

/** The stored list; null for one that can't be read or is empty (the defaults then). */
internal fun decodeLanguages(text: String): List<LanguageChoice>? = runCatching { json.decodeFromString(LANGUAGES, text) }.getOrNull()?.takeIf { it.isNotEmpty() }
