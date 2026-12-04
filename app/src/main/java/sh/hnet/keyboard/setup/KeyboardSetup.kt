package sh.hnet.keyboard.setup

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.compose.LifecycleResumeEffect
import sh.hnet.keyboard.ime.KeyboardService

/** Whether Android has the keyboard turned on and whether it is the one that opens (SPEC §16.1). */
data class SetupStatus(val enabled: Boolean, val chosen: Boolean) {
    val ready: Boolean get() = enabled && chosen
}

/** The keyboard's place among Android's input methods: its state, and the system's pages that change it. */
object KeyboardSetup {
    private fun component(context: Context) = ComponentName(context, KeyboardService::class.java)

    fun status(context: Context): SetupStatus {
        val imm = context.getSystemService(InputMethodManager::class.java)
        val own = component(context)
        val enabled = imm.enabledInputMethodList.any { it.component == own }
        return SetupStatus(enabled, enabled && imm.currentInputMethodInfo?.component == own)
    }

    /** Android's list of keyboards, where this one is turned on (Android shows its own warning there). */
    fun openInputMethodSettings(context: Context) {
        try {
            context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            // No such page on this phone: nothing to open
        }
    }

    /** Android's keyboard picker, over the app. */
    fun showPicker(context: Context) {
        context.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    /** The first-run wizard was gone through (recorded as Messages records it; in its own preferences, so Restore defaults doesn't bring the wizard back). */
    fun wizardDone(context: Context): Boolean = context.firstRun().getBoolean(WIZARD_DONE, false)

    fun markWizardDone(context: Context) = context.firstRun().edit { putBoolean(WIZARD_DONE, true) }

    private fun Context.firstRun() = getSharedPreferences(FIRST_RUN, Context.MODE_PRIVATE)

    private const val FIRST_RUN = "FirstRunPrefs"
    private const val WIZARD_DONE = "wizardDone"
}

/**
 * The keyboard's [SetupStatus], read again whenever it may have changed: on returning from the system's settings (resume), when the picker closes (the window gets its focus back) and when the current keyboard changes.
 */
@Composable
fun rememberSetupStatus(): State<SetupStatus> {
    val context = LocalContext.current
    val status = remember { mutableStateOf(KeyboardSetup.status(context)) }
    val refresh = { status.value = KeyboardSetup.status(context) }
    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose { }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (focused) refresh() }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_INPUT_METHOD_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return status
}
