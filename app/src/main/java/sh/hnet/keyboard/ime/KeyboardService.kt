package sh.hnet.keyboard.ime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.os.UserManager
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import sh.hnet.keyboard.MainActivity
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.input.Field
import sh.hnet.keyboard.layout.LayoutStore
import sh.hnet.keyboard.ui.ime.KeyboardWindow
import sh.hnet.keyboard.ui.ime.PREVIEW_ZONE
import sh.hnet.keyboard.ui.theme.KeyboardTheme

/**
 * The keyboard (SPEC §1.1): an input method drawn with Compose. It owns the lifecycle and saved state Compose needs (an input method is a service, not an activity) and tells Android which part of its window is the keyboard: the transparent preview zone above the strip (SPEC §2.1) is neither content nor touchable, so the app below doesn't move for it and touches there reach the app. Runs before the phone's first unlock (`directBootAware`, SPEC §11).
 */
class KeyboardService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private var inputView: View? = null

    private val feedback = object : Feedback {
        override fun keyDown() = haptic(HapticFeedbackConstants.KEYBOARD_TAP)

        override fun longPress() = haptic(HapticFeedbackConstants.LONG_PRESS)

        override fun tick() = haptic(HapticFeedbackConstants.CLOCK_TICK)
    }

    private lateinit var controller: KeyboardController

    /** The keys show; false while a physical keyboard is in use and Android doesn't ask for them (the strip stays, SPEC §18). */
    private val keysShown = mutableStateOf(true)

    /** Before the first unlock the app's pages can't open and nothing typed may be kept (SPEC §11); read at the start and followed to the unlock (review: it started as unlocked and changed only with the next field). */
    private val unlocked = mutableStateOf(true)

    private var watchingUnlock = false

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            unlocked.value = true
            controller.locked = false
            stopWatchingUnlock()
        }
    }

    private fun stopWatchingUnlock() {
        if (!watchingUnlock) return
        watchingUnlock = false
        unregisterReceiver(unlockReceiver)
    }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        unlocked.value = getSystemService(UserManager::class.java).isUserUnlocked
        val store = LayoutStore { name -> assets.open("layouts/$name").bufferedReader().use { it.readText() } }
        // The phone's language, not the app's own (Settings › Language changes only the app's pages)
        val language = Resources.getSystem().configuration.locales[0].language
        controller = KeyboardController(Editor(this), feedback, store, store.keyboardFor(language), SystemClock::uptimeMillis)
        controller.locked = !unlocked.value
        // One-handed mode as kept, and kept again when the user changes it (SPEC §10.3)
        val preferences = Preferences(this)
        // The first value before the first frame (a tiny file), so the keys don't jump from full width (review)
        controller.restore(runBlocking { preferences.oneHanded.first() })
        lifecycleScope.launch { preferences.oneHanded.collect(controller::restore) }
        controller.onOneHanded = { value -> lifecycleScope.launch { preferences.setOneHanded(value) } }
        if (!unlocked.value) {
            ContextCompat.registerReceiver(this, unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
            watchingUnlock = true
        }
        // The keyboard's ground continues under the system's navigation area (SPEC §2.1); Compose pads by its inset
        window.window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
    }

    /** Compose runs only while the keyboard shows (review: it stayed resumed while hidden). */
    override fun onWindowShown() {
        super.onWindowShown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        controller.finish()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    }

    override fun onCreateInputView(): View {
        window.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@KeyboardService)
            setViewTreeSavedStateRegistryOwner(this@KeyboardService)
            setContent {
                KeyboardTheme {
                    KeyboardWindow(controller, unlocked = unlocked.value, keysShown = keysShown.value, onOpenSettings = ::openSettings)
                }
            }
        }
        inputView = view
        return view
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        controller.start(Field.of(info.inputType, info.imeOptions), info.initialSelStart, info.initialSelEnd, restarting)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        controller.finish()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        controller.selectionChanged(newSelStart, newSelEnd)
    }

    /** The window always shows, for the strip; Android's own answer (no physical keyboard, or its setting to show the on-screen one anyway) decides the keys (SPEC §18). */
    override fun onEvaluateInputViewShown(): Boolean {
        keysShown.value = super.onEvaluateInputViewShown()
        return true
    }

    private fun haptic(constant: Int) {
        inputView?.performHapticFeedback(constant)
    }

    /** Never the old full-screen editing mode in landscape: the keyboard sits under the app as in portrait (SPEC §10.1). */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val view = inputView ?: return
        if (view.height == 0) return
        val location = IntArray(2)
        view.getLocationInWindow(location)
        val top = location[1] + (PREVIEW_ZONE.value * resources.displayMetrics.density).roundToInt()
        outInsets.contentTopInsets = top
        outInsets.visibleTopInsets = top
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(0, top, view.width, location[1] + view.height)
    }

    /** The strip's Settings tool (SPEC §2.3): the app's Settings root, as a task of its own (review: the app's old page came back instead). */
    private fun openSettings() {
        requestHideSelf(0)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    override fun onDestroy() {
        stopWatchingUnlock()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        inputView = null
        super.onDestroy()
    }
}
