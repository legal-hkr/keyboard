package sh.hnet.keyboard.learn

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The user's words on the phone only (SPEC §11): a file in the app's credential-encrypted storage, so they can't be read before the first unlock (the keyboard learns nothing then). Written whole and atomically (`AtomicFile`): a write cut short leaves the last good file. Off the main thread; never logged.
 */
class UserWordsStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.filesDir, FILE))

    /** The words as last saved, none where there's no file yet; null when the file is there but can't be read (it is then left as it is, never written over: review). */
    fun read(): List<UserWord>? = try {
        json.decodeFromString(LIST, file.readFully().decodeToString())
    } catch (e: FileNotFoundException) {
        emptyList()
    } catch (e: IOException) {
        Log.e(TAG, "Learned words can't be read: ${e.javaClass.simpleName}")
        null
    } catch (e: SerializationException) {
        Log.e(TAG, "Learned words can't be read: ${e.javaClass.simpleName}")
        null
    } catch (e: IllegalArgumentException) {
        Log.e(TAG, "Learned words can't be read: ${e.javaClass.simpleName}")
        null
    }

    /** Saves [words] in place of the file; false when it can't be written. */
    fun write(words: List<UserWord>): Boolean {
        val stream = try {
            file.startWrite()
        } catch (e: IOException) {
            return false
        }
        return try {
            stream.write(json.encodeToString(LIST, words).toByteArray())
            file.finishWrite(stream)
            true
        } catch (e: IOException) {
            file.failWrite(stream)
            false
        }
    }

    /** Forgets every word (the file gone). */
    fun delete() = file.delete()

    private companion object {
        const val FILE = "learned_words.json"
        const val TAG = "Keyboard"
        val json = Json { ignoreUnknownKeys = true }
        val LIST = ListSerializer(UserWord.serializer())
    }
}
