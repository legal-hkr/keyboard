package sh.hnet.keyboard

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import sh.hnet.keyboard.backup.BackupManager
import sh.hnet.keyboard.dictionary.BundledDictionaries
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
}
