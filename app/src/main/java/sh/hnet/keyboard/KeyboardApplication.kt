package sh.hnet.keyboard

import android.app.Application
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import sh.hnet.keyboard.backup.BackupManager
import sh.hnet.keyboard.dictionary.BundledDictionaries
import sh.hnet.keyboard.learn.LearnedStore
import sh.hnet.keyboard.learn.UserPair
import sh.hnet.keyboard.learn.UserPairs
import sh.hnet.keyboard.learn.UserWord
import sh.hnet.keyboard.learn.UserWords
import sh.hnet.keyboard.layout.LayoutStore

/**
 * The process of both the app and the keyboard (one process: a change made in Settings reaches the keyboard at once). The keyboard runs before the phone's first unlock (SPEC §11), so nothing here may touch credential-encrypted storage while it starts.
 */
class KeyboardApplication : Application() {
    /** Work that outlives a screen; lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, e -> Log.e("Keyboard", "Background work failed: ${e.javaClass.simpleName}") })

    /** Backup and restore of the keyboard's settings (SPEC §16.2). */
    val backup: BackupManager by lazy { BackupManager(this) }

    /** The layout files, read once for the keyboard and the Settings pages alike. */
    val layouts: LayoutStore by lazy { LayoutStore { name -> assets.open("layouts/$name").bufferedReader().use { it.readText() } } }

    /** The bundled dictionaries, mapped once for the process (the keyboard's suggestions, Stage 2). */
    val dictionaries: BundledDictionaries by lazy { BundledDictionaries(assets) }

    /** The user's words, one set for the keyboard and the app's pages; empty until read after the first unlock (the keyboard service reads them). */
    val userWords = UserWords()

    /** The user's pairs of words, for next-word prediction (the same). */
    val userPairs = UserPairs()

    /** Where the user's words and pairs are kept (credential-encrypted storage: only after the first unlock). */
    val userWordsStore by lazy { LearnedStore(this, "learned_words.json", UserWord.serializer()) }
    val userPairsStore by lazy { LearnedStore(this, "learned_pairs.json", UserPair.serializer()) }

    /** The thread that reads and writes the user's words, one for the process: a keyboard service ended and started again never writes alongside the last one (review). */
    val storeThread: ExecutorService = Executors.newSingleThreadExecutor()
}
