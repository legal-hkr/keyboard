package sh.hnet.keyboard.learn

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * What the keyboard learned, on the phone only (SPEC §11): a file in the app's credential-encrypted storage ([name]: the words, the pairs), so it can't be read before the first unlock (the keyboard learns nothing then). Written whole and atomically (`AtomicFile`): a write cut short leaves the last good file. Off the main thread; never logged.
 */
class LearnedStore<T>(context: Context, private val name: String, serializer: KSerializer<T>) {
    private val file = AtomicFile(File(context.applicationContext.filesDir, name))
    private val list = ListSerializer(serializer)

    /** The items as last saved, none where there's no file yet; null when the file is there but can't be read (it is then left as it is, never written over: review). */
    fun read(): List<T>? = try {
        json.decodeFromString(list, file.readFully().decodeToString())
    } catch (e: FileNotFoundException) {
        emptyList()
    } catch (e: IOException) {
        Log.e(TAG, "$name can't be read: ${e.javaClass.simpleName}")
        null
    } catch (e: SerializationException) {
        Log.e(TAG, "$name can't be read: ${e.javaClass.simpleName}")
        null
    } catch (e: IllegalArgumentException) {
        Log.e(TAG, "$name can't be read: ${e.javaClass.simpleName}")
        null
    }

    /** Saves [items] in place of the file; false when it can't be written. */
    fun write(items: List<T>): Boolean {
        val stream = try {
            file.startWrite()
        } catch (e: IOException) {
            return false
        }
        return try {
            val bytes = json.encodeToString(list, items).toByteArray()
            stream.write(bytes)
            file.finishWrite(stream)
            // AtomicFile logs a failed sync or rename rather than throwing: the file read back as written, or it's tried again (review: the length alone matched an old file)
            file.baseFile.readBytes().contentEquals(bytes)
        } catch (e: IOException) {
            file.failWrite(stream)
            false
        }
    }

    /** Forgets everything in it (the file gone). */
    fun delete() = file.delete()

    private companion object {
        const val TAG = "Keyboard"
        val json = Json { ignoreUnknownKeys = true }
    }
}
