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
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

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

    suspend fun setOneHanded(value: OneHanded) = write {
        it[oneHandedKey] = value.on
        it[oneHandedSideKey] = value.side.name
    }

    /** A change that can't be written (a full disk) is lost, not a crash. */
    private suspend fun write(change: (MutablePreferences) -> Unit) {
        try {
            store.edit(change)
        } catch (_: IOException) {
        }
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
