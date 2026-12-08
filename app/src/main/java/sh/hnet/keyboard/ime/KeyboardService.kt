package sh.hnet.keyboard.ime

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import android.util.Size
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.ImageView
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toArgb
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import sh.hnet.keyboard.KeyboardApplication
import sh.hnet.keyboard.MainActivity
import sh.hnet.keyboard.Preferences
import sh.hnet.keyboard.R
import sh.hnet.keyboard.dictionary.BinaryDictionary
import sh.hnet.keyboard.glide.GlideKeys
import sh.hnet.keyboard.input.Field
import sh.hnet.keyboard.input.Privacy
import sh.hnet.keyboard.input.Vibration
import sh.hnet.keyboard.layout.KeyKind
import sh.hnet.keyboard.layout.Keyboard
import sh.hnet.keyboard.layout.LayoutStore
import sh.hnet.keyboard.suggest.Proximity
import sh.hnet.keyboard.suggest.Source
import sh.hnet.keyboard.suggest.Suggester
import sh.hnet.keyboard.suggest.Suggestions
import sh.hnet.keyboard.ui.ime.AutofillChip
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
        override fun keyDown() = vibrate(HapticFeedbackConstants.KEYBOARD_TAP, light = keyLight, strong = keyStrong)

        // Light stays light on a long press too (owner, 6 Dec 2026): the low tick of its keys
        override fun longPress() = vibrate(HapticFeedbackConstants.LONG_PRESS, light = keyLight, strong = tick)

        override fun tick() = vibrate(HapticFeedbackConstants.CLOCK_TICK, light = lowTick, strong = lowTick)

        override fun keyUp(kind: KeyKind) {
            if (!controller.settings.sound) return
            val effect = when (kind) {
                KeyKind.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KeyKind.DELETE -> AudioManager.FX_KEYPRESS_DELETE
                KeyKind.ACTION -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            // At the system's volume for sound effects; the user turned the keyboard's sound on, whatever Android's touch sounds say
            getSystemService(AudioManager::class.java).playSoundEffect(effect, -1f)
        }
    }

    private val vibrator by lazy { getSystemService(VibratorManager::class.java).defaultVibrator }
    private val touch by lazy { VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH) }

    // The keyboard's own clicks (SPEC §16.2): Light a low tick, Strong a click; a long press a low tick under Light and a tick under Strong, the trackpad a low tick under both. Predefined effects where the vibrator has no primitives.
    private val keyLight by lazy { click(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, VibrationEffect.EFFECT_TICK) }
    private val keyStrong by lazy { click(VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.EFFECT_CLICK) }
    private val tick by lazy { click(VibrationEffect.Composition.PRIMITIVE_TICK, VibrationEffect.EFFECT_TICK) }
    private val lowTick by lazy { click(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, VibrationEffect.EFFECT_TICK) }

    private fun click(primitive: Int, fallback: Int): VibrationEffect =
        if (vibrator.areAllPrimitivesSupported(primitive)) VibrationEffect.startComposition().addPrimitive(primitive).compose() else VibrationEffect.createPredefined(fallback)

    /** Vibration on key press as set (SPEC §16.2): none, Android's own keyboard vibration (the view's haptics follow its setting), or the keyboard's light or strong click. */
    private fun vibrate(system: Int, light: VibrationEffect, strong: VibrationEffect) {
        when (controller.settings.vibration) {
            Vibration.OFF -> Unit
            Vibration.SYSTEM -> inputView?.performHapticFeedback(system)
            Vibration.LIGHT -> vibrator.vibrate(light, touch)
            Vibration.STRONG -> vibrator.vibrate(strong, touch)
        }
    }

    private lateinit var controller: KeyboardController

    /** The keys show; false while a physical keyboard is in use and Android doesn't ask for them (the strip stays, SPEC §18), unless the user asked for them. */
    private val keysShown = mutableStateOf(true)

    /** A physical keyboard is in use and Android would hide the keys: the strip offers the keys' tool. */
    private val physical = mutableStateOf(false)

    /** The keys asked for over a physical keyboard (Alt+K or the strip's tool, owner 6 Dec 2026): stored, so a switch to another keyboard and back keeps them; they hide when the physical keyboard is typed on. */
    private val keysWanted = mutableStateOf(false)

    private lateinit var preferences: Preferences

    /** Before the first unlock the app's pages can't open and nothing typed may be kept (SPEC §11); read at the start and followed to the unlock (review: it started as unlocked and changed only with the next field). */
    private val unlocked = mutableStateOf(true)

    private var watchingUnlock = false

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            unlocked.value = true
            controller.locked = false
            stopWatchingUnlock()
            readUserWords()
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
        preferences = Preferences(this)
        val settings = runBlocking { preferences.settings.first() }
        // The keyboard Android has as current (it remembers it across restarts) where the user's list has it, else the phone's language: a fallback switch here would make Android's answer look like an earlier switch's and drop it (review)
        val current = getSystemService(InputMethodManager::class.java).currentInputMethodSubtype?.let(::tagOf)?.takeIf { tag -> tag != LayoutStore.EMOJI && settings.languages.any { it.tag == tag } }
        controller = KeyboardController(Editor(this), feedback, store, store.keyboardFor(current ?: phoneLanguage()), SystemClock::uptimeMillis)
        controller.locked = !unlocked.value
        keysWanted.value = runBlocking { preferences.keysOverPhysical.first() }
        // The settings and one-handed mode before the first frame (a tiny file: the number row changes the height, one-handed the width), then every change from the app's pages
        controller.update(settings)
        controller.restore(runBlocking { preferences.oneHanded.first() })
        // The user's languages, then the one Android has as current (it remembers it across restarts); the user's switches go back to Android as its subtype
        // Android hears of a switch from the first list on: the phone's language may not be on it (review)
        controller.onKeyboard = { keyboard -> subtypeOf(keyboard.tag)?.let { switchInputMethod(methodId, it) } }
        controller.onClipsChanged = { app.saveClips() }
        controller.onVoiceInput = { voiceMethod()?.let { (id, subtype) -> switchInputMethod(id, subtype) } }
        controller.onClipboardOn = { app.appScope.launch(Dispatchers.Main) { preferences.updateSettings { it.copy(clipboardHistory = true) } } }
        // Every copy reaches the history, the keyboard shown or not (Android lets the current input method read the clipboard)
        clipboard.addPrimaryClipChangedListener(clipListener)
        controller.onEmojiTone = { tone -> app.appScope.launch(Dispatchers.Main) { preferences.updateSettings { it.copy(emojiTone = tone) } } }
        controller.onEmojiKeyboard = { subtypeOf(LayoutStore.EMOJI)?.let { switchInputMethod(methodId, it) } }
        updateKeyboards()
        getSystemService(InputMethodManager::class.java).currentInputMethodSubtype?.let { controller.selectLanguage(tagOf(it), chosenByUser = false) }
        controller.onOneHanded = { value -> lifecycleScope.launch { preferences.setOneHanded(value) } }
        appLanguages = runBlocking { preferences.appLanguages.first() }
        controller.onLanguageChosen = { tag ->
            val app = currentInputEditorInfo?.packageName
            if (app != null && controller.settings.rememberPerApp) (application as KeyboardApplication).appScope.launch(Dispatchers.Main) { preferences.setAppLanguage(app, tag) }
        }
        controller.suggesterFor = ::suggesterFor
        // The emoji the font draws, checked off the main thread once a process (SPEC §12.1); the panel waits for them
        // On a thread of its own: on the suggestions' one, the first suggestions waited for it (review)
        app.appScope.launch(Dispatchers.Default) {
            val emoji = app.emoji
            withContext(Dispatchers.Main) { controller.emoji = emoji }
            // The search's names read too, for the first search not to wait for them
            app.emojiSearch(searchLanguages())
        }
        controller.searchEmoji = { query -> app.emojiSearch(searchLanguages()).search(query) }
        app.onRecentEmojiCleared = { controller.emojiRecents = emptyList() }
        controller.onEmoji = { emoji ->
            if (unlocked.value) {
                app.addRecentEmoji(emoji)
                controller.emojiRecents = app.emojiRecents.all
            }
        }
        // A glide's decoding on the suggestions' thread, never dropped for a newer request (the word must go in)
        controller.scheduleGlide = { compute, deliver ->
            // A guess still waiting is for a path that's done: skipped (review: the word waited behind it)
            guesses.incrementAndGet()
            suggestThread.execute {
                val words = try {
                    compute()
                } catch (e: RuntimeException) {
                    Log.e(TAG, "Glide failed: ${e.javaClass.simpleName}")
                    emptyList()
                }
                mainThread.post { deliver(words) }
            }
        }
        // A glide's live guess on the same thread with a count of its own: a newer guess overtakes it, never the typing's suggestions (review)
        controller.scheduleGuess = { compute, deliver ->
            val guess = guesses.incrementAndGet()
            suggestThread.execute {
                // Skipped (a newer guess, or a glide's decoding, came): said so, so the next guess may be asked (review: the pill stood still 150 ms)
                if (guess != guesses.get()) {
                    mainThread.post { deliver(null) }
                    return@execute
                }
                val result = try {
                    compute()
                } catch (e: RuntimeException) {
                    Log.e(TAG, "Glide guess failed: ${e.javaClass.simpleName}")
                    null
                }
                mainThread.post { deliver(result) }
            }
        }
        // Suggestions off the main thread, one request at a time; one overtaken by a newer one isn't computed (SPEC §6.2)
        controller.schedule = { compute, deliver ->
            val request = requests.incrementAndGet()
            suggestThread.execute {
                if (request != requests.get()) return@execute
                val result = try {
                    compute()
                } catch (e: RuntimeException) {
                    Log.e(TAG, "Suggestions failed: ${e.javaClass.simpleName}")
                    Suggestions.NONE
                }
                mainThread.post { deliver(result) }
            }
        }
        lifecycleScope.launch {
            preferences.settings.collect {
                // Here too, at every new list: the app's attempt may have come before the keyboard was enabled in Android, and a first value read in a failure is the defaults (review)
                val tags = it.languages.map { choice -> choice.tag }
                if (tags != syncedTags) {
                    syncedTags = tags
                    EnabledSubtypes.sync(this@KeyboardService, tags)
                    // The emoji search's names for a new list read off the main thread (review: the first letter waited for them)
                    val languages = tags.filter { tag -> tag != LayoutStore.EMOJI }
                    app.appScope.launch(Dispatchers.Default) { app.emojiSearch(languages) }
                }
                controller.update(it)
                // The list of languages may have changed (SPEC §3.11)
                updateKeyboards()
            }
        }
        lifecycleScope.launch { preferences.oneHanded.collect(controller::restore) }
        lifecycleScope.launch { preferences.appLanguages.collect { appLanguages = it } }
        // The stored wish followed too: Reset in the app clears it (review)
        lifecycleScope.launch {
            preferences.keysOverPhysical.collect { wanted ->
                if (wanted == keysWanted.value) return@collect
                if (!wanted) controller.finish()
                keysWanted.value = wanted
                if (physical.value) keysShown.value = wanted
            }
        }
        if (!unlocked.value) {
            ContextCompat.registerReceiver(this, unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
            watchingUnlock = true
            // Unlocked between the first look and the registration: its broadcast is already gone (review, 6 Dec 2026)
            if (getSystemService(UserManager::class.java).isUserUnlocked) {
                unlocked.value = true
                controller.locked = false
                stopWatchingUnlock()
            }
        }
        if (unlocked.value) readUserWords()
        // The keyboard's ground continues under the system's navigation area (SPEC §2.1); Compose pads by its inset
        window.window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        followTheme()
    }

    /** The navigation area's buttons (hide, switch keyboard) dark on the light ground, light on the dark one, as Gboard's (owner, 6 Dec 2026: they were white on the light ground); again on every field, as the phone's theme may have changed meanwhile. */
    private fun followTheme() {
        val window = window.window ?: return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = !night
    }

    /** Compose runs only while the keyboard shows (review: it stayed resumed while hidden). */
    override fun onWindowShown() {
        super.onWindowShown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        saveUserWords()
        expireClips()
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
                    KeyboardWindow(
                        controller,
                        unlocked = unlocked.value,
                        keysShown = keysShown.value,
                        keysWanted = keysWanted.value.takeIf { physical.value },
                        autofill = autofillViews.value,
                        onKeys = ::toggleKeys,
                        onOpenSettings = ::openSettings,
                    )
                }
            }
        }
        inputView = view
        return view
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        followTheme()
        // A part the app has read since (the pairs, read later by the Learned words page): taken up without reading again; a file that can't be read is tried again only at the unlock and on the page (review: every field read and parsed it)
        app.learnedRead?.let { (words, pairs) ->
            if (pairs && controller.userPairs == null) controller.userPairs = app.userPairs
            if (words && controller.userWords == null) controller.userWords = app.userWords
        }
        // The phone's language is read live: the pairing follows it (SPEC §3.11)
        updateKeyboards()
        // A field of another app than the last: its remembered language (SPEC §3.11); within one app the language stays as the user left it
        val app = info.packageName
        if (!restarting && app != lastApp) {
            lastApp = app
            if (controller.settings.rememberPerApp) app?.let { appLanguages[it] }?.let(controller::chooseLanguage)
        }
        // The keyboard's glide lexicons built ahead on the suggestions' thread (SPEC §8: the first glide shouldn't wait), only where gliding is on and the field composes words (review)
        if (controller.settings.glide && Field.of(info.inputType, info.imeOptions).let { it.text && !it.raw && !it.password }) controller.suggesterFor(controller.keyboard)?.let { suggester ->
            suggestThread.execute {
                // Guarded as the glides are: a failure here would end the suggestions' thread (review)
                try {
                    suggester.prepareGlide()
                } catch (e: RuntimeException) {
                    Log.e(TAG, "Glide lexicons failed: ${e.javaClass.simpleName}")
                }
            }
        }
        // A voice input method to hand over to (SPEC §15): its tool shows only then
        controller.voiceInput = voiceMethod() != null
        // The fresh copy's minute and the recent clips' time, checked as a field starts (review: after a sleep they outlived them)
        controller.expireFreshCopy()
        expireClips()
        // The history read since by the Settings page or a backup: taken up (review: the panel said it can't be read)
        if (controller.clipHistory == null && this.app.clipsRead) {
            controller.clipsUnreadable = false
            controller.clipHistory = this.app.clipHistory
        }
        controller.start(Field.of(info.inputType, info.imeOptions), info.initialSelStart, info.initialSelEnd, restarting)
        // Android to the keyboard's language, unless a restart kept the emoji panel (review: a restart with another Field closed it and left Android on Emoji)
        if (!controller.androidOnEmoji) tellAndroid()
    }

    /** The list Android's enabled languages were last set to by this keyboard. */
    private var syncedTags: List<String>? = null

    /** The language remembered for each app, as stored. */
    private var appLanguages: Map<String, String> = emptyMap()

    /** The app of the last field started: its language is applied only when the app changes. */
    private var lastApp: String? = null

    /** Android's current subtype brought to the keyboard's language where they differ: a switch made before the service was attached (onCreate) never reached it (review, 6 Dec 2026). */
    private fun tellAndroid() {
        // A field starts with letters: Android's Emoji goes back to the language too
        val current = getSystemService(InputMethodManager::class.java).currentInputMethodSubtype
        if (current != null && tagOf(current) == controller.keyboard.tag) return
        subtypeOf(controller.keyboard.tag)?.let { switchInputMethod(methodId, it) }
    }

    /** The password manager's chips for the current field (SPEC §6.8), drawn by the manager; empty when it offers nothing. */
    private val autofillViews = mutableStateOf<List<AutofillChip>>(emptyList())

    /** Counts the responses: a slow one's chips never replace a later one's (or arrive after its field ended). */
    private var autofillResponse = 0

    /**
     * Asks Android for the password manager's offers in the strip (SPEC §6.8): up to 6, each 48 to 280 dp wide and 32 to 36 tall, styled as the keyboard's surfaces (`androidx.autofill`'s style: the chip on `surfaceContainerHigh` with corner 8, the title `onSurface` 14 sp, the subtitle `onSurfaceVariant` 12 sp, icons 18 dp). The colors are the theme's when the field starts. Nothing where the manager's UI isn't the version this style is for.
     */
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (UiVersions.INLINE_UI_VERSION_1 !in UiVersions.getVersions(uiExtras)) return null
        val styles = UiVersions.newStylesBuilder().addStyle(autofillStyle()).build()
        val spec = InlinePresentationSpec.Builder(Size(px(48f), px(32f)), Size(px(280f), px(36f))).setStyle(styles).build()
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(MAX_AUTOFILL).build()
    }

    /** The offers arrived: each drawn by the manager into its view, then shown together in their order. */
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val offers = response.inlineSuggestions
        val number = ++autofillResponse
        if (offers.isEmpty()) {
            showAutofill(emptyList())
            return true
        }
        val views = arrayOfNulls<AutofillChip>(offers.size)
        var left = offers.size
        offers.forEachIndexed { index, offer ->
            offer.inflate(this, Size(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT), mainExecutor) { view ->
                views[index] = view?.let { AutofillChip(it, offer.info.isPinned) }
                if (--left == 0 && number == autofillResponse) showAutofill(views.filterNotNull())
            }
        }
        return true
    }

    private fun showAutofill(views: List<AutofillChip>) {
        autofillViews.value = views
        controller.autofill(views.size)
    }

    /** The field ended: its offers go with it (the next field's come in their own response). */
    override fun onFinishInput() {
        autofillResponse++
        showAutofill(emptyList())
        super.onFinishInput()
    }

    // Lint's known false alarm: the style builders' public setters (background, padding, margins) are declared in their restricted base class
    @SuppressLint("RestrictedApi")
    private fun autofillStyle(): UiVersions.Style {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        // The keyboard's own colors (its theme is the phone's dynamic one), resolved now: the style takes values, not roles
        val colors = if (night) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
        val ground = Icon.createWithResource(this, R.drawable.autofill_chip).setTint(colors.surfaceContainerHigh.toArgb())
        val icon = ImageViewStyle.Builder().setMaxWidth(px(18f)).setMaxHeight(px(18f)).setScaleType(ImageView.ScaleType.FIT_CENTER).setLayoutMargin(0, 0, px(6f), 0).build()
        fun text(color: Int, size: Float) = TextViewStyle.Builder().setTextColor(color).setTextSize(TypedValue.COMPLEX_UNIT_SP, size).setTypeface("sans-serif-medium", Typeface.NORMAL).setLayoutMargin(0, 0, px(6f), 0).build()
        return InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(ViewStyle.Builder().setBackground(ground).setPadding(px(12f), 0, px(6f), 0).build())
            .setTitleStyle(text(colors.onSurface.toArgb(), 14f))
            .setSubtitleStyle(text(colors.onSurfaceVariant.toArgb(), 12f))
            .setStartIconStyle(icon)
            .setEndIconStyle(icon)
            .setSingleIconChipStyle(ViewStyle.Builder().setBackground(ground).setPadding(px(9f), 0, px(9f), 0).build())
            .setSingleIconChipIconStyle(ImageViewStyle.Builder().setMaxWidth(px(18f)).setMaxHeight(px(18f)).setScaleType(ImageView.ScaleType.FIT_CENTER).build())
            .build()
    }

    private fun px(dp: Float): Int = (dp * resources.displayMetrics.density).roundToInt()

    override fun onFinishInputView(finishingInput: Boolean) {
        controller.finish()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        controller.selectionChanged(newSelStart, newSelEnd)
    }

    /** The answer to the cursor report asked for on a restart ([Editor.requestSelection]). */
    override fun onUpdateCursorAnchorInfo(cursorAnchorInfo: CursorAnchorInfo) {
        super.onUpdateCursorAnchorInfo(cursorAnchorInfo)
        controller.selectionChanged(cursorAnchorInfo.selectionStart, cursorAnchorInfo.selectionEnd)
    }

    /** Android's own language switch (its keyboard picker): the keyboard of that language. */
    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        val manager = getSystemService(InputMethodManager::class.java)
        val tag = tagOf(newSubtype)
        val previous = lastSubtypeTag
        lastSubtypeTag = tag
        val emojiOn = controller.settings.languages.any { it.tag == LayoutStore.EMOJI }
        // Emoji through Android's switch (owner, 7 Dec 2026): the panel, the language staying for ABC; off the user's list (enabled in Android's own settings), Android set back to the list and to the language (review)
        if (tag == LayoutStore.EMOJI) {
            // With the keys hidden (a physical keyboard), Emoji shows nothing: Android back to the language (owner, 7 Dec 2026)
            if (emojiOn && keysShown.value) {
                controller.selectEmoji()
            } else {
                EnabledSubtypes.sync(this, controller.settings.languages.map { it.tag })
                subtypeOf(controller.keyboard.tag)?.let { switchInputMethod(methodId, it) }
            }
            return
        }
        // Android moved off Emoji just removed from the list: no choice of the user's, the keyboard's language stays (review: it switched and was remembered for the app)
        if (previous == LayoutStore.EMOJI && !emojiOn) {
            controller.leaveEmoji()
            if (tag != controller.keyboard.tag) subtypeOf(controller.keyboard.tag)?.let { switchInputMethod(methodId, it) }
            return
        }
        // A language Android has that the user's list hasn't (enabled in Android's own settings): the list stays the user's, Android's set back to it (review)
        if (controller.keyboards.none { it.tag == tag }) EnabledSubtypes.sync(this, controller.settings.languages.map { it.tag })
        // Android moved off a language no longer enabled (just removed from the list): not the user's choice for this app (review)
        val current = subtypeOf(controller.keyboard.tag)
        val forced = current != null && manager.getEnabledInputMethodSubtypeList(null, false).none { it == current }
        controller.selectLanguage(tag, chosenByUser = !forced)
    }

    /** The recent clips past their time go from the history and its file (review: they stayed on the disk until the next copy). */
    private fun expireClips() {
        if (!app.clipsRead) return
        val before = app.clipHistory.changes
        app.clipHistory.expire(System.currentTimeMillis(), controller.settings.clipboardKeep)
        if (app.clipHistory.changes != before) app.saveClips()
    }

    /** An enabled input method with a voice subtype, not this one (SPEC §15): its id and that subtype. */
    private fun voiceMethod(): Pair<String, InputMethodSubtype>? {
        val manager = getSystemService(InputMethodManager::class.java) ?: return null
        return manager.enabledInputMethodList.asSequence().filter { it.id != methodId }.firstNotNullOfOrNull { method ->
            manager.getEnabledInputMethodSubtypeList(method, true).firstOrNull { it.mode == VOICE_MODE }?.let { method.id to it }
        }
    }

    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { keepClip() }

    /**
     * A copy kept in the history (SPEC §13.2): its text (not an image; owner, 7 Dec 2026), not where it's marked sensitive (a password manager's), nor copied while the keyboard types in a password or a field that asks for no learning (owner: incognito too), nor with the history off or before it could be read.
     */
    private fun keepClip() {
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return
        val text = clip.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.takeIf { it.isNotBlank() } ?: return
        val sensitive = clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        // Copied while the keyboard types in a password or no-learning field: as private as a sensitive one (owner: nothing taken from incognito)
        val private = currentInputStarted && controller.field.privacy != Privacy.NONE
        // Offered fresh in the strip whatever the history keeps, a sensitive or private one masked (SPEC §7.3; review)
        controller.copied(text, sensitive || private)
        val settings = controller.settings
        if (sensitive || private || !settings.clipboardHistory || !app.clipsRead) return
        val now = System.currentTimeMillis()
        app.clipHistory.expire(now, settings.clipboardKeep)
        app.clipHistory.add(text, now)
        app.saveClips()
        controller.refreshClips()
    }

    /** The emoji search's languages: the user's (owner, 7 Dec 2026). */
    private fun searchLanguages(): List<String> = controller.settings.languages.map { it.tag }.filter { it != LayoutStore.EMOJI }

    /** The language (or Emoji) Android last reported as current. */
    private var lastSubtypeTag: String? = null

    private val store get() = (application as KeyboardApplication).layouts

    private val app get() = application as KeyboardApplication

    /** Reads the user's words and pairs once the phone is unlocked (their files are in credential-encrypted storage), through the app (the Learned words page may have read them already); the keyboard learns from then on (SPEC §11). Each part where its file could be read: one that can't be leaves that part off, and nothing is saved over it (review). */
    private fun readUserWords() {
        // The clipboard history too, in the same storage (SPEC §13.2: after the first unlock)
        if (controller.clipHistory == null) {
            app.readClips { read ->
                controller.clipsUnreadable = !read
                if (read) controller.clipHistory = app.clipHistory
            }
        }
        // Their file read off the main thread (review)
        app.appScope.launch(Dispatchers.IO) {
            val recents = app.emojiRecents.all
            withContext(Dispatchers.Main) { controller.emojiRecents = recents }
        }
        // Both parts, or the one still missing: the pairs read later (by the Learned words page) reach the keyboard too (review)
        if (controller.userWords != null && controller.userPairs != null) return
        app.readLearned { (words, pairs) ->
            if (pairs) controller.userPairs = app.userPairs
            if (words) controller.userWords = app.userWords
        }
    }

    /** Saves what was learned since the last save (the app's one store thread). */
    private fun saveUserWords() = app.saveLearned()

    private val suggestThread = Executors.newSingleThreadExecutor()
    private val mainThread = Handler(Looper.getMainLooper())
    private val requests = AtomicLong()
    
    /** The glide guesses asked: one overtaken by a newer guess isn't computed (the suggestions' requests have their own count). */
    private val guesses = AtomicLong()

    /** Each keyboard's suggester, made on first use (its dictionaries mapped, its layout's neighbors worked out); null where no dictionary ships. */
    private val suggesters = HashMap<List<String?>, Suggester?>()

    // By its layout too: its keys' neighbors are the suggester's (review: a layout changed on the Languages page kept the old one's)
    private fun suggesterFor(keyboard: Keyboard): Suggester? {
        // An added dictionary came or went, or the phone was unlocked: built again, and the old ones let go (review: they kept a removed file mapped)
        val state = app.addedDictionaries.changes.value to unlocked.value
        if (state != suggestersState) {
            suggesters.clear()
            suggestersState = state
        }
        return suggesterOf(keyboard)
    }

    private var suggestersState: Pair<Int, Boolean>? = null

    private fun suggesterOf(keyboard: Keyboard): Suggester? = suggesters.getOrPut(listOf(keyboard.tag, keyboard.layout.id, keyboard.partner?.tag)) {
        // The keys typed are this keyboard's, also for the partner's words
        val proximity = Proximity.of(keyboard.layout)
        val own = dictionaryOf(keyboard.tag)
        // A language without a dictionary: its learned words alone, nothing corrected, no partner (SPEC §3.12; review: the partner's alone corrected German into Polish)
        val sources = if (own == null) listOf(Source(keyboard.tag, BinaryDictionary.EMPTY, proximity))
        else listOf(Source(keyboard.tag, own, proximity)) + listOfNotNull(keyboard.partner?.let { partner -> dictionaryOf(partner.tag)?.let { Source(partner.tag, it, proximity) } })
        // Glides over the keyboard's own layout (SPEC §8): its letters' keys
        Suggester(sources, keyboard.locale, app.userWords, app.userPairs, GlideKeys.of(keyboard.layout))
    }

    /** A language's dictionary: the bundled one, else one added from a file (after the first unlock); null where there's none. */
    private fun dictionaryOf(tag: String): BinaryDictionary? {
        val file = store.index.languages.firstOrNull { it.tag == tag }?.dictionary
        return if (file != null) app.dictionaries.open(file) else app.addedDictionaries.open(tag)
    }

    /** This input method's id as Android knows it. */
    private val methodId by lazy { ComponentName(this, KeyboardService::class.java).flattenToShortString() }

    /** The phone's language, not the app's own (Settings › Language changes only the app's pages). */
    private fun phoneLanguage(): String = Resources.getSystem().configuration.locales[0].language

    private fun updateKeyboards() = controller.useKeyboards(store.keyboards(controller.settings.languages, phoneLanguage()))

    /** The language of one of this keyboard's subtypes (its tag's language: "en-US" is "en"). */
    private fun tagOf(subtype: InputMethodSubtype): String = EnabledSubtypes.tagOf(subtype.languageTag)

    /** The subtype Android knows a language by. */
    private fun subtypeOf(tag: String): InputMethodSubtype? {
        val method = getSystemService(InputMethodManager::class.java).inputMethodList.firstOrNull { it.id == methodId } ?: return null
        return (0 until method.subtypeCount).map(method::getSubtypeAt).firstOrNull { tagOf(it) == tag }
    }

    /** The window always shows, for the strip; Android's own answer (no physical keyboard, or its setting to show the on-screen one anyway) decides the keys (SPEC §18). */
    override fun onEvaluateInputViewShown(): Boolean {
        val system = super.onEvaluateInputViewShown()
        physical.value = !system
        keysShown.value = system || keysWanted.value
        return true
    }

    /** The keys over a physical keyboard, or hidden again (SPEC §18; Alt+K as Gboard's, owner 6 Dec 2026). */
    private fun toggleKeys() {
        if (!physical.value) return
        wantKeys(!keysWanted.value)
    }

    private fun wantKeys(value: Boolean) {
        if (!value) controller.finish()
        keysWanted.value = value
        if (physical.value) keysShown.value = value
        // In the process's scope: a switch to another keyboard right after must not drop the write (review)
        (application as KeyboardApplication).appScope.launch(Dispatchers.Main) { preferences.setKeysOverPhysical(value) }
    }

    /** Alt+K's down was taken: its K up is taken too, whatever modifiers are down by then. */
    private var keysShortcutDown = false

    /** Alt+K on the physical keyboard shows or hides the keys; the app never gets it (its up neither). With the window hidden (after Back, or a field focused without a tap) it shows the window with the keys (review). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // A repeat is ours only after our own down: K held before Alt came down stays the app's
        if (isKeysShortcut(keyCode, event) && (event.repeatCount == 0 || keysShortcutDown)) {
            keysShortcutDown = true
            if (event.repeatCount == 0) {
                if (isInputViewShown) {
                    toggleKeys()
                } else {
                    physical.value = true
                    wantKeys(true)
                    requestShowSelf(0)
                }
            }
            return true
        }
        // Typing on the physical keyboard puts the keys away, as the user now types there (owner, 6 Dec 2026); the event is the app's as ever.
        // Only while the keys are on screen: keys reach the keyboard with its window hidden too (a field focused without a tap after a restart, Back), and typing there cleared the wish unseen (owner's report, 6 Dec 2026)
        // Android's answer now: [physical] isn't followed while the window is hidden (review)
        if (keysWanted.value && isInputViewShown && keysShown.value && typedOnPhysical(event) && !super.onEvaluateInputViewShown()) wantKeys(false)
        // As a letter on the keys: the strip goes back from the tools to what the field shows (review)
        if (typedOnPhysical(event)) controller.physicalTyped()
        return super.onKeyDown(keyCode, event)
    }

    /** Typing on a physical keyboard with letters: a character, space, Enter or a deletion; not a modifier alone, a move (arrows, Tab), Esc, a function key, a Ctrl or Meta shortcut, nor the phone's own buttons (volume). */
    private fun typedOnPhysical(event: KeyEvent): Boolean {
        if (event.isSystem || event.isCtrlPressed || event.isMetaPressed) return false
        if (!event.isPrintingKey && event.keyCode !in TYPING_KEYS) return false
        val device = event.device ?: return false
        return !device.isVirtual && device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        // The up of the down taken, even with Alt let go first; a K up whose down the app had stays the app's (review)
        if (keyCode == KeyEvent.KEYCODE_K && keysShortcutDown) {
            keysShortcutDown = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /**
     * The left Alt with K, no other modifier, while a physical keyboard hides the keys (Android's answer now: [physical] isn't followed while the window is hidden; review). Not the right Alt: as AltGr it types a character with K on some layouts (Czech ł, Danish ǩ).
     */
    private fun isKeysShortcut(keyCode: Int, event: KeyEvent): Boolean =
        keyCode == KeyEvent.KEYCODE_K && currentInputStarted &&
            event.hasModifiers(KeyEvent.META_ALT_ON) && event.metaState and KeyEvent.META_ALT_RIGHT_ON == 0 &&
            !super.onEvaluateInputViewShown()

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
        saveUserWords()
        clipboard.removePrimaryClipChangedListener(clipListener)
        app.saveClips()
        // The suggestions' requests go with the service; the save runs on the process's store thread
        suggestThread.shutdownNow()
        stopWatchingUnlock()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        inputView = null
        super.onDestroy()
    }

    private companion object {
        /** An input method subtype's mode for voice input (Android's own name for it). */
        const val VOICE_MODE = "voice"

        const val TAG = "Keyboard"

        /** At most this many offers (SPEC §6.8). */
        const val MAX_AUTOFILL = 6

        /** Keys that type though they print nothing (KeyEvent.isPrintingKey leaves out space). */
        val TYPING_KEYS = setOf(KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL)
    }
}
