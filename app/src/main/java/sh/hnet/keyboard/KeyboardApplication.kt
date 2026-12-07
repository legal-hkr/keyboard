package sh.hnet.keyboard

import android.app.Application
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import sh.hnet.keyboard.backup.BackupManager
import sh.hnet.keyboard.clipboard.Clip
import sh.hnet.keyboard.clipboard.ClipHistory
import sh.hnet.keyboard.dictionary.AddedDictionaries
import sh.hnet.keyboard.dictionary.BundledDictionaries
import sh.hnet.keyboard.emoji.EmojiNames
import sh.hnet.keyboard.emoji.EmojiRecents
import sh.hnet.keyboard.emoji.EmojiSearch
import sh.hnet.keyboard.emoji.EmojiSet
import sh.hnet.keyboard.ime.EnabledSubtypes
import sh.hnet.keyboard.layout.LayoutStore
import sh.hnet.keyboard.learn.LearnedStore
import sh.hnet.keyboard.learn.UserPair
import sh.hnet.keyboard.learn.UserPairs
import sh.hnet.keyboard.learn.UserWord
import sh.hnet.keyboard.learn.UserWords

/**
 * The process of both the app and the keyboard (one process: a change made in Settings reaches the keyboard at once). The keyboard runs before the phone's first unlock (SPEC §11), so nothing here may touch credential-encrypted storage while it starts.
 */
class KeyboardApplication : Application() {
    /** Work that outlives a screen; lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, e -> Log.e("Keyboard", "Background work failed: ${e.javaClass.simpleName}") })

    override fun onCreate() {
        super.onCreate()
        // Android's enabled languages follow the user's list, whichever part of the app changes it (owner, 7 Dec 2026)
        appScope.launch(Dispatchers.Main) {
            Preferences(this@KeyboardApplication).settings.map { settings -> settings.languages.map { it.tag } }.distinctUntilChanged().collect { tags ->
                EnabledSubtypes.sync(this@KeyboardApplication, tags)
            }
        }
    }

    /** Backup and restore of the keyboard's settings (SPEC §16.2). */
    val backup: BackupManager by lazy { BackupManager(this) }

    /** The layout files, read once for the keyboard and the Settings pages alike. */
    val layouts: LayoutStore by lazy { LayoutStore { name -> assets.open("layouts/$name").bufferedReader().use { it.readText() } } }

    /** The bundled dictionaries, mapped once for the process (the keyboard's suggestions, Stage 2). */
    val dictionaries: BundledDictionaries by lazy { BundledDictionaries(assets) }

    /** The dictionaries added from files (SPEC §3.12), for the languages without a bundled one. */
    val addedDictionaries: AddedDictionaries by lazy { AddedDictionaries(this) }

    /** The emoji the phone's font draws (SPEC §12.1: `Paint.hasGlyph`, a few thousand checks), once a process: read it off the main thread. A font updated with the system restarts the process. */
    val emoji: EmojiSet by lazy {
        val paint = Paint()
        val all = runCatching { assets.open(EMOJI_FILE).bufferedReader().use { EmojiSet.parse(it.readText()) } }.getOrElse { EmojiSet(emptyMap()) }
        all.filter { paint.hasGlyph(it) }
    }

    private val emojiNames = HashMap<String, EmojiNames?>()
    private var emojiSearch: Pair<List<String>, EmojiSearch>? = null

    /** The emoji search in [tags]' languages (SPEC §12.3; owner, 7 Dec 2026: the user's list), over the emoji the font draws; kept for the same languages. A language without names (one added from a file) adds none. Off the main thread the first time (a few files of 100 KB). */
    @Synchronized
    fun emojiSearch(tags: List<String>): EmojiSearch {
        emojiSearch?.let { (languages, search) -> if (languages == tags) return search }
        val names = tags.mapNotNull { tag ->
            emojiNames.getOrPut(tag) { runCatching { assets.open("emoji/names_$tag.txt").bufferedReader().use { EmojiNames.parse(it.readText()) } }.getOrNull() }
        }
        return EmojiSearch(emoji, names).also { emojiSearch = tags to it }
    }

    /** The emoji typed last (SPEC §12.1), in credential-encrypted storage: only once the phone is unlocked, on the main thread. */
    val emojiRecents: EmojiRecents by lazy { EmojiRecents.decode(getSharedPreferences(EMOJI_PREFERENCES, MODE_PRIVATE).getString(EMOJI_RECENTS, null)) }

    /** Called when the recent emoji are cleared, for the keyboard to show none. */
    var onRecentEmojiCleared: () -> Unit = {}

    /** Clear recent emoji (owner, 7 Dec 2026, on Emoji's page): none remembered any more (after the first unlock only). */
    fun clearRecentEmoji() {
        emojiRecents.clear()
        getSharedPreferences(EMOJI_PREFERENCES, MODE_PRIVATE).edit().remove(EMOJI_RECENTS).apply()
        onRecentEmojiCleared()
    }

    /** Remembers [emoji] among the recent ones and stores them (after the first unlock only). */
    fun addRecentEmoji(emoji: String) {
        emojiRecents.add(emoji)
        getSharedPreferences(EMOJI_PREFERENCES, MODE_PRIVATE).edit().putString(EMOJI_RECENTS, emojiRecents.encode()).apply()
    }

    /** The user's words, one set for the keyboard and the app's pages; empty until read after the first unlock (the keyboard service reads them). */
    val userWords = UserWords().also { words -> words.onChange = { learnedChanges.value = words.changes } }

    /** The user's pairs of words, for next-word prediction (the same). */
    val userPairs = UserPairs()

    /** Where the user's words and pairs are kept (credential-encrypted storage: only after the first unlock). */
    val userWordsStore by lazy { LearnedStore(this, "learned_words.json", UserWord.serializer()) }
    val userPairsStore by lazy { LearnedStore(this, "learned_pairs.json", UserPair.serializer()) }

    /** The thread that reads and writes the user's words, one for the process: a keyboard service ended and started again never writes alongside the last one (review). */
    val storeThread: ExecutorService = Executors.newSingleThreadExecutor()

    /** The clipboard history (SPEC §13), in credential-encrypted storage as the learned words: none before the first unlock. Shared by the keyboard and the Settings page. */
    val clipHistory = ClipHistory()
    private val clipStore by lazy { LearnedStore(this, "clipboard.json", Clip.serializer()) }

    /** Whether [clipHistory] holds the file's clips: the file is never written before it could be read (it would lose them). */
    @Volatile
    var clipsRead = false
        private set
    private var savedClips = 0L

    /** Reads the history once the phone is unlocked (off the main thread); [done] on the main thread with whether it could be read. */
    fun readClips(done: (Boolean) -> Unit = {}) {
        if (clipsRead) {
            done(true)
            return
        }
        storeThread.execute {
            val clips = clipStore.read()
            mainThread.post {
                if (clips != null && !clipsRead) {
                    clipHistory.restore(clips)
                    savedClips = clipHistory.changes
                    clipsRead = true
                }
                done(clipsRead)
            }
        }
    }

    /** Saves the history where it changed since the last save, once it was read (the store thread). */
    fun saveClips(done: ((Boolean) -> Unit)? = null) {
        if (!clipsRead) {
            done?.invoke(false)
            return
        }
        if (clipHistory.changes == savedClips) {
            done?.invoke(true)
            return
        }
        val changes = clipHistory.changes
        val clips = clipHistory.all()
        storeThread.execute {
            val written = clipStore.write(clips)
            mainThread.post {
                if (written && savedClips < changes) savedClips = changes
                done?.invoke(written)
            }
        }
    }

    private val mainThread = Handler(Looper.getMainLooper())

    /** The learned words and pairs as read: null until read; each part false where its file couldn't be read (then nothing is saved over it, and the next [readLearned] tries that part again; review). Main thread. */
    var learnedRead: Pair<Boolean, Boolean>? = null
        private set

    /** The learned words' [UserWords.changes], for the pages to follow the keyboard's learning (review: the list and the root's count went stale). */
    val learnedChanges = MutableStateFlow(0L)

    private val waiting = ArrayList<(Pair<Boolean, Boolean>) -> Unit>()
    private var savedWords = -1L
    private var savedPairs = -1L

    /**
     * Reads the learned words and pairs (the keyboard after the first unlock, or the Learned words page) off the main thread, each part once for the process once it could be read, then [done] on the main thread with whether each part is there. Only once the phone is unlocked (their files are credential-encrypted).
     */
    fun readLearned(done: (Pair<Boolean, Boolean>) -> Unit) {
        val known = learnedRead
        if (known != null && known.first && known.second) return done(known)
        waiting += done
        if (waiting.size > 1) return
        val readWords = known?.first != true
        val readPairs = known?.second != true
        storeThread.execute {
            val words = if (readWords) userWordsStore.read() else null
            val pairs = if (readPairs) userPairsStore.read() else null
            mainThread.post {
                // From what's known now, not when the read began: Forget all may have set the pairs meanwhile (review: the file's came back over it)
                val current = learnedRead
                if (words != null && current?.first != true) {
                    userWords.replace(words)
                    savedWords = userWords.changes
                }
                if (pairs != null && current?.second != true) {
                    userPairs.replace(pairs)
                    savedPairs = userPairs.changes
                    // Words removed on the page while the pairs couldn't be read: their pairs go now, after the mark of what's saved, so the next save writes it (review)
                    pendingPairRemovals.forEach { (word, language) -> userPairs.removeWord(word, language) }
                    pendingPairRemovals.clear()
                }
                val read = (current?.first == true || words != null) to (current?.second == true || pairs != null)
                learnedRead = read
                waiting.toList().forEach { it(read) }
                waiting.clear()
            }
        }
    }

    private val pendingPairRemovals = ArrayList<Pair<String, String>>()

    /** The pairs of [word] in [language] forgotten (the word removed on the page): now where the pairs were read, else once they are (review: they came back with a later read). Main thread. */
    fun removeWordPairs(word: String, language: String) {
        if (learnedRead?.second == true) userPairs.removeWord(word, language) else pendingPairRemovals += word to language
    }

    /** Every pair forgotten, its file too where it couldn't be read (Forget all learned words: the pairs go with the words, owner 6 Dec 2026; review: an unread file would bring them back). Main thread. */
    fun forgetPairs() {
        userPairs.clear()
        val read = learnedRead ?: return
        if (!read.second) {
            learnedRead = read.first to true
            savedPairs = -1
        }
    }

    /** Saves the learned words and pairs that changed since the last save (each part only where it was read), off the main thread; a failed save is tried again next time. Main thread. */
    fun saveLearned(done: ((Boolean) -> Unit)? = null) {
        val read = learnedRead ?: return done?.invoke(false) ?: Unit
        val writes = ArrayList<() -> Boolean>()
        val words = userWords.changes
        if (read.first && words != savedWords) {
            savedWords = words
            val list = userWords.all()
            writes += {
                userWordsStore.write(list).also { saved ->
                    if (!saved) {
                        Log.e("Keyboard", "Learned words can't be saved")
                        mainThread.post { if (savedWords == words) savedWords = -1 }
                    }
                }
            }
        }
        val pairs = userPairs.changes
        if (read.second && pairs != savedPairs) {
            savedPairs = pairs
            val list = userPairs.all()
            writes += {
                userPairsStore.write(list).also { saved ->
                    if (!saved) {
                        Log.e("Keyboard", "Learned pairs can't be saved")
                        mainThread.post { if (savedPairs == pairs) savedPairs = -1 }
                    }
                }
            }
        }
        if (writes.isEmpty()) return done?.invoke(true) ?: Unit
        storeThread.execute {
            // Each written whatever the other's result; [done] hears whether both were (a data restore says so; review)
            val saved = writes.map { it() }.all { it }
            if (done != null) mainThread.post { done(saved) }
        }
    }

    private companion object {
        const val EMOJI_FILE = "emoji/emoji.txt"
        const val EMOJI_PREFERENCES = "emoji"
        const val EMOJI_RECENTS = "recents"
    }
}
