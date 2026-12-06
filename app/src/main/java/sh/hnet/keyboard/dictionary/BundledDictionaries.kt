package sh.hnet.keyboard.dictionary

import android.content.res.AssetManager
import android.util.Log
import java.io.FileInputStream
import java.io.IOException
import java.nio.channels.FileChannel

/**
 * The dictionaries shipped in the APK (`assets/dictionaries`, built by `dictionaries/build.py`; SPEC §16.3), each mapped from the APK as it is (stored uncompressed, `noCompress`), never copied, opened on first use and kept for the process. They are in the APK, so they are there before the phone's first unlock (SPEC §11). A file that can't be opened or read gives no dictionary: the keyboard types on without suggestions.
 */
class BundledDictionaries(private val assets: AssetManager) {
    private val opened = HashMap<String, BinaryDictionary?>()

    /** The dictionary in [file] (a language's `dictionary` in `languages.json`); null when it can't be read. */
    @Synchronized
    fun open(file: String): BinaryDictionary? {
        // A file that failed is remembered too: no new attempt (and log line) on every key (review)
        if (file in opened) return opened[file]
        val dictionary = try {
            assets.openFd("$FOLDER/$file").use { descriptor ->
                FileInputStream(descriptor.fileDescriptor).use { stream ->
                    val buffer = stream.channel.map(FileChannel.MapMode.READ_ONLY, descriptor.startOffset, descriptor.length)
                    BinaryDictionary.read(buffer)
                }
            }
        } catch (e: IOException) {
            Log.e(TAG, "Dictionary $file can't be opened: ${e.javaClass.simpleName}")
            null
        } catch (e: DictionaryFormatException) {
            Log.e(TAG, "Dictionary $file can't be read: ${e.message}")
            null
        }
        opened[file] = dictionary
        return dictionary
    }

    private companion object {
        const val FOLDER = "dictionaries"
        const val TAG = "Keyboard"
    }
}
